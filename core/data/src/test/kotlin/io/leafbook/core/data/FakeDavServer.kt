package io.leafbook.core.data

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/**
 * A WebDAV server in a map: enough of PROPFIND, MKCOL, GET, PUT and DELETE for the sync to run
 * against, so that a two-device round trip can be tested without a server.
 */
class FakeDavServer {
    val server = MockWebServer()
    private val files = HashMap<String, ByteArray>()
    private val folders = HashSet<String>()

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

    /** From now on every write is refused, as a read-only share would refuse it. */
    @Volatile
    var readOnly: Boolean = false

    private fun handle(request: RecordedRequest): MockResponse {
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
                MockResponse().setResponseCode(201).addHeader("ETag", "\"v${files.size}\"")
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
        "<d:response><d:href>$path</d:href><d:propstat><d:prop><d:resourcetype/>" +
            "<d:getcontentlength>$size</d:getcontentlength></d:prop></d:propstat></d:response>"
    }
}
