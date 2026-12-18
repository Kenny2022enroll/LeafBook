package io.leafbook.core.network

import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * The one [OkHttpClient] the app uses.
 *
 * Timeouts are generous because a self-hosted WebDAV server behind a home connection can be
 * slow, and because an AI answer takes a while to be generated. There is deliberately no logging
 * interceptor: request headers carry the WebDAV password and the API key, and request bodies
 * carry book text.
 */
object LeafBookHttp {
    const val USER_AGENT = "LeafBook/0.1"

    /**
     * Builds a client. With [allowSelfSigned] the client accepts any certificate, which is what a
     * home server with a self-signed certificate needs; it is off by default and the user has to
     * ask for it explicitly.
     */
    fun client(allowSelfSigned: Boolean = false): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
        if (allowSelfSigned) {
            builder.sslSocketFactory(trustEverything(), TRUST_EVERYTHING)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    /**
     * A socket factory that trusts every certificate.
     *
     * This is only reachable through the user's own choice, and only for a server they named
     * themselves. It is the difference between "WebDAV does not work" and "WebDAV works" for the
     * many home servers that ship with a certificate nobody signed.
     */
    private fun trustEverything(): SSLSocketFactory {
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(TRUST_EVERYTHING), SecureRandom())
        return context.socketFactory
    }

    private val TRUST_EVERYTHING = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
