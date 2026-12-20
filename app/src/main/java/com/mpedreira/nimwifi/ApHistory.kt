package com.mpedreira.nimwifi

import kotlin.math.hypot

/**
 * One layout of the APs of a floor, valid from [effectiveAt] until the next version takes effect.
 * [effectiveAt] is null for the layout that has always been there as far as anyone knows (the first one,
 * or the one of a project from before versions existed): it is valid from the beginning and no date is
 * invented for it; [assumed] says its history is unknown rather than documented.
 */
@JsonModel
data class ApLayoutVersion(
    val id: String = "",
    val effectiveAt: Long? = null,
    val layout: ApLayout = ApLayout(),
    /** What changed physically, in the user's words (optional). */
    val note: String = "",
    val assumed: Boolean = false
)

/** What changed for one AP between two layouts. */
sealed interface ApChange {
    val id: String
    data class Moved(override val id: String, val name: String, val fromX: Float, val fromY: Float, val toX: Float, val toY: Float) : ApChange {
        val distancePx: Double get() = hypot((toX - fromX).toDouble(), (toY - fromY).toDouble())
    }
    data class Added(override val id: String, val name: String) : ApChange
    data class Removed(override val id: String, val name: String) : ApChange
    data class Renamed(override val id: String, val from: String, val to: String) : ApChange
    data class RadiosChanged(override val id: String, val name: String) : ApChange
}

/**
 * The layouts of the APs of a floor over time. One structure per floor: the APs are the floor's, whatever mode
 * measured, and every measurement uses the version that was in force when it was taken. Versions are kept in
 * time order. [usedIds] only grows: an id that belonged to an AP is never given to another one, even after the
 * AP was deleted from every version.
 */
@JsonModel
data class ApHistory(
    val versions: List<ApLayoutVersion> = emptyList(),
    val usedIds: List<String> = emptyList()
) {
    /** The version in force at [instant] (null = now: the latest). Null when there is none. */
    fun versionAt(instant: Long?): ApLayoutVersion? {
        if (versions.isEmpty()) return null
        if (instant == null) return versions.last()
        return versions.lastOrNull { (it.effectiveAt ?: Long.MIN_VALUE) <= instant } ?: versions.first()
    }

    /** The layout in force at [instant] (null = now). */
    fun layoutAt(instant: Long?): ApLayout = versionAt(instant)?.layout ?: ApLayout()

    val current: ApLayout get() = layoutAt(null)

    /** Every id any AP ever had in any version: the ones a new AP must not take. */
    fun allIds(): Set<String> = usedIds.toSet() + versions.flatMap { v -> v.layout.aps.map { it.id } }

    /**
     * Whether a measurement running from [start] to [end] crosses a change of layout. Then no single layout
     * describes it, and whoever needs one must say so rather than pick one silently.
     */
    fun spansChange(start: Long?, end: Long?): Boolean {
        if (start == null || end == null) return false
        val a = versionAt(start)
        val b = versionAt(end)
        return a != null && b != null && a.id != b.id
    }

    val hasAps: Boolean get() = versions.any { it.layout.aps.isNotEmpty() }

    /**
     * The nodes (the APs whose radios are known) of the layout in force at [instant]: what a measurement was taken with,
     * read from the one inventory rather than kept apart per measurement. Empty when none has radios.
     */
    fun nodesAt(instant: Long?): List<MeasurementNode> =
        layoutAt(instant).aps.filter { it.bssids.isNotEmpty() }.map { MeasurementNode(it.id, it.x, it.y, it.bssids) }
}

/** Edits of an [ApHistory]. Pure: each call returns a new history. */
object ApHistoryOps {
    const val MAX_VERSIONS = 200
    const val MAX_NOTE = 300

    /** A history for a floor with a layout and no known past: one version valid from the beginning. */
    fun initial(layout: ApLayout, newId: String, assumed: Boolean = false): ApHistory =
        ApHistory(listOf(ApLayoutVersion(newId, null, layout, assumed = assumed)), layout.aps.map { it.id })

    /** Brings [usedIds] up to date with every id in the versions. */
    private fun withIds(h: ApHistory): ApHistory = h.copy(usedIds = (h.usedIds + h.versions.flatMap { v -> v.layout.aps.map { it.id } }).distinct())

    /**
     * *Correct existing layout*: the AP was documented wrongly, so the version [versionId] is corrected. No physical
     * change is recorded and no date is invented. An unknown version leaves the history as it was.
     */
    fun correct(h: ApHistory, versionId: String, layout: ApLayout): ApHistory {
        if (h.versions.none { it.id == versionId }) return h
        return withIds(h.copy(versions = h.versions.map { if (it.id == versionId) it.copy(layout = layout) else it }))
    }

    /** Why a new version cannot be created, or null. */
    fun refusal(h: ApHistory, effectiveAt: Long, now: Long): NewVersionRefusal? = when {
        effectiveAt > now + FUTURE_TOLERANCE_MS -> NewVersionRefusal.IN_THE_FUTURE
        h.versions.any { it.effectiveAt == effectiveAt } -> NewVersionRefusal.SAME_INSTANT
        h.versions.size >= MAX_VERSIONS -> NewVersionRefusal.TOO_MANY
        else -> null
    }

    enum class NewVersionRefusal { IN_THE_FUTURE, SAME_INSTANT, TOO_MANY }

    /**
     * *Create new layout version*: the infrastructure changed physically; [layout] is in force from [effectiveAt]
     * (any past instant is allowed, to document a change after the fact). The earlier versions are kept untouched.
     * Null when it is refused (see [refusal]).
     */
    fun newVersion(h: ApHistory, layout: ApLayout, effectiveAt: Long, note: String, newId: String, now: Long): ApHistory? {
        if (refusal(h, effectiveAt, now) != null) return null
        val v = ApLayoutVersion(newId, effectiveAt, layout, note.trim().take(MAX_NOTE))
        // Time order, the one valid from the beginning first.
        val sorted = (h.versions + v).sortedBy { it.effectiveAt ?: Long.MIN_VALUE }
        return withIds(h.copy(versions = sorted))
    }

    /** The version that precedes [versionId] in time, or null for the first. */
    fun previous(h: ApHistory, versionId: String): ApLayoutVersion? {
        val i = h.versions.indexOfFirst { it.id == versionId }
        return if (i > 0) h.versions[i - 1] else null
    }

    /** What changed from [before] to [after], per AP id. A move smaller than [minMovePx] is the same place. */
    fun diff(before: ApLayout, after: ApLayout, minMovePx: Float = 1f): List<ApChange> {
        val b = before.aps.associateBy { it.id }
        val a = after.aps.associateBy { it.id }
        val out = mutableListOf<ApChange>()
        for ((id, now) in a) {
            val was = b[id]
            if (was == null) { out += ApChange.Added(id, now.name); continue }
            if (hypot((now.x - was.x).toDouble(), (now.y - was.y).toDouble()) >= minMovePx) out += ApChange.Moved(id, now.name, was.x, was.y, now.x, now.y)
            if (was.name != now.name) out += ApChange.Renamed(id, was.name, now.name)
            if (was.bssids.toSet() != now.bssids.toSet()) out += ApChange.RadiosChanged(id, now.name)
        }
        for ((id, was) in b) if (id !in a) out += ApChange.Removed(id, was.name)
        return out
    }

    /**
     * When a measurement was taken, from its own observations: it starts when the layer was created (else at its
     * first observation) and ends at its last one. Null parts when nothing is known.
     */
    fun spanOf(createdAt: Long?, observationTimes: List<Long>): Pair<Long?, Long?> {
        val first = observationTimes.minOrNull()
        val last = observationTimes.maxOrNull()
        return (createdAt ?: first) to (last ?: createdAt)
    }

    /**
     * What changed in the AP layout between consecutive measurements: entry `i` is what happened from measurement `i-1` to `i`
     * (empty for the first and when nothing changed). [ends] is when each measurement ended (see [spanOf]), in order.
     */
    fun changesBetween(history: ApHistory, ends: List<Long?>): List<List<ApChange>> =
        ends.indices.map { i -> if (i == 0 || !history.hasAps) emptyList() else diff(history.layoutAt(ends[i - 1]), history.layoutAt(ends[i])) }

    /** The end of a layer for drawing purposes: where the next layer starts, or null (now) for the latest one. */
    fun layerEnd(layerStarts: List<Long>, activeStart: Long): Long? =
        layerStarts.filter { it > activeStart }.minOrNull()?.minus(1)

    private const val FUTURE_TOLERANCE_MS = 60_000L
}
