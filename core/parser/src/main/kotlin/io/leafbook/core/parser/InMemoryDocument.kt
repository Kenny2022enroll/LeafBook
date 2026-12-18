package io.leafbook.core.parser

import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.TocEntry
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * A document whose chapters were all parsed up front (plain text, FictionBook, Markdown).
 *
 * These formats are small enough to hold in memory and have no random access worth speaking of,
 * so there is nothing to decode lazily.
 */
class InMemoryDocument(
    override val metadata: BookMetadata,
    chapters: List<Chapter>,
    override val toc: List<TocEntry>,
    private val imageResolver: ((source: String) -> ByteArray?)? = null,
    private val linkResolver: ((link: String) -> LinkTarget?)? = null,
) : BookDocument {
    private val content: List<Chapter> = chapters

    override val chapterCount: Int get() = content.size

    override val chapterTitles: List<String> by lazy { content.map { it.title } }

    override suspend fun loadChapter(index: Int): Chapter =
        content.getOrNull(index) ?: throw ParseException("Chapter ${index + 1} does not exist")

    override fun openImage(source: String): InputStream? = imageResolver?.invoke(source)?.let(::ByteArrayInputStream)

    override fun resolveTarget(link: String): LinkTarget? = linkResolver?.invoke(link)

    override fun chapterSize(index: Int): Long = content.getOrNull(index)?.charCount?.toLong() ?: 0L

    override fun close() = Unit
}
