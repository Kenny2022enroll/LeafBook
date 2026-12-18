package io.leafbook.core.parser.xml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LenientXmlParserTest {
    private fun parseHtml(html: String) = LenientXmlParser.parse(html, htmlRules = true)

    private fun texts(root: XmlElement, name: String): List<String> = root.descendants(name).map { it.text() }.toList()

    @Test
    fun parsesWellFormedXmlWithNamespaces() {
        val root = LenientXmlParser.parse(
            """<?xml version="1.0"?><opf:package xmlns:opf="urn:x" xmlns:dc="urn:y" version="2.0">""" +
                """<opf:metadata><dc:title>A &amp; B</dc:title><dc:creator opf:role="aut">Someone</dc:creator></opf:metadata>""" +
                """</opf:package>""",
        )
        val pkg = assertNotNull(root.documentElement())
        assertEquals("package", pkg.name)
        assertEquals("2.0", pkg.attr("version"))
        assertEquals("A & B", pkg.first("metadata")?.first("title")?.text())
        assertEquals("aut", pkg.descendants("creator").first().attr("opf:role"))
        assertEquals("aut", pkg.descendants("creator").first().attrAny("opf:role", "role"))
    }

    @Test
    fun decodesEntitiesAndKeepsUnknownOnes() {
        val paragraph = parseHtml("<p>&nbsp;&mdash;&#20013;&#x1F600;&unknown; a & b</p>").descendants("p").first()
        assertEquals("\u00A0—中😀&unknown; a & b", paragraph.rawText())
        // `text()` tidies the text up for display, which drops a non-breaking space at the edge.
        assertEquals("—中😀&unknown; a & b", paragraph.text())
    }

    @Test
    fun closesVoidElementsAndOptionalEndTags() {
        val root = parseHtml("<ul><li>one<li>two</ul><p>a<br>b<p>c")
        assertEquals(listOf("one", "two"), texts(root, "li"))
        assertEquals(listOf("ab", "c"), texts(root, "p"))
    }

    @Test
    fun blockElementClosesOpenParagraph() {
        val root = parseHtml("<p>text<section>inner</section>tail</p>")
        assertEquals(listOf("text"), texts(root, "p"))
        assertEquals(listOf("inner"), texts(root, "section"))
        // What follows the section is no longer inside the paragraph; the stray `</p>` is ignored.
        assertEquals("tail", (root.children.last() as XmlText).text)
    }

    @Test
    fun tableRowsCloseOpenCells() {
        val root = parseHtml("<table><tr><td>a<td>b<tr><td>c</table>")
        val rows = root.descendants("tr").map { it.elements("td").map(XmlElement::text) }.toList()
        assertEquals(listOf(listOf("a", "b"), listOf("c")), rows)
    }

    @Test
    fun mismatchedEndTagsCloseEverythingAboveTheMatch() {
        assertEquals("xy", parseHtml("<p><b><i>x</b>y</i></p>").descendants("p").first().text())
    }

    @Test
    fun strayEndTagsAreIgnored() {
        val root = parseHtml("<div>a</span></b></div><p>b</p>")
        assertEquals(listOf("a", "b"), listOf(root.descendants("div").first().text(), root.descendants("p").first().text()))
    }

    @Test
    fun cdataIsKeptVerbatim() {
        assertEquals("a < b && c", parseHtml("<p><![CDATA[a < b && c]]></p>").descendants("p").first().text())
    }

    @Test
    fun skipsCommentsDoctypeAndProcessingInstructions() {
        val root = parseHtml(
            "<?xml version='1.0'?><!DOCTYPE html [<!ENTITY n \"v\"> ]><!-- <p>commented</p> --><html><body>t</body></html>",
        )
        assertEquals(listOf("t"), texts(root, "body"))
        assertTrue(texts(root, "p").isEmpty())
    }

    @Test
    fun rawTextElementsAreNotParsedAsMarkup() {
        val root = parseHtml(
            "<p>a</p><style>p > b { content: \"<x>\" }</style><script>if (a < b) { s = \"</div>\" }</script><p>b</p>",
        )
        assertEquals(listOf("a", "b"), texts(root, "p"))
        assertEquals("p > b { content: \"<x>\" }", root.descendants("style").first().rawText())
        assertEquals("if (a < b) { s = \"</div>\" }", root.descendants("script").first().rawText())
    }

    @Test
    fun unquotedAndSingleQuotedAttributes() {
        val img = parseHtml("<IMG SRC=a.jpg alt='My \"book\"' width=100 disabled>").descendants("img").first()
        assertEquals("a.jpg", img.attr("src"))
        assertEquals("My \"book\"", img.attr("alt"))
        assertEquals("100", img.attr("width"))
        assertEquals("", img.attr("disabled"))
    }

    @Test
    fun loneLessThanSignIsText() {
        assertEquals("a < b and 3<4", parseHtml("<p>a < b and 3<4</p>").descendants("p").first().text())
    }

    @Test
    fun unterminatedTagsDoNotHangOrLoseWhatFollows() {
        // The broken tag is dropped, but everything after it is still read.
        assertEquals(listOf("text", "b"), texts(parseHtml("<p>text <img src=\"x</p><p>b</p>"), "p"))
        // The `<p>` the broken `<div>` sat in stays behind, empty.
        assertEquals(listOf("", "b"), texts(parseHtml("<p><div class=</p><p>b</p>"), "p"))
        assertEquals("bold", parseHtml("<p><b>bold").descendants("p").first().text())
    }

    @Test
    fun stripsCharactersXmlForbids() {
        assertEquals("abc", parseHtml("<p>a\u0000b\u0001c\u000B</p>").descendants("p").first().text())
    }

    @Test
    fun mergesAdjacentTextNodes() {
        val paragraph = parseHtml("<p>a<!-- x -->b<![CDATA[c]]>d</p>").descendants("p").first()
        assertEquals("abcd", paragraph.rawText())
        assertEquals(3, paragraph.children.size)
    }

    @Test
    fun documentElementIsNullForAnEmptyDocument() {
        assertNull(LenientXmlParser.parse("").documentElement())
        assertEquals("#document", LenientXmlParser.parse("   ").name)
    }

    @Test
    fun strictModeDoesNotInventEndTags() {
        // Without HTML rules an unclosed <p> simply swallows what follows, as any XML parser would see it.
        val root = LenientXmlParser.parse("<root><p>a<p>b</root>", htmlRules = false)
        val paragraphs = root.descendants("p").toList()
        assertEquals(2, paragraphs.size)
        assertEquals("ab", paragraphs[0].text())
        assertEquals("b", paragraphs[1].text())
        assertSame(paragraphs[0], paragraphs[1].parent)
    }

    @Test
    fun descendantsAreInDocumentOrder() {
        val root = parseHtml("<div id=\"1\"><span id=\"2\"><b id=\"3\">x</b></span><i id=\"4\">y</i></div>")
        val elements = root.descendants().toList()
        assertEquals(listOf("div", "span", "b", "i"), elements.map { it.name })
        assertEquals(listOf("1", "2", "3", "4"), elements.map { it.attr("id") })
    }

    @Test
    fun rawTextElementsAreLeftOnceTheirEndTagIsSwallowed() {
        val root = parseHtml("<body><p>a</p><script>var x = 1;</script><p>b</p><title>t</title><p>c</p></body>")
        val body = root.descendants("body").first()
        // Everything after the script and the title is a sibling of them, not hidden inside them.
        assertEquals(listOf("p", "script", "p", "title", "p"), body.elements().map { it.name })
    }
}
