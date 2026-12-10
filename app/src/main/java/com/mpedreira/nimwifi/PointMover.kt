package com.mpedreira.nimwifi

import kotlin.math.hypot

/** One move of a point, kept for Undo (not saved: like the other actions, Undo covers this session). */
data class PointMove(val pointId: String, val fromX: Float, val fromY: Float, val toX: Float, val toY: Float)

/**
 * Moving a measured point to another place of the floor plan (a point put in the wrong place).
 * Android-free. The point keeps its [ScanPoint.pointId]; every local scan, planned position and
 * run position of it moves together, so its history stays one physical point. Nothing that came
 * from an ESX moves: the original archive is never changed.
 */
object PointMover {
    enum class Block {
        /** A scan, a run or another operation is in progress. */
        BUSY,
        /** Only Stop-and-Go points are moved. */
        NOT_STOP_AND_GO,
        /** The point, or one of its scans, comes from an imported ESX. */
        IMPORTED,
        UNKNOWN_POINT
    }

    sealed interface Outcome {
        data class Moved(val state: SurveyScreenState, val move: PointMove, val label: String) : Outcome
        /** Dropped on its own place. */
        data object Unchanged : Outcome
        data class Blocked(val reason: Block) : Outcome
        /** Dropped too close to another point: two taps could no longer tell them apart. */
        data class TooClose(val otherLabel: String) : Outcome
    }

    fun block(state: SurveyScreenState, pointId: String): Block? = when {
        !state.hasMap || state.pointPosition(pointId) == null -> Block.UNKNOWN_POINT
        state.interaction !is SurveyInteraction.Idle -> Block.BUSY
        state.scanMode != SurveyScanMode.STOP_AND_GO -> Block.NOT_STOP_AND_GO
        state.scanPoints.any { it.pointId == pointId && it.importedFromEsx } -> Block.IMPORTED
        else -> null
    }

    /** Label of the nearest other point closer than [within] to ([x], [y]); null when the place is free. */
    fun nearestOther(state: SurveyScreenState, pointId: String, x: Float, y: Float, within: Float): String? {
        val labels = SsidCoverage.labels(state.scanPoints, state.plannedPoints)
        val others = LinkedHashMap<String, SurveyCoordinate>()
        state.scanPoints.forEach { p -> p.pointId?.takeIf { it != pointId }?.let { others.putIfAbsent(it, SurveyCoordinate(p.x, p.y)) } }
        state.plannedPoints.forEach { p -> if (p.pointId != pointId) others.putIfAbsent(p.pointId, SurveyCoordinate(p.x, p.y)) }
        return others.entries
            .map { (id, at) -> id to hypot((at.x - x).toDouble(), (at.y - y).toDouble()) }
            .filter { it.second < within }
            .minByOrNull { it.second }
            ?.let { (id, _) -> labels[id] ?: id }
    }

    /** Moves [pointId] to ([x], [y]), kept inside the plan. [minSeparation]: plan pixels to the nearest other point. */
    fun move(state: SurveyScreenState, pointId: String, x: Float, y: Float, minSeparation: Float): Outcome {
        block(state, pointId)?.let { return Outcome.Blocked(it) }
        val map = state.mapInfo ?: return Outcome.Blocked(Block.UNKNOWN_POINT)
        val from = state.pointPosition(pointId) ?: return Outcome.Blocked(Block.UNKNOWN_POINT)
        val toX = x.coerceIn(0f, map.width.toFloat())
        val toY = y.coerceIn(0f, map.height.toFloat())
        if (hypot((toX - from.x).toDouble(), (toY - from.y).toDouble()) < UNCHANGED_PX) return Outcome.Unchanged
        nearestOther(state, pointId, toX, toY, minSeparation)?.let { return Outcome.TooClose(it) }
        val move = PointMove(pointId, from.x, from.y, toX, toY)
        val label = SsidCoverage.labels(state.scanPoints, state.plannedPoints)[pointId] ?: pointId
        return Outcome.Moved(
            place(state, pointId, toX, toY).copy(
                pointMoves = state.pointMoves + move,
                actionHistory = state.actionHistory + LastAction.MOVE_POINT
            ),
            move, label
        )
    }

    /** Puts the point back where [move] took it from (Undo). */
    fun restore(state: SurveyScreenState, move: PointMove): SurveyScreenState = place(state, move.pointId, move.fromX, move.fromY)

    /** Local scans, the planned position and the saved run positions of the point, all at ([x], [y]). */
    private fun place(state: SurveyScreenState, pointId: String, x: Float, y: Float): SurveyScreenState = state.copy(
        scanPoints = state.scanPoints.map { if (it.pointId == pointId && !it.importedFromEsx) it.copy(x = x, y = y) else it },
        plannedPoints = state.plannedPoints.map { if (it.pointId == pointId) it.copy(x = x, y = y) else it },
        // A run keeps its own position only when it has no scan to take it from (planned or imported point).
        activeRuns = state.activeRuns.map { if (it.pointId == pointId && (it.x != null || it.y != null)) it.copy(x = x, y = y) else it }
    )

    private const val UNCHANGED_PX = 0.5
}

/**
 * Long press, then drag, on the plan: the press only counts if the finger stays put until the long
 * press time ([touchSlop] is the allowed jitter); moving earlier is a pan or a scroll. Android-free:
 * the screen feeds it the finger and a timer, and acts on what it answers.
 */
class LongPressDragTracker(private val touchSlop: Float) {
    enum class Phase { IDLE, PENDING, DRAGGING }

    var phase: Phase = Phase.IDLE
        private set
    var downX: Float = 0f
        private set
    var downY: Float = 0f
        private set

    fun down(x: Float, y: Float) {
        phase = Phase.PENDING
        downX = x
        downY = y
    }

    /** The finger moved: before the long press it ends the gesture as a pan; while dragging it follows. */
    fun move(x: Float, y: Float): Phase {
        if (phase == Phase.PENDING && hypot((x - downX).toDouble(), (y - downY).toDouble()) > touchSlop) phase = Phase.IDLE
        return phase
    }

    /** The long press time passed with the finger still: true when it now is a drag. */
    fun longPressElapsed(): Boolean {
        if (phase != Phase.PENDING) return false
        phase = Phase.DRAGGING
        return true
    }

    /** The finger lifted: true when a drag ends (drop it). */
    fun up(): Boolean = (phase == Phase.DRAGGING).also { phase = Phase.IDLE }

    fun cancel() {
        phase = Phase.IDLE
    }
}
