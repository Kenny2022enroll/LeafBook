package io.leafbook.core.parser.cbz

import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.BookDocument
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.ParseException
import io.leafbook.core.parser.readBounded
import io.leafbook.core.parser.util.ImageSniffer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * A comic in a zip: one picture per page, pages in file-name order.
 *
 * Every page is its own chapter, which means the reader's existing navigation, progress and
 * bookmarks work unchanged – a comic is simply a book whose pages have no characters. The zip
 * stays open for random access, so a 300-page comic costs no more memory than the page shown.
 */
class CbzDocument(
    file: File,
    fallbackTitle: String = file.nameWithoutExtension,
) : BookDocument {
    private val zip: ZipFile = try {
        ZipFile(file)
    } catch (e: Exception) {
        throw ParseException("Not a readable comic archive", e)
    }

    private val pages: List<ZipEntry> = try {
        zip.entries()
            .asSequence()
            .filter { !it.isDirectory && isPageName(it.name) }
            .sortedWith(PAGE_ORDER)
            .toList()
    } catch (e: Exception) {
        runCatching { zip.close() }
        throw ParseException("The comic archive could not be read", e)
    }

    private val entryByName: Map<String, ZipEntry> = pages.associateBy { it.name }

    override val metadata: BookMetadata
    override val toc: List<TocEntry>
    override val chapterTitles: List<String>

    override val chapterCount: Int get() = pages.size

    init {
        if (pages.isEmpty()) {
            runCatching { zip.close() }
            throw ParseException("这本漫画里没有图片")
        }
        val titles = pages.map { pageTitle(it.name) }
        chapterTitles = titles
        toc = titles.mapIndexed { index, title -> TocEntry(title, index) }
        metadata = BookMetadata(
            title = fallbackTitle,
            format = BookFormat.CBZ,
            chapterCount = pages.size,
            chapterSizes = pages.map { if (it.size > 0) it.size else 0L },
            cover = readCover(),
        )
    }

    override suspend fun loadChapter(index: Int): Chapter {
        val page = pages.getOrNull(index) ?: throw ParseException("这一页不存在")
        return Chapter(
            index = index,
            title = pageTitle(page.name),
            blocks = listOf(ContentBlock.ImageBlock(source = page.name, alt = pageTitle(page.name))),
            sourceHref = page.name,
        )
    }

    override fun openImage(source: String): InputStream? {
        val entry = entryByName[source] ?: return null
        return try {
            zip.getInputStream(entry).use { readBounded(it) }.let(::ByteArrayInputStream)
        } catch (e: Exception) {
            null
        }
    }

    override fun resolveTarget(link: String): LinkTarget? = null

    override fun chapterSize(index: Int): Long = pages.getOrNull(index)?.size ?: 0L

    override fun close() {
        runCatching { zip.close() }
    }

    /** The first page, when it is small enough to serve as a shelf cover. */
    private fun readCover(): ByteArray? {
        val first = pages.firstOrNull() ?: return null
        return try {
            if (first.size > MAX_COVER_BYTES) return null
            val bytes = zip.getInputStream(first).use { readBounded(it, MAX_COVER_BYTES.toInt()) }
            if (ImageSniffer.isBitmap(bytes)) bytes else null
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        const val MAX_COVER_BYTES = 2L * 1024 * 1024
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif")

        fun isPageName(name: String): Boolean {
            if (name.startsWith("__MACOSX/") || name.substringAfterLast('/').startsWith(".")) return false
            return name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
        }

        fun pageTitle(name: String): String =
            name.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { name.substringAfterLast('/') }

        /**
         * File-name order with numbers compared as numbers, so `page10` follows `page9` instead of
         * `page1`, which is how comic archives are usually named.
         */
        val PAGE_ORDER = Comparator<ZipEntry> { a, b -> naturalCompare(a.name, b.name) }

        fun naturalCompare(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                val ca = a[i]
                val cb = b[j]
                if (ca.isDigit() && cb.isDigit()) {
                    var endA = i
                    while (endA < a.length && a[endA].isDigit()) endA++
                    var endB = j
                    while (endB < b.length && b[endB].isDigit()) endB++
                    val numberA = a.substring(i, endA).trimStart('0')
                    val numberB = b.substring(j, endB).trimStart('0')
                    val byLength = numberA.length.compareTo(numberB.length)
                    if (byLength != 0) return byLength
                    val byValue = numberA.compareTo(numberB)
                    if (byValue != 0) return byValue
                    i = endA
                    j = endB
                } else {
                    val byChar = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                    if (byChar != 0) return byChar
                    i++
                    j++
                }
            }
            return (a.length - i).compareTo(b.length - j)
        }
    }
}
