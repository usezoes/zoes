package app.zoes.domain

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToLong

object TimeText {
    /** `12s`, `3m 4s`, `1h 2m`, `1d 3h`, as the desktop's `format_elapsed`. */
    fun elapsed(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return when {
            s < 60 -> "${s}s"
            s < 3_600 -> "${s / 60}m ${s % 60}s"
            s < 86_400 -> "${s / 3_600}h ${s % 3_600 / 60}m"
            else -> "${s / 86_400}d ${s % 86_400 / 3_600}h"
        }
    }

    /** "15:45" or "9:05": 24-hour time with no padded hour. */
    fun clock(ms: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val at = Calendar.getInstance(zone).apply { timeInMillis = ms }
        return "${at[Calendar.HOUR_OF_DAY]}:${padded(at[Calendar.MINUTE].toLong())}"
    }

    /** "0:09", "12:30": a running clock, as the desktop's creating page. */
    fun stopwatch(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return "${s / 60}:${padded(s % 60)}"
    }

    /** "0.4s" under a minute, else the stopwatch, as the desktop's `took`. */
    fun took(seconds: Double): String {
        val tenths = (seconds.coerceAtLeast(0.0) * 10).roundToLong() / 10.0
        return if (tenths < 60) String.format(Locale.ROOT, "%.1fs", tenths) else stopwatch(tenths.toLong())
    }

    /** "now", "12m", "3h", "yesterday", "4d", as the desktop's `util::ago`; empty for no time. */
    fun ago(ms: Long, now: Long): String {
        if (ms <= 0) return ""
        val m = (now - ms).coerceAtLeast(0) / 60_000
        return when {
            m == 0L -> "now"
            m < 60 -> "${m}m"
            m < 24 * 60 -> "${m / 60}h"
            m < 48 * 60 -> "yesterday"
            else -> "${m / (24 * 60)}d"
        }
    }

    private fun padded(n: Long) = n.toString().padStart(2, '0')
}
