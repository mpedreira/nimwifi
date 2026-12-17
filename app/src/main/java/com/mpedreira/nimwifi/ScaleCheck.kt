package com.mpedreira.nimwifi

import kotlin.math.hypot
import kotlin.math.max

/**
 * Checks around the scale of a floor plan, so it is set well and the user can tell if it is wrong.
 * A scale comes from two taps on the screen: the longer the distance they mark, the smaller the
 * share of it that a finger's error is, and the more exact every distance in the house.
 */
object ScaleCheck {
    /** A reference shorter than this share of the plan's longest side is too short to trust. */
    const val MIN_REFERENCE_SHARE = 0.15

    /** Sides outside this range (metres) are not a home plan: probably a wrong distance typed or marked. */
    const val MIN_PLAUSIBLE_SIDE_M = 2.0
    const val MAX_PLAUSIBLE_SIDE_M = 120.0

    /** How big the plan is with this scale: the figure the user compares with their house. */
    data class Size(val widthM: Double, val heightM: Double) {
        val longestM: Double get() = max(widthM, heightM)
    }

    fun size(map: MapInfo, metersPerUnit: Double): Size = Size(map.width * metersPerUnit, map.height * metersPerUnit)

    /** The share of the plan's longest side that the marked reference covers, 0..1. */
    fun referenceShare(map: MapInfo, a: SurveyCoordinate, b: SurveyCoordinate): Double {
        val longest = max(map.width, map.height).toDouble()
        return if (longest <= 0.0) 0.0 else hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) / longest
    }

    fun referenceTooShort(map: MapInfo, a: SurveyCoordinate, b: SurveyCoordinate): Boolean = referenceShare(map, a, b) < MIN_REFERENCE_SHARE

    /** Whether the size the scale gives is believable for a house; false hints at a wrong distance. */
    fun plausible(size: Size): Boolean = size.longestM in MIN_PLAUSIBLE_SIDE_M..MAX_PLAUSIBLE_SIDE_M &&
        minOf(size.widthM, size.heightM) >= 1.0

    /**
     * How far a finger's error of [tapErrorPx] on each of the two taps can move the scale, as a share
     * (0.02 = ±2 %): the shorter the reference, the bigger it is.
     */
    fun worstCaseError(map: MapInfo, a: SurveyCoordinate, b: SurveyCoordinate, tapErrorPx: Double = 4.0): Double {
        val length = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
        return if (length <= 0.0) 1.0 else 2 * tapErrorPx / length
    }
}
