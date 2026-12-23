package com.mpedreira.nimwifi

import android.content.res.ColorStateList
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewConfiguration
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.view.isVisible
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.activity.addCallback
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.mpedreira.nimwifi.databinding.ActivitySurveyBinding
import com.mpedreira.nimwifi.databinding.DialogFloorNameBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SurveyActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySurveyBinding
    private val viewModel: MainViewModel by viewModels()
    private val projectRepository by lazy { ProjectRepository(applicationContext) }
    private val throughputSettingsStore by lazy { ThroughputSettingsStore(applicationContext) }
    private val surveyGuideStore by lazy { SurveyGuideSettingsStore(applicationContext) }
    /** Suggestion currently drawn on the map (floor-plan pixels), if any. */
    private var currentSuggestion: SurveyCoordinate? = null
    /** Last finger-down position on the map, for long-press moves of the suggestion. */
    private var lastMapDownX = 0f
    private var lastMapDownY = 0f
    private val noteImageMetadataReader by lazy { NoteImageMetadataReader(contentResolver) }
    private lateinit var wifiScanner: WifiScanner
    private lateinit var androidCoordinator: SurveyAndroidCoordinator

    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f
    private var tempPhotoUriForNote: Uri? = null
    /** The note being created was started with *Photo*: the camera opens as soon as its dialog is shown. */
    private var photoFirst = false
    private var activeNoteDialogPreview: ImageView? = null
    private var currentMapUri: Uri? = null
    private var currentFloorPlanId: String? = null
    private var currentProjectId: String? = null
    private var currentProjectTitle: String = ""
    private var currentFloorId: String? = null
    private var availableFloors: List<FloorOption> = emptyList()
    private var isProjectReady = false
    private var saveFailureSnackbar: com.google.android.material.snackbar.Snackbar? = null
    /** The configuration screen may change the guide (SSID, profile): redraw on return. */
    private val configurationLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        syncOptionChecks()
        applyMeasureOption()
        homeMode.paramsChanged()
        renderMap(viewModel.screenState.value)
    }
    private var trackingStatusJob: Job? = null
    private var stopAndGoScanJob: Job? = null
    /** What the floor holds (points, routes, notes; pending/measured counts): shown in the mode dialog, no longer in the footer. */
    private var surveySummary: CharSequence = ""

    /** The first time a floor is opened: the scale, then how to measure, and the confirmation before starting. */
    private val startFlow: SurveyStartFlow by lazy {
        SurveyStartFlow(
            this, surveyGuideStore,
            hasScaleNow = { hasScale() },
            calibrate = { viewModel.enterCalibrationMode() },
            showPicker = { showModePicker() }
        )
    }

    /** After the first readings the APs without radios get the app's proposal (the network of Home, else the map's). */
    private fun proposeApRadios(state: SurveyScreenState) {
        if (state.scanPoints.isEmpty() || !apMode.hasOpenAps()) return
        val ssid = homeMode.network() ?: mapSsid(state) ?: return
        val scale = state.metersPerUnit?.takeIf { it > 0.0 }
        val map = state.mapInfo ?: return
        // About 8 m from the AP, or a sixth of the plan's width without a scale.
        val reach = scale?.let { (AP_RADIO_REACH_METERS / it).toFloat() } ?: (map.width / 6f)
        apMode.proposeRadios(state.scanPoints, ssid, reach)
    }

    /** The network being surveyed, for telling a foreign radio with its name from a neighbour's. Blank when that is switched off. */
    private fun rogueOwnSsid(state: SurveyScreenState): String =
        if (surveyGuideStore.rogueFlagOwnNetwork()) (homeMode.network() ?: mapSsid(state)).orEmpty() else ""

    /** The foreign radios of the floor: the ones that own the network's name first, then the strongest, with channel and where they are heard. */
    private fun showRogueList() {
        val state = viewModel.screenState.value
        if (!RogueAps.available(apMode.history)) return Toast.makeText(this, R.string.rogue_needs_radios, Toast.LENGTH_LONG).show()
        val radios = RogueAps.radios(state.scanPoints, apMode.history, surveyGuideStore.rogueMinDbm(), rogueOwnSsid(state))
        if (radios.isEmpty()) return Toast.makeText(this, getString(R.string.rogue_list_none, surveyGuideStore.rogueMinDbm()), Toast.LENGTH_LONG).show()
        val lines = mutableListOf(getString(R.string.rogue_list_intro, radios.size, surveyGuideStore.rogueMinDbm()))
        val own = radios.filter { it.kind == RogueAps.Kind.SAME_NETWORK_UNPLACED }
        if (own.isNotEmpty()) lines += getString(R.string.rogue_list_own, own.size)
        radios.take(MAX_ROGUE_LISTED).forEach { r ->
            val mark = if (r.kind == RogueAps.Kind.SAME_NETWORK_UNPLACED) "⚠ " else ""
            lines += mark + getString(R.string.rogue_list_item, r.ssid.ifBlank { getString(R.string.rogue_hidden) }, r.band?.let(::bandLabel) ?: "?", r.channel?.toString() ?: "?", r.bestDbm, resources.getQuantityString(R.plurals.rogue_points, r.points, r.points), r.bssid)
        }
        if (radios.size > MAX_ROGUE_LISTED) lines += getString(R.string.rogue_list_more, radios.size - MAX_ROGUE_LISTED)
        MaterialAlertDialogBuilder(this).setTitle(R.string.action_rogue_list).setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.home_result_close, null).show()
    }

    private var groupsFloorId: String? = null
    private var groupsCache: List<RadioGroup> = emptyList()

    /** The radios joined into one AP on this floor (read once per floor, kept up to date when they are edited). */
    private fun radioGroups(): List<RadioGroup> {
        val floorId = currentFloorId ?: return emptyList()
        val projectId = currentProjectId ?: return emptyList()
        if (groupsFloorId != floorId) {
            groupsCache = runCatching { RadioGroupStore(projectRepository.directoryOf(projectId)).load(floorId) }.getOrDefault(emptyList())
            groupsFloorId = floorId
        }
        return groupsCache
    }

    private fun saveRadioGroups(groups: List<RadioGroup>) {
        val floorId = currentFloorId ?: return
        val projectId = currentProjectId ?: return
        runCatching { RadioGroupStore(projectRepository.directoryOf(projectId)).save(floorId, groups) }
            .onSuccess { groupsCache = groups; groupsFloorId = floorId; renderMap(viewModel.screenState.value) }
            .onFailure { Toast.makeText(this, R.string.radio_groups_save_failed, Toast.LENGTH_LONG).show() }
    }

    /** *Join radios of an AP*: the existing groups and a new one, for APs the user does not want to place on the plan. */
    private fun showRadioGroups() {
        val groups = radioGroups()
        if (groups.isEmpty()) return newRadioGroup()
        MaterialAlertDialogBuilder(this).setTitle(R.string.action_radio_groups)
            .setItems(groups.map { getString(R.string.radio_groups_item, it.name, it.bssids.size) }.toTypedArray()) { _, which -> showRadioGroup(groups, groups[which]) }
            .setPositiveButton(R.string.radio_groups_new) { _, _ -> newRadioGroup() }
            .setNegativeButton(R.string.home_result_close, null).show()
    }

    /** One group: its radios, and the way to delete it. */
    private fun showRadioGroup(groups: List<RadioGroup>, group: RadioGroup) {
        MaterialAlertDialogBuilder(this).setTitle(group.name).setMessage(group.bssids.joinToString("\n"))
            .setPositiveButton(R.string.radio_groups_delete) { _, _ -> saveRadioGroups(RadioGroupOps.remove(groups, group.id)) }
            .setNegativeButton(R.string.home_result_close, null).show()
    }

    private fun newRadioGroup() {
        val state = viewModel.screenState.value
        val ssid = mapDerivations.network(state, surveyGuideStore.load())?.ssid
            ?: return Toast.makeText(this, R.string.radio_groups_no_scans, Toast.LENGTH_LONG).show()
        val placed = apMode.history.current.aps.flatMap { ap -> ap.bssids.map { it to ap.name } }.toMap()
        class Radio(val bssid: String, val level: Int, val frequency: Int)
        val radios = state.scanPoints.flatMap { it.wifiNetworks }.filter { it.ssid == ssid && it.hasSignal() }
            .groupBy { it.bssid.lowercase() }.map { (b, list) -> list.maxBy { it.level }.let { Radio(b, it.level, it.frequency) } }
            .filter { it.bssid !in placed }.sortedByDescending { it.level }.take(MAX_RADIOS_LISTED)
        if (radios.size < 2) return Toast.makeText(this, getString(R.string.radio_groups_few, ssid), Toast.LENGTH_LONG).show()
        val grouped = radioGroups()
        val labels = radios.map { r ->
            val band = WifiBands.of(r.frequency)?.let(::bandLabel) ?: "?"
            val inGroup = RadioGroupOps.groupOf(grouped, r.bssid)?.let { " → ${it.name}" }.orEmpty()
            "${r.bssid} · $band · ${r.level} dBm$inGroup"
        }.toTypedArray()
        val checked = BooleanArray(radios.size)
        MaterialAlertDialogBuilder(this).setTitle(getString(R.string.radio_groups_pick, ssid))
            .setMultiChoiceItems(labels, checked) { _, which, on -> checked[which] = on }
            .setPositiveButton(R.string.radio_groups_next) { _, _ ->
                val chosen = radios.filterIndexed { i, _ -> checked[i] }.map { it.bssid }
                if (chosen.size < 2) return@setPositiveButton Toast.makeText(this, R.string.radio_groups_need_two, Toast.LENGTH_LONG).show()
                val input = EditText(this).apply { setText(getString(R.string.radio_groups_default_name, grouped.size + 1)); setSelection(text.length); setSingleLine() }
                MaterialAlertDialogBuilder(this).setTitle(R.string.radio_groups_name).setView(input)
                    .setPositiveButton(android.R.string.ok) { _, _ -> saveRadioGroups(RadioGroupOps.join(grouped, input.text.toString(), chosen)) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** The APs of the other floors that each floor hears, from the readings alone (no model of the building). */
    private fun showCrossFloor() {
        val projectId = currentProjectId ?: return
        val floorId = currentFloorId ?: return
        if (availableFloors.size < 2) return Toast.makeText(this, R.string.cross_floor_needs_floors, Toast.LENGTH_LONG).show()
        val active = createProjectSnapshot() ?: return
        val minDbm = surveyGuideStore.rogueMinDbm()
        lifecycleScope.launch {
            val floors = withContext(Dispatchers.IO) {
                val store = ApLayoutStore(projectRepository.directoryOf(projectId))
                projectRepository.snapshotProject(projectId).floors.map { f ->
                    CrossFloorAps.FloorInput(f.id, f.name, if (f.id == floorId) active.scanPoints else f.survey.scanPoints, store.loadHistory(f.id))
                }
            }
            if (!CrossFloorAps.available(floors)) return@launch Toast.makeText(this@SurveyActivity, R.string.cross_floor_needs_radios, Toast.LENGTH_LONG).show()
            val reports = CrossFloorAps.of(floors, minDbm)
            if (reports.isEmpty()) return@launch Toast.makeText(this@SurveyActivity, R.string.cross_floor_no_readings, Toast.LENGTH_LONG).show()
            val lines = mutableListOf(getString(R.string.cross_floor_intro, minDbm))
            for (r in reports) {
                lines += ""
                lines += getString(R.string.cross_floor_floor, r.floorName, resources.getQuantityString(R.plurals.rogue_points, r.points, r.points))
                if (r.heard.isEmpty()) lines += getString(R.string.cross_floor_none)
                r.heard.forEach { h ->
                    lines += getString(R.string.cross_floor_item, h.apName, h.apFloorName, h.bestDbm, resources.getQuantityString(R.plurals.rogue_points, h.points, h.points))
                }
            }
            MaterialAlertDialogBuilder(this@SurveyActivity).setTitle(R.string.action_cross_floor).setMessage(lines.joinToString("\n"))
                .setPositiveButton(R.string.home_result_close, null).show()
        }
    }

    /** The full settings screen, of this project (its own options over the defaults) and the general ones. */
    private fun openConfiguration() {
        configurationLauncher.launch(Intent(this, ConfigurationActivity::class.java).putExtra(ConfigurationActivity.EXTRA_PROJECT_ID, currentProjectId))
    }

    /** The menu's ticks follow the settings screen (GPS, points coloured by verdict). */
    private fun syncOptionChecks() {
        binding.surveyToolbar.menu.findItem(R.id.action_rogue)?.isChecked = surveyGuideStore.rogueEnabled()
        binding.surveyToolbar.menu.findItem(R.id.action_record_gps)?.isChecked = surveyGuideStore.recordGps()
        binding.surveyToolbar.menu.findItem(R.id.action_points_by_verdict)?.isChecked = surveyGuideStore.pointsByVerdict()
    }

    /** What *Measure here* does comes from the settings (coverage, or coverage and the performance tests). */
    private fun applyMeasureOption() {
        viewModel.setMeasureAction(if (surveyGuideStore.measureWithPerformance()) PointMeasure.COVERAGE_AND_PERFORMANCE else PointMeasure.COVERAGE)
    }

    /** Opened from the projects screen to compare: asks the floor if there are several, then the two measurements. */
    private var compareOnLoad = false

    private fun startCompareFlow() {
        if (availableFloors.size < 2) return measurements.chooseComparison()
        val names = availableFloors.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.compare_choose_floor)
            .setItems(names) { _, which ->
                val floor = availableFloors[which]
                if (floor.id == currentFloorId) measurements.chooseComparison()
                else { compareOnLoad = true; switchFloor(floor.id) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The bands this phone cannot scan (6 GHz on a phone without it): kept apart from the bands that were simply not detected. */
    private fun phoneUnsupportedBands(): Set<String> {
        val wifi = getSystemService(android.net.wifi.WifiManager::class.java) ?: return emptySet()
        return if (runCatching { wifi.is6GHzBandSupported }.getOrDefault(true)) emptySet() else setOf(WifiBands.B6)
    }

    private fun hasScale(): Boolean = (viewModel.screenState.value.metersPerUnit ?: 0.0) > 0.0

    /** Puts the screen in [choice]; false when it cannot be used now (the reason is shown). */
    private fun applyMode(choice: SurveyModeChoice, needsRouter: Boolean = true): Boolean {
        if (apMode.active) apMode.exit(runDone = false)
        when (choice) {
            SurveyModeChoice.HOME -> {
                if (!hasScale()) { Toast.makeText(this, R.string.picker_needs_scale, Toast.LENGTH_LONG).show(); return false }
                if (needsRouter && apMode.layout.routerAp == null) {
                    // Home starts from the router: place it first, and come back to Home when done.
                    Toast.makeText(this, R.string.home_place_router_first, Toast.LENGTH_LONG).show()
                    apMode.enter(forceCorrect = true, done = {
                        if (apMode.layout.routerAp != null) applyMode(SurveyModeChoice.HOME)
                        else Toast.makeText(this, R.string.home_router_missing, Toast.LENGTH_LONG).show()
                    })
                    return true
                }
                homeMode.enter()
            }
            SurveyModeChoice.POINTS -> {
                if (homeMode.active) homeMode.leave()
                viewModel.setScanMode(SurveyScanMode.STOP_AND_GO)
                Toast.makeText(this, R.string.scan_hint_stop_and_go, Toast.LENGTH_SHORT).show()
            }
            SurveyModeChoice.CONTINUOUS -> {
                if (homeMode.active) homeMode.leave()
                viewModel.setScanMode(SurveyScanMode.CONTINUOUS)
                Toast.makeText(this, R.string.scan_hint_continuous, Toast.LENGTH_SHORT).show()
            }
        }
        setLayerActive(true)
        startFlow.chosen(choice)
        updateModeChip()
        return true
    }

    private fun setLayerActive(value: Boolean) {
        val p = currentProjectId ?: return
        val f = currentFloorId ?: return
        surveyGuideStore.setLayerActive(p, f, value)
    }

    private fun layerActive(): Boolean {
        val p = currentProjectId ?: return false
        val f = currentFloorId ?: return false
        return surveyGuideStore.layerActive(p, f)
    }

    /** The full-screen choice of how to measure; also reached from the menu to add another kind of measurement. */
    private fun showModePicker() {
        val state = viewModel.screenState.value
        SurveyModePicker.show(
            this, hasScale(), state.measureAction, surveySummary,
            SurveyModePicker.Actions(
                onMode = { choice -> if (choice == SurveyModeChoice.HOME) { showHomeActions(); true } else applyMode(choice) },
                onPlaceAps = { if (homeMode.active) homeMode.leave(); apMode.enter() },
                // The limits are drawn on the plan: they do not need the router, so Home opens straight to them.
                onLimits = { if (applyMode(SurveyModeChoice.HOME, needsRouter = false) && homeMode.active) homeMode.showLimits() },
                onSettings = ::openConfiguration,
                onMeasure = { m -> surveyGuideStore.setMeasureWithPerformance(m == PointMeasure.COVERAGE_AND_PERFORMANCE); viewModel.setMeasureAction(m) }
            )
        )
    }

    /** Inside Home, three ways on: place a new AP, reconfigure the ones there are, or validate what was done (the comparison). */
    private fun showHomeActions() {
        if (!hasScale()) { Toast.makeText(this, R.string.picker_needs_scale, Toast.LENGTH_LONG).show(); return }
        val items = listOf(
            getString(R.string.home_action_new_ap) to {
                if (applyMode(SurveyModeChoice.HOME)) {
                    homeMode.placeNewAp()
                    if (surveyGuideStore.optimization().connection == ConnectionMode.MIXED) askNewApConnection()
                }
            },
            getString(R.string.home_action_reconfigure) to {
                if (apMode.active) apMode.exit(runDone = false)
                if (homeMode.enterReconfigure()) { setLayerActive(true); startFlow.chosen(SurveyModeChoice.HOME); updateModeChip() }
            },
            getString(R.string.home_action_validate) to { measurements.chooseComparison() }
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.home_actions_title)
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** In Mixed mode: how will the AP to be placed connect? Asked once; the planning then uses the answer instead of the stricter case. */
    private fun askNewApConnection() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.home_mixed_ask_title)
            .setMessage(R.string.home_mixed_ask_message)
            .setPositiveButton(R.string.aps_connection_wireless) { _, _ -> homeMode.setNewApConnection(wired = false) }
            .setNegativeButton(R.string.aps_connection_wired) { _, _ -> homeMode.setNewApConnection(wired = true) }
            .setNeutralButton(R.string.home_mixed_ask_later, null)
            .show()
    }

    /** *New layer*: a new dated measurement of this floor (if it already holds data), then how to measure it. */
    private fun newLayer() {
        val state = viewModel.screenState.value
        if (state.interaction !is SurveyInteraction.Idle) return
        val hasData = state.scanPoints.isNotEmpty() || state.continuousScanSessions.isNotEmpty()
        if (hasData) measurements.askNew { showModePicker() } else showModePicker()
    }

    /** *Finish*: the layer is closed and saved, and the user goes back to the projects. */
    private fun finishLayer() {
        val state = viewModel.screenState.value
        if (state.isTracking) viewModel.stopContinuousTrack(lastTouchX, lastTouchY)
        else if (state.interaction !is SurveyInteraction.Idle) {
            Toast.makeText(this, R.string.floor_switch_busy, Toast.LENGTH_SHORT).show()
            return
        }
        setLayerActive(false)
        if (homeMode.active) homeMode.leave()
        finish() // onStop saves the project
    }

    /** Dated measurements of the open floor: list, new, switch, compare, evolution. */
    private val measurements: SurveyMeasurements by lazy {
        SurveyMeasurements(
            activity = this, viewModel = viewModel, repository = projectRepository,
            project = { currentProjectId?.let { p -> currentFloorId?.let { f -> p to f } } },
            snapshot = { createProjectSnapshot() },
            network = { homeMode.network() ?: mapSsid(viewModel.screenState.value) },
            coverageMinDbm = { surveyGuideStore.load().signal.primaryDbm },
            showBusy = ::showProjectOperationProgress, hideBusy = ::hideProjectOperation,
            onSwitched = { renderMap(viewModel.screenState.value); updateButtonStates(); updateSurveyModeUi(); updateModeChip(); layerBar.refresh() },
            onCompared = { before, after, result, text -> compareView.show(before, after, result, text) },
            apHistory = { apMode.history }
        )
    }

    /** The layers under the floor selector: the one on the plan, new, delete. */
    private val layerBar: SurveyLayerBar by lazy {
        SurveyLayerBar(this, binding, measurements, newLayer = ::newLayer, changed = { renderMap(viewModel.screenState.value); updateButtonStates(); updateModeChip() }, layerEnd = { apMode.showAt(it) })
    }

    /** A comparison of two measurements drawn on the plan. */
    private val compareView: SurveyCompareView by lazy {
        SurveyCompareView(
            activity = this, binding = binding, viewModel = viewModel,
            rerender = { renderMap(viewModel.screenState.value) },
            refreshControls = { updateSurveyModeUi(); updateModeChip(); updateButtonStates() }
        )
    }

    /** Home mode: what the footer and the plan show while it is on, and where taps and the main button go. */
    private val homeMode: SurveyHomeMode by lazy {
        SurveyHomeMode(
            activity = this, binding = binding, viewModel = viewModel,
            ensureScanAccess = { androidCoordinator.ensureWifiScanAccess() },
            rerender = { renderMap(viewModel.screenState.value) },
            refreshControls = { updateSurveyModeUi(); updateModeChip(); updateButtonStates() },
            settingsSsid = { surveyGuideStore.load().ssidFilter },
            rememberSsid = { ssid -> surveyGuideStore.save(surveyGuideStore.load().copy(ssidFilter = ssid)) },
            startMeasurement = { name, nodes, then -> measurements.startNew(name, "", nodes, copyPoints = true, then = then) },
            saveLayout = { id, nodes -> measurements.setLayout(id, nodes) },
            homeParams = { surveyGuideStore.homeParams(phoneUnsupportedBands()) },
            routerSpot = { apMode.layout.routerAp?.let { HomeSpot(it.x, it.y) } },
            placeRecommendedAp = { x, y, done -> apMode.placeRecommended(x, y, done) },
            apSpot = { id -> apMode.spot(id) },
            apsLayout = { apMode.layout },
            setApRadios = { node, bssids -> apMode.setRadios(node, bssids) },
            setApConnection = { id, connection -> apMode.setConnection(id, connection) },
            apName = { id -> apMode.layout.aps.firstOrNull { it.id == id }?.name ?: id },
            placeMovedAp = { id, x, y, done -> apMode.placeMoved(id, x, y, done) },
            placeRevertedLayout = { done -> apMode.placeReverted(done) },
            computeValidation = { baseline, r, then -> measurements.validateReconfig(baseline, r, then) }
        )
    }

    /** *Place the APs*: the access points of the floor, shared by every measurement. */
    private val apMode: SurveyApMode by lazy {
        SurveyApMode(
            activity = this, binding = binding, viewModel = viewModel,
            rerender = { renderMap(viewModel.screenState.value); updateSurveyModeUi(); updateModeChip(); updateButtonStates() },
            touchRadiusPx = { x, _ ->
                val edge = getOriginalImageCoordinates(binding.mapImageView, lastMapDownX + POINT_TOUCH_RADIUS_DP * resources.displayMetrics.density, lastMapDownY)
                edge?.let { kotlin.math.abs(it[0] - x) } ?: 0f
            },
            connectionMode = { surveyGuideStore.optimization().connection }
        )
    }

    private val activeTests by lazy { ActiveTestsController(this, viewModel) { binding.surveyStatusText } }

    //<editor-fold desc="Lifecycle & Setup">
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wifiScanner = WifiScanner(applicationContext, lifecycle)
        // Position readings for each scan and route (the reader holds only the application context).
        // Only while the user has the option on (read each time, so changing it takes effect at once).
        val locationReader = LocationReader(applicationContext)
        val gpsOption = SurveyGuideSettingsStore(applicationContext)
        viewModel.gpsSource = { if (gpsOption.recordGps()) locationReader.read() else null }
        setupAndroidCoordinator()
        val projectId = intent.getStringExtra(EXTRA_PROJECT_ID)
        if (projectId.isNullOrBlank()) {
            finish()
            return
        }
        currentProjectId = projectId
        compareOnLoad = intent.getBooleanExtra(EXTRA_COMPARE, false)
        surveyGuideStore.projectId = projectId // the options of this project, over the defaults
        currentProjectTitle = savedInstanceState?.getString(STATE_PROJECT_TITLE).orEmpty()
        currentFloorId = savedInstanceState?.getString(STATE_CURRENT_FLOOR_ID)
        val restoredIds = savedInstanceState?.getStringArrayList(STATE_FLOOR_IDS).orEmpty()
        val restoredNames = savedInstanceState?.getStringArrayList(STATE_FLOOR_NAMES).orEmpty()
        if (restoredIds.size == restoredNames.size) {
            availableFloors = restoredIds.zip(restoredNames).map { FloorOption(it.first, it.second) }
        }
        lastTouchX = savedInstanceState?.getFloat(STATE_LAST_TOUCH_X) ?: lastTouchX
        lastTouchY = savedInstanceState?.getFloat(STATE_LAST_TOUCH_Y) ?: lastTouchY
        currentMapUri = savedInstanceState?.getString(STATE_CURRENT_MAP_URI)?.let(Uri::parse)
        // RC4 · 3: the selected action survives recreation (also after a process death).
        savedInstanceState?.getString(STATE_MEASURE_ACTION)?.let { name ->
            PointMeasure.entries.firstOrNull { it.name == name }?.let(viewModel::setMeasureAction)
        }
        binding = ActivitySurveyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()
        setupWorkspaceChrome()
        setupClickListeners()
        setupSurveyGuideGestures()
        onBackPressedDispatcher.addCallback(this) {
            val blockingProjectOperation = binding.projectOperationOverlay.visibility == View.VISIBLE &&
                binding.projectOperationProgress.visibility == View.VISIBLE
            if (blockingProjectOperation) return@addCallback
            // Back undoes what is half done before it leaves: a comparison, a calibration, a note, a route about to start.
            if (compareView.active) return@addCallback compareView.close()
            when (viewModel.screenState.value.interaction) {
                is SurveyInteraction.Calibration -> { viewModel.clearCalibration(); binding.pointsOverlay.setCalibrationLine(emptyList()); startFlow.calibrationEnded() }
                SurveyInteraction.NotePlacement -> viewModel.finishNotePlacement()
                SurveyInteraction.AwaitingContinuousStart -> viewModel.cancelContinuousStart()
                else -> if (canChangeFloor()) finish()
            }
        }
        setupObservers()
        setupBackgroundObservers()
        showFirstTimeWarningIfNeeded()
        val interruptedOperation = if (savedInstanceState != null) {
            viewModel.recoverAfterActivityRecreation()
        } else {
            null
        }
        if (interruptedOperation != null || !restoreRetainedProject()) loadProject(projectId)
    }

    override fun onStop() {
        if (isProjectReady) persistCurrentProject()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // The configuration screen or an import may have changed the requirements.
        refreshVerdictRequirements()
        androidCoordinator.resumePendingScanAccess()
        refreshScanThrottle()
        if (viewModel.rfPendingPoint() != null) {
            // Coming back with the limit switched off: the pending point can be scanned now. Otherwise the notice is still due.
            if (scanThrottle == ScanThrottle.UNLIMITED) retryPendingRfScan()
            else showScanNotice(R.string.scan_limited_point_pending) { retryPendingRfScan() }
        }
        if (isProjectReady && viewModel.screenState.value.isTracking) {
            startContinuousScanningLoop()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putFloat(STATE_LAST_TOUCH_X, lastTouchX)
        outState.putFloat(STATE_LAST_TOUCH_Y, lastTouchY)
        currentMapUri?.let { outState.putString(STATE_CURRENT_MAP_URI, it.toString()) }
        currentFloorId?.let { outState.putString(STATE_CURRENT_FLOOR_ID, it) }
        outState.putStringArrayList(STATE_FLOOR_IDS, ArrayList(availableFloors.map(FloorOption::id)))
        outState.putStringArrayList(STATE_FLOOR_NAMES, ArrayList(availableFloors.map(FloorOption::name)))
        outState.putString(STATE_PROJECT_TITLE, currentProjectTitle)
        outState.putString(STATE_MEASURE_ACTION, viewModel.screenState.value.measureAction.name)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        trackingStatusJob?.cancel()
        stopAndGoScanJob?.cancel()
        activeTests.close()
        // Leaving the survey ends its runs (the ViewModel is cleared; it ends its own capture).
        if (isFinishing) SurveyForegroundService.release(applicationContext, SurveyForegroundService.REASON_TESTS)
        wifiScanner.close()
        androidCoordinator.close()
        super.onDestroy()
    }

    private fun setupAndroidCoordinator() {
        androidCoordinator = SurveyAndroidCoordinator(
            activity = this,
            wifiScanner = wifiScanner,
            callbacks = object : SurveyAndroidCoordinator.Callbacks {
                override fun onNoteImageSelected(uri: Uri) {
                    tempPhotoUriForNote = uri
                    activeNoteDialogPreview?.apply {
                        load(uri) {
                            size(NOTE_PREVIEW_MAX_SIZE_PX)
                            crossfade(false)
                        }
                        visibility = View.VISIBLE
                    }
                }

                override fun onPictureCaptured(success: Boolean) {
                    if (success) {
                        val taken = tempPhotoUriForNote
                        lifecycleScope.launch {
                            // The camera's file is reduced before anything else sees it: it is documentation, not art.
                            if (taken != null) withContext(Dispatchers.IO) { PhotoShrink.shrink(contentResolver, taken) }
                            activeNoteDialogPreview?.apply {
                                load(tempPhotoUriForNote) {
                                    size(NOTE_PREVIEW_MAX_SIZE_PX)
                                    crossfade(false)
                                }
                                visibility = View.VISIBLE
                            }
                        }
                    } else {
                        tempPhotoUriForNote = null
                    }
                }

                override fun onFloorMapSelected(uri: Uri?) {
                    if (uri == null) viewModel.finishProjectOperation(ProjectOperation.FLOOR_MAP_SELECTION)
                    else showAddFloorDialog(uri)
                }

                override fun onExportDestinationSelected(uri: Uri?, bundle: Boolean) {
                    if (viewModel.screenState.value.interaction !=
                        SurveyInteraction.ProjectBusy(ProjectOperation.EXPORT_DESTINATION)
                    ) return
                    if (uri == null) viewModel.finishProjectOperation(ProjectOperation.EXPORT_DESTINATION)
                    else exportProject(uri, bundle)
                }

                override fun onPointTemplateSelected(uri: Uri?) {
                    val floorKey = currentFloorId
                    if (uri != null && floorKey != null) {
                        activeTests.importPointTemplate(uri, floorKey, currentMapUri?.path?.let(::File), currentFloorPlanId) {
                            currentFloorId == floorKey
                        }
                    }
                }

                override fun onScanAccessReady() = startPendingScanAction()

                override fun pendingScanAccess() = viewModel.pendingScanAccess()

                override fun transitionScanAccess(expected: ScanAccessStep, next: ScanAccessStep) =
                    viewModel.transitionScanAccess(expected, next)

                override fun onScanAccessRejected(reason: ScanAccessRejection) {
                    viewModel.cancelPendingScanRequest()
                    val message = when (reason) {
                        ScanAccessRejection.WIFI_DISABLED -> R.string.wifi_not_enabled
                        ScanAccessRejection.LOCATION_DISABLED -> R.string.location_not_enabled
                        ScanAccessRejection.PERMISSION_DENIED -> R.string.precise_location_required_title
                        ScanAccessRejection.SETTINGS_UNAVAILABLE -> R.string.app_settings_unavailable
                    }
                    Toast.makeText(this@SurveyActivity, message, Toast.LENGTH_LONG).show()
                }

                override fun onDeveloperSettingsUnavailable() {
                    Toast.makeText(
                        this@SurveyActivity,
                        R.string.developer_settings_unavailable,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }

    private fun setupObservers() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var previous = SurveyScreenState()
                viewModel.screenState.collect { state ->
                    // One read of the guide settings per state; every derivation below is memoized.
                    val guideSettings = surveyGuideStore.load()
                    renderPointMarkers(state, guideSettings)
                    binding.pointsOverlay.setCompletedTracks(state.continuousScanSessions)
                    renderSurveyGuide(state, guideSettings)
                    proposeApRadios(state)
                    activeTests.render(state, previous)
                    binding.pointsOverlay.setActiveTrack(
                        state.activeTrackPoints.map { android.graphics.PointF(it.x, it.y) }
                    )
                    binding.pointsOverlay.setNoteMarkers(
                        state.notes.map { android.graphics.PointF(it.x, it.y) }
                    )
                    val calibration = state.interaction as? SurveyInteraction.Calibration
                    if (calibration == null) {
                        binding.pointsOverlay.clearCalibrationLine()
                    } else {
                        binding.pointsOverlay.setCalibrationLine(
                            calibration.points.map { android.graphics.PointF(it.x, it.y) }
                        )
                    }
                    if (!state.hasMap) binding.pointsOverlay.clearAll()

                    val summary = state.surveySummary()
                    val pointCount = quantityString(R.plurals.survey_point_count, summary.stopAndGoPoints)
                    val routeCount = quantityString(R.plurals.survey_route_count, summary.continuousRoutes)
                    val noteCount = quantityString(R.plurals.survey_note_count, summary.notes)
                    val floorSummary = getString(
                        R.string.survey_floor_summary,
                        pointCount,
                        routeCount,
                        noteCount
                    )
                    // RC4 · 3: with planned points or tests, how many are still pending, measured or failing.
                    surveySummary = if (state.plannedPoints.isEmpty() && state.activeRuns.isEmpty()) {
                        floorSummary
                    } else {
                        val counts = mapDerivations.statuses(state).values.groupingBy { it }.eachCount()
                        floorSummary + "\n" + getString(R.string.point_status_counts,
                            counts[PointStatus.PENDING] ?: 0, counts[PointStatus.COVERAGE] ?: 0,
                            counts[PointStatus.PERFORMANCE] ?: 0, counts[PointStatus.FAILURE] ?: 0)
                    }
                    val floorName = availableFloors
                        .firstOrNull { it.id == currentFloorId }
                        ?.name
                        .orEmpty()
                    binding.mapImageView.contentDescription = getString(
                        R.string.survey_map_accessibility,
                        floorName,
                        pointCount,
                        routeCount,
                        noteCount
                    )

                    updateModeChip()

                    if (!previous.isTracking && state.isTracking) startTrackingStatusTicker()
                    if (previous.isTracking && !state.isTracking) trackingStatusJob?.cancel()
                    if (previous.interaction !is SurveyInteraction.Calibration &&
                        state.interaction is SurveyInteraction.Calibration
                    ) {
                        Toast.makeText(
                            this@SurveyActivity,
                            R.string.calibration_tap_first_point,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    if (previous.interaction !is SurveyInteraction.NotePlacement &&
                        state.interaction is SurveyInteraction.NotePlacement
                    ) {
                        Toast.makeText(
                            this@SurveyActivity,
                            R.string.note_tap_location,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    state.lastUndoneAction?.let { action ->
                        val message = when (action) {
                            LastAction.SCAN -> R.string.last_scan_undone
                            LastAction.NOTE -> R.string.last_note_undone
                            LastAction.SCAN_SESSION -> R.string.last_track_undone
                            LastAction.SUGGESTION_SKIP -> R.string.last_skip_undone
                            LastAction.ACTIVE_RUN -> R.string.last_run_undone
                            LastAction.PLANNED_POINTS -> R.string.last_template_undone
                            LastAction.MOVE_POINT -> R.string.last_move_undone
                        }
                        Toast.makeText(this@SurveyActivity, message, Toast.LENGTH_SHORT).show()
                        viewModel.consumeLastUndoneAction()
                    }

                    updateSurveyModeUi(state)
                    updateButtonStates(state)
                    previous = state
                }
            }
        }
    }

    private fun setupWorkspaceChrome() {
        binding.surveyToolbar.inflateMenu(R.menu.menu_survey)
        binding.surveyToolbar.setNavigationOnClickListener {
            if (canChangeFloor()) finish()
        }
        binding.surveyToolbar.menu.findItem(R.id.action_points_by_verdict)?.isChecked = surveyGuideStore.pointsByVerdict()
        binding.surveyToolbar.menu.findItem(R.id.action_record_gps)?.isChecked = surveyGuideStore.recordGps()
        binding.surveyToolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_measurements -> {
                    measurements.show()
                    true
                }
                R.id.action_house_limits -> {
                    // The same path as the mode picker: Home mode is entered when needed, then the limits open.
                    if (applyMode(SurveyModeChoice.HOME, needsRouter = false) && homeMode.active) homeMode.showLimits()
                    true
                }
                R.id.action_scale -> {
                    viewModel.enterCalibrationMode()
                    true
                }
                R.id.action_note -> {
                    viewModel.beginNotePlacement()
                    true
                }
                R.id.action_rogue -> {
                    if (!RogueAps.available(apMode.history)) {
                        Toast.makeText(this, R.string.rogue_needs_radios, Toast.LENGTH_LONG).show()
                    } else {
                        val on = !surveyGuideStore.rogueEnabled()
                        surveyGuideStore.setRogueEnabled(on)
                        item.isChecked = on
                        renderMap(viewModel.screenState.value)
                    }
                    true
                }
                R.id.action_rogue_list -> {
                    showRogueList()
                    true
                }
                R.id.action_radio_groups -> {
                    showRadioGroups()
                    true
                }
                R.id.action_cross_floor -> {
                    showCrossFloor()
                    true
                }
                R.id.action_modes -> {
                    showModePicker()
                    true
                }
                R.id.action_ap_versions -> {
                    apMode.showVersions()
                    true
                }
                R.id.action_compare -> {
                    measurements.chooseComparison()
                    true
                }
                R.id.action_photo -> {
                    // Same note (text + picture), but the camera opens first.
                    photoFirst = viewModel.beginNotePlacement()
                    true
                }
                R.id.action_export_esx -> {
                    requestProjectExport()
                    true
                }
                R.id.action_configuration -> {
                    openConfiguration()
                    true
                }
                R.id.action_point_template -> {
                    androidCoordinator.openPointTemplateFile()
                    true
                }
                R.id.action_record_gps -> {
                    if (surveyGuideStore.recordGps()) {
                        surveyGuideStore.setRecordGps(false)
                        item.isChecked = false
                        Toast.makeText(this, R.string.record_gps_off, Toast.LENGTH_LONG).show()
                    } else {
                        // Turning it on is the user's explicit choice, after being told what it does.
                        MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.record_gps_title)
                            .setMessage(R.string.record_gps_message)
                            .setPositiveButton(R.string.record_gps_turn_on) { _, _ ->
                                surveyGuideStore.setRecordGps(true)
                                item.isChecked = true
                                Toast.makeText(this, R.string.record_gps_on, Toast.LENGTH_LONG).show()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                    true
                }
                R.id.action_points_by_verdict -> {
                    val byVerdict = !surveyGuideStore.pointsByVerdict()
                    surveyGuideStore.setPointsByVerdict(byVerdict)
                    item.isChecked = byVerdict
                    renderMap(viewModel.screenState.value)
                    Toast.makeText(this, if (byVerdict) R.string.points_by_verdict_on else R.string.points_by_verdict_off, Toast.LENGTH_LONG).show()
                    true
                }
                R.id.action_map_ssid -> {
                    val state = viewModel.screenState.value
                    val settings = surveyGuideStore.load()
                    // The primary network is SSID + band; "automatic" keeps the most detected SSID, every band.
                    PointActionsDialogs.showNetworkPicker(
                        this,
                        SsidCoverage.networks(state.scanPoints, state.continuousScanSessions),
                        settings.ssidFilter.ifBlank { null }?.let { MapNetwork(it, settings.band) }
                    ) { network ->
                        surveyGuideStore.save(surveyGuideStore.load().copy(ssidFilter = network?.ssid.orEmpty(), bandFilter = network?.band.orEmpty()))
                        val current = viewModel.screenState.value
                        renderMap(current)
                        mapNetwork(current)?.let {
                            Toast.makeText(this, getString(R.string.map_ssid_selected, PointActionsDialogs.networkLabel(this, it)), Toast.LENGTH_LONG).show()
                        }
                    }
                    true
                }
                R.id.action_about -> {
                    showAboutDialog()
                    true
                }
                else -> false
            }
        }
        binding.floorDropdown.setOnItemClickListener { _, _, position, _ ->
            val activeFloor = availableFloors.firstOrNull { it.id == currentFloorId }
            if (position == availableFloors.size) {
                activeFloor?.let { binding.floorDropdown.setText(it.name, false) }
                if (canChangeFloor() && viewModel.beginProjectOperation(ProjectOperation.FLOOR_MAP_SELECTION)) {
                    androidCoordinator.selectFloorMap()
                }
            } else {
                val floor = availableFloors.getOrNull(position) ?: return@setOnItemClickListener
                if (floor.id != currentFloorId && canChangeFloor()) switchFloor(floor.id)
            }
        }
    }

    private fun setupClickListeners() {
        // Undo works on what is being done: the placement of the APs while placing, else the last action of the survey.
        binding.undoButton.setOnClickListener { if (apMode.active) apMode.undo() else viewModel.undoLastAction() }
        binding.closeProjectButton.setOnClickListener { finish() }
        binding.retryProjectButton.setOnClickListener {
            currentProjectId?.let(::loadProject)
        }

        // The left button of the footer: *New layer* when nothing is being measured, *Finish* while a layer is.
        binding.modeChipButton.setOnClickListener {
            if (compareView.active) {
                compareView.cycleBand()
                return@setOnClickListener
            }
            if (layerActive()) finishLayer()
        }
        binding.homeDropButton.setOnClickListener { if (compareView.active) compareView.close() else homeMode.onDrop() }

        binding.continuousActionButton.setOnClickListener {
            if (compareView.active) {
                compareView.showDetail()
                return@setOnClickListener
            }
            if (apMode.active) {
                apMode.exit()
                return@setOnClickListener
            }
            if (homeMode.active) {
                homeMode.onPrimary()
                return@setOnClickListener
            }
            val state = viewModel.screenState.value
            if (state.isTracking) {
                viewModel.stopContinuousTrack(lastTouchX, lastTouchY)
            } else if (state.interaction is SurveyInteraction.AwaitingContinuousStart) {
                viewModel.cancelContinuousStart()
            } else {
                viewModel.armContinuousStart()
            }
        }

        binding.mapImageView.setOnMatrixChangeListener { syncOverlayTransform() }

        binding.mapImageView.setOnViewTapListener { _, x, y ->
            val state = viewModel.screenState.value
            if (!state.hasMap) {
                Toast.makeText(this, R.string.select_map_first, Toast.LENGTH_SHORT).show()
                return@setOnViewTapListener
            }
            if (compareView.active) {
                // A comparison is open: a tap reads the nearest point, it never measures.
                val coords = getOriginalImageCoordinates(binding.mapImageView, x, y) ?: return@setOnViewTapListener
                compareView.onTap(coords[0], coords[1])
                return@setOnViewTapListener
            }
            if (apMode.active && state.interaction is SurveyInteraction.Idle) {
                val coords = getOriginalImageCoordinates(binding.mapImageView, x, y) ?: return@setOnViewTapListener
                lastMapDownX = x
                lastMapDownY = y
                apMode.onTap(coords[0], coords[1])
                return@setOnViewTapListener
            }
            if (homeMode.active && state.interaction is SurveyInteraction.Idle) {
                // Home mode: a tap places the router or the new node; it never measures.
                val coords = getOriginalImageCoordinates(binding.mapImageView, x, y) ?: return@setOnViewTapListener
                homeMode.onTap(coords[0], coords[1])
                return@setOnViewTapListener
            }
            when (state.interaction) {
                SurveyInteraction.NotePlacement -> {
                    handleNoteTap(x, y)
                    viewModel.finishNotePlacement()
                }
                is SurveyInteraction.Calibration -> {
                    handleCalibrationTap(x, y)
                }
                else -> {
                    val originalCoords = getOriginalImageCoordinates(binding.mapImageView, x, y) ?: return@setOnViewTapListener
                    if (state.scanMode == SurveyScanMode.CONTINUOUS) {
                        lastTouchX = originalCoords[0]
                        lastTouchY = originalCoords[1]
                        if (state.isTracking ||
                            state.interaction is SurveyInteraction.AwaitingContinuousStart
                        ) {
                            handleContinuousTap(lastTouchX, lastTouchY)
                        } else {
                            Toast.makeText(this, R.string.continuous_ready, Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        val existing = existingPointAt(state, x, y, originalCoords)
                        val pending = existing != null && state.plannedPoints.any { it.pointId == existing } && state.scanPoints.none { it.pointId == existing }
                        if (pending && state.interaction is SurveyInteraction.Idle) {
                            // A point still to be measured (a copy from the previous layer, a planned one): it is measured
                            // at once the way the settings say, with no question. Only measured points offer the menu.
                            if (prepareForScan() && viewModel.requestMeasureAtPoint(existing!!, state.measureAction)) androidCoordinator.ensureWifiScanAccess()
                        } else if (existing != null && state.interaction is SurveyInteraction.Idle) {
                            showPointActions(state, existing, originalCoords[0], originalCoords[1])
                        } else if (prepareForScan()) {
                            // A tap on the suggestion measures exactly at the suggested point.
                            val target = suggestionAt(x, y)
                            lastTouchX = target?.x ?: originalCoords[0]
                            lastTouchY = target?.y ?: originalCoords[1]
                            if (viewModel.requestStopAndGoScan(lastTouchX, lastTouchY)) {
                                androidCoordinator.ensureWifiScanAccess()
                            }
                        }
                    }
                }
            }
        }

    }

    @SuppressLint("ClickableViewAccessibility") // only records the position; PhotoView handles the touch
    private fun setupSurveyGuideGestures() {
        binding.pointsOverlay.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                lastMapDownX = event.x
                lastMapDownY = event.y
            }
            false
        }
        binding.mapImageView.setOnLongClickListener {
            val state = viewModel.screenState.value
            if (apMode.active && state.interaction is SurveyInteraction.Idle) {
                val at = getOriginalImageCoordinates(binding.mapImageView, lastMapDownX, lastMapDownY) ?: return@setOnLongClickListener false
                return@setOnLongClickListener apMode.onLongPress(at[0], at[1])
            }
            if (homeMode.active && state.interaction is SurveyInteraction.Idle) {
                // In Home mode a long press moves the recommended spot of the next node.
                val at = getOriginalImageCoordinates(binding.mapImageView, lastMapDownX, lastMapDownY) ?: return@setOnLongClickListener false
                if (!homeMode.moveBest(at[0], at[1])) return@setOnLongClickListener false
                binding.mapImageView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                Toast.makeText(this, R.string.home_best_moved, Toast.LENGTH_SHORT).show()
                return@setOnLongClickListener true
            }
            if (!guideActive(state) || state.interaction !is SurveyInteraction.Idle) return@setOnLongClickListener false
            val coords = getOriginalImageCoordinates(binding.mapImageView, lastMapDownX, lastMapDownY)
                ?: return@setOnLongClickListener false
            // A long press on a point drags the point (see handleMapDrag), not the suggestion.
            if (existingPointAt(state, lastMapDownX, lastMapDownY, coords) != null) return@setOnLongClickListener false
            if (viewModel.moveSuggestion(SurveyCoordinate(coords[0], coords[1]))) {
                binding.mapImageView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                Toast.makeText(this, R.string.guide_moved, Toast.LENGTH_SHORT).show()
            }
            true
        }
        binding.skipSuggestionButton.setOnClickListener {
            val suggestion = currentSuggestion ?: return@setOnClickListener
            if (viewModel.skipSuggestion(suggestion)) {
                Toast.makeText(this, R.string.guide_skipped, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** RC4 · 4: map derivations, recomputed only when their own inputs change. */
    private val mapDerivations = MapDerivations()

    /** SSID the map shows: the chosen one, else the most widely detected on this floor. */
    private fun mapSsid(state: SurveyScreenState): String? = mapNetwork(state)?.ssid

    /** The primary network (SSID + band) the map is coloured by. */
    private fun mapNetwork(state: SurveyScreenState, settings: SurveyGuideSettings = surveyGuideStore.load()): MapNetwork? =
        mapDerivations.network(state, settings)

    /** Redraws the map after its settings changed (guide, SSID, profile). */
    private fun renderMap(state: SurveyScreenState) {
        val settings = surveyGuideStore.load()
        renderSurveyGuide(state, settings)
        renderPointMarkers(state, settings)
    }

    /** Points coloured by their state for the map network, with their status badge; planned points as hollow rings. */
    private fun renderPointMarkers(state: SurveyScreenState, settings: SurveyGuideSettings) {
        binding.pointsOverlay.setScanPoints(emptyList())
        binding.pointsOverlay.setPointMarkers(mapDerivations.markers(state, settings, surveyGuideStore.pointsByVerdict(), verdictRequirements, PhysicalAps(apMode.history, radioGroups())))
    }

    /** Declared requirements of the active profile, read off the main thread (the verdict colours). */
    private var verdictRequirements: Requirements? = null

    private fun refreshVerdictRequirements() {
        lifecycleScope.launch {
            val requirements = withContext(Dispatchers.IO) {
                runCatching { WiproberConfigStore(applicationContext).snapshot().imported.requirements }.getOrNull()
            }
            if (requirements != verdictRequirements) {
                verdictRequirements = requirements
                renderMap(viewModel.screenState.value)
            }
        }
    }

    // ---- Move a point: long press on it, drag, drop (RC4+: a point put in the wrong place) ----

    private val dragTracker by lazy { LongPressDragTracker(ViewConfiguration.get(this).scaledTouchSlop.toFloat()) }
    private val dragHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable { startPointDrag() }
    private var dragPointId: String? = null
    private var dragFrom: SurveyCoordinate? = null
    private var dragTarget: FloatArray? = null
    private var dragBlocked = false
    private var dragRadius = 0f
    private var dragDownTime = 0L
    private var dragLastX = 0f
    private var dragLastY = 0f
    /** After a drag is cancelled by a second finger, the rest of that gesture is ignored. */
    private var dragSwallow = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isProjectReady && handleMapDrag(ev)) return true
        return super.dispatchTouchEvent(ev)
    }

    private fun movePointsAllowed(): Boolean {
        val state = viewModel.screenState.value
        return state.hasMap && state.scanMode == SurveyScanMode.STOP_AND_GO &&
            state.interaction is SurveyInteraction.Idle && binding.projectOperationOverlay.visibility != View.VISIBLE
    }

    private fun mapOrigin(): IntArray = IntArray(2).also { binding.mapImageView.getLocationOnScreen(it) }

    private fun insideMap(ev: MotionEvent): Boolean {
        val origin = mapOrigin()
        return ev.rawX >= origin[0] && ev.rawX <= origin[0] + binding.mapImageView.width &&
            ev.rawY >= origin[1] && ev.rawY <= origin[1] + binding.mapImageView.height
    }

    /** True when the event belongs to a point being dragged (the plan must not also pan or tap). */
    private fun handleMapDrag(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragSwallow = false
                cancelPendingDrag()
                if (movePointsAllowed() && insideMap(ev)) {
                    dragTracker.down(ev.rawX, ev.rawY)
                    dragDownTime = ev.downTime
                    dragLastX = ev.x
                    dragLastY = ev.y
                    dragHandler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // A second finger is a zoom, not a move.
                val dragging = dragTracker.phase == LongPressDragTracker.Phase.DRAGGING
                cancelPendingDrag()
                if (dragging) {
                    endPointDrag(commit = false)
                    dragSwallow = true
                    return true
                }
                return dragSwallow
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragSwallow) return true
                dragLastX = ev.x
                dragLastY = ev.y
                return when (dragTracker.move(ev.rawX, ev.rawY)) {
                    LongPressDragTracker.Phase.DRAGGING -> {
                        updatePointDrag(ev.rawX, ev.rawY)
                        true
                    }
                    LongPressDragTracker.Phase.IDLE -> {
                        dragHandler.removeCallbacks(longPressRunnable)
                        false
                    }
                    LongPressDragTracker.Phase.PENDING -> false
                }
            }
            MotionEvent.ACTION_UP -> {
                dragHandler.removeCallbacks(longPressRunnable)
                if (dragSwallow) {
                    dragSwallow = false
                    return true
                }
                if (dragTracker.phase == LongPressDragTracker.Phase.DRAGGING) {
                    updatePointDrag(ev.rawX, ev.rawY)
                    endPointDrag(commit = true)
                    return true
                }
                dragTracker.cancel()
                return false
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragTracker.phase == LongPressDragTracker.Phase.DRAGGING) endPointDrag(commit = false)
                cancelPendingDrag()
                dragSwallow = false
                return false
            }
        }
        return dragSwallow
    }

    private fun cancelPendingDrag() {
        dragHandler.removeCallbacks(longPressRunnable)
        if (dragTracker.phase != LongPressDragTracker.Phase.DRAGGING) dragTracker.cancel()
    }

    /** The finger stayed on the plan for the long press time: is there a point under it that can move? */
    private fun startPointDrag() {
        if (dragTracker.phase != LongPressDragTracker.Phase.PENDING || !movePointsAllowed()) {
            dragTracker.cancel()
            return
        }
        val origin = mapOrigin()
        val viewX = dragTracker.downX - origin[0]
        val viewY = dragTracker.downY - origin[1]
        val original = getOriginalImageCoordinates(binding.mapImageView, viewX, viewY)
        val state = viewModel.screenState.value
        val pointId = original?.let { existingPointAt(state, viewX, viewY, it) }
        if (pointId == null) {
            dragTracker.cancel() // not on a point: the plan's own long press goes on
            return
        }
        viewModel.movePointBlock(pointId)?.let { block ->
            dragTracker.cancel()
            Toast.makeText(this, moveBlockedMessage(block), Toast.LENGTH_LONG).show()
            return
        }
        val from = state.pointPosition(pointId) ?: return
        dragTracker.longPressElapsed()
        dragPointId = pointId
        dragFrom = from
        dragTarget = floatArrayOf(from.x, from.y)
        dragBlocked = false
        binding.mapImageView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        // The plan was already touched down: tell it the gesture is over so it does not pan with the drag.
        val cancel = MotionEvent.obtain(dragDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, dragLastX, dragLastY, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        updatePointDrag(dragTracker.downX, dragTracker.downY)
    }

    /** The point being dragged follows the finger, drawn above it so the finger does not hide the place. */
    private fun updatePointDrag(rawX: Float, rawY: Float) {
        val id = dragPointId ?: return
        val from = dragFrom ?: return
        val origin = mapOrigin()
        val viewX = rawX - origin[0]
        val viewY = rawY - origin[1] - DRAG_OFFSET_DP * resources.displayMetrics.density
        val coords = getOriginalImageCoordinates(binding.mapImageView, viewX, viewY) ?: return // outside the plan: keep the last place
        dragRadius = touchRadiusInPlan(viewX, viewY, coords)
        dragTarget = coords
        dragBlocked = viewModel.tooCloseTo(id, coords[0], coords[1], dragRadius) != null
        binding.pointsOverlay.setDrag(from.x, from.y, coords[0], coords[1], dragBlocked)
    }

    /** Drops the point where it is drawn, or leaves it where it was when [commit] is false. */
    private fun endPointDrag(commit: Boolean) {
        val id = dragPointId
        val target = dragTarget
        dragPointId = null
        dragFrom = null
        dragTarget = null
        binding.pointsOverlay.clearDrag()
        dragTracker.cancel()
        if (!commit || id == null || target == null) return
        when (val outcome = viewModel.movePoint(id, target[0], target[1], dragRadius)) {
            is PointMover.Outcome.Moved -> {
                binding.mapImageView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                Toast.makeText(this, getString(R.string.point_moved, outcome.label), Toast.LENGTH_LONG).show()
            }
            is PointMover.Outcome.TooClose ->
                Toast.makeText(this, getString(R.string.point_move_too_close, outcome.otherLabel), Toast.LENGTH_LONG).show()
            is PointMover.Outcome.Blocked -> Toast.makeText(this, moveBlockedMessage(outcome.reason), Toast.LENGTH_LONG).show()
            PointMover.Outcome.Unchanged -> Unit
        }
    }

    private fun moveBlockedMessage(block: PointMover.Block): Int = when (block) {
        PointMover.Block.IMPORTED -> R.string.point_move_imported
        PointMover.Block.BUSY -> R.string.point_move_busy
        PointMover.Block.NOT_STOP_AND_GO -> R.string.point_move_mode
        PointMover.Block.UNKNOWN_POINT -> R.string.point_move_busy
    }

    /** Touch radius (screen dp) as plan pixels at this place. */
    private fun touchRadiusInPlan(viewX: Float, viewY: Float, original: FloatArray): Float {
        val edge = getOriginalImageCoordinates(binding.mapImageView, viewX + POINT_TOUCH_RADIUS_DP * resources.displayMetrics.density, viewY)
        return edge?.let { kotlin.math.abs(it[0] - original[0]) } ?: 0f
    }

    /** The existing point under a tap (touch radius in screen pixels converted to plan pixels). */
    private fun existingPointAt(state: SurveyScreenState, viewX: Float, viewY: Float, original: FloatArray): String? {
        val edge = getOriginalImageCoordinates(binding.mapImageView, viewX + POINT_TOUCH_RADIUS_DP * resources.displayMetrics.density, viewY)
        val radius = edge?.let { kotlin.math.abs(it[0] - original[0]) } ?: return null
        return SsidCoverage.pointAt(state.scanPoints, state.plannedPoints, original[0], original[1], radius)
    }

    private fun showPointActions(state: SurveyScreenState, pointId: String, tapX: Float, tapY: Float) = lifecycleScope.launch {
        val label = SsidCoverage.labels(state.scanPoints, state.plannedPoints)[pointId] ?: pointId
        // RC4 · 4: the profile is read off the main thread (in memory after the first time).
        val canRunActiveTests = activeTests.hasTests()
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
        PointActionsDialogs.showPointActions(
            this@SurveyActivity, label,
            canRunActiveTests = canRunActiveTests,
            onDetails = {
                val current = viewModel.screenState.value
                val ssid = mapSsid(current)
                val network = mapNetwork(current)
                PointDetails.of(current, pointId, ssid, network?.band)?.let {
                    PointActionsDialogs.showPointDetails(this@SurveyActivity, it, ssid, network?.let { n -> PointActionsDialogs.networkLabel(this@SurveyActivity, n) })
                }
            },
            onMeasure = { measure ->
                if (prepareForScan() && viewModel.requestMeasureAtPoint(pointId, measure)) androidCoordinator.ensureWifiScanAccess()
            },
            onActiveOnly = { activeTests.start(pointId, scanId = null, scanResults = emptyList()) },
            onNewPoint = {
                if (prepareForScan()) {
                    lastTouchX = tapX
                    lastTouchY = tapY
                    if (viewModel.requestStopAndGoScan(tapX, tapY)) androidCoordinator.ensureWifiScanAccess()
                }
            }
        )
    }

    /** Stop-and-Go on a calibrated floor with the guide enabled. */
    private fun guideActive(state: SurveyScreenState): Boolean =
        state.hasMap && state.scanMode == SurveyScanMode.STOP_AND_GO && !homeMode.active &&
            surveyGuideStore.load().enabled && surveyGuideStore.load().suggestPoint && (state.metersPerUnit ?: 0.0) > 0.0

    /** Coverage gradient, next suggested point, Skip button and the "calibrate first" hint. */

    private fun renderSurveyGuide(state: SurveyScreenState, settings: SurveyGuideSettings) {
        val map = state.mapInfo
        val scale = state.metersPerUnit?.takeIf { it > 0.0 }
        val homeOn = homeMode.active
        val showGuide = !homeOn && settings.enabled && map != null && scale != null
        val network = mapNetwork(state, settings)
        binding.pointsOverlay.setCoverage(
            // One SSID at a time: another SSID's signal never fills this one's gaps.
            // Recomputed only when its inputs change (mejora 18), not on progress-only updates.
            samples = if (showGuide) mapDerivations.coverage(state, settings) else emptyList(),
            radiusPx = if (showGuide) (settings.coverageRadiusMeters / scale!!).toFloat() else null,
            sourceWidth = map?.width ?: 0,
            sourceHeight = map?.height ?: 0,
            // RC4 · 4: another floor or network discards the layer at once; new points of the same one keep it until redrawn.
            layer = listOf(currentFloorId, map?.fileName, network)
        )
        val suggestion = if (showGuide && settings.suggestPoint) mapDerivations.suggestion(state, settings) else null
        currentSuggestion = suggestion
        // In home mode the highlighted spot is the active ring, and the zone for the next node is drawn.
        binding.pointsOverlay.setSuggestion(
            if (homeOn) homeMode.activeRingAt(state) else suggestion?.let { android.graphics.PointF(it.x, it.y) },
            moved = !homeOn && state.movedSuggestion != null
        )
        binding.pointsOverlay.setAps(apMode.dots())
        binding.pointsOverlay.setDominant(if (homeOn) homeMode.dominantMarks else emptyList())
        binding.pointsOverlay.setRogue(
            if (surveyGuideStore.rogueEnabled() && RogueAps.available(apMode.history)) RogueAps.spots(state.scanPoints, apMode.history, surveyGuideStore.rogueMinDbm(), rogueOwnSsid(state)) else emptyList()
        )
        binding.pointsOverlay.setReconfig(if (homeOn) homeMode.moveFrom else null, if (homeOn) homeMode.improvedCells else emptyList(), if (homeOn) homeMode.regressedCells else emptyList(), homeMode.zoneCellPx)
        binding.pointsOverlay.setHomeZone(if (homeOn) homeMode.zone else emptyList(), homeMode.zoneCellPx, if (homeOn) homeMode.shownBest else null)
        binding.pointsOverlay.setHomeArea(if (homeOn) homeMode.area else emptyList(), homeMode.areaCellPx)
        binding.pointsOverlay.setHomeLimits(if (homeOn) homeMode.limits else emptyList(), if (homeOn) homeMode.draftPoints else emptyList())
        binding.skipSuggestionButton.isVisible = suggestion != null && state.interaction is SurveyInteraction.Idle
        renderGuideGrid(state, settings, showGuide && state.scanMode == SurveyScanMode.STOP_AND_GO, network)
        binding.surveyGuideHint.isVisible = settings.enabled && map != null && scale == null &&
            state.scanMode == SurveyScanMode.STOP_AND_GO
    }

    /** Grid of the guide's cells over the plan and a legend with the guide settings and the scale. */
    private fun renderGuideGrid(state: SurveyScreenState, settings: SurveyGuideSettings, visible: Boolean, network: MapNetwork?) {
        val map = state.mapInfo
        val scale = state.metersPerUnit
        val grid = if (visible && map != null) SurveyGuide.grid(map.width, map.height, scale, settings) else null
        binding.pointsOverlay.setGuideGrid(grid)
        binding.surveyGuideLegend.isVisible = grid != null
        if (grid == null || scale == null) return
        val config = settings.sanitized()
        binding.surveyGuideLegend.text = getString(
            R.string.guide_legend,
            formatGuideNumber(config.spacingMeters),
            formatGuideNumber(config.coverageRadiusMeters),
            network?.let { PointActionsDialogs.networkLabel(this, it) } ?: getString(R.string.guide_legend_no_ssid),
            formatGuideNumber(1.0 / scale)
        )
    }

    private fun formatGuideNumber(value: Double): String =
        java.text.DecimalFormat("0.#").format(value)

    /** The suggestion if the tap ([x], [y] in map view coordinates) landed on its marker. */
    private fun suggestionAt(x: Float, y: Float): SurveyCoordinate? {
        val suggestion = currentSuggestion ?: return null
        val marker = binding.pointsOverlay.screenPosition(suggestion.x, suggestion.y) ?: return null
        val touchRadius = SUGGESTION_TOUCH_RADIUS_DP * resources.displayMetrics.density
        return suggestion.takeIf { kotlin.math.hypot(x - marker.x, y - marker.y) <= touchRadius }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContainer) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }
    //</editor-fold>

    //<editor-fold desc="UI & State Logic">
    private fun updateButtonStates(state: SurveyScreenState = viewModel.screenState.value) {
        val hasActions = state.actionHistory.isNotEmpty()
        val hasMap = state.hasMap && isProjectReady
        val idle = state.interaction is SurveyInteraction.Idle
        val continuousActionAvailable = state.interaction is SurveyInteraction.Idle ||
            state.interaction is SurveyInteraction.AwaitingContinuousStart || state.isTracking

        binding.surveyToolbar.menu.findItem(R.id.action_export_esx)?.isEnabled = hasMap && idle
        binding.undoButton.isEnabled = if (apMode.active) apMode.canUndo else hasActions && idle
        binding.surveyToolbar.menu.findItem(R.id.action_measurements)?.isEnabled = hasMap && idle && !compareView.active
        binding.surveyToolbar.menu.findItem(R.id.action_house_limits)?.isEnabled = hasMap && idle && hasScale() && !apMode.active && !compareView.active
        binding.surveyToolbar.menu.findItem(R.id.action_scale)?.isEnabled = hasMap && idle
        binding.surveyToolbar.menu.findItem(R.id.action_note)?.isEnabled = hasMap && idle
        binding.surveyToolbar.menu.findItem(R.id.action_photo)?.isEnabled = hasMap && idle
        binding.surveyToolbar.menu.findItem(R.id.action_compare)?.isEnabled = hasMap && idle && !compareView.active
        binding.surveyToolbar.menu.findItem(R.id.action_modes)?.isEnabled = hasMap && idle
        binding.surveyToolbar.menu.findItem(R.id.action_ap_versions)?.isEnabled = hasMap && idle && !apMode.active && !compareView.active
        binding.modeChipButton.isEnabled = hasMap && idle
        layerBar.setEnabled(hasMap && idle && !compareView.active)
        binding.floorDropdown.isEnabled = hasMap && idle
        binding.continuousActionButton.isEnabled = hasMap && continuousActionAvailable
        binding.surveyDock.alpha = if (hasMap) 1f else 0.6f
    }

    private fun requestProjectExport() {
        if (!viewModel.screenState.value.hasMap || !canChangeFloor()) {
            Toast.makeText(this, R.string.no_map_loaded, Toast.LENGTH_SHORT).show()
            return
        }
        val activeSnapshot = createProjectSnapshot() ?: return
        val projectId = currentProjectId ?: return
        val floorId = currentFloorId ?: return
        if (!viewModel.beginProjectOperation(ProjectOperation.EXPORT_PREFLIGHT)) return
        lifecycleScope.launch {
            showProjectOperationProgress(R.string.checking_export)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // The newest revision of this floor; other floors' pending saves finish first.
                    ProjectAutosave.saveNow(SaveKey(projectId, floorId)) { projectRepository.saveProject(projectId, floorId, activeSnapshot) }
                    ProjectAutosave.saver.cancelPending(projectId)
                    val projectSnapshot = projectRepository.snapshotProject(projectId)
                    sourceChanges = projectSnapshot.sourceArchive?.let { EsxSourceChanges.plan(projectSnapshot) }
                    FloorScalePolicy.uncalibratedFloors(projectSnapshot) to
                        PerformanceExport.hasMeasurements(projectSnapshot)
                }
            }
            hideProjectOperation()
            result.onSuccess { (floors, bundle) ->
                if (floors.isEmpty()) chooseExportFormat()
                else showUncalibratedExportWarning(floors.map { it.name }, bundle)
            }.onFailure { error ->
                viewModel.finishProjectOperation(ProjectOperation.EXPORT_PREFLIGHT)
                showExportFailure(error)
            }
        }
    }

    private fun showUncalibratedExportWarning(floorNames: List<String>, bundle: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.uncalibrated_export_title)
            .setMessage(getString(R.string.uncalibrated_export_message, floorNames.joinToString("\n")))
            .setPositiveButton(R.string.export_with_assumed_scale) { _, _ -> chooseExportFormat() }
            .setNegativeButton(R.string.cancel_export) { _, _ ->
                viewModel.finishProjectOperation(ProjectOperation.EXPORT_PREFLIGHT)
            }
            .setOnCancelListener {
                viewModel.finishProjectOperation(ProjectOperation.EXPORT_PREFLIGHT)
            }
            .show()
    }

    /**
     * Mejora 8: the report is offered even without active tests (passive and Continuous surveys
     * get their per-SSID maps too); the plain ESX stays available.
     */
    private fun chooseExportFormat() {
        val changes = sourceChanges
        val items = buildList {
            add(getString(R.string.export_format_bundle))
            // An ESX is Ekahau's file: nothing of ours goes inside it. What only nimWifi knows (the placed APs, their history, Home) goes in the ZIP, and the plain ESX says so.
            add(getString(R.string.export_format_esx) + if (apMode.history.hasAps) "\n" + getString(R.string.export_format_esx_note) else "")
            // Mejora 21: an imported project can always give back its source ESX unchanged.
            if (changes != null) add(getString(R.string.export_format_source))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_format_title)
            .setItems(items.toTypedArray()) { _, which ->
                when {
                    which == 2 -> {
                        exportSourceCopy = true
                        selectExportDestination(bundle = false)
                    }
                    changes != null && !changes.exact -> showSourceChanges(changes) { selectExportDestination(bundle = which == 0) }
                    else -> selectExportDestination(bundle = which == 0)
                }
            }
            .setOnCancelListener { viewModel.finishProjectOperation(ProjectOperation.EXPORT_PREFLIGHT) }
            .show()
    }

    /** Before a working export of an imported ESX: which floors and catalogues change. */
    private fun showSourceChanges(plan: EsxSourceChanges.Plan, onContinue: () -> Unit) {
        val floors = plan.floors.joinToString("\n") { floor ->
            "• ${floor.floorName}: " + floor.reasons.joinToString(", ") { reason ->
                when (reason) {
                    EsxSourceChanges.Reason.NEW_FLOOR -> getString(R.string.change_new_floor)
                    EsxSourceChanges.Reason.SCALE_ASSUMED -> getString(R.string.change_scale_assumed, FloorScalePolicy.ASSUMED_METERS_PER_PIXEL.toString())
                    EsxSourceChanges.Reason.SCALE_CHANGED -> getString(R.string.change_scale_changed)
                    EsxSourceChanges.Reason.LOCAL_SCANS -> getString(R.string.change_local_scans)
                    EsxSourceChanges.Reason.LOCAL_ROUTES -> getString(R.string.change_local_routes)
                    else -> getString(R.string.change_local_notes)
                }
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_changes_title)
            .setMessage(getString(R.string.export_changes_message, floors, plan.catalogs.joinToString(", ")))
            .setPositiveButton(R.string.action_continue) { _, _ -> onContinue() }
            .setNegativeButton(R.string.cancel_export) { _, _ -> viewModel.finishProjectOperation(ProjectOperation.EXPORT_PREFLIGHT) }
            .setOnCancelListener { viewModel.finishProjectOperation(ProjectOperation.EXPORT_PREFLIGHT) }
            .show()
    }

    @Volatile
    private var sourceChanges: EsxSourceChanges.Plan? = null
    private var exportSourceCopy = false

    /** [bundle]: export a ZIP with the ESX, the results JSON and the report; else the plain ESX. */
    private fun selectExportDestination(bundle: Boolean) {
        // A stale dialog or result after recreation must not authorize another export.
        if (viewModel.screenState.value.interaction !=
            SurveyInteraction.ProjectBusy(ProjectOperation.EXPORT_PREFLIGHT)
        ) return
        if (viewModel.beginProjectOperation(ProjectOperation.EXPORT_DESTINATION)) {
            if (bundle) androidCoordinator.createExportBundleDocument("${exportFileTitle()}.zip")
            else androidCoordinator.createEsxDocument(if (exportSourceCopy) "${exportFileTitle()}-origen.esx" else "${exportFileTitle()}.esx")
        }
    }

    private fun exportFileTitle(): String = currentProjectTitle
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .ifBlank { "nimWifi-project" }

    private fun exportProject(destination: Uri, bundle: Boolean) {
        val sourceCopy = exportSourceCopy && !bundle
        exportSourceCopy = false
        val activeSnapshot = createProjectSnapshot()
        val projectId = currentProjectId
        val floorId = currentFloorId
        if (activeSnapshot == null || projectId == null || floorId == null ||
            !viewModel.beginProjectOperation(ProjectOperation.EXPORT)
        ) {
            viewModel.finishProjectOperation()
            Toast.makeText(applicationContext, R.string.export_failed, Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            updateButtonStates()
            showProjectOperationProgress(R.string.exporting_project)
            val exportResult = withContext(Dispatchers.IO) {
                runCatching {
                    // Export from this exact revision: saved now, after any pending save of the project.
                    ProjectAutosave.saveNow(SaveKey(projectId, floorId)) { projectRepository.saveProject(projectId, floorId, activeSnapshot) }
                    ProjectAutosave.saver.cancelPending(projectId)
                    val projectSnapshot = projectRepository.snapshotProject(projectId)
                    if (sourceCopy) {
                        sourceCopySha = EsxExportService(applicationContext).exportSourceCopy(destination, projectSnapshot)
                    } else {
                        sourceCopySha = null
                        val service = EsxExportService(applicationContext)
                        // A floor with several dated measurements goes out as one zip with a folder for each.
                        val store = MeasurementStore(projectRepository.directoryOf(projectId))
                        // Each floor has its own history of measurements; the floor that is open is read from the screen.
                        val histories = projectSnapshot.floors.mapNotNull { floor ->
                            val data = if (floor.id == floorId) MeasurementData(
                                activeSnapshot.scanPoints, activeSnapshot.continuousScanSessions, activeSnapshot.activeRuns, activeSnapshot.plannedPoints
                            ) else MeasurementData(floor.survey.scanPoints, floor.survey.continuousScanSessions, floor.survey.activeRuns, floor.survey.plannedPoints)
                            store.indexIfAny(floor.id, data)?.let { index ->
                                floor.id to MeasurementExport.FloorHistory(index) { id -> store.load(floor.id, id, data) }
                            }
                        }.toMap()
                        // What only home mode knows goes in its own file beside the others; none if it was never used.
                        val sessions = HomeSessionStore(projectRepository.directoryOf(projectId))
                            .let { homeStore -> projectSnapshot.floors.associate { it.id to homeStore.load(it.id) } }
                        // The APs placed on each floor: the same for every measurement of it.
                        val apHistories = ApLayoutStore(projectRepository.directoryOf(projectId))
                            .let { apStore -> projectSnapshot.floors.associate { it.id to apStore.loadHistory(it.id) } }
                        val radioGroupsByFloor = RadioGroupStore(projectRepository.directoryOf(projectId))
                            .let { store -> projectSnapshot.floors.associate { it.id to store.load(it.id) } }
                        val effectiveParams = surveyGuideStore.homeParams(phoneUnsupportedBands())
                        fun homeFile(esxName: String, snapshot: ProjectExportSnapshot, inForce: Map<String, MeasurementMeta>): Map<String, ByteArray> =
                            HomeExport.build(esxName, System.currentTimeMillis(), snapshot.floors.map { HomeExport.FloorInput(it, sessions[it.id], inForce[it.id], apHistories[it.id]) }, effectiveParams)
                                ?.let { mapOf(HomeExport.FILE_NAME to HomeExport.toBytes(it)) }.orEmpty() +
                                (ApsExport.build(esxName, System.currentTimeMillis(), snapshot.floors.map { ApsExport.FloorInput(it, apHistories[it.id], inForce[it.id]?.createdAt) })
                                    ?.let { mapOf(ApsExport.FILE_NAME to ApsExport.toBytes(it)) }.orEmpty())
                        // Every radio heard, with its manufacturer (OUI) and the captures it was heard in; the same file in each folder.
                        fun inventoryFile(captures: List<ApInventoryExport.Capture>): Map<String, ByteArray> {
                            val registry = runCatching { resources.openRawResource(R.raw.oui_registry).use(OuiRegistry::read) }.getOrDefault(OuiRegistry.EMPTY)
                            val directory = runCatching { WiproberConfigStore(applicationContext).load().apDirectory }.getOrNull() ?: ApDirectory.EMPTY
                            return ApInventoryExport.build(System.currentTimeMillis(), captures, apHistories, directory, registry)
                                ?.let { mapOf(ApInventoryExport.FILE_NAME to ApInventoryExport.toBytes(it)) }.orEmpty()
                        }
                        if (bundle && histories.isNotEmpty() && histories.values.sumOf { it.index.measurements.size } > histories.size) {
                            val measurementEntries = MeasurementExport.entries(projectSnapshot, histories)
                            val inventory = inventoryFile(measurementEntries.map { e ->
                                ApInventoryExport.Capture(e.folder, e.inForce.values.maxOfOrNull { it.createdAt }, e.snapshot.floors)
                            })
                            service.exportMeasurements(
                                destination,
                                measurementEntries.map { it.copy(extras = homeFile("${it.folder}.esx", it.snapshot, it.inForce) + inventory) },
                                reportSsid = surveyGuideStore.load().ssidFilter,
                                reportProfile = surveyGuideStore.load().signal,
                                apHistories = apHistories,
                                radioGroups = radioGroupsByFloor
                            )
                        } else {
                            val esxName = "${exportFileTitle()}.esx"
                            service.export(
                                destination,
                                projectSnapshot,
                                bundleEsxName = if (bundle) esxName else null,
                                reportSsid = surveyGuideStore.load().ssidFilter,
                                reportProfile = surveyGuideStore.load().signal,
                                extraEntries = if (bundle) {
                                    homeFile(esxName, projectSnapshot, histories.mapValues { it.value.index.active }) +
                                        inventoryFile(listOf(ApInventoryExport.Capture(
                                            esxName.removeSuffix(".esx"), histories.values.maxOfOrNull { it.index.active.createdAt }, projectSnapshot.floors)))
                                } else emptyMap(),
                                apHistories = apHistories,
                                radioGroups = radioGroupsByFloor
                            )
                        }
                    }
                    projectSnapshot.surveySummary()
                }
            }
            hideProjectOperation()
            viewModel.finishProjectOperation(ProjectOperation.EXPORT)
            updateButtonStates()
            exportResult.onSuccess(::showExportSuccess)
                .onFailure { error ->
                    Log.e("ArchiveCreation", "Cannot export project", error)
                    showExportFailure(error)
                }
        }
    }

    @Volatile
    private var sourceCopySha: String? = null

    private fun showExportSuccess(summary: ProjectSurveySummary) {
        sourceCopySha?.let { sha ->
            sourceCopySha = null
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.export_complete_title)
                .setMessage(getString(R.string.export_source_complete, sha))
                .setPositiveButton(R.string.action_ok, null)
                .show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_complete_title)
            .setMessage(
                getString(
                    R.string.export_complete_summary,
                    quantityString(R.plurals.project_floor_count, summary.floors),
                    quantityString(R.plurals.survey_point_count, summary.stopAndGoPoints),
                    quantityString(R.plurals.survey_route_count, summary.continuousRoutes),
                    quantityString(R.plurals.survey_note_count, summary.notes)
                )
            )
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    private fun showExportFailure(error: Throwable) {
        val detail = error.message?.takeIf(String::isNotBlank) ?: getString(R.string.unknown_error)
        // A provider without atomic replace may keep a partial file: say so explicitly.
        val message = if (error is StagedExport.DestinationIncompleteException) {
            getString(R.string.export_destination_incomplete, error.copiedBytes, error.totalBytes)
        } else {
            getString(R.string.export_failed_detail, detail)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    private fun showProjectOperationProgress(@StringRes messageResource: Int) {
        binding.projectOperationText.setText(messageResource)
        binding.projectOperationProgress.visibility = View.VISIBLE
        binding.projectOperationErrorActions.visibility = View.GONE
        binding.projectOperationOverlay.visibility = View.VISIBLE
    }

    private fun showProjectOperationError(message: String) {
        binding.projectOperationText.text = message
        binding.projectOperationProgress.visibility = View.GONE
        binding.projectOperationErrorActions.visibility = View.VISIBLE
        binding.projectOperationOverlay.visibility = View.VISIBLE
    }

    private fun hideProjectOperation() {
        binding.projectOperationOverlay.visibility = View.GONE
        binding.projectOperationErrorActions.visibility = View.GONE
    }

    /** The left button of the footer: *Finish*, only while a layer is being measured (*New layer* is under the floor selector). */
    private fun updateModeChip() {
        if (compareView.active) return // the button is the band of the comparison while it is open
        val active = layerActive()
        binding.modeChipButton.visibility = if (active) View.VISIBLE else View.INVISIBLE
        binding.modeChipButton.setText(R.string.layer_finish)
        binding.modeChipButton.contentDescription = getString(R.string.layer_finish)
    }

    private fun currentModeChoice(state: SurveyScreenState): SurveyModeChoice = when {
        homeMode.active -> SurveyModeChoice.HOME
        state.scanMode == SurveyScanMode.CONTINUOUS -> SurveyModeChoice.CONTINUOUS
        else -> SurveyModeChoice.POINTS
    }

    private fun updateSurveyModeUi(state: SurveyScreenState = viewModel.screenState.value) {
        if (compareView.active) {
            compareView.applyFooter()
            applyPrimaryContinuousActionColors()
            return
        }
        if (apMode.active) {
            apMode.applyFooter()
            applyPrimaryContinuousActionColors()
            return
        }
        if (homeMode.active) {
            homeMode.applyFooter(state)
            applyPrimaryContinuousActionColors()
            return
        }
        binding.homeDropButton.visibility = View.GONE
        if (state.interaction is SurveyInteraction.StopAndGoScanning) {
            binding.surveyStatusText.setText(R.string.scan_in_progress)
            binding.continuousActionButton.visibility = View.INVISIBLE
            return
        }
        val elapsed = viewModel.activeContinuousElapsedMillis()
        val elapsedLabel = getString(
            R.string.continuous_elapsed,
            elapsed / 60_000L,
            (elapsed / 1_000L) % 60L
        )
        val presentation = presentSurveyControls(
            isContinuous = state.scanMode == SurveyScanMode.CONTINUOUS,
            isAwaitingContinuousStart = state.interaction is SurveyInteraction.AwaitingContinuousStart,
            isTracking = state.isTracking,
            elapsedLabel = elapsedLabel,
            scanCountLabel = quantityString(R.plurals.scan_count, state.activeContinuousScanCount)
        )
        val capture = viewModel.captureStatus.value
        binding.surveyStatusText.text = getString(
            presentation.statusTextRes,
            *presentation.statusArguments.toTypedArray()
        ) + if (state.isTracking && capture.running) {
            // The real state of the capture: RF scans and roaming probe, and a service that did not start.
            "\n" + getString(R.string.capture_status_detail, capture.rfScans,
                if (capture.roamingEnabled) "${capture.roamingAttempts} · ${capture.lastRoamingResult ?: "—"}" else "—") +
                (capture.serviceProblem?.let { " · ⚠ $it" } ?: "") +
                (capture.lastRfOutcome?.takeIf { it != ScanWindow.SUCCESS }?.let { " · RF $it" } ?: "")
        } else {
            ""
        }
        binding.continuousActionButton.visibility = if (presentation.actionVisible) View.VISIBLE else View.INVISIBLE
        presentation.actionTextRes?.let(binding.continuousActionButton::setText)
        presentation.actionIconRes?.let(binding.continuousActionButton::setIconResource)
            ?: run { binding.continuousActionButton.icon = null }
        if (presentation.actionTone == SurveyActionTone.DESTRUCTIVE) {
            applyDestructiveContinuousActionColors()
        } else {
            applyPrimaryContinuousActionColors()
        }
    }

    private fun applyDestructiveContinuousActionColors() {
        binding.continuousActionButton.backgroundTintList = ColorStateList.valueOf(
            MaterialColors.getColor(this, com.google.android.material.R.attr.colorError, Color.RED)
        )
        val foreground = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorOnError,
            Color.WHITE
        )
        binding.continuousActionButton.setTextColor(foreground)
        binding.continuousActionButton.iconTint = ColorStateList.valueOf(foreground)
    }

    private fun applyPrimaryContinuousActionColors() {
        binding.continuousActionButton.backgroundTintList = ColorStateList.valueOf(
            MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, Color.BLUE)
        )
        val foreground = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorOnPrimary,
            Color.WHITE
        )
        binding.continuousActionButton.setTextColor(foreground)
        binding.continuousActionButton.iconTint = ColorStateList.valueOf(foreground)
    }

    private fun startTrackingStatusTicker() {
        trackingStatusJob?.cancel()
        trackingStatusJob = lifecycleScope.launch {
            while (viewModel.screenState.value.isTracking) {
                updateSurveyModeUi()
                delay(1_000L)
            }
        }
    }

    private fun showFirstTimeWarningIfNeeded() {
        val prefs = getSharedPreferences("NimWifiPrefs", MODE_PRIVATE)
        if (!prefs.getBoolean("has_shown_english_warning", false)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.important_information_title)
                .setMessage(R.string.important_information_message)
                .setPositiveButton(R.string.action_got_it) { _, _ ->
                    prefs.edit().putBoolean("has_shown_english_warning", true).apply()
                }
                .setNeutralButton(R.string.action_developer_settings) { _, _ ->
                    androidCoordinator.openDeveloperSettings()
                    prefs.edit().putBoolean("has_shown_english_warning", true).apply()
                }
                .setCancelable(false)
                .show()
        }
    }

    private fun showAboutDialog() {
        val versionName = try {
            val info = packageManager.getPackageInfo(packageName, 0)
            // Identifies the exact APK: visible version, versionCode, source commit and channel.
            getString(
                R.string.about_build, info.versionName, info.longVersionCode,
                BuildConfig.GIT_SHA.take(12), BuildConfig.BUILD_CHANNEL
            )
        } catch (e: PackageManager.NameNotFoundException) {
            getString(R.string.version_unavailable)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_about)
            .setIcon(R.mipmap.ic_launcher)
            .setMessage(getString(R.string.about_message, versionName))
            .setPositiveButton(R.string.action_ok, null)
            .setNegativeButton(R.string.about_original) { _, _ -> openLink(ORIGINAL_PROJECT_URL) }
            .setNeutralButton(R.string.action_github) { _, _ -> openLink(PROJECT_URL) }
            .show()
    }

    private fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
    //</editor-fold>

    //<editor-fold desc="LOGIC: Continuous Mode">
    private fun handleContinuousTap(x: Float, y: Float) {
        val state = viewModel.screenState.value
        if (state.isTracking) {
            viewModel.addContinuousWaypoint(x, y)
            Toast.makeText(this, R.string.waypoint_added, Toast.LENGTH_SHORT).show()
        } else if (viewModel.requestContinuousStart(x, y)) {
            androidCoordinator.ensureWifiScanAccess()
        }
    }

    /**
     * Mejora 2: the capture (scanner, roaming probe, foreground service) is owned by the
     * ViewModel, not this Activity: a rotation or the screen going off neither stops nor
     * duplicates it. Asking again after a recreation keeps the running capture.
     */
    private fun startContinuousScanningLoop() {
        if (!viewModel.screenState.value.isTracking || viewModel.isCapturing) return
        viewModel.startCapture(activeTests.captureSources(currentProjectId))
    }
    //</editor-fold>

    //<editor-fold desc="LOGIC: Stop-and-Go Mode & Setup">
    private fun prepareForScan(): Boolean = viewModel.screenState.value.interaction is SurveyInteraction.Idle

    /** The system's scan limit, read when a measurement starts and again when the app comes back (it can be changed in developer options). */
    private var scanThrottle: ScanThrottle = ScanThrottle.LIMITED

    private fun refreshScanThrottle() {
        scanThrottle = wifiScanner.throttle()
    }

    /**
     * One RF scan for the point being measured. With the limit off a fresh scan is requested every time; with it on, one is requested if
     * the budget allows and otherwise a fresh scan the system makes is taken. If the limit stops it, the point stays «RF pending»
     * (its coordinate, point and measure are kept) and the scan can be retried without making the point twice or repeating its tests.
     */
    private fun scanWifi() {
        if (stopAndGoScanJob?.isActive == true) return
        refreshScanThrottle()
        val limited = scanThrottle == ScanThrottle.LIMITED
        val since = viewModel.rfPendingPoint()?.sinceMicros ?: wifiScanner.nowMicros()
        val request = WifiScanRequest(
            requestSystemScan = viewModel.stopAndGoThrottleDelayMillis(limited) <= 0L,
            freshSinceMicros = since,
            throttleLimited = limited
        )
        binding.surveyStatusText.setText(R.string.scan_in_progress)
        updateButtonStates()
        binding.scanProgressBar.visibility = View.VISIBLE
        val scanJob = lifecycleScope.launch {
            when (val outcome = wifiScanner.scan(request)) {
                is WifiScanOutcome.Success -> {
                    hideScanNotice()
                    val wifiInfoList = mapScanResults(outcome.results)
                    // RC4 · 3: the action chosen when the measurement was asked for, not the current one.
                    val measure = viewModel.scanningMeasure()
                    // The passive scan is saved as a point first; active tests run on it afterwards.
                    val point = viewModel.completeStopAndGoScan(wifiInfoList, requested = outcome.requested)
                    binding.surveyStatusText.text = getString(
                        R.string.scan_completed,
                        quantityString(R.plurals.network_count, outcome.results.size)
                    )
                    // Tests start only after the RF scan is saved, so a point that was pending has had none yet: the retry runs them once.
                    if (point != null && measure == PointMeasure.COVERAGE_AND_PERFORMANCE) {
                        activeTests.start(point.pointId!!, point.scanId, outcome.results) {
                            Toast.makeText(this@SurveyActivity, R.string.measure_no_tests, Toast.LENGTH_LONG).show()
                        }
                    }
                }

                is WifiScanOutcome.Failure -> {
                    if (outcome.reason == WifiScanFailureReason.THROTTLED && viewModel.holdStopAndGoForRf(since) != null) {
                        binding.surveyStatusText.setText(R.string.scan_limited_point_pending)
                        showScanNotice(R.string.scan_limited_point_pending) { retryPendingRfScan() }
                    } else {
                        viewModel.failStopAndGoScan()
                        hideScanNotice()
                        val message = when (outcome.reason) {
                            WifiScanFailureReason.WIFI_DISABLED -> R.string.wifi_not_enabled
                            WifiScanFailureReason.PERMISSION_DENIED -> R.string.permissions_required
                            // Android does not say why it refused: not claiming a cause.
                            else -> R.string.scan_start_failed
                        }
                        binding.surveyStatusText.setText(message)
                        Toast.makeText(this@SurveyActivity, message, Toast.LENGTH_SHORT).show()
                    }
                }

                is WifiScanOutcome.Cancelled -> {
                    viewModel.failStopAndGoScan()
                    hideScanNotice()
                    binding.surveyStatusText.setText(R.string.scan_hint_stop_and_go)
                }
            }
            binding.scanProgressBar.visibility = View.GONE
            updateButtonStates()
        }
        stopAndGoScanJob = scanJob
        scanJob.invokeOnCompletion {
            if (stopAndGoScanJob === scanJob) stopAndGoScanJob = null
        }
    }

    /** Retry of the RF scan of the pending point: the same point, nothing made twice. */
    private fun retryPendingRfScan() {
        if (viewModel.resumeRfPending() != null) scanWifi()
    }

    private var scanNotice: com.google.android.material.snackbar.Snackbar? = null
    private var scanNoticeText: Int = 0

    /** A persistent notice that stays while the wait lasts; asking for the same one again changes nothing (no repeats at each attempt). */
    private fun showScanNotice(text: Int, retry: (() -> Unit)? = null) {
        if (scanNotice?.isShown == true && scanNoticeText == text) return
        hideScanNotice()
        scanNoticeText = text
        scanNotice = com.google.android.material.snackbar.Snackbar.make(binding.root, text, com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE)
            .also { bar -> if (retry != null) bar.setAction(R.string.scan_retry) { retry() }; bar.show() }
    }

    private fun hideScanNotice() {
        scanNotice?.dismiss()
        scanNotice = null
        scanNoticeText = 0
    }

    private fun startPendingScanAction() {
        when (val action = viewModel.grantPendingScanAccess()) {
            is StartedScanAction.StopAndGo -> scanWifi()
            StartedScanAction.Continuous -> {
                Toast.makeText(this, R.string.track_started, Toast.LENGTH_SHORT).show()
                startContinuousScanningLoop()
            }
            null -> Unit
        }
    }

    private fun mapScanResults(results: List<android.net.wifi.ScanResult>): List<WifiNetworkInfo> = ScanResultMapper.map(results)
    //</editor-fold>

    //<editor-fold desc="Note & Calibration Logic">
    private fun handleNoteTap(x: Float, y: Float) {
        val originalCoords = getOriginalImageCoordinates(binding.mapImageView, x, y) ?: return
        showNoteCreationDialog(originalCoords)
    }

    private fun showNoteCreationDialog(noteCoords: FloatArray) {
        tempPhotoUriForNote = null
        val dialogView = layoutInflater.inflate(R.layout.dialog_create_note, null)
        val noteEditText = dialogView.findViewById<EditText>(R.id.noteEditText)
        val photoPreview = dialogView.findViewById<ImageView>(R.id.photoPreview)
        val addPhotoButton = dialogView.findViewById<Button>(R.id.addPhotoButton)
        activeNoteDialogPreview = photoPreview
        addPhotoButton.setOnClickListener { showImageSourceChooser() }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.create_note_title)
            .setView(dialogView)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()
        dialog.setOnShowListener {
            val saveButton = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            saveButton.setOnClickListener {
                val text = noteEditText.text.toString()
                if (text.isBlank() && tempPhotoUriForNote == null) {
                    Toast.makeText(this, R.string.note_content_required, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val photoUri = tempPhotoUriForNote
                saveButton.isEnabled = false
                lifecycleScope.launch {
                    val metadataResult = withContext(Dispatchers.IO) {
                        runCatching { photoUri?.let(::readNoteImageMetadata) }
                    }
                    metadataResult.onSuccess { metadata ->
                        val note = viewModel.addNote(
                            text = text,
                            photoUri = photoUri?.toString(),
                            photoWidth = metadata?.width,
                            photoHeight = metadata?.height,
                            x = noteCoords[0],
                            y = noteCoords[1],
                            photoFormat = metadata?.format
                        )
                        if (note != null) dialog.dismiss() else saveButton.isEnabled = true
                    }.onFailure { error ->
                        saveButton.isEnabled = true
                        Log.e("NoteImage", "Cannot read note image metadata", error)
                        Toast.makeText(
                            this@SurveyActivity,
                            R.string.note_image_read_failed,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
        dialog.setOnDismissListener { activeNoteDialogPreview = null }
        dialog.show()
        if (photoFirst) {
            photoFirst = false
            takeNotePhoto()
        }
    }

    private fun takeNotePhoto() {
        val photoFile = File.createTempFile("note_photo_", ".jpg", cacheDir)
        val photoUri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.provider", photoFile)
        tempPhotoUriForNote = photoUri
        androidCoordinator.takePicture(photoUri)
    }

    private fun showImageSourceChooser() {
        val options = arrayOf(
            getString(R.string.take_photo),
            getString(R.string.choose_from_gallery)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.image_source_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> takeNotePhoto()
                    1 -> androidCoordinator.selectNoteImage()
                }
            }
            .show()
    }

    private fun handleCalibrationTap(x: Float, y: Float) {
        val originalCoords = getOriginalImageCoordinates(binding.mapImageView, x, y) ?: return
        val points = viewModel.addCalibrationPoint(SurveyCoordinate(originalCoords[0], originalCoords[1]))
        binding.pointsOverlay.setCalibrationLine(points.map { android.graphics.PointF(it.x, it.y) })

        if (points.size == 2) {
            showDistanceInputDialog()
        }
    }

    private fun showDistanceInputDialog() {
        val calibration = viewModel.screenState.value.interaction as? SurveyInteraction.Calibration ?: return
        if (calibration.points.size < 2) return
        val map = viewModel.screenState.value.mapInfo
        val first = calibration.points[0]
        val second = calibration.points[1]
        // A short reference turns a finger's error into a big one across the whole house: say so, and offer to mark again.
        val short = map != null && ScaleCheck.referenceTooShort(map, first, second)
        val message = getString(R.string.enter_distance_message) + if (short && map != null) {
            "\n\n" + getString(R.string.scale_reference_short, Math.round(ScaleCheck.worstCaseError(map, first, second) * 100).toInt().coerceAtLeast(1))
        } else ""
        val editText = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = getString(R.string.distance_meters_hint)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.enter_distance_title)
            .setMessage(message)
            .setView(editText)
            .setCancelable(false)
            .setPositiveButton(R.string.action_ok) { _, _ ->
                // Accepts "7.5" and "7,5": a Spanish keyboard types the comma.
                val distanceMeters = editText.text.toString().trim().replace(',', '.').toDoubleOrNull()
                if (distanceMeters == null || distanceMeters <= 0) {
                    Toast.makeText(this, R.string.invalid_distance_value, Toast.LENGTH_SHORT).show()
                    viewModel.clearCalibration()
                    binding.pointsOverlay.clearCalibrationLine()
                    startFlow.calibrationEnded()
                    return@setPositiveButton
                }
                if (!viewModel.applyCalibration(distanceMeters)) {
                    Toast.makeText(this, R.string.invalid_calibration_points, Toast.LENGTH_SHORT).show()
                    viewModel.clearCalibration()
                    startFlow.calibrationEnded()
                    return@setPositiveButton
                }
                Log.d("Calibration", "Scale: ${viewModel.screenState.value.metersPerUnit} m/px")
                showScaleResult()
            }
            .setNeutralButton(R.string.scale_mark_again) { _, _ ->
                viewModel.clearCalibration()
                binding.pointsOverlay.clearCalibrationLine()
                viewModel.enterCalibrationMode()
            }
            .setNegativeButton(R.string.action_cancel) { dialog, _ ->
                viewModel.clearCalibration()
                binding.pointsOverlay.clearCalibrationLine()
                dialog.cancel()
                startFlow.calibrationEnded()
            }
            .show()
    }

    /** After a scale is set: how big the plan is with it, so the user can see whether it matches their home. */
    private fun showScaleResult() {
        val state = viewModel.screenState.value
        val map = state.mapInfo
        val scale = state.metersPerUnit
        if (map == null || scale == null) return startFlow.calibrationEnded()
        val size = ScaleCheck.size(map, scale)
        val message = getString(R.string.scale_result, size.widthM, size.heightM) +
            if (ScaleCheck.plausible(size)) "" else "\n\n" + getString(R.string.scale_result_odd)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.scale_result_title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(R.string.scale_result_ok) { _, _ -> startFlow.calibrationEnded() }
            .setNeutralButton(R.string.scale_result_fix) { _, _ -> viewModel.enterCalibrationMode() }
            .show()
    }
    //</editor-fold>

    //<editor-fold desc="Helpers">
    private fun getOriginalImageCoordinates(
        photoView: com.github.chrisbanes.photoview.PhotoView,
        screenX: Float,
        screenY: Float
    ): FloatArray? {
        val matrix = android.graphics.Matrix()
        photoView.getDisplayMatrix(matrix)
        val inverseMatrix = android.graphics.Matrix()
        matrix.invert(inverseMatrix)
        val screenPoints = floatArrayOf(screenX, screenY)
        inverseMatrix.mapPoints(screenPoints)
        val mapper = currentCoordinateMapper() ?: return null
        if (!mapper.containsDrawablePoint(screenPoints[0], screenPoints[1])) return null
        return mapper.drawableToSource(screenPoints[0], screenPoints[1])
    }

    private fun currentCoordinateMapper(): ImageCoordinateMapper? {
        val mapInfo = viewModel.screenState.value.mapInfo ?: return null
        val drawable = binding.mapImageView.drawable ?: return null
        val drawableWidth = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
        val drawableHeight = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
        return ImageCoordinateMapper(
            sourceWidth = mapInfo.width,
            sourceHeight = mapInfo.height,
            drawableWidth = drawableWidth,
            drawableHeight = drawableHeight
        )
    }

    private fun syncOverlayTransform() {
        val mapper = currentCoordinateMapper() ?: return
        binding.pointsOverlay.updateTransform(binding.mapImageView.imageMatrix, mapper)
    }

    private fun readNoteImageMetadata(uri: Uri): NoteImageMetadata {
        return noteImageMetadataReader.read(uri)
    }

    private fun canChangeFloor(): Boolean {
        val blocked = viewModel.screenState.value.interaction !is SurveyInteraction.Idle
        if (blocked) {
            Toast.makeText(this, R.string.floor_switch_busy, Toast.LENGTH_SHORT).show()
        }
        return !blocked
    }

    private fun showAddFloorDialog(mapUri: Uri) {
        val operation = viewModel.screenState.value.interaction as? SurveyInteraction.ProjectBusy
        if (operation?.operation != ProjectOperation.FLOOR_MAP_SELECTION) return
        val dialogBinding = DialogFloorNameBinding.inflate(layoutInflater)
        dialogBinding.floorNameInput.setText(
            getString(R.string.default_added_floor_name, availableFloors.size + 1)
        )
        dialogBinding.floorNameInput.selectAll()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_floor_title)
            .setMessage(getString(R.string.add_floor_plan_selected, queryDisplayName(mapUri)))
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.action_add) { _, _ ->
                val name = dialogBinding.floorNameInput.text?.toString().orEmpty().trim()
                addFloor(mapUri, name.ifBlank { getString(R.string.default_floor_plan_name) })
            }
            .setNegativeButton(R.string.action_cancel) { _, _ ->
                viewModel.finishProjectOperation(ProjectOperation.FLOOR_MAP_SELECTION)
            }
            .setOnCancelListener {
                viewModel.finishProjectOperation(ProjectOperation.FLOOR_MAP_SELECTION)
            }
            .show()
    }

    private fun switchFloor(floorId: String) {
        val projectId = currentProjectId ?: return
        if (!canChangeFloor()) return
        val previousFloorId = currentFloorId
        val snapshot = createProjectSnapshot()
        if (!viewModel.beginProjectOperation(ProjectOperation.FLOOR_SWITCH)) return
        lifecycleScope.launch {
            isProjectReady = false
            updateButtonStates()
            showProjectOperationProgress(R.string.switching_floor)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (previousFloorId != null && snapshot != null) {
                        ProjectAutosave.saveNow(SaveKey(projectId, previousFloorId)) {
                            projectRepository.saveProject(projectId, previousFloorId, snapshot)
                        }
                    }
                    projectRepository.openProject(projectId, floorId)
                }
            }
            result.onSuccess(::displayProject)
                .onFailure { error ->
                    hideProjectOperation()
                    isProjectReady = true
                    viewModel.finishProjectOperation(ProjectOperation.FLOOR_SWITCH)
                    previousFloorId?.let(::renderFloorDropdown)
                    updateButtonStates()
                    Log.e("ProjectStorage", "Cannot switch floor", error)
                    Toast.makeText(
                        this@SurveyActivity,
                        getString(R.string.floor_switch_failed, error.message ?: getString(R.string.unknown_error)),
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    private fun addFloor(mapUri: Uri, floorName: String) {
        val projectId = currentProjectId ?: return
        if (!viewModel.beginProjectOperation(ProjectOperation.FLOOR_ADD)) return
        val previousFloorId = currentFloorId
        val snapshot = createProjectSnapshot()
        val displayName = queryDisplayName(mapUri)
        lifecycleScope.launch {
            isProjectReady = false
            updateButtonStates()
            showProjectOperationProgress(R.string.adding_floor)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (previousFloorId != null && snapshot != null) {
                        ProjectAutosave.saveNow(SaveKey(projectId, previousFloorId)) {
                            projectRepository.saveProject(projectId, previousFloorId, snapshot)
                        }
                    }
                    val input = requireNotNull(contentResolver.openInputStream(mapUri)) {
                        getString(R.string.floor_plan_read_failed)
                    }
                    projectRepository.addFloor(projectId, input, displayName, floorName)
                }
            }
            result.onSuccess(::displayProject)
                .onFailure { error ->
                    hideProjectOperation()
                    isProjectReady = true
                    viewModel.finishProjectOperation(ProjectOperation.FLOOR_ADD)
                    updateButtonStates()
                    Log.e("ProjectStorage", "Cannot add floor", error)
                    Toast.makeText(
                        this@SurveyActivity,
                        getString(R.string.floor_add_failed, error.message ?: getString(R.string.unknown_error)),
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return cursor.getString(index)
            }
        }
        return getString(R.string.default_floor_plan_name)
    }

    private fun loadProject(projectId: String) {
        if (!viewModel.beginProjectOperation(ProjectOperation.INITIAL_LOAD)) return
        lifecycleScope.launch {
            showProjectOperationProgress(R.string.loading_project)
            val result = withContext(Dispatchers.IO) {
                runCatching { projectRepository.openProject(projectId) }
            }
            result.onSuccess(::displayProject).onFailure { error ->
                viewModel.finishProjectOperation(ProjectOperation.INITIAL_LOAD)
                Log.e("ProjectStorage", "Error opening project", error)
                showProjectOperationError(
                    getString(
                        R.string.project_open_error,
                        error.message ?: getString(R.string.unknown_error)
                    )
                )
            }
        }
    }

    private fun displayProject(project: LocalSurveyProject) {
        currentProjectTitle = project.title
        currentFloorId = project.activeFloorId
        availableFloors = project.floors.map { FloorOption(it.id, it.name) }
        binding.surveyToolbar.title = project.title
        renderFloorDropdown(project.activeFloorId)
        val floor = project.activeFloor
        currentMapUri = Uri.fromFile(floor.mapFile)
        currentFloorPlanId = floor.esxFloorPlanId
        isProjectReady = false
        updateButtonStates()
        if (binding.projectOperationOverlay.visibility != View.VISIBLE) {
            showProjectOperationProgress(R.string.loading_project)
        }
        binding.mapImageView.load(floor.mapFile) {
            listener(
                onSuccess = { _, _ ->
                    isProjectReady = true
                    hideProjectOperation()
                    binding.mapImageView.post(::syncOverlayTransform)
                    updateButtonStates()
                    if (viewModel.screenState.value.isTracking &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) {
                        startContinuousScanningLoop()
                    }
                },
                onError = { _, result ->
                    isProjectReady = false
                    showProjectOperationError(
                        getString(
                            R.string.map_decode_error,
                            result.throwable.message ?: getString(R.string.unknown_error)
                        )
                    )
                    updateButtonStates()
                }
            )
        }
        binding.mapImageView.maximumScale = 10.0f
        // Another floor's data is about to replace this one: home mode lets go of the floor it was following.
        if (compareView.active) compareView.close()
        homeMode.detach()
        apMode.detach()
        viewModel.loadProject(
            mapInfo = floor.mapInfo,
            scale = floor.metersPerUnit,
            scanPoints = floor.scanPoints,
            continuousSessions = floor.continuousScanSessions,
            notes = floor.notes,
            skippedSuggestions = floor.skippedSuggestions,
            // Without these a reopened floor lost its runs (and planned points) on the next save.
            activeRuns = floor.activeRuns,
            plannedPoints = floor.plannedPoints,
            routeDrafts = floor.routeDrafts
        )
        homeMode.attach(projectRepository.directoryOf(project.id), floor.id)
        apMode.attach(projectRepository.directoryOf(project.id), floor.id)
        layerBar.refresh()
        applyMeasureOption()
        updateModeChip()
        if (compareOnLoad) { compareOnLoad = false; startCompareFlow() }
        if (!intent.getBooleanExtra(EXTRA_SKIP_MODE_PROMPT, false) && !compareOnLoad) {
            startFlow.maybeAsk(project.id, floor.id, hasScale = (floor.metersPerUnit ?: 0.0) > 0.0, alreadyInHome = homeMode.active)
        }
        binding.mapImageView.post(::syncOverlayTransform)
    }

    private fun restoreRetainedProject(): Boolean {
        val mapUri = currentMapUri ?: return false
        if (!viewModel.screenState.value.hasMap) return false
        isProjectReady = false
        showProjectOperationProgress(R.string.loading_project)
        binding.mapImageView.load(mapUri) {
            listener(
                onSuccess = { _, _ ->
                    isProjectReady = true
                    hideProjectOperation()
                    binding.mapImageView.post(::syncOverlayTransform)
                    updateButtonStates()
                    if (viewModel.screenState.value.isTracking &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) {
                        startContinuousScanningLoop()
                    }
                },
                onError = { _, result ->
                    showProjectOperationError(
                        getString(
                            R.string.map_decode_error,
                            result.throwable.message ?: getString(R.string.unknown_error)
                        )
                    )
                }
            )
        }
        binding.mapImageView.maximumScale = 10.0f
        binding.surveyToolbar.title = currentProjectTitle.ifBlank { getString(R.string.survey_screen_title) }
        currentFloorId?.let(::renderFloorDropdown)
        // The screen was recreated (rotation): home mode picks its session up again for this floor.
        val projectId = currentProjectId
        val floorId = currentFloorId
        if (projectId != null && floorId != null) {
            homeMode.attach(projectRepository.directoryOf(projectId), floorId)
            apMode.attach(projectRepository.directoryOf(projectId), floorId)
            layerBar.refresh()
        }
        updateModeChip()
        return true
    }

    private fun renderFloorDropdown(activeFloorId: String) {
        val labels = availableFloors.map(FloorOption::name) + getString(R.string.add_floor_dropdown_item)
        binding.floorDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        availableFloors.firstOrNull { it.id == activeFloorId }?.let { active ->
            binding.floorDropdown.setText(active.name, false)
        }
    }

    private fun scheduleProjectSave() {
        if (!isProjectReady) return
        persistCurrentProject(SAVE_DEBOUNCE_MILLIS)
    }

    /** Saves in the process-wide [ProjectAutosave] scope, so it also completes in the background. */
    private fun persistCurrentProject(delayMillis: Long = 0L) {
        val projectId = currentProjectId ?: return
        val floorId = currentFloorId ?: return
        val snapshot = createProjectSnapshot() ?: return
        val repository = projectRepository
        // Keyed by project and floor: it only replaces this floor's pending save.
        ProjectAutosave.schedule(SaveKey(projectId, floorId), delayMillis) { repository.saveProject(projectId, floorId, snapshot) }
    }

    /**
     * Collected for as long as the Activity exists (also while stopped): saves progressive test
     * results and track changes in the background, keeps the foreground service in step with
     * tracks/tests and warns when saving keeps failing.
     */
    private fun setupBackgroundObservers() {
        // Mejora 3: checkpoint of the open route, so a process death or a reboot does not lose it.
        // rc.2 · 2: a first draft when the route starts, then at most every
        // RouteDraftCheckpointer.INTERVAL_MILLIS while it changes; samples never postpone it.
        lifecycleScope.launch {
            var tracked: SaveKey? = null
            viewModel.routeDraftRevision.collect {
                val projectId = currentProjectId
                val floorId = currentFloorId
                val sessionId = viewModel.activeRouteSessionId
                val key = if (projectId != null && floorId != null && sessionId != null) SaveKey(projectId, floorId, sessionId) else null
                // The route ended (saved by the floor save) or another one started: stop the old one.
                tracked?.takeIf { it != key }?.let { ProjectAutosave.routes.close(it) }
                tracked = key
                if (key == null) return@collect
                val repository = projectRepository
                ProjectAutosave.routes.changed(key, build = { viewModel.activeRouteDraft(key.floorId) }) { draft ->
                    repository.saveRouteDraft(key.projectId, key.floorId, draft)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.screenState.collect { state ->
                    val draft = state.interruptedRoutes.firstOrNull { it.sessionId !in offeredRouteDrafts }
                    if (draft != null && state.interaction is SurveyInteraction.Idle && isProjectReady) offerInterruptedRoute(draft)
                }
            }
        }
        lifecycleScope.launch {
            var previous: SurveyScreenState? = null
            viewModel.screenState.collect { state ->
                val last = previous
                if (last != null && surveyChanged(last, state)) scheduleProjectSave()
                // Active tests hold the service themselves; the Continuous capture holds its own.
                val testing = state.interaction is SurveyInteraction.ActiveTesting
                val wasTesting = last?.interaction is SurveyInteraction.ActiveTesting
                if (testing && !wasTesting) SurveyForegroundService.acquire(applicationContext, SurveyForegroundService.REASON_TESTS, currentProjectId)
                if (!testing && wasTesting) SurveyForegroundService.release(applicationContext, SurveyForegroundService.REASON_TESTS)
                previous = state
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var shown: CaptureStatus? = null
                viewModel.captureStatus.collect { status ->
                    val before = shown
                    shown = status
                    if (status.stoppedBecause != null && status.stoppedBecause != before?.stoppedBecause) {
                        Toast.makeText(this@SurveyActivity, captureStopMessage(status.stoppedBecause), Toast.LENGTH_LONG).show()
                    }
                    if (status.running && status.serviceProblem != null && status.serviceProblem != before?.serviceProblem) {
                        Toast.makeText(this@SurveyActivity, getString(R.string.capture_service_failed, status.serviceProblem), Toast.LENGTH_LONG).show()
                    }
                    // The route keeps recording; scanning is what the limit stops. One persistent notice for the whole wait.
                    when (status.scanNotice) {
                        CaptureStatus.NOTICE_LIMITED -> showScanNotice(R.string.scan_limited_route_continues)
                        CaptureStatus.NOTICE_REJECTED -> if (before?.scanNotice != CaptureStatus.NOTICE_REJECTED) {
                            Toast.makeText(this@SurveyActivity, R.string.scan_start_failed, Toast.LENGTH_LONG).show()
                        }
                        else -> if (before?.scanNotice != null) hideScanNotice()
                    }
                    if (status.running) updateSurveyModeUi()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ProjectAutosave.failures.collect { failures ->
                    saveFailureSnackbar?.dismiss()
                    // Only this project's floors; each floor keeps its own error until it saves.
                    val mine = failures.filterKeys { it.projectId == currentProjectId }
                    saveFailureSnackbar = mine.takeIf { it.isNotEmpty() }?.let { failing ->
                        val names = failing.keys.map { key -> availableFloors.firstOrNull { it.id == key.floorId }?.name ?: key.floorId }
                        com.google.android.material.snackbar.Snackbar
                            .make(binding.root, getString(R.string.save_failed_floors, names.joinToString(", "), failing.values.first()),
                                com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE)
                            .setAction(R.string.save_retry) { persistCurrentProject() }
                            .also { it.show() }
                    }
                }
            }
        }
    }

    private fun captureStopMessage(reason: String): Int = when (reason) {
        ErrorCodes.NOT_ON_WIFI, "wifi_disabled" -> R.string.continuous_stopped_wifi_disabled
        "permission_denied" -> R.string.permissions_required
        else -> R.string.continuous_stopped_scan_unavailable
    }

    private val offeredRouteDrafts = mutableSetOf<String>()

    private fun offerInterruptedRoute(draft: RouteDraft) {
        offeredRouteDrafts += draft.sessionId
        RouteRecoveryDialog.show(
            this, draft,
            // Saving it adds the route to the floor; the floor save removes the draft afterwards.
            onSave = { viewModel.finalizeInterruptedRoute(draft.sessionId) },
            onContinue = {
                if (viewModel.requestResumeRoute(draft.sessionId)) androidCoordinator.ensureWifiScanAccess()
            },
            onDiscard = {
                viewModel.discardInterruptedRoute(draft.sessionId)
                val projectId = currentProjectId ?: return@show
                val floorId = currentFloorId ?: return@show
                val repository = projectRepository
                // A pending checkpoint of this session is cancelled (or awaited) before the delete.
                ProjectAutosave.routes.closeLater(SaveKey(projectId, floorId, draft.sessionId)) {
                    runCatching { repository.deleteRouteDraft(projectId, floorId, draft.sessionId) }
                }
            }
        )
    }

    private fun surveyChanged(previous: SurveyScreenState, state: SurveyScreenState): Boolean =
        state.scanPoints != previous.scanPoints ||
            state.continuousScanSessions != previous.continuousScanSessions ||
            state.notes != previous.notes ||
            state.metersPerUnit != previous.metersPerUnit ||
            state.skippedSuggestions != previous.skippedSuggestions ||
            state.activeRuns != previous.activeRuns ||
            state.plannedPoints != previous.plannedPoints

    private fun createProjectSnapshot(): ProjectSnapshot? {
        return viewModel.projectSnapshot()
    }

    private fun quantityString(@PluralsRes resource: Int, quantity: Int): String =
        resources.getQuantityString(resource, quantity, quantity)
    //</editor-fold>

    companion object {
        private const val POINT_TOUCH_RADIUS_DP = 20f
        private const val MAX_ROGUE_LISTED = 25
        private const val MAX_RADIOS_LISTED = 60
        private const val AP_RADIO_REACH_METERS = 8.0
        /** The dragged point is drawn this far above the finger. */
        private const val DRAG_OFFSET_DP = 56f
        private const val PROJECT_URL = "https://github.com/mpedreira/nimwifi"
        /** Attribution: nimWifi is based on WiProber (MIT). */
        private const val ORIGINAL_PROJECT_URL = "https://github.com/htechno/WiProber"
        private const val NOTE_PREVIEW_MAX_SIZE_PX = 1_024
        const val EXTRA_PROJECT_ID = "project_id"
        /** Tests that open the screen on a prepared project skip the first-time mode question. */
        const val EXTRA_SKIP_MODE_PROMPT = "skip_mode_prompt"
        /** Opened from the projects screen to compare two measurements. */
        const val EXTRA_COMPARE = "compare"
        private const val SAVE_DEBOUNCE_MILLIS = 750L
        private const val SUGGESTION_TOUCH_RADIUS_DP = 32f
        private const val SCAN_RETRY_DELAY_MILLIS = 1_000L
        private const val STATE_LAST_TOUCH_X = "last_touch_x"
        private const val STATE_LAST_TOUCH_Y = "last_touch_y"
        private const val STATE_CURRENT_MAP_URI = "current_map_uri"
        private const val STATE_CURRENT_FLOOR_ID = "current_floor_id"
        private const val STATE_FLOOR_IDS = "floor_ids"
        private const val STATE_FLOOR_NAMES = "floor_names"
        private const val STATE_PROJECT_TITLE = "project_title"
        private const val STATE_MEASURE_ACTION = "measure_action"
    }

    private data class FloorOption(val id: String, val name: String)

}
