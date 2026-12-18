package io.leafbook.core.parser.html

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TextSpan
import io.leafbook.core.parser.build.BuiltBlocks
import io.leafbook.core.parser.util.ResourcePaths
import io.leafbook.core.parser.xml.LenientXmlParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HtmlToBlocksTest {
    private fun convert(body: String, css: String? = null): BuiltBlocks {
        val sheet = css?.let(CssStylesheet::parse)
        val document = LenientXmlParser.parse("<html><body>$body</body></html>", htmlRules = true)
        val converter = HtmlToBlocks(
            resolveHref = { href ->
                if (ResourcePaths.isAbsoluteUrl(href)) href
                else ResourcePaths.resolve("OEBPS/text", ResourcePaths.stripFragment(href)) +
                    (ResourcePaths.fragmentOf(href)?.let { "#$it" } ?: "")
            },
            styleOf = { element -> sheet?.declarationsFor(element) ?: emptyMap() },
        )
        return converter.convert(document)
    }

    private fun texts(blocks: List<ContentBlock>): List<String> = blocks.filterIsInstance<ContentBlock.TextBlock>().map { it.text }

    private fun styles(blocks: List<ContentBlock>): List<BlockStyle> = blocks.filterIsInstance<ContentBlock.TextBlock>().map { it.style }

    private fun span(blocks: List<ContentBlock>, block: Int, index: Int): TextSpan = (blocks[block] as ContentBlock.TextBlock).spans[index]

    @Test
    fun paragraphsHeadingsAndWhitespace() {
        val built = convert(
            """
            <h1>Chapter&nbsp;One</h1>
            <p>
              First <b>bold</b> and <i>italic</i> text
              with a span.
            </p>
            <p>Second&nbsp;&nbsp;&nbsp;&nbsp;paragraph.</p>
            <p>　　Full-width indent is dropped.</p>
            <p></p>
            <p>&#8203;</p>
            """,
        )
        assertEquals(listOf("Chapter One", "First bold and italic text with a span.", "Second paragraph.", "Full-width indent is dropped."), texts(built.blocks))
        assertEquals(listOf(BlockStyle.HEADING1, BlockStyle.BODY, BlockStyle.BODY, BlockStyle.BODY), styles(built.blocks))
    }

    @Test
    fun inlineStylesPointAtTheRightCharacters() {
        val built = convert("<p>First <b>bold</b> and <i>italic</i> text.</p>")
        val paragraph = built.blocks.single() as ContentBlock.TextBlock
        assertEquals("First bold and italic text.", paragraph.text)
        assertEquals(TextSpan(6, 10, setOf(InlineStyle.BOLD)), paragraph.spans[0])
        assertEquals(TextSpan(15, 21, setOf(InlineStyle.ITALIC)), paragraph.spans[1])
        assertEquals("bold", paragraph.text.substring(paragraph.spans[0].start, paragraph.spans[0].end))
    }

    @Test
    fun indentationDoesNotShiftSpans() {
        val built = convert("<p>   <b>lead</b> tail   </p>")
        val paragraph = built.blocks.single() as ContentBlock.TextBlock
        assertEquals("lead tail", paragraph.text)
        assertEquals(TextSpan(0, 4, setOf(InlineStyle.BOLD)), paragraph.spans.single())
    }

    @Test
    fun nestedAndAdjacentInlineStylesMerge() {
        val built = convert("<p><b>a<i>b</i></b><b>c</b> d <u>e</u></p>")
        val paragraph = built.blocks.single() as ContentBlock.TextBlock
        assertEquals(
            listOf(
                TextSpan(0, 1, setOf(InlineStyle.BOLD)),
                TextSpan(1, 2, setOf(InlineStyle.BOLD, InlineStyle.ITALIC)),
                TextSpan(2, 3, setOf(InlineStyle.BOLD)),
                TextSpan(6, 7, setOf(InlineStyle.UNDERLINE)),
            ),
            paragraph.spans,
        )
    }

    @Test
    fun unorderedAndOrderedLists() {
        val nested = convert("<ul><li>a<ul><li>b</li><li>c</li></ul></li><li>d</li></ul>")
        assertEquals(listOf("• a", "◦ b", "◦ c", "• d"), texts(nested.blocks))

        val ordered = convert("""<ol start="3"><li>x</li><li value="7">y</li><li>z</li></ol>""")
        assertEquals(listOf("3. x", "7. y", "8. z"), texts(ordered.blocks))

        val letters = convert("""<ol type="a"><li>x</li><li>y</li></ol>""")
        assertEquals(listOf("a. x", "b. y"), texts(letters.blocks))

        val paragraphs = convert("<ol><li><p>one</p><p>also</p></li></ol>")
        assertEquals(listOf("1. one", "also"), texts(paragraphs.blocks))
        assertEquals(listOf(BlockStyle.LIST_ITEM, BlockStyle.LIST_ITEM), styles(paragraphs.blocks))
    }

    @Test
    fun quotesCaptionsAndPoems() {
        val built = convert(
            "<blockquote><p>quoted</p><p>more</p></blockquote><p>plain</p>" +
                "<div class='poem'>line1<br>line2<br>\n  line3</div><figcaption>a caption</figcaption>",
        )
        assertEquals(listOf("quoted", "more", "plain", "line1\nline2\nline3", "a caption"), texts(built.blocks))
        assertEquals(
            listOf(BlockStyle.QUOTE, BlockStyle.QUOTE, BlockStyle.BODY, BlockStyle.POEM, BlockStyle.CAPTION),
            styles(built.blocks),
        )
    }

    @Test
    fun imagesAreResolvedAgainstTheDocumentFolder() {
        val built = convert(
            "<p>before</p><img src=\"../images/pic%201.jpg\" alt=\"A pic\" width=\"600\" height=\"800\"/><p>after</p>",
        )
        val image = built.blocks[1]
        assertIs<ContentBlock.ImageBlock>(image)
        assertEquals("OEBPS/images/pic 1.jpg", image.source)
        assertEquals("A pic", image.alt)
        assertEquals(600, image.width)
        assertEquals(800, image.height)
    }

    @Test
    fun inlineImagesSplitTheParagraphAndTinyOnesVanish() {
        val built = convert("<p>aa<img src='i.png'/>bb</p><p>x<img src='px.gif' width='1' height='1'/>y</p>")
        assertEquals(listOf("aa", "bb", "xy"), texts(built.blocks))
        assertEquals(1, built.blocks.count { it is ContentBlock.ImageBlock })
    }

    @Test
    fun remoteAndMissingImagesAreNotRequested() {
        val built = convert("<img src='https://example.com/a.png'/><img/><p>text</p>")
        assertEquals(listOf("text"), texts(built.blocks))
        assertTrue(built.blocks.none { it is ContentBlock.ImageBlock })
    }

    @Test
    fun tablesBecomeOneLinePerRow() {
        val built = convert("<table><tr><th>Name</th><th>Age</th></tr><tr><td>Ann</td><td>3</td></tr></table>")
        assertEquals(listOf("Name | Age", "Ann | 3"), texts(built.blocks))
        assertEquals("Name | Age", texts(built.blocks)[0])
        assertEquals(TextSpan(0, "Name | Age".length, setOf(InlineStyle.BOLD)), span(built.blocks, 0, 0))
        assertTrue((built.blocks[1] as ContentBlock.TextBlock).spans.isEmpty())
    }

    @Test
    fun layoutTablesFallBackToTheirCells() {
        val built = convert("<table><tr><td><p>cell one</p><p>cell two</p></td></tr></table><p>after</p>")
        assertEquals(listOf("cell one", "cell two", "after"), texts(built.blocks))
    }

    @Test
    fun preformattedTextKeepsItsWhitespace() {
        val built = convert("<pre>line a\n   line b\n\tline c</pre>")
        val code = built.blocks.single() as ContentBlock.TextBlock
        assertEquals("line a\n   line b\n\tline c", code.text)
        assertEquals(BlockStyle.CODE, code.style)
        assertEquals(setOf(InlineStyle.MONOSPACE), code.spans.single().styles)
    }

    @Test
    fun sceneBreaksCollapseAndTrailingRulesVanish() {
        // Adjacent breaks are one break, and a rule at the very end is layout furniture.
        val built = convert("<p>a</p><p>* * *</p><hr/><p>b</p><hr/><p>***</p>")
        assertEquals(
            listOf(ContentBlock.TextBlock::class, ContentBlock.DividerBlock::class, ContentBlock.TextBlock::class),
            built.blocks.map { it::class },
        )
        assertEquals(listOf("a", "b"), texts(built.blocks))
    }

    @Test
    fun anchorsPointAtCharacterOffsets() {
        val built = convert("<h2 id='s1'>One</h2><p>first</p><p id='p2'>second</p><span id='after'></span><p>third</p>")
        // Stream: "One" \n "first" \n "second" \n "third"
        assertEquals(0, built.anchors["s1"])
        assertEquals(10, built.anchors["p2"])
        assertEquals(17, built.anchors["after"])
        assertNull(built.anchors["missing"])
    }

    @Test
    fun hiddenContentIsSkipped() {
        val built = convert("<p class='hidden'>no</p><p>yes</p><div style='display:none'><p>also no</p></div>", css = "")
        assertEquals(listOf("yes"), texts(built.blocks))

        val withCss = convert("<p class='x'>no</p><p>yes</p>", css = "p.x { display: none }")
        assertEquals(listOf("yes"), texts(withCss.blocks))
    }

    @Test
    fun linksCarryResolvedTargets() {
        val built = convert("<p>See <a href=\"note1.xhtml#n1\">note</a> and <a href=\"http://x.y/a?b=1\">web</a>.</p>")
        assertEquals("OEBPS/text/note1.xhtml#n1", span(built.blocks, 0, 0).link)
        assertEquals("http://x.y/a?b=1", span(built.blocks, 0, 1).link)
    }

    @Test
    fun cssSizeAlignmentAndIndentAreHonoured() {
        val css = """
            p.big { font-size: 1.5em }
            p.heading { font-size: 1.2em }
            p.small { font-size: 0.8em }
            p.center { text-align: center }
            p.flush { text-indent: 0 }
            p.indented { text-indent: 2em }
            p.pushed { margin-left: 3em; margin-right: 2em }
        """.trimIndent()
        val built = convert(
            "<p class='big'>Title</p><p class='heading'>Section</p><p class='small'>A footnote.</p>" +
                "<p class='center flush'>centered</p><p class='indented'>indented</p><p class='pushed'>pushed</p>",
            css,
        )
        assertEquals(
            listOf(BlockStyle.HEADING1, BlockStyle.HEADING2, BlockStyle.NOTE, BlockStyle.BODY, BlockStyle.BODY, BlockStyle.QUOTE),
            styles(built.blocks),
        )
        assertEquals(TextAlignment.CENTER, (built.blocks[3] as ContentBlock.TextBlock).align)
        assertEquals(false, (built.blocks[3] as ContentBlock.TextBlock).indent)
        assertEquals(true, (built.blocks[4] as ContentBlock.TextBlock).indent)
        assertNull((built.blocks[1] as ContentBlock.TextBlock).align)
    }

    @Test
    fun longEnlargedParagraphsAreNotHeadings() {
        val longText = "word ".repeat(40).trim()
        val built = convert("<p class='big'>$longText</p>", "p.big { font-size: 1.5em }")
        assertEquals(BlockStyle.BODY, styles(built.blocks).single())
        assertEquals(setOf(InlineStyle.BOLD), span(built.blocks, 0, 0).styles)
    }

    @Test
    fun classNamesHintAtStructure() {
        val built = convert(
            "<p class='chapter-title'>The Beginning</p><p class='subtitle'>a subtitle</p>" +
                "<p class='blockquote'>quoted words</p><p class='centered'>middle</p>" +
                "<p class='noindent'>flush</p><p class='boldText'>heavy</p><p class='hidden\">gone</p>",
        )
        assertEquals(
            listOf("The Beginning", "a subtitle", "quoted words", "middle", "flush", "heavy"),
            texts(built.blocks),
        )
        assertEquals(
            listOf(BlockStyle.HEADING1, BlockStyle.SUBTITLE, BlockStyle.QUOTE, BlockStyle.BODY, BlockStyle.BODY, BlockStyle.BODY),
            styles(built.blocks),
        )
        assertEquals(TextAlignment.CENTER, (built.blocks[3] as ContentBlock.TextBlock).align)
        assertEquals(false, (built.blocks[4] as ContentBlock.TextBlock).indent)
        assertEquals(setOf(InlineStyle.BOLD), span(built.blocks, 5, 0).styles)
    }

    @Test
    fun rubyAnnotationsAreFoldedIntoTheLine() {
        assertEquals("漢字（かんじ）です", texts(convert("<p><ruby>漢字<rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby>です</p>").blocks).single())
    }

    @Test
    fun navigationAndNonContentElementsAreSkipped() {
        val built = convert(
            "<nav epub:type='toc'><ol><li><a href='a'>toc entry</a></li></ol></nav>" +
                "<script>var a = 1;</script><style>p{}</style><video src='v'></video><p>body</p>",
        )
        assertEquals(listOf("body"), texts(built.blocks))
    }

    @Test
    fun bareTextInAContainerBecomesAParagraph() {
        val built = convert("<div>bare <b>text</b></div><section>more</section>")
        assertEquals(listOf("bare text", "more"), texts(built.blocks))
    }

    @Test
    fun blocksNestedInAParagraphFlushIt() {
        assertEquals(listOf("head", "inner", "tail"), texts(convert("<p>head<div>inner</div>tail</p>").blocks))
    }

    @Test
    fun fontScaleIsRelativeToBody() {
        // The body's own size does not make every paragraph a heading.
        val built = convert("<p>normal</p><p class='big'>Big</p>", "body { font-size: 0.9em } p { font-size: 1.1em } p.big { font-size: 1.6em }")
        assertEquals(listOf(BlockStyle.BODY, BlockStyle.HEADING1), styles(built.blocks))
    }

    @Test
    fun emphasisFromCssAppliesToTheWholeBlock() {
        val built = convert("<p class='strong italic'>both</p>", "p.strong { font-weight: 700 } .italic { font-style: italic }")
        val paragraph = built.blocks.single() as ContentBlock.TextBlock
        assertEquals(TextSpan(0, 4, setOf(InlineStyle.BOLD, InlineStyle.ITALIC)), paragraph.spans.single())
    }

    @Test
    fun headingsKeepWithTypeAndOptOutOfIndent() {
        val built = convert("<h2>Heading</h2><p>Body</p>")
        val heading = built.blocks[0] as ContentBlock.TextBlock
        assertTrue(heading.keepWithNext)
        assertEquals(false, heading.indent)
        assertEquals(null, (built.blocks[1] as ContentBlock.TextBlock).indent)
    }

    @Test
    fun malformedDocumentsStillYieldTheirText() {
        val built = convert("<p>unclosed <b>bold<div>and a stray </3> mark & a bare ampersand</div>")
        assertEquals(listOf("unclosed bold", "and a stray mark & a bare ampersand"), texts(built.blocks))
    }

    @Test
    fun documentWithoutBodyUsesItsRoot() {
        val fragment = HtmlToBlocks(resolveHref = { it }, styleOf = { emptyMap() })
        assertEquals(listOf("fragment"), texts(fragment.convert(LenientXmlParser.parse("<div><p>fragment</p></div>", htmlRules = true)).blocks))
        // One converter reads one document; an empty document yields nothing.
        val empty = HtmlToBlocks(resolveHref = { it }, styleOf = { emptyMap() })
        assertTrue(empty.convert(LenientXmlParser.parse("", htmlRules = true)).blocks.isEmpty())
    }

    @Test
    fun inlineStyleAttributeOverridesTheStylesheet() {
        val built = convert("<p style='text-align: center; text-indent: 0; font-weight: bold'>inline</p>", "p { text-align: right }")
        val paragraph = built.blocks.single() as ContentBlock.TextBlock
        assertEquals(TextAlignment.CENTER, paragraph.align)
        assertEquals(false, paragraph.indent)
        assertEquals(TextSpan(0, 6, setOf(InlineStyle.BOLD)), paragraph.spans.single())
    }

    @Test
    fun whiteSpacePreWrapKeepsTheAuthorsLineBreaks() {
        val built = convert(
            "<p style='white-space: pre-wrap'>line one\n  line two\n\nline three</p>" +
                "<p>plain\n   text</p><p style='white-space: nowrap'>no breaks\nhere</p>",
        )
        assertEquals(listOf("line one\nline two\n\nline three", "plain text", "no breaks here"), texts(built.blocks))
    }

    @Test
    fun textAfterAnInlineScriptIsStillRead() {
        // Popup-footnote scripts sit between paragraphs; nothing after them may be lost.
        val built = convert("<p>a</p><script>var s = '</p>';</script><p>b</p><style>p{}</style><p>c</p>")
        assertEquals(listOf("a", "b", "c"), texts(built.blocks))
    }

    @Test
    fun popupFootnotesLeaveTheFlowAndAttachToTheirReferences() {
        val built = convert(
            "<p>Text<a epub:type='noteref' href='#n1'>[1]</a> and <a href='#n2'>[2]</a>.</p>" +
                "<aside epub:type='footnote' id='n1'>First <i>note</i>.</aside>" +
                "<div style='display:none'><div id='n2'><p>Second note.</p><p>With two paragraphs.</p></div></div>" +
                "<aside epub:type='footnote' id='n3'>Orphan note.</aside><p>End</p>",
        )
        // A footnote nothing refers to is a passage of the book and stays where the author put it.
        assertEquals(listOf("Text[1] and [2].", "Orphan note.", "End"), texts(built.blocks))
        val paragraph = built.blocks[0] as ContentBlock.TextBlock
        assertEquals("First note.", paragraph.spans[0].note)
        assertEquals("Second note.\nWith two paragraphs.", paragraph.spans[1].note)
        assertEquals(mapOf("n1" to "First note.", "n2" to "Second note.\nWith two paragraphs."), built.notes)
    }

    @Test
    fun notesSetBesideTheirReferenceOpenFromTheLinkToo() {
        val built = convert(
            "<p>Text<a epub:type='noteref' href='#n1'>[1]</a>, <a role='doc-noteref' href='#n2'>[2]</a> and <a href='#n3'>[3]</a>.</p>" +
                "<p id='n1'>A remark set right below its paragraph.</p>" +
                "<div id='n2'>An untyped box a noteref points at.</div>" +
                "<aside id='n3'>An aside nothing calls a note.</aside>" +
                "<p id='n4'>A passage an ordinary link leads to.</p>" +
                "<p>See <a href='#n4'>there</a>. <a href='notes.xhtml#n5'>[5]</a></p><p>End</p>",
        )
        // The notes are passages of the chapter as the author set it; they are not taken out.
        assertEquals(7, built.blocks.size)
        val first = built.blocks[0] as ContentBlock.TextBlock
        assertEquals("A remark set right below its paragraph.", first.spans[0].note)
        assertEquals("An untyped box a noteref points at.", first.spans[1].note)
        assertEquals("An aside nothing calls a note.", first.spans[2].note)
        val last = built.blocks[5] as ContentBlock.TextBlock
        // A link into the book is still a link into the book.
        assertNull(last.spans[0].note)
        assertNull(last.spans[1].note)
        assertEquals(setOf("n1", "n2", "n3"), built.notes.keys)
    }

    @Test
    fun aHiddenChapterIsNotMistakenForAFootnote() {
        val longText = "word ".repeat(500)
        val built = convert("<p>See <a href='#ch2'>there</a>.</p><section id='ch2' style='display:none'><p>$longText</p></section>")
        assertEquals(listOf("See there."), texts(built.blocks))
        assertNull((built.blocks[0] as ContentBlock.TextBlock).spans.single().note)
        assertTrue(built.notes.isEmpty())
    }

    @Test
    fun svgWordsAndDescriptionBecomeText() {
        val built = convert(
            "<p>before</p><svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 40'>" +
                "<title>Figure 1</title><desc>A diagram of a circle</desc>" +
                "<image xlink:href='../images/pic.png'/>" +
                "<text x='5' y='20'>R</text><text x='50' y='20'>P(x)</text>" +
                "<text display='none'>hidden label</text>" +
                "</svg><p>after</p>",
        )
        assertEquals(listOf("before", "after"), texts(built.blocks.filterNot { (it as? ContentBlock.TextBlock)?.style == BlockStyle.CAPTION }))
        val image = built.blocks[1]
        assertIs<ContentBlock.ImageBlock>(image)
        assertEquals("OEBPS/images/pic.png", image.source)
        val caption = built.blocks.first { it is ContentBlock.TextBlock && it.style == BlockStyle.CAPTION } as ContentBlock.TextBlock
        assertEquals("Figure 1\nA diagram of a circle\nR\nP(x)", caption.text)
    }

    @Test
    fun svgWithoutWordsAddsNothing() {
        val built = convert("<p>before</p><svg xmlns='http://www.w3.org/2000/svg'><image xlink:href='../images/pic.png'/></svg><p>after</p>")
        assertEquals(listOf("before", "after"), texts(built.blocks))
    }

    @Test
    fun imagesTakeTheirSizeFromCssAndFromAnSvgWrapper() {
        val built = convert(
            "<p><img src='formula.png' style='width:24px;height:36px'/></p>" +
                "<p><img src='wide.png' class='pic'/></p>" +
                "<p><img src='half.png' style='width:50%'/></p>" +
                "<p><svg width='30' height='40'><image xlink:href='wrapped.png'/></svg></p>" +
                "<p><svg viewBox='0 0 60 90'><image xlink:href='boxed.png'/></svg></p>",
            css = ".pic { width: 12pt; height: 0.5in; }",
        )
        val images = built.blocks.filterIsInstance<ContentBlock.ImageBlock>()
        assertEquals(5, images.size)
        // Inline CSS, in px.
        assertEquals(24, images[0].width)
        assertEquals(36, images[0].height)
        // From a stylesheet, in pt and in.
        assertEquals(16, images[1].width)
        assertEquals(48, images[1].height)
        // A relative width says nothing the reader can use: the picture keeps its own size.
        assertNull(images[2].width)
        // The SVG's own width and height stand in for the <image> that has none.
        assertEquals(30, images[3].width)
        assertEquals(40, images[3].height)
        // A viewBox alone gives the size as its ratio in pixels.
        assertEquals(60, images[4].width)
        assertEquals(90, images[4].height)
    }

    @Test
    fun mathmlIsLinearisedWhenThereIsNoAltText() {
        val built = convert(
            "<p>An equation <math xmlns='http://www.w3.org/1998/Math/MathML'>" +
                "<mfrac><mn>1</mn><mn>2</mn></mfrac></math> follows.</p>",
        )
        assertEquals(listOf("An equation (1)/(2) follows."), texts(built.blocks))

        val scripts = convert(
            "<p><math><msup><mi>x</mi><mn>2</mn></msup> + <msub><mi>a</mi><mi>i</mi></msub> = <msqrt><mn>9</mn></msqrt></math></p>",
        )
        assertEquals(listOf("x^2 + a_i = √(9)"), texts(scripts.blocks))

        val alt = convert("<p><math alttext='one half'><mfrac><mn>1</mn><mn>2</mn></mfrac></math></p>")
        assertEquals(listOf("one half"), texts(alt.blocks))
    }
}
