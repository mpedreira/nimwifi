package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The second AP has to be a different **physical** AP; radios nobody claims are shown, never guessed. */
class SecondApPhysicalTest {
    private val weak = -67
    private val secondary = -75
    private val a1 = "aa:00:00:00:00:01" // AP 1, 5 GHz
    private val a2 = "aa:00:00:00:00:02" // AP 1, 2.4 GHz
    private val a3 = "aa:00:00:00:00:03" // AP 1, another 5 GHz radio
    private val b1 = "bb:00:00:00:00:01" // AP 2, 5 GHz
    private val c1 = "cc:00:00:00:00:01" // claimed by nobody

    private fun net(bssid: String, level: Int, ssid: String = "Ops", frequency: Int = 5_180) =
        WifiNetworkInfo(ssid, bssid, level, frequency, "WPA2", emptyList(), "")

    private fun scan(at: Long, vararg nets: WifiNetworkInfo, id: String = "p1") = ScanPoint(at, 1f, 1f, nets.toList(), pointId = id, scanId = "s$at")

    private fun ap(id: String, vararg radios: String) = ApMark(id, "AP $id", 0f, 0f, bssids = radios.toList())
    private fun history(vararg aps: ApMark) = ApHistoryOps.initial(ApLayout(aps.toList()), "v1")
    private val placed = history(ap("ap-1", a1, a2, a3), ap("ap-2", b1))

    private fun point(history: ApHistory?, vararg nets: WifiNetworkInfo, band: String? = null, at: Long = 10) =
        SsidCoverage.points(listOf(scan(at, *nets)), emptyList(), "Ops", weak, secondary, band = band, physical = PhysicalAps(history)).single()

    private fun check(p: PointCoverage) = VerdictEvaluator.evaluate(Requirements(), "Ops", "Baja", listOf(p), emptyList(), emptyList(), weak, secondaryDbm = secondary)
        .points.single().checks.single { it.requirement == "second-ap" }

    @Test fun `two radios of the same AP, in two bands or in one, are a single physical AP`() {
        val bands = point(placed, net(a1, -50), net(a2, -60, frequency = 2_412))
        assertEquals(SecondAp.DISCARDED, bands.secondApEvidence)
        assertFalse(bands.secondaryOk)
        assertEquals(VerdictState.FAIL, check(bands).state)
        val sameBand = point(placed, net(a1, -50), net(a3, -55))
        assertEquals(SecondAp.DISCARDED, sameBand.secondApEvidence)
        assertEquals(VerdictState.FAIL, check(sameBand).state)
    }

    @Test fun `two different physical APs of the SSID in the chosen band pass, and a weak second AP fails`() {
        val ok = point(placed, net(a1, -50), net(b1, -70), band = "5")
        assertEquals(SecondAp.CONFIRMED, ok.secondApEvidence)
        assertTrue(ok.secondaryOk)
        assertEquals(VerdictState.PASS, check(ok).state)
        assertTrue(check(ok).reason!!.contains("banda"))
        val weakSecond = point(placed, net(a1, -50), net(b1, -80), band = "5")
        assertEquals(SecondAp.DISCARDED, weakSecond.secondApEvidence)
        assertEquals(VerdictState.FAIL, check(weakSecond).state)
    }

    @Test fun `a known AP and a strong unidentified radio cannot be concluded, two confirmed APs are not blocked by one`() {
        val unknown = point(placed, net(a1, -50), net(c1, -60))
        assertEquals(SecondAp.UNCONFIRMED, unknown.secondApEvidence)
        assertFalse(unknown.secondaryOk)
        val c = check(unknown)
        assertEquals(VerdictState.MISSING, c.state)
        assertTrue(c.reason!!.contains(c1))
        val confirmed = point(placed, net(a1, -50), net(b1, -65), net(c1, -55))
        assertEquals(SecondAp.CONFIRMED, confirmed.secondApEvidence)
        assertEquals(VerdictState.PASS, check(confirmed).state)
        // An unidentified radio too weak to be a second AP does not make it undecidable.
        assertEquals(SecondAp.DISCARDED, point(placed, net(a1, -50), net(c1, -90)).secondApEvidence)
    }

    @Test fun `an AP heard only in another band or SSID does not count for the scope judged`() {
        val otherBand = point(placed, net(a1, -50), net(b1, -60, frequency = 2_412), band = "5")
        assertEquals(SecondAp.DISCARDED, otherBand.secondApEvidence)
        val otherSsid = point(placed, net(a1, -50), net(b1, -50, ssid = "Guests"))
        assertEquals(SecondAp.DISCARDED, otherSsid.secondApEvidence)
        // Over every band of the SSID the same pair counts, and the scope is recorded.
        val everyBand = point(placed, net(a1, -50), net(b1, -60, frequency = 2_412))
        assertEquals(SecondAp.CONFIRMED, everyBand.secondApEvidence)
        assertEquals(null, everyBand.scopeBand)
        assertEquals("5", otherBand.scopeBand)
    }

    @Test fun `a change of which AP owns a radio is resolved by the date of each capture`() {
        // Before t=1000 the radio b1 was AP 2's; after it, a1 and b1 are the two radios of one AP.
        val before = ApLayout(listOf(ap("ap-1", a1), ap("ap-2", b1)))
        val after = ApLayout(listOf(ap("ap-1", a1, b1)))
        val changed = ApHistory(listOf(ApLayoutVersion("v1", null, before), ApLayoutVersion("v2", 1_000, after)), emptyList())
        val early = point(changed, net(a1, -50), net(b1, -65), at = 500)
        val late = point(changed, net(a1, -50), net(b1, -65), at = 1_500)
        assertEquals(SecondAp.CONFIRMED, early.secondApEvidence)
        assertEquals(SecondAp.DISCARDED, late.secondApEvidence)
        // A capture older than the first dated version is read with the first one, never with a later one.
        val oldest = ApHistory(listOf(ApLayoutVersion("v1", 2_000, before), ApLayoutVersion("v2", 3_000, after)), emptyList())
        assertEquals(SecondAp.CONFIRMED, point(oldest, net(a1, -50), net(b1, -65), at = 100).secondApEvidence)
    }

    @Test fun `without mapped radios it judges by BSSID as it always did`() {
        for (h in listOf(null, history(ap("ap-1")))) {
            val p = point(h, net(a1, -50), net(a2, -60, frequency = 2_412))
            assertEquals(SecondAp.BY_BSSID, p.secondApEvidence)
            assertTrue(p.secondaryOk)
            assertEquals(VerdictState.PASS, check(p).state)
        }
        assertEquals(VerdictState.FAIL, check(point(null, net(a1, -50))).state)
    }

    @Test fun `the map and the report give the same verdict for the same SSID, band, profile and capture`() {
        val scans = listOf(
            scan(10, net(a1, -50), net(a2, -60, frequency = 2_412), id = "p1"), // one AP in two bands
            scan(10, net(a1, -50), net(b1, -65), id = "p2"),                      // two APs
            scan(10, net(a1, -50), net(c1, -60), id = "p3")                       // an unidentified radio
        ).mapIndexed { i, s -> s.copy(x = 10f * (i + 1)) }
        val state = SurveyScreenState(mapInfo = MapInfo("m.png", 100, 100), metersPerUnit = 0.1, scanPoints = scans)
        val settings = SurveyGuideSettings(enabled = true, ssidFilter = "Ops")
        val physical = PhysicalAps(placed)
        val onMap = MapDerivations().verdicts(state, settings, Requirements(), physical)
        val survey = ProjectSnapshot(MapInfo("m.png", 100, 100), 0.1, scans, emptyList(), emptyList())
        val snapshot = ProjectExportSnapshot("p", "T", null, listOf(FloorExportSnapshot("f", "Baja", File("m.png"), "fp", "img", false, null, survey)))
        val report = SurveyReport.build(snapshot, 1L, "Ops", weakDbm = settings.signal.primaryDbm, secondaryDbm = settings.signal.secondaryDbm,
            apHistories = mapOf("f" to placed))
        val inReport = report.floors.single().ssids.single { it.ssid == "Ops" }.verdict!!.points.associate { it.pointId to it.state }
        assertEquals(inReport, onMap)
        assertEquals(setOf(VerdictState.FAIL, VerdictState.PASS, VerdictState.MISSING), onMap.values.toSet())
    }

    @Test fun `an old project without APs opens and is judged as before`() {
        val survey = ProjectSnapshot(MapInfo("m.png", 100, 100), 0.1, listOf(scan(10, net(a1, -50), net(b1, -65))), emptyList(), emptyList())
        val snapshot = ProjectExportSnapshot("p", "T", null, listOf(FloorExportSnapshot("f", "Baja", File("m.png"), "fp", "img", false, null, survey)))
        val report = SurveyReport.build(snapshot, 1L, "Ops", weakDbm = weak, secondaryDbm = secondary)
        assertEquals(1, report.floors.single().ssids.single { it.ssid == "Ops" }.points.count { it.secondaryOk })
    }
}
