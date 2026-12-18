package io.leafbook.core.parser.xml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class XmlNodeTest {
    @Test
    fun prefixedAttributesAlsoMatchUnderAnotherPrefix() {
        val body = LenientXmlParser.parse(
            """<body><a xmlns:epub="http://www.idpf.org/2007/ops" ops:type="noteref" href="n1.xhtml#n1" data-x="1">1</a></body>""",
            htmlRules = true,
        )
        val note = body.descendants("a").first()
        assertEquals("noteref", note.attr("ops:type"))
        assertEquals("noteref", note.attr("epub:type"))
        assertEquals("n1.xhtml#n1", note.attr("href"))
        // A bare name never matches a prefixed attribute, and an unknown prefix is no match either.
        assertNull(note.attr("type"))
        assertNull(note.attr("xlink:href"))
    }

    @Test
    fun elementLookupsIgnoreNamespacesAndCase() {
        val root = LenientXmlParser.parse(
            """<root><DC:metadata><dc:Creator OPF:role="aut">Someone</dc:Creator></DC:metadata><x:y>1</x:y><y>2</y></root>""",
        )
        assertEquals(listOf("1", "2"), root.descendants("y").map { it.text() }.toList())
        assertEquals("aut", root.descendants("creator").first().attr("opf:role"))
        assertEquals(listOf("metadata", "root", "#document"), root.descendants("creator").first().ancestors().map { it.name }.toList())
    }
}
