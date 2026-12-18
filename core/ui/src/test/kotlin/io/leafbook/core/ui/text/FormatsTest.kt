package io.leafbook.core.ui.text

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatsTest {
    @Test
    fun durationsReadLikeASentence() {
        assertEquals("不到 1 分钟", Formats.duration(0, "zh"))
        assertEquals("不到 1 分钟", Formats.duration(59_000, "zh"))
        assertEquals("45 分钟", Formats.duration(45 * 60_000L, "zh"))
        assertEquals("1 小时", Formats.duration(60 * 60_000L, "zh"))
        assertEquals("2 小时 5 分", Formats.duration(125 * 60_000L, "zh"))
        assertEquals("under a minute", Formats.duration(30_000, "en"))
        assertEquals("45 min", Formats.duration(45 * 60_000L, "en"))
        assertEquals("2 h 5 min", Formats.duration(125 * 60_000L, "en"))
        assertEquals("1 h", Formats.duration(3_600_000L, "en"))
    }

    @Test
    fun shortDurationsFitAChart() {
        assertEquals("0 分", Formats.shortDuration(0, "zh"))
        assertEquals("45 分", Formats.shortDuration(45 * 60_000L, "zh"))
        assertEquals("1 时 5 分", Formats.shortDuration(65 * 60_000L, "zh"))
        assertEquals("45m", Formats.shortDuration(45 * 60_000L, "en"))
        assertEquals("1h 5m", Formats.shortDuration(65 * 60_000L, "en"))
    }

    @Test
    fun percentagesNeverRoundAStartDownToNothing() {
        assertEquals("0%", Formats.percent(0f))
        assertEquals("1%", Formats.percent(0.001f))
        assertEquals("42%", Formats.percent(0.428f))
        assertEquals("99%", Formats.percent(0.999f))
        assertEquals("100%", Formats.percent(1f))
        assertEquals("0%", Formats.percent(-1f))
        assertEquals("100%", Formats.percent(2f))
    }

    @Test
    fun fileSizesUseOneUnitAndEnoughDigits() {
        assertEquals("512 B", Formats.fileSize(512))
        assertEquals("1.5 KB", Formats.fileSize(1536))
        assertEquals("2.0 MB", Formats.fileSize(2L * 1024 * 1024))
        assertEquals("150 MB", Formats.fileSize(150L * 1024 * 1024))
        assertEquals("1.5 GB", Formats.fileSize((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun relativeTimesTurnIntoDatesAfterAWeek() {
        val now = 1_700_000_000_000L
        assertEquals("刚刚", Formats.relativeTime(now - 5_000, now, "zh"))
        assertEquals("3 分钟前", Formats.relativeTime(now - 3 * 60_000, now, "zh"))
        assertEquals("2 小时前", Formats.relativeTime(now - 2 * 3_600_000, now, "zh"))
        assertEquals("3 天前", Formats.relativeTime(now - 3 * 86_400_000L, now, "zh"))
        assertEquals(Formats.date(now - 30 * 86_400_000L), Formats.relativeTime(now - 30 * 86_400_000L, now, "zh"))
        assertEquals("", Formats.relativeTime(0, now, "zh"))
        assertEquals("1 hour ago", Formats.relativeTime(now - 3_600_000, now, "en"))
    }

    @Test
    fun weekdaysAndChapterMetaFollowTheLanguage() {
        // 2024-01-01 was a Monday.
        val monday = java.time.LocalDate.of(2024, 1, 1).toEpochDay()
        assertEquals("一", Formats.weekdayLetter(monday, "zh"))
        assertEquals("M", Formats.weekdayLetter(monday, "en"))
        assertEquals("第 12 章 · 3207 字", Formats.chapterMeta(11, 3207, "zh"))
        assertEquals("Chapter 12 · 3207 characters", Formats.chapterMeta(11, 3207, "en"))
    }

    @Test
    fun chineseIsRecognisedInItsRegionalForms() {
        assertEquals(true, Formats.isChinese("zh"))
        assertEquals(true, Formats.isChinese("zh-CN"))
        assertEquals(true, Formats.isChinese("zh-Hant"))
        assertEquals(false, Formats.isChinese(Locale.ENGLISH.language))
    }
}
