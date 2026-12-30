'use strict';

/* The web reader: the books on the phone's shelf, read in a browser.
   The reading position and the marks are written back into the phone, so that the phone
   and the browser stay in step. */

const COLORS = ['YELLOW', 'GREEN', 'BLUE', 'PINK', 'PURPLE', 'RED', 'ORANGE'];

/* Where the pairing code is kept, so that it is asked only once. */
const CODE_KEY = 'leafbook.pairing.code';

const COLOR_NAMES = {
  YELLOW: '黄色', GREEN: '绿色', BLUE: '蓝色', PINK: '粉色',
  PURPLE: '紫色', RED: '红色', ORANGE: '橙色',
};

const THEME_NAMES = {
  'paper': '纸白', 'sepia': '米黄', 'eye-green': '护眼绿',
  'soft-blue': '淡蓝', 'night': '夜间',
};

const state = {
  books: [],
  book: null,
  chapter: null,
  highlights: [],
  bookmarks: [],
  marksUpdatedAt: 0,
  fontSize: 19,
  lineHeight: 1.7,
  saveTimer: null,
};

let pendingRange = null;

const byId = (id) => document.getElementById(id);

async function api(path, options) {
  const response = await fetch(path, withCode(options));
  if (response.status === 401) {
    /* The phone set a pairing code: ask for it and try once more. */
    const code = await askForCode();
    if (!code) throw new Error('这台手机给网页版设了配对码');
    rememberCode(code);
    const again = await fetch(path, withCode(options));
    if (!again.ok) throw new Error(await messageOf(again));
    return again.json();
  }
  if (!response.ok) throw new Error(await messageOf(response));
  return response.json();
}

/* The code the phone asked for, remembered so that it is asked only once. */
function pairingCode() {
  try {
    return window.localStorage.getItem(CODE_KEY) || '';
  } catch (error) {
    return '';
  }
}

function rememberCode(code) {
  try {
    window.localStorage.setItem(CODE_KEY, code);
  } catch (error) {
    /* Nowhere to keep it; it will be asked again next time. */
  }
}

function withCode(options) {
  const settings = Object.assign({}, options || {});
  settings.headers = Object.assign({}, settings.headers || {});
  const code = pairingCode();
  if (code) settings.headers['X-LeafBook-Code'] = code;
  return settings;
}

/* Asks the reader for the code the phone showed. */
function askForCode() {
  return new Promise((resolve) => {
    const panel = byId('pairing');
    const input = byId('pairingCode');
    const done = (value) => {
      panel.hidden = true;
      input.removeEventListener('keydown', onKey);
      byId('pairingOk').removeEventListener('click', onClick);
      resolve(value);
    };
    const onKey = (event) => { if (event.key === 'Enter') done(input.value.trim()); };
    const onClick = () => done(input.value.trim());
    input.addEventListener('keydown', onKey);
    byId('pairingOk').addEventListener('click', onClick);
    panel.hidden = false;
    input.value = '';
    input.focus();
  });
}

/* What the phone said went wrong. */
async function messageOf(response) {
  let message = '出了点问题（' + response.status + '）';
  try {
    const body = await response.json();
    if (body && body.error) message = body.error;
  } catch (error) {
    /* the answer was not JSON */
  }
  return message;
}

function say(message) {
  const empty = byId('shelfEmpty');
  empty.hidden = false;
  empty.textContent = message;
}

/* ---- the shelf ------------------------------------------------------------------------ */

async function loadShelf() {
  try {
    const library = await api('/api/library');
    state.books = library.books || [];
    byId('source').textContent = library.source || '';
    renderShelf();
  } catch (error) {
    state.books = [];
    renderShelf();
    say(error.message);
  }
}

function renderShelf() {
  const list = byId('bookList');
  list.innerHTML = '';
  const empty = byId('shelfEmpty');
  if (state.books.length === 0) {
    empty.hidden = false;
    empty.textContent = '手机的书架上还没有书。先在手机上导入几本吧。';
  } else {
    empty.hidden = true;
  }

  for (const book of state.books) {
    const item = document.createElement('button');
    item.type = 'button';
    item.className = 'book';
    item.addEventListener('click', () => openBook(book.hash));

    const cover = document.createElement('div');
    cover.className = 'cover';
    if (book.hasCover) {
      const image = document.createElement('img');
      image.src = '/api/book/' + book.hash + '/cover';
      image.alt = '';
      cover.appendChild(image);
    } else {
      cover.textContent = (book.title || '?').slice(0, 2);
    }

    const meta = document.createElement('div');
    meta.className = 'meta';
    const title = document.createElement('div');
    title.className = 'title';
    title.textContent = book.title;
    meta.appendChild(title);
    if (book.author) {
      const author = document.createElement('div');
      author.className = 'author';
      author.textContent = book.author;
      meta.appendChild(author);
    }
    const bar = document.createElement('div');
    bar.className = 'bar';
    const fill = document.createElement('div');
    fill.className = 'fill';
    fill.style.width = Math.round((book.progress || 0) * 100) + '%';
    bar.appendChild(fill);
    meta.appendChild(bar);

    item.appendChild(cover);
    item.appendChild(meta);
    list.appendChild(item);
  }
}

/* ---- opening a book ------------------------------------------------------------------ */

async function openBook(hash) {
  try {
    const book = await api('/api/book/' + hash);
    const marks = await api('/api/book/' + hash + '/marks');
    const progress = await api('/api/book/' + hash + '/progress');

    state.book = book;
    state.highlights = marks.highlights || [];
    state.bookmarks = marks.bookmarks || [];
    state.marksUpdatedAt = marks.updatedAt || 0;

    byId('reader').hidden = false;
    byId('welcome').hidden = true;
    byId('bookTitle').textContent = book.title;
    applyTheme(book.themes || []);
    renderToc(book);
    await loadChapter(progress.chapterIndex || 0, progress.charOffset || 0);
  } catch (error) {
    say(error.message);
  }
}

async function loadChapter(index, offset) {
  if (!state.book) return;
  const count = state.book.chapters.length;
  if (count === 0) return;
  index = Math.max(0, Math.min(index, count - 1));
  state.chapterIndex = index;

  const chapter = await api('/api/book/' + state.book.hash + '/chapter/' + index);
  state.chapter = chapter;
  renderChapter(chapter);
  updatePosition();
  if (offset > 0) scrollToOffset(offset);
  saveProgressSoon();
}

/* ---- the chapter --------------------------------------------------------------------- */

function renderChapter(chapter) {
  const content = byId('content');
  const keep = content.scrollTop;
  content.innerHTML = '';

  const heading = document.createElement('h1');
  heading.className = 'chapter-title';
  heading.textContent = chapter.title || '（无题）';
  content.appendChild(heading);

  const highlights = state.highlights.filter((h) => h.chapterIndex === chapter.index);
  for (const block of chapter.blocks) {
    const element = blockElement(block, highlights);
    if (element) content.appendChild(element);
  }

  content.scrollTop = keep;
}

function blockElement(block, highlights) {
  if (block.type === 'image') {
    const figure = document.createElement('figure');
    const image = document.createElement('img');
    image.src = '/api/book/' + state.book.hash + '/image?src=' + encodeURIComponent(block.src);
    image.alt = block.alt || '';
    if (block.width) image.width = block.width;
    figure.appendChild(image);
    if (block.alt) {
      const caption = document.createElement('figcaption');
      caption.textContent = block.alt;
      figure.appendChild(caption);
    }
    return figure;
  }

  if (block.type === 'divider') {
    return document.createElement('hr');
  }

  const element = document.createElement(blockTag(block.style));
  element.className = blockClass(block.style);
  element.dataset.offset = block.offset;
  element.dataset.length = block.text.length;
  element.appendChild(renderText(block, highlights));
  return element;
}

function blockTag(style) {
  switch (style) {
    case 'HEADING1': return 'h2';
    case 'HEADING2': return 'h3';
    case 'HEADING3': return 'h4';
    case 'TITLE': return 'h2';
    case 'SUBTITLE': return 'h3';
    case 'QUOTE': return 'blockquote';
    case 'CODE': return 'pre';
    default: return 'p';
  }
}

function blockClass(style) {
  switch (style) {
    case 'POEM': return 'poem';
    case 'LIST_ITEM': return 'list-item';
    case 'CAPTION': return 'caption';
    case 'NOTE': return 'note';
    default: return '';
  }
}

/**
 * The text of a paragraph, cut where the book asks for it: bold, italic, a link, a note,
 * and the passages the reader has marked.
 */
function renderText(block, highlights) {
  const text = block.text || '';
  const local = highlights
    .map((h) => ({
      start: h.startChar - block.offset,
      end: h.endChar - block.offset,
      color: h.color || 'YELLOW',
      id: h.id,
    }))
    .filter((h) => h.start < text.length && h.end > 0)
    .map((h) => ({
      start: Math.max(0, h.start),
      end: Math.min(text.length, h.end),
      color: h.color,
      id: h.id,
    }));

  const cuts = new Set([0, text.length]);
  for (const span of block.spans || []) {
    cuts.add(Math.max(0, Math.min(text.length, span.start)));
    cuts.add(Math.max(0, Math.min(text.length, span.end)));
  }
  for (const highlight of local) {
    cuts.add(highlight.start);
    cuts.add(highlight.end);
  }

  const positions = Array.from(cuts).filter((p) => p >= 0 && p <= text.length).sort((a, b) => a - b);
  const fragment = document.createDocumentFragment();

  for (let i = 0; i < positions.length - 1; i++) {
    const start = positions[i];
    const end = positions[i + 1];
    if (end <= start) continue;

    let node = document.createTextNode(text.slice(start, end));

    const styles = [];
    for (const span of block.spans || []) {
      if (span.start < end && span.end > start) {
        for (const style of span.styles || []) {
          if (styles.indexOf(style) === -1) styles.push(style);
        }
      }
    }
    if (styles.length) {
      const spanElement = document.createElement('span');
      spanElement.className = styles.map(styleClass).join(' ');
      spanElement.appendChild(node);
      node = spanElement;
    }

    const highlight = local.find((h) => h.start <= start && h.end >= end);
    if (highlight) {
      const mark = document.createElement('mark');
      mark.className = 'hl hl-' + highlight.color.toLowerCase();
      mark.dataset.highlight = highlight.id;
      mark.title = '点一下去掉这条划线';
      mark.appendChild(node);
      node = mark;
    }

    fragment.appendChild(node);
  }

  return fragment;
}

function styleClass(style) {
  return 'st-' + style.toLowerCase();
}

/* ---- where the reader is ------------------------------------------------------------- */

function currentPosition() {
  const content = byId('content');
  const blocks = content.querySelectorAll('[data-offset]');
  const top = content.scrollTop + 40;
  for (const block of blocks) {
    const start = block.offsetTop;
    const height = block.offsetHeight || 1;
    if (start + height > top) {
      const fraction = Math.min(1, Math.max(0, (top - start) / height));
      const offset = Number(block.dataset.offset) + Math.round(fraction * Number(block.dataset.length));
      return { chapterIndex: state.chapterIndex, charOffset: offset };
    }
  }
  const last = blocks[blocks.length - 1];
  if (last) {
    return {
      chapterIndex: state.chapterIndex,
      charOffset: Number(last.dataset.offset) + Number(last.dataset.length),
    };
  }
  return { chapterIndex: state.chapterIndex, charOffset: 0 };
}

function percentOf(position) {
  if (!state.book || state.book.chapters.length === 0) return 0;
  const length = state.chapter && state.chapter.charCount ? state.chapter.charCount : 1;
  const within = Math.min(1, position.charOffset / length);
  return Math.min(1, (position.chapterIndex + within) / state.book.chapters.length);
}

function updatePosition() {
  const position = currentPosition();
  const chapter = state.book && state.book.chapters[position.chapterIndex];
  const name = chapter && chapter.title ? chapter.title : ('第 ' + (position.chapterIndex + 1) + ' 章');
  byId('position').textContent = name + ' · ' + Math.round(percentOf(position) * 100) + '%';
}

function scrollToOffset(offset) {
  const content = byId('content');
  const blocks = content.querySelectorAll('[data-offset]');
  for (const block of blocks) {
    const start = Number(block.dataset.offset);
    const end = start + Number(block.dataset.length);
    if (offset >= start && offset < end) {
      content.scrollTop = Math.max(0, block.offsetTop - 12);
      return;
    }
  }
  content.scrollTop = content.scrollHeight;
}

function saveProgressSoon() {
  clearTimeout(state.saveTimer);
  state.saveTimer = setTimeout(saveProgress, 1200);
}

async function saveProgress() {
  if (!state.book) return;
  const position = currentPosition();
  const body = JSON.stringify({
    chapterIndex: position.chapterIndex,
    charOffset: position.charOffset,
    percent: percentOf(position),
    isFinished: false,
  });
  try {
    await api('/api/book/' + state.book.hash + '/progress', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: body,
    });
  } catch (error) {
    /* the position is written again the next time the reader scrolls */
  }
}

/* ---- the marks ------------------------------------------------------------------------ */

async function saveMarks() {
  if (!state.book) return;
  try {
    const saved = await api('/api/book/' + state.book.hash + '/marks', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        highlights: state.highlights,
        bookmarks: state.bookmarks,
        basedOn: state.marksUpdatedAt,
      }),
    });
    state.highlights = saved.highlights || [];
    state.bookmarks = saved.bookmarks || [];
    state.marksUpdatedAt = saved.updatedAt || 0;
  } catch (error) {
    say(error.message);
  }
}

async function addHighlight(range, color) {
  const now = Date.now();
  const highlight = {
    id: now,
    bookId: 0,
    chapterIndex: state.chapterIndex,
    startChar: range.start,
    endChar: range.end,
    text: range.text,
    note: '',
    color: color,
    style: 'BACKGROUND',
    createdAt: now,
    updatedAt: now,
  };
  state.highlights = state.highlights.filter(
    (h) => !(h.chapterIndex === highlight.chapterIndex
      && h.startChar === highlight.startChar
      && h.endChar === highlight.endChar)
  );
  state.highlights.push(highlight);
  window.getSelection().removeAllRanges();
  hideToolbar();
  if (state.chapter) renderChapter(state.chapter);
  await saveMarks();
}

async function removeHighlight(id) {
  state.highlights = state.highlights.filter((h) => String(h.id) !== String(id));
  if (state.chapter) renderChapter(state.chapter);
  await saveMarks();
}

async function addBookmark(offset) {
  const now = Date.now();
  state.bookmarks.push({
    id: now,
    bookId: 0,
    chapterIndex: state.chapterIndex,
    charOffset: offset,
    chapterTitle: state.chapter ? state.chapter.title : '',
    excerpt: excerptAt(offset),
    createdAt: now,
  });
  await saveMarks();
}

function excerptAt(offset) {
  if (!state.chapter) return '';
  const block = (state.chapter.blocks || []).find(
    (b) => b.type === 'text' && offset >= b.offset && offset < b.offset + b.text.length
  );
  if (!block) return '';
  const start = Math.max(0, offset - block.offset - 12);
  return block.text.slice(start, start + 40);
}

/* ---- selecting a passage -------------------------------------------------------------- */

function blockOf(node) {
  let element = node.nodeType === Node.TEXT_NODE ? node.parentElement : node;
  while (element && element.dataset && element.dataset.offset === undefined) {
    element = element.parentElement;
  }
  return element && element.dataset ? element : null;
}

function offsetWithin(container, node, offset) {
  const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT, null);
  let total = 0;
  let current;
  while ((current = walker.nextNode())) {
    if (current === node) return total + offset;
    total += current.nodeValue.length;
  }
  return total;
}

function onSelectionChange() {
  const selection = window.getSelection();
  if (!selection || selection.isCollapsed || selection.rangeCount === 0) {
    hideToolbar();
    return;
  }
  const range = selection.getRangeAt(0);
  const startBlock = blockOf(range.startContainer);
  const endBlock = blockOf(range.endContainer);
  if (!startBlock || !endBlock || startBlock !== endBlock) {
    hideToolbar();
    return;
  }
  const start = Number(startBlock.dataset.offset)
    + offsetWithin(startBlock, range.startContainer, range.startOffset);
  const end = Number(endBlock.dataset.offset)
    + offsetWithin(endBlock, range.endContainer, range.endOffset);
  if (end <= start) {
    hideToolbar();
    return;
  }
  pendingRange = { start: start, end: end, text: selection.toString() };
  showToolbar(pendingRange);
}

function showToolbar(range) {
  const toolbar = byId('toolbar');
  toolbar.innerHTML = '';
  for (const color of COLORS) {
    const swatch = document.createElement('button');
    swatch.type = 'button';
    swatch.className = 'swatch ' + color.toLowerCase();
    swatch.title = COLOR_NAMES[color];
    swatch.addEventListener('mousedown', (event) => {
      event.preventDefault();
      addHighlight(range, color);
    });
    toolbar.appendChild(swatch);
  }
  const bookmark = document.createElement('button');
  bookmark.type = 'button';
  bookmark.className = 'tool';
  bookmark.textContent = '书签';
  bookmark.addEventListener('mousedown', (event) => {
    event.preventDefault();
    addBookmark(range.start);
    hideToolbar();
  });
  toolbar.appendChild(bookmark);

  toolbar.hidden = false;
  const rect = window.getSelection().getRangeAt(0).getBoundingClientRect();
  toolbar.style.left = Math.round(rect.left + rect.width / 2) + 'px';
  toolbar.style.top = Math.max(60, Math.round(rect.top) - 8) + 'px';
}

function hideToolbar() {
  byId('toolbar').hidden = true;
  pendingRange = null;
}

/* ---- the table of contents ------------------------------------------------------------- */

function renderToc(book) {
  const list = byId('tocList');
  list.innerHTML = '';
  const entries = (book.toc && book.toc.length)
    ? book.toc
    : (book.chapters || []).map((chapter) => ({
      title: chapter.title,
      chapterIndex: chapter.index,
      charOffset: 0,
      level: 0,
    }));

  for (const entry of entries) {
    const item = document.createElement('button');
    item.type = 'button';
    item.className = 'tocitem level' + Math.min(entry.level || 0, 2);
    item.textContent = entry.title || ('第 ' + (entry.chapterIndex + 1) + ' 章');
    item.addEventListener('click', () => {
      byId('tocPanel').hidden = true;
      loadChapter(entry.chapterIndex, entry.charOffset || 0);
    });
    list.appendChild(item);
  }
}

/* ---- the paper and the type ------------------------------------------------------------ */

function applyTheme(themes) {
  if (!themes || themes.length === 0) return;
  const select = byId('theme');
  if (select.options.length !== themes.length) {
    select.innerHTML = '';
    for (const theme of themes) {
      const option = document.createElement('option');
      option.value = theme.id;
      option.textContent = THEME_NAMES[theme.id] || theme.id;
      select.appendChild(option);
    }
  }
  const saved = localStorage.getItem('leafbook.theme');
  const chosen = themes.find((theme) => theme.id === saved) || themes[0];
  select.value = chosen.id;
  paint(chosen);
}

function paint(theme) {
  document.body.style.setProperty('--paper', theme.background);
  document.body.style.setProperty('--ink', theme.text);
  document.body.style.setProperty('--ink-soft', theme.secondary);
  document.body.classList.toggle('dark', !!theme.isDark);
  localStorage.setItem('leafbook.theme', theme.id);
}

function setFontSize(size) {
  state.fontSize = Math.min(34, Math.max(12, size));
  document.documentElement.style.setProperty('--font-size', state.fontSize + 'px');
}

/* ---- the events ------------------------------------------------------------------------ */

function bindEvents() {
  byId('bigger').addEventListener('click', () => setFontSize(state.fontSize + 1));
  byId('smaller').addEventListener('click', () => setFontSize(state.fontSize - 1));
  byId('theme').addEventListener('change', (event) => {
    const theme = (state.book ? state.book.themes : []).find((t) => t.id === event.target.value);
    if (theme) paint(theme);
  });

  byId('prev').addEventListener('click', () => step(-1));
  byId('next').addEventListener('click', () => step(1));
  byId('tocButton').addEventListener('click', () => {
    const panel = byId('tocPanel');
    panel.hidden = !panel.hidden;
  });
  byId('tocClose').addEventListener('click', () => { byId('tocPanel').hidden = true; });
  byId('markButton').addEventListener('click', () => {
    const position = currentPosition();
    addBookmark(position.charOffset);
  });

  byId('content').addEventListener('scroll', () => {
    updatePosition();
    saveProgressSoon();
  });

  document.addEventListener('selectionchange', onSelectionChange);

  document.addEventListener('click', (event) => {
    const mark = event.target.closest ? event.target.closest('mark[data-highlight]') : null;
    if (mark) {
      if (confirm('去掉这条划线？')) removeHighlight(mark.dataset.highlight);
      return;
    }
    if (!event.target.closest || !event.target.closest('.toolbar')) hideToolbar();
  });

  document.addEventListener('keydown', (event) => {
    if (event.target && (event.target.tagName === 'INPUT' || event.target.tagName === 'SELECT')) return;
    if (event.key === 'ArrowLeft') step(-1);
    if (event.key === 'ArrowRight') step(1);
    if (event.key === 'Escape') {
      hideToolbar();
      byId('tocPanel').hidden = true;
    }
  });

  window.addEventListener('beforeunload', () => {
    if (!state.book) return;
    const position = currentPosition();
    const body = JSON.stringify({
      chapterIndex: position.chapterIndex,
      charOffset: position.charOffset,
      percent: percentOf(position),
      isFinished: false,
    });
    try {
      fetch('/api/book/' + state.book.hash + '/progress', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: body,
        keepalive: true,
      });
    } catch (error) {
      /* nothing to do: the position was saved a moment ago as well */
    }
  });
}

function step(direction) {
  if (!state.book) return;
  const next = state.chapterIndex + direction;
  if (next < 0 || next >= state.book.chapters.length) return;
  loadChapter(next, 0);
}

async function boot() {
  bindEvents();
  setFontSize(state.fontSize);
  await loadShelf();
}

boot();
