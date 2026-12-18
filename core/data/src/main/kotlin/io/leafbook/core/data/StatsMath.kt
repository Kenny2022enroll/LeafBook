package io.leafbook.core.data

import io.leafbook.core.model.DailyReading
import io.leafbook.core.model.ReadingLog
import java.time.Instant
import java.time.ZoneId

/** Everything the statistics screen shows in one place. All durations are milliseconds. */
data class ReadingOverview(
    val todayMillis: Long = 0,
    val todayChars: Long = 0,
    /** The last seven days, today included. */
    val weekMillis: Long = 0,
    val totalMillis: Long = 0,
    val totalChars: Long = 0,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    /** Days on which the user read at all. */
    val activeDays: Int = 0,
) {
    val averagePerActiveDayMillis: Long get() = if (activeDays == 0) 0 else totalMillis / activeDays
}

/** The arithmetic behind the statistics: sums per day, streaks, goal progress. No state, no clock. */
object StatsMath {
    /** Reading needed on a day for it to count towards a streak, so that a book opened by mistake keeps no streak alive. */
    const val COUNTING_DAY_MILLIS: Long = 60_000L

    /** The local day (in `LocalDate.toEpochDay()` numbering) of a moment in time. */
    fun dayOf(epochMillis: Long, zone: ZoneId): Long = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate().toEpochDay()

    /** Reading time and characters per day across all books, oldest day first. */
    fun dailyTotals(logs: Iterable<ReadingLog>): List<DailyReading> {
        val totals = HashMap<Long, DailyReading>()
        for (log in logs) {
            val soFar = totals[log.dayEpoch]
            totals[log.dayEpoch] = DailyReading(
                dayEpoch = log.dayEpoch,
                durationMillis = (soFar?.durationMillis ?: 0) + log.durationMillis,
                charsRead = (soFar?.charsRead ?: 0) + log.charsRead,
            )
        }
        return totals.values.sortedBy { it.dayEpoch }
    }

    /** The last [days] days ending at [today]; days without reading come back as zeros. */
    fun recentDays(daily: Iterable<DailyReading>, today: Long, days: Int): List<DailyReading> {
        val byDay = daily.associateBy { it.dayEpoch }
        return (today - days + 1..today).map { day -> byDay[day] ?: DailyReading(dayEpoch = day, durationMillis = 0, charsRead = 0) }
    }

    /** The days with at least [minMillis] of reading. */
    fun readingDays(daily: Iterable<DailyReading>, minMillis: Long = COUNTING_DAY_MILLIS): Set<Long> =
        daily.asSequence().filter { it.durationMillis >= minMillis }.mapTo(HashSet()) { it.dayEpoch }

    /**
     * Days in a row with reading, ending today. A day that has only just begun does not end a
     * streak: reading yesterday and nothing yet today still counts as one day.
     */
    fun currentStreak(days: Set<Long>, today: Long): Int {
        var cursor = if (today in days) today else today - 1
        var length = 0
        while (cursor in days) {
            length++
            cursor--
        }
        return length
    }

    fun longestStreak(days: Set<Long>): Int {
        var longest = 0
        var run = 0
        var previous = Long.MIN_VALUE
        for (day in days.sorted()) {
            run = if (previous != Long.MIN_VALUE && day == previous + 1) run + 1 else 1
            longest = maxOf(longest, run)
            previous = day
        }
        return longest
    }

    fun overview(logs: Iterable<ReadingLog>, today: Long): ReadingOverview {
        // Days that lie in the future (a clock that was wrong, a flight across the date line) are left out.
        val counted = dailyTotals(logs).filter { it.dayEpoch <= today }
        val days = readingDays(counted)
        val todayReading = counted.lastOrNull()?.takeIf { it.dayEpoch == today }
        return ReadingOverview(
            todayMillis = todayReading?.durationMillis ?: 0,
            todayChars = todayReading?.charsRead ?: 0,
            weekMillis = counted.filter { it.dayEpoch > today - 7 }.sumOf { it.durationMillis },
            totalMillis = counted.sumOf { it.durationMillis },
            totalChars = counted.sumOf { it.charsRead },
            currentStreak = currentStreak(days, today),
            longestStreak = longestStreak(days),
            activeDays = counted.size,
        )
    }
}
