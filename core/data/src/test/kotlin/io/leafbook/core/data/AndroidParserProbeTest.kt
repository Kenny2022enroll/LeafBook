package io.leafbook.core.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParserFactory

// Runs the WebDAV listing reader on Android's own pull parser classes rather than the JVM's, as a
// phone does. The reader itself lives in core:network and is internal there, hence the reflection.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidParserProbeTest {
    @Test
    fun readsNutstoreReplyWithAndroidsParser() {
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        assertEquals("com.android.org.kxml2.io.KXmlParser", parser.javaClass.name)

        val reply = """<?xml version="1.0" encoding="UTF-8" standalone="no"?>""" +
            "<d:multistatus xmlns:d=\"DAV:\" xmlns:s=\"http://ns.jianguoyun.com\">" +
            "<d:response><d:href>/dav/</d:href><d:propstat><d:prop>" +
            "<d:getcontenttype>httpd/unix-directory</d:getcontenttype><d:displayname>dav</d:displayname>" +
            "<d:resourcetype><d:collection/></d:resourcetype><d:getcontentlength>0</d:getcontentlength>" +
            "<d:getlastmodified>Mon, 14 Dec 2026 17:41:35 GMT</d:getlastmodified>" +
            "<d:current-user-privilege-set><d:privilege><d:read/></d:privilege></d:current-user-privilege-set>" +
            "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" +
            "<d:response><d:href>/dav/b%20ook.epub</d:href><d:propstat><d:prop>" +
            "<d:resourcetype/><d:getcontentlength>2048</d:getcontentlength>" +
            "<d:getetag>\"abc\"</d:getetag>" +
            "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" +
            "</d:multistatus>"
        val type = Class.forName("io.leafbook.core.network.WebDavXml")
        val instance = type.getDeclaredField("INSTANCE").get(null)
        val entries = type.methods.single { it.name == "parseMultiStatus" }.invoke(instance, reply, { href: String -> href }, "无法识别") as List<*>
        assertEquals(2, entries.size)
        assertEquals("/dav/b%20ook.epub", entries[1]!!.javaClass.getMethod("getPath").invoke(entries[1]))
        assertEquals(false, entries[1]!!.javaClass.getMethod("isCollection").invoke(entries[1]))
        assertEquals(2048L, entries[1]!!.javaClass.getMethod("getSize").invoke(entries[1]))
        assertEquals(true, entries[0]!!.javaClass.getMethod("isCollection").invoke(entries[0]))
    }
}
