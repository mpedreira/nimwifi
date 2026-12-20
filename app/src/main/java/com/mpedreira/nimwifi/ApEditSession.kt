package com.mpedreira.nimwifi

/**
 * The editing of the APs of a floor, with its two kinds of change kept apart:
 *
 *  * **Correct existing layout** ([Mode.CORRECT]): the AP was documented wrongly, so the version being looked
 *    at is corrected in place, at every edit. No physical change is recorded and no date is invented.
 *  * **Create new layout version** ([Mode.NEW_VERSION]): the infrastructure changed physically. The edits
 *    work on a draft that is not saved until the user confirms it with a date and an optional note; many
 *    moves of the finger are one version, never one each.
 *
 * Android-free and tested on the JVM; the screen only draws it and asks the questions.
 */
class ApEditSession(history: ApHistory, private val newVersionId: () -> String) {
    enum class Mode { CORRECT, NEW_VERSION }

    sealed interface Commit {
        data class Saved(val history: ApHistory) : Commit
        data class Refused(val reason: ApHistoryOps.NewVersionRefusal) : Commit
        data object NothingChanged : Commit
    }

    var history: ApHistory = history
        private set
    var mode: Mode = Mode.CORRECT
        private set

    /** The version being corrected (in [Mode.CORRECT]); null while there is none yet (the first placement). */
    var versionId: String? = history.versionAt(null)?.id
        private set

    /** What is drawn and edited: the version being corrected, or the draft of the new one. */
    var layout: ApLayout = history.current
        private set

    private var base: ApLayout = history.current

    private class Snapshot(val layout: ApLayout, val history: ApHistory, val base: ApLayout)

    /** What can be undone: every edit of this session of editing (a move, a rename, a deleted AP, radios, a router change). */
    private val undoStack = ArrayDeque<Snapshot>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()

    /** The draft differs from the layout it started from (only meaningful in [Mode.NEW_VERSION]). */
    val dirty: Boolean get() = mode == Mode.NEW_VERSION && layout != base

    /** Ids no new AP may take: every id any AP ever had, and the ones in the draft. */
    val takenIds: Set<String> get() = history.allIds() + layout.aps.map { it.id }

    /** Edits the version [id] in place (the one in force now by default). */
    fun startCorrecting(id: String? = null) {
        undoStack.clear()
        mode = Mode.CORRECT
        versionId = id?.takeIf { v -> history.versions.any { it.id == v } } ?: history.versionAt(null)?.id
        layout = versionId?.let { v -> history.versions.first { it.id == v }.layout } ?: ApLayout()
        base = layout
    }

    /** Starts the draft of a new version from the layout in force now; [prefill] can already change it (e.g. add an AP). */
    fun startNewVersion(prefill: (ApLayout) -> ApLayout = { it }) {
        undoStack.clear()
        mode = Mode.NEW_VERSION
        base = history.current
        layout = prefill(base)
    }

    /**
     * An edit of the layout. In [Mode.CORRECT] it is applied to the version at once and the new history is
     * returned to be saved; in [Mode.NEW_VERSION] only the draft changes and null is returned (nothing to save).
     */
    fun edit(next: ApLayout): ApHistory? {
        if (next != layout) {
            undoStack.addLast(Snapshot(layout, history, base))
            if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        }
        layout = next
        if (mode == Mode.NEW_VERSION) return null
        val id = versionId
        history = if (id == null) {
            // The first placement: the layout is the first version, valid from the beginning.
            ApHistoryOps.initial(next, newVersionId()).also { versionId = it.versions.first().id }
        } else ApHistoryOps.correct(history, id, next)
        base = next
        return history
    }

    /**
     * Takes back the last edit. In [Mode.CORRECT] the version is corrected in place, so the restored history is returned to be
     * saved; in [Mode.NEW_VERSION] only the draft goes back and null is returned (nothing was saved). Null too when there is nothing to undo.
     */
    fun undo(): ApHistory? {
        val last = undoStack.removeLastOrNull() ?: return null
        layout = last.layout
        base = last.base
        history = last.history
        return if (mode == Mode.CORRECT) history else null
    }

    /** What the draft changes against the layout it started from, for the confirmation. */
    fun changes(): List<ApChange> = ApHistoryOps.diff(base, layout)

    /** Saves the draft as a new version in force from [effectiveAt]. The draft is dropped once saved. */
    fun commit(effectiveAt: Long, note: String, now: Long): Commit {
        if (mode != Mode.NEW_VERSION || !dirty) return Commit.NothingChanged
        ApHistoryOps.refusal(history, effectiveAt, now)?.let { return Commit.Refused(it) }
        val next = ApHistoryOps.newVersion(history, layout, effectiveAt, note, newVersionId(), now) ?: return Commit.Refused(ApHistoryOps.NewVersionRefusal.TOO_MANY)
        history = next
        startCorrecting() // back to looking at the layout in force
        return Commit.Saved(next)
    }

    private companion object {
        const val MAX_UNDO = 100
    }

    /** Drops the draft: nothing was saved. */
    fun discard() = startCorrecting()
}
