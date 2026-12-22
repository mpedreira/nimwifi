package com.mpedreira.nimwifi

import java.text.DateFormat
import java.util.Date

/** What the evolution chart writes under its columns and which colour it draws each band in. */
internal object EvolutionLabels {
    /**
     * One short text per measurement: the day when every measurement has its own day, and the day with
     * the time when two of them share one (several measurements in a day would all read the same otherwise).
     */
    fun build(times: List<Long>, day: DateFormat, dayAndTime: DateFormat): List<String> {
        val days = times.map { day.format(Date(it)) }
        return if (days.toSet().size == days.size) days else times.map { dayAndTime.format(Date(it)) }
    }

    /** Opaque ARGB per band, so two bands never share a colour: 2.4 teal, 5 blue, 6 purple. */
    fun colour(band: String): Int = when (band) {
        WifiBands.B24 -> 0xFF00796B.toInt()
        WifiBands.B6 -> 0xFF7B1FA2.toInt()
        else -> 0xFF1565C0.toInt()
    }
}
