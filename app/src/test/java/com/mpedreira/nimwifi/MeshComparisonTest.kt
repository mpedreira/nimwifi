package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Validate my mesh»: the comparison of two measurements of the same plan, signal only. */
class MeshComparisonTest {
    private fun sig(bssid: String, band: String, rssi: Int) = HomeSignal(bssid, band, rssi)
    /** Each id is its own spot, far from the others (the same id is the same spot in both measurements). */
    private fun scan(id: String, at: Long, vararg signals: HomeSignal) = MeshScan(id, 1.0 + (id.hashCode() and 0xff) * 10.0, 1.0, at, signals.toList())
    private fun scanAt(id: String, x: Double, y: Double, at: Long, vararg signals: HomeSignal) = MeshScan(id, x, y, at, signals.toList())
    private fun set(vararg scans: MeshScan, nodes: List<HomeNode> = emptyList()) = MeshSet(scans.toList(), nodes)

    // --- Rules, by hand -----------------------------------------------------------------------------

    @Test
    fun aChangeWithinTheDeadBandIsTheSameAndAnyCrossingInsideItIsNoise() {
        // −66 → −68 crosses the −67 threshold but only by scan noise: same, no crossing.
        val r = MeshComparison.compare(
            set(scan("a", 1, sig("r-5", "5", -66))), set(scan("a", 2, sig("r-5", "5", -68)))
        )
        val c = r.changes.single()
        assertEquals(Change.SAME, c.change)
        assertEquals(Crossing.NONE, c.crossing)
        assertEquals(-2, c.deltaDb)
    }

    @Test
    fun aBigChangeThatCrossesTheThresholdIsReportedBothWays() {
        val worse = MeshComparison.compare(set(scan("a", 1, sig("r", "5", -60))), set(scan("a", 2, sig("r", "5", -72)))).changes.single()
        assertEquals(Change.WORSE, worse.change)
        assertEquals(Crossing.NO_LONGER_COVERED, worse.crossing)
        val better = MeshComparison.compare(set(scan("a", 1, sig("r", "5", -75))), set(scan("a", 2, sig("r", "5", -60)))).changes.single()
        assertEquals(Change.IMPROVED, better.change)
        assertEquals(Crossing.NOW_COVERED, better.crossing)
        assertEquals(15, better.deltaDb)
        // Improving without reaching the threshold is not a crossing.
        val partial = MeshComparison.compare(set(scan("a", 1, sig("r", "5", -85))), set(scan("a", 2, sig("r", "5", -72)))).changes.single()
        assertEquals(listOf(Change.IMPROVED, Crossing.NONE), listOf(partial.change, partial.crossing))
    }

    @Test
    fun aRadioHeardOnlyBeforeOrOnlyAfterIsALossOrAGainNotADelta() {
        val before = set(scan("lost", 1, sig("r", "5", -55)), scan("gained", 1, sig("r", "6", -80)), scan("x", 1, sig("r", "5", -50), sig("r", "6", -50)))
        val after = set(scan("lost", 2, sig("r", "6", -50)), scan("gained", 2, sig("r", "6", -60), sig("r", "5", -70)), scan("x", 2, sig("r", "5", -50), sig("r", "6", -50)))
        val r = MeshComparison.compare(before, after)
        val five = r.changes.filter { it.band == "5" }.associateBy { it.pointId }
        assertEquals(Change.NO_LONGER_HEARD, five.getValue("lost").change)
        assertNull(five.getValue("lost").deltaDb)
        assertEquals(Crossing.NO_LONGER_COVERED, five.getValue("lost").crossing)
        assertEquals(Change.NOW_HEARD, five.getValue("gained").change)
        // A lost radio is the worst a point can have: it heads the list of the worst.
        val band = r.bands.single { it.band == "5" }
        assertEquals("lost", band.worst.first().pointId)
        assertEquals(1, band.noLongerHeard)
        assertEquals(1, band.nowHeard)
    }

    @Test
    fun pointsInOnlyOneMeasurementAreNotComparableAndTheLatestScanOfAPointWins() {
        val before = set(scan("a", 1, sig("r", "5", -80)), scan("a", 5, sig("r", "5", -70)), scan("only-before", 1, sig("r", "5", -60)))
        val after = set(scan("a", 9, sig("r", "5", -60)), scan("only-after", 9, sig("r", "5", -60)))
        val r = MeshComparison.compare(before, after)
        assertEquals(listOf("only-after", "only-before"), r.notComparable)
        // The earlier −80 scan of «a» is replaced by the later −70: the change is +10, not +20.
        assertEquals(10, r.changes.single().deltaDb)
        assertTrue(ComparisonWarning.FEW_COMPARABLE_POINTS in r.warnings)
    }

    @Test
    fun aBandHeardInOnlyOneMeasurementIsLeftOutAndSaid() {
        // 6 GHz was scanned the first time and not the second (a phone or a setting that cannot).
        val before = set(scan("a", 1, sig("r", "5", -60), sig("r", "6", -65)))
        val after = set(scan("a", 2, sig("r", "5", -62)))
        val r = MeshComparison.compare(before, after)
        assertEquals(listOf("5"), r.bands.map { it.band })
        assertEquals(listOf("6"), r.skippedBands)
        assertTrue(ComparisonWarning.BAND_IN_ONE_MEASUREMENT_ONLY in r.warnings)
        assertTrue(r.changes.none { it.band == "6" })
    }

    @Test
    fun itSaysWhichNodeServesEachPointBeforeAndAfter() {
        val router = HomeNode("router", 0.0, 0.0, setOf("r-5"))
        val sat = HomeNode("sat", 9.0, 9.0, setOf("s-5"))
        val before = set(scan("a", 1, sig("r-5", "5", -75)), scan("b", 1, sig("r-5", "5", -50)), nodes = listOf(router))
        val after = set(scan("a", 2, sig("r-5", "5", -76), sig("s-5", "5", -55)), scan("b", 2, sig("r-5", "5", -50), sig("zz-5", "5", -90)), nodes = listOf(router, sat))
        val r = MeshComparison.compare(before, after)
        val a = r.changes.single { it.pointId == "a" }
        assertEquals("router", a.servedBefore)
        assertEquals("sat", a.servedAfter)
        assertEquals(mapOf("router" to 1, "sat" to 1), r.bands.single().servedAfter)
        // A radio of no known node is counted apart, not forced onto one.
        val unknown = MeshComparison.compare(set(scan("a", 1, sig("zz", "5", -50)), nodes = listOf(router)), set(scan("a", 2, sig("zz", "5", -50)), nodes = listOf(router)))
        assertNull(unknown.changes.single().servedAfter)
        assertEquals(mapOf("?" to 1), unknown.bands.single().servedAfter)
    }

    @Test
    fun coverageIsCountedOverTheComparablePointsEvenWhereNothingWasHeard() {
        val before = set(scan("a", 1, sig("r", "5", -80)), scan("b", 1, sig("r", "5", -50)), scan("c", 1, sig("r", "6", -50)), scan("d", 1, sig("r", "5", -50)), scan("e", 1, sig("r", "5", -50)))
        val after = set(scan("a", 2, sig("r", "5", -55)), scan("b", 2, sig("r", "5", -50)), scan("c", 2, sig("r", "6", -50)), scan("d", 2, sig("r", "5", -50)), scan("e", 2, sig("r", "5", -50)))
        val band = MeshComparison.compare(before, after).bands.single { it.band == "5" }
        // 5 comparable points, one of them («c») never heard on 5 GHz: covered 3/5 before and 4/5 after.
        assertEquals(5, band.comparablePoints)
        assertEquals(60.0, band.coveredBeforePct, 1e-9)
        assertEquals(80.0, band.coveredAfterPct, 1e-9)
        assertEquals(1, band.improved)
    }

    // --- On simulated houses ------------------------------------------------------------------------

    private fun flat(seed: Long, noise: Double = 2.5) = SimHouse(
        14.0, 9.0, listOf(SimWall(5.0, 0.0, 5.0, 6.0, 8.0), SimWall(5.0, 6.0, 14.0, 6.0, 6.0), SimWall(9.5, 0.0, 9.5, 6.0, 9.0)), noise, seed
    )

    private val spots = listOf(
        1.5 to 3.5, 3.0 to 7.5, 6.5 to 1.5, 7.5 to 4.5, 7.0 to 8.0, 11.5 to 1.5,
        12.0 to 4.0, 12.5 to 7.5, 9.0 to 7.5, 4.0 to 4.5, 10.5 to 5.0, 13.0 to 2.5
    )

    private fun measure(house: SimHouse, nodes: List<HomeNode>, at: Long) = MeshSet(
        spots.mapIndexed { i, (x, y) ->
            val r = house.scan(nodes, x, y)
            MeshScan("p$i", x, y, at, r.signals)
        },
        nodes
    )

    @Test
    fun placingANodeShowsAsMostlyBetterOnBothBandsAndNobodyServedByItIsNotInvented() {
        for (seed in 1L..4L) {
            val house = flat(seed)
            val router = house.node("router", 1.5, 1.5)
            val sat = house.node("sat", 11.0, 6.5)
            val result = MeshComparison.compare(measure(house, listOf(router), 1), measure(house, listOf(router, sat), 2))
            for (band in result.bands) {
                assertTrue("seed $seed ${band.band}: improved ${band.improved}, worse ${band.worse}", band.improved >= 3 && band.improved > 2 * band.worse)
                assertTrue("seed $seed ${band.band}: ${band.coveredBeforePct} → ${band.coveredAfterPct}", band.coveredAfterPct >= band.coveredBeforePct)
                assertEquals("seed $seed ${band.band}: the average change stands out from the noise", true, band.significant)
                assertTrue(band.meanDeltaDb!! > 0.0)
                assertTrue("the new node serves some points: ${band.servedAfter}", (band.servedAfter["sat"] ?: 0) >= 3)
            }
        }
    }

    @Test
    fun measuringAnUnchangedHouseAgainDoesNotInventChanges() {
        var points = 0
        var flagged = 0
        var cases = 0
        var significant = 0
        for (seed in 1L..8L) {
            val house = flat(seed)
            val router = house.node("router", 1.5, 1.5)
            val result = MeshComparison.compare(measure(house, listOf(router), 1), measure(house, listOf(router), 2))
            for (band in result.bands) {
                cases++
                if (band.significant == true) significant++
                points += band.improved + band.same + band.worse
                flagged += band.improved + band.worse
            }
        }
        println("mesh comparison, unchanged house: %d of %d heard points flagged as changed; mean change significant in %d of %d band-cases"
            .format(flagged, points, significant, cases))
        assertTrue("flagged $flagged of $points", flagged <= 0.25 * points)
        assertTrue("significant in $significant of $cases", significant <= 2)
    }

    @Test
    fun theDeadBandOfThreeDecibelsWouldHaveFlaggedFarMoreUnchangedPoints() {
        // The reason the default is 5 dB and not 3: the same unchanged houses, judged with ±3 dB.
        var flaggedFive = 0
        var flaggedThree = 0
        var points = 0
        for (seed in 1L..8L) {
            val house = flat(seed)
            val router = house.node("router", 1.5, 1.5)
            val before = measure(house, listOf(router), 1)
            val after = measure(house, listOf(router), 2)
            for ((dead, bucket) in listOf(5.0 to 5, 3.0 to 3)) {
                val r = MeshComparison.compare(before, after, MeshCompareParams(deadBandDb = dead))
                val n = r.bands.sumOf { it.improved + it.worse }
                if (bucket == 5) { flaggedFive += n; points += r.bands.sumOf { it.improved + it.same + it.worse } } else flaggedThree += n
            }
        }
        println("mesh comparison, unchanged house: flagged with ±5 dB %d, with ±3 dB %d, of %d".format(flaggedFive, flaggedThree, points))
        assertTrue("±3 dB flags more unchanged points ($flaggedThree) than ±5 dB ($flaggedFive)", flaggedThree > flaggedFive)
    }

    // --- Change map and the planner's promise -------------------------------------------------------

    @Test
    fun theChangeMapOnlyShadesWhereMeasuredPointsSupportIt() {
        val change = PointChange("a", 5.0, 5.0, "5", -80, -60, 20, Change.IMPROVED, Crossing.NOW_COVERED, null, null)
        val cells = MeshComparison.changeMap(listOf(change), HomeFloor(20.0, 20.0), cellM = 1.0, radiusM = 3.0)
        assertTrue(cells.isNotEmpty())
        // Nothing beyond the radius is filled in.
        assertTrue(cells.all { kotlin.math.hypot(it.x - 5.0, it.y - 5.0) <= 3.0 })
        // With one point the change is that point's change, fading with distance.
        assertTrue(cells.all { kotlin.math.abs(it.deltaDb - 20.0) < 1e-9 })
        val near = cells.minBy { kotlin.math.hypot(it.x - 5.0, it.y - 5.0) }
        val far = cells.maxBy { kotlin.math.hypot(it.x - 5.0, it.y - 5.0) }
        assertTrue(near.confidence > far.confidence)
        // Points whose radio was lost or gained have no delta to map.
        assertTrue(MeshComparison.changeMap(listOf(change.copy(deltaDb = null, change = Change.NO_LONGER_HEARD)), HomeFloor(20.0, 20.0)).isEmpty())
    }

    @Test
    fun predictedAndMeasuredCoverageAreShownSideBySide() {
        val advice = HomeRecommendation(
            best = null, zone = emptyList(), needed = true,
            bands = listOf(BandAdvice("5", 50.0, 90.0, 3.0, Confidence.GOOD, emptyList()), BandAdvice("6", 30.0, 70.0, 6.0, Confidence.MEDIUM, emptyList())),
            notReady = emptyList(), notHeard = emptyList()
        )
        val before = set(scan("a", 1, sig("r", "5", -80)), scan("b", 1, sig("r", "5", -80)))
        val after = set(scan("a", 2, sig("r", "5", -55)), scan("b", 2, sig("r", "5", -80)))
        val result = MeshComparison.compare(before, after)
        // 6 GHz was not measured in these scans: only 5 GHz can be compared.
        assertEquals(listOf(PredictedVsMeasured("5", 90.0, 50.0)), MeshComparison.predictedVsMeasured(advice, result))
        assertFalse(MeshComparison.predictedVsMeasured(advice, result).any { it.band == "6" })
    }

    // --- Measurements of different modes: paired by distance ----------------------------------------

    @Test
    fun pointsThatAreNotTheSameSpotArePairedByDistanceOneToOneAndSaidSo() {
        val before = set(scanAt("free-1", 2.0, 2.0, 1, sig("r", "5", -70)), scanAt("free-2", 8.0, 2.0, 1, sig("r", "5", -60)))
        val after = set(scanAt("route-9", 2.5, 2.2, 2, sig("r", "5", -55)), scanAt("route-10", 8.4, 1.8, 2, sig("r", "5", -62)))
        val r = MeshComparison.compare(before, after)
        assertEquals(2, r.pairedByDistance)
        assertTrue(ComparisonWarning.PAIRED_BY_DISTANCE in r.warnings)
        assertEquals(emptyList<String>(), r.notComparable)
        // Each reading is paired with its own neighbour, not with the farther one.
        assertEquals(listOf(15, -2), r.changes.sortedBy { it.x }.map { it.deltaDb })
        assertTrue(r.pairedFarthestM < 1.0)
    }

    @Test
    fun nothingIsPairedBeyondTheRadiusAndTheSameSpotAlwaysComesFirst() {
        val far = MeshComparison.compare(set(scanAt("a", 1.0, 1.0, 1, sig("r", "5", -70))), set(scanAt("b", 9.0, 9.0, 2, sig("r", "5", -60))))
        assertEquals(0, far.pairedByDistance)
        assertEquals(listOf("a", "b"), far.notComparable)
        // «a» exists in both: it pairs with itself, never with the nearby «b».
        val r = MeshComparison.compare(
            set(scanAt("a", 1.0, 1.0, 1, sig("r", "5", -70))),
            set(scanAt("a", 1.0, 1.0, 2, sig("r", "5", -60)), scanAt("b", 1.2, 1.0, 2, sig("r", "5", -40)))
        )
        assertEquals(0, r.pairedByDistance)
        assertEquals(listOf("b"), r.notComparable)
        assertEquals(10, r.changes.single().deltaDb)
    }

    @Test
    fun theSamePointRepeatedHasNoPairedWarning() {
        val r = MeshComparison.compare(set(scan("a", 1, sig("r", "5", -60))), set(scan("a", 2, sig("r", "5", -61))))
        assertEquals(0, r.pairedByDistance)
        assertFalse(ComparisonWarning.PAIRED_BY_DISTANCE in r.warnings)
    }
}

class RouteInMeshTest {
    private fun net(rssi: Int) = WifiNetworkInfo("Casa", "r-5", rssi, 5_180, "WPA2", emptyList(), "")

    @Test fun `a route position is interpolated by time and held at the ends`() {
        val w = listOf(RoutePointWrapper(0, 0f, 0f), RoutePointWrapper(10_000, 100f, 0f))
        assertEquals(50.0, MeasurementReport.routePosition(w, 5_000)!!.first, 1e-9)
        assertEquals(0.0, MeasurementReport.routePosition(w, -5)!!.first, 1e-9)
        assertEquals(100.0, MeasurementReport.routePosition(w, 99_000)!!.first, 1e-9)
        assertNull(MeasurementReport.routePosition(emptyList(), 1))
    }

    @Test fun `a route measured against a stop-and-go measurement is compared by distance`() {
        val points = MeasurementData(scanPoints = listOf(ScanPoint(1, 100f, 0f, listOf(net(-75)), pointId = "free-1")))
        val route = ContinuousScanSession(
            "s1", 1_000, 20_000,
            waypoints = listOf(RoutePointWrapper(0, 0f, 0f), RoutePointWrapper(10_000, 200f, 0f)),
            scanResults = listOf(ScanResultWrapper(5_000, 100, listOf(net(-60))))
        )
        val k = 0.05
        val result = MeasurementReport.compare(points, MeasurementData(continuousScanSessions = listOf(route)), "Casa", k)
        assertEquals(1, result.pairedByDistance)
        assertEquals(15, result.changes.single().deltaDb)
        assertEquals(0, MeasurementReport.meshScans(MeasurementData(continuousScanSessions = listOf(route)), "Casa", k).size)
    }
}
