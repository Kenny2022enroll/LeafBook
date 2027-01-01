package io.leafbook.core.web

import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import org.junit.Test
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The server on the wire: a browser on the same network asks for the shelf and gets an answer.
 */
class HttpServerTest {

    private class OneBook : BookSource {
        override val label: String = "书架上的书"

        override suspend fun books(): List<WebBook> = listOf(
            WebBook(
                hash = "abc",
                title = "书",
                author = "",
                format = "txt",
                sizeBytes = 10,
                fileName = "book.txt",
            ),
        )

        override suspend fun bookBytes(hash: String): ByteArray = ByteArray(0)

        override suspend fun fileName(hash: String): String = "book.txt"

        override suspend fun cover(hash: String): Pair<ByteArray, String>? = null

        override suspend fun readProgress(hash: String): ProgressDocument? = null

        override suspend fun writeProgress(hash: String, document: ProgressDocument) = Unit

        override suspend fun readMarks(hash: String): AnnotationsDocument? = null

        override suspend fun writeMarks(hash: String, document: AnnotationsDocument) = Unit
    }

    /** A shelf that cannot be read, and not even with an exception. */
    private class BrokenSource : BookSource {
        override val label: String = "书架上的书"

        override suspend fun books(): List<WebBook> = throw OutOfMemoryError("手机上的内存不够了")

        override suspend fun bookBytes(hash: String): ByteArray = ByteArray(0)

        override suspend fun fileName(hash: String): String = "book.txt"

        override suspend fun cover(hash: String): Pair<ByteArray, String>? = null

        override suspend fun readProgress(hash: String): ProgressDocument? = null

        override suspend fun writeProgress(hash: String, document: ProgressDocument) = Unit

        override suspend fun readMarks(hash: String): AnnotationsDocument? = null

        override suspend fun writeMarks(hash: String, document: AnnotationsDocument) = Unit
    }

    private class FakeAssets : WebAssets {
        override fun read(name: String): ByteArray? = "<html>叶舟</html>".toByteArray()
    }

    @Test
    fun `a browser on the same network gets an answer`() {
        val server = HttpServer(WebApi(OneBook(), FakeAssets()), 0)
        val port = server.start()
        try {
            val connection = URL("http://127.0.0.1:" + port + "/api/library").openConnection() as HttpURLConnection
            assertEquals(200, connection.responseCode)
            val body = connection.inputStream.bufferedReader().readText()
            assertTrue(body.contains("书"), "书架要送到浏览器那里")
        } finally {
            server.close()
        }
    }

    @Test
    fun `the page is served as well`() {
        val server = HttpServer(WebApi(OneBook(), FakeAssets()), 0)
        val port = server.start()
        try {
            val connection = URL("http://127.0.0.1:" + port + "/").openConnection() as HttpURLConnection
            assertEquals(200, connection.responseCode)
            assertTrue(connection.inputStream.bufferedReader().readText().contains("叶舟"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a failure that is not an exception does not take the phone down`() {
        val escaped = mutableListOf<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> escaped += error }
        try {
            val server = HttpServer(WebApi(BrokenSource(), FakeAssets()), 0)
            val port = server.start()
            try {
                val failed = URL("http://127.0.0.1:" + port + "/api/library").openConnection() as HttpURLConnection
                assertEquals(500, failed.responseCode)

                // The server is still there for the next reader.
                val next = URL("http://127.0.0.1:" + port + "/").openConnection() as HttpURLConnection
                assertEquals(200, next.responseCode)
                assertTrue(
                    escaped.isEmpty(),
                    "失败不许跑到线程外面去：在安卓上那会让整个应用退出",
                )
            } finally {
                server.close()
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    @Test
    fun `a body that claims to be huge is refused`() {
        val server = HttpServer(WebApi(OneBook(), FakeAssets()), 0)
        val port = server.start()
        try {
            Socket("127.0.0.1", port).use { socket ->
                socket.getOutputStream().write(
                    ("POST /api/book/abc/progress HTTP/1.1\r\n" +
                        "Host: 127.0.0.1\r\n" +
                        "Content-Length: 999999999\r\n" +
                        "\r\n").toByteArray(),
                )
                socket.getOutputStream().flush()
                val answer = socket.getInputStream().bufferedReader().readText()
                assertTrue(answer.contains("413"), "太大的请求要挡在门外，而不是让手机去撑住它")
            }
        } finally {
            server.close()
        }
    }
}