package com.mpedreira.nimwifi

import android.graphics.PointF
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mpedreira.nimwifi.databinding.ActivitySurveyBinding
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Home mode on the survey screen: what the footer, the plan and the dialogs show while it is on,
 * and where the user's taps and button presses go. The decisions are in [HomeModeController]
 * (tested on the JVM); this class only draws them and forwards the input.
 */
internal class SurveyHomeMode(
    private val activity: AppCompatActivity,
    private val binding: ActivitySurveyBinding,
    private val viewModel: MainViewModel,
    /** Starts the system's Wi-Fi scan access flow for the scan the controller just requested. */
    private val ensureScanAccess: () -> Unit,
    /** Redraws the plan after what home mode shows on it changed. */
    private val rerender: () -> Unit,
    /** Sets the footer controls again after home mode changed them. */
    private val refreshControls: () -> Unit,
    /** The network of the map in the guide settings, or empty. */
    private val settingsSsid: () -> String,
    private val rememberSsid: (String) -> Unit,
    /** Starts a new dated measurement with the given node layout and tells which one was left (the baseline). */
    private val startMeasurement: (name: String, nodes: List<MeasurementNode>, then: (baselineId: String?) -> Unit) -> Unit,
    /** Saves the node layout with a measurement (null: the active one), so two dates can be explained. */
    private val saveLayout: (measurementId: String?, nodes: List<MeasurementNode>) -> Unit,
    /** What Home plans with (the settings of the project over the defaults), read every time. */
    private val homeParams: () -> HomeParams,
    /** The router placed with *Place the APs*, in plan pixels. */
    private val routerSpot: () -> HomeSpot?,
    /**
     * Opens *Place the APs* with a new AP at the recommended spot, as a new version of the layout (a physical change);
     * the callback runs with that AP's id once the user confirmed the version, and never if they discarded it.
     */
    private val placeRecommendedAp: (x: Float, y: Float, done: (apId: String?) -> Unit) -> Unit,
    /** Where the AP is now (plan pixels), or null if it was deleted. */
    private val apSpot: (id: String) -> HomeSpot?
) {
    private var controller: HomeModeController? = null
    private var jobs = emptyList<Job>()
    private var ui: HomeModeController.Ui? = null
    private var lastStep: HomeStep? = null

    val active: Boolean get() = controller?.active == true

    /** The mesh's network once home mode knows it (null before the router was scanned). */
    fun network(): String? = ui?.session?.ssid?.takeIf { it.isNotBlank() }

    /** The active ring, as the highlighted suggestion on the plan; null outside the measuring step. */
    var ring: PointF? = null
        private set

    /**
     * Where the active ring is *now*. The user can drag it (long press), and the view is only
     * recomputed when something is measured, so its position is read from the plan's own points.
     */
    fun activeRingAt(state: SurveyScreenState): PointF? {
        val shown = ring ?: return null
        val id = ui?.view?.activeRing?.pointId ?: return shown
        return state.plannedPoints.firstOrNull { it.pointId == id }?.let { PointF(it.x, it.y) } ?: shown
    }

    /** Zone for the next node, in plan pixels, drawn in the result step. */
    var zone: List<PointF> = emptyList()
        private set
    var zoneCellPx = 0f
        private set
    var best: PointF? = null
        private set

    /** Where the user dragged the recommended spot to; it replaces [best] until the recommendation changes. */
    private var bestMoved: PointF? = null
    private var bestMovedFor: PointF? = null

    /** The spot shown and used by *I placed it*: the user's, if they moved it, else the recommended one. */
    val shownBest: PointF? get() = bestMoved?.takeIf { bestMovedFor == best } ?: best

    /** Moves the recommended spot ([x],[y] in plan pixels). False when there is nothing recommended to move. */
    fun moveBest(x: Float, y: Float): Boolean {
        if (best == null) return false
        bestMoved = PointF(x, y)
        bestMovedFor = best
        controller?.recommendedSpot = HomeSpot(x, y)
        rerender()
        return true
    }

    /** What was taken to be the house (result step), the limits drawn, and the polygon being drawn. */
    var area: List<PointF> = emptyList()
        private set
    var areaCellPx = 0f
        private set
    var limits: List<List<PointF>> = emptyList()
        private set
    var draftPoints: List<PointF> = emptyList()
        private set

    private enum class Drawing { OUTLINE, HOLE }

    private var drawing: Drawing? = null
    private val draft = mutableListOf<HomeSpot>()

    /** A floor was opened: pick up its session and start listening. */
    fun attach(projectDirectory: File, floorId: String) {
        jobs.forEach(Job::cancel)
        val c = HomeModeController(viewModel, HomeSessionStore(projectDirectory), activity.lifecycleScope, params = homeParams, routerSpot = routerSpot)
        controller = c
        c.open(floorId)
        jobs = listOf(
            activity.lifecycleScope.launch { viewModel.screenState.collect { c.onState(it) } },
            activity.lifecycleScope.launch { c.ui.collect { render(it) } },
            activity.lifecycleScope.launch { c.events.collect(::handle) }
        )
        render(c.ui.value)
    }

    /**
     * Stops listening to the floor that is being left. Called before another floor's data is loaded,
     * so the old session never reads the new floor's scans.
     */
    fun detach() {
        jobs.forEach(Job::cancel)
        jobs = emptyList()
        controller = null
        ui = null
        ring = null
        zone = emptyList()
        best = null
        area = emptyList()
        limits = emptyList()
        drawing = null
        draft.clear()
        draftPoints = emptyList()
        lastStep = null
    }

    /** The settings changed: the recommendation is recomputed with them from the same readings. */
    fun paramsChanged() = controller?.paramsChanged()

    fun enter() {
        controller?.enter(settingsSsid())
        viewModel.setScanMode(SurveyScanMode.STOP_AND_GO)
    }

    fun leave() {
        controller?.leave()
        ring = null
        zone = emptyList()
        best = null
        refreshControls()
        rerender()
    }

    // --- Input -------------------------------------------------------------------------------------

    /** A tap on the plan, in plan pixels. Always consumed in home mode: a stray tap never measures. */
    fun onTap(x: Float, y: Float) {
        if (drawing != null) {
            draft += HomeSpot(x, y)
            publishDraft()
            return
        }
        when (controller?.onTap(x, y)) {
            HomeModeController.Tap.USE_THE_BUTTON -> Toast.makeText(activity, R.string.home_use_the_button, Toast.LENGTH_SHORT).show()
            HomeModeController.Tap.PLACE_APS -> Toast.makeText(activity, R.string.home_place_aps_hint, Toast.LENGTH_LONG).show()
            else -> Unit
        }
    }

    fun onPrimary() {
        if (drawing != null) return finishDrawing()
        if (controller?.onPrimary() == HomeModeController.Press.SCAN_STARTED) ensureScanAccess()
    }

    fun onDrop() {
        if (drawing != null) return cancelDrawing()
        controller?.dropActiveRing()
    }

    // --- House limits (optional) -------------------------------------------------------------------

    /** The limits menu: draw the outline, mark a part that is not the house, or clear them. */
    fun showLimits() {
        val c = controller ?: return
        val items = arrayOf(
            activity.getString(R.string.limits_draw_outline),
            activity.getString(R.string.limits_draw_hole),
            activity.getString(R.string.limits_clear)
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.limits_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startDrawing(Drawing.OUTLINE)
                    1 -> if (c.limits().first == null) Toast.makeText(activity, R.string.limits_outline_first, Toast.LENGTH_SHORT).show() else startDrawing(Drawing.HOLE)
                    else -> c.setLimits(null)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun startDrawing(kind: Drawing) {
        drawing = kind
        draft.clear()
        publishDraft()
    }

    private fun cancelDrawing() {
        drawing = null
        draft.clear()
        publishDraft()
    }

    private fun finishDrawing() {
        val kind = drawing ?: return
        if (draft.size < 3) return Toast.makeText(activity, R.string.limits_need_three, Toast.LENGTH_SHORT).show()
        val c = controller ?: return
        val (outline, holes) = c.limits()
        val polygon = draft.toList()
        when (kind) {
            Drawing.OUTLINE -> c.setLimits(polygon, holes)
            Drawing.HOLE -> c.setLimits(outline, holes + listOf(polygon))
        }
        cancelDrawing()
    }

    private fun publishDraft() {
        draftPoints = draft.map { PointF(it.x, it.y) }
        refreshControls()
        rerender()
    }

    // --- What is shown -----------------------------------------------------------------------------

    private fun render(next: HomeModeController.Ui?) {
        ui = next
        val view = next?.view
        ring = view?.takeIf { next.session.step == HomeStep.MEASURE }?.activeRing?.let { PointF(it.x, it.y) }
        val recommendation = view?.advice as? HomeRecommendation
        val showZone = next != null && next.session.step == HomeStep.RESULT && recommendation != null
        val scale = HomeBridge.scale(viewModel.screenState.value.metersPerUnit)
        limits = next?.session?.let { s -> listOfNotNull(s.outline) + s.holes }.orEmpty().map { poly -> poly.map { PointF(it.x, it.y) } }
        area = if (showZone) view!!.area.map { PointF(it.x, it.y) } else emptyList()
        areaCellPx = if (showZone) view!!.areaCellPx else 0f
        zone = if (showZone) recommendation!!.zone.map { HomeBridge.toPixel(it, viewModel.screenState.value.metersPerUnit).let { p -> PointF(p.x, p.y) } } else emptyList()
        zoneCellPx = if (showZone) (recommendation!!.cellM / scale).toFloat() else 0f
        val computed = if (showZone) recommendation!!.best?.let { HomeBridge.toPixel(it, viewModel.screenState.value.metersPerUnit).let { p -> PointF(p.x, p.y) } } else null
        if (computed != best) controller?.recommendedSpot = null // a new recommendation replaces the user's move
        best = computed
        if (next != null && next.session.step == HomeStep.RESULT && lastStep != HomeStep.RESULT && recommendation != null) showResult(recommendation, next.view)
        lastStep = next?.session?.step
        refreshControls()
        rerender()
    }

    /** The footer while home mode is on: one sentence, the main button of the step, and the drop button. */
    fun applyFooter(state: SurveyScreenState) {
        val current = ui
        binding.homeDropButton.visibility = View.GONE
        binding.homeDropButton.setText(R.string.home_drop)
        drawing?.let { kind ->
            // Drawing the limits takes over the footer: one sentence, Done, Cancel.
            binding.surveyStatusText.text = activity.getString(
                if (kind == Drawing.OUTLINE) R.string.limits_status_outline else R.string.limits_status_hole, draft.size
            )
            binding.continuousActionButton.visibility = View.VISIBLE
            binding.continuousActionButton.setText(R.string.limits_done)
            binding.continuousActionButton.icon = null
            binding.homeDropButton.setText(R.string.limits_cancel)
            binding.homeDropButton.visibility = View.VISIBLE
            return
        }
        if (state.interaction is SurveyInteraction.StopAndGoScanning) {
            binding.surveyStatusText.setText(R.string.scan_in_progress)
            binding.continuousActionButton.visibility = View.INVISIBLE
            return
        }
        if (current == null) {
            binding.surveyStatusText.setText(R.string.home_status_mark_router)
            binding.continuousActionButton.visibility = View.INVISIBLE
            return
        }
        val view = current.view
        binding.surveyStatusText.text = statusText(view).let {
            if (view.approximate) activity.getString(R.string.home_status_approximate, it) else it
        }
        val label = when (view.primary) {
            HomeAction.NONE -> null
            HomeAction.SCAN_AT_NODE -> R.string.home_action_scan_here
            HomeAction.MEASURE_HERE -> R.string.home_action_measure_here
            HomeAction.SEE_RESULT -> R.string.home_action_see_result
            HomeAction.I_PLACED_IT -> R.string.home_action_placed_it
        }
        binding.continuousActionButton.visibility = if (label != null) View.VISIBLE else View.INVISIBLE
        label?.let(binding.continuousActionButton::setText)
        binding.continuousActionButton.icon = null
        binding.homeDropButton.visibility = if (current.session.step == HomeStep.MEASURE && view.activeRing != null) View.VISIBLE else View.GONE
    }

    private fun statusText(view: HomeView): String = when (view.status) {
        HomeStatus.NEED_NETWORK -> activity.getString(R.string.home_status_need_network)
        HomeStatus.MARK_ROUTER -> activity.getString(R.string.home_status_mark_router)
        HomeStatus.SCAN_ROUTER -> activity.getString(R.string.home_status_scan_router)
        HomeStatus.GO_TO_RING -> activity.getString(R.string.home_status_go_to_ring, minOf(view.measured + 1, view.target), view.target)
        HomeStatus.NEED_MORE_SPOTS -> activity.getString(R.string.home_status_need_more)
        HomeStatus.RESULT_READY -> activity.getString(R.string.home_status_result_ready)
        HomeStatus.SHOWING_RESULT -> activity.getString(R.string.home_status_showing_result)
        HomeStatus.MARK_NEW_NODE -> activity.getString(R.string.home_status_mark_new_node)
        HomeStatus.SCAN_NEW_NODE -> activity.getString(R.string.home_status_scan_new_node)
        HomeStatus.CHECK_RING -> activity.getString(R.string.home_status_check_ring, view.target - view.measured)
    }

    // --- Events and dialogs --------------------------------------------------------------------------

    private fun handle(event: HomeModeController.Event) {
        when (event) {
            is HomeModeController.Event.ChooseNetwork -> {
                val items = event.choices.map {
                    activity.getString(R.string.home_choose_network_item, it.ssid, it.bands.joinToString("/"), it.strongestDbm)
                }.toTypedArray()
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.home_choose_network_title)
                    .setItems(items) { _, which ->
                        val ssid = event.choices[which].ssid
                        rememberSsid(ssid)
                        controller?.networkChosen(ssid)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            HomeModeController.Event.NoRadios -> Toast.makeText(activity, R.string.home_no_radios, Toast.LENGTH_LONG).show()
            is HomeModeController.Event.Refused -> Toast.makeText(activity, R.string.home_refused, Toast.LENGTH_SHORT).show()
            is HomeModeController.Event.PlacedIt -> {
                // The layout the measurement being left was taken with, so two dates can be explained.
                val layout = event.nodes.map { MeasurementNode(it.id, it.x, it.y, it.bssids) }
                // The recommended AP goes on the plan as a new version of the layout, where it was recommended; the user
                // places it for real (moving it if needed) and confirms it, and only then does the next measurement start.
                Toast.makeText(activity, R.string.home_place_new_ap, Toast.LENGTH_LONG).show()
                placeRecommendedAp(event.x, event.y) { apId ->
                    val at = apId?.let(apSpot) ?: return@placeRecommendedAp // the AP was deleted: nothing starts
                    startMeasurement(activity.getString(R.string.home_check_measurement_name), layout) { baseline ->
                        // The measurement that was left was taken with these nodes (the new one is not in yet).
                        if (baseline != null) saveLayout(baseline, layout)
                        if (baseline != null) controller?.checkStarted(baseline, at.x, at.y)
                    }
                }
            }
            is HomeModeController.Event.LayoutChanged -> {
                saveLayout(null, event.nodes.map { MeasurementNode(it.id, it.x, it.y, it.bssids) })
            }
        }
    }

    private fun confidence(c: Confidence) = activity.getString(
        when (c) {
            Confidence.GOOD -> R.string.home_confidence_good
            Confidence.MEDIUM -> R.string.home_confidence_medium
            Confidence.LOW -> R.string.home_confidence_low
        }
    )

    private fun showResult(r: HomeRecommendation, view: HomeView) {
        val lines = mutableListOf<String>()
        // What it was planned for: the profile and how the bands weigh, so the figures below are read in that light.
        if (r.used.profile.isNotEmpty()) {
            val weights = r.bands.joinToString(" · ") { "${WifiBands.label(it.band)} ${Math.round(it.weightPct).toInt()} %" }
            lines += activity.getString(R.string.home_result_profile, activity.getString(OptimizationText.profileName(r.used.profile)), weights)
        }
        when {
            !r.needed -> lines += activity.getString(R.string.home_result_not_needed)
            r.best == null -> lines += activity.getString(R.string.home_result_no_gain)
            else -> r.bands.forEach {
                lines += activity.getString(R.string.home_result_band, it.band, Math.round(it.coveredBeforePct).toInt(), Math.round(it.coveredAfterPct).toInt(), confidence(it.confidence))
            }
        }
        r.priorityBandMissing?.let { lines += activity.getString(R.string.home_result_priority_missing, WifiBands.label(it)) }
        OptimizationText.backhaulNote(r.backhaul)?.let { lines += activity.getString(it) }
        r.notHeard.forEach { lines += activity.getString(R.string.home_result_not_heard, it) }
        r.notReady.forEach { lines += activity.getString(R.string.home_result_not_ready, it.band) }
        if (controller?.limits()?.first == null) lines += activity.getString(R.string.home_result_area_hint)
        if (view.approximate) lines += activity.getString(R.string.home_result_approximate)
        lines += ""
        lines += activity.getString(R.string.home_result_estimate)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.home_result_title)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.home_result_close, null)
            .setNeutralButton(R.string.home_result_more) { _, _ -> controller?.backToMeasure() }
            .show()
    }
}
