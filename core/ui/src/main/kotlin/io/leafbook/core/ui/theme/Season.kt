package io.leafbook.core.ui.theme

import androidx.compose.ui.graphics.Color
import java.time.LocalDate
import java.time.Month

/**
 * The season the app is being read in.
 *
 * The one colour that means "you can touch this" follows the year: a green like new leaves in
 * spring, the blue of deep water in summer, the colour of ripe fruit in autumn, and the blue of
 * a long dusk in winter. The paper and the ink do not change; a reading app is looked at for
 * hours, and what it is painted on has to stay still.
 */
enum class Season {
    SPRING,
    SUMMER,
    AUTUMN,
    WINTER,
}

object Seasons {
    /** The season of a date, by the calendar's quarters: spring from March, winter from December. */
    fun on(date: LocalDate): Season = when (date.month) {
        Month.MARCH, Month.APRIL, Month.MAY -> Season.SPRING
        Month.JUNE, Month.JULY, Month.AUGUST -> Season.SUMMER
        Month.SEPTEMBER, Month.OCTOBER, Month.NOVEMBER -> Season.AUTUMN
        Month.DECEMBER, Month.JANUARY, Month.FEBRUARY -> Season.WINTER
    }

    fun today(): Season = on(LocalDate.now())

    /** The accent of [season], in the light of day and at night. Night's is the same colour, lit from behind. */
    fun accent(season: Season, dark: Boolean): Color = when (season) {
        Season.SPRING -> if (dark) Color(0xFF8FD09A) else Color(0xFF3B7D4C)
        Season.SUMMER -> if (dark) Color(0xFF8AC6DF) else Color(0xFF1F6B8C)
        Season.AUTUMN -> if (dark) Color(0xFFE6B877) else Color(0xFF9A6212)
        Season.WINTER -> if (dark) Color(0xFFAAB9E6) else Color(0xFF4A5D8C)
    }
}
