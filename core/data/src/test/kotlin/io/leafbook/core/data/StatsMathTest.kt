package io.leafbook.core.data

import io.leafbook.core.model.ReadingLog
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatsMathTest {
    private val minute = 60_000L

    @Test
    fun daysAreLocalDays() {
        // 17:00 UTC is already the next day in China and still the same day in Los Angeles.
        val moment = java.time.LocalDateTime.of(2024, 11, 11, 17, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val utc = StatsMath.dayOf(moment, ZoneOffset.UTC)
        assertEquals(utc + 1, StatsMath.dayOf(moment, ZoneOffset.ofHours(8)))
        assertEquals(utc, StatsMath.dayOf(moment, ZoneOffset.ofHours(-8)))
        assertEquals(utc, StatsMath.dayOf(moment, ZoneOffset.UTC))
    }

    @Test
    fun timeAddsUpPerDayAcrossBooks() {
        val daily = StatsMath.dailyTotals(
            listOf(
                ReadingLog(bookId = 1, dayEpoch = 100, durationMillis = 10 * minute, charsRead = 1_000),
                ReadingLog(bookId = 2, dayEpoch = 100, durationMillis = 5 * minute, charsRead = 400),
                ReadingLog(bookId = 1, dayEpoch = 99, durationMillis = 20 * minute, charsRead = 2_000),
            ),
        )

        assertEquals(listOf(99L, 100L), daily.map { it.dayEpoch })
        assertEquals(20 * minute, daily[0].durationMillis)
        assertEquals(15 * minute, daily[1].durationMillis)
        assertEquals(1_400, daily[1].charsRead)
    }

    @Test
    fun aStreakSurvivesADayThatHasOnlyJustBegun() {
        val days = setOf(10L, 11L, 12L)

        assertEquals(3, StatsMath.currentStreak(days, today = 12))
        assertEquals(3, StatsMath.currentStreak(days, today = 13))
        assertEquals(0, StatsMath.currentStreak(days, today = 14))
        assertEquals(0, StatsMath.currentStreak(emptySet(), today = 12))
    }

    @Test
    fun theLongestStreakIsFoundAmongGaps() {
        assertEquals(4, StatsMath.longestStreak(setOf(1L, 2L, 5L, 6L, 7L, 8L, 20L)))
        assertEquals(1, StatsMath.longestStreak(setOf(3L, 9L)))
        assertEquals(0, StatsMath.longestStreak(emptySet()))
    }

    @Test
    fun onlyRealReadingCountsForAStreak() {
        val daily = listOf(
            io.leafbook.core.model.DailyReading(1, 30_000, 0),
            io.leafbook.core.model.DailyReading(2, 60_000, 0),
        )

        assertEquals(setOf(2L), StatsMath.readingDays(daily))
    }

    @Test
    fun recentDaysFillTheGapsWithZeros() {
        val daily = listOf(io.leafbook.core.model.DailyReading(8, 5 * minute, 300))

        val week = StatsMath.recentDays(daily, today = 10, days = 4)

        assertEquals(listOf(7L, 8L, 9L, 10L), week.map { it.dayEpoch })
        assertEquals(listOf(0L, 5 * minute, 0L, 0L), week.map { it.durationMillis })
        assertEquals(listOf(0L, 300L, 0L, 0L), week.map { it.charsRead })
    }

    @Test
    fun theOverviewSumsTodayWeekAndAllTime() {
        val logs = listOf(
            ReadingLog(1, 20, 30 * minute, 3_000), // today
            ReadingLog(2, 10, 10 * minute, 500), // ten days ago: outside the week
            ReadingLog(1, 19, 20 * minute, 2_000),
            ReadingLog(1, 25, 99 * minute, 9_000), // a clock that was wrong
        )

        val overview = StatsMath.overview(logs, today = 20)

        assertEquals(30 * minute, overview.todayMillis)
        assertEquals(3_000, overview.todayChars)
        assertEquals(50 * minute, overview.weekMillis)
        assertEquals(60 * minute, overview.totalMillis)
        assertEquals(5_500, overview.totalChars)
        assertEquals(2, overview.currentStreak)
        assertEquals(2, overview.longestStreak)
        assertEquals(3, overview.activeDays)
        assertEquals(20 * minute, overview.averagePerActiveDayMillis)
        assertTrue(StatsMath.overview(emptyList(), 20).totalMillis == 0L)
    }
}
