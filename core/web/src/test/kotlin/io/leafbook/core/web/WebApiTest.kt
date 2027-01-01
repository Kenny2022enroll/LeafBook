package io.leafbook.core.web

import io.leafbook.core.common.io.Hashing
import io.leafbook.core.model.BookMeasure
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.parser.BookDocumentFactory
import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The web reader seen from outside: the shelf, a chapter, and what is written back.
 */
class WebApiTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The books of a folder, kept in memory: what the phone's shelf looks like to a reader. */
    private class FolderSource(val folder: File) : BookSource {
        override val label: String = "书架上的书"

        val progress = mutableMapOf<String, ProgressDocument>()
        val marks = mutableMapOf<String, AnnotationsDocument>()

        override suspend fun books(): List<WebBook> = folder.listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name }
            ?.map { file ->
                WebBook(
                    hash = hashOf(file),
                    title = file.nameWithoutExtension,
                    author = "",
                    format = "txt",
                    sizeBytes = file.length(),
                    fileName = file.name,
                    totalChars = file.length(),
                )
            }
            .orEmpty()

        override suspend fun bookBytes(hash: String): ByteArray = fileOf(hash).readBytes()

        override suspend fun fileName(hash: String): String = fileOf(hash).name

        override suspend fun localFile(hash: String): File? = fileOf(hash)

        override suspend fun cover(hash: String): Pair<ByteArray, String>? = null

        override suspend fun readProgress(hash: String): ProgressDocument? = progress[hash]

        override suspend fun writeProgress(hash: String, document: ProgressDocument) {
            progress[hash] = document
        }

        override suspend fun readMarks(hash: String): AnnotationsDocument? = marks[hash]

        override suspend fun writeMarks(hash: String, document: AnnotationsDocument) {
            marks[hash] = document
        }

        private fun fileOf(hash: String): File =
            folder.listFiles()!!.first { hashOf(it) == hash }

        private fun hashOf(file: File): String = Hashing.sha256(file.readBytes())
    }

    /** The three files the browser needs, without an Android runtime in the way. */
    private class FakeAssets : WebAssets {
        override fun read(name: String): ByteArray? = when (name) {
            "index.html" -> "<html><title>叶舟</title></html>".toByteArray()
            "app.css" -> "body{}".toByteArray()
            "app.js" -> "// js".toByteArray()
            else -> null
        }
    }

    private fun folder(): File {
        val folder = File.createTempFile("leafbook-web-", "")
        folder.delete()
        folder.mkdirs()
        return folder
    }

    private fun source(): FolderSource {
        val folder = folder()
        File(folder, "book.txt").writeText("第一章 开始\n\n正文第一段。\n")
        return FolderSource(folder)
    }

    private fun api(source: FolderSource, code: String = "") = WebApi(source, FakeAssets()) { code }

    private fun get(api: WebApi, path: String, code: String? = null) = runBlocking {
        api.handle(WebRequest("GET", path, code = code))
    }

    private fun put(api: WebApi, path: String, body: String) = runBlocking {
        api.handle(WebRequest("PUT", path, body = body.toByteArray()))
    }

    @Test
    fun `the shelf lists the books`() {
        val source = source()

        val response = get(api(source), "/api/library")

        assertEquals(200, response.status)
        val payload = json.decodeFromString(LibraryPayload.serializer(), response.body.toString(Charsets.UTF_8))
        assertEquals(1, payload.books.size)
        assertEquals("book", payload.books[0].title)
        assertEquals(Hashing.sha256(File(source.folder, "book.txt").readBytes()), payload.books[0].hash)
    }

    @Test
    fun `a chapter is served with the text of the book`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())

        val book = get(api(source), "/api/book/" + hash)
        val payload = json.decodeFromString(BookPayload.serializer(), book.body.toString(Charsets.UTF_8))
        assertTrue(payload.chapterCount >= 1, "书里至少要有一章")

        var text = ""
        for (index in 0 until payload.chapterCount) {
            val chapter = get(api(source), "/api/book/" + hash + "/chapter/" + index)
            val blocks = json.decodeFromString(ChapterPayload.serializer(), chapter.body.toString(Charsets.UTF_8))
            text += blocks.blocks.map { it.text }.joinToString("")
            assertTrue(blocks.blocks.isNotEmpty(), "每一章都要有内容")
        }
        assertTrue(text.contains("正文第一段"), "正文要送到浏览器那里")
    }

    @Test
    fun `the reading position is written back`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())

        val response = put(api(source), "/api/book/" + hash + "/progress", "{\"chapterIndex\": 0, \"charOffset\": 5, \"percent\": 0.4}")

        assertEquals(200, response.status)
        val document = source.progress[hash]
        assertEquals(0, document?.chapterIndex)
        assertEquals(5, document?.charOffset)
        // The phone counts the position itself: the share the browser reported is not taken
        // for the truth.
        assertTrue(document?.percent != 0.4f, "浏览器报的数字被照抄了")
    }

    @Test
    fun `a position older than the one on the phone does not take its place`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())
        // The phone holds a position that is newer than anything the browser can report.
        source.progress[hash] = ProgressDocument(
            bookHash = hash,
            chapterIndex = 9,
            charOffset = 900,
            percent = 0.9f,
            updatedAt = System.currentTimeMillis() + 60_000,
        )

        val response = put(api(source), "/api/book/" + hash + "/progress", "{\"chapterIndex\": 3, \"charOffset\": 120, \"percent\": 0.4}")

        assertEquals(200, response.status)
        assertEquals(9, source.progress[hash]?.chapterIndex, "旧的位置把新的盖掉了")
        assertEquals(900, source.progress[hash]?.charOffset)
    }

    @Test
    fun `the book says how it is counted, and the phone counts the position itself`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())

        val book = get(api(source), "/api/book/" + hash)
        val payload = json.decodeFromString(BookPayload.serializer(), book.body.toString(Charsets.UTF_8))
        assertEquals(payload.chapterCount, payload.basis.charsBefore.size, "每一章都要说得出前面有多少字")
        assertTrue(payload.basis.totalChars > 0, "全书有多少字也要说得清")

        // The browser reports a position and a share of its own; the phone counts the position
        // itself, so that both say the same thing.
        put(api(source), "/api/book/" + hash + "/progress", "{\"chapterIndex\": 0, \"charOffset\": 5, \"percent\": 0.99}")

        val stored = source.progress[hash]!!
        assertTrue(stored.percent < 0.99f, "浏览器报的数字被照抄了")

        // The number the phone wrote is the number the app itself would write.
        val file = File(source.folder, "book.txt")
        val document = BookDocumentFactory.open(file, fileName = "book.txt")
        try {
            val sizes = document.metadata.chapterSizes.takeIf { it.size == document.chapterCount }
                ?: List(document.chapterCount) { document.chapterSize(it) }
            val measure = BookMeasure(sizes, totalChars = file.length(), pageMeasured = false)
            assertEquals(
                measure.fraction(0, 5),
                stored.percent,
                0.0001f,
                "手机和浏览器算的不是同一个数",
            )
        } finally {
            document.close()
        }
    }

    @Test
    fun `the marks are written back`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())

        val body = """
            {
              "highlights": [
                {
                  "id": 1, "bookId": 0, "chapterIndex": 0, "startChar": 2, "endChar": 6,
                  "text": "正文第一段", "note": "", "color": "GREEN", "style": "BACKGROUND",
                  "createdAt": 10, "updatedAt": 10
                }
              ],
              "bookmarks": [],
              "baseRanges": {},
              "basePlaces": {}
            }
        """.trimIndent()
        val response = put(api(source), "/api/book/" + hash + "/marks", body)

        assertEquals(200, response.status)
        val document = source.marks[hash]
        assertEquals(1, document?.highlights?.size)
        assertEquals("正文第一段", document?.highlights?.get(0)?.text)
        assertEquals("GREEN", document?.highlights?.get(0)?.color?.name)
    }

    @Test
    fun `the page itself is served`() {
        val response = get(api(source()), "/")

        assertEquals(200, response.status)
        assertTrue(response.body.toString(Charsets.UTF_8).contains("叶舟"), "页面要送到浏览器那里")
    }

    @Test
    fun `a pairing code keeps other devices out`() {
        val source = source()
        val api = api(source, code = "ABC123")

        val refused = get(api, "/api/library")
        assertEquals(401, refused.status)

        val allowed = get(api, "/api/library", code = "ABC123")
        assertEquals(200, allowed.status)
    }

    @Test
    fun `a pairing code is read the way a person reads it`() {
        val source = source()
        val api = api(source, code = "ABC123")

        val lowerCase = get(api, "/api/library", code = "abc123")
        assertEquals(200, lowerCase.status, "大小写不算")

        val withSpaces = get(api, "/api/library", code = " ABC 123 ")
        assertEquals(200, withSpaces.status, "两边的空格不算")

        val wrong = get(api, "/api/library", code = "ABC124")
        assertEquals(401, wrong.status, "不一样的码进不来")
    }

    @Test
    fun `a line the browser draws is kept even when the phone changed its own`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())
        // The phone already had a line of its own before the browser looked.
        source.marks[hash] = AnnotationsDocument(
            updatedAt = 100,
            bookHash = hash,
            highlights = listOf(
                Highlight(
                    id = 1,
                    bookId = 1,
                    chapterIndex = 0,
                    startChar = 0,
                    endChar = 5,
                    text = "正文第一段",
                    color = HighlightColor.YELLOW,
                    style = HighlightStyle.BACKGROUND,
                    createdAt = 100,
                    updatedAt = 100,
                ),
            ),
        )

        val body = """
            {
              "highlights": [
                {
                  "id": 1, "bookId": 1, "chapterIndex": 0, "startChar": 0, "endChar": 5,
                  "text": "正文第一段", "note": "", "color": "YELLOW", "style": "BACKGROUND",
                  "createdAt": 100, "updatedAt": 100
                },
                {
                  "id": 2, "bookId": 0, "chapterIndex": 0, "startChar": 10, "endChar": 16,
                  "text": "另一段", "note": "", "color": "GREEN", "style": "BACKGROUND",
                  "createdAt": 200, "updatedAt": 200
                }
              ],
              "bookmarks": [],
              "baseRanges": {"0:0:5": 100},
              "basePlaces": {}
            }
        """.trimIndent()
        val response = put(api(source), "/api/book/" + hash + "/marks", body)

        assertEquals(200, response.status)
        val document = source.marks[hash]
        assertEquals(2, document?.highlights?.size, "两边的划线都在")
        assertTrue(
            document?.highlights.orEmpty().any { it.startChar == 10 && it.color == HighlightColor.GREEN },
            "浏览器刚划的那一条也在",
        )
    }

    @Test
    fun `a line the browser takes away is taken away on the phone too`() {
        val source = source()
        val hash = Hashing.sha256(File(source.folder, "book.txt").readBytes())
        source.marks[hash] = AnnotationsDocument(
            updatedAt = 100,
            bookHash = hash,
            highlights = listOf(
                Highlight(
                    id = 1,
                    bookId = 1,
                    chapterIndex = 0,
                    startChar = 0,
                    endChar = 5,
                    text = "正文第一段",
                    color = HighlightColor.YELLOW,
                    style = HighlightStyle.BACKGROUND,
                    createdAt = 100,
                    updatedAt = 100,
                ),
            ),
        )

        val body = """
            {
              "highlights": [],
              "bookmarks": [],
              "baseRanges": {"0:0:5": 100},
              "basePlaces": {}
            }
        """.trimIndent()
        put(api(source), "/api/book/" + hash + "/marks", body)

        assertTrue(source.marks[hash]?.highlights.orEmpty().isEmpty(), "手机上那一条也去掉了")
    }
}