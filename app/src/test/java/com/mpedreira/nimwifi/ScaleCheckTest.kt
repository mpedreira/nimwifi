package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleCheckTest {
    // A real flat: a 724 × 2172 px plan that is about 11 × 34 m.
    private val map = MapInfo("plan.png", 724, 2172)

    @Test
    fun theSizeIsWhatTheUserComparesWithTheirHouse() {
        val size = ScaleCheck.size(map, 0.0154607)
        assertEquals(11.2, size.widthM, 0.05)
        assertEquals(33.6, size.heightM, 0.05)
        assertEquals(size.heightM, size.longestM, 0.0)
    }

    @Test
    fun aDoorIsTooShortAReferenceOnThisPlanAndAWholeWallIsNot() {
        val door = ScaleCheck.referenceTooShort(map, SurveyCoordinate(100f, 100f), SurveyCoordinate(158f, 100f)) // 0,9 m ≈ 58 px
        assertTrue(door)
        assertFalse(ScaleCheck.referenceTooShort(map, SurveyCoordinate(75f, 1000f), SurveyCoordinate(600f, 1000f))) // the width: 525 px
        // The share is measured against the plan's longest side, whichever way it is.
        assertEquals(525.0 / 2172.0, ScaleCheck.referenceShare(map, SurveyCoordinate(75f, 1000f), SurveyCoordinate(600f, 1000f)), 1e-9)
    }

    @Test
    fun aShortReferenceMultipliesAFingersErrorAcrossTheHouse() {
        val short = ScaleCheck.worstCaseError(map, SurveyCoordinate(0f, 0f), SurveyCoordinate(58f, 0f))
        val long = ScaleCheck.worstCaseError(map, SurveyCoordinate(0f, 0f), SurveyCoordinate(525f, 0f))
        assertTrue("short ±${short * 100}% long ±${long * 100}%", short > 0.1 && long < 0.02)
        assertEquals(1.0, ScaleCheck.worstCaseError(map, SurveyCoordinate(5f, 5f), SurveyCoordinate(5f, 5f)), 0.0)
    }

    @Test
    fun aSizeNoHouseHasIsFlaggedSoAWrongDistanceIsCaught() {
        assertTrue(ScaleCheck.plausible(ScaleCheck.size(map, 0.0154607)))
        assertFalse("0.9 m typed as 90: the plan would be 3 km long", ScaleCheck.plausible(ScaleCheck.size(map, 1.5)))
        assertFalse("the plan would be a closet", ScaleCheck.plausible(ScaleCheck.size(map, 0.0005)))
        // The scale assumed when none was set must itself look plausible for a typical plan.
        assertTrue(ScaleCheck.plausible(ScaleCheck.size(MapInfo("p.png", 1000, 700), FloorScalePolicy.ASSUMED_METERS_PER_PIXEL)))
    }
}
