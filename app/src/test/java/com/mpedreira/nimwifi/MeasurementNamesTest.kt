package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Test

class MeasurementNamesTest {
    @Test
    fun aNamedMeasurementGetsItsDate() =
        assertEquals("Kitchen · 20 Dec 2026", MeasurementNames.withDate("Kitchen", false, "20 Dec 2026"))

    @Test
    fun anUnnamedOneIsNotGivenTheDateTwice() =
        assertEquals("Measurement of 20 Dec 2026", MeasurementNames.withDate("Measurement of 20 Dec 2026", true, "20 Dec 2026"))
}
