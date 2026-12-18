package com.mpedreira.nimwifi

import android.graphics.PointF
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mpedreira.nimwifi.databinding.ActivitySurveyBinding
import java.io.File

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

    var layout: ApLayout = ApLayout()
        private set
    var active = false
        private set

    /** The AP waiting for the next tap to be moved there, if any. */
    private var moving: String? = null

    fun attach(projectDirectory: File, floorId: String) {
        store = ApLayoutStore(projectDirectory)
        this.floorId = floorId
        layout = store?.load(floorId) ?: ApLayout()
        active = false
        moving = null
    }

    fun detach() {
        store = null
        floorId = null
        layout = ApLayout()
        active = false
        moving = null
    }

    /** What to do when the user presses *Done* (e.g. go back to Home): set by whoever sent them here. */
    private var onDone: (() -> Unit)? = null

    fun enter(done: (() -> Unit)? = null) {
        active = true
        moving = null
        onDone = done
        rerender()
    }

    /** Leaves the placement; [runDone] is false when the user went somewhere else instead of pressing *Done*. */
    fun exit(runDone: Boolean = true) {
        active = false
        moving = null
        val done = onDone
        onDone = null
        rerender()
        if (runDone) done?.invoke()
    }

    /** Where the AP [id] is now, in plan pixels, or null if it was deleted. */
    fun spot(id: String): HomeSpot? = layout.aps.firstOrNull { it.id == id }?.let { HomeSpot(it.x, it.y) }

    /** What the plan draws: every AP, the one being moved highlighted by name. */
    fun dots(): List<PointsOverlayView.ApDot> =
        layout.aps.map { PointsOverlayView.ApDot(PointF(it.x, it.y), it.name, it.router, it.id == moving) }

    fun applyFooter() {
        binding.homeDropButton.visibility = View.GONE
        binding.surveyStatusText.text = activity.getString(
            if (moving != null) R.string.aps_status_moving else R.string.aps_status, layout.aps.size
        )
        binding.continuousActionButton.visibility = View.VISIBLE
        binding.continuousActionButton.setText(R.string.aps_done)
        binding.continuousActionButton.icon = null
    }

    /** A tap on the plan, in plan pixels. */
    fun onTap(x: Float, y: Float) {
        moving?.let { id ->
            change(ApLayoutOps.move(layout, id, x, y))
            moving = null
            return
        }
        // A tap on an AP does nothing (editing is a long press), so a clumsy tap never adds a second one on top.
        if (ApLayoutOps.nearest(layout, x, y, touchRadiusPx(x, y)) != null) return
        if (layout.aps.size >= ApLayoutOps.MAX_APS) {
            Toast.makeText(activity, activity.getString(R.string.aps_too_many, ApLayoutOps.MAX_APS), Toast.LENGTH_SHORT).show()
            return
        }
        // The first AP placed is taken for the router (it can be changed); the name can be edited by tapping it.
        change(ApLayoutOps.add(layout, x, y, router = layout.aps.isEmpty()))
    }

    /** A long press on an AP opens its menu. True when there was one (the press is consumed). */
    fun hasOpenAps() = layout.aps.any { !it.radiosEdited && it.bssids.isEmpty() }

    fun onLongPress(x: Float, y: Float): Boolean {
        val hit = ApLayoutOps.nearest(layout, x, y, touchRadiusPx(x, y)) ?: return false
        edit(hit)
        return true
    }

    /**
     * After readings exist, proposes the radios of the APs that have none (the user's choices are kept).
     * [ssid] is the network being surveyed; [maxDistancePx] how far from an AP its radios can be heard strongest.
     */
    fun proposeRadios(scans: List<ScanPoint>, ssid: String, maxDistancePx: Float) {
        if (scans.isEmpty() || layout.aps.none { !it.radiosEdited && it.bssids.isEmpty() }) return
        val next = ApRadios.propose(layout, scans, ssid, maxDistancePx)
        if (next != layout) change(next)
    }

    /** Adds an AP from outside (Home's *I placed it*): the recommended spot becomes an AP of the floor. */
    fun addAt(x: Float, y: Float): String? {
        val before = layout.aps.map { it.id }.toSet()
        change(ApLayoutOps.add(layout, x, y))
        return layout.aps.firstOrNull { it.id !in before }?.id
    }

    private fun change(next: ApLayout) {
        layout = next
        val id = floorId
        if (id != null) runCatching { store?.save(id, next) }.onFailure {
            Toast.makeText(activity, R.string.aps_save_failed, Toast.LENGTH_LONG).show()
        }
        rerender()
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

    private companion object {
        val MAC = Regex("([0-9a-f]{2}:){5}[0-9a-f]{2}")
        const val MAX_CHOICES = 40
    }
}
