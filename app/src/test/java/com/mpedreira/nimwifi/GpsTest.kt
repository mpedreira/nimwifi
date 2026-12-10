package com.mpedreira.nimwifi

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's position (GPS) stored with each scan and route and in the results JSON: choosing a
 * reading, the site summary, attaching a late reading to the right scan, and the JSON shape.
 * Coordinates are synthetic.
 */
class GpsTest {
    private fun candidate(lat: Double, lon: Double, accuracy: Float?, provider: String = "gps", fixAt: Long = 1_000L) =
        GpsCandidate(lat, lon, accuracy, 10.0, provider, fixAt)

    @Test
    fun theMostAccurateReadingWinsAndInvalidOnesAreIgnored() {
        val chosen = GpsFixes.choose(listOf(
            candidate(40.0, -3.0, 40f, "network"),
            candidate(40.001, -3.001, 8f, "gps"),
            candidate(0.0, 0.0, 1f),              // "null island" is a missing position, not a place
            candidate(95.0, 10.0, 1f),            // out of range
            candidate(40.002, -3.002, null, "gps") // accuracy unknown: the worst
        ), readAt = 5_000L)!!
        assertEquals(GpsStatus.FIX, chosen.status)
        assertEquals(40.001, chosen.latitude!!, 0.0)
        assertEquals("gps", chosen.provider)
        assertEquals(5_000L, chosen.readAt)
        assertTrue(chosen.hasPosition)
        assertNull(GpsFixes.choose(listOf(candidate(0.0, 0.0, 5f), candidate(Double.NaN, 1.0, 5f)), 0L))
        // Same accuracy: GPS before the network.
        assertEquals("gps", GpsFixes.choose(listOf(candidate(1.0, 1.0, 20f, "network"), candidate(1.0, 1.0001, 20f, "gps")), 0L)!!.provider)
    }

    @Test
    fun theSiteIsTheMostAccurateFixAndSaysHowConsistentTheReadingsAre() {
        val fixes = listOf(
            GpsFix(GpsStatus.FIX, 1L, 40.0000, -3.0, 30f, null, "network", 1L),
            GpsFix(GpsStatus.FIX, 2L, 40.0010, -3.0, 6f, null, "gps", 2L),    // best
            GpsFix(GpsStatus.NO_FIX, 3L),                                       // an attempt without a position
            GpsFix(GpsStatus.FIX, 4L, 40.0030, -3.0, 12f, null, "gps", 4L)
        )
        val site = GpsFixes.site(fixes)
        assertEquals(3, site.fixes)
        assertEquals(4, site.attempts)
        assertEquals(40.0010, site.best!!.latitude!!, 0.0)
        // 0.002° of latitude is about 222 m.
        assertEquals(222.0, site.maxDistanceFromBestMeters!!, 2.0)
        assertEquals(0, GpsFixes.site(listOf(GpsFix(GpsStatus.LOCATION_OFF, 1L))).fixes)
        assertNull(GpsFixes.site(emptyList()).best)
    }

    // ---- attaching readings -------------------------------------------------------------------

    private var now = 1_000L
    private var ids = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private fun viewModel(source: (suspend () -> GpsFix?)?) = MainViewModel({ now }, { "id-${ids++}" }, scope).apply {
        loadProject(MapInfo("m.png", 1000, 800), 0.1, emptyList(), emptyList(), emptyList())
        gpsSource = source
    }
    private val net = WifiNetworkInfo("Corp", "00:00:00:00:00:01", -60, 5_180, "WPA2", emptyList(), "")
    private val fix = GpsFix(GpsStatus.FIX, 1_500L, 40.5, -3.5, 12f, 700.0, "network", 1_400L)

    private fun scan(vm: MainViewModel): ScanPoint {
        vm.requestStopAndGoScan(10f, 20f)
        vm.grantPendingScanAccess()
        return vm.completeStopAndGoScan(listOf(net))!!
    }

    @Test
    fun theReadingIsAttachedToTheScanItWasTakenForWithoutWaitingForIt() {
        var release: (GpsFix) -> Unit = {}
        val vm = viewModel { kotlinx.coroutines.suspendCancellableCoroutine { c -> release = { c.resumeWith(Result.success(it)) } } }
        val point = scan(vm)
        // The scan is saved at once, without a position yet.
        assertNull(vm.screenState.value.scanPoints.single().gps)
        // A later scan takes its own reading: the first one's late answer goes to the first scan.
        release(fix)
        val saved = vm.screenState.value.scanPoints.single()
        assertEquals(point.scanId, saved.scanId)
        assertEquals(fix, saved.gps)
        assertEquals(10f, saved.x) // the plan position is independent of the GPS
    }

    @Test
    fun aFailedReadingIsRecordedWithItsReasonAndNeverAsAPosition() {
        val vm = viewModel { GpsFix(GpsStatus.NO_FIX, 1_500L) }
        scan(vm)
        val gps = vm.screenState.value.scanPoints.single().gps!!
        assertEquals(GpsStatus.NO_FIX, gps.status)
        assertNull(gps.latitude)
        assertTrue(!gps.hasPosition)
        // A reader that crashes is "unavailable", not a lost scan.
        val broken = viewModel { error("boom") }
        scan(broken)
        assertEquals(GpsStatus.UNAVAILABLE, broken.screenState.value.scanPoints.single().gps!!.status)
    }

    @Test
    fun withoutAReaderNothingIsRecorded() {
        val vm = viewModel(null)
        scan(vm)
        assertNull(vm.screenState.value.scanPoints.single().gps)
    }

    @Test
    fun withTheOptionOffNothingIsReadOrRecorded() {
        // The screen's source answers null while the option is off (it is read at each reading).
        var asked = 0
        var enabled = false
        val vm = viewModel { asked++; if (enabled) fix else null }
        scan(vm)
        assertNull(vm.screenState.value.scanPoints.single().gps)
        vm.setScanMode(SurveyScanMode.CONTINUOUS)
        vm.armContinuousStart()
        vm.requestContinuousStart(1f, 2f)
        vm.grantPendingScanAccess()
        val route = vm.stopContinuousTrack(5f, 6f)!!
        val saved = vm.screenState.value.continuousScanSessions.single { it.id == route.id }
        assertNull(saved.gpsStart)
        assertNull(saved.gpsEnd)
        // Turning it on takes effect at the next reading, and nothing is filled in backwards.
        enabled = true
        vm.setScanMode(SurveyScanMode.STOP_AND_GO)
        scan(vm)
        val scans = vm.screenState.value.scanPoints
        assertNull(scans.first().gps)
        assertEquals(fix, scans.last().gps)
        assertTrue(asked >= 4)
    }

    @Test
    fun aReadingForAScanThatIsGoneChangesNothing() {
        val vm = viewModel(null)
        val point = scan(vm)
        vm.undoLastAction()
        val before = vm.screenState.value
        vm.attachGps(point.scanId!!, fix)
        assertEquals(before, vm.screenState.value)
    }

    @Test
    fun aRouteGetsItsStartAndEndReadings() {
        val readings = ArrayDeque(listOf(fix, fix.copy(latitude = 40.6, readAt = 9_000L)))
        val vm = viewModel { readings.removeFirst() }
        vm.setScanMode(SurveyScanMode.CONTINUOUS)
        vm.armContinuousStart()
        vm.requestContinuousStart(1f, 2f)
        vm.grantPendingScanAccess()
        val session = vm.stopContinuousTrack(5f, 6f)!!
        // The start reading arrived while tracking; the end one after the route was saved.
        val saved = vm.screenState.value.continuousScanSessions.single()
        assertEquals(session.id, saved.id)
        assertEquals(40.5, saved.gpsStart!!.latitude!!, 0.0)
        assertEquals(40.6, saved.gpsEnd!!.latitude!!, 0.0)
    }

    // ---- the results JSON ----------------------------------------------------------------------

    private fun export(scanPoints: List<ScanPoint>, sessions: List<ContinuousScanSession> = emptyList()): com.google.gson.JsonObject {
        val survey = ProjectSnapshot(MapInfo("m.png", 100, 100), 0.1, scanPoints, sessions, emptyList())
        val floor = FloorExportSnapshot("f", "Ground", File("m.png"), "11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222", false, null, survey)
        val report = EkahauReportBuilder().build("Site", listOf(EkahauFloorInput("Ground", MapInfo("m.png", 100, 100), 0.1, scanPoints, sessions, emptyList())))
        return PerformanceExport.build(report, "Site.esx", 0L, ProjectExportSnapshot("p", "Site", null, listOf(floor)))
    }

    @Test
    fun theJsonHasEachScanWithItsPlanPositionAndItsGpsAndASiteSummary() {
        val json = export(listOf(
            ScanPoint(1_700_000_000_000L, 10f, 20f, listOf(net), pointId = "p1", scanId = "s1", gps = fix),
            ScanPoint(1_700_000_100_000L, 30f, 40f, listOf(net), pointId = "p2", scanId = "s2", gps = GpsFix(GpsStatus.NO_FIX, 1L)),
            ScanPoint(1_700_000_200_000L, 50f, 60f, listOf(net), pointId = "p3", scanId = "s3"), // saved before GPS existed
            ScanPoint(5L, 70f, 80f, emptyList(), importedFromEsx = true, pointId = "imp", scanId = "imp-s")
        ))
        val rows = json.getAsJsonArray("scanPoints").map { it.asJsonObject }
        assertEquals(listOf("p1", "p2", "p3"), rows.map { it["pointId"].asString }) // imported scans are not ours
        val p1 = rows[0]
        assertEquals(10.0, p1["x"].asDouble, 0.0)
        assertEquals("2023-11-14T22:13:20.000Z", p1["scannedAt"].asString)
        val gps = p1.getAsJsonObject("gps")
        assertEquals("fix", gps["status"].asString)
        assertEquals(40.5, gps["latitude"].asDouble, 0.0)
        assertEquals(-3.5, gps["longitude"].asDouble, 0.0)
        assertEquals(12.0, gps["accuracyMeters"].asDouble, 0.0)
        assertEquals("network", gps["provider"].asString)
        // No fix: the status and nothing invented.
        val none = rows[1].getAsJsonObject("gps")
        assertEquals("no_fix", none["status"].asString)
        assertTrue(none["latitude"].isJsonNull && none["accuracyMeters"].isJsonNull)
        // Never recorded: null, not a status.
        assertTrue(rows[2]["gps"].isJsonNull)

        val site = json.getAsJsonObject("site")
        assertEquals(1, site["fixes"].asInt)
        assertEquals(2, site["attempts"].asInt)
        assertEquals(40.5, site["latitude"].asDouble, 0.0)
        assertEquals(12.0, site["accuracyMeters"].asDouble, 0.0)
    }

    @Test
    fun aSurveyWithoutAnyReadingHasAnEmptySiteNotAMissingOne() {
        val site = export(listOf(ScanPoint(1L, 1f, 1f, listOf(net), pointId = "p", scanId = "s"))).getAsJsonObject("site")
        assertEquals(0, site["fixes"].asInt)
        assertEquals(0, site["attempts"].asInt)
        assertTrue(site["latitude"].isJsonNull && site["longitude"].isJsonNull)
    }

    @Test
    fun theRoutesStartAndEndReadingsAreInTheJsonAndCountForTheSite() {
        val session = ContinuousScanSession(
            id = "6f1c7a52-0000-4000-8000-000000000009", startTime = 1_700_000_000_000L, endTime = 1_700_000_010_000L,
            waypoints = listOf(RoutePointWrapper(0, 0f, 50f), RoutePointWrapper(10_000, 90f, 50f)),
            scanResults = listOf(ScanResultWrapper(5_000, 500, listOf(net))),
            gpsStart = fix, gpsEnd = fix.copy(latitude = 40.5004, accuracyMeters = 5f)
        )
        val json = export(emptyList(), listOf(session))
        val row = json.getAsJsonArray("continuousSessions").single().asJsonObject
        assertEquals(40.5, row.getAsJsonObject("gpsStart")["latitude"].asDouble, 0.0)
        assertEquals(40.5004, row.getAsJsonObject("gpsEnd")["latitude"].asDouble, 0.0)
        val site = json.getAsJsonObject("site")
        assertEquals(2, site["fixes"].asInt)
        assertEquals(40.5004, site["latitude"].asDouble, 0.0) // the more accurate end reading stands for the site
        assertNotNull(site["maxDistanceFromBestMeters"])
    }
}
