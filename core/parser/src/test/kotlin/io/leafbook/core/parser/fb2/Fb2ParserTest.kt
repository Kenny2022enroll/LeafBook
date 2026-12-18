package io.leafbook.core.parser.fb2

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TextSpan
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.ParseException
import kotlinx.coroutines.runBlocking
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class Fb2ParserTest {
    private val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46)
    private val coverBase64 = Base64.getEncoder().encodeToString(cover)

    private fun book(body: String = MAIN_BODY, extra: String = NOTES_BODY): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
          <description>
            <title-info>
              <genre>sf_fantasy</genre>
              <genre>my_custom_genre</genre>
              <author><first-name>刘</first-name><middle-name>慈</middle-name><last-name>欣</last-name></author>
              <book-title>三体</book-title>
              <annotation><p>第一部简介。</p></annotation>
              <keywords>科幻 小说</keywords>
              <date>2008-01-01</date>
              <coverpage><image l:href="#cover.jpg"/></coverpage>
              <lang>zh</lang>
              <sequence name="地球三部曲" number="1"/>
            </title-info>
            <publish-info>
              <publisher>重庆出版社</publisher>
              <year>2008</year>
              <isbn>978-7-5366-9293-0</isbn>
            </publish-info>
          </description>
          $body
          $extra
          <binary id="cover.jpg" content-type="image/jpeg">$coverBase64</binary>
        </FictionBook>
    """.trimIndent()

    private fun parse(xml: String, fileName: String = "三体.fb2"): InMemoryDocument = Fb2Parser.parse(xml.toByteArray(), fileName)

    private fun chapter(document: InMemoryDocument, index: Int): Chapter = runBlocking { document.loadChapter(index) }

    private fun texts(document: InMemoryDocument, chapter: Int): List<String> =
        chapter(document, chapter).blocks.filterIsInstance<ContentBlock.TextBlock>().map { it.text }

    private fun styles(document: InMemoryDocument, chapter: Int): List<BlockStyle> =
        chapter(document, chapter).blocks.filterIsInstance<ContentBlock.TextBlock>().map { it.style }

    @Test
    fun metadataIsReadFromTheDescription() {
        val metadata = parse(book()).metadata
        assertEquals("三体", metadata.title)
        assertEquals("刘 慈 欣", metadata.author)
        assertEquals("zh", metadata.language)
        assertEquals("重庆出版社", metadata.publisher)
        assertEquals("第一部简介。", metadata.description)
        assertEquals("2008", metadata.publishDate)
        assertEquals("9787536692930", metadata.isbn)
        assertEquals(listOf("Fantasy", "my custom genre", "科幻", "小说"), metadata.subjects)
        assertEquals("地球三部曲", metadata.seriesName)
        assertEquals(1.0, metadata.seriesIndex)
        assertEquals(BookFormat.FB2, metadata.format)
        assertEquals(3, metadata.chapterCount)
        assertEquals(metadata.chapterSizes, (0 until 3).map { chapter(parse(book()), it).charCount.toLong() })
        assertContentEquals(cover, metadata.cover)
    }

    @Test
    fun sectionsBecomeChaptersAndNestedOnesBecomeSubheadings() {
        val document = parse(book())
        assertEquals(listOf("第一章 疯狂年代", "第二章 寂静的春天", "注释"), document.chapterTitles)
        assertEquals(listOf("第一章 疯狂年代" to 0, "第二章 寂静的春天" to 1, "注释" to 2), document.toc.map { it.title to it.chapterIndex })

        // The book title and the epigraph before the first section travel with the first chapter.
        assertEquals(
            listOf("三体", "第一部", "题词一句。", "作者", "第一章 疯狂年代", "正文第一段，带有粗体和斜体。", "第二段[1]。", "床前明月光，\n疑是地上霜。", "李白"),
            texts(document, 0),
        )
        assertEquals(
            listOf(BlockStyle.HEADING1, BlockStyle.SUBTITLE, BlockStyle.QUOTE, BlockStyle.CAPTION, BlockStyle.HEADING1, BlockStyle.BODY, BlockStyle.BODY, BlockStyle.POEM, BlockStyle.CAPTION),
            styles(document, 0),
        )
        assertEquals(TextAlignment.END, (chapter(document, 0).blocks[3] as ContentBlock.TextBlock).align)
        assertEquals(TextAlignment.END, (chapter(document, 0).blocks.last() as ContentBlock.TextBlock).align)
        assertEquals(listOf("第二章 寂静的春天", "一", "小节正文。", "第二章正文。"), texts(document, 1))
        assertEquals(listOf(BlockStyle.HEADING1, BlockStyle.HEADING2, BlockStyle.BODY, BlockStyle.BODY), styles(document, 1))
    }

    @Test
    fun inlineMarkupAndImages() {
        val blocks = chapter(parse(book()), 0).blocks
        val emphasised = blocks[5] as ContentBlock.TextBlock
        assertEquals("正文第一段，带有粗体和斜体。", emphasised.text)
        assertEquals(listOf(TextSpan(8, 10, setOf(InlineStyle.BOLD)), TextSpan(11, 13, setOf(InlineStyle.ITALIC))), emphasised.spans)

        val linked = blocks[6] as ContentBlock.TextBlock
        assertEquals(listOf(TextSpan(3, 6, link = "#n1")), linked.spans)

        val image = blocks[7]
        assertIs<ContentBlock.ImageBlock>(image)
        assertEquals("#cover.jpg", image.source)
    }

    @Test
    fun footnotesBecomeOneChapterAndLinksResolveToIt() {
        val document = parse(book())
        assertEquals(listOf("注释", "1", "注释内容。"), texts(document, 2))
        assertEquals(LinkTarget.Internal(2, "n1"), document.resolveTarget("#n1"))
        assertEquals(LinkTarget.Internal(1, "sec2-1"), document.resolveTarget("#sec2-1"))
        assertEquals(LinkTarget.Internal(CURRENT_CHAPTER, "nowhere"), document.resolveTarget("#nowhere"))
        assertEquals(LinkTarget.External("https://example.com/a"), document.resolveTarget("https://example.com/a"))
        assertNull(document.resolveTarget("ftp://host/file"))
        assertNull(document.resolveTarget("#"))
    }

    @Test
    fun anchorsPointAtTheirBlocksEvenAcrossMergedPieces() {
        val document = parse(book())
        val first = chapter(document, 0)
        assertEquals(16, first.anchors["sec1"])
        val heading = first.textIndex.locate(first.anchors.getValue("sec1"))!!.blockIndex
        assertEquals("第一章 疯狂年代", (first.blocks[heading] as ContentBlock.TextBlock).text)
        val second = chapter(document, 1)
        assertEquals(0, second.anchors["sec2"])
        assertEquals(10, second.anchors["sec2-1"])
        assertEquals(3, chapter(document, 2).anchors["n1"])
    }

    @Test
    fun shortUntitledSectionsStayWithTheirNeighbour() {
        val document = parse(
            book(
                body = "<body>" +
                    "<section><title><p>第一章</p></title><p>" + "正文。".repeat(60) + "</p></section>" +
                    "<section><image l:href=\"#cover.jpg\"/><p>献给我的母亲。</p></section>" +
                    "<section><title><p>第二章</p></title><p>" + "内容。".repeat(60) + "</p></section>" +
                    "</body>",
                extra = "",
            ),
        )
        assertEquals(listOf("第一章", "第二章"), document.chapterTitles)
        val second = chapter(document, 1)
        assertIs<ContentBlock.ImageBlock>(second.blocks[0])
        assertEquals(listOf("献给我的母亲。", "第二章"), second.blocks.subList(1, 3).map { (it as ContentBlock.TextBlock).text })
    }

    @Test
    fun tablesCitationsAndNamedStyles() {
        val document = parse(
            book(
                body = "<body><section><title><p>一</p></title><cite><p>引用的话。</p></cite>" +
                    "<table><tr><td>甲</td><td>乙</td></tr></table>" +
                    "<style name=\"italic\">斜体风格</style><sub>下</sub>X<sup>上</sup></section></body>",
                extra = "",
            ),
        )
        assertEquals(listOf("一", "引用的话。", "甲 | 乙", "斜体风格下X上"), texts(document, 0))
        assertEquals(listOf(BlockStyle.HEADING1, BlockStyle.QUOTE, BlockStyle.LIST_ITEM, BlockStyle.BODY), styles(document, 0))
        assertEquals(
            listOf(TextSpan(0, 4, setOf(InlineStyle.ITALIC)), TextSpan(4, 5, setOf(InlineStyle.SUBSCRIPT)), TextSpan(6, 7, setOf(InlineStyle.SUPERSCRIPT))),
            (chapter(document, 0).blocks[3] as ContentBlock.TextBlock).spans,
        )
    }

    @Test
    fun coverImageIsDecodedAndMissingImagesAreNull() {
        val document = parse(book())
        document.openImage("#cover.jpg")!!.use { assertContentEquals(cover, it.readBytes()) }
        assertNull(document.openImage("#missing.jpg"))
    }

    @Test
    fun aBodyWithoutSectionsIsOneChapter() {
        val document = parse(book(body = "<body><p>第一段。</p><empty-line/><p>第二段。</p></body>", extra = ""))
        assertEquals(listOf("三体"), document.chapterTitles)
        assertEquals(listOf("第一段。", "第二段。"), texts(document, 0))
    }

    @Test
    fun oversizedChaptersAreSplitAndTheTableOfContentsFollows() {
        val paragraphs = "<p>" + "字".repeat(99) + "。</p>"
        val document = parse(
            book(
                body = "<body><section><title><p>上</p></title>${paragraphs.repeat(700)}</section>" +
                    "<section><title><p>下</p></title><p>结尾。</p></section></body>",
                extra = "",
            ),
        )
        assertEquals(listOf("上", "(2) 上", "(3) 上", "下"), document.chapterTitles)
        assertEquals(listOf("上" to 0, "下" to 3), document.toc.map { it.title to it.chapterIndex })
        assertEquals(701, (0 until 3).sumOf { chapter(document, it).blocks.count { it is ContentBlock.TextBlock } })
    }

    @Test
    fun russianBooksInLegacyEncodingsAreDecoded() {
        val xml = """<?xml version="1.0" encoding="windows-1251"?>
            <FictionBook>
              <description><title-info>
                <genre>prose_classic</genre>
                <author><first-name>Лев</first-name><last-name>Толстой</last-name></author>
                <book-title>Анна Каренина</book-title><lang>ru</lang>
              </title-info></description>
              <body><section><title><p>Часть первая</p></title><p>Все счастливые семьи похожи друг на друга.</p></section></body>
            </FictionBook>""".trimIndent()
        val document = Fb2Parser.parse(xml.toByteArray(charset("windows-1251")), "Анна Каренина.fb2")
        assertEquals("Анна Каренина", document.metadata.title)
        assertEquals("Лев Толстой", document.metadata.author)
        assertEquals(listOf("Classics"), document.metadata.subjects)
        assertEquals(listOf("Часть первая"), document.chapterTitles)
        assertEquals(listOf("Все счастливые семьи похожи друг на друга."), texts(document, 0).drop(1))
    }

    @Test
    fun filesThatAreNotFictionBookAreRejected() {
        assertFailsWith<ParseException> { parse("<html><body><p>not a book</p></body></html>") }
        assertFailsWith<ParseException> {
            parse("<FictionBook><description><title-info><book-title>Empty</book-title></title-info></description></FictionBook>")
        }
    }

    @Test
    fun missingTitleFallsBackToTheFileNameAndNicknameAuthorsAreUsed() {
        val document = parse(
            "<?xml version=\"1.0\"?><FictionBook><description><title-info><author><nickname>Someone</nickname></author></title-info>" +
                "</description><body><p>正文。</p></body></FictionBook>",
            fileName = "无名之书.fb2",
        )
        assertEquals("无名之书", document.metadata.title)
        assertEquals("Someone", document.metadata.author)
        assertEquals(listOf("无名之书"), document.chapterTitles)
    }

    private companion object {
        val MAIN_BODY = """
            <body>
              <title><p>三体</p><p>第一部</p></title>
              <epigraph><p>题词一句。</p><text-author>作者</text-author></epigraph>
              <section id="sec1">
                <title><p>第一章 疯狂年代</p></title>
                <p>正文第一段，带有<strong>粗体</strong>和<emphasis>斜体</emphasis>。</p>
                <p>第二段<a l:href="#n1">[1]</a>。</p>
                <image l:href="#cover.jpg"/>
                <empty-line/>
                <poem><stanza><v>床前明月光，</v><v>疑是地上霜。</v></stanza><text-author>李白</text-author></poem>
              </section>
              <section id="sec2">
                <title><p>第二章 寂静的春天</p></title>
                <section id="sec2-1"><title><p>一</p></title><p>小节正文。</p></section>
                <p>第二章正文。</p>
              </section>
            </body>
        """.trimIndent()

        val NOTES_BODY = """
            <body name="notes">
              <title><p>注释</p></title>
              <section id="n1"><title><p>1</p></title><p>注释内容。</p></section>
            </body>
        """.trimIndent()
    }
}
