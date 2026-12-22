package com.mpedreira.nimwifi

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class EvolutionLabelsTest {
    private fun fmt(p: String) = SimpleDateFormat(p, Locale.ENGLISH).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val day = fmt("d MMM")
    private val time = fmt("d MMM HH:mm")
    private fun at(d: Int, h: Int) = ((d - 1) * 24L + h) * 3_600_000L

    @Test
    fun measurementsOnDifferentDaysAreLabelledByDay() {
        assertEquals(listOf("1 Jan", "3 Jan"), EvolutionLabels.build(listOf(at(1, 9), at(3, 9)), day, time))
    }

    @Test
    fun measurementsOfTheSameDayAreToldApartByTime() {
        val labels = EvolutionLabels.build(listOf(at(1, 9), at(1, 15), at(2, 9)), day, time)
        assertEquals(listOf("1 Jan 09:00", "1 Jan 15:00", "2 Jan 09:00"), labels)
    }

    @Test
    fun noTwoBandsShareAColour() {
        val colours = WifiBands.ORDER.map(EvolutionLabels::colour)
        assertEquals(colours.size, colours.toSet().size)
    }
}
