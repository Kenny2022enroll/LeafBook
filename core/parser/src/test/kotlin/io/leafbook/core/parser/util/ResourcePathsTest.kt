package io.leafbook.core.parser.util

import io.leafbook.core.parser.util.ImageSniffer.Format
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResourcePathsTest {
    @Test
    fun hrefsResolveAgainstTheirFolderLikeUrls() {
        assertEquals("OEBPS/images/pic 1.jpg", ResourcePaths.resolve("OEBPS/text", "../images/pic%201.jpg"))
        assertEquals("OEBPS/text/ch2.xhtml", ResourcePaths.resolve("OEBPS/text", "ch2.xhtml#top"))
        assertEquals("a/c.xhtml", ResourcePaths.resolve(null, "a/b/../c.xhtml"))
        assertEquals("root.xhtml", ResourcePaths.resolve("OEBPS", "/root.xhtml"))
        assertEquals("up.xhtml", ResourcePaths.resolve("a/b", "../../up.xhtml"))
        // Back slashes are read as separators, the way Windows-written hrefs mean them.
        assertEquals("a/b/c.xhtml", ResourcePaths.resolve("a", "\\b\\c.xhtml"))
        assertEquals("", ResourcePaths.resolve("a", "  "))
        assertEquals("OEBPS/图片/封面.png", ResourcePaths.resolve("OEBPS", "图片/%E5%B0%81%E9%9D%A2.png"))
    }

    @Test
    fun fragmentsAndQueriesAreSeparateFromThePath() {
        assertEquals("a.xhtml", ResourcePaths.stripFragment("a.xhtml#b?c"))
        assertEquals("a.xhtml", ResourcePaths.stripFragment("a.xhtml?x=1"))
        assertEquals("b", ResourcePaths.fragmentOf("a.xhtml#b"))
        assertNull(ResourcePaths.fragmentOf("a.xhtml"))
        assertNull(ResourcePaths.fragmentOf("a.xhtml#"))
    }

    @Test
    fun pathsSplitIntoFolderAndFile() {
        assertEquals("a/b", ResourcePaths.directoryOf("a/b/c.xhtml"))
        assertEquals("", ResourcePaths.directoryOf("c.xhtml"))
        assertEquals("c.xhtml", ResourcePaths.fileNameOf("a/b/c.xhtml"))
    }

    @Test
    fun onlyRealUrlsAreAbsolute() {
        assertTrue(ResourcePaths.isAbsoluteUrl("https://example.com/a.png"))
        assertTrue(ResourcePaths.isAbsoluteUrl("data:image/png;base64,AAAA"))
        assertFalse(ResourcePaths.isAbsoluteUrl("a/b.png"))
        assertFalse(ResourcePaths.isAbsoluteUrl("mailto:x@y.z"))
    }

    @Test
    fun normalisingCollapsesDotSegments() {
        assertEquals("a/b/d", ResourcePaths.normalize("a//b/./c/../d"))
        assertEquals("c", ResourcePaths.normalize("../../c"))
        assertEquals("", ResourcePaths.normalize("/"))
    }

    @Test
    fun percentDecodingIsForUrisNotForms() {
        assertEquals("a b中%", ResourcePaths.percentDecode("a%20b%e4%b8%ad%25"))
        assertEquals("a+b", ResourcePaths.percentDecode("a+b"))
        assertEquals("100%", ResourcePaths.percentDecode("100%"))
        assertEquals("%zz", ResourcePaths.percentDecode("%zz"))
        assertEquals("字", ResourcePaths.percentDecode("字"))
    }
}

class ImageSnifferTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun bitmapFormatsAreToldApartByTheirLeadingBytes() {
        assertEquals(Format.JPEG, ImageSniffer.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00)))
        assertEquals(Format.PNG, ImageSniffer.sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
        assertEquals(Format.GIF, ImageSniffer.sniff(bytes(0x47, 0x49, 0x46, 0x38, 0x39)))
        assertEquals(Format.WEBP, ImageSniffer.sniff(bytes(0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50)))
        // A RIFF container that is not WebP (a WAV file, say) is not an image.
        assertNull(ImageSniffer.sniff(bytes(0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x57, 0x41, 0x56, 0x45)))
    }

    @Test
    fun vectorGraphicsAndTextAreNotBitmaps() {
        assertNull(ImageSniffer.sniff("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()))
        assertNull(ImageSniffer.sniff(bytes(0xFF, 0xD8)))
        assertNull(ImageSniffer.sniff(ByteArray(0)))
        assertFalse(ImageSniffer.isBitmap("not an image".toByteArray()))
    }
}
