package io.leafbook.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WebDavXmlTest {
    // A complete PROPFIND reply shaped like the one Jianguoyun returns: d: prefix, DAV: namespace,
    // an extra vendor namespace, and every element closed.
    private val reply = """<?xml version="1.0" encoding="UTF-8" standalone="no"?>""" +
        "<d:multistatus xmlns:d=\"DAV:\" xmlns:s=\"http://ns.jianguoyun.com\">" +
        "<d:response><d:href>/dav/</d:href><d:propstat><d:prop>" +
        "<d:getcontenttype>httpd/unix-directory</d:getcontenttype><d:displayname>dav</d:displayname>" +
        "<d:resourcetype><d:collection/></d:resourcetype><d:getcontentlength>0</d:getcontentlength>" +
        "<d:getlastmodified>Mon, 14 Dec 2026 17:41:35 GMT</d:getlastmodified>" +
        "<d:current-user-privilege-set><d:privilege><d:read/></d:privilege></d:current-user-privilege-set>" +
        "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" +
        "<d:response><d:href>/dav/anx/</d:href><d:propstat><d:prop>" +
        "<d:getcontenttype>httpd/unix-directory</d:getcontenttype><d:displayname>anx</d:displayname>" +
        "<d:resourcetype><d:collection/></d:resourcetype><d:getcontentlength>0</d:getcontentlength>" +
        "<d:getlastmodified>Mon, 14 Dec 2026 17:41:35 GMT</d:getlastmodified>" +
        "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" +
        "</d:multistatus>"

    private val identity: (String) -> String = { it }

    @Test
    fun parsesPrefixedMultiStatusReply() {
        val entries = WebDavXml.parseMultiStatus(reply, identity, "无法识别")
        assertEquals(2, entries.size)
        assertEquals("/dav/", entries[0].path)
        assertTrue(entries[0].isCollection)
        assertNotNull(entries[0].lastModified)
        assertEquals("/dav/anx/", entries[1].path)
    }

    @Test
    fun parsesReplyWithLeadingWhitespaceFreeXmlDeclarationOnly() {
        val entries = WebDavXml.parseMultiStatus(reply.trimStart(), identity, "无法识别")
        assertEquals(2, entries.size)
    }

    @Test
    fun refusesDoctypeBeforeParsing() {
        val hostile = "<?xml version=\"1.0\"?><!DOCTYPE foo [<!ENTITY x \"y\">]>" +
            "<d:multistatus xmlns:d=\"DAV:\"/>"
        val failure = assertFailsWith<WebDavException> {
            WebDavXml.parseMultiStatus(hostile, identity, "无法识别")
        }
        assertTrue(failure.message!!.contains("DOCTYPE"))
    }

    // Jianguoyun and others leave the prefix out and use the default namespace instead.
    @Test
    fun parsesUnprefixedMultiStatusReply() {
        val plain = "<multistatus xmlns=\"DAV:\"><response><href>/dav/book.epub</href>" +
            "<propstat><prop><getcontentlength>2048</getcontentlength>" +
            "<getlastmodified>Mon, 14 Dec 2026 17:41:35 GMT</getlastmodified>" +
            "<getetag>\"abc\"</getetag></prop></propstat></response></multistatus>"
        val entries = WebDavXml.parseMultiStatus(plain, identity, "无法识别")
        assertEquals(1, entries.size)
        assertEquals("/dav/book.epub", entries[0].path)
        assertEquals(false, entries[0].isCollection)
        assertEquals(2048L, entries[0].size)
        assertEquals("\"abc\"", entries[0].etag)
        assertNotNull(entries[0].lastModified)
    }

    // A connection that drops halfway through the listing must not look like an empty folder.
    @Test
    fun cutOffReplyIsAParseFailure() {
        val cut = "<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>/dav/</d:href></d:response>"
        val failure = assertFailsWith<WebDavException> {
            WebDavXml.parseMultiStatus(cut, identity, "无法识别")
        }
        assertTrue(failure.message!!.contains("解析错误"))
    }

    @Test
    fun parseFailureKeepsParserDetail() {
        val broken = "<d:multistatus xmlns:d=\"DAV:\"><d:response>"
        val failure = assertFailsWith<WebDavException> {
            WebDavXml.parseMultiStatus(broken, identity, "无法识别")
        }
        assertTrue(failure.message!!.contains("无法识别"))
        assertTrue(failure.message!!.contains("解析错误"))
    }
}
