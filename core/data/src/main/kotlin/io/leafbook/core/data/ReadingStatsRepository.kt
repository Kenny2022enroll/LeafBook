package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.database.dao.ReadingLogDao
import io.leafbook.core.database.entity.ReadingLogEntity
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.model.DailyReading
import io.leafbook.core.model.ReadingLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.ZoneId

/**
 * Reading statistics. The database holds one row per book and day; everything the statistics
 * screens show is added up from those rows on the fly, so no total can ever go stale.
 *
 * Days are local days. [zone] is read whenever it is needed, not once, so that the statistics
 * stay right after a flight or a change of time zone.
 */
class ReadingStatsRepository(
    private val readingLogDao: ReadingLogDao,
    private val clock: AppClock = SystemAppClock,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private fun today(): Long = StatsMath.dayOf(clock.now(), zone())

    /** Everything the overview shows; a new value whenever reading time is recorded. */
    fun observeOverview(): Flow<ReadingOverview> = readingLogDao.observeRange(0, today() + 1).map { StatsMath.overview(it.toLogs(), today()) }

    /** The last [days] days, today last. Days without reading are included as zeros. */
    fun observeRecentDays(days: Int): Flow<List<DailyReading>> {
        val to = today()
        return readingLogDao.observeRange((to - days + 1).coerceAtLeast(0), to + 1)
            .map { StatsMath.recentDays(StatsMath.dailyTotals(it.toLogs()), to, days) }
    }

    suspend fun overview(): ReadingOverview = StatsMath.overview(readingLogDao.getRange(0, today() + 1).toLogs(), today())

    suspend fun recentDays(days: Int): List<DailyReading> {
        val to = today()
        return StatsMath.recentDays(StatsMath.dailyTotals(readingLogDao.getRange((to - days + 1).coerceAtLeast(0), to + 1).toLogs()), to, days)
    }

    /** The time spent with one book, in milliseconds. */
    suspend fun millisForBook(bookId: Long): Long = readingLogDao.getForBook(bookId).sumOf { it.durationMillis }

    private fun List<ReadingLogEntity>.toLogs(): List<ReadingLog> = map { it.toDomain() }
}
