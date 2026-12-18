package io.leafbook.core.parser.txt

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.parser.InMemoryDocument
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class TxtParserTest {
    private fun parse(text: String, fileName: String = "书.txt", encoding: String = "UTF-8") =
        TxtParser.parse(text.toByteArray(charset(encoding)), fileName)

    private fun titles(document: InMemoryDocument) = document.chapterTitles

    private fun chapterTexts(document: InMemoryDocument, index: Int): List<String> = runBlocking {
        document.loadChapter(index).blocks.filterIsInstance<ContentBlock.TextBlock>().map { it.text }
    }

    @Test
    fun chineseChaptersWithHeaderLines() {
        val document = parse(
            "斗罗大陆\n作者：唐家三少\n\n第一章 唐三\n唐门弟子。\n又一行。\n\n第二章　魂师\n魂力觉醒。\n",
            fileName = "斗罗大陆_唐家三少.txt",
        )
        assertEquals("斗罗大陆", document.metadata.title)
        assertEquals("唐家三少", document.metadata.author)
        assertEquals(BookFormat.TXT, document.metadata.format)
        assertEquals(listOf("第一章 唐三", "第二章　魂师"), titles(document))
        assertEquals(listOf("第一章 唐三", "唐门弟子。", "又一行。"), chapterTexts(document, 0))
        assertEquals(listOf("第一章 唐三", "第二章　魂师"), document.toc.map { it.title })
        assertEquals(2, document.metadata.chapterCount)
    }

    @Test
    fun headingsAreStyledAsHeadings() {
        val document = parse("第一章 起\n正文。\n第二章 落\n正文二。\n")
        val first = runBlocking { document.loadChapter(0) }.blocks
        assertEquals(BlockStyle.HEADING1, (first[0] as ContentBlock.TextBlock).style)
        assertEquals(false, (first[0] as ContentBlock.TextBlock).indent)
        assertEquals(BlockStyle.BODY, (first[1] as ContentBlock.TextBlock).style)
        assertEquals(null, (first[1] as ContentBlock.TextBlock).indent)
    }

    @Test
    fun volumesAreTopLevelAndBareOnesJoinTheNextChapter() {
        val document = parse(
            "第一卷 风起\n第一章 起源\n正文一。\n第二章 发展\n正文二。\n第二卷 云涌\n第三章 转折\n正文三。\n第四章 高潮\n正文四。\n",
        )
        assertEquals(listOf("第一章 起源", "第二章 发展", "第三章 转折", "第四章 高潮"), titles(document))
        assertEquals(listOf("第一卷 风起", "第一章 起源", "正文一。"), chapterTexts(document, 0))
        assertEquals(listOf("第一卷 风起", "第一章 起源", "第二章 发展", "第二卷 云涌", "第三章 转折", "第四章 高潮"), document.toc.map { it.title })
        assertEquals(listOf(0, 1, 1, 0, 1, 1), document.toc.map { it.level })
        assertEquals(listOf(0, 0, 1, 2, 2, 3), document.toc.map { it.chapterIndex })
    }

    @Test
    fun numberedHeadingsCountUp() {
        val document = parse("1. 初识\n初次见面的故事。\n\n2. 相知\n渐渐熟悉的故事。\n\n3. 别离\n最终告别的故事。\n")
        assertEquals(listOf("1. 初识", "2. 相知", "3. 别离"), titles(document))

        // Two numbered lines are a list, not a book structure.
        val list = parse("这是一段普通的介绍文字，说明下面列出了几项内容供大家参考。\n1. 第一个条目\n2. 第二个条目\n最后一句总结的话。\n")
        assertEquals(1, list.chapterCount)
        assertEquals(listOf("这是一段普通的介绍文字，说明下面列出了几项内容供大家参考。", "1. 第一个条目", "2. 第二个条目", "最后一句总结的话。"), chapterTexts(list, 0))
    }

    @Test
    fun englishChapters() {
        val document = parse("Chapter 1\nIt was a dark and stormy night.\n\nChapter 2: The Morning\nThe morning came.\n\nEpilogue\nThe end.\n")
        assertEquals(listOf("Chapter 1", "Chapter 2: The Morning", "Epilogue"), titles(document))
    }

    @Test
    fun hardWrappedTextIsRejoinedIntoParagraphs() {
        val document = parse(
            "Chapter 1\n" +
                "It was a bright cold day in April, and the clocks were striking\n" +
                "thirteen. Winston Smith, his chin nuzzled into his breast in an\n" +
                "effort to escape the vile wind, slipped quickly through the\n" +
                "glass doors of Victory Mansions, though not quickly enough to\n" +
                "prevent a swirl of gritty dust from entering along with him.\n" +
                "\n" +
                "Winston Smith, his chin nuzzled into his breast in an ef-\n" +
                "fort to escape the vile wind, slipped quickly through the\n" +
                "glass doors of Victory Mansions.\n",
        )
        assertEquals(
            listOf(
                "Chapter 1",
                "It was a bright cold day in April, and the clocks were striking thirteen. Winston Smith, his chin " +
                    "nuzzled into his breast in an effort to escape the vile wind, slipped quickly through the glass " +
                    "doors of Victory Mansions, though not quickly enough to prevent a swirl of gritty dust from entering along with him.",
                // A word hyphenated at the end of a line is one word, and a short line ends its paragraph.
                "Winston Smith, his chin nuzzled into his breast in an effort to escape the vile wind, " +
                    "slipped quickly through the glass doors of Victory Mansions.",
            ),
            chapterTexts(document, 0),
        )
    }

    @Test
    fun oneLineIsOneParagraphForUnwrappedText() {
        val document = parse("第一章 起\n第一段。\n第二段。\n第三段。\n第二章 落\n正文。\n")
        assertEquals(listOf("第一段。", "第二段。", "第三段。"), chapterTexts(document, 0).drop(1))
    }

    @Test
    fun legacyChineseEncodingAndQuotedTitle() {
        val document = parse(
            "第一章 开始\n正文内容。\n第二章 结束\n结束内容。\n",
            fileName = "《三体》刘慈欣.txt",
            encoding = "GB18030",
        )
        assertEquals("三体", document.metadata.title)
        assertEquals("刘慈欣", document.metadata.author)
        assertEquals(listOf("第一章 开始", "第二章 结束"), titles(document))
        assertEquals(listOf("第一章 开始", "正文内容。"), chapterTexts(document, 0))
    }

    @Test
    fun authorAndTitleAreToldApartByTheHeader() {
        val authorFirst = parse("作者：天蚕土豆\n第一章 退婚\n三年之约。\n第二章 云岚宗\n故事继续。\n", fileName = "天蚕土豆-斗破苍穹.txt")
        assertEquals("斗破苍穹", authorFirst.metadata.title)
        assertEquals("天蚕土豆", authorFirst.metadata.author)

        val titleFirst = parse("第一章 退婚\n三年之约。\n第二章 云岚宗\n故事继续。\n", fileName = "The Well-Lived Day.txt")
        assertEquals("The Well-Lived Day", titleFirst.metadata.title)
        assertEquals("", titleFirst.metadata.author)
    }

    @Test
    fun textWithoutHeadingsIsSplitBySize() {
        val paragraph = "这是一段没有标题的长正文，".repeat(80) // 1040 chars
        val document = parse((1..15).joinToString("\n") { paragraph })
        assertEquals(3, document.chapterCount)
        assertEquals(listOf("第 1 部分", "第 2 部分", "第 3 部分"), titles(document))
        assertEquals(15, (0 until 3).sumOf { chapterTexts(document, it).size })
    }

    @Test
    fun shortTextWithoutHeadingsStaysOneChapter() {
        val document = parse("只是一段短短的文字。\n还有一段。\n", fileName = "随笔.txt")
        assertEquals(1, document.chapterCount)
        assertEquals("随笔", titles(document).single())
    }

    @Test
    fun namedHeadings() {
        val document = parse("楔子\n很久以前。\n\n第一章 出发\n他走了。\n\n第二章 归来\n他回来了。\n")
        assertEquals(listOf("楔子", "第一章 出发", "第二章 归来"), titles(document))
    }

    @Test
    fun sentencesThatLookLikeHeadingsAreNotHeadings() {
        val document = parse("第二天，他走了。\n第一回合，他输了。\n这是一段普通的正文，讲了一件很平常的事情。\n又一段普通的文字而已。\n")
        assertEquals(1, document.chapterCount)
    }

    @Test
    fun textBeforeTheFirstHeadingBecomesAPreamble() {
        val document = parse(
            "这是一段较长的前言内容，用来验证正文之前的部分会不会单独成为一章、以及这样的划分是否符合阅读时对章节的预期。\n\n第一章 正文\n内容。\n第二章 后续\n内容二。\n",
        )
        assertEquals(listOf("前言", "第一章 正文", "第二章 后续"), titles(document))
        assertEquals(
            listOf("这是一段较长的前言内容，用来验证正文之前的部分会不会单独成为一章、以及这样的划分是否符合阅读时对章节的预期。"),
            chapterTexts(document, 0),
        )
    }

    @Test
    fun controlCharactersAreRemovedAndWindowsLineEndsWork() {
        val document = parse("第一章 起\r\n正文一。\u0000\r\n第二章 落\r正文二。\r")
        assertEquals(listOf("正文一。"), chapterTexts(document, 0).drop(1))
        assertEquals(listOf("第一章 起", "第二章 落"), titles(document))
    }
}
