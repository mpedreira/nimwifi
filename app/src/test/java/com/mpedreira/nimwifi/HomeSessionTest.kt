package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSessionTest {
    private fun done(m: HomeMove) = (m as? HomeMove.Done)?.session ?: error("refused: $m")
    private fun refused(m: HomeMove) = (m as? HomeMove.Refused)?.reason ?: error("expected a refusal, got $m")

    private val started = HomeSession()
    private val measuring = done(HomeFlow.routerLearned(done(HomeFlow.markRouter(started, 10f, 10f)), "Casa", listOf("r-5", "r-6")))

    // --- The steps and their guards -------------------------------------------------------------

    @Test
    fun theRouterIsMarkedMovedAndLearnedBeforeAnyMeasuring() {
        val marked = done(HomeFlow.markRouter(started, 10f, 10f))
        assertEquals(HomeStep.ROUTER, marked.step)
        assertFalse(marked.nodes.single().known)
        // Until its radios are learned the router can still be moved by tapping elsewhere.
        assertEquals(20f, done(HomeFlow.markRouter(marked, 20f, 5f)).nodes.single().x)
        assertEquals(HomeRefusal.NO_RADIOS, refused(HomeFlow.routerLearned(marked, "Casa", emptyList())))
        assertEquals(HomeRefusal.NO_NETWORK, refused(HomeFlow.routerLearned(marked, " ", listOf("r"))))
        assertEquals(HomeRefusal.NO_ROUTER, refused(HomeFlow.routerLearned(started, "Casa", listOf("r"))))
        assertEquals(HomeStep.MEASURE, measuring.step)
        assertEquals("Casa", measuring.ssid) // the network is learned together with the router
        assertTrue(measuring.nodes.single().known)
        // Once learned, tapping the plan does not move the router.
        assertEquals(HomeRefusal.WRONG_STEP, refused(HomeFlow.markRouter(measuring, 99f, 99f)))
    }

    @Test
    fun droppingASpotOnlyHappensWhileMeasuringAndKeepsItForever() {
        val marked = done(HomeFlow.markRouter(started, 10f, 10f))
        assertEquals(HomeRefusal.WRONG_STEP, refused(HomeFlow.drop(marked, 1f, 1f)))
        val dropped = done(HomeFlow.drop(measuring, 30f, 40f))
        assertEquals(listOf(HomeSpot(30f, 40f)), dropped.blocked)
    }

    @Test
    fun theResultOpensOnlyWhenThePlannerHasSomethingAndCanBeLeft() {
        assertEquals(HomeRefusal.NOT_READY, refused(HomeFlow.showResult(measuring, ready = false)))
        assertEquals(HomeRefusal.WRONG_STEP, refused(HomeFlow.showResult(done(HomeFlow.markRouter(started, 1f, 1f)), ready = true)))
        val result = done(HomeFlow.showResult(measuring, ready = true))
        assertEquals(HomeStep.RESULT, result.step)
        assertEquals(HomeStep.MEASURE, done(HomeFlow.backToMeasure(result)).step)
        assertEquals(HomeRefusal.WRONG_STEP, refused(HomeFlow.backToMeasure(measuring)))
    }

    @Test
    fun placingTheNewNodeLearnsItsRadiosAndStartsTheNextRunWithTwoNodesAndNoDroppedSpots() {
        val withDrop = done(HomeFlow.drop(measuring, 5f, 5f))
        val result = done(HomeFlow.showResult(withDrop, ready = true))
        assertEquals(HomeRefusal.WRONG_STEP, refused(HomeFlow.placeNode(measuring, 1f, 1f)))
        val placed = done(HomeFlow.placeNode(result, 70f, 80f))
        assertEquals(HomeStep.NEW_NODE, placed.step)
        assertEquals(listOf(true, false), placed.nodes.map { it.known })
        // Tapping again before scanning moves the new node, never adds a second one.
        assertEquals(2, done(HomeFlow.placeNode(placed, 71f, 81f)).nodes.size)
        assertEquals(HomeRefusal.NO_RADIOS, refused(HomeFlow.newNodeLearned(placed, emptyList())))
        val next = done(HomeFlow.newNodeLearned(placed, listOf("n-5")))
        assertEquals(HomeStep.MEASURE, next.step)
        assertEquals(listOf(true, true), next.nodes.map { it.known })
        assertTrue("spots dropped for the first node do not carry over", next.blocked.isEmpty())
    }

    @Test
    fun theButtonOfEachStepSaysWhatItDoes() {
        assertEquals(HomeAction.NONE, HomeFlow.primary(started, false, false)) // router not marked
        assertEquals(HomeAction.SCAN_AT_NODE, HomeFlow.primary(done(HomeFlow.markRouter(started, 1f, 1f)), false, false))
        assertEquals(HomeAction.MEASURE_HERE, HomeFlow.primary(measuring, hasActiveRing = true, resultReady = false))
        assertEquals(HomeAction.NONE, HomeFlow.primary(measuring, hasActiveRing = false, resultReady = false))
        assertEquals(HomeAction.SEE_RESULT, HomeFlow.primary(measuring, hasActiveRing = true, resultReady = true))
        assertEquals(HomeAction.I_PLACED_IT, HomeFlow.primary(done(HomeFlow.showResult(measuring, true)), false, true))
    }

    // --- Pixels, metres and scans ---------------------------------------------------------------------

    private fun net(ssid: String, bssid: String, level: Int, freq: Int) = WifiNetworkInfo(ssid, bssid, level, freq, "WPA2", emptyList(), "")

    @Test
    fun readingsAreTheLastValidScanOfEachPointForTheChosenNetworkInMetres() {
        val scans = listOf(
            ScanPoint(100, 100f, 200f, listOf(net("Casa", "AA:BB", -70, 5_180), net("Other", "CC", -40, 5_180)), pointId = "p1"),
            ScanPoint(300, 100f, 200f, listOf(net("Casa", "AA:BB", -55, 5_180), net("Casa", "AA:CC", -61, 6_055)), pointId = "p1"),
            ScanPoint(200, 40f, 40f, emptyList(), pointId = "p2"), // an empty scan is not evidence
            ScanPoint(200, 10f, 10f, listOf(net("Casa", "DD", -50, 5_180)), importedFromEsx = true, pointId = "p3") // imported: no local RF
        )
        val readings = HomeBridge.readings(scans, "Casa", metersPerUnit = 0.05)
        assertEquals(1, readings.size)
        assertEquals(5.0 to 10.0, readings[0].x to readings[0].y)
        // Only the later scan, only the chosen network, bands from the frequency, BSSIDs lowercase.
        assertEquals(listOf(HomeSignal("aa:bb", "5", -55), HomeSignal("aa:cc", "6", -61)), readings[0].signals)
    }

    @Test
    fun aSkippedScaleUsesTheAssumedOneAndSaysItIsApproximate() {
        assertTrue(HomeBridge.approximate(null))
        assertFalse(HomeBridge.approximate(0.0155))
        assertEquals(FloorScalePolicy.ASSUMED_METERS_PER_PIXEL, HomeBridge.scale(null), 0.0)
        val node = HomeBridge.nodes(listOf(HomeNodeMark("r", 100f, 200f, listOf("AA:BB"))), null).single()
        assertEquals(100 * 0.025, node.x, 1e-9)
        assertEquals(setOf("aa:bb"), node.bssids)
    }

    @Test
    fun onlyNodesWhoseRadiosAreKnownGoToThePlannerAndSpotsRoundTrip() {
        val marks = listOf(HomeNodeMark("a", 10f, 10f, listOf("x")), HomeNodeMark("b", 20f, 20f))
        assertEquals(listOf("a"), HomeBridge.nodes(marks, 0.1).map { it.id })
        val metres = HomePoint(12.5, 3.0)
        val px = HomeBridge.toPixel(metres, 0.05)
        assertEquals(HomeSpot(250f, 60f), px)
    }

    @Test
    fun houseLimitsAreConvertedAndAnOutlineIsOptional() {
        val map = MapInfo("m.png", 200, 400)
        val none = HomeBridge.floor(map, 0.05, HomeSession())
        assertNull(none.outline)
        assertEquals(10.0 to 20.0, none.widthM to none.heightM)
        val drawn = HomeBridge.floor(map, 0.05, HomeSession(
            outline = listOf(HomeSpot(0f, 0f), HomeSpot(100f, 0f), HomeSpot(100f, 100f)),
            holes = listOf(listOf(HomeSpot(10f, 10f), HomeSpot(20f, 10f), HomeSpot(20f, 20f)))
        ))
        assertEquals(HomePoint(5.0, 5.0), drawn.outline!![2])
        assertEquals(1, drawn.holes.size)
    }

    @Test
    fun theRadiosOfANodeAreTheStrongestOfTheNetworkInEachBand() {
        val scan = ScanPoint(1, 0f, 0f, listOf(
            net("Casa", "aa:05", -40, 5_180), net("Casa", "bb:05", -70, 5_180), // two 5 GHz radios: the strong one is the node's
            net("Casa", "aa:06", -45, 6_055), net("Casa", "aa:24", -35, 2_437), // 6 GHz; 2.4 GHz of the network
            net("Vecina", "zz:05", -30, 5_180)
        ))
        assertEquals(listOf("aa:05", "aa:06", "aa:24"), HomeBridge.radiosAt(scan, "Casa"))
    }

    @Test
    fun theMeshIsTheNetworkSpanningMostBandsAndStrongestAtTheRouter() {
        val scan = ScanPoint(1, 0f, 0f, listOf(
            net("Vecina", "v1", -30, 5_180), // strong but one band only
            net("Casa", "c5", -38, 5_180), net("Casa", "c6", -42, 6_055), net("Casa", "c24", -35, 2_437),
            net("Otra", "o5", -50, 5_180), net("Otra", "o6", -55, 6_055)
        ))
        val choices = HomeBridge.networkChoices(scan)
        assertEquals(listOf("Casa", "Otra", "Vecina"), choices.map { it.ssid })
        assertEquals(listOf("2.4", "5", "6"), choices.first().bands)
        assertEquals(-35, choices.first().strongestDbm)
    }

    // --- A whole run on a simulated house -----------------------------------------------------------------

    private val scale = 0.05 // metres per pixel
    private fun scanPointAt(house: SimHouse, nodes: List<HomeNode>, x: Double, y: Double, pointId: String, at: Long): ScanPoint {
        val r = house.scan(nodes, x, y)
        val nets = r.signals.map { s -> net("Casa", s.bssid, s.rssi, if (s.band == "6") 6_055 else 5_180) }
        return ScanPoint(at, (x / scale).toFloat(), (y / scale).toFloat(), nets, pointId = pointId, scanId = "s$at")
    }

    @Test
    fun followingTheRingsOneByOneReachesAResultWithoutReusingAnId() {
        val house = SimHouse(14.0, 9.0, listOf(SimWall(5.0, 0.0, 5.0, 6.0, 8.0), SimWall(9.5, 0.0, 9.5, 6.0, 9.0)), 2.5, 21)
        val router = house.node("router", 1.5, 1.5)
        val map = MapInfo("m.png", (14.0 / scale).toInt(), (9.0 / scale).toInt())
        val session = HomeSession(
            ssid = "Casa", step = HomeStep.MEASURE,
            nodes = listOf(HomeNodeMark("router", (1.5 / scale).toFloat(), (1.5 / scale).toFloat(), router.bssids.toList()))
        )
        val scans = mutableListOf(scanPointAt(house, listOf(router), 1.5, 1.5, HomeFlow.NODE_PREFIX + "router", 1))
        val measuredIds = mutableListOf<String>()
        var view = HomeCoach.view(session, scans, map, scale)
        var at = 10L
        while (view.status != HomeStatus.RESULT_READY && at < 60) {
            val ring = view.activeRing ?: error("no ring while ${view.status}: ${view.advice}")
            assertEquals(HomeAction.MEASURE_HERE, view.primary)
            assertTrue("ring ${ring.pointId} was already measured", ring.pointId !in measuredIds)
            assertTrue(HomeFlow.isRing(ring.pointId))
            measuredIds += ring.pointId
            scans += scanPointAt(house, listOf(router), ring.x * scale, ring.y * scale, ring.pointId, at++)
            view = HomeCoach.view(session, scans, map, scale)
        }
        assertEquals(HomeStatus.RESULT_READY, view.status)
        assertEquals(HomeAction.SEE_RESULT, view.primary)
        assertTrue(view.advice is HomeRecommendation)
        assertTrue("took ${measuredIds.size} readings", measuredIds.size in 3..16)
        assertEquals(measuredIds.size, view.measured) // the router's own scan is not a reading of the house
        // The result view, once opened, keeps the advice and offers «I placed it».
        val shown = HomeCoach.view(done(HomeFlow.showResult(session, true)), scans, map, scale)
        assertEquals(HomeStatus.SHOWING_RESULT, shown.status)
        assertEquals(HomeAction.I_PLACED_IT, shown.primary)
    }

    @Test
    fun aDroppedSpotIsNeverOfferedAgainAndTheViewNeedsANetworkAndARouterFirst() {
        val house = SimHouse(14.0, 9.0, emptyList(), 2.5, 22)
        val router = house.node("router", 1.5, 1.5)
        val map = MapInfo("m.png", (14.0 / scale).toInt(), (9.0 / scale).toInt())
        val session = HomeSession(ssid = "Casa", step = HomeStep.MEASURE, nodes = listOf(HomeNodeMark("router", 30f, 30f, router.bssids.toList())))
        val scans = listOf(scanPointAt(house, listOf(router), 1.5, 1.5, HomeFlow.NODE_PREFIX + "router", 1))
        val first = HomeCoach.view(session, scans, map, scale).activeRing!!
        val dropped = done(HomeFlow.drop(session, first.x, first.y))
        val after = HomeCoach.view(dropped, scans, map, scale)
        assertTrue(after.rings.none { HomeCoach.distance(HomeSpot(it.x, it.y), HomeSpot(first.x, first.y)) * scale < 1.5 })
        assertEquals(HomeStatus.MARK_ROUTER, HomeCoach.view(started, scans, map, scale).status)
        assertEquals(HomeStatus.SCAN_ROUTER, HomeCoach.view(done(HomeFlow.markRouter(started, 5f, 5f)), scans, map, scale).status)
        assertNotEquals(HomeStatus.NEED_NETWORK, after.status)
    }
}
