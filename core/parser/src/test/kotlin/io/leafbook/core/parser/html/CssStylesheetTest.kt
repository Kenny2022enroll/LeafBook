package io.leafbook.core.parser.html

import io.leafbook.core.model.TextAlignment
import io.leafbook.core.parser.xml.LenientXmlParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CssStylesheetTest {
    private fun sheet(css: String) = CssStylesheet.parse(css)

    /** The first `<p>` of the snippet, or else its root element, with the tree above it intact. */
    private fun element(html: String): io.leafbook.core.parser.xml.XmlElement {
        val root = LenientXmlParser.parse(html, htmlRules = true)
        return root.descendants("p").firstOrNull() ?: root.firstElement() ?: root
    }

    private fun computed(css: String, html: String): Map<String, String> = sheet(css).declarationsFor(element(html))

    @Test
    fun readsDeclarationsAndIgnoresCommentsAndAtRules() {
        val css = """
            /* comment { fake } */
            @import url("x.css");
            @font-face { font-family: 'Serif'; src: url(a.ttf); }
            p { text-align: center; font-weight: bold }
        """.trimIndent()
        val declarations = computed(css, "<p>x</p>")
        assertEquals("center", declarations["text-align"])
        assertEquals("bold", declarations["font-weight"])
    }

    @Test
    fun mediaBlocksAreFlattened() {
        val css = "@media screen and (min-width: 100px) { p { text-indent: 0 } } @supports (display: grid) { p { color: red } }"
        val declarations = computed(css, "<p>x</p>")
        assertEquals("0", declarations["text-indent"])
        assertEquals("red", declarations["color"])
    }

    @Test
    fun moreSpecificRuleWinsWhateverItsOrder() {
        // A class outranks a bare tag, whichever comes later in the sheet.
        assertEquals("right", computed("p { text-align: center } .note { text-align: right }", "<p class='note'>x</p>")["text-align"])
        assertEquals("right", computed(".note { text-align: right } p { text-align: center }", "<p class='note'>x</p>")["text-align"])
        assertEquals("left", computed("p { text-align: center } p#main { text-align: left }", "<p id='main'>x</p>")["text-align"])
    }

    @Test
    fun equallySpecificRulesKeepSourceOrder() {
        assertEquals("second", computed(".a { color: first } .b { color: second }", "<p class='a b'>x</p>")["color"])
    }

    @Test
    fun descendantSelectorsNeedMatchingAncestors() {
        val css = "div.note p { text-indent: 0 }"
        assertEquals("0", computed(css, "<div class='note'><p>x</p></div>")["text-indent"])
        assertNull(computed(css, "<div class='other'><p>x</p></div>")["text-indent"])
    }

    @Test
    fun selectorListsMatchOnAnyPart() {
        val css = "h1, h2, .title { page-break-before: always }"
        assertEquals("always", computed(css, "<h2>x</h2>")["page-break-before"])
        assertEquals("always", computed(css, "<p class='title'>x</p>")["page-break-before"])
        assertNull(computed(css, "<p>x</p>")["page-break-before"])
    }

    @Test
    fun pseudoClassesAreDroppedAndPseudoElementsDiscardTheRule() {
        assertEquals("red", computed("a:hover { color: red }", "<a href='#'>x</a>")["color"])
        assertEquals("red", computed("li:nth-child(2n+1) { color: red }", "<li>x</li>")["color"])
        assertNull(computed("p::first-line { color: red }", "<p>x</p>")["color"])
    }

    @Test
    fun classMatchingIgnoresCase() {
        assertEquals("center", computed(".Centered { text-align: center }", "<p class='centered'>x</p>")["text-align"])
    }

    @Test
    fun emptySheetCostsNothing() {
        assertTrue(sheet("").isEmpty)
        assertTrue(CssStylesheet.EMPTY.isEmpty)
        assertTrue(CssStylesheet.EMPTY.declarationsFor(element("<p>x</p>")).isEmpty())
    }

    @Test
    fun computedStyleExposesRelevantProperties() {
        val style = ComputedStyle(
            mapOf(
                "display" to "none",
                "text-indent" to "-1.5em",
                "font-size" to "120%",
                "font-weight" to "600",
                "text-decoration" to "underline line-through",
                "font-family" to "Courier New, monospace",
                "margin-left" to "2em",
                "margin-right" to "5%",
                "white-space" to "pre-wrap",
            ),
        )
        assertTrue(style.isHidden)
        assertEquals(-1.5f, style.textIndentEm)
        assertEquals(1.2f, style.fontSizeRatio)
        assertEquals(600, style.fontWeight)
        assertTrue(style.isUnderlined)
        assertTrue(style.isStrikeThrough)
        assertTrue(style.isMonospace)
        assertEquals(2f, style.marginLeftEm)
        assertEquals(0.05f, style.marginRightEm)
        assertTrue(style.preservesLineBreaks)
        assertFalse(ComputedStyle(mapOf("white-space" to "normal")).preservesLineBreaks)
        assertNull(style.textAlign)
        assertNull(style.isItalic)
    }

    @Test
    fun lengthsConvertToEm() {
        assertEquals(1.5f, ComputedStyle.lengthToEm("1.5em"))
        assertEquals(2f, ComputedStyle.lengthToEm("2rem"))
        assertEquals(0.5f, ComputedStyle.lengthToEm("50%"))
        assertEquals(1f, ComputedStyle.lengthToEm("16px"))
        assertEquals(1f, ComputedStyle.lengthToEm(" 12pt "))
        assertNull(ComputedStyle.lengthToEm("calc(1em + 2px)"))
        assertNull(ComputedStyle.lengthToEm("var(--x)"))
        assertNull(ComputedStyle.lengthToEm("thick"))
        assertEquals(1.5f, ComputedStyle.fontSizeToRatio("x-large"))
        assertEquals(0.89f, ComputedStyle.fontSizeToRatio("small"))
        assertNull(ComputedStyle.fontSizeToRatio("inherit"))
    }

    @Test
    fun textAlignmentMapsToTheReadersValues() {
        assertEquals(TextAlignment.CENTER, ComputedStyle(mapOf("text-align" to "center")).textAlign)
        assertEquals(TextAlignment.END, ComputedStyle(mapOf("text-align" to "right")).textAlign)
        assertEquals(TextAlignment.START, ComputedStyle(mapOf("text-align" to "start")).textAlign)
        assertEquals(TextAlignment.JUSTIFY, ComputedStyle(mapOf("text-align" to "justify")).textAlign)
        assertFalse(ComputedStyle(mapOf("display" to "block")).isHidden)
    }
}
