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
    private val apSpot: (id: String) -> HomeSpot?,
    /** The APs placed on the floor (the layout in force): *Reconfigure* works from them. */
    private val apsLayout: () -> ApLayout,
    /** The radios learned by scanning at a node go to that AP of the inventory (the node id is the AP's; `router` is the router AP). */
    private val setApRadios: (nodeId: String, bssids: List<String>) -> Unit,
    /** Says how an AP connects (`wired` or `wireless`): Home asks it once in Mixed mode before recommending a move. */
    private val setApConnection: (apId: String, connection: String) -> Unit,
    /** The name of an AP, for the sentences. */
    private val apName: (id: String) -> String,
    /** *I've moved the AP*: opens the placement with that AP already moved, as a new version; [done] runs when confirmed. */
    private val placeMovedAp: (apId: String, x: Float, y: Float, done: () -> Unit) -> Unit,
    /** Back to the layout before the move (a new version); [done] runs when confirmed. */
    private val placeRevertedLayout: (done: () -> Unit) -> Unit,
    /** Loads the measurement before the move and the one after it and judges them; null if it could not be done. */
    private val computeValidation: (baselineId: String, reconfig: SavedReconfig, then: (ReconfigValidation.Result?) -> Unit) -> Unit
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

    /** Reconfigure: where the AP to move is now, and where the estimate says coverage gets better and worse (estimated, never measured). */
    var moveFrom: PointF? = null
        private set
    var improvedCells: List<PointF> = emptyList()
        private set

    /** Reconfigure: which AP is the strongest by signal at each measured point (a letter and a colour), and what each letter is. */
    data class DominantMark(val at: PointF, val letter: String, val color: Int)
    var dominantMarks: List<DominantMark> = emptyList()
        private set
    private var dominantLegend: String = ""
    var regressedCells: List<PointF> = emptyList()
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
        val c = HomeModeController(viewModel, HomeSessionStore(projectDirectory), activity.lifecycleScope, settingsParams = homeParams, routerSpot = routerSpot, aps = apsLayout, ssidHint = settingsSsid)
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

    /** *Reconfigure my access points*: works from the APs already placed (those with radios), at the network of the settings. */
    /** In Mixed mode, how the AP to be planned will connect. */
    fun setNewApConnection(wired: Boolean) = controller?.setNewApConnection(wired)

    fun enterReconfigure(): Boolean {
        val c = controller ?: return false
        val ssid = (c.ui.value?.session?.ssid?.takeIf { it.isNotBlank() } ?: settingsSsid()).trim()
        viewModel.setScanMode(SurveyScanMode.STOP_AND_GO)
        return c.enterReconfigure(ssid)
    }

    /** Back to placing a new AP (the session and its readings are kept). */
    fun placeNewAp() = controller?.placeNewAp()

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
        // Reconfigure: the zone, the best spot, the AP to move and the cells that get better or worse (estimated).
        val move = view?.reconfig as? HomeReconfigure.Move
        val showMove = next != null && next.session.step == HomeStep.RESULT && move != null
        fun px(p: HomePoint) = HomeBridge.toPixel(p, viewModel.screenState.value.metersPerUnit).let { PointF(it.x, it.y) }
        if (showMove) {
            zone = move!!.zone.map(::px)
            zoneCellPx = (move.cellM / scale).toFloat()
            moveFrom = px(move.from)
            improvedCells = move.improvedCells.map(::px)
            regressedCells = move.regressedCells.map(::px)
        } else {
            moveFrom = null
            improvedCells = emptyList()
            regressedCells = emptyList()
        }
        // The AP that is strongest at each measured point (by signal: not the AP a device would be connected to), in the band that weighs most.
        if (next != null && next.session.step == HomeStep.RESULT && view?.reconfig != null) {
            val diag = controller?.diagnose()
            val weights = (view.reconfig as? HomeReconfigure.Move)?.used?.weights ?: (view.reconfig as? HomeReconfigure.Keep)?.used?.weights ?: emptyMap()
            val band = diag?.bands?.maxByOrNull { weights[it.band] ?: 0 }
            val ids = band?.dominant?.map { it.apId }?.distinct()?.sorted().orEmpty()
            val palette = intArrayOf(0xFF1F77B4.toInt(), 0xFFD62728.toInt(), 0xFF2CA02C.toInt(), 0xFF9467BD.toInt(), 0xFFFF7F0E.toInt(), 0xFF17BECF.toInt(), 0xFF8C564B.toInt(), 0xFFE377C2.toInt())
            dominantMarks = band?.dominant.orEmpty().map { pt ->
                val i = ids.indexOf(pt.apId)
                DominantMark(px(HomePoint(pt.x, pt.y)), ('A' + i % 26).toString(), palette[i % palette.size])
            }
            dominantLegend = ids.mapIndexed { i, id -> "${'A' + i % 26} = ${apName(id)}" }.joinToString(" · ").let { if (it.isEmpty() || band == null) "" else "${bandName(band.band)}: $it" }
        } else {
            dominantMarks = emptyList()
            dominantLegend = ""
        }
        val computed = when {
            showMove -> px(move!!.best)
            showZone -> recommendation!!.best?.let(::px)
            else -> null
        }
        if (computed != best) controller?.recommendedSpot = null // a new recommendation replaces the user's move
        best = computed
        if (next != null && next.session.step == HomeStep.RESULT && lastStep != HomeStep.RESULT) {
            if (view?.reconfig != null) showReconfigResult(view.reconfig!!, next.view)
            else if (recommendation != null) showResult(recommendation, next.view)
        }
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
            HomeAction.I_MOVED_IT -> R.string.home_action_moved_it
            HomeAction.SEE_VALIDATION -> R.string.home_action_see_validation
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
        HomeStatus.SHOWING_KEEP -> activity.getString(R.string.home_status_showing_keep)
        HomeStatus.MARK_NEW_NODE -> activity.getString(R.string.home_status_mark_new_node)
        HomeStatus.SCAN_NEW_NODE -> activity.getString(R.string.home_status_scan_new_node)
        HomeStatus.CHECK_RING -> activity.getString(R.string.home_status_check_ring, view.target - view.measured)
        HomeStatus.VALIDATION_READY -> activity.getString(R.string.home_status_validation_ready)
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
                        if (baseline != null) controller?.checkStarted(baseline, at.x, at.y, apId)
                    }
                }
            }
            is HomeModeController.Event.MovedIt -> {
                // The AP goes where it was recommended, as a new version of the layout (a physical change): the user places it
                // for real and confirms it, and only then does the next dated measurement start, asking for the same spots.
                val r = event.reconfig
                Toast.makeText(activity, R.string.home_move_confirm_hint, Toast.LENGTH_LONG).show()
                val nodes = ui?.session?.nodes.orEmpty().map { MeasurementNode(it.id, it.x, it.y, it.bssids) }
                placeMovedAp(r.apId, r.toX, r.toY) {
                    startMeasurement(activity.getString(R.string.home_reconfig_measurement_name, apName(r.apId)), nodes) { baseline ->
                        if (baseline != null) saveLayout(baseline, nodes)
                        if (baseline != null) controller?.reconfigureStarted(baseline)
                    }
                }
            }
            is HomeModeController.Event.AskApConnection -> MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.home_ask_connection_title, apName(event.apId)))
                .setMessage(R.string.home_ask_connection_message)
                .setPositiveButton(R.string.aps_connection_wireless) { _, _ -> setApConnection(event.apId, ApMark.WIRELESS); Toast.makeText(activity, R.string.home_ask_connection_done, Toast.LENGTH_LONG).show() }
                .setNegativeButton(R.string.aps_connection_wired) { _, _ -> setApConnection(event.apId, ApMark.WIRED); Toast.makeText(activity, R.string.home_ask_connection_done, Toast.LENGTH_LONG).show() }
                .show()
            is HomeModeController.Event.ShowValidation -> computeValidation(event.baselineId, event.reconfig) { result ->
                if (result == null) Toast.makeText(activity, R.string.home_validation_failed, Toast.LENGTH_LONG).show() else showValidation(result)
            }
            is HomeModeController.Event.ReconfigureNeeds -> Toast.makeText(activity, when (event.reason) {
                HomeRefusal.NO_NETWORK -> R.string.home_reconfigure_needs_network
                HomeRefusal.NO_ROUTER -> R.string.home_reconfigure_needs_aps
                else -> R.string.home_reconfigure_needs_radios
            }, Toast.LENGTH_LONG).show()
            is HomeModeController.Event.RadiosLearned -> setApRadios(event.nodeId, event.bssids)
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
            val weights = r.bands.joinToString(" · ") { "${activity.bandLabel(it.band)} ${Math.round(it.weightPct).toInt()} %" }
            lines += activity.getString(R.string.home_result_profile, activity.getString(OptimizationText.profileName(r.used.profile)), weights)
        }
        when {
            !r.needed -> lines += activity.getString(R.string.home_result_not_needed)
            r.best == null -> lines += activity.getString(R.string.home_result_no_gain)
            else -> r.bands.forEach {
                lines += activity.getString(R.string.home_result_band, it.band, Math.round(it.coveredBeforePct).toInt(), Math.round(it.coveredAfterPct).toInt(), confidence(it.confidence))
            }
        }
        r.priorityBandMissing?.let { lines += activity.getString(R.string.home_result_priority_missing, activity.bandLabel(it)) }
        OptimizationText.backhaulNote(r.backhaul)?.let { lines += activity.getString(it) }
        r.unsupported.forEach { lines += activity.getString(R.string.home_result_unsupported, activity.bandLabel(it)) }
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

    // --- Reconfigure: the answer, the diagnosis and the verdict -------------------------------------------

    private fun bandName(b: String) = activity.bandLabel(b)

    private fun pct(v: Double) = Math.round(v).toInt()

    /** What the engine says: move one AP (with the numbers, said to be estimated), keep things, or what is missing. Always experimental. */
    private fun showReconfigResult(advice: HomeReconfigure.Advice, view: HomeView) {
        val lines = mutableListOf(activity.getString(R.string.reconfig_experimental))
        when (advice) {
            is HomeReconfigure.Move -> {
                val from = advice.from
                lines += activity.getString(R.string.reconfig_move, apName(advice.apId), from.x, from.y, advice.best.x, advice.best.y)
                lines += activity.getString(R.string.home_result_profile, activity.getString(OptimizationText.profileName(advice.used.profile)), advice.bands.joinToString(" · ") { "${bandName(it.band)} ${pct(it.weightPct)} %" })
                lines += activity.getString(R.string.reconfig_estimated_header)
                advice.bands.forEach { lines += activity.getString(R.string.reconfig_band, bandName(it.band), pct(it.coveredBeforePct), pct(it.coveredAfterPct)) }
                if (advice.regressions.isNotEmpty()) lines += activity.getString(R.string.reconfig_regressions, advice.regressions.joinToString(", ") { bandName(it.band) })
                OptimizationText.backhaulNote(advice.backhaul)?.let { lines += activity.getString(it) }
                advice.linkDbm?.let { lines += activity.getString(R.string.reconfig_link, Math.round(it).toInt()) }
                lines += activity.getString(R.string.reconfig_confidence, activity.getString(if (advice.confidence == Confidence.MEDIUM) R.string.home_confidence_medium else R.string.home_confidence_low))
                advice.priorityBandMissing?.let { lines += activity.getString(R.string.home_result_priority_missing, bandName(it)) }
                advice.alternative?.let { lines += activity.getString(R.string.reconfig_alternative, apName(it.apId), it.best.x, it.best.y) }
                lines += activity.getString(R.string.reconfig_pending_validation)
            }
            is HomeReconfigure.Keep -> {
                lines += activity.getString(when (advice.reason) {
                    HomeReconfigure.KeepReason.NO_MOVABLE_AP -> R.string.reconfig_keep_no_movable
                    HomeReconfigure.KeepReason.NOT_CHARACTERISED -> R.string.reconfig_keep_not_characterised
                    HomeReconfigure.KeepReason.NO_CONVINCING_GAIN -> R.string.reconfig_keep_no_gain
                })
                advice.bands.forEach { lines += activity.getString(R.string.reconfig_keep_band, bandName(it.band), pct(it.coveredBeforePct)) }
                if (advice.notCharacterised.isNotEmpty()) lines += activity.getString(R.string.reconfig_not_characterised, advice.notCharacterised.joinToString(", ") { apName(it) })
                advice.priorityBandMissing?.let { lines += activity.getString(R.string.home_result_priority_missing, bandName(it)) }
            }
            is HomeReconfigure.NeedData -> lines += activity.getString(R.string.reconfig_need_data)
        }
        if (dominantLegend.isNotEmpty()) lines += activity.getString(R.string.reconfig_dominant_legend, dominantLegend)
        (advice as? HomeReconfigure.Move)?.notHeard.orEmpty().forEach { lines += activity.getString(R.string.home_result_not_heard, it) }
        lines += ""
        lines += activity.getString(R.string.reconfig_limit)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.reconfig_title)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.home_result_close, null)
            .setNeutralButton(R.string.reconfig_diagnosis) { _, _ -> showDiagnosis() }
            .setNegativeButton(R.string.home_result_more) { _, _ -> controller?.backToMeasure() }
            .show()
    }

    /** How the APs stand now: measured at the points, and (said to be estimated) over the house. */
    fun showDiagnosis() {
        val d = controller?.diagnose()
        if (d == null) return Toast.makeText(activity, R.string.reconfig_diagnosis_none, Toast.LENGTH_LONG).show()
        val lines = mutableListOf<String>()
        d.bands.forEach { b ->
            lines += activity.getString(R.string.reconfig_diag_band, bandName(b.band), pct(b.measuredCoveredPct), pct(b.weakPointsPct), pct(b.noSignalPointsPct))
            if (b.medianDbm != null && b.p10Dbm != null) lines += activity.getString(R.string.reconfig_diag_levels, Math.round(b.medianDbm).toInt(), Math.round(b.p10Dbm).toInt())
            lines += activity.getString(R.string.reconfig_diag_estimated, pct(b.estimatedCoveredPct))
            b.aps.forEach { a ->
                val underused = if (a.possiblyUnderused) " · " + activity.getString(R.string.reconfig_diag_underused) else ""
                lines += "  " + activity.getString(R.string.reconfig_diag_ap, apName(a.apId), pct(a.dominantPointsPct), pct(a.exclusiveAreaPct), pct(a.overlapAreaPct)) +
                    (a.linkDbm?.let { " · " + activity.getString(R.string.reconfig_link, Math.round(it).toInt()) } ?: "") + underused
            }
            lines += ""
        }
        if (d.notCharacterised.isNotEmpty()) lines += activity.getString(R.string.reconfig_not_characterised, d.notCharacterised.joinToString(", ") { apName(it) })
        lines += activity.getString(R.string.reconfig_diag_note)
        MaterialAlertDialogBuilder(activity).setTitle(R.string.reconfig_diagnosis).setMessage(lines.joinToString("\n")).setPositiveButton(R.string.home_result_close, null).show()
    }

    /** The verdict after measuring again: the numbers on the common points, the forecast against what happened, and the three ways on. */
    private fun showValidation(r: ReconfigValidation.Result) {
        val lines = mutableListOf(activity.getString(R.string.reconfig_experimental))
        lines += activity.getString(when (r.why) {
            ReconfigValidation.Why.IMPROVED -> R.string.validation_improved
            ReconfigValidation.Why.WORSE -> R.string.validation_worse
            ReconfigValidation.Why.SEVERE_REGRESSION -> R.string.validation_severe
            ReconfigValidation.Why.FEW_POINTS -> R.string.validation_few
            ReconfigValidation.Why.NOT_ALL_REPEATED -> R.string.validation_pending
            ReconfigValidation.Why.NO_CLEAR_CHANGE -> R.string.validation_no_change
        }, r.pendingPoints)
        lines += activity.getString(R.string.validation_measured_header, r.comparablePoints)
        r.bands.forEach { lines += activity.getString(R.string.validation_band, bandName(it.band), pct(it.weightPct), pct(it.beforeCoveredPct), pct(it.afterCoveredPct), it.meanDeltaDb?.let { d -> String.format(java.util.Locale.ROOT, "%+.1f dB", d) } ?: "—") }
        if (r.predicted.isNotEmpty()) {
            lines += activity.getString(R.string.validation_forecast_header)
            r.predicted.forEach { lines += activity.getString(R.string.validation_forecast, bandName(it.band), it.points, pct(it.predictedCoveredPct), pct(it.realCoveredPct), it.meanErrorDb) }
        }
        if (r.pairedByDistance > 0) lines += activity.getString(R.string.compare_paired, r.pairedByDistance, 2.0)
        lines += ""
        lines += activity.getString(R.string.validation_points_not_area)
        fun saved(decision: String) = SavedValidation(
            System.currentTimeMillis(), r.conclusion.name.lowercase(), r.why.name.lowercase(), r.weightedGainPoints, r.comparablePoints, r.pairedByDistance,
            r.bands.map { SavedValidationBand(it.band, it.weightPct, it.points, it.beforeCoveredPct, it.afterCoveredPct, it.meanDeltaDb) },
            r.predicted.map { SavedPredictedVsReal(it.band, it.points, it.meanErrorDb, it.predictedCoveredPct, it.realCoveredPct) }, decision
        )
        val keep = { controller?.validationDecided(saved(HomeModeController.DECISION_KEEP)); Unit }
        val revert = { placeRevertedLayout { controller?.validationDecided(saved(HomeModeController.DECISION_REVERT)) } }
        val more = { controller?.validationDecided(saved(HomeModeController.DECISION_MORE)); Unit }
        val (positive, neutral, negative) = when (r.conclusion) {
            ReconfigValidation.Conclusion.KEEP_NEW -> Triple(R.string.validation_keep to keep, R.string.validation_revert to revert, R.string.validation_more to more)
            ReconfigValidation.Conclusion.REVERT_TO_PREVIOUS -> Triple(R.string.validation_revert to revert, R.string.validation_keep to keep, R.string.validation_more to more)
            ReconfigValidation.Conclusion.MORE_MEASUREMENTS -> Triple(R.string.validation_more to more, R.string.validation_keep to keep, R.string.validation_revert to revert)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(when (r.conclusion) {
                ReconfigValidation.Conclusion.KEEP_NEW -> R.string.validation_title_keep
                ReconfigValidation.Conclusion.REVERT_TO_PREVIOUS -> R.string.validation_title_revert
                ReconfigValidation.Conclusion.MORE_MEASUREMENTS -> R.string.validation_title_more
            })
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(positive.first) { _, _ -> positive.second() }
            .setNeutralButton(neutral.first) { _, _ -> neutral.second() }
            .setNegativeButton(negative.first) { _, _ -> negative.second() }
            .setCancelable(false)
            .show()
    }
}
