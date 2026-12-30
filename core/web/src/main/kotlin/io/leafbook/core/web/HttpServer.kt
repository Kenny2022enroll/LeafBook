package io.leafbook.core.web

import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The web reader's own server.
 *
 * It speaks just enough HTTP for a browser on the same network: a request line, the headers
 * that matter and the answer. Android has no web server of its own, so this is a socket and a
 * small parser; what the answers say is the reader's business and lives in [WebApi].
 *
 * The server listens on the whole network, because the people who read along are on the same
 * Wi-Fi. What they may read is decided by the pairing code, and by the switch in the settings.
 */
class HttpServer(
    private val api: WebApi,
    private val port: Int = DEFAULT_PORT,
    private val workers: Int = 8,
) : Closeable {

    private var socket: ServerSocket? = null
    private var pool: ExecutorService? = null

    /** Starts listening and returns the port it listens on. */
    fun start(): Int {
        val server = ServerSocket(port, BACKLOG, InetAddress.getByName(ANY_ADDRESS))
        val threads = Executors.newFixedThreadPool(workers)
        val accept = Thread({ accept(server, threads) }, "leafbook-web")
        accept.isDaemon = true
        accept.start()
        socket = server
        pool = threads
        return server.localPort
    }

    override fun close() {
        socket?.close()
        socket = null
        pool?.shutdownNow()
        pool = null
    }

    private fun accept(server: ServerSocket, threads: ExecutorService) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: IOException) {
                if (server.isClosed) break else continue
            }
            threads.execute { serve(client) }
        }
    }

    /** Answers one request and closes the connection. */
    private fun serve(client: Socket) {
        try {
            client.soTimeout = TIMEOUT_MILLIS
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())
            val request = readRequest(input) ?: return
            val response = runBlocking { api.handle(request) }
            write(output, response)
            output.flush()
        } catch (e: Exception) {
            // A browser that walks away mid-request is ordinary; there is nothing to say.
        } finally {
            runCatching { client.close() }
        }
    }

    /** What the browser asked for, or null when the line made no sense. */
    private fun readRequest(input: BufferedInputStream): WebRequest? {
        val requestLine = readLine(input) ?: return null
        val pieces = requestLine.split(' ')
        if (pieces.size < 2) return null
        val method = pieces[0].uppercase()
        val target = pieces[1]
        var contentLength = 0
        var code: String? = null
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            when (name) {
                "content-length" -> contentLength = value.toIntOrNull() ?: 0
                CODE_HEADER -> code = value
            }
        }
        val body = if (contentLength > 0) readFully(input, contentLength) else ByteArray(0)
        val question = target.indexOf('?')
        val path = if (question < 0) target else target.substring(0, question)
        val query = if (question < 0) null else target.substring(question + 1)
        return WebRequest(method, path, query, body, code)
    }

    /** One line of the request, without the line break. */
    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val value = input.read()
            if (value < 0) return if (line.isEmpty()) null else line.toString()
            if (value == LINE_FEED) return line.toString().removeSuffix("\r")
            line.append(value.toChar())
        }
    }

    /** Exactly [count] bytes, as many as the browser sent. */
    private fun readFully(input: InputStream, count: Int): ByteArray {
        val bytes = ByteArray(count)
        var read = 0
        while (read < count) {
            val got = input.read(bytes, read, count - read)
            if (got < 0) break
            read += got
        }
        return bytes
    }

    private fun write(output: BufferedOutputStream, response: WebResponse) {
        val head = buildString {
            append("HTTP/1.1 ").append(response.status).append(' ').append(reason(response.status)).append(CRLF)
            append("Content-Type: ").append(response.contentType).append(CRLF)
            append("Content-Length: ").append(response.body.size).append(CRLF)
            append("Cache-Control: no-store").append(CRLF)
            append("Connection: close").append(CRLF)
            append(CRLF)
        }
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        output.write(response.body)
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        500 -> "Internal Server Error"
        else -> "Unknown"
    }

    companion object {
        /** The port the web reader listens on unless another one is asked for. */
        const val DEFAULT_PORT = 8137

        /** The header a device presents its pairing code in. */
        const val CODE_HEADER = "x-leafbook-code"

        private const val ANY_ADDRESS = "0.0.0.0"
        private const val BACKLOG = 16

        /** How long a connection may stay silent before it is given up on. */
        private const val TIMEOUT_MILLIS = 20_000

        private const val LINE_FEED = 10
        private const val CRLF = "\r\n"
    }
}