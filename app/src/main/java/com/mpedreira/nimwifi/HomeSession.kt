package com.mpedreira.nimwifi

import kotlin.math.hypot

/*
 * Home mode, the part between the screen and the planner (docs/home-mode.md): the session that
 * survives a restart, the steps and what each step allows, the translation between the app
 * (pixels, scans) and the planner (metres, readings), and what the screen should show now.
 *
 * Plain Kotlin, no Android types, tested on the JVM.
 */

/** Saved with the session: annotated so R8 keeps the names of its values and an old session still reads. */
@JsonModel
enum class HomeStep {
    /** Tap the main router, then scan there to learn its radios. */
    ROUTER,

    /** One ring at a time to measure. */
    MEASURE,

    /** The recommendation. */
    RESULT,

    /** The user says the new node is placed: tap where, scan there to learn its radios, then measure again. */
    NEW_NODE
}

/** A node the user marked on the plan, in floor-plan pixels. It is *known* once its radios were learned from a scan. */
@JsonModel
data class HomeNodeMark(val id: String, val x: Float, val y: Float, val bssids: List<String> = emptyList()) {
    val known: Boolean get() = bssids.isNotEmpty()
}

@JsonModel
data class HomeSpot(val x: Float, val y: Float)

@JsonModel
data class HomeSession(
    /** Home mode is on for this floor; the data is kept when the user goes to another mode. */
    val active: Boolean = true,
    /** The mesh's network: the one in the guide settings if it is set, else learned from the scan at the router. */
    val ssid: String = "",
    val step: HomeStep = HomeStep.ROUTER,
    val nodes: List<HomeNodeMark> = emptyList(),
    /** Spots the user dropped (*can't measure here*), in pixels: never suggested again. */
    val blocked: List<HomeSpot> = emptyList(),
    /** House limits, optional: polygon and parts to leave out, in pixels. Null = guess it from the readings. */
    val outline: List<HomeSpot>? = null,
    val holes: List<List<HomeSpot>> = emptyList(),
    /**
     * Set when the user placed a node and a new dated measurement was started: the measurement to
     * compare with. While [checking], the points to measure are the copies of the previous ones.
     */
    val baselineId: String? = null,
    val checking: Boolean = false,
    /** The last recommendation as it was shown, with the parameters it was made with (never recomputed later). */
    val savedRecommendation: SavedRecommendation? = null,
    /** What the user is doing in Home: placing a new AP (the default) or reconfiguring the ones they have. */
    val intent: HomeIntent = HomeIntent.NEW_AP,
    /** The last reconfiguration: what was recommended, the move, and how it turned out (never recomputed later). */
    val reconfig: SavedReconfig? = null,
    /** In Mixed mode: how the AP being planned will connect (`wired` or `wireless`), asked once; null until said. */
    val newApConnection: String? = null,
    /** The reconfigurations before the last one (carried out, whether validated or not), oldest first: the process can be repeated with another AP and nothing is lost. */
    val reconfigHistory: List<SavedReconfig> = emptyList()
)

/** Saved with the session: annotated so R8 keeps its names. */
@JsonModel
enum class HomeIntent { NEW_AP, RECONFIGURE }

@JsonModel
data class SavedBandOutcome(val band: String = "", val weightPct: Double = 0.0, val coveredBeforePct: Double = 0.0, val coveredAfterPct: Double = 0.0)

@JsonModel
data class SavedPredictedPoint(val x: Double = 0.0, val y: Double = 0.0, val band: String = "", val beforeDbm: Int = 0, val afterDbm: Int = 0)

@JsonModel
data class SavedValidation(
    val at: Long = 0, val conclusion: String = "", val why: String = "", val weightedGainPoints: Double = 0.0,
    val comparablePoints: Int = 0, val pairedByDistance: Int = 0,
    val bands: List<SavedValidationBand> = emptyList(), val predicted: List<SavedPredictedVsReal> = emptyList(),
    /** What the user decided after seeing it (keep, revert, or more measurements); empty until they do. */
    val decision: String = ""
)

@JsonModel
data class SavedValidationBand(val band: String = "", val weightPct: Double = 0.0, val points: Int = 0, val beforeCoveredPct: Double = 0.0, val afterCoveredPct: Double = 0.0, val meanDeltaDb: Double? = null)

@JsonModel
data class SavedPredictedVsReal(val band: String = "", val points: Int = 0, val meanErrorDb: Double = 0.0, val predictedCoveredPct: Double = 0.0, val realCoveredPct: Double = 0.0)

/**
 * A recommendation to move one AP, as it was made (with the parameters it was made with), and what came of it. Experimental:
 * [status] is `recommended` (nothing done yet), `moved` (the new layout is in force and the same spots are being measured
 * again) or `validated` (measured again and judged, see [validation]). The per-point [predictions] are what the estimate
 * said at the points measured then, to be set against what is measured at those same points after the move.
 */
@JsonModel
data class SavedReconfig(
    val at: Long = 0,
    val apId: String = "",
    val fromX: Float = 0f, val fromY: Float = 0f, val toX: Float = 0f, val toY: Float = 0f,
    val toXM: Double = 0.0, val toYM: Double = 0.0,
    val bands: List<SavedBandOutcome> = emptyList(),
    val regressions: List<String> = emptyList(),
    val confidence: String = "",
    val gainPoints: Double = 0.0,
    val linkDbm: Double? = null,
    val backhaul: String = "",
    val used: PlanningParams = PlanningParams(),
    val predictions: List<SavedPredictedPoint> = emptyList(),
    val status: String = "recommended",
    /** The measurement taken before the move (to compare with) and when the move took effect. */
    val baselineId: String? = null,
    val movedAt: Long? = null,
    val validation: SavedValidation? = null
)

/** One band of a saved recommendation. */
@JsonModel
data class SavedBand(
    val band: String = "", val coveredBeforePct: Double = 0.0, val coveredAfterPct: Double = 0.0, val rmseDb: Double = 0.0,
    val confidence: String = "", val weightPct: Double = 0.0
)

/** What the app recommended at a moment, and with which parameters: the history of a layer keeps it as it was. */
@JsonModel
data class SavedRecommendation(
    val at: Long = 0,
    val state: String = "",
    /** The best spot in plan pixels (and metres), null when nothing was recommended. */
    val x: Float? = null,
    val y: Float? = null,
    val xM: Double? = null,
    val yM: Double? = null,
    val linkDbm: Double? = null,
    val backhaul: String = "",
    val priorityBandMissing: String? = null,
    val used: PlanningParams = PlanningParams(),
    val bands: List<SavedBand> = emptyList(),
    val notHeard: List<String> = emptyList(),
    val notReady: List<String> = emptyList(),
    val unsupported: List<String> = emptyList()
)

/** Why a step refuses an action; the screen turns it into a sentence (or simply keeps the button disabled). */
enum class HomeRefusal { WRONG_STEP, NO_NETWORK, NO_ROUTER, ROUTER_NOT_SCANNED, NOTHING_TO_MEASURE, NOT_READY, NO_RADIOS }

sealed interface HomeMove {
    data class Done(val session: HomeSession) : HomeMove
    data class Refused(val reason: HomeRefusal) : HomeMove
}

/** The steps and what each allows. Every function returns the new session or the reason it is not allowed. */
object HomeFlow {
    const val NODE_PREFIX = "home-node-"
    const val RING_PREFIX = "home-ring-"
    const val RING_BATCH_PREFIX = "home-"

    fun isRing(pointId: String) = pointId.startsWith(RING_PREFIX)

    /** The batch of the rings the planner suggests: the only planned points home mode replaces on its own. */
    const val RINGS_BATCH = RING_BATCH_PREFIX + "rings"

    /**
     * A ring that is only a suggestion. A copy of a point made for a new measurement keeps the
     * point's id (so the two dates match) but is the user's, not a suggestion: telling them apart
     * by batch, never by name, is what keeps those copies from being swept away on a replan.
     */
    fun isSuggestedRing(p: PlannedPoint) = isRing(p.pointId) && p.batch == RINGS_BATCH

    fun isNodePoint(pointId: String) = pointId.startsWith(NODE_PREFIX)

    /**
     * The point a node is scanned at. It carries the node's position, so moving a node before its
     * radios are learned gives a new point (a scan keeps its point's first position: reusing the id
     * would measure at the old place).
     */
    fun nodePointId(node: HomeNodeMark) = "$NODE_PREFIX${node.id}-${Math.round(node.x)}-${Math.round(node.y)}"

    /**
     * A ring's id comes from where it is, so it is stable between replans and a new ring can never
     * reuse the id of a point already measured (the planner keeps new rings away from those).
     */
    fun ringId(at: HomeSpot) = "$RING_PREFIX${Math.round(at.x)}-${Math.round(at.y)}"

    /** Taps on the plan in the router step place (or move) the router, until its radios are learned. */
    fun markRouter(s: HomeSession, x: Float, y: Float): HomeMove {
        if (s.step != HomeStep.ROUTER) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        if (s.nodes.any { it.known }) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        return HomeMove.Done(s.copy(nodes = listOf(HomeNodeMark("router", x, y))))
    }

    /**
     * The scan at the router told the network and which of its radios are the router's: now the
     * measuring can start. [ssid] is the network chosen (or confirmed) from that scan.
     */
    fun routerLearned(s: HomeSession, ssid: String, bssids: List<String>): HomeMove {
        if (s.step != HomeStep.ROUTER) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        if (s.nodes.isEmpty()) return HomeMove.Refused(HomeRefusal.NO_ROUTER)
        if (ssid.isBlank()) return HomeMove.Refused(HomeRefusal.NO_NETWORK)
        if (bssids.isEmpty()) return HomeMove.Refused(HomeRefusal.NO_RADIOS)
        return HomeMove.Done(s.copy(ssid = ssid, step = HomeStep.MEASURE, nodes = s.nodes.map { if (it.id == "router") it.copy(bssids = bssids) else it }))
    }

    /** The user can correct which radios belong to a node (the proposal is only the strongest ones). */
    fun correctRadios(s: HomeSession, nodeId: String, bssids: List<String>): HomeMove {
        if (s.nodes.none { it.id == nodeId }) return HomeMove.Refused(HomeRefusal.NO_ROUTER)
        if (bssids.isEmpty()) return HomeMove.Refused(HomeRefusal.NO_RADIOS)
        return HomeMove.Done(s.copy(nodes = s.nodes.map { if (it.id == nodeId) it.copy(bssids = bssids) else it }))
    }

    /** The user drew the house's outline (and parts to leave out), or cleared them with null. */
    fun setLimits(s: HomeSession, outline: List<HomeSpot>?, holes: List<List<HomeSpot>>): HomeMove {
        if (outline != null && outline.size < 3) return HomeMove.Refused(HomeRefusal.NOT_READY)
        if (holes.any { it.size < 3 }) return HomeMove.Refused(HomeRefusal.NOT_READY)
        return HomeMove.Done(s.copy(outline = outline, holes = if (outline == null) emptyList() else holes))
    }

    /** *Can't measure here*: the spot is dropped for good and the rest is replanned. Only while measuring. */
    fun drop(s: HomeSession, x: Float, y: Float): HomeMove {
        if (s.step != HomeStep.MEASURE) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        return HomeMove.Done(s.copy(blocked = s.blocked + HomeSpot(x, y)))
    }

    /** The result can be opened once the planner has something to say. */
    fun showResult(s: HomeSession, ready: Boolean): HomeMove {
        if (s.step != HomeStep.MEASURE) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        if (!ready) return HomeMove.Refused(HomeRefusal.NOT_READY)
        return HomeMove.Done(s.copy(step = HomeStep.RESULT))
    }

    /** The recommendation as it is shown, ready to be saved with the session. */
    fun saved(rec: HomeRecommendation, at: Long, metersPerUnit: Double?): SavedRecommendation {
        val px = rec.best?.let { HomeBridge.toPixel(it, metersPerUnit) }
        return SavedRecommendation(
            at = at, state = if (!rec.needed) "notNeeded" else if (rec.best == null) "noGain" else "recommended",
            x = px?.x, y = px?.y, xM = rec.best?.x, yM = rec.best?.y, linkDbm = rec.linkDbm,
            backhaul = rec.backhaul.name.lowercase(), priorityBandMissing = rec.priorityBandMissing, used = rec.used,
            bands = rec.bands.map { SavedBand(it.band, it.coveredBeforePct, it.coveredAfterPct, it.rmseDb, it.confidence.name.lowercase(), it.weightPct) },
            notHeard = rec.notHeard, notReady = rec.notReady.map { it.band }, unsupported = rec.unsupported
        )
    }

    /** A recommendation to move one AP, as it was made, ready to be saved with the session. */
    fun savedReconfig(move: HomeReconfigure.Move, at: Long, metersPerUnit: Double?): SavedReconfig {
        val from = HomeBridge.toPixel(move.from, metersPerUnit)
        val to = HomeBridge.toPixel(move.best, metersPerUnit)
        return SavedReconfig(
            at = at, apId = move.apId, fromX = from.x, fromY = from.y, toX = to.x, toY = to.y, toXM = move.best.x, toYM = move.best.y,
            bands = move.bands.map { SavedBandOutcome(it.band, it.weightPct, it.coveredBeforePct, it.coveredAfterPct) },
            regressions = move.regressions.map { it.band }, confidence = move.confidence.name.lowercase(), gainPoints = move.gainPoints,
            linkDbm = move.linkDbm, backhaul = move.backhaul.name.lowercase(), used = move.used,
            predictions = move.predictions.map { SavedPredictedPoint(it.x, it.y, it.band, it.beforeDbm, it.afterDbm) }
        )
    }

    /**
     * *Reconfigure my access points*: the session works from the APs already placed (those whose radios are known), at
     * the network chosen. Nothing is asked again that the APs already tell.
     */
    fun startReconfigure(s: HomeSession, ssid: String, aps: ApLayout): HomeMove {
        if (ssid.isBlank()) return HomeMove.Refused(HomeRefusal.NO_NETWORK)
        val nodes = nodesOf(aps)
        if (aps.aps.isEmpty()) return HomeMove.Refused(HomeRefusal.NO_ROUTER)
        if (nodes.isEmpty()) return HomeMove.Refused(HomeRefusal.NO_RADIOS)
        return HomeMove.Done(s.copy(active = true, intent = HomeIntent.RECONFIGURE, ssid = ssid, step = HomeStep.MEASURE, nodes = nodes, blocked = emptyList(), checking = false))
    }

    /** The placed APs that can take part: the ones whose radios are known (the id and place are those of the AP). */
    fun nodesOf(aps: ApLayout): List<HomeNodeMark> = aps.aps.filter { it.bssids.isNotEmpty() }.map { HomeNodeMark(it.id, it.x, it.y, it.bssids) }

    /**
     * A new recommendation to move an AP is saved as the session's current one. The one it replaces is kept in the history
     * if it was carried out (moved or validated); one that was never carried out is simply replaced by the newer.
     */
    fun withReconfig(s: HomeSession, next: SavedReconfig): HomeSession {
        val old = s.reconfig ?: return s.copy(reconfig = next)
        val kept = if (old.status == "recommended") s.reconfigHistory else (s.reconfigHistory + old).takeLast(MAX_RECONFIG_HISTORY)
        return s.copy(reconfig = next, reconfigHistory = kept)
    }

    const val MAX_RECONFIG_HISTORY = 20

    fun backToMeasure(s: HomeSession): HomeMove =
        if (s.step == HomeStep.RESULT) HomeMove.Done(s.copy(step = HomeStep.MEASURE)) else HomeMove.Refused(HomeRefusal.WRONG_STEP)

    /** *I placed it*: the user taps where the new node went; its radios are learned by scanning there. */
    fun placeNode(s: HomeSession, x: Float, y: Float, nodeId: String? = null): HomeMove {
        if (s.step != HomeStep.RESULT && s.step != HomeStep.NEW_NODE) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        val keep = s.nodes.filter { it.known }
        // The node has the id of the AP placed on the floor (one inventory); without one (older flows) it is «node-N».
        return HomeMove.Done(s.copy(step = HomeStep.NEW_NODE, nodes = keep + HomeNodeMark(nodeId ?: "node-${keep.size}", x, y)))
    }

    /**
     * *I placed it*, once the new dated measurement exists: the node starts at [x],[y] (the
     * recommended spot, the user taps to correct it), and the next run measures the same points
     * again so the two measurements can be compared.
     */
    fun startCheck(s: HomeSession, baselineId: String, x: Float, y: Float, nodeId: String? = null): HomeMove {
        if (s.step != HomeStep.RESULT) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        return when (val placed = placeNode(s, x, y, nodeId)) {
            is HomeMove.Done -> HomeMove.Done(placed.session.copy(baselineId = baselineId, checking = true))
            is HomeMove.Refused -> placed
        }
    }

    /** The scan at the new node told its radios. The next run starts: measure again with two nodes in place. */
    fun newNodeLearned(s: HomeSession, bssids: List<String>): HomeMove {
        if (s.step != HomeStep.NEW_NODE) return HomeMove.Refused(HomeRefusal.WRONG_STEP)
        val pending = s.nodes.lastOrNull { !it.known } ?: return HomeMove.Refused(HomeRefusal.NO_ROUTER)
        if (bssids.isEmpty()) return HomeMove.Refused(HomeRefusal.NO_RADIOS)
        return HomeMove.Done(s.copy(step = HomeStep.MEASURE, blocked = emptyList(), nodes = s.nodes.map { if (it.id == pending.id) it.copy(bssids = bssids) else it }))
    }

    /** What the button of the step does, for the screen. */
    fun primary(s: HomeSession, hasActiveRing: Boolean, resultReady: Boolean): HomeAction = when (s.step) {
        HomeStep.ROUTER -> if (s.nodes.isEmpty()) HomeAction.NONE else HomeAction.SCAN_AT_NODE
        HomeStep.MEASURE -> when {
            // The result is offered as soon as it is ready; while the copies of the previous measurement are being
            // measured again the screen tells it not ready, so the same spots come first.
            resultReady -> HomeAction.SEE_RESULT
            hasActiveRing -> HomeAction.MEASURE_HERE
            else -> HomeAction.NONE
        }
        HomeStep.RESULT -> HomeAction.I_PLACED_IT
        HomeStep.NEW_NODE -> if (s.nodes.any { !it.known }) HomeAction.SCAN_AT_NODE else HomeAction.NONE
    }
}

enum class HomeAction { NONE, SCAN_AT_NODE, MEASURE_HERE, SEE_RESULT, I_PLACED_IT, I_MOVED_IT, SEE_VALIDATION }

/** Translation between the app (pixels, scans) and the planner (metres, readings). */
object HomeBridge {
    /** Metres per pixel in force: the floor's own, or the assumed one when the scale was skipped. */
    fun scale(metersPerUnit: Double?): Double = FloorScalePolicy.forExport(metersPerUnit)

    /** True when the scale was skipped: distances are approximate and the screen says so. */
    fun approximate(metersPerUnit: Double?): Boolean = !FloorScalePolicy.isConfirmed(metersPerUnit)

    /** The last valid scan of each physical point, as readings of the chosen network, in metres. */
    fun readings(scanPoints: List<ScanPoint>, ssid: String, metersPerUnit: Double?): List<HomeReading> {
        val k = scale(metersPerUnit)
        return scanPoints.filter(SsidCoverage::isValidScan)
            .groupBy { it.pointId ?: "${it.x.toInt()},${it.y.toInt()}" }
            .values.map { scans -> scans.maxBy { it.timestamp } }
            .map { p ->
                HomeReading(p.x * k, p.y * k, p.wifiNetworks.filter { it.ssid == ssid }.mapNotNull { n ->
                    WifiBands.of(n.frequency)?.let { HomeSignal(n.bssid.lowercase(), it, n.level) }
                })
            }
    }

    fun nodes(marks: List<HomeNodeMark>, metersPerUnit: Double?): List<HomeNode> {
        val k = scale(metersPerUnit)
        return marks.filter { it.known }.map { HomeNode(it.id, it.x * k, it.y * k, it.bssids.map(String::lowercase).toSet()) }
    }

    fun floor(map: MapInfo, metersPerUnit: Double?, session: HomeSession): HomeFloor {
        val k = scale(metersPerUnit)
        fun poly(p: List<HomeSpot>) = p.map { HomePoint(it.x * k, it.y * k) }
        return HomeFloor(map.width * k, map.height * k, session.outline?.let(::poly), session.holes.map(::poly))
    }

    fun blocked(session: HomeSession, metersPerUnit: Double?): List<HomePoint> {
        val k = scale(metersPerUnit)
        return session.blocked.map { HomePoint(it.x * k, it.y * k) }
    }

    fun toPixel(p: HomePoint, metersPerUnit: Double?): HomeSpot {
        val k = scale(metersPerUnit)
        return HomeSpot((p.x / k).toFloat(), (p.y / k).toFloat())
    }

    /** A network heard at a spot: what the user picks from when the app does not know the mesh's name yet. */
    data class NetworkChoice(val ssid: String, val bands: List<String>, val strongestDbm: Int)

    /**
     * The networks heard in a scan at the router, most likely the mesh first: one that spans several
     * bands (a mesh shares its name across them) and is the strongest there.
     */
    fun networkChoices(scan: ScanPoint): List<NetworkChoice> =
        scan.wifiNetworks.filter { it.ssid.isNotBlank() }.groupBy { it.ssid }
            .map { (ssid, nets) -> NetworkChoice(ssid, nets.mapNotNull { WifiBands.of(it.frequency) }.distinct().sorted(), nets.maxOf { it.level }) }
            .sortedWith(compareByDescending<NetworkChoice> { it.bands.size }.thenByDescending { it.strongestDbm }.thenBy { it.ssid })

    /** The radios of a node, learned from a scan taken at it: the strongest of the network in each band. */
    fun radiosAt(scan: ScanPoint, ssid: String): List<String> =
        scan.wifiNetworks.filter { it.ssid == ssid }
            .mapNotNull { n -> WifiBands.of(n.frequency)?.let { it to n } }
            .groupBy({ it.first }, { it.second })
            .map { (_, networks) -> networks.maxBy { it.level }.bssid.lowercase() }
            .sorted()
}

/** What the screen should show right now. */
data class HomeView(
    val step: HomeStep,
    val primary: HomeAction,
    val status: HomeStatus,
    /** Rings still to measure, in the order to walk, in pixels. */
    val rings: List<PlannedPoint>,
    val activeRing: PlannedPoint?,
    val measured: Int,
    val target: Int,
    val advice: HomeAdvice?,
    /** The scale was skipped: show that distances are approximate. */
    val approximate: Boolean,
    /** What was taken to be the house (cell centres in pixels) and the side of a cell, for the result screen. */
    val area: List<HomeSpot> = emptyList(),
    val areaCellPx: Float = 0f,
    /** In *Reconfigure*: what the engine says (move one AP, keep, or needs data); null when placing a new AP. */
    val reconfig: HomeReconfigure.Advice? = null
)

enum class HomeStatus { NEED_NETWORK, MARK_ROUTER, SCAN_ROUTER, GO_TO_RING, NEED_MORE_SPOTS, RESULT_READY, SHOWING_RESULT, SHOWING_KEEP, MARK_NEW_NODE, SCAN_NEW_NODE, CHECK_RING, VALIDATION_READY }

object HomeCoach {
    /**
     * Everything the screen needs from the current data. Suggestions are recomputed from the
     * readings every time, so the rings always follow what has been measured and dropped.
     */
    fun view(
        session: HomeSession,
        scanPoints: List<ScanPoint>,
        map: MapInfo,
        metersPerUnit: Double?,
        params: HomeParams = HomeParams(),
        /** The floor's planned points: after a node was placed, the copies of the previous measurement's points are the rings. */
        plannedPoints: List<PlannedPoint> = emptyList(),
        /** What *Reconfigure* needs to know about each AP (fixed, wired, the root); ignored when placing a new AP. */
        reconfigure: ReconfigContext = ReconfigContext()
    ): HomeView {
        val approximate = HomeBridge.approximate(metersPerUnit)
        fun result(step: HomeStep, status: HomeStatus, advice: HomeAdvice? = null, rings: List<PlannedPoint> = emptyList(), measured: Int = 0, ready: Boolean = false) =
            HomeView(step, HomeFlow.primary(session, rings.isNotEmpty(), ready), status, rings, rings.firstOrNull(), measured, params.targetReadings, advice, approximate)

        val known = session.nodes.filter { it.known }
        when {
            session.step == HomeStep.ROUTER && session.nodes.isEmpty() -> return result(HomeStep.ROUTER, HomeStatus.MARK_ROUTER)
            session.step == HomeStep.ROUTER -> return result(HomeStep.ROUTER, HomeStatus.SCAN_ROUTER)
            session.step == HomeStep.NEW_NODE && session.nodes.all { it.known } -> return result(HomeStep.NEW_NODE, HomeStatus.MARK_NEW_NODE)
            session.step == HomeStep.NEW_NODE -> return result(HomeStep.NEW_NODE, HomeStatus.SCAN_NEW_NODE)
        }
        if (session.ssid.isBlank()) return result(session.step, HomeStatus.NEED_NETWORK)
        val readings = HomeBridge.readings(scanPoints.filterNot { it.pointId?.let(HomeFlow::isNodePoint) == true }, session.ssid, metersPerUnit)
        val input = HomeInput(
            HomeBridge.floor(map, metersPerUnit, session), HomeBridge.nodes(known, metersPerUnit), readings, params,
            HomeBridge.blocked(session, metersPerUnit)
        )
        val advice = HomePlanner.advise(input)
        val ready = advice is HomeRecommendation
        val reconfiguring = session.intent == HomeIntent.RECONFIGURE
        val reconfig = if (reconfiguring) HomeReconfigure.recommend(HomeReconfigure.Input(input, reconfigure.fixedIds, reconfigure.wiredIds, reconfigure.rootId)) else null
        if (session.step == HomeStep.RESULT) {
            val shown = result(HomeStep.RESULT, if (reconfig is HomeReconfigure.Keep) HomeStatus.SHOWING_KEEP else HomeStatus.SHOWING_RESULT, advice, measured = readings.size, ready = true)
            val k = HomeBridge.scale(metersPerUnit)
            val withArea = shown.copy(
                area = HomePlanner.assumedArea(input).map { HomeBridge.toPixel(it, metersPerUnit) },
                areaCellPx = (HomePlanner.effectiveCell(input.floor, params) / k).toFloat()
            )
            // Reconfiguring: the button is «I've moved the AP» when there is a move to make, and nothing when the answer is to keep.
            return if (reconfiguring) withArea.copy(reconfig = reconfig, primary = if (reconfig is HomeReconfigure.Move) HomeAction.I_MOVED_IT else HomeAction.NONE) else withArea
        }

        // A later measurement of the plan: its points to measure are the copies of the previous one (same
        // spots, the user's moves included), nearest first from where the last reading was. When none is left
        // the usual recommendation goes on from the readings.
        val measuredIds = scanPoints.mapNotNull { it.pointId }.toSet()
        val pending = plannedPoints.filter { it.batch?.startsWith(CHECK_BATCH_PREFIX) == true && it.pointId !in measuredIds && !HomeFlow.isNodePoint(it.pointId) }
        if (pending.isNotEmpty()) {
            val from = scanPoints.maxByOrNull { it.timestamp }?.let { HomeSpot(it.x, it.y) } ?: known.firstOrNull()?.let { HomeSpot(it.x, it.y) }
            val ordered = walk(pending, from)
            return HomeView(HomeStep.MEASURE, HomeFlow.primary(session, true, false), HomeStatus.CHECK_RING, ordered, ordered.firstOrNull(), readings.size, ordered.size + readings.size, advice, approximate)
        }
        // The AP was moved and the same spots are done: time to judge it (once, until the user decides).
        val moved = session.reconfig
        if (reconfiguring && moved != null && moved.status == "moved" && moved.baselineId != null) {
            return HomeView(HomeStep.MEASURE, HomeAction.SEE_VALIDATION, HomeStatus.VALIDATION_READY, emptyList(), null, readings.size, readings.size, advice, approximate)
        }
        val spots = if (advice is NeedMoreReadings) advice.suggestions else emptyList()
        val rings = spots.map { s ->
            val at = HomeBridge.toPixel(HomePoint(s.x, s.y), metersPerUnit)
            PlannedPoint(HomeFlow.ringId(at), "", at.x, at.y, batch = HomeFlow.RINGS_BATCH)
        }
        val status = when {
            ready -> HomeStatus.RESULT_READY
            rings.isNotEmpty() -> HomeStatus.GO_TO_RING
            else -> HomeStatus.NEED_MORE_SPOTS
        }
        val view = result(HomeStep.MEASURE, status, advice, rings, readings.size, ready)
        return if (reconfiguring) view.copy(reconfig = reconfig) else view
    }

    const val CHECK_BATCH_PREFIX = "measurement-"

    /** The planner's input for a session at this moment (the same one [view] builds); null until the network is known. */
    fun homeInput(session: HomeSession, scanPoints: List<ScanPoint>, map: MapInfo, metersPerUnit: Double?, params: HomeParams): HomeInput? {
        if (session.ssid.isBlank()) return null
        val readings = HomeBridge.readings(scanPoints.filterNot { it.pointId?.let(HomeFlow::isNodePoint) == true }, session.ssid, metersPerUnit)
        return HomeInput(HomeBridge.floor(map, metersPerUnit, session), HomeBridge.nodes(session.nodes.filter { it.known }, metersPerUnit), readings, params, HomeBridge.blocked(session, metersPerUnit))
    }

    /** What *Reconfigure* needs to know about each AP, beyond the nodes: which are fixed, which are wired, and the root. */
    class ReconfigContext(val fixedIds: Set<String> = emptySet(), val wiredIds: Set<String> = emptySet(), val rootId: String? = null)

    private fun walk(points: List<PlannedPoint>, from: HomeSpot?): List<PlannedPoint> {
        val left = points.toMutableList()
        val out = mutableListOf<PlannedPoint>()
        var here = from
        while (left.isNotEmpty()) {
            val next = if (here == null) left.first() else left.minBy { hypot((it.x - here!!.x).toDouble(), (it.y - here!!.y).toDouble()) }
            left.remove(next)
            out += next
            here = HomeSpot(next.x, next.y)
        }
        return out
    }

    /** Distance between two spots in pixels; used to keep a ring that the user moved a little where they put it. */
    fun distance(a: HomeSpot, b: HomeSpot) = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
}
