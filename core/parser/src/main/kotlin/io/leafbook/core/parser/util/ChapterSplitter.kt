package io.leafbook.core.parser.util

import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.model.text.ChapterTextIndex

/**
 * Breaks chapters that are far too large to lay out in one go.
 *
 * Some books put everything into a handful of huge chapters (a whole novel in one FictionBook
 * section, for instance). Pages are laid out per chapter, so such a chapter would make the first
 * page slow to appear and every settings change expensive. Parts are cut at block boundaries, so
 * no paragraph is ever divided.
 */
object ChapterSplitter {
    class Result(
        val chapters: List<Chapter>,
        /** For every original chapter, the index of its first part in [chapters]. */
        val firstPartOf: IntArray,
    ) {
        /** The table of contents after the split; a position inside a divided chapter follows its part. */
        fun remapToc(entries: List<TocEntry>): List<TocEntry> = entries.map(::remap)

        fun remap(entry: TocEntry): TocEntry {
            val original = entry.chapterIndex
            var part = firstPartOf[original]
            var offset = entry.charOffset
            // Offset of the first character of [part] in the undivided chapter.
            var base = 0
            val end = firstPartOf.getOrNull(original + 1) ?: chapters.size
            while (part + 1 < end && offset >= base + chapters[part].charCount) {
                // The separator after a part's last block opens the part that follows.
                base += chapters[part].charCount + 1
                part++
            }
            return entry.copy(chapterIndex = part, charOffset = (offset - base).coerceAtLeast(0))
        }
    }

    fun split(
        chapters: List<Chapter>,
        maxChars: Int = DEFAULT_MAX_CHARS,
        targetChars: Int = DEFAULT_TARGET_CHARS,
    ): Result {
        val result = ArrayList<Chapter>(chapters.size)
        val mapping = IntArray(chapters.size)
        for ((original, chapter) in chapters.withIndex()) {
            mapping[original] = result.size
            if (chapter.charCount <= maxChars) {
                result += if (result.size == original) chapter else chapter.copy(index = result.size)
                continue
            }
            var part = ArrayList<ContentBlock>()
            var partChars = 0
            var partNumber = 0
            fun closePart() {
                if (part.isEmpty()) return
                val index = result.size
                val title = if (partNumber == 0) chapter.title else "(${partNumber + 1}) ${chapter.title}"
                result += Chapter(index, title, part, anchorsFor(chapter, part))
                part = ArrayList()
                partChars = 0
                partNumber++
            }
            for (block in chapter.blocks) {
                if (partChars >= targetChars) closePart()
                part += block
                if (block is ContentBlock.TextBlock) partChars += block.length
            }
            closePart()
        }
        return Result(result, mapping)
    }

    /** Anchors only make sense for the part that contains their block, so they are rebuilt per part. */
    private fun anchorsFor(chapter: Chapter, part: List<ContentBlock>): Map<String, Int> {
        if (chapter.anchors.isEmpty()) return emptyMap()
        val lookup = HashMap<String, ContentBlock>(chapter.anchors.size)
        for ((anchor, offset) in chapter.anchors) {
            val position = chapter.textIndex.locate(offset)
            position?.let { lookup.putIfAbsent(anchor, chapter.blocks[it.blockIndex]) }
        }
        val index = ChapterTextIndex.build(part)
        val anchors = HashMap<String, Int>()
        part.forEachIndexed { blockIndex, block ->
            for ((anchor, target) in lookup) {
                if (target === block) anchors.putIfAbsent(anchor, index.startOffsetAtOrAfter(blockIndex))
            }
        }
        return anchors
    }

    private const val DEFAULT_MAX_CHARS = 60_000
    private const val DEFAULT_TARGET_CHARS = 30_000
}
