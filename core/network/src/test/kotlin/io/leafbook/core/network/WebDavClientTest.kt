package io.leafbook.core.network

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavClientTest {
    private val server = MockWebServer()
    private val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()

    @BeforeTest
    fun setUp() {
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun client(password: String = "secret") =
        WebDavClient(server.url("/dav/leafbook/").toString(), "ada", password, http)

    private fun respond(code: Int, body: String = "", headers: Map<String, String> = emptyMap()): MockResponse =
        MockResponse().setResponseCode(code).setBody(body).apply { headers.forEach { (name, value) -> addHeader(name, value) } }

    @Test
    fun listingReadsTheMultiStatusReply() {
        server.enqueue(respond(207, MULTISTATUS))

        val entries = client().list("")

        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("/dav/leafbook/", request.path)
        assertEquals("1", request.getHeader("Depth"))
        assertTrue(request.body.readUtf8().contains("propfind"))
        assertEquals("Basic " + Base64.getEncoder().encodeToString("ada:secret".toByteArray()), request.getHeader("Authorization"))

        assertEquals(listOf("/", "/作品 一.epub", "/books"), entries.map { it.path })
        assertEquals(listOf(true, false, true), entries.map { it.isCollection })
        assertEquals(2048L, entries[1].size)
        assertEquals("\"abc\"", entries[1].etag)
        assertEquals(0L, entries[0].size, "a collection has no size")
        assertNull(entries[0].etag)
    }

    @Test
    fun listingAFolderThatIsNotThereSaysSo() {
        server.enqueue(respond(404))

        val failure = assertFailsWith<WebDavException> { client().list("") }

        assertEquals(404, failure.status)
        assertTrue(failure.isNotFound)
    }

    @Test
    fun aRefusedPasswordIsNamedAsSuch() {
        server.enqueue(respond(401))

        val failure = assertFailsWith<WebDavException> { client().list("") }

        assertTrue(failure.isUnauthorized)
        assertTrue(failure.message!!.contains("密码"))
    }

    @Test
    fun aForbiddenFolderSaysSoToo() {
        server.enqueue(respond(403))

        val failure = assertFailsWith<WebDavException> { client().list("") }

        assertEquals(403, failure.status)
        assertTrue(failure.message!!.contains("权限"))
    }

    @Test
    fun anUnreachableServerIsReportedWithoutAnHttpStatus() {
        val client = client()
        server.shutdown()

        val failure = assertFailsWith<WebDavException> { client.list("") }

        assertNull(failure.status)
        assertTrue(failure.message!!.contains("连接"))
    }

    @Test
    fun aClosedPortSaysThatThePortIsWrong() {
        val failure = assertFailsWith<WebDavException> {
            WebDavClient("http://127.0.0.1:1/dav", client = http).list("")
        }

        assertNull(failure.status)
        assertTrue(failure.message!!.contains("连接被拒绝"))
    }

    @Test
    fun uploadsCarryTheirBytesAndTheExpectedVersion() {
        server.enqueue(respond(201, headers = mapOf("ETag" to "\"v2\"")))

        val etag = client().upload("sync.json", "{\"a\":1}".toByteArray(), "application/json", ifMatch = "\"v1\"")

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/dav/leafbook/sync.json", request.path)
        assertEquals("{\"a\":1}", request.body.readUtf8())
        assertEquals("\"v1\"", request.getHeader("If-Match"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("\"v2\"", etag)
    }

    @Test
    fun aWriteThatWouldOverwriteANewerFileIsRefused() {
        server.enqueue(respond(412))

        val failure = assertFailsWith<WebDavException> { client().upload("sync.json", byteArrayOf(1), ifMatch = "\"old\"") }

        assertTrue(failure.isConflict)
        assertEquals(412, failure.status)
    }

    @Test
    fun aFileCanBeDownloadedIntoMemoryOrOntoDisk() {
        server.enqueue(respond(200, "hello"))
        server.enqueue(respond(200, "hello again"))
        val directory = kotlin.io.path.createTempDirectory("leafbook-dav").toFile()

        val bytes = client().download("sync.json")
        val target = File(directory, "down/sync.json")
        val written = client().downloadTo("sync.json", target)

        assertEquals("hello", bytes.toString(Charsets.UTF_8))
        assertEquals(11L, written)
        assertEquals("hello again", target.readText())
        directory.deleteRecursively()
    }

    @Test
    fun aMissingFileIsAnErrorForDownload() {
        server.enqueue(respond(404))

        val failure = assertFailsWith<WebDavException> { client().download("gone.json") }

        assertEquals(404, failure.status)
    }

    @Test
    fun foldersAreCreatedOneMissingLevelAtATime() {
        // The first level is there already, the second is not.
        server.enqueue(respond(207, MULTISTATUS_EXISTS))
        server.enqueue(respond(404))
        server.enqueue(respond(201))

        client().ensureDirectory("a/b")

        val checks = (1..3).map { server.takeRequest() }
        assertEquals(listOf("PROPFIND", "PROPFIND", "MKCOL"), checks.map { it.method })
        assertEquals(listOf("/dav/leafbook/a/", "/dav/leafbook/a/b/", "/dav/leafbook/a/b/"), checks.map { it.path })
    }

    @Test
    fun aFolderSomeoneElseJustCreatedIsNoFailure() {
        server.enqueue(respond(404))
        server.enqueue(respond(405))

        client().ensureDirectory("a")

        assertEquals(listOf("PROPFIND", "MKCOL"), (1..2).map { server.takeRequest().method })
    }

    @Test
    fun existenceIsOneQuestion() {
        server.enqueue(respond(207, MULTISTATUS_EXISTS))
        server.enqueue(respond(404))
        val client = client()

        assertTrue(client.exists("sync.json"))
        assertFalse(client.exists("nothing.json"))

        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("/dav/leafbook/sync.json", first.path)
        assertEquals("/dav/leafbook/nothing.json", second.path)
        assertEquals("0", first.getHeader("Depth"))
        assertEquals("0", second.getHeader("Depth"))
    }

    @Test
    fun deletingWhatIsAlreadyGoneIsFine() {
        server.enqueue(respond(204))
        server.enqueue(respond(404))
        val client = client()

        client.delete("a.json")
        client.delete("b.json")

        assertEquals("DELETE", server.takeRequest().method)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aReplyThatIsNotXmlIsRefusedInsteadOfCrashing() {
        server.enqueue(respond(207, "<html><body>login</body>"))

        val failure = assertFailsWith<WebDavException> { client().list("") }

        assertTrue(failure.message!!.contains("无法识别"))
    }

    @Test
    fun entityExpansionInAReplyIsRefused() {
        // A DTD must never be processed: this is the shape of an XXE attack on a sync client.
        server.enqueue(
            respond(
                207,
                """<?xml version="1.0"?>
                   <!DOCTYPE d:multistatus [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                   <d:multistatus xmlns:d="DAV:"><d:response><d:href>&xxe;</d:href></d:response></d:multistatus>""",
            ),
        )

        val failure = assertFailsWith<WebDavException> { client().list("") }

        assertNull(failure.status)
        assertTrue(failure.message!!.contains("无法识别"))
    }

    @Test
    fun anAddressThatIsNotAUrlIsRefusedAtOnce() {
        val failure = assertFailsWith<WebDavException> { WebDavClient("not a url", client = http) }

        assertNull(failure.status)
        assertTrue(failure.message!!.contains("有效的网址"))
    }

    @Test
    fun anEmptyAddressIsRefusedAtOnce() {
        val failure = assertFailsWith<WebDavException> { WebDavClient("   ", client = http) }

        assertTrue(failure.message!!.contains("还没有填写"))
    }

    @Test
    fun anAddressWithoutATrailingSlashStillWorks() {
        server.enqueue(respond(207, MULTISTATUS))

        WebDavClient(server.url("/dav/leafbook").toString(), "ada", "secret", http).list("")

        assertEquals("/dav/leafbook/", server.takeRequest().path)
    }

    @Test
    fun theConnectionCheckTouchesTheFolderItself() {
        server.enqueue(respond(207, MULTISTATUS))

        client().checkConnection()

        assertEquals("/dav/leafbook/", server.takeRequest().path)
    }

    // ---- addresses without a scheme ------------------------------------------------------

    @Test
    fun anAddressWithoutASchemeIsRead() {
        assertEquals("http://192.168.1.5:5006/dav/", WebDavClient.normalize("192.168.1.5:5006/dav"))
        assertEquals("https://example.com/dav/", WebDavClient.normalize("example.com/dav"))
        assertEquals("http://192.168.1.5:5006/dav/", WebDavClient.normalize("  192.168.1.5:5006/dav  "))
        assertNull(WebDavClient.normalize("not a url"))
    }

    @Test
    fun anAddressWithoutASchemeIsUsedAsItIs() {
        server.enqueue(respond(207, MULTISTATUS))
        val address = server.url("/dav/leafbook").toString().removePrefix("http://")

        val entries = WebDavClient(address, "ada", "secret", http).list("")

        assertEquals("/dav/leafbook/", server.takeRequest().path)
        assertEquals(3, entries.size)
    }

    @Test
    fun theAddressThatAnsweredIsTheOneThatIsKept() {
        server.enqueue(respond(207, MULTISTATUS))
        val address = server.url("/dav/leafbook").toString().removePrefix("http://")

        val client = WebDavClient(address, "ada", "secret", http)
        client.list("")

        assertTrue(client.activeUrl.startsWith("http://"))
    }

    @Test
    fun aBadRequestFromTheFirstSchemeIsAnsweredByTryingTheOther() {
        // A home server given without a scheme is asked in plain HTTP first. When that port
        // speaks HTTPS, it does not fail the handshake - it answers "400 Bad Request". That
        // answer must send the client to HTTPS, not to an error.
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val certificates = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()
        server.useHttps(certificates.sslSocketFactory(), false)
        server.enqueue(respond(207, MULTISTATUS))
        val trusting = OkHttpClient.Builder()
            .sslSocketFactory(certificates.sslSocketFactory(), certificates.trustManager)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        HttpsPort(server.port).use { port ->
            val client = WebDavClient("127.0.0.1:${port.number}/dav/leafbook", "ada", "secret", trusting)

            val entries = client.list("")

            assertEquals(3, entries.size)
            assertTrue(client.activeUrl.startsWith("https://"), client.activeUrl)
            assertEquals("/dav/leafbook/", server.takeRequest().path)
        }
    }

    // ---- servers that do not speak the whole WebDAV --------------------------------------

    @Test
    fun aServerThatRefusesTheRequestBodyIsAskedAgainWithoutIt() {
        server.enqueue(respond(400, "no body please"))
        server.enqueue(respond(207, MULTISTATUS))

        val entries = client().list("")

        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("PROPFIND", first.method)
        assertTrue(first.body.readUtf8().contains("propfind"))
        assertEquals("PROPFIND", second.method)
        assertEquals(0L, second.bodySize)
        assertEquals(3, entries.size)
    }

    @Test
    fun aServerWithoutWebDavIsReadThroughItsWebPage() {
        server.enqueue(respond(405, "method not allowed"))
        server.enqueue(respond(200, INDEX_PAGE))

        val entries = client().list("")

        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("PROPFIND", first.method)
        assertEquals("GET", second.method)
        assertEquals(listOf("/books", "/note.txt"), entries.map { it.path })
        assertEquals(listOf(true, false), entries.map { it.isCollection })
    }

    @Test
    fun aFolderIsMadeEvenWhenTheServerHasNoPropfind() {
        server.enqueue(respond(405, "method not allowed"))
        server.enqueue(respond(404))
        server.enqueue(respond(201))

        client().ensureDirectory("leafbook")

        val calls = (1..3).map { server.takeRequest().method }
        assertEquals(listOf("PROPFIND", "GET", "MKCOL"), calls)
    }

    @Test
    fun aRedirectedPropfindIsFollowedWithTheSameMethod() {
        server.enqueue(respond(301, headers = mapOf("Location" to "/dav/leafbook/")))
        server.enqueue(respond(207, MULTISTATUS))

        val entries = client().list("")

        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("PROPFIND", first.method)
        assertEquals("PROPFIND", second.method)
        assertEquals("/dav/leafbook/", second.path)
        assertEquals(3, entries.size)
    }

    @Test
    fun aRedirectedUploadKeepsItsBodyAndETag() {
        server.enqueue(respond(302, headers = mapOf("Location" to "/dav/leafbook/s.json")))
        server.enqueue(respond(201, headers = mapOf("ETag" to "\"v9\"")))

        val etag = client().upload("sub/s.json", "{}".toByteArray())

        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("PUT", first.method)
        assertEquals("PUT", second.method)
        assertEquals("{}", first.body.readUtf8(), "first body")
        assertEquals("{}", second.body.readUtf8(), "second headers=" + second.headers)
        assertEquals("\"v9\"", etag)
    }

    @Test
    fun aDigestChallengeIsAnswered() {
        val challenge = """Digest realm="NAS", qop="auth", nonce="abc123", opaque="xyz""""
        server.enqueue(respond(401, headers = mapOf("WWW-Authenticate" to challenge)))
        server.enqueue(respond(207, MULTISTATUS))

        val entries = client().list("")

        val first = server.takeRequest()
        val second = server.takeRequest()
        assertTrue(first.getHeader("Authorization")!!.startsWith("Basic "))
        val digest = second.getHeader("Authorization")!!
        assertTrue(digest.startsWith("Digest "), digest)
        assertTrue(digest.contains("username=\"ada\""), digest)
        assertTrue(digest.contains("realm=\"NAS\""), digest)
        assertTrue(digest.contains("nonce=\"abc123\""), digest)
        assertTrue(digest.contains("uri=\"/dav/leafbook/\""), digest)
        assertTrue(digest.contains("qop=auth"), digest)
        assertEquals(3, entries.size)
    }

    private companion object {
        val MULTISTATUS = """<?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/leafbook/</D:href>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/leafbook/%E4%BD%9C%E5%93%81%20%E4%B8%80.epub</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype/>
                    <D:getcontentlength>2048</D:getcontentlength>
                    <D:getlastmodified>Mon, 10 Nov 2025 09:30:00 GMT</D:getlastmodified>
                    <D:getetag>"abc"</D:getetag>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>books/</D:href>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                </D:propstat>
              </D:response>
            </D:multistatus>"""

        val MULTISTATUS_EXISTS = """<?xml version="1.0"?>
            <multistatus xmlns="DAV:"><response><href>/dav/leafbook/a/</href>
            <propstat><prop><resourcetype><collection/></resourcetype></prop></propstat></response></multistatus>"""

        val INDEX_PAGE = """<html><head><title>Index of /dav/leafbook</title></head><body>
            <h1>Index of /dav/leafbook</h1>
            <ul><li><a href="../">Parent Directory</a></li>
            <li><a href="books/">books/</a></li>
            <li><a href="note.txt">note.txt</a></li></ul>
            </body></html>"""
    }
}

/**
 * One port, two protocols, the way a home server's HTTPS port behaves.
 *
 * A request written in plain HTTP gets the answer nginx gives ("400 Bad Request: The plain HTTP
 * request was sent to HTTPS port"); a TLS handshake is passed through to [tls] unchanged.
 */
private class HttpsPort(private val tls: Int) : Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())

    val number: Int get() = server.localPort

    init {
        thread(isDaemon = true, name = "https-port") {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                answer(socket)
            }
        }
    }

    private fun answer(plain: Socket) = thread(isDaemon = true, name = "https-port-connection") {
        runCatching {
            plain.use {
                it.soTimeout = 5_000
                val first = it.getInputStream().read()
                if (first == 0x16) {
                    Socket(InetAddress.getLoopbackAddress(), tls).use { secure ->
                        secure.soTimeout = 5_000
                        secure.getOutputStream().write(first)
                        val up = thread(isDaemon = true) { plain.getInputStream().copyTo(secure.getOutputStream()) }
                        secure.getInputStream().copyTo(plain.getOutputStream())
                        up.join()
                    }
                } else {
                    val page = "<html><head><title>400 Bad Request</title></head><body>" +
                        "<center><h1>400 Bad Request</h1></center>" +
                        "<center>The plain HTTP request was sent to HTTPS port</center></body></html>"
                    it.getOutputStream().write(
                        ("HTTP/1.1 400 Bad Request\r\nServer: nginx\r\nContent-Type: text/html\r\n" +
                            "Content-Length: ${page.length}\r\nConnection: close\r\n\r\n$page").toByteArray(),
                    )
                }
            }
        }
    }

    override fun close() = server.close()
}
