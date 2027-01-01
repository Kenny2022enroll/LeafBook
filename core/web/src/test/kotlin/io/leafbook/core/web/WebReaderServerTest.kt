package io.leafbook.core.web

import io.leafbook.core.common.io.Hashing
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The web reader as a reader meets it: a browser on the same network, over HTTP.
 *
 * The page, the script and the styles are the ones the app ships; the answers come from the
 * same code the phone runs.
 */
class WebReaderServerTest {

    /** The books of a folder, kept in memory. */
    private class FolderSource(val folder: File) : BookSource {
        override val label: String = "书架上的书"

        val marks = mutableMapOf<String, AnnotationsDocument>()
        val progress = mutableMapOf<String, ProgressDocument>()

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

        override suspend fun localFile(hash: String): File = fileOf(hash)

        override suspend fun cover(hash: String): Pair<ByteArray, String>? = null

        override suspend fun readProgress(hash: String): ProgressDocument? = progress[hash]

        override suspend fun writeProgress(hash: String, document: ProgressDocument) {
            progress[hash] = document
        }

        override suspend fun readMarks(hash: String): AnnotationsDocument? = marks[hash]

        override suspend fun writeMarks(hash: String, document: AnnotationsDocument) {
            marks[hash] = document
        }

        private fun fileOf(hash: String): File = folder.listFiles()!!.first { hashOf(it) == hash }

        private fun hashOf(file: File): String = Hashing.sha256(file.readBytes())
    }

    /** The files the app ships, read from the place they are built. */
    private class ShippedAssets : WebAssets {
        private val folder = File("src/main/assets/web")

        override fun read(name: String): ByteArray? {
            val file = File(folder, name)
            return if (file.isFile) file.readBytes() else null
        }
    }

    private fun folder(): File {
        val folder = File.createTempFile("leafbook-web-", "")
        folder.delete()
        folder.mkdirs()
        File(folder, "book.txt").writeText("第一章 开始\n\n正文第一段。\n")
        return folder
    }

    private fun hashOf(source: FolderSource): String =
        Hashing.sha256(File(source.folder, "book.txt").readBytes())

    /** Asks the server something, the way a browser does. */
    private fun ask(port: Int, path: String, code: String? = null, body: String? = null): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:" + port + path).openConnection() as HttpURLConnection
        if (code != null) connection.setRequestProperty("X-LeafBook-Code", code)
        if (body != null) {
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val text = (if (status < 400) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.readText().orEmpty()
        connection.disconnect()
        return status to text
    }

    @Test
    fun aBrowserGetsThePageAndTheScriptItNeeds() {
        val source = FolderSource(folder())
        val server = HttpServer(WebApi(source, ShippedAssets()), 0)
        val port = server.start()
        try {
            val (pageStatus, page) = ask(port, "/")
            assertEquals(200, pageStatus)
            assertTrue(page.contains("叶舟"), "页面要送到浏览器那里")

            val (scriptStatus, script) = ask(port, "/app.js")
            assertEquals(200, scriptStatus)
            assertTrue(script.contains("requestPairingCode"), "脚本要送到浏览器那里")

            val (styleStatus, style) = ask(port, "/app.css")
            assertEquals(200, styleStatus)
            assertTrue(style.contains("[hidden]"), "样式要送到浏览器那里")
        } finally {
            server.close()
        }
    }

    @Test
    fun thePageHasAPlaceForTheBookmarks() {
        val source = FolderSource(folder())
        val server = HttpServer(WebApi(source, ShippedAssets()), 0)
        val port = server.start()
        try {
            val (_, page) = ask(port, "/")
            assertTrue(page.contains("markList"), "页面里要有一处摆书签的地方")

            val (_, script) = ask(port, "/app.js")
            assertTrue(script.contains("renderBookmarks"), "书签要画出来")
            assertTrue(script.contains("bookmarksIn"), "放过书签的段落要标出来")
        } finally {
            server.close()
        }
    }

    @Test
    fun aPairingCodeKeepsOtherDevicesOut() {
        val source = FolderSource(folder())
        val server = HttpServer(WebApi(source, ShippedAssets()) { "AB12CD" }, 0)
        val port = server.start()
        try {
            val (refused, _) = ask(port, "/api/library")
            assertEquals(401, refused, "没有码的进不来")

            val (wrong, _) = ask(port, "/api/library", code = "WRONG1")
            assertEquals(401, wrong, "不一样的码也进不来")

            val (allowed, body) = ask(port, "/api/library", code = "ab12cd")
            assertEquals(200, allowed, "照着手机输入的码要能进")
            assertTrue(body.contains("书架"), "书架要送到浏览器那里")
        } finally {
            server.close()
        }
    }

    @Test
    fun aLineTheBrowserDrawsIsKeptWhenThePhoneChangedItsOwn() {
        val source = FolderSource(folder())
        val hash = hashOf(source)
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
        val server = HttpServer(WebApi(source, ShippedAssets()), 0)
        val port = server.start()
        try {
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
            val (status, _) = ask(port, "/api/book/" + hash + "/marks", body = body)
            assertEquals(200, status)

            val marks = source.marks[hash]?.highlights.orEmpty()
            assertEquals(2, marks.size, "两边的划线都在")
            assertTrue(marks.any { it.startChar == 10 && it.color == HighlightColor.GREEN }, "浏览器刚划的那一条也在")
        } finally {
            server.close()
        }
    }

    @Test
    fun aNoteWrittenOnThePhoneStaysWhenTheBrowserSavesItsOwn() {
        val source = FolderSource(folder())
        val hash = hashOf(source)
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
                    note = "我的笔记",
                    color = HighlightColor.YELLOW,
                    style = HighlightStyle.BACKGROUND,
                    createdAt = 100,
                    updatedAt = 100,
                ),
            ),
        )
        val server = HttpServer(WebApi(source, ShippedAssets()), 0)
        val port = server.start()
        try {
            val body = """
                {
                  "highlights": [
                    {
                      "id": 1, "bookId": 1, "chapterIndex": 0, "startChar": 0, "endChar": 5,
                      "text": "正文第一段", "note": "我的笔记", "color": "YELLOW", "style": "BACKGROUND",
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
            val (status, _) = ask(port, "/api/book/" + hash + "/marks", body = body)
            assertEquals(200, status)

            val marks = source.marks[hash]?.highlights.orEmpty()
            assertEquals(2, marks.size)
            assertEquals("我的笔记", marks.first { it.startChar == 0 }.note, "手机上写的笔记还在")
        } finally {
            server.close()
        }
    }

    @Test
    fun aLineTheBrowserTakesAwayIsTakenAwayOnThePhoneToo() {
        val source = FolderSource(folder())
        val hash = hashOf(source)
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
        val server = HttpServer(WebApi(source, ShippedAssets()), 0)
        val port = server.start()
        try {
            val body = """
                {
                  "highlights": [],
                  "bookmarks": [],
                  "baseRanges": {"0:0:5": 100},
                  "basePlaces": {}
                }
            """.trimIndent()
            val (status, _) = ask(port, "/api/book/" + hash + "/marks", body = body)
            assertEquals(200, status)

            assertTrue(source.marks[hash]?.highlights.orEmpty().isEmpty(), "手机上那一条也去掉了")
        } finally {
            server.close()
        }
    }
}
