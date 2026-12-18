package io.leafbook.core.ui.text

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The language the interface is in, read in a way Compose notices when the user changes it.
 *
 * `Locale.getDefault()` inside a composable would not recompose on a locale change, which is the
 * kind of bug that only shows up for people who switch languages.
 */
@androidx.compose.runtime.Composable
fun systemLanguage(): String {
    val locales = androidx.compose.ui.platform.LocalConfiguration.current.locales
    // An empty list only happens on a device with no locales set at all; English is the safe default.
    return if (locales.size() > 0) locales[0].language else Locale.ENGLISH.language
}

/**
 * How numbers become text in the interface: reading time, progress, file sizes and dates.
 *
 * Chinese and English are written out properly; every other language gets English, which is at
 * least correct, rather than half-translated text.
 */
object Formats {
    fun isChinese(language: String): Boolean = language.startsWith("zh", ignoreCase = true)

    /** A reading duration: `2 小时 5 分`, `45 分钟`, `不到 1 分钟`. */
    fun duration(millis: Long, language: String = Locale.getDefault().language): String {
        val minutes = millis / 60_000
        val chinese = isChinese(language)
        return when {
            minutes < 1 -> if (chinese) "不到 1 分钟" else "under a minute"
            minutes < 60 -> if (chinese) "$minutes 分钟" else "$minutes min"
            else -> {
                val hours = minutes / 60
                val rest = minutes % 60
                when {
                    rest == 0L -> if (chinese) "$hours 小时" else "$hours h"
                    chinese -> "$hours 小时 $rest 分"
                    else -> "$hours h $rest min"
                }
            }
        }
    }

    /** A compact duration for a chart axis or a tile: `1h 5m`, `45m`, `0m`. */
    fun shortDuration(millis: Long, language: String = Locale.getDefault().language): String {
        val minutes = millis / 60_000
        val chinese = isChinese(language)
        return when {
            minutes >= 60 -> {
                val hours = minutes / 60
                val rest = minutes % 60
                if (chinese) "$hours 时 $rest 分" else "${hours}h ${rest}m"
            }
            else -> if (chinese) "$minutes 分" else "${minutes}m"
        }
    }

    /** A percentage as the shelf shows it: whole numbers below 100, `100%` at the end, `1%` for a start. */
    fun percent(fraction: Float): String {
        val clamped = fraction.coerceIn(0f, 1f)
        return when {
            clamped >= 0.9995f -> "100%"
            clamped <= 0f -> "0%"
            else -> "${(clamped * 100f).toInt().coerceAtLeast(1)}%"
        }
    }

    fun fileSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB")
        var value = bytes / 1024.0
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (value >= 100) "${value.toInt()} ${units[unit]}" else String.format(Locale.US, "%.1f %s", value, units[unit])
    }

    /** A date as the library lists it: `2024-05-01`, or `2024` for a year alone. */
    fun date(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(zone).format(Instant.ofEpochMilli(epochMillis))

    /** How long ago something happened, in the words a person would use. */
    fun relativeTime(epochMillis: Long, now: Long, language: String = Locale.getDefault().language): String {
        if (epochMillis <= 0) return ""
        val chinese = isChinese(language)
        val delta = now - epochMillis
        return when {
            delta < 0 -> if (chinese) "刚刚" else "just now"
            delta < 60_000 -> if (chinese) "刚刚" else "just now"
            delta < 3_600_000 -> {
                val minutes = delta / 60_000
                if (chinese) "$minutes 分钟前" else if (minutes == 1L) "1 minute ago" else "$minutes minutes ago"
            }
            delta < 86_400_000 -> {
                val hours = delta / 3_600_000
                if (chinese) "$hours 小时前" else if (hours == 1L) "1 hour ago" else "$hours hours ago"
            }
            delta < 7 * 86_400_000 -> {
                val days = delta / 86_400_000
                if (chinese) "$days 天前" else if (days == 1L) "yesterday" else "$days days ago"
            }
            else -> date(epochMillis)
        }
    }

    /** The day of the week in one or two letters, for the week chart. */
    fun weekdayLetter(epochDay: Long, language: String = Locale.getDefault().language): String {
        val day = java.time.LocalDate.ofEpochDay(epochDay).dayOfWeek.value
        return if (isChinese(language)) {
            listOf("一", "二", "三", "四", "五", "六", "日")[day - 1]
        } else {
            listOf("M", "T", "W", "T", "F", "S", "S")[day - 1]
        }
    }

    /** `第 12 章 · 3 207 字`, the line under a chapter title. */
    fun chapterMeta(index: Int, chars: Int, language: String = Locale.getDefault().language): String {
        val title = if (isChinese(language)) "第 ${index + 1} 章" else "Chapter ${index + 1}"
        val count = if (isChinese(language)) "$chars 字" else "$chars characters"
        return "$title · $count"
    }
}
