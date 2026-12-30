package io.leafbook.core.web

import io.leafbook.core.common.io.Hashing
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

        val response = put(api(source), "/api/book/" + hash + "/progress", "{\"chapterIndex\": 3, \"charOffset\": 120, \"percent\": 0.4}")

        assertEquals(200, response.status)
        val document = source.progress[hash]
        assertEquals(3, document?.chapterIndex)
        assertEquals(120, document?.charOffset)
        assertEquals(0.4f, document?.percent)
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
              "basedOn": 0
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
}