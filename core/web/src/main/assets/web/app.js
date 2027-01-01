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
  baseRanges: {},
  basePlaces: {},
  fontSize: 19,
  lineHeight: 1.7,
  saveTimer: null,
  chapterIndex: 0,
  /* Whether the book is finished, as the phone says it is. */
  finished: false,
  tab: 'toc',
};

/* The paper and the type are remembered, so the page comes back the way it was left. */
const FONT_KEY = 'leafbook.fontSize';
const LINE_KEY = 'leafbook.lineHeight';

/* The passage the reader has chosen: where it begins and ends, and the words. */
let pendingRange = null;
/* The same passage as the browser knows it, so that the toolbar can stay over the
   words while the reader is still choosing them. */
let selectedRange = null;
/* The move of the toolbar that waits for the next frame. */
let placeTimer = null;
/* The word at the bottom, and the moment it goes away. */
let toastTimer = null;

const byId = (id) => document.getElementById(id);

async function api(path, options) {
  let response = await fetch(path, withCode(options));
  if (response.status === 401) {
    /* The phone set a pairing code: ask for it until the right one is given. */
    let code = null;
    for (;;) {
      code = await requestPairingCode();
      if (!code) throw new Error('这台手机给网页版设了配对码');
      response = await fetch(path, withCode(options, code));
      if (response.status !== 401) break;
      /* The code was wrong: it is not kept, and the reader is asked again. */
      forgetCode();
      setPairingError('这个码不对，再看看手机上的。');
    }
    rememberCode(code);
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

function forgetCode() {
  try {
    window.localStorage.removeItem(CODE_KEY);
  } catch (error) {
    /* Nothing to forget. */
  }
}

/* The request, with the code the reader gave. */
function withCode(options, code) {
  const settings = Object.assign({}, options || {});
  settings.headers = Object.assign({}, settings.headers || {});
  const value = code === undefined ? pairingCode() : code;
  if (value) settings.headers['X-LeafBook-Code'] = value;
  return settings;
}

/* The code that was last typed, and what is wrong with it. */
let pairingAnswer = '';
let pairingComplaint = '';

/* Asks the reader for the code the phone showed. */
function requestPairingCode() {
  const panel = byId('pairing');
  const input = byId('pairingCode');
  const message = byId('pairingMessage');
  return new Promise((resolve) => {
    const done = (value) => {
      panel.hidden = true;
      message.textContent = '';
      input.removeEventListener('keydown', onKey);
      byId('pairingOk').removeEventListener('click', onClick);
      byId('pairingCancel').removeEventListener('click', onCancel);
      resolve(value);
    };
    const onKey = (event) => { if (event.key === 'Enter') onClick(); };
    const onClick = () => {
      const code = input.value.trim().toUpperCase();
      pairingAnswer = code;
      done(code || null);
    };
    const onCancel = () => done(null);
    input.addEventListener('keydown', onKey);
    byId('pairingOk').addEventListener('click', onClick);
    byId('pairingCancel').addEventListener('click', onCancel);
    panel.hidden = false;
    message.textContent = pairingComplaint;
    pairingComplaint = '';
    input.value = pairingAnswer;
    input.focus();
    input.select();
  });
}

/* What is wrong with the code the reader gave. */
function setPairingError(text) {
  pairingComplaint = text;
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

/* A short word at the bottom, so that the reader knows that something happened. */
function toast(message) {
  const box = byId('toast');
  if (!box) return;
  box.textContent = message;
  box.classList.add('show');
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => box.classList.remove('show'), 1800);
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

  for (const [index, book] of state.books.entries()) {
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
    /* The books come in one after another, so that the shelf is not there all at once. */
    item.style.animationDelay = Math.min(index, 12) * 24 + 'ms';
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
    /* Whether the book is finished is the phone's word for it; the browser does not take
       that word away by reading in it. */
    state.finished = !!progress.isFinished;
    state.baseRanges = marksOf(state.highlights, rangeKey, 'updatedAt');
    state.basePlaces = marksOf(state.bookmarks, placeKey, 'createdAt');

    refreshBookmarkViews();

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
  hideToolbar();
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
  /* The new chapter comes in quietly, so that the reader sees that it changed. */
  content.classList.remove('chapter-in');
  void content.offsetWidth;
  content.classList.add('chapter-in');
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

  /* A paragraph with a bookmark in it says so, with a small mark in the margin. The
     mark holds no words of its own, so that the place of every word stays as it was. */
  const bookmarks = bookmarksIn(state.chapterIndex, block.offset, block.text.length);
  if (bookmarks.length) {
    element.classList.add('has-bookmark');
    const ribbon = document.createElement('button');
    ribbon.type = 'button';
    ribbon.className = 'ribbon';
    ribbon.title = bookmarks.length > 1 ? (bookmarks.length + ' 个书签') : '书签';
    ribbon.setAttribute('aria-label', ribbon.title);
    ribbon.addEventListener('click', (event) => {
      event.stopPropagation();
      jumpToBookmark(bookmarks[0]);
    });
    element.appendChild(ribbon);
  }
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
      mark.className = 'hl hl-' + highlight.color.toLowerCase() + ' ' + markStyleClass(highlight.style);
      mark.dataset.highlight = highlight.id;
      mark.title = '点一下去掉这条划线';
      mark.appendChild(node);
      node = mark;
    }

    fragment.appendChild(node);
  }

  return fragment;
}

/* How a mark is drawn, the way the phone draws it. */
function markStyleClass(style) {
  const name = (style || 'BACKGROUND').toLowerCase();
  if (name === 'underline') return 'hl-underline';
  if (name === 'strikethrough') return 'hl-strike';
  return 'hl-background';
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
      return {
        chapterIndex: state.chapterIndex,
        charOffset: offset,
        blockStart: Number(block.dataset.offset),
        blockEnd: Number(block.dataset.offset) + Number(block.dataset.length),
      };
    }
  }
  const last = blocks[blocks.length - 1];
  if (last) {
    return {
      chapterIndex: state.chapterIndex,
      charOffset: Number(last.dataset.offset) + Number(last.dataset.length),
      blockStart: Number(last.dataset.offset),
      blockEnd: Number(last.dataset.offset) + Number(last.dataset.length),
    };
  }
  return { chapterIndex: state.chapterIndex, charOffset: 0, blockStart: 0, blockEnd: 0 };
}

/* Whether the reader is at the end of the book: the last chapter, and the end of it.
   A book that is read to the end is finished, the same as on the phone. */
function atEndOfBook(position) {
  if (!state.book || !state.book.chapters.length) return false;
  if (state.chapterIndex < state.book.chapters.length - 1) return false;
  const length = state.chapter && state.chapter.charCount ? state.chapter.charCount : 0;
  return length > 0 && position.charOffset >= length;
}

/* How far into the book the reader is, counted the way the phone counts it: in characters.
   The phone says how many characters come before every chapter and how many the book has in
   all, so that the two say the same thing about how far the reader has come. */
function percentOf(position) {
  const book = state.book;
  if (!book) return 0;
  const basis = book.basis;
  if (!basis) return 0;
  /* A comic is counted in pages: its chapters are the pages. */
  if (basis.countedInPages) {
    const count = book.chapters.length;
    return count ? Math.min(1, (position.chapterIndex + 1) / count) : 0;
  }
  const total = basis.totalChars;
  if (!total) return 0;
  const before = basis.charsBefore[position.chapterIndex] || 0;
  const share = (before + position.charOffset) / total;
  return Math.min(1, Math.max(0, share));
}

function updatePosition() {
  const position = currentPosition();
  const chapter = state.book && state.book.chapters[position.chapterIndex];
  const name = chapter && chapter.title ? chapter.title : ('第 ' + (position.chapterIndex + 1) + ' 章');
  byId('position').textContent = name + ' · ' + Math.round(percentOf(position) * 100) + '%';
  return position;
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
    isFinished: state.finished || atEndOfBook(position),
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
        baseRanges: state.baseRanges,
        basePlaces: state.basePlaces,
      }),
    });
    state.highlights = saved.highlights || [];
    state.bookmarks = saved.bookmarks || [];
    state.baseRanges = marksOf(state.highlights, rangeKey, 'updatedAt');
    state.basePlaces = marksOf(state.bookmarks, placeKey, 'createdAt');
    refreshBookmarkViews();
  } catch (error) {
    say(error.message);
  }
}

/* What makes two highlights the same highlight: where they are. */
function rangeKey(highlight) {
  return highlight.chapterIndex + ':' + highlight.startChar + ':' + highlight.endChar;
}

/* What makes two bookmarks the same bookmark: where they are. */
function placeKey(bookmark) {
  return bookmark.chapterIndex + ':' + bookmark.charOffset;
}

/* Each mark, by where it is and when it was written. */
function marksOf(marks, keyOf, momentOf) {
  const table = {};
  for (const mark of marks) table[keyOf(mark)] = mark[momentOf] || 0;
  return table;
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
  /* Only the paragraph that changed is drawn again: drawing the whole chapter again
     would move the text under the reader's eyes. */
  refreshBlockAt(highlight.startChar);
  toast('已划线');
  await saveMarks();
}

async function removeHighlight(id) {
  const gone = state.highlights.find((h) => String(h.id) === String(id));
  state.highlights = state.highlights.filter((h) => String(h.id) !== String(id));
  if (gone) refreshBlockAt(gone.startChar);
  await saveMarks();
}

async function addBookmark(offset) {
  const now = Date.now();
  const bookmark = {
    id: now,
    bookId: 0,
    chapterIndex: state.chapterIndex,
    charOffset: offset,
    chapterTitle: state.chapter ? state.chapter.title : '',
    excerpt: excerptAt(offset),
    createdAt: now,
  };
  state.bookmarks = state.bookmarks.filter(
    (b) => !(b.chapterIndex === bookmark.chapterIndex && b.charOffset === bookmark.charOffset)
  );
  state.bookmarks.push(bookmark);
  refreshBlockAt(offset);
  refreshBookmarkViews();
  toast('已放书签');
  await saveMarks();
}

/* The bookmarks of the book, in the order they are met in. */
function sortedBookmarks() {
  return state.bookmarks.slice().sort((a, b) =>
    (a.chapterIndex - b.chapterIndex) || (a.charOffset - b.charOffset));
}

/* The bookmarks that fall inside one paragraph. */
function bookmarksIn(chapterIndex, start, length) {
  return state.bookmarks.filter((bookmark) =>
    bookmark.chapterIndex === chapterIndex
    && bookmark.charOffset >= start
    && bookmark.charOffset < start + length);
}

/* The list of bookmarks in the side panel. */
function renderBookmarks() {
  const list = byId('markList');
  if (!list) return;
  list.innerHTML = '';
  const bookmarks = sortedBookmarks();
  if (bookmarks.length === 0) {
    const empty = document.createElement('p');
    empty.className = 'empty';
    empty.textContent = '这本书还没有书签。选一段文字按「书签」，或者在读到哪里放一个。';
    list.appendChild(empty);
    return;
  }
  let chapter = null;
  for (const bookmark of bookmarks) {
    if (bookmark.chapterIndex !== chapter) {
      chapter = bookmark.chapterIndex;
      const head = document.createElement('div');
      head.className = 'chapterhead';
      head.textContent = chapterTitleOf(chapter);
      list.appendChild(head);
    }
    const row = document.createElement('div');
    row.className = 'markrow';

    const text = document.createElement('button');
    text.type = 'button';
    text.className = 'marktext';
    text.textContent = bookmark.excerpt || '（这里没有摘录）';
    text.addEventListener('click', () => jumpToBookmark(bookmark));
    row.appendChild(text);

    const when = document.createElement('span');
    when.className = 'markwhen';
    when.textContent = madeOn(bookmark.createdAt);
    row.appendChild(when);

    const remove = document.createElement('button');
    remove.type = 'button';
    remove.className = 'markremove';
    remove.textContent = '×';
    remove.title = '去掉这个书签';
    remove.setAttribute('aria-label', '去掉这个书签');
    remove.addEventListener('click', () => removeBookmark(bookmark));
    row.appendChild(remove);

    list.appendChild(row);
  }
}

/* The name of a chapter, as the reader knows it. */
function chapterTitleOf(index) {
  const chapters = state.book ? state.book.chapters : null;
  const chapter = chapters ? chapters[index] : null;
  if (chapter && chapter.title) return chapter.title;
  return '第 ' + (index + 1) + ' 章';
}

/* When a bookmark was made, in words a reader can act on. */
function madeOn(moment) {
  if (!moment) return '';
  const date = new Date(moment);
  const now = new Date();
  const clock = pad2(date.getHours()) + ':' + pad2(date.getMinutes());
  const sameDay = date.getFullYear() === now.getFullYear()
    && date.getMonth() === now.getMonth()
    && date.getDate() === now.getDate();
  if (sameDay) return '今天 ' + clock;
  return (date.getMonth() + 1) + '月' + date.getDate() + '日 ' + clock;
}

function pad2(value) {
  return value < 10 ? ('0' + value) : String(value);
}

/* Take a bookmark away. */
async function removeBookmark(bookmark) {
  state.bookmarks = state.bookmarks.filter((b) =>
    !(b.chapterIndex === bookmark.chapterIndex && b.charOffset === bookmark.charOffset));
  refreshBlockAt(bookmark.charOffset);
  refreshBookmarkViews();
  toast('已删除书签');
  await saveMarks();
}

/* Go to the place a bookmark points at. */
async function jumpToBookmark(bookmark) {
  if (bookmark.chapterIndex !== state.chapterIndex) {
    await loadChapter(bookmark.chapterIndex, bookmark.charOffset);
  } else {
    scrollToOffset(bookmark.charOffset);
  }
  flashBookmark(bookmark);
}

/* The mark in the margin says that the reader was here. */
function flashBookmark(bookmark) {
  const ribbon = ribbonAt(bookmark.charOffset);
  if (!ribbon) return;
  ribbon.classList.add('flash');
  window.setTimeout(() => ribbon.classList.remove('flash'), 1200);
}

/* The mark in the margin of the paragraph a place falls in. */
function ribbonAt(offset) {
  const content = byId('content');
  for (const element of content.querySelectorAll('[data-offset]')) {
    const start = Number(element.dataset.offset);
    const end = start + Number(element.dataset.length);
    if (offset >= start && offset < end) return element.querySelector('.ribbon');
  }
  return null;
}

/* The bookmark of the paragraph the reader is at, if there is one. */
function bookmarkHere() {
  return bookmarkAt(currentPosition());
}

/* The bookmark that lies inside the paragraph the reader is at. */
function bookmarkAt(position) {
  if (!position || position.blockEnd === undefined) return null;
  return state.bookmarks.find((bookmark) =>
    bookmark.chapterIndex === position.chapterIndex
    && bookmark.charOffset >= position.blockStart
    && bookmark.charOffset < position.blockEnd) || null;
}

/* Put a bookmark where the reader is, or take it away again. */
async function toggleBookmarkHere() {
  const existing = bookmarkHere();
  if (existing) {
    await removeBookmark(existing);
    return;
  }
  await addBookmark(currentPosition().charOffset);
}

/* The list and the number both say what the book has. */
function refreshBookmarkViews() {
  updateMarkCount();
  updatePanel();
}

/* How many bookmarks the book has. */
function updateMarkCount() {
  const count = byId('markCount');
  if (!count) return;
  count.textContent = state.bookmarks.length ? String(state.bookmarks.length) : '';
}

/* What the button of the panel says at this place. */
function updateMarkHere(position) {
  const button = byId('markHere');
  if (!button) return;
  const existing = bookmarkAt(position || currentPosition());
  button.textContent = existing ? '取消这里的书签' : '在读到这里放书签';
}

/* One paragraph is drawn again by itself. */
function refreshBlockAt(offset) {
  if (!state.chapter) return;
  const content = byId('content');
  for (const element of content.querySelectorAll('[data-offset]')) {
    const start = Number(element.dataset.offset);
    const end = start + Number(element.dataset.length);
    if (offset < start || offset >= end) continue;
    const block = (state.chapter.blocks || []).find((b) => b.type === 'text' && b.offset === start);
    if (!block) return;
    const highlights = state.highlights.filter((h) => h.chapterIndex === state.chapterIndex);
    content.replaceChild(blockElement(block, highlights), element);
    return;
  }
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
  selectedRange = range.cloneRange();
  showToolbar();
}

/* The buttons of the toolbar are made once and stay: making them again for every
   passage would make the toolbar blink while the reader is still choosing. */
function buildToolbar() {
  const toolbar = byId('toolbar');
  toolbar.innerHTML = '';
  for (const color of COLORS) {
    const swatch = document.createElement('button');
    swatch.type = 'button';
    swatch.className = 'swatch ' + color.toLowerCase();
    swatch.title = COLOR_NAMES[color];
    swatch.setAttribute('aria-label', COLOR_NAMES[color]);
    /* The words stay chosen while the button is pressed, so that the colour goes to
       the passage and not to somewhere else. */
    swatch.addEventListener('mousedown', (event) => event.preventDefault());
    swatch.addEventListener('click', () => {
      const range = pendingRange;
      if (range) addHighlight(range, color);
    });
    toolbar.appendChild(swatch);
  }
  const bookmark = document.createElement('button');
  bookmark.type = 'button';
  bookmark.className = 'tool';
  bookmark.textContent = '书签';
  bookmark.title = '在选中的地方放书签';
  bookmark.addEventListener('mousedown', (event) => event.preventDefault());
  bookmark.addEventListener('click', () => {
    const range = pendingRange;
    if (range) addBookmark(range.start);
  });
  toolbar.appendChild(bookmark);
}

/* Where the toolbar sits: over the beginning of the chosen words, or below them
   when there is no room above. */
function placeToolbar() {
  const toolbar = byId('toolbar');
  if (!selectedRange || !selectedRange.startContainer) return;
  if (!selectedRange.startContainer.isConnected) return;
  const rects = selectedRange.getClientRects();
  const rect = rects.length ? rects[0] : selectedRange.getBoundingClientRect();
  if (!rect || (rect.width === 0 && rect.height === 0)) return;
  const middle = rect.left + rect.width / 2;
  const left = Math.max(96, Math.min(middle, window.innerWidth - 96));
  const below = rect.top < 76;
  const top = below ? rect.bottom + 10 : rect.top - 10;
  toolbar.classList.toggle('below', below);
  toolbar.style.left = Math.round(left) + 'px';
  toolbar.style.top = Math.round(Math.max(56, Math.min(top, window.innerHeight - 16))) + 'px';
}

/* The move of the toolbar waits for the next frame, so that choosing many words does
   not make the page work and rework for every word. */
function schedulePlace() {
  if (placeTimer !== null) return;
  placeTimer = window.requestAnimationFrame(() => {
    placeTimer = null;
    placeToolbar();
  });
}

function showToolbar() {
  placeToolbar();
  byId('toolbar').classList.add('visible');
}

function hideToolbar() {
  byId('toolbar').classList.remove('visible');
  pendingRange = null;
  selectedRange = null;
}

/* ---- the table of contents ------------------------------------------------------------- */

/* The panel shows the table of contents or the bookmarks, one at a time. */
function openPanel(tab) {
  if (tab) state.tab = tab;
  byId('tocPanel').classList.add('open');
  byId('tocButton').classList.add('open');
  updatePanel();
}

function closePanel() {
  byId('tocPanel').classList.remove('open');
  byId('tocButton').classList.remove('open');
}

function updatePanel() {
  const marks = state.tab === 'marks';
  byId('tabToc').classList.toggle('active', !marks);
  byId('tabMarks').classList.toggle('active', marks);
  byId('tocList').hidden = marks;
  byId('markList').hidden = !marks;
  byId('panelTop').hidden = !marks;
  byId('tabMarks').textContent = state.bookmarks.length
    ? ('书签 ' + state.bookmarks.length)
    : '书签';
  if (marks) renderBookmarks();
  updateMarkHere();
}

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
      closePanel();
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
  try {
    window.localStorage.setItem(FONT_KEY, String(state.fontSize));
  } catch (error) {
    /* Nowhere to keep it; it will be set again next time. */
  }
}

/* The distance between the lines, as the phone's reader has it. */
function setLineHeight(value) {
  state.lineHeight = Math.min(3, Math.max(1, value));
  document.documentElement.style.setProperty('--line-height', String(state.lineHeight));
  try {
    window.localStorage.setItem(LINE_KEY, String(state.lineHeight));
  } catch (error) {
    /* Nowhere to keep it; it will be set again next time. */
  }
}

/* The type the reader last chose, so the page does not start over. */
function rememberedType() {
  try {
    const size = Number(window.localStorage.getItem(FONT_KEY));
    const line = Number(window.localStorage.getItem(LINE_KEY));
    if (size) state.fontSize = Math.min(34, Math.max(12, size));
    if (line) state.lineHeight = Math.min(3, Math.max(1, line));
  } catch (error) {
    /* Nowhere to look; the defaults stay. */
  }
}

/* ---- the events ------------------------------------------------------------------------ */

function bindEvents() {
  byId('bigger').addEventListener('click', () => setFontSize(state.fontSize + 1));
  byId('smaller').addEventListener('click', () => setFontSize(state.fontSize - 1));
  byId('lineHeight').addEventListener('change', (event) => {
    setLineHeight(Number(event.target.value));
    event.target.value = nearestLineHeight(state.lineHeight);
  });
  byId('theme').addEventListener('change', (event) => {
    const theme = (state.book ? state.book.themes : []).find((t) => t.id === event.target.value);
    if (theme) paint(theme);
  });

  byId('prev').addEventListener('click', () => step(-1));
  byId('next').addEventListener('click', () => step(1));
  byId('tocButton').addEventListener('click', () => {
    if (byId('tocPanel').classList.contains('open')) closePanel();
    else openPanel('toc');
  });
  byId('markButton').addEventListener('click', () => openPanel('marks'));
  byId('tocClose').addEventListener('click', () => closePanel());
  byId('tabToc').addEventListener('click', () => {
    state.tab = 'toc';
    updatePanel();
  });
  byId('tabMarks').addEventListener('click', () => {
    state.tab = 'marks';
    updatePanel();
  });
  byId('markHere').addEventListener('click', () => toggleBookmarkHere());

  byId('content').addEventListener('scroll', () => {
    const position = updatePosition();
    saveProgressSoon();
    updateMarkHere(position);
    schedulePlace();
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
      closePanel();
    }
  });

  window.addEventListener('beforeunload', () => {
    if (!state.book) return;
    const position = currentPosition();
    const body = JSON.stringify({
      chapterIndex: position.chapterIndex,
      charOffset: position.charOffset,
      percent: percentOf(position),
      isFinished: state.finished || atEndOfBook(position),
    });
    try {
      /* The code goes with the request: without it the phone turns the request away and the
         last position of the book is lost. */
      fetch('/api/book/' + state.book.hash + '/progress', withCode({
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: body,
        keepalive: true,
      }));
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
  buildToolbar();
  bindEvents();
  rememberedType();
  setFontSize(state.fontSize);
  setLineHeight(state.lineHeight);
  byId('lineHeight').value = nearestLineHeight(state.lineHeight);
  updatePanel();
  await loadShelf();
}

/* The line spacing the reader last chose, as one of the three the page offers. */
function nearestLineHeight(value) {
  const choices = ['1.5', '1.7', '2'];
  let best = choices[0];
  for (const choice of choices) {
    if (Math.abs(Number(choice) - value) < Math.abs(Number(best) - value)) best = choice;
  }
  return best;
}

boot();
