package io.leafbook.core.web

import io.leafbook.core.model.BookMeasure
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.ReaderThemes
import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import io.leafbook.core.sync.SyncMerge
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URLDecoder

/**
 * What a browser asked for.
 */
data class WebRequest(
    val method: String,
    val path: String,
    val query: String? = null,
    val body: ByteArray = ByteArray(0),
    /** The pairing code the device presented, when there is one. */
    val code: String? = null,
)

/**
 * What the browser gets back.
 */
data class WebResponse(
    val status: Int,
    val contentType: String,
    val body: ByteArray,
)

/**
 * The web reader as a set of answers, without a socket in sight.
 *
 * It hands the books of the source to a browser and takes the reading position and the marks
 * back. The transport is somebody else's business: the phone's own server speaks HTTP, and a
 * test can ask questions without opening a port at all.
 */
class WebApi(
    private val source: BookSource,
    private val assets: WebAssets,
    /** The code a device has to present; empty when the network may come in uninvited. */
    private val pairingCode: () -> String = { "" },
) {

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
    private val documents = DocumentCache(source)

    /** What is known about the books, so that the source is not asked again for nothing. */
    private val knownBooks = HashMap<String, WebBook>()

    /** How far into a book a position is, by book: kept so that it is not built again. */
    private val measures = HashMap<String, BookMeasure>()

    /** The answer to [request]. */
    suspend fun handle(request: WebRequest): WebResponse {
        return try {
            if (request.path.startsWith("/api/")) api(request) else static(request.path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A failure that is not an exception - not enough memory, a class that is
            // not there - is answered like any other failure. Left alone it would reach
            // the thread that asked, and on Android that takes the whole app down: a
            // reader in a browser must never be able to do that to the phone.
            error(500, e.message ?: e.javaClass.simpleName)
        }
    }

    /** Closes the books that are open. */
    fun close() = documents.close()

    // ---- the requests -----------------------------------------------------------------------

    private suspend fun api(request: WebRequest): WebResponse {
        val code = pairingCode()
        // The code is written down by a person, so it is compared the way a person reads it:
        // spaces and capitals make no difference.
        if (code.isNotEmpty() && !sameCode(request.code, code)) {
            return error(401, "请先输入配对码")
        }
        val segments = request.path.removePrefix("/api/").split('/')
            .filter { it.isNotEmpty() }
            .map { decode(it) }
        return when {
            segments.size == 1 && segments[0] == "library" -> library()
            segments.size >= 2 && segments[0] == "book" -> book(request, segments.drop(1))
            else -> error(404, "没有这个地址")
        }
    }

    /**
     * Whether two codes are the same code.
     *
     * A person who writes the code down may leave a space in it or type it in small letters;
     * neither is a different code.
     */
    private fun sameCode(given: String?, expected: String): Boolean {
        if (given == null) return false
        fun plain(text: String) = text.filterNot { it.isWhitespace() }
        return plain(given).equals(plain(expected), ignoreCase = true)
    }

    /** The page and the two files it needs. */
    private fun static(path: String): WebResponse {
        val name = when (path) {
            "/", "" -> "index.html"
            "/app.css" -> "app.css"
            "/app.js" -> "app.js"
            else -> null
        } ?: return error(404, "没有这个页面")
        val bytes = assets.read(name) ?: return error(404, "没有这个页面")
        val kind = when (name) {
            "index.html" -> "text/html; charset=utf-8"
            "app.css" -> "text/css; charset=utf-8"
            else -> "application/javascript; charset=utf-8"
        }
        return WebResponse(200, kind, bytes)
    }

    private suspend fun library(): WebResponse {
        val summaries = source.books().map { book ->
            knownBooks[book.hash] = book
            val progress = source.readProgress(book.hash)
            BookSummary(
                hash = book.hash,
                title = book.title,
                author = book.author,
                format = book.format,
                sizeBytes = book.sizeBytes,
                chapterCount = book.chapterCount,
                hasCover = source.coverKind(book.hash) != null,
                progress = progress?.percent ?: 0f,
                isFinished = progress?.isFinished ?: false,
            )
        }
        return json(LibraryPayload(source.label, summaries))
    }

    private suspend fun book(request: WebRequest, rest: List<String>): WebResponse = when {
        rest.size == 1 -> bookInfo(rest[0])
        rest.size == 2 -> when (rest[1]) {
            "progress" -> progress(request, rest[0])
            "marks" -> marks(request, rest[0])
            "cover" -> cover(rest[0])
            "image" -> image(rest[0], queryValue(request.query, "src"))
            else -> error(404, "没有这个地址")
        }
        rest.size == 3 && rest[1] == "chapter" -> {
            val index = rest[2].toIntOrNull()
            if (index == null) error(404, "没有这一章") else chapter(rest[0], index)
        }
        else -> error(404, "没有这个地址")
    }

    /** What the reader needs to know about a book before it opens it. */
    private suspend fun bookInfo(hash: String): WebResponse {
        val document = documents.document(hash)
        val summary = summaryOf(hash)
        val payload = BookPayload(
            hash = hash,
            title = summary?.title?.takeIf { it.isNotBlank() } ?: document.metadata.title,
            author = summary?.author?.takeIf { it.isNotBlank() } ?: document.metadata.author,
            format = summary?.format ?: document.metadata.format.name,
            chapterCount = document.chapterCount,
            chapters = document.chapterTitles.mapIndexed { index, title -> ChapterSummary(index, title) },
            toc = document.toc.map { TocEntryPayload(it.title, it.chapterIndex, it.charOffset, it.level) },
            themes = themes(),
            basis = basisOf(hash, document.chapterCount),
        )
        return json(payload)
    }

    /** One chapter, with its paragraphs and the place each paragraph begins at. */
    private suspend fun chapter(hash: String, index: Int): WebResponse {
        val document = documents.document(hash)
        if (index < 0 || index >= document.chapterCount) {
            return error(404, "没有这一章")
        }
        val chapter = document.loadChapter(index)
        val textIndex = chapter.textIndex
        val starts = HashMap<Int, Int>()
        for (ordinal in 0 until textIndex.textBlockCount) {
            starts[textIndex.blockIndexOf(ordinal)] = textIndex.startOfTextBlock(ordinal)
        }
        val blocks = chapter.blocks.mapIndexed { position, block ->
            when (block) {
                is ContentBlock.TextBlock -> BlockPayload(
                    type = "text",
                    text = block.text,
                    offset = starts[position] ?: 0,
                    style = block.style.name,
                    spans = block.spans.map {
                        SpanPayload(it.start, it.end, it.styles.map { style -> style.name }, it.link, it.note)
                    },
                )
                is ContentBlock.ImageBlock -> BlockPayload(
                    type = "image",
                    src = block.source,
                    alt = block.alt.orEmpty(),
                    width = block.width ?: 0,
                    height = block.height ?: 0,
                )
                ContentBlock.DividerBlock -> BlockPayload(type = "divider")
            }
        }
        return json(ChapterPayload(index, chapter.title, chapter.charCount, blocks))
    }

    /** One picture of a book. */
    private suspend fun image(hash: String, source: String?): WebResponse {
        if (source.isNullOrEmpty()) {
            return error(400, "没有说清要哪幅图")
        }
        val stream = documents.image(hash, source) ?: return error(404, "找不到这幅图")
        return stream.use { WebResponse(200, BookFiles.contentTypeOf(source), it.readBytes()) }
    }

    /** The cover of a book. */
    private suspend fun cover(hash: String): WebResponse {
        val cover = source.cover(hash) ?: return error(404, "这本书没有封面")
        return WebResponse(200, cover.second, cover.first)
    }

    /** Where the reader stopped. */
    private suspend fun progress(request: WebRequest, hash: String): WebResponse {
        return when (request.method) {
            "GET" -> json(progressPayload(source.readProgress(hash)))
            "PUT" -> {
                val parsed = json.decodeFromString(ProgressRequest.serializer(), request.body.toString(Charsets.UTF_8))
                // A position that points nowhere is not a position: it is put back to
                // where it can be read.
                val chapterIndex = parsed.chapterIndex.coerceAtLeast(0)
                val charOffset = parsed.charOffset.coerceAtLeast(0)
                val incoming = ProgressDocument(
                    bookHash = hash,
                    chapterIndex = chapterIndex,
                    charOffset = charOffset,
                    // The phone counts the position itself: a browser that is older counts the
                    // chapters instead of the characters, and the two would not agree.
                    percent = measureOf(hash)?.fraction(chapterIndex, charOffset)
                        ?: parsed.percent.coerceIn(0f, 1f),
                    updatedAt = System.currentTimeMillis(),
                    isFinished = parsed.isFinished,
                )
                val remote = source.readProgress(hash)
                // The position that was written last is the one that is kept.
                val newerOnServer = remote != null && remote.updatedAt > incoming.updatedAt
                if (!newerOnServer) source.writeProgress(hash, incoming)
                json(progressPayload(remote?.takeIf { newerOnServer } ?: incoming))
            }
            else -> error(405, "这个地址不接受这个方法")
        }
    }

    /** The marks of a book. */
    private suspend fun marks(request: WebRequest, hash: String): WebResponse {
        return when (request.method) {
            "GET" -> json(marksPayload(source.readMarks(hash)))
            "PUT" -> {
                val parsed = json.decodeFromString(MarksRequest.serializer(), request.body.toString(Charsets.UTF_8))
                val remote = source.readMarks(hash)
                val highlights = SyncMerge.mergeHighlights(
                    parsed.baseRanges,
                    remote?.highlights.orEmpty(),
                    parsed.highlights,
                )
                val bookmarks = SyncMerge.mergeBookmarks(
                    parsed.basePlaces,
                    remote?.bookmarks.orEmpty(),
                    parsed.bookmarks,
                )
                val document = AnnotationsDocument(
                    updatedAt = maxOf(remote?.updatedAt ?: 0, System.currentTimeMillis()),
                    bookHash = hash,
                    highlights = highlights,
                    bookmarks = bookmarks,
                )
                source.writeMarks(hash, document)
                json(marksPayload(document))
            }
            else -> error(405, "这个地址不接受这个方法")
        }
    }

    // ---- the answers -------------------------------------------------------------------------

    /**
     * How the browser counts a position in the book with [hash].
     *
     * The measure is built from the numbers the app builds its own from - the size of every
     * chapter and the number of characters in the book - so that the browser and the phone
     * say the same thing about how far the reader has come.
     */
    private suspend fun basisOf(hash: String, chapterCount: Int): ProgressBasis {
        val book = summaryOf(hash) ?: return ProgressBasis()
        val measure = measureOf(hash) ?: return ProgressBasis()
        return ProgressBasis(
            charsBefore = (0 until chapterCount).map { measure.charsBefore(it).toLong() },
            totalChars = measure.totalChars.toLong(),
            countedInPages = book.countedInPages,
        )
    }

    /** The measure of the book with [hash]: how far into it a position is, in characters. */
    private suspend fun measureOf(hash: String): BookMeasure? {
        measures[hash]?.let { return it }
        val book = summaryOf(hash) ?: return null
        return try {
            val document = documents.document(hash)
            val count = document.chapterCount
            // The same numbers the app uses: the sizes the parser knows, or the size of every
            // chapter when it does not know them.
            val sizes = document.metadata.chapterSizes.takeIf { it.size == count }
                ?: List(count) { document.chapterSize(it) }
            val measure = BookMeasure(sizes, book.totalChars, pageMeasured = book.countedInPages)
            measures[hash] = measure
            measure
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A book that cannot be opened cannot be counted: the position is still kept, and
            // the share of it is the one the browser reported.
            null
        }
    }

    /** What is known about a book, remembered so that the source is not asked again. */
    private suspend fun summaryOf(hash: String): WebBook? {
        knownBooks[hash]?.let { return it }
        val book = source.books().firstOrNull { it.hash == hash } ?: return null
        knownBooks[hash] = book
        return book
    }

    private fun progressPayload(document: ProgressDocument?): ProgressPayload = ProgressPayload(
        chapterIndex = document?.chapterIndex ?: 0,
        charOffset = document?.charOffset ?: 0,
        percent = document?.percent ?: 0f,
        updatedAt = document?.updatedAt ?: 0,
        isFinished = document?.isFinished ?: false,
    )

    private fun marksPayload(document: AnnotationsDocument?): MarksPayload = MarksPayload(
        highlights = document?.highlights.orEmpty(),
        bookmarks = document?.bookmarks.orEmpty(),
        updatedAt = document?.updatedAt ?: 0,
    )

    /** The paper themes of the app, in the colours the app uses. */
    private fun themes(): List<ThemePayload> = ReaderThemes.builtIns.map { theme ->
        ThemePayload(
            id = theme.id,
            background = cssColor(theme.background),
            text = cssColor(theme.text),
            secondary = cssColor(theme.secondaryText),
            isDark = theme.isDark,
        )
    }

    /** A colour of the app as the browser writes it. */
    private fun cssColor(argb: Long): String = "#%06X".format(argb and 0xFFFFFF)

    /** The answer, written as JSON. */
    private inline fun <reified T> json(payload: T): WebResponse {
        val text = json.encodeToString(payload)
        return WebResponse(200, JSON, text.toByteArray(Charsets.UTF_8))
    }

    private fun error(status: Int, message: String): WebResponse {
        // The answer to a failure must not need the machinery that may have just failed:
        // the body is written by hand, so that a serializer that is not there cannot take
        // the failure down with it.
        val text = "{\"error\":" + quote(message) + "}"
        return WebResponse(status, JSON, text.toByteArray(Charsets.UTF_8))
    }

    /** A text as a JSON string, with the characters that would break it escaped. */
    private fun quote(text: String): String {
        val out = StringBuilder("\"")
        for (char in text) {
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char < ' ') out.append("\\u%04x".format(char.code)) else out.append(char)
            }
        }
        return out.append('"').toString()
    }

    /** A value out of the query of a request. */
    private fun queryValue(query: String?, name: String): String? {
        if (query.isNullOrEmpty()) return null
        for (part in query.split('&')) {
            val pieces = part.split('=', limit = 2)
            if (pieces.size == 2 && pieces[0] == name) return decode(pieces[1])
        }
        return null
    }

    /** A piece of a request that was written in percent-encoding. */
    private fun decode(value: String): String = try {
        URLDecoder.decode(value, Charsets.UTF_8)
    } catch (e: IllegalArgumentException) {
        value
    }

    private companion object {
        const val JSON = "application/json; charset=utf-8"
    }
}
