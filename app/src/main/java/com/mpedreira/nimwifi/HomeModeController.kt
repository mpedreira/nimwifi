package com.mpedreira.nimwifi

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home mode on top of the survey: keeps the session of a floor, recomputes what the screen shows
 * whenever the data changes, and turns the user's actions (a tap on the plan, the main button) into
 * the steps of [HomeFlow], reusing the survey's own *Measure here* for every scan.
 *
 * No Android types: the screen only reads [ui] and [events] and forwards taps and button presses.
 */
class HomeModeController(
    private val viewModel: MainViewModel,
    private val store: HomeSessionStore,
    private val scope: CoroutineScope,
    private val computeOn: CoroutineDispatcher = Dispatchers.Default,
    /** What Home plans with, read every time: the settings can change while the screen is open. */
    private val settingsParams: () -> HomeParams = { HomeParams() },
    /** Where the router was placed with *Place the APs* (plan pixels), or null: Home no longer places anything itself. */
    private val routerSpot: () -> HomeSpot? = { null },
    /** The APs placed on the floor (the layout in force): *Reconfigure* works from them. */
    private val aps: () -> ApLayout = { ApLayout() },
    /** The network chosen in the settings, if any: with the router's radios known it is all Home needs to start. */
    private val ssidHint: () -> String = { "" }
) {
    data class Ui(val session: HomeSession, val view: HomeView)

    sealed interface Event {
        /** The mesh's name is not known: the user picks it from what the router's scan heard. */
        data class ChooseNetwork(val choices: List<HomeBridge.NetworkChoice>) : Event

        /** A scan at a node heard none of the network's radios: nothing is learned, the user scans again. */
        data object NoRadios : Event

        /** An action was not allowed at this step. */
        data class Refused(val reason: HomeRefusal) : Event

        /**
         * *I placed it*: the screen starts a new dated measurement (copying the points) and then calls
         * [checkStarted]. [x],[y] is the recommended spot, in plan pixels, where the node starts.
         */
        data class PlacedIt(val x: Float, val y: Float, val nodes: List<HomeNodeMark>) : Event

        /** *I've moved the AP*: the recommendation to carry out (the screen opens the placement with the AP already moved). */
        data class MovedIt(val reconfig: SavedReconfig) : Event

        /** In Mixed mode, the AP the app would move has no connection said: wired or wireless changes what it may do. */
        data class AskApConnection(val apId: String) : Event

        /** The same spots were measured again: judge the move (the screen loads both measurements and shows the verdict). */
        data class ShowValidation(val baselineId: String, val reconfig: SavedReconfig) : Event

        /** Reconfigure cannot start: there is no network chosen, no AP placed, or none has its radios yet. */
        data class ReconfigureNeeds(val reason: HomeRefusal) : Event

        /** The radios of a node were learned by scanning at it: they belong to that AP of the floor's inventory. */
        data class RadiosLearned(val nodeId: String, val bssids: List<String>) : Event

        /** A node's radios were learned: the layout of the measurement in force is now this one. */
        data class LayoutChanged(val nodes: List<HomeNodeMark>) : Event

    }

    enum class Tap { PLACE_APS, USE_THE_BUTTON, IGNORED }

    /** What pressing the main button needs from the screen. */
    enum class Press { SCAN_STARTED, CHANGED_STEP, NOTHING }

    private val _ui = MutableStateFlow<Ui?>(null)
    val ui: StateFlow<Ui?> = _ui.asStateFlow()
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private var floorId: String? = null

    /** Where the user dragged the recommended spot to (plan pixels); *I placed it* starts the node there. Cleared on every new recommendation. */
    var recommendedSpot: HomeSpot? = null
    private var session: HomeSession? = null
    private var job: Job? = null
    private var lastKey: Key? = null
    private var askedNetworkFor: String? = null

    private data class Key(val scans: List<ScanPoint>, val session: HomeSession?, val map: MapInfo?, val scale: Double?, val planned: List<PlannedPoint>, val params: HomeParams, val aps: ApLayout)

    /** What Home plans with: the settings, and in Mixed mode what the user said about how the new AP will connect. */
    private fun params(): HomeParams {
        val p = settingsParams()
        val said = session?.newApConnection
        return if (p.connection == ConnectionMode.MIXED && said != null) p.copy(newNodeWired = said == ApMark.WIRED, connectionChosen = true) else p
    }

    /** In Mixed mode: the new AP will be wired or wireless (asked once, then the plan is recomputed with it). */
    fun setNewApConnection(wired: Boolean) {
        val s = session ?: return
        session = s.copy(newApConnection = if (wired) ApMark.WIRED else ApMark.WIRELESS)
        persist()
        lastKey = null
        onState(viewModel.screenState.value)
    }

    val active: Boolean get() = session?.active == true

    companion object {
        const val DECISION_KEEP = "keep"
        const val DECISION_REVERT = "revert"
        const val DECISION_MORE = "more"
    }

    /** A floor was opened: pick up its session, if home mode was on. */
    fun open(floorId: String) {
        this.floorId = floorId
        session = store.load(floorId)
        lastKey = null
        askedNetworkFor = null
        job?.cancel()
        if (active) onState(viewModel.screenState.value) else _ui.value = null
    }

    /** Turns home mode on for the floor; [ssidHint] is the network already chosen in the settings, if any. */
    fun enter(ssidHint: String = "") {
        val current = session
        session = (current ?: HomeSession(ssid = ssidHint)).copy(active = true).let { if (it.ssid.isBlank()) it.copy(ssid = ssidHint) else it }
        persist()
        lastKey = null
        onState(viewModel.screenState.value)
    }

    /** Back to another mode: the session is kept, the rings and the screen are cleared. */
    fun leave() {
        session = session?.copy(active = false)
        persist()
        job?.cancel()
        viewModel.replaceHomeRings(emptyList())
        _ui.value = null
    }

    /** Called with every new screen state; recomputes only when something this mode reads has changed. */
    fun onState(state: SurveyScreenState) {
        if (!active) return
        if (followRouter()) return
        if (syncNodesFromLayout()) return
        if (learn(state)) return
        val key = Key(state.scanPoints, session, state.mapInfo, state.metersPerUnit, state.plannedPoints.filter { it.batch?.startsWith(HomeCoach.CHECK_BATCH_PREFIX) == true }, params(), aps())
        val last = lastKey
        if (last != null && (last.scans === key.scans || last.scans == key.scans) && last.session == key.session && last.map == key.map && last.scale == key.scale && last.planned == key.planned && last.params == key.params && last.aps == key.aps) return
        lastKey = key
        recompute(state)
    }

    // --- What the user does ----------------------------------------------------------------------

    /** A tap on the plan, in floor-plan pixels. Only the router and new-node steps use it. */
    fun onTap(x: Float, y: Float): Tap {
        val s = session?.takeIf { it.active } ?: return Tap.IGNORED
        return when (s.step) {
            // The APs are placed in *Place the APs*, not here: a tap only says so.
            HomeStep.ROUTER, HomeStep.NEW_NODE -> Tap.PLACE_APS
            // Measuring is only done with the button: a stray tap never measures.
            HomeStep.MEASURE, HomeStep.RESULT -> Tap.USE_THE_BUTTON
        }
    }

    fun onPrimary(): Press {
        val s = session?.takeIf { it.active } ?: return Press.NOTHING
        val ui = _ui.value ?: return Press.NOTHING
        return when (ui.view.primary) {
            HomeAction.NONE -> Press.NOTHING
            HomeAction.SCAN_AT_NODE -> {
                val node = s.nodes.firstOrNull { !it.known } ?: return Press.NOTHING
                val pointId = HomeFlow.nodePointId(node)
                viewModel.setHomeNodePoint(pointId, node.x, node.y)
                if (viewModel.requestMeasureAtPoint(pointId, PointMeasure.COVERAGE)) Press.SCAN_STARTED else Press.NOTHING
            }
            HomeAction.MEASURE_HERE -> {
                val ring = ui.view.activeRing ?: return Press.NOTHING
                if (viewModel.requestMeasureAtPoint(ring.pointId, PointMeasure.COVERAGE)) Press.SCAN_STARTED else Press.NOTHING
            }
            HomeAction.SEE_RESULT -> {
                // Mixed mode: a wired AP needs Ethernet where it goes, a wireless one needs a link. Ask once, before deciding, if it is not said.
                val candidate = ui.view.reconfig as? HomeReconfigure.Move
                if (s.intent == HomeIntent.RECONFIGURE && candidate != null && settingsParams().connection == ConnectionMode.MIXED &&
                    aps().aps.firstOrNull { it.id == candidate.apId }?.connection == null
                ) {
                    _events.tryEmit(Event.AskApConnection(candidate.apId))
                    return Press.NOTHING
                }
                // The recommendation is saved as it was made, with the parameters it was made with.
                val rec = ui.view.advice as? HomeRecommendation
                val move = HomeFlow.showResult(s, ready = true)
                val mpu = viewModel.screenState.value.metersPerUnit
                val now = System.currentTimeMillis()
                val saved = if (move is HomeMove.Done && move.session.intent == HomeIntent.RECONFIGURE) {
                    // Reconfiguring: the move recommended is saved as shown, with the parameters it was made with.
                    val m = ui.view.reconfig as? HomeReconfigure.Move
                    HomeMove.Done(if (m != null) HomeFlow.withReconfig(move.session, HomeFlow.savedReconfig(m, now, mpu)) else move.session)
                } else if (move is HomeMove.Done && rec != null) {
                    HomeMove.Done(move.session.copy(savedRecommendation = HomeFlow.saved(rec, now, mpu)))
                } else move
                if (apply(saved) != null) Press.CHANGED_STEP else Press.NOTHING
            }
            HomeAction.I_MOVED_IT -> {
                val saved = s.reconfig?.takeIf { it.status == "recommended" } ?: return Press.NOTHING
                _events.tryEmit(Event.MovedIt(saved))
                Press.CHANGED_STEP
            }
            HomeAction.SEE_VALIDATION -> {
                val r = s.reconfig ?: return Press.NOTHING
                val baseline = r.baselineId ?: return Press.NOTHING
                _events.tryEmit(Event.ShowValidation(baseline, r))
                Press.CHANGED_STEP
            }
            HomeAction.I_PLACED_IT -> {
                // The new node starts where the recommendation says; the user taps to correct it before scanning.
                val best = (ui.view.advice as? HomeRecommendation)?.best
                val map = viewModel.screenState.value
                val at = recommendedSpot ?: best?.let { HomeBridge.toPixel(it, map.metersPerUnit) } ?: HomeSpot(s.nodes.first().x, s.nodes.first().y)
                _events.tryEmit(Event.PlacedIt(at.x, at.y, s.nodes.filter { it.known }))
                Press.CHANGED_STEP
            }
        }
    }

    /** *Can't measure here*: drops the active ring for good; the others are replanned. */
    fun dropActiveRing(): Boolean {
        val s = session ?: return false
        val ring = _ui.value?.view?.activeRing ?: return false
        return apply(HomeFlow.drop(s, ring.x, ring.y)) != null
    }

    /** *Reconfigure my access points*: works from the APs already placed and the network chosen. */
    fun enterReconfigure(ssid: String): Boolean {
        val current = session ?: HomeSession(ssid = ssid)
        return when (val move = HomeFlow.startReconfigure(current, ssid, aps())) {
            is HomeMove.Done -> {
                session = move.session
                persist()
                lastKey = null
                onState(viewModel.screenState.value)
                true
            }
            is HomeMove.Refused -> {
                _events.tryEmit(Event.ReconfigureNeeds(move.reason))
                false
            }
        }
    }

    /** Back to placing a new AP (the session and the readings are kept). */
    fun placeNewAp() {
        val s = session ?: return
        session = s.copy(intent = HomeIntent.NEW_AP)
        persist()
        lastKey = null
        onState(viewModel.screenState.value)
    }

    /** The move was carried out (the new layout is in force) and the same spots are about to be measured again. */
    fun reconfigureStarted(baselineId: String) {
        val s = session ?: return
        val r = s.reconfig ?: return
        session = s.copy(step = HomeStep.MEASURE, checking = true, baselineId = baselineId, reconfig = r.copy(status = "moved", baselineId = baselineId, movedAt = System.currentTimeMillis()))
        persist()
        lastKey = null
        onState(viewModel.screenState.value)
    }

    /** The user saw the verdict and decided: keep, revert, or keep measuring (then it stays pending). */
    fun validationDecided(result: SavedValidation) {
        val s = session ?: return
        val r = s.reconfig ?: return
        val finished = result.decision == DECISION_KEEP || result.decision == DECISION_REVERT
        session = s.copy(reconfig = r.copy(status = if (finished) "validated" else "moved", validation = result), checking = !finished && s.checking)
        persist()
        lastKey = null
        onState(viewModel.screenState.value)
    }

    /** How the current distribution stands (measured points and, marked as estimated, the model); null until there are readings enough. */
    fun diagnose(): HomeReconfigure.Diagnostics? {
        val s = session ?: return null
        val state = viewModel.screenState.value
        val map = state.mapInfo ?: return null
        val ctx = reconfigContext()
        val input = HomeCoach.homeInput(s, state.scanPoints, map, state.metersPerUnit, params()) ?: return null
        return HomeReconfigure.diagnose(HomeReconfigure.Input(input, ctx.fixedIds, ctx.wiredIds, ctx.rootId))
    }

    /** What *Reconfigure* needs to know about each AP, from the layout in force. */
    private fun reconfigContext(): HomeCoach.ReconfigContext {
        val layout = aps()
        return HomeCoach.ReconfigContext(
            fixedIds = layout.aps.filter { it.isFixed }.map { it.id }.toSet(),
            wiredIds = layout.aps.filter { it.connection == ApMark.WIRED }.map { it.id }.toSet(),
            rootId = layout.routerAp?.id
        )
    }

    /**
     * One inventory: while measuring or looking at a result, the nodes **are** the APs placed on the floor (those whose radios are
     * known), with their ids and places. A move in the layout, a new AP or a radio set by hand reaches Home without anything being
     * marked twice. True when they changed.
     */
    private fun syncNodesFromLayout(): Boolean {
        val s = session?.takeIf { it.active && it.ssid.isNotBlank() && (it.step == HomeStep.MEASURE || it.step == HomeStep.RESULT) } ?: return false
        val wanted = HomeFlow.nodesOf(aps())
        // Only once the router is in the inventory with its radios: until then Home's own nodes (learned by scanning) are not dropped.
        if (aps().routerAp?.bssids.isNullOrEmpty() || wanted.isEmpty() || wanted == s.nodes) return false
        return apply(HomeMove.Done(s.copy(nodes = wanted))) != null
    }

    /** The settings changed: what was derived from the old ones is dropped and recomputed from the same readings. */
    fun paramsChanged() {
        if (!active) return
        job?.cancel()
        lastKey = null
        onState(viewModel.screenState.value)
    }

    /** The new dated measurement exists: the node starts at ([x],[y]) and the same points are measured again. */
    fun checkStarted(baselineId: String, x: Float, y: Float, nodeId: String? = null) {
        val s = session ?: return
        apply(HomeFlow.startCheck(s, baselineId, x, y, nodeId))?.let { placeNode(it, null) }
    }

    /** Saves the house's limits (null clears them). Optional: without them the house is guessed from the readings. */
    fun setLimits(outline: List<HomeSpot>?, holes: List<List<HomeSpot>> = emptyList()): Boolean {
        val s = session ?: return false
        return apply(HomeFlow.setLimits(s, outline, holes)) != null
    }

    fun limits(): Pair<List<HomeSpot>?, List<List<HomeSpot>>> = (session?.outline) to (session?.holes ?: emptyList())

    fun backToMeasure(): Boolean = session?.let { apply(HomeFlow.backToMeasure(it)) } != null

    /** The user chose the mesh's network from the router's scan. */
    fun networkChosen(ssid: String) {
        val s = session ?: return
        session = s.copy(ssid = ssid)
        persist()
        askedNetworkFor = null
        lastKey = null
        onState(viewModel.screenState.value)
    }

    /**
     * Until the router's radios are learned, the router is the one placed with *Place the APs*: if it
     * is there, or moved, the session follows it. Returns true when the session changed.
     */
    private fun followRouter(): Boolean {
        val s = session?.takeIf { it.active && it.step == HomeStep.ROUTER && it.nodes.none { n -> n.known } } ?: return false
        // The router already has its radios (proposed after a reading, or set by hand) and the network is known: nothing to scan.
        val router = aps().routerAp
        val ssid = s.ssid.ifBlank { ssidHint().trim() }
        val nodes = HomeFlow.nodesOf(aps())
        if (router != null && router.bssids.isNotEmpty() && ssid.isNotBlank() && nodes.isNotEmpty()) {
            return apply(HomeMove.Done(s.copy(ssid = ssid, step = HomeStep.MEASURE, nodes = nodes))) != null
        }
        val spot = routerSpot() ?: return false
        val current = s.nodes.firstOrNull()
        if (current != null && current.x == spot.x && current.y == spot.y) return false
        val moved = apply(HomeFlow.markRouter(s, spot.x, spot.y)) ?: return false
        placeNode(moved, "router")
        return true
    }

    // --- Internals --------------------------------------------------------------------------------

    private fun placeNode(s: HomeSession, id: String?) {
        val node = (if (id != null) s.nodes.firstOrNull { it.id == id } else s.nodes.lastOrNull { !it.known }) ?: return
        viewModel.setHomeNodePoint(HomeFlow.nodePointId(node), node.x, node.y)
    }

    /** Applies a move; a refusal is told to the screen and nothing changes. */
    private fun apply(move: HomeMove): HomeSession? = when (move) {
        is HomeMove.Done -> {
            session = move.session
            persist()
            lastKey = null
            onState(viewModel.screenState.value)
            move.session
        }
        is HomeMove.Refused -> {
            _events.tryEmit(Event.Refused(move.reason))
            null
        }
    }

    /**
     * After a scan at the router (or the new node) the radios of the node are learned from it. The
     * router's scan also tells the network when it is not known yet. Returns true if the session
     * changed (the caller then has nothing more to do: [apply] already recomputed).
     */
    private fun learn(state: SurveyScreenState): Boolean {
        val s = session?.takeIf { it.active } ?: return false
        val node = when (s.step) {
            HomeStep.ROUTER -> s.nodes.firstOrNull { !it.known }
            HomeStep.NEW_NODE -> s.nodes.lastOrNull { !it.known }
            else -> null
        } ?: return false
        val scan = state.scanPoints.lastOrNull { it.pointId == HomeFlow.nodePointId(node) && SsidCoverage.isValidScan(it) } ?: return false
        if (s.step == HomeStep.ROUTER && (s.ssid.isBlank() || scan.wifiNetworks.none { it.ssid == s.ssid })) {
            // Not known (or not heard here): the user picks it from what this scan heard, once per scan.
            if (askedNetworkFor != scan.scanId) {
                askedNetworkFor = scan.scanId
                val choices = HomeBridge.networkChoices(scan)
                if (choices.isEmpty()) _events.tryEmit(Event.NoRadios) else _events.tryEmit(Event.ChooseNetwork(choices))
            }
            return false
        }
        val radios = HomeBridge.radiosAt(scan, s.ssid)
        if (radios.isEmpty()) {
            if (askedNetworkFor != scan.scanId) {
                askedNetworkFor = scan.scanId
                _events.tryEmit(Event.NoRadios)
            }
            return false
        }
        val move = if (s.step == HomeStep.ROUTER) HomeFlow.routerLearned(s, s.ssid, radios) else HomeFlow.newNodeLearned(s, radios)
        val learned = apply(move)
        learned?.let {
            // The radios learned belong to that AP of the floor's inventory: they go there too, not only to Home's own list.
            it.nodes.firstOrNull { n -> n.id == node.id }?.let { n -> _events.tryEmit(Event.RadiosLearned(n.id, n.bssids)) }
            _events.tryEmit(Event.LayoutChanged(it.nodes.filter { n -> n.known }))
        }
        return learned != null
    }

    private fun recompute(state: SurveyScreenState) {
        val s = session ?: return
        val map = state.mapInfo ?: return
        job?.cancel()
        val p = params()
        job = scope.launch {
            val view = withContext(computeOn) { HomeCoach.view(s, state.scanPoints, map, state.metersPerUnit, p, state.plannedPoints, reconfigContext()) }
            // Something changed while computing (the data, or the settings): a newer pass owns the screen.
            if (session != s || params() != p) return@launch
            // Only the suggested rings go on the plan: the copies of the previous measurement are already there.
            viewModel.replaceHomeRings(if (s.step == HomeStep.MEASURE) view.rings.filter(HomeFlow::isSuggestedRing) else emptyList())
            _ui.value = Ui(s, view)
        }
    }

    private fun persist() {
        val id = floorId ?: return
        session?.let { store.save(id, it) }
    }
}
