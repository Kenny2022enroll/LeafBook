package io.leafbook.core.network

import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Reads the `multistatus` document a WebDAV server answers a PROPFIND with.
 *
 * Namespaces are ignored on purpose: servers spell them `D:`, `d:`, `dav:` and sometimes leave out
 * the prefix altogether, and the element names below are unambiguous in every case.
 *
 * The replies are untrusted – they come from whatever server the user typed in – so DTDs and
 * entities are refused outright. A pull parser never resolves them, but a reply that carries them
 * is either not WebDAV or hostile, and saying so beats a bare parse failure.
 *
 * The reply is read with a pull parser, as dav4jvm and the other Android WebDAV clients do. It is
 * the app's own `kxml2` on a JVM and the system's on Android; neither goes through the
 * `javax.xml.parsers` factories, which some Android builds refuse with an
 * `UnsupportedOperationException` however they are configured.
 */
internal object WebDavXml {
    /** The links of an index page. The page is written by a file server, not by us. */
    private val HREF = Regex("""<a\s[^>]*href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    fun parseMultiStatus(xml: String, resolveHref: (String) -> String, failureMessage: String): List<RemoteEntry> {
        // DTDs and entities are refused before parsing: a WebDAV reply has neither, and a reply that
        // carries them is either not WebDAV or hostile. Saying so beats the generic message.
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) {
            throw WebDavException(null, "$failureMessage（原因：响应包含 DOCTYPE 或 ENTITY 声明，已拒绝解析）")
        }
        val entries = ArrayList<RemoteEntry>()
        try {
            val parser = newParser()
            parser.setInput(StringReader(xml))
            var event = parser.eventType
            // Only the root and its children are of interest; a reply that ends before the root is
            // closed was cut short.
            while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == 1)) {
                if (event == XmlPullParser.START_TAG && parser.depth == 2 && parser.name == "response") {
                    readEntry(parser, resolveHref)?.let { entries += it }
                }
                event = parser.next()
            }
            if (event == XmlPullParser.END_DOCUMENT) throw cutShort(parser)
        } catch (e: Exception) {
            throw WebDavException(null, "$failureMessage（解析错误：${e.javaClass.simpleName}: ${e.message})", e)
        }

        return entries
    }

    /**
     * A namespace-aware pull parser.
     *
     * The factory is asked first: on a phone it returns the system's parser. A plain JVM unit test
     * without Robolectric gets the stub from android.jar instead, which throws "not mocked", so the
     * app's own `kxml2` is used directly there. (Naming the class first does not work the other way
     * round: under Robolectric that name resolves to a copy that only runs inside its sandbox.)
     */
    private fun newParser(): XmlPullParser = try {
        XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
    } catch (e: Exception) {
        KXmlParser().also { it.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
    }

    /**
     * Reads the file list out of the web page a plain file server shows for a folder.
     *
     * Some servers have no WebDAV at all but do answer a GET on a folder with an index page. The
     * names on that page are the same names a WebDAV server would list, so the sync can go on.
     */
    fun parseHtmlIndex(html: String, resolveHref: (String) -> String): List<RemoteEntry> {
        val entries = ArrayList<RemoteEntry>()
        for (match in HREF.findAll(html)) {
            val raw = match.groupValues[1].trim()
            if (raw.isEmpty() || raw.startsWith("#") || raw.startsWith("?") || raw.startsWith("mailto:")) continue
            val withoutQuery = raw.substringBefore('?').substringBefore('#')
            if (withoutQuery.isEmpty()) continue
            // The link back to the parent folder is not a file in this folder.
            if (withoutQuery.trimEnd('/').split('/').lastOrNull() == "..") continue
            entries += RemoteEntry(
                path = resolveHref(decodeEntities(withoutQuery)),
                isCollection = withoutQuery.endsWith("/"),
                size = 0,
            )
        }
        return entries
    }

    /** The few entities an index page really uses. */
    private fun decodeEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")

    /**
     * Reads one `response` element and leaves the parser on its end tag.
     *
     * A resource can have several propstat blocks – one per group of properties – and any of them
     * may hold the ones wanted here, so every element below the response is looked at.
     */
    private fun readEntry(parser: XmlPullParser, resolveHref: (String) -> String): RemoteEntry? {
        val depth = parser.depth
        var href: String? = null
        var collection = false
        var size: Long? = null
        var modified: Long? = null
        var etag: String? = null
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) throw cutShort(parser)
            if (event == XmlPullParser.END_TAG && parser.depth == depth) break
            if (event != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "href" -> if (href == null && parser.depth == depth + 1) href = text(parser).trim()
                "collection" -> collection = true
                "getcontentlength" -> if (size == null) size = text(parser).trim().toLongOrNull()
                "getlastmodified" -> if (modified == null) modified = parseDate(text(parser))
                "getetag" -> if (etag == null) etag = text(parser).trim().takeIf { it.isNotEmpty() }
            }
        }
        if (href == null) return null
        return RemoteEntry(
            path = resolveHref(href),
            isCollection = collection,
            size = if (collection) 0 else size ?: 0L,
            lastModified = modified,
            etag = etag,
        )
    }

    /** The text of the element whose start tag the parser stands on; leaves it on that element's end tag. */
    private fun text(parser: XmlPullParser): String {
        if (parser.next() != XmlPullParser.TEXT) return ""
        val text = parser.text ?: ""
        parser.next()
        return text
    }

    private fun cutShort(parser: XmlPullParser) = XmlPullParserException("文件列表在结束前中断", parser, null)

    private fun parseDate(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        return runCatching { ZonedDateTime.parse(text.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
    }
}
