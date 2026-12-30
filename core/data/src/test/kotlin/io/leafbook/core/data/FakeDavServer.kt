package io.leafbook.core.data

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * A WebDAV server in a map: enough of PROPFIND, MKCOL, GET, PUT and DELETE for the sync to run
 * against, so that a two-device round trip can be tested without a server.
 */
class FakeDavServer {
    val server = MockWebServer()
    private val files = HashMap<String, ByteArray>()
    private val folders = HashSet<String>()
    private val versions = HashMap<String, Int>()
    private val changedAt = HashMap<String, Long>()
    private val counts = HashMap<String, Int>()

    init {
        folders += "/"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handle(request)
        }
    }

    fun start() = server.start()

    fun stop() = server.shutdown()

    fun url(): String = server.url("/dav/").toString()

    fun files(): Map<String, ByteArray> = files.toMap()

    /** How many requests of one kind the server has answered. */
    fun requests(method: String): Int = counts[method] ?: 0

    /** From now on every write is refused, as a read-only share would refuse it. */
    @Volatile
    var readOnly: Boolean = false

    /**
     * How long every answer takes.
     *
     * A server that is slow is a server a test can be sure of: the sync is still at work
     * while the test does something else.
     */
    @Volatile
    var delayMillis: Long = 0

    /** How long a write takes. A slow write is what a change during a sync looks like. */
    @Volatile
    var putDelayMillis: Long = 0

    /**
     * Whether the server says when a file was last changed and what its ETag is.
     *
     * Some servers say neither, and the sync has to be careful with those: a file can change
     * without changing its length.
     */
    @Volatile
    var describesFiles: Boolean = true

    private fun handle(request: RecordedRequest): MockResponse {
        val method = request.method.orEmpty()
        counts[method] = (counts[method] ?: 0) + 1
        if (delayMillis > 0) Thread.sleep(delayMillis)
        if (method == "PUT" && putDelayMillis > 0) Thread.sleep(putDelayMillis)
        val path = request.path.orEmpty().substringBefore('?')
        val body = request.body.readByteArray()
        if (readOnly && request.method == "PUT") return MockResponse().setResponseCode(403)
        return when (request.method) {
            "PROPFIND" -> handlePropfind(path, request.getHeader("Depth"))
            "MKCOL" -> {
                folders += path
                MockResponse().setResponseCode(201)
            }
            "PUT" -> {
                files[path] = body
                val version = (versions[path] ?: 0) + 1
                versions[path] = version
                changedAt[path] = System.currentTimeMillis()
                MockResponse().setResponseCode(201).addHeader("ETag", "\"v$version\"")
            }
            "GET" -> files[path]?.let { MockResponse().setResponseCode(200).setBody(okio.Buffer().write(it)) }
                ?: MockResponse().setResponseCode(404)
            "DELETE" -> {
                if (files.remove(path) != null) MockResponse().setResponseCode(204) else MockResponse().setResponseCode(404)
            }
            else -> MockResponse().setResponseCode(405)
        }
    }

    private fun handlePropfind(path: String, depth: String?): MockResponse {
        val isFolder = path.endsWith("/")
        if (isFolder) {
            if (path !in folders) return MockResponse().setResponseCode(404)
        } else if (path !in files) {
            return MockResponse().setResponseCode(404)
        }
        val entries = StringBuilder()
        entries.append(response(path, isFolder, if (isFolder) 0 else files.getValue(path).size))
        if (depth != "0" && isFolder) {
            for (folder in folders) {
                if (folder != path && folder.startsWith(path) && folder.removePrefix(path).trim('/').contains('/').not()) {
                    entries.append(response(folder, true, 0))
                }
            }
            for (name in files.keys) {
                if (name.startsWith(path) && name.removePrefix(path).contains('/').not()) {
                    entries.append(response(name, false, files.getValue(name).size))
                }
            }
        }
        val xml = """<?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">$entries</d:multistatus>"""
        return MockResponse().setResponseCode(207).setBody(xml)
    }

    private fun response(path: String, folder: Boolean, size: Int): String = if (folder) {
        "<d:response><d:href>$path</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>"
    } else {
        val etag = if (describesFiles) "<d:getetag>\"v${versions[path] ?: 1}\"</d:getetag>" else ""
        val modified = if (describesFiles) {
            "<d:getlastmodified>${httpDate(changedAt[path] ?: 0L)}</d:getlastmodified>"
        } else {
            ""
        }
        "<d:response><d:href>$path</d:href><d:propstat><d:prop><d:resourcetype/>" +
            "<d:getcontentlength>$size</d:getcontentlength>$etag$modified</d:prop></d:propstat></d:response>"
    }

    /** The time in the form a server writes it. */
    private fun httpDate(millis: Long): String =
        DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC),
        )
}
