package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanOrientationTest {
    @Test
    fun orientationsThatSwapTheAxesAreTheQuarterTurns() {
        assertEquals(listOf(5, 6, 7, 8), (0..9).filter { PlanOrientation.swapsAxes(it) })
        assertFalse(PlanOrientation.swapsAxes(1))
        assertTrue(PlanOrientation.swapsAxes(6))
    }

    @Test
    fun orientedSizeSwapsWidthAndHeightOnlyForQuarterTurns() {
        assertEquals(3000 to 4000, PlanOrientation.orientedSize(4000, 3000, 6))
        assertEquals(3000 to 4000, PlanOrientation.orientedSize(4000, 3000, 8))
        assertEquals(4000 to 3000, PlanOrientation.orientedSize(4000, 3000, 3))
        assertEquals(4000 to 3000, PlanOrientation.orientedSize(4000, 3000, 1))
    }

    @Test
    fun largePicturesAreDecodedWithinTheBudget() {
        assertEquals(1, PlanOrientation.sampleSizeFor(4000, 3000))
        val sample = PlanOrientation.sampleSizeFor(12000, 9000)
        assertEquals(4, sample)
        assertTrue(12000L * 9000 / (sample * sample) <= PlanOrientation.DECODE_BUDGET_PIXELS)
        assertTrue(12000L * 9000 / ((sample / 2) * (sample / 2)) > PlanOrientation.DECODE_BUDGET_PIXELS)
    }
}
