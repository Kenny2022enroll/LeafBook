package io.leafbook.core.parser.epub

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextSpan
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.ParseException
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpubDocumentTest {
    private val tempFiles = ArrayList<File>()
    private val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 7, 8, 9, 10, 11, 12)
    private val picture = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)
    private val plate = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 1, 2, 3, 4)

    @AfterTest
    fun deleteTempFiles() {
        tempFiles.forEach { it.delete() }
    }

    private fun zip(suffix: String, vararg entries: Pair<String, ByteArray>): File {
        val file = File.createTempFile("leafbook-", suffix)
        tempFiles += file
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            for ((path, bytes) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    /** Message of the [ParseException] that [block] runs into. */
    private fun failureOf(block: () -> Unit): String = assertFailsWith<ParseException>(block = block).message ?: ""

    private fun epub3(): File = zip(
        ".epub",
        "mimetype" to "application/epub+zip".toByteArray(),
        "META-INF/container.xml" to CONTAINER.toByteArray(),
        "OEBPS/content.opf" to PACKAGE_3.toByteArray(),
        "OEBPS/toc.xhtml" to NAVIGATION.toByteArray(),
        "OEBPS/toc.ncx" to STALE_NCX.toByteArray(),
        "OEBPS/styles/main.css" to "p.first { text-indent: 0 }\n".toByteArray(),
        "OEBPS/text/ch1.xhtml" to CHAPTER_1.toByteArray(),
        "OEBPS/text/ch2.xhtml" to chapter2(),
        "OEBPS/text/ch3.xhtml" to CHAPTER_3.toByteArray(),
        "OEBPS/text/diagram.svg" to "<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray(),
        "OEBPS/images/cover.jpg" to cover,
        "OEBPS/images/pic.png" to picture,
        "OEBPS/images/plate.jpg" to plate,
    )

    /** The second chapter carries its picture as a data URI. */
    private fun chapter2(): ByteArray {
        val inline = "data:image/png;base64," + Base64.getEncoder().encodeToString(picture)
        return """<?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>2</title></head>
            <body><h2 id="top">第二章 寂静的春天</h2><p>正文。</p><p><img src="$inline" alt="inline"/></p></body></html>
        """.trimIndent().toByteArray()
    }

    /** An EPUB 2 package whose files are stored in lower case while the markup spells them differently. */
    private fun epub2(): File = zip(
        ".epub",
        "META-INF/container.xml" to CONTAINER.replace("OEBPS/content.opf", "content.opf").toByteArray(),
        "content.opf" to PACKAGE_2.toByteArray(),
        "toc.ncx" to NCX.toByteArray(),
        "text/ch1.xhtml" to """<html><head><title>1</title></head><body><p>Text <a href="Ch2.xhtml">next</a>.</p></body></html>""".toByteArray(),
        "text/ch2.xhtml" to """<html><body><h2 id="top">Second</h2><p>Body.</p></body></html>""".toByteArray(),
        "text/cover.xhtml" to """<html><body><div class="wrap"><img src="../Images/Image00001.jpg" alt="cover"/></div></body></html>""".toByteArray(),
        "images/image00001.jpg" to cover,
    )

    /**
     * The name of a chapter is the one the table of contents gives it, and the shallowest entry
     * wins: a chapter that is also a part of a part is named by the part it belongs to.
     *
     * The table of contents is read once for the whole book and not once for every chapter: a
     * book with a thousand chapters and a thousand entries would otherwise be read a million
     * times over, which is the slowest part of opening a big book by far.
     */
    @Test
    fun theShallowestEntryInTheTableOfContentsNamesTheChapter() {
        val file = zip(
            ".epub",
            "META-INF/container.xml" to CONTAINER.replace("OEBPS/content.opf", "content.opf").toByteArray(),
            "content.opf" to PACKAGE_2.toByteArray(),
            "toc.ncx" to NESTED_NCX.toByteArray(),
            "text/ch1.xhtml" to "<html><body><p>一。</p></body></html>".toByteArray(),
            "text/ch2.xhtml" to "<html><body><p>二。</p></body></html>".toByteArray(),
        )

        EpubDocument(file).use { document ->
            assertEquals(listOf("第一章", "第二章"), document.chapterTitles)
        }
    }

    @Test
    fun packageMetadataAndReadingOrder() {
        EpubDocument(epub3()).use { document ->
            val metadata = document.metadata
            assertEquals("三体", metadata.title)
            assertEquals("刘慈欣", metadata.author)
            assertEquals("zh-CN", metadata.language)
            assertEquals("重庆出版社", metadata.publisher)
            assertEquals("一部科幻小说。", metadata.description)
            assertEquals("2008-05-01", metadata.publishDate)
            assertEquals("9787536692930", metadata.isbn)
            assertEquals(listOf("科幻", "小说"), metadata.subjects)
            assertEquals("地球三部曲", metadata.seriesName)
            assertEquals(1.0, metadata.seriesIndex)
            assertEquals(BookFormat.EPUB, metadata.format)
            assertContentEquals(cover, metadata.cover)
            // The SVG on the spine is read through the fallback image declared for it.
            assertEquals(4, document.chapterCount)
            assertEquals(4, metadata.chapterCount)
            assertEquals(listOf("第一章 疯狂年代", "第二章 寂静的春天", "plate", "第三章 红岸"), document.chapterTitles)
            assertEquals(
                listOf(CHAPTER_1.toByteArray(), chapter2(), plate, CHAPTER_3.toByteArray()).map { it.size.toLong() },
                metadata.chapterSizes,
            )
            assertEquals(CHAPTER_1.toByteArray().size.toLong(), document.chapterSize(0))
            assertEquals(plate.size.toLong(), document.chapterSize(2))
        }
    }

    @Test
    fun theNavigationDocumentWinsOverAStaleNcx() {
        EpubDocument(epub3()).use { document ->
            assertEquals(
                listOf(
                    TocEntry("第一章 疯狂年代", 0),
                    TocEntry("一节", 0, level = 1, anchor = "s2"),
                    TocEntry("第二章 寂静的春天", 1),
                    TocEntry("第三章 红岸", 3),
                ),
                document.toc,
            )
        }
    }

    @Test
    fun chaptersAreConvertedWithTheirStylesheetAndResolvedLinks() {
        EpubDocument(epub3()).use { document ->
            val chapter = runBlocking { document.loadChapter(0) }
            assertEquals("第一章 疯狂年代", chapter.title)
            assertEquals("OEBPS/text/ch1.xhtml", chapter.sourceHref)
            val blocks = chapter.blocks
            val textBlocks = blocks.filterIsInstance<ContentBlock.TextBlock>()
            assertEquals(listOf("第一章 疯狂年代", "第一段，带粗体。", "第二节的话。", "见下一章、外链与本页。", "脚注[1]。"), textBlocks.map { it.text })
            assertEquals(listOf(BlockStyle.HEADING1, BlockStyle.BODY, BlockStyle.BODY, BlockStyle.BODY, BlockStyle.BODY), textBlocks.map { it.style })
            assertTrue(textBlocks[0].keepWithNext)
            assertEquals(listOf(TextSpan(5, 7, setOf(InlineStyle.BOLD))), textBlocks[1].spans)
            // `text-indent: 0` in the stylesheet opts the first paragraph out of the reader's indent.
            assertEquals(false, textBlocks[1].indent)
            assertEquals(null, textBlocks[2].indent)

            val image = blocks[3]
            assertIs<ContentBlock.ImageBlock>(image)
            assertEquals("OEBPS/images/pic.png", image.source)
            assertEquals("示意图", image.alt)

            val links = textBlocks[3]
            // A link to its own file is resolved like any other file, the reader then finds it on the spine.
            assertEquals(
                listOf("下一章" to "OEBPS/text/ch2.xhtml#top", "外链" to "https://example.com/x", "本页" to "OEBPS/text/ch1.xhtml#s2"),
                links.spans.map { links.text.substring(it.start, it.end) to it.link },
            )
            // After the heading (8) and the first paragraph (8) with a separator each.
            assertEquals(mapOf("s1" to 0, "s2" to 18), chapter.anchors)
            // The footnote marked with epub:type is no paragraph of the chapter; it rides on its reference.
            assertEquals("这是弹窗脚注。", textBlocks[4].spans.single().note)

            document.openImage("OEBPS/images/pic.png")!!.use { assertContentEquals(picture, it.readBytes()) }
            assertNull(document.openImage("OEBPS/images/missing.png"))

            assertEquals(LinkTarget.Internal(1, "top"), document.resolveTarget("OEBPS/text/ch2.xhtml#top"))
            assertEquals(LinkTarget.Internal(CURRENT_CHAPTER, "s2"), document.resolveTarget("#s2"))
            assertEquals(LinkTarget.External("https://example.com/x"), document.resolveTarget("https://example.com/x#frag"))
            assertNull(document.resolveTarget("OEBPS/styles/main.css"))
        }
    }

    @Test
    fun imageSpineItemsAndInlineImages() {
        EpubDocument(epub3()).use { document ->
            val imageChapter = runBlocking { document.loadChapter(2) }
            assertEquals("plate", imageChapter.title)
            assertEquals(listOf(ContentBlock.ImageBlock("OEBPS/images/plate.jpg")), imageChapter.blocks)
            document.openImage("OEBPS/images/plate.jpg")!!.use { assertContentEquals(plate, it.readBytes()) }

            val second = runBlocking { document.loadChapter(1) }
            assertEquals(mapOf("top" to 0), second.anchors)
            val inline = second.blocks.last() as ContentBlock.ImageBlock
            assertTrue(inline.source.startsWith("data:image/png;base64,"))
            document.openImage(inline.source)!!.use { assertContentEquals(picture, it.readBytes()) }

            assertFailsWith<ParseException> { runBlocking { document.loadChapter(9) } }
        }
    }

    @Test
    fun epub2PackagesReadTheNcxTheGuideAndMismatchedCase() {
        EpubDocument(epub2()).use { document ->
            assertEquals(
                listOf(TocEntry("First Chapter", 0), TocEntry("Second Chapter", 1, anchor = "top")),
                document.toc,
            )
            assertEquals(listOf("First Chapter", "Second Chapter"), document.chapterTitles)
            val metadata = document.metadata
            assertEquals("Old Book", metadata.title)
            assertEquals("Jane Doe", metadata.author)
            assertEquals("0198534531", metadata.isbn)
            assertNull(metadata.language)
            // "010101" is the dummy date some tools write; it is not a date.
            assertNull(metadata.publishDate)
            // The cover is the bitmap inside the page the guide points at.
            assertContentEquals(cover, metadata.cover)
            document.openImage("Images/Image00001.jpg")!!.use { assertContentEquals(cover, it.readBytes()) }

            val first = runBlocking { document.loadChapter(0) }
            val paragraph = first.blocks.single() as ContentBlock.TextBlock
            assertEquals("Text next.", paragraph.text)
            assertEquals("Text/Ch2.xhtml", paragraph.spans.single().link)
            val target = requireNotNull(paragraph.spans.single().link)
            assertEquals(LinkTarget.Internal(1, null), document.resolveTarget(target))
        }
    }

    @Test
    fun withoutATableOfContentsChaptersAreNamedAfterTheirFiles() {
        val file = zip(
            ".epub",
            "META-INF/container.xml" to CONTAINER.toByteArray(),
            "OEBPS/content.opf" to """
                <?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">urn:uuid:1</dc:identifier><dc:title>Bare</dc:title>
                  </metadata>
                  <manifest>
                    <item id="a" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="b" href="text/chapter_two.html" media-type="text/html"/>
                  </manifest>
                  <spine><itemref idref="a"/><itemref idref="b"/></spine>
                </package>
            """.trimIndent().toByteArray(),
            "OEBPS/text/ch1.xhtml" to "<html><body><p>One.</p></body></html>".toByteArray(),
            "OEBPS/text/chapter_two.html" to "<html><body><p>Two.</p></body></html>".toByteArray(),
        )
        EpubDocument(file).use { document ->
            assertEquals(listOf(TocEntry("", 0), TocEntry("", 1)), document.toc)
            assertEquals(listOf("ch1", "chapter two"), document.chapterTitles)
            val texts = (0 until 2).flatMap { index ->
                runBlocking { document.loadChapter(index) }.blocks.map { (it as ContentBlock.TextBlock).text }
            }
            assertEquals(listOf("One.", "Two."), texts)
        }
    }

    @Test
    fun anEpubWithoutAContainerDocumentStillOpens() {
        val file = zip(
            ".epub",
            "OPS/content.opf" to """<?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>无容器</dc:title></metadata>
                  <manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest>
                  <spine><itemref idref="c1"/></spine>
                </package>
            """.trimIndent().toByteArray(),
            "OPS/ch1.xhtml" to "<html><body><p>正文。</p></body></html>".toByteArray(),
        )
        EpubDocument(file).use { document ->
            assertEquals("无容器", document.metadata.title)
            assertEquals(1, document.chapterCount)
            assertEquals("正文。", runBlocking { document.loadChapter(0) }.blocks.filterIsInstance<ContentBlock.TextBlock>().single().text)
        }
    }

    @Test
    fun brokenFilesAreRejectedWithAClearMessage() {
        val noContainer = zip(".epub", "readme.txt" to "hello".toByteArray())
        assertEquals(
            "This file is not an EPUB: META-INF/container.xml is missing",
            failureOf { EpubDocument(noContainer) },
        )

        val notAZip = File.createTempFile("leafbook-", ".epub").also(tempFiles::add).apply { writeText("not a zip") }
        assertFailsWith<ParseException> { EpubDocument(notAZip) }

        val noPackage = zip(".epub", "META-INF/container.xml" to CONTAINER.toByteArray())
        assertEquals(
            "The EPUB package document is missing or unreadable",
            failureOf { EpubDocument(noPackage) },
        )

        val emptySpine = zip(
            ".epub",
            "META-INF/container.xml" to CONTAINER.toByteArray(),
            "OEBPS/content.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
                <metadata><dc:identifier id="i">x</dc:identifier><dc:title>x</dc:title></metadata><manifest></manifest><spine></spine></package>""".toByteArray(),
        )
        assertEquals("This EPUB has no readable content", failureOf { EpubDocument(emptySpine) })
    }

    private companion object {
        val CONTAINER = """<?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent()

        val PACKAGE_3 = """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="zh">
              <metadata xmlns:opf="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="bookid">urn:uuid:1234</dc:identifier>
                <dc:identifier opf:scheme="ISBN">978-7-5366-9293-0</dc:identifier>
                <dc:title>三体</dc:title>
                <dc:creator opf:role="aut" opf:file-as="Liu, Cixin">刘慈欣</dc:creator>
                <dc:creator opf:role="ill">某插画师</dc:creator>
                <dc:language>zh-CN</dc:language>
                <dc:publisher>重庆出版社</dc:publisher>
                <dc:description>&lt;p&gt;一部&lt;b&gt;科幻&lt;/b&gt;小说。&lt;/p&gt;</dc:description>
                <dc:date>2008-05-01T00:00:00Z</dc:date>
                <dc:subject>科幻</dc:subject>
                <dc:subject>小说</dc:subject>
                <meta name="cover" content="cover-img"/>
                <meta name="calibre:series" content="地球三部曲"/>
                <meta name="calibre:series_index" content="1"/>
              </metadata>
              <manifest>
                <item id="nav" href="toc.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                <item id="c3" href="text/ch3.xhtml" media-type="application/xhtml+xml"/>
                <item id="diagram" href="text/diagram.svg" media-type="image/svg+xml" fallback="plate-img"/>
                <item id="plate-img" href="images/plate.jpg" media-type="image/jpeg"/>
                <item id="cover-img" href="images/cover.jpg" media-type="image/jpeg"/>
                <item id="css" href="styles/main.css" media-type="text/css"/>
                <item id="pic" href="images/pic.png" media-type="image/png"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="c1"/>
                <itemref idref="c2"/>
                <itemref idref="diagram"/>
                <itemref idref="c3"/>
              </spine>
            </package>
        """.trimIndent()

        val NAVIGATION = """<?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:ops="http://www.idpf.org/2007/ops">
            <head><title>目录</title></head>
            <body>
              <nav ops:type="toc">
                <h1>目录</h1>
                <ol>
                  <li><a href="text/ch1.xhtml">第一章 疯狂年代</a>
                    <ol><li><a href="text/ch1.xhtml#s2">一节</a></li></ol>
                  </li>
                  <li><a href="text/ch2.xhtml">第二章 寂静的春天</a></li>
                  <li><a href="text/ch3.xhtml">第三章 红岸</a></li>
                </ol>
              </nav>
              <nav ops:type="landmarks" hidden="hidden"><ol><li><a ops:type="cover" href="text/ch1.xhtml">封面</a></li></ol></nav>
            </body>
            </html>
        """.trimIndent()

        val STALE_NCX = """<?xml version="1.0"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>
                <navPoint id="n1" playOrder="1"><navLabel><text>过时的标题</text></navLabel><content src="text/ch1.xhtml"/></navPoint>
              </navMap>
            </ncx>
        """.trimIndent()

        val CHAPTER_1 = """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/1999/xhtml">
            <head>
              <title>第一章</title>
              <link rel="stylesheet" type="text/css" href="../styles/main.css"/>
            </head>
            <body>
              <h1 id="s1" class="chapter-title">第一章 疯狂年代</h1>
              <p class="first">第一段，带<strong>粗体</strong>。</p>
              <p id="s2">第二节的话。</p>
              <p><img src="../images/pic.png" alt="示意图"/></p>
              <p>见<a href="ch2.xhtml#top">下一章</a>、<a href="https://example.com/x">外链</a>与<a href="ch1.xhtml#s2">本页</a>。</p>
              <p>脚注<a epub:type="noteref" href="#fn1">[1]</a>。</p>
              <aside epub:type="footnote" id="fn1">这是弹窗脚注。</aside>
            </body>
            </html>
        """.trimIndent()

        val CHAPTER_3 = """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>第三章的内容。</p></body></html>"""

        val PACKAGE_2 = """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="uid">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
                <dc:identifier id="uid">urn:uuid:abcd-1234</dc:identifier>
                <dc:identifier opf:scheme="ISBN">0-19-853453-1</dc:identifier>
                <dc:title>Old Book</dc:title>
                <dc:creator>Jane Doe</dc:creator>
                <dc:date>010101</dc:date>
              </metadata>
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="c1" href="Text/Ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="Text/Ch2.xhtml" media-type="application/xhtml+xml"/>
                <item id="cover-page" href="Text/Cover.xhtml" media-type="application/xhtml+xml"/>
                <item id="inside" href="Images/Image00001.jpg" media-type="image/jpeg"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="c1"/>
                <itemref idref="c2"/>
              </spine>
              <guide><reference type="cover" title="Cover" href="Text/Cover.xhtml"/></guide>
            </package>
        """.trimIndent()

        val NCX = """<?xml version="1.0"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>
                <navPoint id="n1" playOrder="1"><navLabel><text>
                  First  Chapter
                </text></navLabel><content src="Text/Ch1.xhtml"/></navPoint>
                <navPoint id="n2" playOrder="2"><navLabel><text>Second Chapter</text></navLabel><content src="Text/Ch2.xhtml#top"/></navPoint>
              </navMap>
            </ncx>
        """.trimIndent()

        /** A table of contents in which a chapter is also a part of a part. */
        val NESTED_NCX = """<?xml version="1.0"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>
                <navPoint id="n1" playOrder="1"><navLabel><text>第一章</text></navLabel><content src="Text/Ch1.xhtml"/>
                  <navPoint id="n1a" playOrder="2"><navLabel><text>第一节</text></navLabel><content src="Text/Ch1.xhtml"/></navPoint>
                </navPoint>
                <navPoint id="n2" playOrder="3"><navLabel><text>第二章</text></navLabel><content src="Text/Ch2.xhtml"/></navPoint>
              </navMap>
            </ncx>
        """.trimIndent()
    }
}
