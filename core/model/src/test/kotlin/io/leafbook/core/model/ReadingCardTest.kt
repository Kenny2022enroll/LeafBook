package io.leafbook.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadingCardTest {
    private fun book(title: String = "三体", author: String = "刘慈欣") = Book(
        id = 1,
        filePath = "/books/three.epub",
        title = title,
        author = author,
        format = BookFormat.EPUB,
    )

    private fun mark(text: String, id: Long = 1) = Highlight(
        id = id,
        bookId = 1,
        chapterIndex = 0,
        startChar = 0,
        endChar = text.length,
        text = text,
    )

    @Test
    fun theFirstMarkBecomesTheQuote() {
        val card = ReadingCards.build(
            book = book(),
            percent = 1f,
            readingMillis = 3_600_000,
            highlights = listOf(mark("给岁月以文明"), mark("不要回答")),
            finishedAt = 0,
        )

        assertEquals("给岁月以文明", card.quote)
        assertEquals(2, card.highlightCount)
        assertTrue(card.isFinished)
    }

    @Test
    fun aMarkWithoutWordsIsSkipped() {
        val card = ReadingCards.build(
            book = book(),
            percent = 1f,
            readingMillis = 0,
            highlights = listOf(mark("   "), mark("不要回答")),
            finishedAt = 0,
        )

        assertEquals("不要回答", card.quote)
    }

    @Test
    fun theQuoteIsShortEnoughForACard() {
        val long = "字".repeat(400)
        val card = ReadingCards.build(
            book = book(),
            percent = 1f,
            readingMillis = 0,
            highlights = listOf(mark(long)),
            finishedAt = 0,
        )

        assertEquals(ReadingCards.MAX_QUOTE, card.quote.length)
    }

    @Test
    fun theTextSaysWhatWasReadAndForHowLong() {
        val card = ReadingCards.build(
            book = book(),
            percent = 1f,
            readingMillis = 3_720_000,
            highlights = listOf(mark("给岁月以文明")),
            finishedAt = 0,
        )

        val text = card.asText("2026年12月12日", ReadingCards.durationLabel(card.readingMillis))

        assertTrue(text.contains("《三体》"))
        assertTrue(text.contains("刘慈欣"))
        assertTrue(text.contains("读完于 2026年12月12日"))
        assertTrue(text.contains("1 小时 2 分钟"))
        assertTrue(text.contains("划了 1 处"))
        assertTrue(text.contains("「给岁月以文明」"))
        assertTrue(text.contains("用叶舟读的"))
    }

    @Test
    fun aHalfReadBookSaysSo() {
        val card = ReadingCards.build(book(), 0.4f, 0, emptyList(), 0)

        val text = card.asText("2026年12月12日", "0 分钟")

        assertTrue(text.contains("读到 2026年12月12日"))
        assertTrue(!text.contains("划了"))
    }

    @Test
    fun durationsAreWrittenTheWayPeopleSayThem() {
        assertEquals("0 分钟", ReadingCards.durationLabel(0))
        assertEquals("12 分钟", ReadingCards.durationLabel(12 * 60_000L))
        assertEquals("2 小时", ReadingCards.durationLabel(2 * 3_600_000L))
        assertEquals("2 小时 5 分钟", ReadingCards.durationLabel(2 * 3_600_000L + 5 * 60_000L))
    }

    @Test
    fun aBookWithoutANameFallsBackToItsFile() {
        val card = ReadingCards.build(book(title = ""), 0f, 0, emptyList(), 0)

        assertEquals("three.epub", card.title)
    }
}
