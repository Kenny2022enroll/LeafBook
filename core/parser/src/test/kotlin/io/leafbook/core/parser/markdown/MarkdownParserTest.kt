package io.leafbook.core.parser.markdown

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.LinkTarget
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownParserTest {
    private fun parse(markdown: String, fileName: String = "笔记.md"): InMemoryDocument =
        MarkdownParser.parse(markdown.toByteArray(), fileName)

    private fun blocks(document: InMemoryDocument, chapter: Int = 0): List<ContentBlock> =
        runBlocking { document.loadChapter(chapter) }.blocks

    private fun texts(document: InMemoryDocument, chapter: Int = 0): List<String> =
        blocks(document, chapter).filterIsInstance<ContentBlock.TextBlock>().map { it.text }

    private fun styles(document: InMemoryDocument, chapter: Int = 0): List<BlockStyle> =
        blocks(document, chapter).filterIsInstance<ContentBlock.TextBlock>().map { it.style }

    /** `(text, styles, link)` of every span of a block, in order. */
    private fun styled(document: InMemoryDocument, block: Int, chapter: Int = 0): List<Triple<String, Set<InlineStyle>, String?>> {
        val textBlock = blocks(document, chapter)[block] as ContentBlock.TextBlock
        return textBlock.spans.map { Triple(textBlock.text.substring(it.start, it.end), it.styles, it.link) }
    }

    @Test
    fun chaptersAreSecondLevelHeadingsAndSubsectionsStayInside() {
        val document = parse(SAMPLE)
        assertEquals("我的笔记", document.metadata.title)
        assertEquals(BookFormat.MARKDOWN, document.metadata.format)
        assertEquals(listOf("我的笔记", "Section A", "Section B"), document.chapterTitles)
        assertEquals(
            listOf(TocEntry("我的笔记", 0), TocEntry("Section A", 1), TocEntry("Sub", 1, charOffset = 10, level = 1), TocEntry("Section B", 2)),
            document.toc,
        )
        assertEquals(listOf("Section A", "Sub", "Text under A."), texts(document, 1))
        assertEquals(listOf(BlockStyle.HEADING1, BlockStyle.HEADING2, BlockStyle.BODY), styles(document, 1))
        // The rule in front of the next heading is layout furniture, not the end of the chapter.
        assertTrue(blocks(document, 1).none { it is ContentBlock.DividerBlock })
        assertEquals(listOf("Section B", "Final para\nhard break here.", "A picture"), texts(document, 2))
        assertEquals(listOf(BlockStyle.HEADING1, BlockStyle.BODY, BlockStyle.CAPTION), styles(document, 2))
        assertEquals(document.chapterCount, document.metadata.chapterCount)
    }

    @Test
    fun paragraphsListsQuotesCodeAndTables() {
        val document = parse(SAMPLE)
        assertEquals(
            listOf(
                "我的笔记",
                "Some italic and bold and code and gone text with a link.",
                "• item one",
                "• item two continued",
                "1. first",
                "2) second",
                "quoted line more quoted",
                "val x = 1",
                "Name | Age",
                "Ann | 3",
            ),
            texts(document),
        )
        assertEquals(
            listOf(
                BlockStyle.TITLE, BlockStyle.BODY, BlockStyle.LIST_ITEM, BlockStyle.LIST_ITEM, BlockStyle.LIST_ITEM, BlockStyle.LIST_ITEM,
                BlockStyle.QUOTE, BlockStyle.CODE, BlockStyle.LIST_ITEM, BlockStyle.LIST_ITEM,
            ),
            styles(document),
        )
        assertEquals(
            listOf(
                Triple("italic", setOf(InlineStyle.ITALIC), null),
                Triple("bold", setOf(InlineStyle.BOLD), null),
                Triple("code", setOf(InlineStyle.MONOSPACE), null),
                Triple("gone", setOf(InlineStyle.STRIKE), null),
                Triple("link", emptySet(), "https://example.com"),
            ),
            styled(document, 1),
        )
        assertEquals(listOf(Triple("quoted", setOf(InlineStyle.BOLD), null)), styled(document, 6))
        assertEquals(listOf(Triple("val x = 1", setOf(InlineStyle.MONOSPACE), null)), styled(document, 7))
        assertEquals(listOf(Triple("Name | Age", setOf(InlineStyle.BOLD), null)), styled(document, 8))
    }

    @Test
    fun aDocumentWithoutChapterHeadingsIsOneChapter() {
        val document = parse("# Title\n\nHello\nworld.\n")
        assertEquals("Title", document.metadata.title)
        assertEquals(1, document.chapterCount)
        assertEquals(listOf("Title", "Hello world."), texts(document))
        assertNull(document.resolveTarget("notes.md"))
    }

    @Test
    fun severalTopLevelHeadingsActAsChapters() {
        val document = parse("# One\n\ntext\n\n# Two\n\nmore\n")
        assertEquals(listOf("One", "Two"), document.chapterTitles)
        assertEquals("One", document.metadata.title)
        assertEquals(listOf("One", "text"), texts(document, 0))
    }

    @Test
    fun underlinedHeadingsAreRecognised() {
        val document = parse("Readme Title\n===========\n\nIntro.\n\nA heading\nover two lines\n-----\n\nUsage\n-----\n\nHow to.\n")
        assertEquals("Readme Title", document.metadata.title)
        assertEquals(listOf("Readme Title", "A heading over two lines", "Usage"), document.chapterTitles)
        assertEquals(listOf("Readme Title", "Intro."), texts(document, 0))
        assertEquals(listOf(BlockStyle.TITLE, BlockStyle.BODY), styles(document, 0))
        assertEquals(listOf("A heading over two lines"), texts(document, 1))
        assertEquals(listOf(BlockStyle.HEADING1), styles(document, 1))
        assertEquals(listOf("Usage", "How to."), texts(document, 2))
        assertEquals(mapOf("usage" to 0), runBlocking { document.loadChapter(2) }.anchors)
        assertEquals(LinkTarget.Internal(1, "a-heading-over-two-lines"), document.resolveTarget("#a-heading-over-two-lines"))
    }

    @Test
    fun linksToHeadingsResolveToTheirChapter() {
        val document = parse("## Alpha\n\nSee [Beta](#beta), [Missing](#nope) and [web](https://x.y).\n\n## Beta\n\ntext.\n")
        assertEquals(listOf("Alpha", "Beta"), document.chapterTitles)
        assertEquals(LinkTarget.Internal(1, "beta"), document.resolveTarget("#beta"))
        assertEquals(LinkTarget.Internal(CURRENT_CHAPTER, "nope"), document.resolveTarget("#nope"))
        assertEquals(LinkTarget.External("https://x.y"), document.resolveTarget("https://x.y"))
        assertEquals(
            listOf(Triple("Beta", emptySet(), "#beta"), Triple("Missing", emptySet(), "#nope"), Triple("web", emptySet(), "https://x.y")),
            styled(document, 1),
        )
        assertEquals(mapOf("alpha" to 0), runBlocking { document.loadChapter(0) }.anchors)
        assertEquals(mapOf("beta" to 0), runBlocking { document.loadChapter(1) }.anchors)
    }

    @Test
    fun inlineSyntaxEdgeCases() {
        val document = parse(
            """
            \*not emphasis\* and *open

            ``a`b`` and snake_case_word and __bold__

            **bold *both* end**

            [paren](https://a.b/c(d))
            """.trimIndent(),
        )
        assertEquals(listOf("*not emphasis* and *open", "a`b and snake_case_word and bold", "bold both end", "paren"), texts(document))
        assertEquals(emptyList(), styled(document, 0))
        assertEquals(
            listOf(Triple("a`b", setOf(InlineStyle.MONOSPACE), null), Triple("bold", setOf(InlineStyle.BOLD), null)),
            styled(document, 1),
        )
        assertEquals(
            listOf(Triple("bold ", setOf(InlineStyle.BOLD), null), Triple("both", setOf(InlineStyle.BOLD, InlineStyle.ITALIC), null), Triple(" end", setOf(InlineStyle.BOLD), null)),
            styled(document, 2),
        )
        assertEquals(listOf(Triple("paren", emptySet(), "https://a.b/c(d)")), styled(document, 3))
    }

    @Test
    fun imagesBecomeCaptionsAndRulesBecomeDividers() {
        val document = parse("![Alt text](a.png)\n\ntext\n\n***\n\nmore\n")
        val blocks = blocks(document)
        assertEquals(
            listOf(ContentBlock.TextBlock::class, ContentBlock.TextBlock::class, ContentBlock.DividerBlock::class, ContentBlock.TextBlock::class),
            blocks.map { it::class },
        )
        assertEquals(BlockStyle.CAPTION, (blocks[0] as ContentBlock.TextBlock).style)
        assertIs<ContentBlock.DividerBlock>(blocks[2])
    }

    @Test
    fun unterminatedFencesRunToEndAndStrayPipesStayText() {
        val document = parse("Intro | notes\n\n```scala\nval a = 1\nval b = 2")
        assertEquals(listOf("Intro | notes", "val a = 1\nval b = 2"), texts(document))
        assertEquals(listOf(BlockStyle.BODY, BlockStyle.CODE), styles(document))
    }

    @Test
    fun titleFallsBackToTheFileNameAndLineEndingsDoNotMatter() {
        val document = parse("Just text.\r\n\r\nMore text.\r\n", fileName = "我的手稿.md")
        assertEquals("我的手稿", document.metadata.title)
        assertEquals(listOf("Just text.", "More text."), texts(document))
        assertEquals(listOf("我的手稿"), document.chapterTitles)
    }

    private companion object {
        val SAMPLE = """
            # 我的笔记

            Some *italic* and **bold** and `code` and ~~gone~~ text with a [link](https://example.com "title").

            - item one
            - item two
              continued

            1. first
            2) second

            > quoted line
            > more **quoted**

            ```kotlin
            val x = 1
            ```

            | Name | Age |
            | --- | ---: |
            | Ann | 3 |

            ## Section A

            ### Sub

            Text under A.

            ---

            ## Section B

            Final para\
            hard break here.

            ![A picture](pic.png)
        """.trimIndent()
    }
}
