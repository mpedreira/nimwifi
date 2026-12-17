package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementReportTest {
    private fun net(ssid: String, bssid: String, level: Int, freq: Int) = WifiNetworkInfo(ssid, bssid, level, freq, "WPA2", emptyList(), "")
    private fun scan(id: String, at: Long, vararg n: WifiNetworkInfo) = ScanPoint(at, 100f, 200f, n.toList(), pointId = id)

    @Test
    fun theSummaryCountsTheLastScanOfEachPointAndLeavesOutBandsNobodyHeard() {
        val data = MeasurementData(scanPoints = listOf(
            scan("a", 1, net("Casa", "x5", -80, 5_180)),
            scan("a", 2, net("Casa", "x5", -55, 5_180)), // the later scan of «a» counts
            scan("b", 3, net("Casa", "x5", -75, 5_180)),
            scan("c", 4, net("Vecina", "v5", -40, 5_180)) // another network: heard nothing of the mesh
        ))
        val s = MeasurementReport.summary(data, "Casa", 0.05, coverageMinDbm = -67)
        assertEquals(3, s.points)
        assertEquals(listOf("5"), s.bands.map { it.band }) // 6 GHz was not heard: not shown as 0 %
        assertEquals(1, s.bands.single().covered)
        assertEquals(100.0 / 3, s.bands.single().pct, 1e-9)
    }

    @Test
    fun comparingTwoMeasurementsUsesTheirPointsInMetres() {
        val before = MeasurementData(scanPoints = (1..6).map { scan("p$it", 1, net("Casa", "r5", -80, 5_180)) })
        val after = MeasurementData(scanPoints = (1..6).map { scan("p$it", 9, net("Casa", "r5", -60, 5_180)) })
        val result = MeasurementReport.compare(before, after, "Casa", 0.05)
        val band = result.bands.single()
        assertEquals(6, band.improved)
        assertEquals(0.0, band.coveredBeforePct, 0.0)
        assertEquals(100.0, band.coveredAfterPct, 0.0)
        assertTrue(result.changes.all { it.x == 5.0 && it.y == 10.0 }) // 100 px × 0.05 m, 200 px × 0.05 m
    }

    @Test
    fun anEmptyMeasurementSummarisesToNothingWithoutFailing() {
        val s = MeasurementReport.summary(MeasurementData(), "Casa", 0.05, -67)
        assertEquals(0, s.points)
        assertTrue(s.bands.isEmpty())
    }
}

class ComparisonMarkersTest {
    private fun net(bssid: String, level: Int, freq: Int) = WifiNetworkInfo("Casa", bssid, level, freq, "WPA2", emptyList(), "")
    private fun scan(id: String, at: Long, vararg n: WifiNetworkInfo) = ScanPoint(at, 100f, 200f, n.toList(), pointId = id)

    @Test
    fun everyKindOfChangeIsWrittenOnItsPointNotOnlyColoured() {
        val before = MeasurementData(scanPoints = listOf(
            scan("up", 1, net("r", -80, 5_180)), scan("down", 1, net("r", -50, 5_180)), scan("flat", 1, net("r", -60, 5_180)),
            scan("lost", 1, net("r", -55, 5_180)), scan("gain", 1, net("r", -90, 6_055))
        ))
        val after = MeasurementData(scanPoints = listOf(
            scan("up", 2, net("r", -62, 5_180)), scan("down", 2, net("r", -66, 5_180)), scan("flat", 2, net("r", -61, 5_180)),
            scan("lost", 2, net("zz", -50, 6_055)), scan("gain", 2, net("r", -70, 5_180), net("r6", -60, 6_055))
        ))
        val markers = MeasurementReport.markers(MeasurementReport.compare(before, after, "Casa", 0.05), "5").associateBy { it.pointId }
        assertEquals(MeasurementReport.ChangeKind.BETTER to "+18", markers.getValue("up").let { it.kind to it.label })
        assertEquals(MeasurementReport.ChangeKind.WORSE to "−16", markers.getValue("down").let { it.kind to it.label })
        assertEquals(MeasurementReport.ChangeKind.SAME to "·", markers.getValue("flat").let { it.kind to it.label })
        assertEquals(MeasurementReport.ChangeKind.LOST to "✕", markers.getValue("lost").let { it.kind to it.label })
        assertEquals(MeasurementReport.ChangeKind.GAINED to "+", markers.getValue("gain").let { it.kind to it.label })
        assertEquals(-80 to -62, markers.getValue("up").let { it.beforeDbm to it.afterDbm })
        // A point is placed where it was measured, in metres.
        assertEquals(5.0 to 10.0, markers.getValue("up").let { it.x to it.y })
    }

    @Test
    fun eachBandHasItsOwnMarkersAndTheBandsToShowAreTheOnesComparable() {
        val data = { level: Int -> MeasurementData(scanPoints = (1..4).map { scan("p$it", 1, net("r", level, 5_180), net("s", level, 6_055)) }) }
        val result = MeasurementReport.compare(data(-80), data(-60), "Casa", 0.05)
        assertEquals(listOf("5", "6"), MeasurementReport.bands(result))
        assertEquals(4, MeasurementReport.markers(result, "5").size)
        assertTrue(MeasurementReport.markers(result, "2.4").isEmpty())
    }
}
