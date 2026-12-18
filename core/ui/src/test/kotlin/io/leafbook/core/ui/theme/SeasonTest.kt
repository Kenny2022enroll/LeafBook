package io.leafbook.core.ui.theme

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class SeasonTest {
    @Test
    fun theYearIsCutIntoFourSeasons() {
        assertEquals(Season.SPRING, Seasons.on(LocalDate.of(2026, 3, 1)))
        assertEquals(Season.SPRING, Seasons.on(LocalDate.of(2026, 5, 31)))
        assertEquals(Season.SUMMER, Seasons.on(LocalDate.of(2026, 6, 1)))
        assertEquals(Season.SUMMER, Seasons.on(LocalDate.of(2026, 8, 31)))
        assertEquals(Season.AUTUMN, Seasons.on(LocalDate.of(2026, 9, 1)))
        assertEquals(Season.AUTUMN, Seasons.on(LocalDate.of(2026, 11, 30)))
        assertEquals(Season.WINTER, Seasons.on(LocalDate.of(2026, 12, 1)))
        assertEquals(Season.WINTER, Seasons.on(LocalDate.of(2026, 1, 1)))
        assertEquals(Season.WINTER, Seasons.on(LocalDate.of(2027, 2, 28)))
    }

    @Test
    fun everyDayBelongsToASeason() {
        // A leap year's day included, so that no date falls between the seasons.
        val days = LocalDate.of(2028, 1, 1).datesUntil(LocalDate.of(2029, 1, 1))
        for (day in days) Seasons.on(day)
    }
}
