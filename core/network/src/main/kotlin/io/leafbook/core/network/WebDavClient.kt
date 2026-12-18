package io.leafbook.core.network

import io.leafbook.core.model.WebDavConfig
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A file or folder as the server describes it. [path] is decoded and starts with `/`. */
data class RemoteEntry(
    val path: String,
    val isCollection: Boolean,
    val size: Long = 0,
    /** Server time in epoch milliseconds, when the reply carried one. */
    val lastModified: Long? = null,
    val etag: String? = null,
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/')
}

/** A refused WebDAV request. [status] is the HTTP status, or null when the server could not be reached. */
class WebDavException(
    val status: Int?,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    /** The password or user name was refused. */
    val isUnauthorized: Boolean get() = status == 401 || status == 403

    /** The file changed on the server since it was read. */
    val isConflict: Boolean get() = status == 412

    val isNotFound: Boolean get() = status == 404

    val isOutOfSpace: Boolean get() = status == 507 || status == 413
}

/**
 * A WebDAV client for the sync folder: list, download, upload, create folders and delete.
 *
 * Only the methods sync needs are here, and each one speaks the smallest WebDAV that a Synology,
 * Nextcloud, Apache `mod_dav`, box.com or a plain nginx with the DAV module understands.
 *
 * [baseUrl] must be the folder the app may write in, with or without a trailing slash. The
 * address may be written without a scheme: `192.168.1.5:5006/dav` is read as an HTTPS address
 * first and as an HTTP one when the server turns out to speak plain HTTP.
 */
class WebDavClient(
    baseUrl: String,
    username: String = "",
    password: String = "",
    client: OkHttpClient = LeafBookHttp.client(),
) {
    // A password manager or a copy-paste adds a line break or a blank to what it fills in, and no
    // server counts those as part of a user name or a password.
    private val username: String = username.trim()
    private val password: String = password.trim()
    constructor(config: WebDavConfig, client: OkHttpClient = LeafBookHttp.client(config.allowSelfSigned)) :
        this(config.url, config.username, config.password, client)

    /**
     * Redirects are followed by [follow] rather than by OkHttp: OkHttp turns a 302 on a PUT into
     * a GET and drops its body, which would silently upload nothing, and it does not follow a
     * PROPFIND or MKCOL redirect at all. One handler that keeps the method and the body is what
     * a WebDAV client needs.
     */
    private val client: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** The addresses to try, in order. There is only one when the user wrote a scheme. */
    private val candidates: List<HttpUrl> = candidates(baseUrl)

    /** Which of the [candidates] is in use; the second one is the plain-HTTP fallback. */
    private var candidateIndex = 0

    private val base: HttpUrl get() = candidates[candidateIndex]

    /** The address that is in use now, scheme and all. It is the one that answered. */
    val activeUrl: String get() = base.toString()

    /**
     * The entries of [path] as the server lists them, the folder itself included. [path] is
     * relative to [baseUrl] and may be empty for the sync folder itself.
     */
    fun list(path: String = ""): List<RemoteEntry> = execute("list $path") {
        val (status, body) = propfind(path, depth = 1, collection = true)
        when {
            status in 200..299 ->
                WebDavXml.parseMultiStatus(body, { href -> resolve(href) }, "服务器返回的文件列表无法识别，它可能不是 WebDAV 服务，请检查服务器地址是否正确")
            // The server does not speak PROPFIND at all. A plain file server still shows the
            // folder as a web page, and that page lists the same names.
            status == 405 || status == 501 -> listThroughWebPage(path)
            else -> throw WebDavException(status, describeStatus(status, "list $path"))
        }
    }

    /** The file at [path], read into memory. For books, prefer [downloadTo]. */
    fun download(path: String): ByteArray = execute("download $path") {
        follow(request(path).get().build(), "download $path").use { response ->
            if (!response.isSuccessful) throw failure(response, "download $path")
            response.body?.bytes() ?: ByteArray(0)
        }
    }

    /** Streams the file at [path] to [target], replacing it. Returns the number of bytes written. */
    fun downloadTo(path: String, target: File): Long = execute("download $path") {
        follow(request(path).get().build(), "download $path").use { response ->
            if (!response.isSuccessful) throw failure(response, "download $path")
            val body = response.body ?: throw WebDavException(response.code, "服务器没有返回 $path 的内容")
            target.parentFile?.mkdirs()
            body.byteStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target.length()
        }
    }

    /**
     * Uploads [content] to [path]. With [ifMatch] the server refuses the write unless the file
     * there still has that ETag, which is how a sync knows it is not overwriting a change made on
     * another device. Returns the ETag the server reports for the new version, if any.
     */
    fun upload(
        path: String,
        content: ByteArray,
        contentType: String = "application/octet-stream",
        ifMatch: String? = null,
        ifNoneMatch: Boolean = false,
    ): String? = execute("upload $path") {
        send(path, content.toRequestBody(contentType.toMediaType()), ifMatch, ifNoneMatch)
    }

    /** The same as [upload] but streams [source] from disk, so that big books do not pass through memory. */
    fun upload(
        path: String,
        source: File,
        contentType: String = "application/octet-stream",
        ifMatch: String? = null,
        ifNoneMatch: Boolean = false,
    ): String? = execute("upload $path") {
        send(path, source.asRequestBody(contentType.toMediaType()), ifMatch, ifNoneMatch)
    }

    fun delete(path: String): Unit = execute("delete $path") {
        follow(request(path).delete().build(), "delete $path").use { response ->
            // Deleting what is already gone is what the caller wanted.
            if (!response.isSuccessful && response.code != 404) throw failure(response, "delete $path")
        }
    }

    /** Creates [path] and every folder above it that does not exist yet. */
    fun ensureDirectory(path: String) {
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        var current = ""
        for (segment in segments) {
            current = if (current.isEmpty()) segment else "$current/$segment"
            mkcolIfMissing(current)
        }
    }

    /** Whether [path] exists. */
    fun exists(path: String): Boolean = execute("check $path") {
        val (status, _) = propfind(path, depth = 0, collection = false)
        when {
            status in 200..299 -> true
            status == 404 -> false
            status == 405 || status == 501 -> existsThroughWebPage(path)
            else -> throw WebDavException(status, describeStatus(status, "check $path"))
        }
    }

    /** Throws when the folder cannot be reached or the credentials are refused. Used by the settings screen. */
    fun checkConnection() {
        list("")
    }

    private fun send(path: String, body: okhttp3.RequestBody, ifMatch: String?, ifNoneMatch: Boolean): String? {
        val request = request(path)
            .put(body)
            .apply {
                if (ifMatch != null) header("If-Match", ifMatch)
                if (ifNoneMatch) header("If-None-Match", "*")
            }
            .build()
        follow(request, "upload $path").use { response ->
            if (!response.isSuccessful) throw failure(response, "upload $path")
            return response.header("ETag")
        }
    }

    /**
     * Runs [initial], following redirects and answering a Digest challenge.
     *
     * OkHttp follows redirects for GET and HEAD only, so a WebDAV server that answers PROPFIND,
     * MKCOL or PUT with "301 Moved Permanently" — very common when the folder address lacks a
     * trailing slash or a reverse proxy redirects http to https — would otherwise fail outright.
     * A 401 that names `Digest` is retried once with the computation the challenge asks for.
     */
    private fun follow(initial: Request, what: String): Response {
        var request = initial
        var digestTried = false
        var hops = 0
        while (true) {
            val response = client.newCall(request).execute()
            val code = response.code
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val location = response.header("Location")
                val target = location?.let { request.url.resolve(it) }
                response.close()
                if (target == null || hops >= MAX_REDIRECTS) {
                    throw WebDavException(code, "服务器要求跳转到另一个地址，但没有给出有效的地址")
                }
                hops++
                // A redirect for a request with a body keeps the body and the method (307/308
                // require it; 301/302/303 are tolerated the same way for WebDAV).
                request = request.newBuilder().url(target).build()
                continue
            }
            if (code == 401 && !digestTried) {
                val challenge = response.header("WWW-Authenticate").orEmpty()
                if (challenge.startsWith("Digest", ignoreCase = true)) {
                    digestTried = true
                    val authorization = digestAuthorization(challenge, request.method, request.url) ?: return response
                    response.close()
                    request = request.newBuilder().header("Authorization", authorization).build()
                    continue
                }
            }
            return response
        }
    }

    /**
     * The `Authorization: Digest ...` header for a `WWW-Authenticate: Digest ...` challenge.
     *
     * Only the qop `auth` (the common one) and MD5/SHA-256 are handled; null when the challenge
     * cannot be answered, in which case the 401 is reported as usual.
     */
    private fun digestAuthorization(challenge: String, method: String, url: HttpUrl): String? {
        if (username.isEmpty() && password.isEmpty()) return null
        val realm = digestParam(challenge, "realm") ?: return null
        val nonce = digestParam(challenge, "nonce") ?: return null
        val qopRaw = digestParam(challenge, "qop")
        val qop = qopRaw?.split(',')?.map { it.trim() }?.firstOrNull { it.equals("auth", ignoreCase = true) } ?: ""
        val algorithm = digestParam(challenge, "algorithm") ?: "MD5"
        val opaque = digestParam(challenge, "opaque")
        val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val cnonce = cnonce()
        val nc = "00000001"
        fun digest(text: String): String = when {
            algorithm.equals("SHA-256", ignoreCase = true) || algorithm.equals("SHA-256-sess", ignoreCase = true) -> sha256Hex(text)
            else -> md5Hex(text)
        }
        val ha1 = digest("$username:$realm:$password")
        val ha2 = digest("$method:$path")
        val response = if (qop.isEmpty()) {
            digest("$ha1:$nonce:$ha2")
        } else {
            digest("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
        }
        return buildString {
            append("Digest ")
            append("username=\"").append(quote(username)).append("\", ")
            append("realm=\"").append(quote(realm)).append("\", ")
            append("nonce=\"").append(quote(nonce)).append("\", ")
            append("uri=\"").append(path).append("\", ")
            append("response=\"").append(response).append("\", ")
            if (qop.isNotEmpty()) {
                append("qop=").append(qop).append(", ")
                append("nc=").append(nc).append(", ")
                append("cnonce=\"").append(cnonce).append("\", ")
            }
            if (opaque != null) append("opaque=\"").append(quote(opaque)).append("\", ")
            append("algorithm=").append(algorithm)
        }
    }

    private fun digestParam(challenge: String, name: String): String? {
        val regex = Regex("""(?:^|[,\s])${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|([^,\s]+))""", RegexOption.IGNORE_CASE)
        val match = regex.find(challenge) ?: return null
        return match.groupValues[1].ifEmpty { match.groupValues[2] }.takeIf { it.isNotEmpty() }
    }

    private fun quote(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\r", "").replace("\n", "")

    private fun cnonce(): String = java.util.UUID.randomUUID().toString().replace("-", "").take(16)

    private fun md5Hex(text: String): String = hex("MD5", text)

    private fun sha256Hex(text: String): String = hex("SHA-256", text)

    private fun hex(algorithm: String, text: String): String =
        java.security.MessageDigest.getInstance(algorithm).digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * Asks the server what is in [path]. Returns the status and the body.
     *
     * A PROPFIND with a body is the standard, but a few servers refuse one that carries a body
     * and answer "400 Bad Request"; asking again without one costs nothing and is understood by
     * everybody.
     */
    private fun propfind(path: String, depth: Int, collection: Boolean): Pair<Int, String> {
        val withBody = runPropfind(path, depth, collection, withBody = true)
        if (withBody.first == 400 || withBody.first == 415) {
            return runPropfind(path, depth, collection, withBody = false)
        }
        return withBody
    }

    private fun runPropfind(path: String, depth: Int, collection: Boolean, withBody: Boolean): Pair<Int, String> {
        val builder = request(path, collection = collection).header("Depth", depth.toString())
        if (withBody) {
            builder.method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
        } else {
            builder.method("PROPFIND", null)
        }
        follow(builder.build(), "list $path").use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    /** Lists a folder that the server shows as a web page, for servers without WebDAV at all. */
    private fun listThroughWebPage(path: String): List<RemoteEntry> {
        follow(request(path, collection = true).get().build(), "list $path").use { response ->
            if (!response.isSuccessful) throw failure(response, "list $path")
            val html = response.body?.string().orEmpty()
            val entries = WebDavXml.parseHtmlIndex(html) { href -> resolve(href) }
            if (entries.isEmpty()) {
                throw WebDavException(
                    response.code,
                    "这个服务器不支持 WebDAV，网页上也没有文件列表",
                )
            }
            return entries
        }
    }

    /** Whether a path exists, asked with a plain GET because the server has no PROPFIND. */
    private fun existsThroughWebPage(path: String): Boolean {
        follow(request(path).get().build(), "check $path").use { response ->
            return when {
                response.isSuccessful -> true
                response.code == 404 -> false
                else -> throw failure(response, "check $path")
            }
        }
    }

    /** Returns true when it had to create the folder, false when it was already there. */
    private fun mkcolIfMissing(path: String): Boolean {
        val (status, _) = propfind(path, depth = 0, collection = true)
        when {
            status in 200..299 -> return false
            status == 404 -> Unit
            status == 405 || status == 501 -> {
                // No PROPFIND: a plain GET tells the same thing.
                if (existsThroughWebPage(path)) return false
            }
            else -> throw WebDavException(status, describeStatus(status, "create $path"))
        }
        val mkcol = request(path, collection = true).method("MKCOL", null).build()
        follow(mkcol, "create $path").use { response ->
            when {
                response.isSuccessful -> return true
                // Another device may have created it in the meantime; that is fine.
                response.code == 405 -> return false
                response.code == 409 -> return false
                else -> throw failure(response, "create $path")
            }
        }
    }

    private fun request(path: String, collection: Boolean = false): Request.Builder {
        val url = urlOf(path, collection) ?: throw WebDavException(null, "服务器地址不是一个有效的网址")
        val builder = Request.Builder().url(url).header("User-Agent", LeafBookHttp.USER_AGENT)
        if (username.isNotEmpty() || password.isNotEmpty()) {
            builder.header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
        }
        return builder
    }

    private fun urlOf(path: String, collection: Boolean): HttpUrl? {
        val clean = path.trim('/')
        val builder = base.newBuilder()
        if (clean.isNotEmpty()) builder.addPathSegments(clean)
        if (collection) builder.addPathSegment("")
        return builder.build()
    }

    /** Turns the `href` of a `multistatus` reply into the same shape as the paths this client takes. */
    private fun resolve(href: String): String {
        val url = when {
            href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true) -> href.toHttpUrlOrNull()
            href.startsWith("/") -> base.resolve(href)
            else -> base.resolve(href)
        } ?: return href
        // Compare decoded segments rather than text: "/dav/leafbook" must not match "/dav/leafbook2".
        val baseSegments = base.pathSegments.filter { it.isNotEmpty() }
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        val relative = if (segments.size >= baseSegments.size && segments.subList(0, baseSegments.size) == baseSegments) {
            segments.drop(baseSegments.size)
        } else {
            segments
        }
        return "/" + relative.joinToString("/")
    }

    private fun failure(response: Response, what: String): WebDavException =
        WebDavException(response.code, describeStatus(response.code, what))

    /** What the HTTP status means for a reader who typed a server address. */
    private fun describeStatus(status: Int, what: String): String = when {
        status == 401 ->
            // Without a user name and a password nothing was sent that a server could refuse.
            if (username.isEmpty() && password.isEmpty()) "服务器要求登录，请填写用户名和密码" else "用户名或密码不对"
        status == 403 -> "服务器拒绝访问这个位置，请检查账号权限"
        status == 404 -> "服务器上没有这个路径"
        status == 405 -> "服务器不接受这个请求方式（可能不是 WebDAV 服务）"
        status == 407 -> "代理服务器要求登录"
        status == 409 -> "服务器上的路径有冲突"
        status == 413 || status == 507 -> "服务器空间不足"
        status == 412 -> "服务器上的文件已经变了"
        status == 429 -> "请求太频繁，请稍后再试"
        status >= 500 -> "服务器出错了（$status）"
        else -> "服务器拒绝了这次$what（状态码 $status）"
    }

    /** What the network refused, in words the reader can act on. */
    private fun describe(error: IOException): String = when (error) {
        is SSLException ->
            "证书不被信任。可以打开设置里的「允许自签名证书」再试一次"
        is UnknownHostException -> "找不到这个地址，请检查服务器地址有没有写错"
        is SocketTimeoutException -> "连接超时，服务器没有在规定时间内回应"
        is ConnectException -> "连接被拒绝，服务器可能没有开 WebDAV，或者端口写错了"
        else -> "连不上服务器（" + (error.message ?: "网络错误") + "）"
    }

    /**
     * Runs the request and, when the address was written without a scheme, tries the other one.
     *
     * Only a protocol mismatch is worth a second try: a wrong port or a wrong host fails the same
     * way over both, and waiting for the timeout twice would only make the app feel slow. A
     * "400 Bad Request" is a mismatch too: it is what an HTTPS port answers to a request written
     * in plain HTTP, which is what happens when a home server is given as `192.168.1.5:5006` and
     * that port turns out to speak HTTPS.
     */
    private inline fun <T> execute(what: String, block: () -> T): T {
        var retried = false
        while (true) {
            try {
                return block()
            } catch (e: WebDavException) {
                val worthAnotherTry = !retried && candidates.size > 1 && e.status == 400
                if (!worthAnotherTry) throw e
                retried = true
                candidateIndex = (candidateIndex + 1) % candidates.size
            } catch (e: IOException) {
                val worthAnotherTry = !retried &&
                    candidates.size > 1 &&
                    (e is SSLException || e is ProtocolException)
                if (!worthAnotherTry) throw WebDavException(null, describe(e), e)
                retried = true
                candidateIndex = (candidateIndex + 1) % candidates.size
            }
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 5

        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()

        val PROPFIND_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:resourcetype/>
                <d:getcontentlength/>
                <d:getlastmodified/>
                <d:getetag/>
              </d:prop>
            </d:propfind>
        """.trimIndent()

        /**
         * The addresses to try. A written scheme is taken as it is; without one the app guesses:
         * a server at home is usually spoken to over plain HTTP, a server on the internet over
         * HTTPS. The other one is kept as a fallback, so that a wrong guess costs one failed
         * handshake rather than the whole connection.
         */
        private fun candidates(url: String): List<HttpUrl> {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) throw WebDavException(null, "还没有填写服务器地址")
            val hasScheme = trimmed.contains("://")
            val body = if (trimmed.endsWith("/")) trimmed else "$trimmed/"
            if (hasScheme) {
                val written = body.toHttpUrlOrNull()
                    ?: throw WebDavException(null, "服务器地址不是一个有效的网址")
                return listOf(written)
            }
            val secure = ("https://" + body).toHttpUrlOrNull()
                ?: throw WebDavException(null, "服务器地址不是一个有效的网址")
            val plain = ("http://" + body).toHttpUrlOrNull() ?: return listOf(secure)
            return if (isAtHome(secure.host)) listOf(plain, secure) else listOf(secure, plain)
        }

        /** Whether [host] names a machine on the reader's own network. */
        private fun isAtHome(host: String): Boolean {
            if (host == "localhost" || host == "::1") return true
            if (host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home")) return true
            val parts = host.split('.')
            if (parts.size != 4) return false
            val first = parts[0].toIntOrNull() ?: return false
            val second = parts[1].toIntOrNull() ?: return false
            return first == 10 || first == 127 ||
                (first == 172 && second in 16..31) ||
                (first == 192 && second == 168)
        }

        /** The address as the app will use it, or null when the address cannot be read at all. */
        fun normalize(url: String): String? = runCatching { candidates(url).first().toString() }.getOrNull()
    }
}
