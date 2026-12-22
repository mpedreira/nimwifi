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

/** Reconfigure my access points driven the way the screen drives it: recommend, move (as a new version), measure again, judge. */
class HomeReconfigureFlowTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scale = 0.05
    private var clock = 1_000L
    private var ids = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val events = mutableListOf<HomeModeController.Event>()

    private val house = SimHouse(24.0, 8.0, emptyList(), 2.0, 5)
    private val router = house.node("r", 2.0, 4.0)
    private val a2 = house.node("a2", 4.5, 4.0)

    private fun px(m: Double) = (m / scale).toFloat()

    /** The APs as the user placed them: the router fixed, the second one movable, both with their radios. */
    private var layout = ApLayout(listOf(
        ApMark("ap-1", "Router", px(2.0), px(4.0), router = true, bssids = router.bssids.toList(), radiosEdited = true),
        ApMark("ap-2", "Pasillo", px(4.5), px(4.0), bssids = a2.bssids.toList(), radiosEdited = true)
    ))

    private fun viewModel() = MainViewModel({ clock++ }, { "id-${ids++}" }, scope).apply {
        loadProject(MapInfo("m.png", (24.0 / scale).toInt(), (8.0 / scale).toInt()), scale, emptyList(), emptyList(), emptyList())
    }

    private fun controller(vm: MainViewModel): HomeModeController {
        val c = HomeModeController(vm, HomeSessionStore(folder.root), scope, computeOn = Dispatchers.Unconfined,
            settingsParams = { EffectiveHomeParams.from(SurveyGuideSettings(), WifiOptimization(backhaulMinDbm = -80)) }, aps = { layout })
        scope.launch { vm.screenState.collect { c.onState(it) } }
        scope.launch { c.events.collect { events += it } }
        c.open("floor-1")
        return c
    }

    private fun networks(h: SimHouse, nodes: List<HomeNode>, xPx: Float, yPx: Float) =
        h.scan(nodes, xPx * scale, yPx * scale).signals.map {
            WifiNetworkInfo("Casa", it.bssid, it.rssi, if (it.band == "6") 6_055 else 5_180, "WPA2", emptyList(), "")
        }

    private fun press(c: HomeModeController, vm: MainViewModel, h: SimHouse, nodes: List<HomeNode>) {
        if (c.onPrimary() == HomeModeController.Press.SCAN_STARTED) {
            val pending = vm.pendingScanRequest() as PendingScanRequest.StopAndGo
            vm.grantPendingScanAccess()
            vm.completeStopAndGoScan(networks(h, nodes, pending.coordinate.x, pending.coordinate.y))
        }
    }

    private fun measureUntilResult(c: HomeModeController, vm: MainViewModel, nodes: List<HomeNode>) {
        var n = 0
        while (c.ui.value!!.view.primary == HomeAction.MEASURE_HERE && n++ < 60) press(c, vm, house, nodes)
    }

    @Test
    fun reconfigureStartsFromTheApsPlacedAndNeedsTheNetworkTheApsAndTheirRadios() {
        val vm = viewModel()
        val c = controller(vm)
        assertFalse(c.enterReconfigure(""))
        assertEquals(HomeRefusal.NO_NETWORK, (events.last() as HomeModeController.Event.ReconfigureNeeds).reason)
        layout = ApLayout()
        assertFalse(c.enterReconfigure("Casa"))
        assertEquals(HomeRefusal.NO_ROUTER, (events.last() as HomeModeController.Event.ReconfigureNeeds).reason)
        layout = ApLayout(listOf(ApMark("ap-1", "Router", 10f, 10f, router = true)))
        assertFalse("no AP has its radios yet", c.enterReconfigure("Casa"))
        assertEquals(HomeRefusal.NO_RADIOS, (events.last() as HomeModeController.Event.ReconfigureNeeds).reason)
    }

    @Test
    fun theWholeLoopRecommendsMovesMeasuresAgainAndJudgesTheMove() {
        val vm = viewModel()
        val c = controller(vm)
        assertTrue(c.enterReconfigure("Casa"))
        // The house's outline (optional) tells the app how far the house reaches, so the far end counts as house.
        assertTrue(c.setLimits(listOf(HomeSpot(0f, 0f), HomeSpot(px(24.0), 0f), HomeSpot(px(24.0), px(8.0)), HomeSpot(0f, px(8.0)))))
        assertEquals(HomeIntent.RECONFIGURE, c.ui.value!!.session.intent)
        assertEquals(listOf("ap-1", "ap-2"), c.ui.value!!.session.nodes.map { it.id }) // the nodes are the APs placed, with their ids
        measureUntilResult(c, vm, listOf(router, a2))
        assertEquals(HomeAction.SEE_RESULT, c.ui.value!!.view.primary)
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary())
        val move = c.ui.value!!.view.reconfig as HomeReconfigure.Move
        assertEquals("ap-2", move.apId)
        // Only a move to make says "put the node in the marked zone"; a "keep" answer has its own footer (SHOWING_KEEP).
        assertEquals(HomeStatus.SHOWING_RESULT, c.ui.value!!.view.status)
        assertEquals(HomeAction.I_MOVED_IT, c.ui.value!!.view.primary)
        // The recommendation is saved as it was made, with the parameters it was made with, before anything is done.
        val saved = c.ui.value!!.session.reconfig!!
        assertEquals("recommended", saved.status)
        assertEquals("balanced", saved.used.profile)
        assertTrue(saved.predictions.isNotEmpty())

        // I've moved the AP: the screen is told which recommendation to carry out.
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary())
        val moved = events.filterIsInstance<HomeModeController.Event.MovedIt>().single().reconfig
        assertEquals("ap-2", moved.apId)
        // The AP was moved in the layout (a new version), and a new dated measurement with the same spots as pending began.
        val a2Moved = house.node("a2", saved.toXM, saved.toYM)
        layout = ApLayout(listOf(layout.aps[0], layout.aps[1].copy(x = saved.toX, y = saved.toY)))
        val store = MeasurementStore(folder.newFolder(), now = { clock++ }, newId = { "m${ids++}" })
        val switch = store.startNew("floor-1", vm.measurementData(), name = "After moving Pasillo", nodes = emptyList())
        assertTrue(vm.replaceMeasurementData(switch.data))
        store.commit("floor-1")
        c.reconfigureStarted(switch.index.pending!!.fromId)
        assertEquals("moved", c.ui.value!!.session.reconfig!!.status)
        assertEquals("the node follows the AP in the layout", saved.toX, c.ui.value!!.session.nodes.first { it.id == "ap-2" }.x, 0.01f)
        assertEquals(HomeStatus.CHECK_RING, c.ui.value!!.view.status)

        // The same spots, one by one, with the AP now in its new place (the house after the move).
        var n = 0
        while (c.ui.value!!.view.primary == HomeAction.MEASURE_HERE && n++ < 60) press(c, vm, house, listOf(router, a2Moved))
        assertEquals(HomeAction.SEE_VALIDATION, c.ui.value!!.view.primary)
        assertEquals(HomeStatus.VALIDATION_READY, c.ui.value!!.view.status)
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary())
        val ask = events.filterIsInstance<HomeModeController.Event.ShowValidation>().single()
        assertEquals(switch.index.pending!!.fromId, ask.baselineId)

        // The user decides: it stays validated and a new reconfiguration can start again.
        c.validationDecided(SavedValidation(1L, "keep_new", "improved", 5.0, 12, 0, emptyList(), emptyList(), HomeModeController.DECISION_KEEP))
        assertEquals("validated", c.ui.value!!.session.reconfig!!.status)
        assertEquals(HomeModeController.DECISION_KEEP, c.ui.value!!.session.reconfig!!.validation!!.decision)
        assertTrue(c.enterReconfigure("Casa"))
    }

    @Test
    fun nothingIsSavedBeforeTheResultIsOpenedAndMoreMeasurementsKeepTheValidationPending() {
        val vm = viewModel()
        val c = controller(vm)
        assertTrue(c.enterReconfigure("Casa"))
        assertNull("nothing is saved until the user opens the result", c.ui.value!!.session.reconfig)
        // A validation that asks for more measurements is recorded but the move stays pending.
        c.setLimits(listOf(HomeSpot(0f, 0f), HomeSpot(px(24.0), 0f), HomeSpot(px(24.0), px(8.0)), HomeSpot(0f, px(8.0))))
        measureUntilResult(c, vm, listOf(router, a2))
        c.onPrimary()
        assertNotNull(c.ui.value!!.session.reconfig)
        c.reconfigureStarted("baseline")
        c.validationDecided(SavedValidation(1L, "more_measurements", "few_points", 0.0, 3, 0, emptyList(), emptyList(), HomeModeController.DECISION_MORE))
        assertEquals("moved", c.ui.value!!.session.reconfig!!.status)
    }

    // --- One inventory: Home works from the APs placed, not from a list of its own --------------------

    @Test
    fun homeStartsFromTheRoutersRadiosAndTheNodesAreTheApsPlaced() {
        val vm = viewModel()
        val c = controllerWith(vm, ssid = "Casa")
        c.enter("Casa")
        // The router is in the inventory with its radios and the network is known: there is no router to mark and no scan to make.
        assertEquals(HomeStep.MEASURE, c.ui.value!!.session.step)
        assertEquals(listOf("ap-1", "ap-2"), c.ui.value!!.session.nodes.map { it.id })
        assertTrue(c.ui.value!!.session.nodes.all { it.known })
        assertEquals("Casa", c.ui.value!!.session.ssid)
        // An AP moved in the layout moves in Home (same id, new place).
        layout = ApLayout(listOf(layout.aps[0], layout.aps[1].copy(x = px(9.0), y = px(2.0))))
        c.onState(vm.screenState.value)
        assertEquals(px(9.0), c.ui.value!!.session.nodes.first { it.id == "ap-2" }.x, 0.01f)
    }

    @Test
    fun theNewApOfHomeIsTheApOfTheInventoryAndItsRadiosGoBackToIt() {
        val vm = viewModel()
        val c = controllerWith(vm, ssid = "Casa")
        c.enter("Casa")
        c.setLimits(listOf(HomeSpot(0f, 0f), HomeSpot(px(24.0), 0f), HomeSpot(px(24.0), px(8.0)), HomeSpot(0f, px(8.0))))
        measureUntilResult(c, vm, listOf(router, a2))
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary()) // See result
        assertEquals(HomeModeController.Press.CHANGED_STEP, c.onPrimary()) // I placed it
        val placed = events.filterIsInstance<HomeModeController.Event.PlacedIt>().single()
        // The AP the user confirms in Place the APs is ap-3 (new, no radios yet): Home's node takes that very id.
        val a3 = house.node("a3", placed.x * scale.toFloat() * 1.0, placed.y * scale.toFloat() * 1.0)
        layout = ApLayout(layout.aps + ApMark("ap-3", "AP 3", placed.x, placed.y))
        val store = MeasurementStore(folder.newFolder(), now = { clock++ }, newId = { "m${ids++}" })
        val switch = store.startNew("floor-1", vm.measurementData(), name = "With the new AP", nodes = emptyList())
        assertTrue(vm.replaceMeasurementData(switch.data))
        store.commit("floor-1")
        c.checkStarted(switch.index.pending!!.fromId, placed.x, placed.y, "ap-3")
        assertEquals("ap-3", c.ui.value!!.session.nodes.last().id)
        assertFalse(c.ui.value!!.session.nodes.last().known)
        // Scanning at the new AP learns its radios: they are given back so the inventory has them too.
        press(c, vm, house, listOf(router, a2, a3))
        val learned = events.filterIsInstance<HomeModeController.Event.RadiosLearned>().last()
        assertEquals("ap-3", learned.nodeId)
        assertTrue(learned.bssids.all { it.startsWith("a3-") })
    }

    private fun controllerWith(vm: MainViewModel, ssid: String): HomeModeController {
        val c = HomeModeController(vm, HomeSessionStore(folder.newFolder()), scope, computeOn = Dispatchers.Unconfined,
            settingsParams = { EffectiveHomeParams.from(SurveyGuideSettings(), WifiOptimization(backhaulMinDbm = -80)) }, aps = { layout }, ssidHint = { ssid })
        scope.launch { vm.screenState.collect { c.onState(it) } }
        scope.launch { c.events.collect { events += it } }
        c.open("floor-1")
        return c
    }
}
