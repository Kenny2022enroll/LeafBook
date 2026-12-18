package io.leafbook.core.model

import io.leafbook.core.model.text.ChapterTextIndex
import kotlinx.serialization.Serializable

/** An entry of the table of contents. [level] is 0 for top-level chapters. */
data class TocEntry(
    val title: String,
    val chapterIndex: Int,
    val charOffset: Int = 0,
    val level: Int = 0,
    /**
     * Fragment identifier of the target inside its chapter. Set (and [charOffset] left at 0) when
     * the document has not loaded that chapter yet; the reader resolves it through [Chapter.anchors].
     */
    val anchor: String? = null,
)

/**
 * One unit of navigation: usually a spine item, a FB2 `<section>` or a detected TXT heading.
 *
 * Text positions inside a chapter are offsets into the stream described by [ChapterTextIndex]:
 * the text of every [ContentBlock.TextBlock] in order, joined by a single `'\n'`.
 */
data class Chapter(
    val index: Int,
    val title: String,
    val blocks: List<ContentBlock>,
    /** `id` attribute → char offset, for fragments like `chapter3.xhtml#note-12`. */
    val anchors: Map<String, Int> = emptyMap(),
    val sourceHref: String? = null,
) {
    val textIndex: ChapterTextIndex by lazy { ChapterTextIndex.build(blocks) }

    val charCount: Int get() = textIndex.charCount
}

/** A point inside a book, in chapter-relative text coordinates. */
@Serializable
data class TextLocation(
    val chapterIndex: Int,
    val charOffset: Int,
)

/** One full-text search hit. */
data class SearchResult(
    val chapterIndex: Int,
    val startChar: Int,
    val endChar: Int,
    /** A short window of text around the hit with the query in the middle. */
    val excerpt: String,
)
