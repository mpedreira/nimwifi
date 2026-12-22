package com.mpedreira.nimwifi

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.PointF
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mpedreira.nimwifi.databinding.ActivitySurveyBinding
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.UUID

/**
 * *Place the APs*: put on the plan every access point of the site (1 to 3 in a house, dozens in a
 * big building). The placement belongs to the floor and is shared by all its dated measurements and
 * all modes; it is exported (`wiprober-aps.json`) and the analysis names and draws them.
 *
 * Taps add an AP, tapping one edits it (rename, router, move, radios, delete). Nothing is measured.
 * The layout is saved at every change; the decisions are in [ApLayoutOps] (tested on the JVM).
 */
internal class SurveyApMode(
    private val activity: AppCompatActivity,
    private val binding: ActivitySurveyBinding,
    private val viewModel: MainViewModel,
    /** Redraws the plan with the APs and sets the footer again. */
    private val rerender: () -> Unit,
    /** The tap radius, in plan pixels, for the current zoom. */
    private val touchRadiusPx: (x: Float, y: Float) -> Float,
    /** The AP connection mode in force (project over defaults): in Mixed each AP says how it connects. */
    private val connectionMode: () -> ConnectionMode = { ConnectionMode.DEFAULT }
) {
    private var store: ApLayoutStore? = null
    private var floorId: String? = null
    private var session = ApEditSession(ApHistory(), ::newVersionId)

    /** The whole history of the floor's layouts. */
    val history: ApHistory get() = session.history

    /** What is edited while placing, else the layout in force now (what Home and the rest of the app read). */
    val layout: ApLayout get() = if (active && preview == null) session.layout else session.history.current

    var active = false
        private set

    /** A version shown on the plan for looking at, not editing. */
    private var preview: ApLayoutVersion? = null

    /** The instant of the layer on the plan: the plan draws the layout that was in force then (null = now). */
    private var displayAt: Long? = null

    /** The AP waiting for the next tap to be moved there, if any. */
    private var moving: String? = null

    fun attach(projectDirectory: File, floorId: String) {
        store = ApLayoutStore(projectDirectory)
        this.floorId = floorId
        session = ApEditSession(store?.loadHistory(floorId) ?: ApHistory(), ::newVersionId)
        active = false
        preview = null
        moving = null
    }

    fun detach() {
        store = null
        floorId = null
        session = ApEditSession(ApHistory(), ::newVersionId)
        active = false
        preview = null
        moving = null
    }

    /** What the plan draws for the layer shown: the layout in force at [instant] (null = now). */
    fun showAt(instant: Long?) {
        if (displayAt == instant) return
        displayAt = instant
        rerender()
    }

    /** What to do when the user presses *Done* (e.g. go back to Home): set by whoever sent them here. */
    private var onDone: (() -> Unit)? = null

    /**
     * Opens the placement. With APs already placed it first asks what the change is: a **correction** of what was
     * documented, or a **physical change** (a new version, with its date). [forceCorrect] skips the question
     * (placing the router before Home, which is no physical change).
     */
    fun enter(done: (() -> Unit)? = null, forceCorrect: Boolean = false) {
        onDone = done
        if (!session.history.hasAps || forceCorrect) {
            session.startCorrecting()
            begin()
        } else askKindOfChange()
    }

    /**
     * Home's *Place the recommended AP*: a new version whose draft already has the AP at the recommended spot
     * (a physical change: a new AP). [done] runs with the id of that AP once the version is saved.
     */
    fun placeRecommended(x: Float, y: Float, done: (apId: String?) -> Unit) {
        session.startNewVersion { l -> ApLayoutOps.add(l, x, y, taken = session.history.allIds()) }
        val id = session.layout.aps.lastOrNull()?.id
        onDone = { done(id) }
        begin()
    }

    /** *I've moved the AP*: a new version whose draft already has [apId] at ([x],[y]); [done] runs once it is confirmed (never if discarded). */
    fun placeMoved(apId: String, x: Float, y: Float, done: () -> Unit) {
        session.startNewVersion { l -> ApLayoutOps.move(l, apId, x, y) }
        onDone = done
        begin()
    }

    /** Back to the layout before the last change: a new version equal to the previous one (the history of the move is kept). */
    fun placeReverted(done: () -> Unit) {
        val currentId = session.history.versionAt(null)?.id ?: return
        val previous = ApHistoryOps.previous(session.history, currentId)
        if (previous == null) return Toast.makeText(activity, R.string.aps_no_previous, Toast.LENGTH_LONG).show()
        session.startNewVersion { previous.layout }
        onDone = done
        begin()
    }

    private fun begin() {
        active = true
        preview = null
        moving = null
        rerender()
    }

    /** Leaves the placement; [runDone] is false when the user went somewhere else instead of pressing *Done*. */
    fun exit(runDone: Boolean = true) {
        if (session.dirty && preview == null) return confirmNewVersion(runDone) // a physical change is saved only when confirmed
        finishExit(runDone)
    }

    private fun finishExit(runDone: Boolean) {
        session.startCorrecting() // back to looking at the layout in force
        active = false
        preview = null
        moving = null
        val done = onDone
        onDone = null
        rerender()
        if (runDone) done?.invoke()
    }

    /** The radios learned by Home at a node, written to that AP of the inventory (a correction of the layout in force). `router` is the router AP. */
    fun setRadios(nodeId: String, bssids: List<String>) {
        val id = if (nodeId == "router") session.history.current.routerAp?.id ?: return else nodeId
        if (active || session.history.current.aps.none { it.id == id }) return
        // Home learned them from a scan: they are the AP's, and a later proposal must not replace them.
        change(ApLayoutOps.setBssids(session.history.current, id, bssids))
    }

    /** Whether there is an edit of this placement to take back (the footer's Undo works on it while placing). */
    val canUndo: Boolean get() = active && preview == null && session.canUndo

    /** Takes back the last edit of the placement: a move, a rename, a deleted AP, the radios, the router. */
    fun undo(): Boolean {
        if (!canUndo) return false
        moving = null
        val toSave = session.undo()
        if (toSave != null) persist(toSave)
        else if (session.mode == ApEditSession.Mode.CORRECT) persist(session.history)
        rerender()
        return true
    }

    /** How an AP connects (wired or wireless), said from outside the placement (Home asks it in Mixed mode); a correction of the layout in force. */
    fun setConnection(apId: String, connection: String) {
        if (active || session.history.current.aps.none { it.id == apId }) return
        change(ApLayoutOps.setConnection(session.history.current, apId, connection))
    }

    /** Where the AP [id] is now, in plan pixels, or null if it was deleted. */
    fun spot(id: String): HomeSpot? = layout.aps.firstOrNull { it.id == id }?.let { HomeSpot(it.x, it.y) }

    /** What the plan draws: the layout of the layer shown (or the one being edited or previewed). */
    fun dots(): List<PointsOverlayView.ApDot> {
        val shown = preview?.layout ?: if (active) session.layout else session.history.layoutAt(displayAt)
        return shown.aps.map { PointsOverlayView.ApDot(PointF(it.x, it.y), it.name, it.router, it.id == moving) }
    }

    fun applyFooter() {
        binding.homeDropButton.visibility = View.GONE
        val shownPreview = preview
        binding.surveyStatusText.text = when {
            shownPreview != null -> activity.getString(R.string.aps_status_preview, versionLabel(shownPreview))
            moving != null -> activity.getString(R.string.aps_status_moving)
            session.mode == ApEditSession.Mode.NEW_VERSION -> activity.getString(R.string.aps_status_new_version, session.layout.aps.size)
            session.versionId != session.history.versionAt(null)?.id -> activity.getString(R.string.aps_status_correcting_past, session.history.versions.firstOrNull { it.id == session.versionId }?.let(::versionLabel).orEmpty())
            else -> activity.getString(R.string.aps_status, session.layout.aps.size)
        }
        binding.continuousActionButton.visibility = View.VISIBLE
        binding.continuousActionButton.setText(if (shownPreview != null) R.string.aps_close_preview else R.string.aps_done)
        binding.continuousActionButton.icon = null
    }

    /** A tap on the plan, in plan pixels. */
    fun onTap(x: Float, y: Float) {
        if (preview != null) return // looking, not editing
        moving?.let { id ->
            moving = null // before change(): it redraws the plan and the footer, which must stop saying "tap the new place"
            change(ApLayoutOps.move(layout, id, x, y))
            return
        }
        // A tap on an AP does nothing (editing is a long press), so a clumsy tap never adds a second one on top.
        if (ApLayoutOps.nearest(layout, x, y, touchRadiusPx(x, y)) != null) return
        if (layout.aps.size >= ApLayoutOps.MAX_APS) {
            Toast.makeText(activity, activity.getString(R.string.aps_too_many, ApLayoutOps.MAX_APS), Toast.LENGTH_SHORT).show()
            return
        }
        // The first AP placed is taken for the router (it can be changed); the name can be edited by tapping it.
        change(ApLayoutOps.add(layout, x, y, router = layout.aps.isEmpty(), taken = session.takenIds))
    }

    /** A long press on an AP opens its menu. True when there was one (the press is consumed). */
    fun hasOpenAps() = !active && session.history.current.aps.any { !it.radiosEdited && it.bssids.isEmpty() }

    fun onLongPress(x: Float, y: Float): Boolean {
        if (preview != null) return false
        val hit = ApLayoutOps.nearest(layout, x, y, touchRadiusPx(x, y)) ?: return false
        edit(hit)
        return true
    }

    /**
     * After readings exist, proposes the radios of the APs that have none (the user's choices are kept).
     * [ssid] is the network being surveyed; [maxDistancePx] how far from an AP its radios can be heard strongest.
     */
    fun proposeRadios(scans: List<ScanPoint>, ssid: String, maxDistancePx: Float) {
        if (active || scans.isEmpty() || layout.aps.none { !it.radiosEdited && it.bssids.isEmpty() }) return
        val next = ApRadios.propose(layout, scans, ssid, maxDistancePx)
        if (next != layout) change(next)
    }

    private fun change(next: ApLayout) {
        val toSave = session.edit(next)
        if (toSave != null) persist(toSave)
        rerender()
    }

    private fun persist(h: ApHistory) {
        val id = floorId ?: return
        runCatching { store?.saveHistory(id, h) }.onFailure {
            Toast.makeText(activity, R.string.aps_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun edit(ap: ApMark) {
        val actions = listOf(
            activity.getString(R.string.aps_rename) to { rename(ap) },
            activity.getString(if (ap.router) R.string.aps_not_router else R.string.aps_make_router) to { change(ApLayoutOps.setRouter(layout, ap.id, !ap.router)) },
            activity.getString(R.string.aps_move) to {
                if (ap.isFixed) Toast.makeText(activity, R.string.aps_fixed_cannot_move, Toast.LENGTH_SHORT).show()
                else { moving = ap.id; rerender() }
            },
            activity.getString(if (ap.isFixed) R.string.aps_make_movable else R.string.aps_make_fixed) to { change(ApLayoutOps.setFixed(layout, ap.id, !ap.isFixed)) },
            activity.getString(R.string.aps_radios, ap.bssids.size) to { chooseRadios(ap) },
            activity.getString(R.string.aps_delete) to { change(ApLayoutOps.remove(layout, ap.id)) }
        ) + (if (connectionMode() == ConnectionMode.MIXED) listOf(
            activity.getString(R.string.aps_connection, activity.getString(when (ap.connection) {
                ApMark.WIRED -> R.string.aps_connection_wired
                ApMark.WIRELESS -> R.string.aps_connection_wireless
                else -> R.string.aps_connection_unset
            })) to { chooseConnection(ap) }
        ) else emptyList())
        MaterialAlertDialogBuilder(activity)
            .setTitle(ap.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseConnection(ap: ApMark) {
        val options = listOf(ApMark.WIRELESS, ApMark.WIRED, null)
        val labels = arrayOf(activity.getString(R.string.aps_connection_wireless), activity.getString(R.string.aps_connection_wired), activity.getString(R.string.aps_connection_unset))
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.aps_connection_title)
            .setItems(labels) { _, which -> change(ApLayoutOps.setConnection(layout, ap.id, options[which])) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun rename(ap: ApMark) {
        val input = EditText(activity).apply { setText(ap.name); setSelection(text.length); setSingleLine() }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.aps_rename)
            .setView(input)
            .setPositiveButton(R.string.action_ok) { _, _ ->
                val next = ApLayoutOps.rename(layout, ap.id, input.text.toString())
                if (next == layout) Toast.makeText(activity, R.string.aps_name_taken, Toast.LENGTH_SHORT).show() else change(next)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The radios heard at the measured point closest to the AP, strongest first: the user ticks the AP's own. */
    private fun chooseRadios(ap: ApMark) {
        val scans = viewModel.screenState.value.scanPoints
        val nearest = scans.minByOrNull { Math.hypot((it.x - ap.x).toDouble(), (it.y - ap.y).toDouble()) }
        val heard = nearest?.wifiNetworks.orEmpty().sortedByDescending { it.level }.distinctBy { it.bssid.lowercase() }.take(MAX_CHOICES)
        if (heard.isEmpty()) return typeRadios(ap)
        val labels = heard.map { "${it.ssid.ifBlank { "·" }} · ${it.bssid} · ${it.level} dBm" }.toTypedArray()
        val checked = BooleanArray(heard.size) { heard[it].bssid.lowercase() in ap.bssids }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.aps_radios_title)
            .setMultiChoiceItems(labels, checked) { _, which, on -> checked[which] = on }
            .setPositiveButton(R.string.action_ok) { _, _ ->
                // Radios heard here that were not offered (weaker ones) are kept as they were.
                val offered = heard.map { it.bssid.lowercase() }.toSet()
                val picked = heard.filterIndexed { i, _ -> checked[i] }.map { it.bssid.lowercase() }
                change(ApLayoutOps.setBssids(layout, ap.id, ap.bssids.filter { it !in offered } + picked))
            }
            .setNeutralButton(R.string.aps_radios_type) { _, _ -> typeRadios(ap) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Radios written by hand (one MAC per line or separated by commas): the only way before the first reading. */
    private fun typeRadios(ap: ApMark) {
        val input = EditText(activity).apply {
            setText(ap.bssids.joinToString("\n"))
            hint = activity.getString(R.string.aps_radios_hint)
            minLines = 3
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.aps_radios_title)
            .setView(input)
            .setPositiveButton(R.string.action_ok) { _, _ ->
                val macs = input.text.toString().split('\n', ',', ';', ' ').map { it.trim().lowercase() }.filter { MAC.matches(it) }
                change(ApLayoutOps.setBssids(layout, ap.id, macs))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // --- Versions of the layout ------------------------------------------------------------------

    private fun newVersionId() = "v-" + UUID.randomUUID().toString().take(8)

    private val dateTime = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

    /** «Initial layout» for the one valid from the beginning, else the date it took effect, plus its note. */
    private fun versionLabel(v: ApLayoutVersion): String {
        val head = v.effectiveAt?.let { dateTime.format(Date(it)) } ?: activity.getString(if (v.assumed) R.string.aps_version_initial_assumed else R.string.aps_version_initial)
        return head + v.note.takeIf { it.isNotBlank() }.let { if (it == null) "" else " · $it" }
    }

    private fun askKindOfChange() {
        val options = listOf(
            activity.getString(R.string.aps_kind_correct) to {
                session.startCorrecting()
                begin()
            },
            activity.getString(R.string.aps_kind_new_version) to {
                session.startNewVersion()
                begin()
            },
            activity.getString(R.string.aps_kind_versions) to { showVersions() }
        )
        // A message with a list needs MessageListDialog: with AlertDialog's setMessage the list is not drawn.
        MessageListDialog.show(
            activity, activity.getString(R.string.aps_kind_title), activity.getString(R.string.aps_kind_message),
            options.map { it.first },
            onPick = { which -> options[which].second() },
            onCancel = { onDone = null }
        )
    }

    /** The versions of the layout: look at one on the plan, or correct one that was documented wrongly. */
    fun showVersions() {
        val versions = session.history.versions
        if (versions.isEmpty()) return Toast.makeText(activity, R.string.aps_versions_none, Toast.LENGTH_SHORT).show()
        val labels = versions.map { versionLabel(it) + " · " + activity.resources.getQuantityString(R.plurals.aps_count, it.layout.aps.size, it.layout.aps.size) }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.aps_versions_title)
            .setItems(labels.toTypedArray()) { _, which ->
                val v = versions[which]
                MaterialAlertDialogBuilder(activity)
                    .setTitle(versionLabel(v))
                    .setItems(arrayOf(activity.getString(R.string.aps_version_view), activity.getString(R.string.aps_version_correct))) { _, what ->
                        if (what == 0) { preview = v; active = true; moving = null; rerender() }
                        else { session.startCorrecting(v.id); begin() }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun describe(change: ApChange): String {
        val k = HomeBridge.scale(viewModel.screenState.value.metersPerUnit)
        return when (change) {
            is ApChange.Moved -> activity.getString(R.string.aps_change_moved, change.name, change.distancePx * k)
            is ApChange.Added -> activity.getString(R.string.aps_change_added, change.name)
            is ApChange.Removed -> activity.getString(R.string.aps_change_removed, change.name)
            is ApChange.Renamed -> activity.getString(R.string.aps_change_renamed, change.from, change.to)
            is ApChange.RadiosChanged -> activity.getString(R.string.aps_change_radios, change.name)
        }
    }

    /**
     * A physical change is saved only when confirmed: it says what changed, takes the date and time it took effect
     * (any past instant, to document a change after the fact) and an optional note.
     */
    private fun confirmNewVersion(runDone: Boolean) {
        var at = System.currentTimeMillis()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * activity.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        box.addView(TextView(activity).apply { text = session.changes().joinToString("\n") { "• " + describe(it) } })
        val when_ = com.google.android.material.button.MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        fun showWhen() { when_.text = activity.getString(R.string.aps_effective_at, dateTime.format(Date(at))) }
        showWhen()
        when_.setOnClickListener { pickDateTime(at) { at = it; showWhen() } }
        box.addView(when_)
        val note = EditText(activity).apply { hint = activity.getString(R.string.aps_note_hint); setSingleLine() }
        box.addView(note)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.aps_confirm_title)
            .setView(box)
            .setPositiveButton(R.string.aps_confirm_save, null)
            .setNeutralButton(R.string.aps_confirm_keep, null)
            .setNegativeButton(R.string.aps_confirm_discard, null)
            .show()
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            when (val result = session.commit(at, note.text.toString(), System.currentTimeMillis())) {
                is ApEditSession.Commit.Saved -> { persist(result.history); dialog.dismiss(); finishExit(runDone) }
                is ApEditSession.Commit.Refused -> Toast.makeText(activity, when (result.reason) {
                    ApHistoryOps.NewVersionRefusal.IN_THE_FUTURE -> R.string.aps_refused_future
                    ApHistoryOps.NewVersionRefusal.SAME_INSTANT -> R.string.aps_refused_same
                    ApHistoryOps.NewVersionRefusal.TOO_MANY -> R.string.aps_refused_many
                }, Toast.LENGTH_LONG).show()
                ApEditSession.Commit.NothingChanged -> { dialog.dismiss(); finishExit(runDone) }
            }
        }
        // Keep editing: nothing is decided.
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { dialog.dismiss() }
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            dialog.dismiss()
            session.discard()
            finishExit(runDone = false) // the change was not made: what was waiting for it does not go on
        }
    }

    private fun pickDateTime(initial: Long, picked: (Long) -> Unit) {
        val c = Calendar.getInstance().apply { timeInMillis = initial }
        DatePickerDialog(activity, { _, y, m, d ->
            TimePickerDialog(activity, { _, h, min ->
                picked(Calendar.getInstance().apply { set(y, m, d, h, min, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis)
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    private companion object {
        val MAC = Regex("([0-9a-f]{2}:){5}[0-9a-f]{2}")
        const val MAX_CHOICES = 40
    }
}
