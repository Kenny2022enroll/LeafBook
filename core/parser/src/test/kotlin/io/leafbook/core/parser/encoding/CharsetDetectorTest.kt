package io.leafbook.core.parser.encoding

import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertEquals

class CharsetDetectorTest {
    private fun charset(name: String) = Charset.forName(name)

    /** The text must come back exactly as written, whichever charset is picked to read it. */
    private fun assertDecodes(encoding: String, text: String) {
        val bytes = text.toByteArray(charset(encoding))
        val detected = CharsetDetector.detect(bytes).name()
        assertEquals(text, CharsetDetector.decode(bytes), "a $encoding file read as $detected")
    }

    @Test
    fun byteOrderMarksWin() {
        assertEquals(Charsets.UTF_8, CharsetDetector.detect("\uFEFF中文".toByteArray(Charsets.UTF_8)))
        assertEquals(Charsets.UTF_16LE, CharsetDetector.detect("\uFEFF中文abc".toByteArray(Charsets.UTF_16LE)))
        assertEquals(Charsets.UTF_16BE, CharsetDetector.detect("\uFEFF中文abc".toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun decodeDropsTheByteOrderMark() {
        assertEquals("中文", CharsetDetector.decode("\uFEFF中文".toByteArray(Charsets.UTF_8)))
        assertEquals("中文abc", CharsetDetector.decode("\uFEFF中文abc".toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun utf8IsVerifiedStructurally() {
        // The lead byte's top nibble names the length of the sequence; every one of them must pass.
        val samples = listOf(
            "这是一个简体中文的测试文本，我们一起来读书吧。Naïve café — “quotes”…",
            "這是一個繁體中文的測試文章。我們一起讀書，享受閱讀的樂趣。",
            "こんにちは！カタカナとひらがな。한국어 텍스트입니다。",
            // Lead bytes C9..CF (Latin Extended, Greek, Cyrillic) and E8..EF (the top of the BMP).
            "\u011B\u0160\u017E\u01C7\u01CC\u01F1\u01F3\u03E1\u03FD\u1FF7\u20AC\u4FDD\u5B9A\uFF01\uAC00",
            // Lead byte F0..F4: four-byte sequences.
            "emoji \uD83D\uDE00 and rare ideographs \uD840\uDC00 \uD869\uDEA5 \uD87E\uDD1C \uD900\uDC00 \uDBFF\uDFFF",
        )
        for (sample in samples) assertEquals(Charsets.UTF_8, CharsetDetector.detect(sample.toByteArray()), sample)
    }

    @Test
    fun chineseIsToldFromKoreanAndJapanese() {
        assertDecodes("GB18030", "这是一段简体中文的测试文本。我们一起来读书吧，书中的故事发生在一个很小的城市里。那时候的人们还没有手机，大家都喜欢在茶馆里聊天。\n第二章 时间过得很快，一转眼春天就到了。")
        assertDecodes("GB18030", "第一章 Begin\n这是 Chapter 1 的内容，ASCII letters mixed with 汉字. The quick brown fox jumps over the lazy dog. 一二三四五。")
        assertDecodes("Big5", "這是一段繁體中文的測試文章。我們一起讀書，享受閱讀的樂趣。書中的故事發生在一個很小的城市裡，那時候的人們還沒有手機，大家都喜歡在茶館裡聊天。\n第二章　時間過得很快，一轉眼春天就到了。")
        val japanese = "これは日本語のテキストです。ひらがなとカタカナが混ざっています。東京の夏はとても暑くて、毎日のように汗をかきます。\n次の行も読みやすくなっています。"
        assertDecodes("Shift_JIS", japanese)
        assertDecodes("EUC-JP", japanese)
        assertDecodes("EUC-KR", "이것은 한국어 텍스트입니다. 한글과 한자가 섞여 있습니다. 서울의 여름은 매우 덥고 습해서 불편하지만, 사람들은 여전히 바쁘게 살아갑니다.\n다음 줄에는 더 많은 내용이 있습니다.")
    }

    @Test
    fun singleByteTextIsReadWithTheRightAlphabet() {
        assertDecodes(
            "windows-1251",
            "Это русский текст для проверки определения кодировки. Все счастливые семьи похожи друг на друга, " +
                "каждая несчастливая семья несчастлива по-своему. В 2019 году читатели скачали 125 книг.\nВторая строка тоже на русском языке.",
        )
        assertDecodes(
            "windows-1252",
            "C'est l'été à Paris. «Bonjour» — naïve café, ¿qué pasa? Über allen Gipfeln ist Ruh. Ça va très bien, grâce à vous. " +
                "El niño pequeño está aquí; seu coração está cansado. “Hello,” she said — “it’s fine.”",
        )
    }

    @Test
    fun shortTextsStillComeBackReadable() {
        assertDecodes("GB18030", "中文")
        assertDecodes("GB18030", "你好，世界。")
        assertDecodes("windows-1252", "“Hello,” she said — “it’s fine.”")
        assertDecodes("windows-1251", "Привет")
    }

    @Test
    fun strayNullBytesDoNotTurnChineseIntoUtf16() {
        assertDecodes("GB18030", "第一章 起源\u0000这是一个很长的章节，里面有很多常见的内容，用来确认 stray null bytes 不会影响判断。\n第二章\u0000正文继续，我们一起来读书吧。")
    }

    @Test
    fun utf16WithoutMarkIsFoundThroughItsAsciiLineBreaks() {
        val lines = (1..40).joinToString("\n") { "Line ${it} of the text" }
        assertEquals(Charsets.UTF_16LE, CharsetDetector.detect(lines.toByteArray(Charsets.UTF_16LE)))
        assertEquals(Charsets.UTF_16BE, CharsetDetector.detect(lines.toByteArray(Charsets.UTF_16BE)))

        // "一" is U+4E00, so Chinese UTF-16 has zeros on both parities and needs the plausibility test.
        val chinese = (1..40).joinToString("\n") { "第${it}章的内容，这是一段比较长的中文文字，用来测试没有字节序标记的UTF16编码。第${it}段。" }
        assertEquals(chinese, CharsetDetector.decode(chinese.toByteArray(Charsets.UTF_16LE)))
        assertEquals(chinese, CharsetDetector.decode(chinese.toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun xmlDeclarationSelectsTheDeclaredEncoding() {
        val xml = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><book>Café</book>"
        assertEquals(charset("ISO-8859-1"), CharsetDetector.detect(xml.toByteArray(charset("ISO-8859-1"))))
        assertEquals("Café", CharsetDetector.decode(xml.toByteArray(charset("ISO-8859-1"))).substringAfter("<book>").substringBefore("</book>"))
    }

    @Test
    fun declaredUtf16StillNeedsItsMarkOrLineBreaks() {
        // An XML declaration cannot describe UTF-16 reliably (it is read as single bytes), so the
        // declaration is ignored for the Unicode charsets and structural detection decides.
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-16\"?>\n<book>text</book>"
        assertEquals(Charsets.UTF_16BE, CharsetDetector.detect(xml.toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun largeFilesAreDecidedFromTheirHead() {
        val paragraph = "这是一个简体中文的测试文本，我们一起来读书吧。书中的故事很精彩，读起来让人爱不释手。"
        val text = (1..6000).joinToString("\n") { "第${it}章 $paragraph" } // far more than the 64 KB that are examined
        assertEquals(text, CharsetDetector.decode(text.toByteArray(charset("GB18030"))))
    }

    @Test
    fun pureAsciiIsUtf8() {
        assertEquals(Charsets.UTF_8, CharsetDetector.detect("Just plain ascii text, nothing special here.".toByteArray()))
    }
}
