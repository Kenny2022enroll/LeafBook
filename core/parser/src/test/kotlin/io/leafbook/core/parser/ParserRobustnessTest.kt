package io.leafbook.core.parser

import io.leafbook.core.model.ContentBlock
import io.leafbook.core.parser.cbz.CbzDocument
import io.leafbook.core.parser.encoding.CharsetDetector
import io.leafbook.core.parser.epub.EpubDocument
import io.leafbook.core.parser.fb2.Fb2Parser
import io.leafbook.core.parser.html.CssStylesheet
import io.leafbook.core.parser.html.HtmlToBlocks
import io.leafbook.core.parser.markdown.MarkdownParser
import io.leafbook.core.parser.txt.TxtParser
import io.leafbook.core.parser.xml.LenientXmlParser
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Broken files are the norm: downloads cut short, files opened while still syncing, books made by
 * buggy converters. Whatever is thrown at the parsers, they must either read something or report
 * a [ParseException] – never crash with anything else, never hang, and never hand out blank text
 * where the source has characters.
 */
class ParserRobustnessTest {
    private val directory: File = Files.createTempDirectory("leafbook-robustness").toFile()

    /** A fixed arithmetic sequence: the same "random" damage on every run. */
    private class Sequence(seed: Long) {
        private var state = seed

        fun nextInt(bound: Int): Int {
            state = state * 6364136223846793005L + 1442695040888963407L
            return ((state ushr 33) % bound).toInt()
        }
    }

    private fun survives(description: String, block: () -> Unit) {
        try {
            block()
        } catch (e: ParseException) {
            // A damaged file may be refused; that is the reader's "cannot open this book" case.
        } catch (e: Exception) {
            throw AssertionError("$description: ${e::class.java.simpleName}: ${e.message}", e)
        }
    }

    private fun <T> eachPrefix(text: String, step: Int = 13, block: (String) -> T) {
        var end = 0
        while (end < text.length) {
            block(text.substring(0, end))
            end += step
        }
        block(text)
    }

    @Test(timeout = 60000)
    fun htmlSurvivesEveryTruncation() {
        eachPrefix(HTML) { prefix ->
            survives("html prefix ${prefix.length}") {
                val root = LenientXmlParser.parse(prefix, htmlRules = true)
                HtmlToBlocks(resolveHref = { it }, styleOf = { emptyMap() }).convert(root)
                LenientXmlParser.parse(prefix)
            }
        }
        // The intact document loses nothing that is visible text.
        val blocks = HtmlToBlocks(resolveHref = { it }, styleOf = { emptyMap() })
            .convert(LenientXmlParser.parse(HTML, htmlRules = true)).blocks
        val text = blocks.filterIsInstance<ContentBlock.TextBlock>().joinToString("\n") { it.text }
        for (expected in listOf(
            "第一章 <开始>",
            "First paragraph with bold, italic, span and a note[1].",
            "第二段，带有强调和重点。",
            "• one",
            "a. nested",
            "• two",
            "A | 1 & 2",
            "quoted\nline",
            "漢字漢（かん）です", // the ruby base text stays, its reading is added in brackets
            "Last paragraph with an unclosed tag and a stray end.",
        )) {
            assertTrue(expected in text, "missing: $expected")
        }
        assertTrue(blocks.none { it is ContentBlock.TextBlock && it.text.isBlank() })
    }

    @Test(timeout = 60000)
    fun stylesheetsSurviveEveryTruncation() {
        val css = "@import url(x.css); @media all { p, p.x > b:first-child { text-align: justify !important; } }\n" +
            "/* unterminated comment\n.j { font-family: \"unterminated; color: red }\n#a#b#c { width: calc(1em + }\n@font-face {}"
        eachPrefix(css) { prefix -> survives("css prefix ${prefix.length}") { CssStylesheet.parse(prefix) } }
    }

    @Test(timeout = 60000)
    fun fictionBooksSurviveEveryTruncation() {
        eachPrefix(FICTION_BOOK) { prefix -> survives("fb2 prefix ${prefix.length}") { Fb2Parser.parse(prefix.toByteArray(), "x.fb2") } }
    }

    @Test(timeout = 60000)
    fun plainTextAndMarkdownSurviveEveryTruncation() {
        eachPrefix(TXT) { prefix -> survives("txt prefix ${prefix.length}") { TxtParser.parse(prefix.toByteArray(), "书.txt") } }
        eachPrefix(MARKDOWN) { prefix -> survives("markdown prefix ${prefix.length}") { MarkdownParser.parse(prefix.toByteArray(), "x.md") } }
        eachPrefix("```kotlin\nval x = \"\"\"\n[unclosed](http://x\n*emph **a __b _c ~~d\n| a | b\n| --- | ---\n> quote\n# h\n") { prefix ->
            survives("awkward markdown ${prefix.length}") { MarkdownParser.parse(prefix.toByteArray(), "x.md") }
        }
    }

    @Test(timeout = 60000)
    fun epubsSurviveTruncationAndCorruption() {
        val intact = epub()
        // Cut short at many points: an interrupted download.
        for (length in intact.size / 200 until intact.size step intact.size / 200) {
            val file = write("cut.epub", intact.copyOf(length))
            survives("epub cut at $length") { readEverything(file) }
        }
        // Bytes flipped at random: a damaged sector, a bad conversion.
        val random = Sequence(20130501L)
        for (round in 0 until 300) {
            val damaged = intact.copyOf()
            repeat(1 + random.nextInt(6)) {
                damaged[random.nextInt(damaged.size)] = random.nextInt(256).toByte()
            }
            val file = write("damaged.epub", damaged)
            survives("epub damaged in round $round") { readEverything(file) }
        }
        assertTrue(intact.size > 2000)
    }

    @Test(timeout = 60000)
    fun comicsSurviveEveryTruncation() = runBlocking {
        val intact = comic()
        for (length in 0 until intact.size step 9) {
            val file = write("cut.cbz", intact.copyOf(length))
            survives("comic cut at $length") {
                CbzDocument(file).use { document ->
                    runBlocking { repeat(document.chapterCount) { index -> document.loadChapter(index) } }
                    document.metadata.cover
                }
            }
        }
        CbzDocument(write("whole.cbz", intact)).use { document -> assertEquals(3, document.chapterCount) }
    }

    @Test(timeout = 60000)
    fun randomBytesNeverCrashTheCharsetDetector() {
        val random = Sequence(42L)
        for (round in 0 until 400) {
            val bytes = ByteArray(random.nextInt(300)) { random.nextInt(256).toByte() }
            survives("random bytes $round") { CharsetDetector.decode(bytes) }
        }
    }

    private fun readEverything(file: File) {
        EpubDocument(file).use { document ->
            repeat(document.chapterCount) { index ->
                survives("chapter $index") {
                    val chapter = runBlocking { document.loadChapter(index) }
                    for (block in chapter.blocks) {
                        if (block is ContentBlock.ImageBlock) survives("image ${block.source}") { document.openImage(block.source)?.use { it.read() } }
                    }
                }
            }
        }
    }

    private fun epub(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("mimetype", "application/epub+zip".toByteArray())
            entry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""".toByteArray())
            entry("OEBPS/content.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
                <metadata><dc:identifier id="i">urn:uuid:1</dc:identifier><dc:title>书</dc:title></metadata>
                <manifest>
                  <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                  <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                  <item id="css" href="style.css" media-type="text/css"/>
                  <item id="pic" href="images/pic.png" media-type="image/png"/>
                </manifest>
                <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
              </package>""".toByteArray())
            entry("OEBPS/style.css", "p { text-indent: 2em }\n".toByteArray())
            entry("OEBPS/text/ch1.xhtml", HTML.toByteArray())
            entry("OEBPS/text/ch2.xhtml", "<html><body><p><img src=\"../images/pic.png\"/></p></body></html>".toByteArray())
            entry("OEBPS/images/pic.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0))
        }
        return out.toByteArray()
    }

    private fun write(name: String, bytes: ByteArray): File = File(directory, name).apply { writeBytes(bytes) }

    /** A three-page comic: enough of a zip for truncating it to be worth testing. */
    private fun comic(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (page in listOf("page1.png", "page2.png", "page10.png")) {
                zip.putNextEntry(ZipEntry(page))
                zip.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, page.length.toByte()))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private companion object {
        val HTML = """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
            <head><title>Ch &amp; Co</title><link rel="stylesheet" href="s.css"/></head>
            <body>
            <div class="chapter"><h1 id="c1" class="title">第一章 &lt;开始&gt;</h1>
            <p class="first" style="text-align: justify">First&nbsp;paragraph with <b>bold</b>, <i>italic</i>, <span class="x">span</span> and a <a href="n.xhtml#n1">note</a>[<a epub:type="noteref" href="#n1">1</a>].</p>
            <p>第二段，带有<em>强调</em>和<strong>重点</strong>。</p>
            <ul><li>one<ol type="a"><li>nested</li></ol></li><li>two</li></ul>
            <table><tr><th>A</th><td>1 &amp; 2</td></tr></table>
            <blockquote><p>quoted<br>line</p></blockquote>
            <img src="../images/pic%201.png" alt="pic" width="300" height="400"/>
            <pre>  keep   this
                as is  </pre>
            <svg xmlns="http://www.w3.org/2000/svg"><image xlink:href="x.png"/></svg>
            <p>漢字<ruby>漢<rt>かん</rt></ruby>です。</p>
            <script type="text/javascript">if (a < b && c > d) { document.write("</p>"); }</script>
            <p>Last paragraph with an unclosed <b>tag and a stray </i> end.</p>
            </div></body></html>
        """.trimIndent()

        val FICTION_BOOK = """<?xml version="1.0" encoding="UTF-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
              <description><title-info><genre>prose</genre><author><first-name>A</first-name><last-name>B</last-name></author>
                <book-title>书名</book-title><annotation><p>简介</p></annotation><coverpage><image l:href="#cover.jpg"/></coverpage>
              </title-info></description>
              <body><title><p>书名</p></title><epigraph><p>题词</p></epigraph>
                <section id="s1"><title><p><strong>第一章</strong></p></title><p>正文 &lt;b&gt;带注<a l:href="#n1">[1]</a>。</p>
                  <poem><stanza><v>一</v><v>二</v></stanza><text-author>某人</text-author></poem>
                  <table><tr><td>甲</td></tr></table><image l:href="#cover.jpg"/>
                  <section><title><p>一</p></title><empty-line/><p style="italic">小节</p></section>
                </section>
                <section><title><p>第二章</p></title><p>结束</p></section>
              </body>
              <body name="notes"><title><p>注释</p></title><section id="n1"><title><p>1</p></title><p>注释内容</p></section></body>
              <binary id="cover.jpg" content-type="image/jpeg">/9j/4AAQSkZJRgABAQEAYABgAAD/2Q==</binary>
            </FictionBook>
        """.trimIndent()

        val TXT = "书名_作者\n作者：某人\n\n第一章 开始\n正文一。\n第二章 发展\n1. 条目\n2. 条目\nChapter 3\nIt goes on\nand on here\n第三卷 第四\n第三章 结束\r\n正文\u0000。\uFFFF".replace("\r\n", "\n")

        val MARKDOWN = "# 标题\n\n[unclosed](http://x\n*emph **a __b _c ~~d\n\n| a | b |\n| --- | --- |\n| 1 | 2 |\n\n> quote\n\n```kotlin\nval x = \"\"\"\n```\n\n## 二\n\n---\n===\n- a\n===\n"
    }
}
