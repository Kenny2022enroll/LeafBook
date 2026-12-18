package io.leafbook.core.layout

import io.leafbook.core.model.ReaderConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The typography that suits a screen and a book.
 *
 * The reader should not have to know what a line height of 1.65 means, and the same book should
 * read the same way on a small phone and on a tablet. These are the numbers that make that
 * happen.
 */
class AdaptiveTypeTest {

    /** A phone: 360 dp wide, three pixels to a dp. */
    private val phoneWidthPx = 1080f
    private val density = 3f

    @Test
    fun theTypeGrowsWithTheScreenButNotAsFast() {
        val phone = AdaptiveType.baseFontSize(phoneWidthPx, density)
        val tablet = AdaptiveType.baseFontSize(phoneWidthPx * 2f, density)
        assertTrue(tablet > phone, "the type did not grow on a wider screen")
        assertTrue(tablet < phone * 2f, "the type grew as fast as the screen")
    }

    @Test
    fun theMarginIsAShareOfTheScreenWithinReason() {
        val narrow = AdaptiveType.marginFor(phoneWidthPx, density)
        val wide = AdaptiveType.marginFor(phoneWidthPx * 3f, density)
        assertTrue(narrow >= 12f, "the margin is too small")
        assertTrue(narrow <= 30f, "the margin is too large")
        assertTrue(wide > narrow, "a wide screen did not get more margin")
    }

    @Test
    fun theReaderStillSaysHowBigTheTypeShouldBe() {
        val standard = AdaptiveType.typography(ReaderConfig(), phoneWidthPx, density, cjk = true)
        val larger = AdaptiveType.typography(ReaderConfig(fontSize = 27f), phoneWidthPx, density, cjk = true)
        val smaller = AdaptiveType.typography(ReaderConfig(fontSize = 12f), phoneWidthPx, density, cjk = true)
        assertEquals(standard.fontSize * 1.5f, larger.fontSize, 0.01f)
        assertTrue(smaller.fontSize < standard.fontSize, "the smaller type is not smaller")
    }

    @Test
    fun chineseTextIsSetWithATallerLineAndAnIndent() {
        val cjk = AdaptiveType.typography(ReaderConfig(), phoneWidthPx, density, cjk = true)
        val latin = AdaptiveType.typography(ReaderConfig(), phoneWidthPx, density, cjk = false)
        assertTrue(cjk.lineHeight > latin.lineHeight, "the line is not taller for Chinese")
        assertTrue(cjk.paragraphSpacing > latin.paragraphSpacing, "the paragraphs are not further apart")
        assertTrue(cjk.firstLineIndent > 0f, "the first line is not indented")
        assertEquals(0f, latin.firstLineIndent, 0f, "Latin text is indented too")
    }

    @Test
    fun theNumbersOfTheReaderAreUsedWhenTheAdaptationIsOff() {
        val config = ReaderConfig(
            autoTypography = false,
            fontSize = 22f,
            lineHeight = 2.4f,
            paragraphSpacing = 1.5f,
            firstLineIndent = 3f,
            marginHorizontal = 40f,
        )
        val manual = AdaptiveType.typography(config, phoneWidthPx, density, cjk = true)
        assertEquals(22f, manual.fontSize, 0.001f)
        assertEquals(2.4f, manual.lineHeight, 0.001f)
        assertEquals(1.5f, manual.paragraphSpacing, 0.001f)
        assertEquals(3f, manual.firstLineIndent, 0.001f)
        assertEquals(40f, manual.marginHorizontal, 0.001f)
    }

    @Test
    fun theScriptIsTakenFromTheLanguageOrFromTheText() {
        assertTrue(AdaptiveType.isCjk("zh-Hans", "Anything at all"))
        assertTrue(AdaptiveType.isCjk("ja", "Anything at all"))
        assertTrue(AdaptiveType.isCjk("ko", "Anything at all"))
        assertTrue(AdaptiveType.isCjk(null, "永和九年，岁在癸丑，暮春之初"))
        assertTrue(AdaptiveType.isCjk("", "永和九年，岁在癸丑，暮春之初"))
        assertTrue(!AdaptiveType.isCjk("en", "永和九年"))
        assertTrue(!AdaptiveType.isCjk(null, "It was a bright cold day in April"))
    }
}
