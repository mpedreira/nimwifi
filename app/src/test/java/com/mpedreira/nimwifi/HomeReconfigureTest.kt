package com.mpedreira.nimwifi

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reconfigure my access points, against simulated houses whose truth is known: a long flat with a router and a second AP.
 * The engine is experimental and conservative; these tests hold it to what it promises (and to what it must refuse).
 */
class HomeReconfigureTest {
    private val spots = listOf(
        1.5 to 2.0, 3.0 to 6.0, 5.0 to 3.0, 7.5 to 5.0, 9.0 to 2.0, 11.0 to 6.0, 13.0 to 3.0, 15.0 to 5.0,
        17.0 to 2.5, 19.0 to 6.0, 21.0 to 3.5, 22.5 to 5.5, 12.0 to 4.0, 6.0 to 1.5, 16.0 to 3.0
    )

    private fun house(seed: Long = 5, outline: List<HomePoint>? = null) = SimHouse(24.0, 8.0, emptyList(), 2.0, seed, outline)

    private fun params(profile: OptimizationProfile = OptimizationProfile.BALANCED, connection: ConnectionMode = ConnectionMode.WIRELESS_MESH, backhaulMin: Int = -80) =
        EffectiveHomeParams.from(SurveyGuideSettings(), WifiOptimization(profile, connection, "", backhaulMin))

    private fun readings(h: SimHouse, nodes: List<HomeNode>) = spots.map { h.scan(nodes, it.first, it.second) }

    private fun input(h: SimHouse, nodes: List<HomeNode>, r: List<HomeReading> = readings(h, nodes), p: HomeParams = params(), blocked: List<HomePoint> = emptyList()) =
        // The router is fixed by default in the app, and it is the root of the mesh.
        HomeReconfigure.Input(HomeInput(h.floor, nodes, r, p, blocked), fixedIds = setOf("r"), rootId = "r")

    /** A router at the left end and a second AP bunched next to it: the far end of the flat is poorly served. */
    private fun bunched(h: SimHouse) = listOf(h.node("r", 2.0, 4.0), h.node("a2", 4.5, 4.0))

    @Test
    fun anApBunchedWithTheRouterIsMovedTowardsTheFarEnd() {
        val h = house()
        val advice = HomeReconfigure.recommend(input(h, bunched(h)))
        val move = advice as HomeReconfigure.Move
        assertEquals("a2", move.apId)
        assertTrue("moved towards the far side, to x=${move.best.x}", move.best.x > 9.0)
        assertTrue(move.gainPoints >= HomeReconfigure.MIN_GAIN_POINTS)
        assertTrue(move.improvedCells.isNotEmpty())
        assertTrue(move.predictions.isNotEmpty())
        assertTrue(move.experimental)
        assertTrue("never more than medium for a place nobody measured", move.confidence != Confidence.GOOD)
        assertEquals("balanced", move.used.profile)
        // The estimate is per band, with the weights of the bands that could be used adding up.
        assertEquals(100.0, move.bands.sumOf { it.weightPct }, 0.01)
        assertTrue(move.bands.all { it.coveredAfterPct >= it.coveredBeforePct - HomeReconfigure.SEVERE_REGRESSION_POINTS })
    }

    @Test
    fun aFixedApIsNeverMovedAndWithNothingMovableTheAnswerIsToKeep() {
        val h = house()
        val all = input(h, bunched(h))
        val none = HomeReconfigure.recommend(HomeReconfigure.Input(all.home, fixedIds = setOf("r", "a2"), rootId = "r"))
        assertEquals(HomeReconfigure.KeepReason.NO_MOVABLE_AP, (none as HomeReconfigure.Keep).reason)
        // Whatever is recommended, it is never one of the fixed APs.
        val movable = HomeReconfigure.recommend(all)
        if (movable is HomeReconfigure.Move) assertTrue(movable.apId != "r")
    }

    @Test
    fun aWellSpreadDistributionIsKeptAndSaysWhy() {
        val h = house()
        val nodes = listOf(h.node("r", 4.0, 4.0), h.node("a2", 12.0, 4.0), h.node("a3", 20.0, 4.0))
        val advice = HomeReconfigure.recommend(input(h, nodes))
        val keep = advice as HomeReconfigure.Keep
        assertEquals(HomeReconfigure.KeepReason.NO_CONVINCING_GAIN, keep.reason)
        assertTrue("the reference scenario is there to compare with", keep.bands.isNotEmpty())
    }

    @Test
    fun anApWhoseRadiosWereNotHeardEnoughIsNeverMoved() {
        val h = house()
        val nodes = bunched(h)
        // The readings only ever hear the router: a2 cannot be told apart, so nothing is recommended about it.
        val onlyRouter = spots.map { h.scan(listOf(nodes[0]), it.first, it.second) }
        val advice = HomeReconfigure.recommend(input(h, nodes, onlyRouter))
        assertTrue(advice is HomeReconfigure.Keep)
        advice as HomeReconfigure.Keep
        assertEquals(HomeReconfigure.KeepReason.NOT_CHARACTERISED, advice.reason)
        assertEquals(listOf("a2"), advice.notCharacterised)
    }

    @Test
    fun theHouseLimitsAndTheDroppedSpotsAreRespected() {
        val outline = listOf(HomePoint(0.0, 0.0), HomePoint(20.0, 0.0), HomePoint(20.0, 8.0), HomePoint(0.0, 8.0))
        val h = house(outline = outline)
        val move = HomeReconfigure.recommend(input(h, bunched(h))) as HomeReconfigure.Move
        assertTrue("inside the drawn outline: x=${move.best.x}", move.best.x <= 20.0)
        // A spot the user dropped (and what is next to it) is never where the AP is sent.
        val dropped = listOf(move.best)
        val again = HomeReconfigure.recommend(input(h, bunched(h), blocked = dropped))
        if (again is HomeReconfigure.Move) assertTrue(hypot(again.best.x - move.best.x, again.best.y - move.best.y) >= HomeParams().nearMeasuredM)
    }

    @Test
    fun aWiredApHasNoWirelessConstraintAndAWirelessOneMustKeepItsLink() {
        val h = house()
        val nodes = bunched(h)
        val wired = HomeReconfigure.recommend(input(h, nodes, p = params(connection = ConnectionMode.WIRED))) as HomeReconfigure.Move
        assertEquals(BackhaulNote.WIRED_NEEDS_ETHERNET, wired.backhaul)
        assertNull(wired.linkDbm)
        // With a demanding wireless link the far end is out of reach: it gains less (or nothing), never more.
        val strict = HomeReconfigure.recommend(input(h, nodes, p = params(backhaulMin = -55)))
        if (strict is HomeReconfigure.Move) {
            assertTrue(strict.gainPoints <= wired.gainPoints + 1e-9)
            assertTrue("the link it keeps: ${strict.linkDbm}", strict.linkDbm == null || strict.linkDbm >= -55)
            assertEquals(BackhaulNote.ESTIMATED, strict.backhaul)
        }
    }

    @Test
    fun theProfileChangesWhatWeighsWithoutNewReadings() {
        val h = house()
        val nodes = bunched(h)
        val r = readings(h, nodes)
        val smart = HomeReconfigure.recommend(input(h, nodes, r, params(OptimizationProfile.SMART_HOME))) as HomeReconfigure.Move
        val perf = HomeReconfigure.recommend(input(h, nodes, r, params(OptimizationProfile.HIGH_PERFORMANCE))) as HomeReconfigure.Move
        assertEquals("smart_home", smart.used.profile)
        assertEquals("high_performance", perf.used.profile)
        assertEquals(smart.bands.map { it.band }, perf.bands.map { it.band })
    }

    @Test
    fun theDiagnosisSeparatesDominantFromExclusiveAndNeverCallsAnApRedundantJustForDominatingLittle() {
        val h = house()
        val d = HomeReconfigure.diagnose(input(h, bunched(h)))!!
        assertTrue(d.bands.isNotEmpty())
        val b = d.bands.first()
        assertTrue(b.measuredCoveredPct in 0.0..100.0 && b.weakPointsPct + b.noSignalPointsPct + b.measuredCoveredPct in 99.9..100.1)
        assertNotNull(b.medianDbm)
        assertNotNull(b.p10Dbm)
        assertTrue(b.p10Dbm!! <= b.medianDbm!!)
        // The router is the root: it is never flagged, and a link is only estimated for a wireless AP.
        assertFalse(b.aps.first { it.apId == "r" }.possiblyUnderused)
        assertNull(b.aps.first { it.apId == "r" }.linkDbm)
        assertNotNull(b.aps.first { it.apId == "a2" }.linkDbm)
        // Overlap and exclusive coverage are shares of the house, between 0 and 100.
        assertTrue(b.aps.all { it.exclusiveAreaPct in 0.0..100.0 && it.overlapAreaPct in 0.0..100.0 })
    }

    // --- Validation after the move ---------------------------------------------------------------

    private fun meshSet(h: SimHouse, nodes: List<HomeNode>, at: Long): MeshSet = MeshSet(
        spots.mapIndexed { i, (x, y) -> h.scan(nodes, x, y).let { r -> MeshScan("p$i", x, y, at, r.signals) } }, emptyList()
    )

    @Test
    fun movingTheApAsRecommendedIsMeasuredAsAnImprovementAndTheForecastIsSetAgainstWhatHappened() {
        val h = house()
        val nodes = bunched(h)
        val move = HomeReconfigure.recommend(input(h, nodes)) as HomeReconfigure.Move
        val moved = h.node("a2", move.best.x, move.best.y)
        val before = meshSet(h, nodes, 1)
        val after = meshSet(house(seed = 6), listOf(nodes[0], moved), 2)
        val result = ReconfigValidation.evaluate(before, after, move.predictions, move.used.weights, move.used.coverageMinDbm, pendingPoints = 0)
        assertEquals(ReconfigValidation.Conclusion.KEEP_NEW, result.conclusion)
        assertTrue(result.weightedGainPoints >= ReconfigValidation.CLEAR_CHANGE_POINTS)
        assertTrue(result.comparablePoints >= ReconfigValidation.MIN_COMMON_POINTS)
        // The prediction is judged at the same physical points, in points (not in area).
        assertTrue(result.predicted.isNotEmpty())
        assertTrue(result.predicted.all { it.points > 0 && it.predictedCoveredPct in 0.0..100.0 && it.realCoveredPct in 0.0..100.0 })
    }

    @Test
    fun movingTheApTheWrongWayIsToldToBeRevertedAndAnUnfinishedRepeatNeedsMoreMeasurements() {
        val h = house()
        val nodes = bunched(h)
        val before = meshSet(h, nodes, 1)
        // The AP goes behind the router, to the far left corner: the far end loses its second AP.
        val worse = meshSet(house(seed = 7), listOf(nodes[0], h.node("a2", 0.5, 0.5)), 2)
        val weights = OptimizationProfile.BALANCED.weights
        val bad = ReconfigValidation.evaluate(before, worse, emptyList(), weights, -67, 0)
        assertTrue(bad.weightedGainPoints <= 0.0)
        // Not everything was repeated: no conclusion from half the points.
        val half = ReconfigValidation.evaluate(before, worse, emptyList(), weights, -67, pendingPoints = 4)
        assertEquals(ReconfigValidation.Conclusion.MORE_MEASUREMENTS, half.conclusion)
        assertEquals(ReconfigValidation.Why.NOT_ALL_REPEATED, half.why)
        // Too few common points: more measurements.
        val few = ReconfigValidation.evaluate(MeshSet(before.scans.take(3)), MeshSet(worse.scans.take(3)), emptyList(), weights, -67, 0)
        assertEquals(ReconfigValidation.Why.FEW_POINTS, few.why)
    }

    @Test
    fun aBigGainInOneBandNeverHidesASeriousLossInAnother() {
        fun scan(id: String, at: Long, b24: Int, b5: Int) = MeshScan(id, 1.0 + (id.hashCode() and 0xff) * 10.0, 1.0, at, listOf(HomeSignal("a-24", "2.4", b24), HomeSignal("a-5", "5", b5)))
        val ids = (1..8).map { "p$it" }
        val before = MeshSet(ids.map { scan(it, 1, -50, -85) })
        val after = MeshSet(ids.map { scan(it, 2, -85, -50) }) // 5 GHz gains everywhere, 2.4 GHz loses everywhere
        val weights = OptimizationProfile.HIGH_PERFORMANCE.weights // 5 GHz weighs 4 times more than 2.4
        val r = ReconfigValidation.evaluate(before, after, emptyList(), weights, -67, 0)
        assertTrue("the weighted gain is positive...", r.weightedGainPoints > 0)
        assertEquals("...but the serious loss in 2.4 GHz decides", ReconfigValidation.Why.SEVERE_REGRESSION, r.why)
        assertEquals(ReconfigValidation.Conclusion.REVERT_TO_PREVIOUS, r.conclusion)
    }
}
