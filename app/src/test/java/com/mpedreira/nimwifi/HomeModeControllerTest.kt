package com.mpedreira.nimwifi

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The home-mode controller driven the way the screen drives it, on the real view model and a simulated house. */
class HomeModeControllerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scale = 0.05 // metres per pixel
    private var clock = 1_000L
    private var ids = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val house = SimHouse(14.0, 9.0, listOf(SimWall(5.0, 0.0, 5.0, 6.0, 8.0), SimWall(9.5, 0.0, 9.5, 6.0, 9.0)), 2.5, 31)
    private val router = house.node("router", 1.5, 1.5)
    private val events = mutableListOf<HomeModeController.Event>()

    private fun viewModel() = MainViewModel({ clock++ }, { "id-${ids++}" }, scope).apply {
        loadProject(MapInfo("m.png", (14.0 / scale).toInt(), (9.0 / scale).toInt()), scale, emptyList(), emptyList(), emptyList())
    }

    /** What Home plans with: changed by a test to see the screen follow the settings. */
    private var currentParams = HomeParams()

    /** Where *Place the APs* put the router: Home places nothing itself. */
    private var routerAt: HomeSpot? = null

    private fun controller(vm: MainViewModel, dir: File = folder.root): HomeModeController {
        val c = HomeModeController(vm, HomeSessionStore(dir), scope, computeOn = Dispatchers.Unconfined, settingsParams = { currentParams }, routerSpot = { routerAt })
        scope.launch { vm.screenState.collect { c.onState(it) } }
        scope.launch { c.events.collect { events += it } }
        c.open("floor-1")
        return c
    }

    private fun networks(nodes: List<HomeNode>, xPx: Float, yPx: Float): List<WifiNetworkInfo> =
        house.scan(nodes, xPx * scale, yPx * scale).signals.map {
            WifiNetworkInfo("Casa", it.bssid, it.rssi, if (it.band == "6") 6_055 else 5_180, "WPA2", emptyList(), "")
        }

    /** Presses the main button and, if it started a scan, completes it the way the system would. */
    private fun press(c: HomeModeController, vm: MainViewModel, nodes: List<HomeNode>): HomeModeController.Press {
        val request = c.onPrimary()
        if (request == HomeModeController.Press.SCAN_STARTED) {
            val pending = vm.pendingScanRequest() as PendingScanRequest.StopAndGo
            vm.grantPendingScanAccess()
            vm.completeStopAndGoScan(networks(nodes, pending.coordinate.x, pending.coordinate.y))
        }
        return request
    }

    /** The user taps the router, scans there and picks the network. */
    private fun setUpRouter(c: HomeModeController, vm: MainViewModel) {
        routerAt = HomeSpot((1.5 / scale).toFloat(), (1.5 / scale).toFloat())
        c.onState(vm.screenState.value)
        assertEquals("a tap in Home places nothing: the APs are placed apart", HomeModeController.Tap.PLACE_APS, c.onTap(5f, 5f))
        assertEquals(HomeAction.SCAN_AT_NODE, c.ui.value!!.view.primary)
        assertEquals(HomeModeController.Press.SCAN_STARTED, press(c, vm, listOf(router)))
        val ask = events.filterIsInstance<HomeModeController.Event.ChooseNetwork>().single()
        assertEquals("Casa", ask.choices.first().ssid)
        c.networkChosen("Casa")
        // The layout of the measurement in force is told as soon as the router's radios are known.
        val layout = events.filterIsInstance<HomeModeController.Event.LayoutChanged>().last()
        assertEquals(listOf("router"), layout.nodes.map { it.id })
        assertTrue(layout.nodes.single().known)
    }

    @Test
    fun theRouterIsTappedScannedAndTheNetworkChosenThenMeasuringStartsWithRingsOnThePlan() {
        val vm = viewModel()
        val c = controller(vm)
        assertNull(c.ui.value)
        c.enter()
        assertEquals(HomeStatus.MARK_ROUTER, c.ui.value!!.view.status)
        assertEquals(HomeAction.NONE, c.ui.value!!.view.primary)
        setUpRouter(c, vm)
        val ui = c.ui.value!!
        assertEquals(HomeStep.MEASURE, ui.session.step)
        assertEquals("Casa", ui.session.ssid)
        assertTrue(ui.session.nodes.single().known)
        assertEquals(HomeAction.MEASURE_HERE, ui.view.primary)
        // The rings are planned points on the plan, with ids that say they are rings.
        val rings = vm.screenState.value.plannedPoints.filter(HomeFlow::isSuggestedRing)
        assertTrue(rings.isNotEmpty())
        assertEquals(ui.view.rings.map { it.pointId }.toSet(), rings.map { it.pointId }.toSet())
    }

    @Test
    fun aTapWhileMeasuringNeverMeasuresAndTheButtonMeasuresAtTheActiveRing() {
        val vm = viewModel()
        val c = controller(vm)
        c.enter()
        setUpRouter(c, vm)
        val scansBefore = vm.screenState.value.scanPoints.size
        assertEquals(HomeModeController.Tap.USE_THE_BUTTON, c.onTap(200f, 100f))
        assertEquals(scansBefore, vm.screenState.value.scanPoints.size)
        val ring = c.ui.value!!.view.activeRing!!
        assertEquals(HomeModeController.Press.SCAN_STARTED, press(c, vm, listOf(router)))
        val measured = vm.screenState.value.scanPoints.last()
        assertEquals(ring.pointId, measured.pointId) // the point keeps the ring's identity
        assertEquals(scansBefore + 1, vm.screenState.value.scanPoints.size)
        assertTrue(c.ui.value!!.view.rings.none { it.pointId == ring.pointId }) // and the ring is gone
    }

    @Test
    fun followingTheRingsReachesTheResultAndThenTheNewNodeIsPlacedAndLearned() {
        val vm = viewModel()
        val c = controller(vm)
        c.enter()
        setUpRouter(c, vm)
        var presses = 0
        while (c.ui.value!!.view.primary == HomeAction.MEASURE_HERE && presses++ < 40) press(c, vm, listOf(router))
        assertEquals(HomeAction.SEE_RESULT, c.ui.value!!.view.primary)
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary())
        assertEquals(HomeStatus.SHOWING_RESULT, c.ui.value!!.view.status)
        assertTrue("no rings are left on the plan in the result", vm.screenState.value.plannedPoints.none(HomeFlow::isSuggestedRing))
        val advice = c.ui.value!!.view.advice as HomeRecommendation
        assertNotNull(advice.best)

        // I placed it: the screen starts a new dated measurement (the same points as pending) and then calls checkStarted.
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary())
        val placed = events.filterIsInstance<HomeModeController.Event.PlacedIt>().single()
        assertEquals(1, placed.nodes.size)
        val store = MeasurementStore(folder.newFolder(), now = { clock++ }, newId = { "m${ids++}" })
        val switch = store.startNew("floor-1", vm.measurementData(), name = "With the new node", nodes = placed.nodes.map { MeasurementNode(it.id, it.x, it.y, it.bssids) })
        assertTrue(vm.replaceMeasurementData(switch.data))
        store.commit("floor-1")
        c.checkStarted(switch.index.pending!!.fromId, placed.x, placed.y)
        assertEquals(HomeStep.NEW_NODE, c.ui.value!!.session.step)
        assertTrue(c.ui.value!!.session.checking)
        assertEquals(HomeModeController.Tap.PLACE_APS, c.onTap(150f, 100f)) // a tap no longer moves the node
        val node = house.node("mesh", placed.x * scale, placed.y * scale)
        assertEquals(HomeModeController.Press.SCAN_STARTED, press(c, vm, listOf(router, node)))
        val after = c.ui.value!!
        assertEquals(HomeStep.MEASURE, after.session.step)
        assertEquals(listOf("router", "node-1"), after.session.nodes.map { it.id })
        assertTrue(after.session.nodes.all { it.known })
        // Its radios are the strongest ones at its own position: the new node's, not the router's.
        assertTrue(after.session.nodes.last().bssids.all { it.startsWith("mesh-") })

        // The same spots come back as the rings, one by one, with the points' own identities.
        val copied = vm.screenState.value.plannedPoints.filter { it.batch?.startsWith(HomeCoach.CHECK_BATCH_PREFIX) == true && !HomeFlow.isNodePoint(it.pointId) }.map { it.pointId }.toSet()
        assertTrue(copied.isNotEmpty() && copied.all { HomeFlow.isRing(it) })
        assertEquals(HomeStatus.CHECK_RING, after.view.status)
        var more = 0
        while (c.ui.value!!.view.primary == HomeAction.MEASURE_HERE && more++ < 40) {
            assertTrue(c.ui.value!!.view.activeRing!!.pointId in copied)
            press(c, vm, listOf(router, node))
        }
        // The same spots are done: Home goes on from the readings (no comparison inside Home: it is in the main menu).
        assertTrue(c.ui.value!!.view.status != HomeStatus.CHECK_RING)
        assertTrue(c.ui.value!!.view.primary != HomeAction.MEASURE_HERE || c.ui.value!!.view.activeRing!!.pointId !in copied)
        // Every spot was measured again in the new measurement, so the two can be compared point by point.
        assertEquals(copied, vm.screenState.value.scanPoints.mapNotNull { it.pointId }.filter { it in copied }.toSet())
        assertTrue("Home no longer offers a comparison", HomeAction.entries.none { it.name == "SEE_COMPARISON" })
    }

    @Test
    fun droppingTheActiveRingNeverOffersItAgainAndSurvivesARestart() {
        val vm = viewModel()
        val c = controller(vm)
        c.enter()
        setUpRouter(c, vm)
        val ring = c.ui.value!!.view.activeRing!!
        assertTrue(c.dropActiveRing())
        assertTrue(c.ui.value!!.view.rings.none { kotlin.math.hypot((it.x - ring.x).toDouble(), (it.y - ring.y).toDouble()) * scale < 1.5 })
        assertEquals(1, c.ui.value!!.session.blocked.size)
        // A new controller on the same project directory picks the session up where it was.
        val reopened = controller(viewModel())
        assertEquals(HomeStep.MEASURE, reopened.ui.value!!.session.step)
        assertEquals(1, reopened.ui.value!!.session.blocked.size)
        assertEquals("Casa", reopened.ui.value!!.session.ssid)
    }

    @Test
    fun theNetworkInTheSettingsSkipsTheQuestionAndAScanThatHearsNothingLearnsNothing() {
        val vm = viewModel()
        val c = controller(vm)
        c.enter("Casa")
        routerAt = HomeSpot((1.5 / scale).toFloat(), (1.5 / scale).toFloat())
        c.onState(vm.screenState.value)
        press(c, vm, listOf(router))
        assertTrue("no question: the network was already known", events.none { it is HomeModeController.Event.ChooseNetwork })
        assertEquals(HomeStep.MEASURE, c.ui.value!!.session.step)

        // A scan at the new node that hears none of the network's radios: nothing is learned.
        val vm2 = viewModel()
        val dir = folder.newFolder()
        val c2 = controller(vm2, dir)
        c2.enter("Casa")
        routerAt = HomeSpot(40f, 40f)
        c2.onState(vm2.screenState.value)
        val request = c2.onPrimary()
        assertEquals(HomeModeController.Press.SCAN_STARTED, request)
        vm2.grantPendingScanAccess()
        vm2.completeStopAndGoScan(listOf(WifiNetworkInfo("Vecina", "zz:00", -50, 5_180, "WPA2", emptyList(), "")))
        assertEquals(HomeStep.ROUTER, c2.ui.value!!.session.step)
        assertTrue(events.any { it is HomeModeController.Event.ChooseNetwork || it is HomeModeController.Event.NoRadios })
    }

    @Test
    fun leavingClearsTheRingsAndKeepsTheSessionForLater() {
        val vm = viewModel()
        val c = controller(vm)
        c.enter()
        setUpRouter(c, vm)
        assertTrue(vm.screenState.value.plannedPoints.any(HomeFlow::isSuggestedRing))
        c.leave()
        assertNull(c.ui.value)
        assertFalse(c.active)
        assertTrue(vm.screenState.value.plannedPoints.none(HomeFlow::isSuggestedRing))
        // Coming back resumes at the same step with the same router.
        c.enter()
        assertEquals(HomeStep.MEASURE, c.ui.value!!.session.step)
        assertTrue(c.ui.value!!.session.nodes.single().known)
    }

    @Test
    fun theSettingsReachThePlannerAndChangingThemRecomputesWithoutNewReadings() {
        val vm = viewModel()
        currentParams = HomeParams(bandWeights = mapOf(WifiBands.B5 to 90, WifiBands.B6 to 10), profileId = "test-a")
        val c = controller(vm)
        c.enter()
        setUpRouter(c, vm)
        var presses = 0
        while (c.ui.value!!.view.primary == HomeAction.MEASURE_HERE && presses++ < 40) press(c, vm, listOf(router))
        val first = c.ui.value!!.view.advice as HomeRecommendation
        assertEquals("test-a", first.used.profile)
        assertEquals(90, first.used.weights.getValue(WifiBands.B5))
        val readings = vm.screenState.value.scanPoints.size
        // The user changes the profile: the same readings give a recommendation with the new weights.
        currentParams = HomeParams(bandWeights = mapOf(WifiBands.B5 to 10, WifiBands.B6 to 90), profileId = "test-b")
        c.paramsChanged()
        val second = c.ui.value!!.view.advice as HomeRecommendation
        assertEquals("test-b", second.used.profile)
        assertEquals(10, second.used.weights.getValue(WifiBands.B5))
        assertEquals("no measurement was repeated", readings, vm.screenState.value.scanPoints.size)
    }

    @Test
    fun theRecommendationIsSavedAsShownWithTheParametersItWasMadeWith() {
        val vm = viewModel()
        currentParams = HomeParams(profileId = "made-with-this")
        val c = controller(vm)
        c.enter()
        setUpRouter(c, vm)
        var presses = 0
        while (c.ui.value!!.view.primary == HomeAction.MEASURE_HERE && presses++ < 40) press(c, vm, listOf(router))
        assertNull(c.ui.value!!.session.savedRecommendation)
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary())
        val saved = c.ui.value!!.session.savedRecommendation!!
        assertEquals("made-with-this", saved.used.profile)
        assertEquals("recommended", saved.state)
        assertNotNull(saved.x)
        // Today's settings change: what was saved does not.
        currentParams = HomeParams(profileId = "changed-later")
        c.paramsChanged()
        assertEquals("made-with-this", c.ui.value!!.session.savedRecommendation!!.used.profile)
    }
}

class HomeLimitsTest {
    private val scale = 0.05

    @Test
    fun theAssumedAreaIsTheOutlineWhenOneIsDrawnAndWhatWasMeasuredWhenNot() {
        val house = SimHouse(14.0, 9.0, emptyList(), 2.5, 41)
        val router = house.node("router", 1.5, 1.5)
        val readings = listOf(1.5 to 3.0, 3.0 to 1.0, 4.0 to 4.0, 6.0 to 2.0).map { house.scan(listOf(router), it.first, it.second) }
        val big = HomeFloor(40.0, 30.0)
        val guessed = HomePlanner.assumedArea(HomeInput(big, listOf(router), readings))
        assertTrue("only near what was measured", guessed.isNotEmpty() && guessed.all { it.x < 14.0 && it.y < 12.0 })
        val outline = listOf(HomePoint(0.0, 0.0), HomePoint(14.0, 0.0), HomePoint(14.0, 9.0), HomePoint(0.0, 9.0))
        val drawn = HomePlanner.assumedArea(HomeInput(HomeFloor(40.0, 30.0, outline), listOf(router), readings))
        // With the outline the area is the whole house, including rooms nobody walked into.
        assertTrue(drawn.size > guessed.size)
        assertTrue(drawn.all { it.x < 14.0 && it.y < 9.0 })
    }

    @Test
    fun limitsAreOptionalValidatedAndKeptWithTheSession() {
        val s = HomeSession()
        assertEquals(null, s.outline)
        val tri = listOf(HomeSpot(0f, 0f), HomeSpot(10f, 0f), HomeSpot(0f, 10f))
        val drawn = (HomeFlow.setLimits(s, tri, listOf(tri)) as HomeMove.Done).session
        assertEquals(tri, drawn.outline)
        assertEquals(1, drawn.holes.size)
        // A polygon needs three corners.
        assertTrue(HomeFlow.setLimits(s, tri.take(2), emptyList()) is HomeMove.Refused)
        assertTrue(HomeFlow.setLimits(s, tri, listOf(tri.take(2))) is HomeMove.Refused)
        // Clearing them also drops the parts to leave out: they only make sense inside an outline.
        val cleared = (HomeFlow.setLimits(drawn, null, drawn.holes) as HomeMove.Done).session
        assertEquals(null, cleared.outline)
        assertTrue(cleared.holes.isEmpty())
    }

    @Test
    fun theResultViewShowsTheAreaItAssumed() {
        val house = SimHouse(14.0, 9.0, emptyList(), 2.0, 42)
        val router = house.node("router", 1.5, 1.5)
        val map = MapInfo("m.png", (14.0 / scale).toInt(), (9.0 / scale).toInt())
        val session = HomeSession(ssid = "Casa", step = HomeStep.RESULT, nodes = listOf(HomeNodeMark("router", 30f, 30f, router.bssids.toList())))
        val scans = listOf(1.5 to 3.0, 3.0 to 1.0, 4.0 to 4.0, 6.0 to 2.0, 8.0 to 5.0, 10.0 to 3.0, 12.0 to 7.0, 6.0 to 7.0, 9.0 to 8.0).mapIndexed { i, (x, y) ->
            val nets = house.scan(listOf(router), x, y).signals.map { WifiNetworkInfo("Casa", it.bssid, it.rssi, if (it.band == "6") 6_055 else 5_180, "WPA2", emptyList(), "") }
            ScanPoint(i + 1L, (x / scale).toFloat(), (y / scale).toFloat(), nets, pointId = "p$i")
        }
        val view = HomeCoach.view(session, scans, map, scale)
        assertTrue(view.area.isNotEmpty())
        assertTrue(view.areaCellPx > 0f)
        assertTrue(view.area.all { it.x >= 0f && it.y >= 0f })
    }
}
