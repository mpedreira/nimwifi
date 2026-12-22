package com.mpedreira.nimwifi

import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The dated measurements of the open floor on the survey screen: list, new, activate, rename,
 * delete, evolution and comparison. The data work is in [MeasurementStore] and [MeasurementReport]
 * (tested on the JVM); this class asks, shows, and keeps the order that makes a switch safe:
 * archive the live data, save the new live data, and only then commit.
 */
internal class SurveyMeasurements(
    private val activity: AppCompatActivity,
    private val viewModel: MainViewModel,
    private val repository: ProjectRepository,
    private val project: () -> Pair<String, String>?,
    private val snapshot: () -> ProjectSnapshot?,
    private val network: () -> String?,
    private val coverageMinDbm: () -> Int,
    private val showBusy: (Int) -> Unit,
    private val hideBusy: () -> Unit,
    /** The floor now holds other data: redraw everything that depends on it. */
    private val onSwitched: () -> Unit,
    /** A comparison is ready: show it on the plan (labels of the two measurements, the result, the full text). */
    private val onCompared: (before: String, after: String, result: MeshComparisonResult, text: String) -> Unit,
    /** The history of the floor's AP layouts: a comparison says which APs changed between the two dates. */
    private val apHistory: () -> ApHistory = { ApHistory() }
) {
    private val dates = DateFormat.getDateInstance(DateFormat.MEDIUM)

    private fun store(): Pair<MeasurementStore, String>? {
        val (projectId, floorId) = project() ?: return null
        return MeasurementStore(repository.directoryOf(projectId)) to floorId
    }

    private fun label(m: MeasurementMeta): String =
        m.name.ifBlank { activity.getString(R.string.measurements_default_name, dates.format(Date(m.createdAt))) }

    private fun labelAndDate(m: MeasurementMeta): String =
        MeasurementNames.withDate(label(m), m.name.isBlank(), dates.format(Date(m.createdAt)))

    // --- The list --------------------------------------------------------------------------------

    fun show() {
        val (s, floorId) = store() ?: return
        val live = viewModel.measurementData()
        activity.lifecycleScope.launch {
            val index = withContext(Dispatchers.IO) { runCatching { s.index(floorId, live) }.getOrNull() } ?: return@launch error(null)
            val items = index.measurements.sortedByDescending { it.createdAt }
            val labels = items.map { m ->
                val data = if (m.id == index.activeId) live else runCatching { withContext(Dispatchers.IO) { s.load(floorId, m.id, live) } }.getOrNull()
                val n = data?.scanPoints?.mapNotNull { it.pointId }?.distinct()?.size ?: 0
                (if (m.id == index.activeId) "● " else "○ ") + labelAndDate(m) + " · " +
                    activity.resources.getQuantityString(R.plurals.survey_point_count, n, n)
            }.toTypedArray()
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.measurements_title)
                .setItems(labels) { _, which -> itemActions(index, items[which]) }
                .setPositiveButton(R.string.measurements_new) { _, _ -> askNew() }
                .setNeutralButton(R.string.measurements_evolution) { _, _ -> evolution() }
                .setNegativeButton(R.string.home_result_close, null)
                .show()
        }
    }

    /**
     * *Compare measurements* from the main menu: any two dated measurements of this plan, whatever mode
     * took them. The first list is the older one (before), the second the newer one (after).
     */
    fun chooseComparison() {
        val (s, floorId) = store() ?: return
        val live = viewModel.measurementData()
        activity.lifecycleScope.launch {
            val index = withContext(Dispatchers.IO) { runCatching { s.index(floorId, live) }.getOrNull() } ?: return@launch error(null)
            val items = index.measurements.sortedBy { it.createdAt }
            if (items.size < 2) return@launch Toast.makeText(activity, R.string.compare_needs_two, Toast.LENGTH_LONG).show()
            val labels = items.map { labelAndDate(it) }.toTypedArray()
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.compare_pick_before)
                .setItems(labels) { _, first ->
                    val rest = items.filterIndexed { i, _ -> i != first }
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.compare_pick_after)
                        .setItems(rest.map { labelAndDate(it) }.toTypedArray()) { _, second ->
                            val a = items[first]
                            val b = rest[second]
                            // «Before» is always the older of the two, whatever the order they were picked in.
                            if (a.createdAt <= b.createdAt) compare(a.id, b.id, index) else compare(b.id, a.id, index)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun itemActions(index: MeasurementIndex, m: MeasurementMeta) {
        val active = m.id == index.activeId
        val actions = buildList {
            if (!active) add(R.string.measurements_activate to { switchTo(m.id) })
            if (!active) add(R.string.measurements_compare to { compare(m.id, index.activeId, index) })
            add(R.string.measurements_rename to { askRename(m) })
            if (!active) add(R.string.measurements_delete to { askDelete(m) })
        }
        // The note above the actions needs MessageListDialog: with AlertDialog's setMessage the actions are not drawn.
        MessageListDialog.show(
            activity, label(m), m.note.takeIf { it.isNotBlank() },
            actions.map { activity.getString(it.first) },
            onPick = { which -> actions[which].second() }
        )
    }

    // --- New, switch, rename, delete -------------------------------------------------------------------

    /** Asks the name and note of a new dated measurement of the floor; [then] runs once it exists. */
    fun askNew(then: () -> Unit = {}) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * activity.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val name = EditText(activity).apply { hint = activity.getString(R.string.measurements_name_hint); inputType = InputType.TYPE_CLASS_TEXT; setSingleLine() }
        val note = EditText(activity).apply { hint = activity.getString(R.string.measurements_note_hint); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        val copy = CheckBox(activity).apply { text = activity.getString(R.string.measurements_copy_points); isChecked = true }
        box.addView(name); box.addView(note); box.addView(copy)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.measurements_new_title)
            .setView(box)
            .setPositiveButton(R.string.measurements_create) { _, _ ->
                startNew(name.text.toString(), note.text.toString(), emptyList(), copy.isChecked) { then() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Starts a new measurement (used by *New measurement* and by home mode after a node was placed). */
    fun startNew(name: String, note: String, nodes: List<MeasurementNode>, copyPoints: Boolean, then: (baselineId: String?) -> Unit = {}) =
        switch(then = then) { s, floorId, live -> s.startNew(floorId, live, name, note, nodes, copyPoints) }

    private fun switchTo(id: String) = switch { s, floorId, live -> s.switchTo(floorId, live, id) }

    /** Makes the layer [id] the one on the plan (the one on the plan is archived first). */
    fun activate(id: String) = switchTo(id)

    /** The layers of the floor, newest first, and the one on the plan. Null if they cannot be read. */
    fun layers(then: (items: List<MeasurementMeta>, activeId: String) -> Unit) {
        val (s, floorId) = store() ?: return
        val live = viewModel.measurementData()
        activity.lifecycleScope.launch {
            val index = withContext(Dispatchers.IO) { runCatching { s.index(floorId, live) }.getOrNull() } ?: return@launch
            then(index.measurements.sortedByDescending { it.createdAt }, index.activeId)
        }
    }

    /**
     * Judges a reconfiguration: the layer before the move ([baselineId]) against the one on the plan, on the physical points
     * they share, setting the forecast made then against what was measured. [then] gets null if it could not be done.
     */
    fun validateReconfig(baselineId: String, reconfig: SavedReconfig, then: (ReconfigValidation.Result?) -> Unit) {
        val (s, floorId) = store() ?: return then(null)
        val ssid = network() ?: return then(null).also { Toast.makeText(activity, R.string.measurements_no_network, Toast.LENGTH_LONG).show() }
        val live = viewModel.measurementData()
        val state = viewModel.screenState.value
        val scale = state.metersPerUnit
        // Points of the new layer still to be measured: the copies of the previous one not measured yet.
        val measured = state.scanPoints.mapNotNull { it.pointId }.toSet()
        val pending = state.plannedPoints.count { it.batch?.startsWith(HomeCoach.CHECK_BATCH_PREFIX) == true && it.pointId !in measured && !HomeFlow.isNodePoint(it.pointId) }
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val before = s.load(floorId, baselineId, live)
                    val k = HomeBridge.scale(scale)
                    fun set(data: MeasurementData) = MeshSet(MeasurementReport.meshScans(data, ssid, scale, includeRoutes = true))
                    ReconfigValidation.evaluate(
                        set(before), set(live),
                        reconfig.predictions.map { HomeReconfigure.PredictedPoint(it.x, it.y, it.band, it.beforeDbm, it.afterDbm) },
                        reconfig.used.weights, reconfig.used.coverageMinDbm, pending
                    ).also { k.hashCode() }
                }
            }
            then(result.getOrNull())
        }
    }

    /** The text shown for a layer in the list: its name or date, and the date. */
    fun layerLabel(m: MeasurementMeta): String = labelAndDate(m)

    /**
     * Deletes the layer [id] after asking. The one on the plan can be deleted too: another one (the most
     * recent that is left) is put on the plan first. The only layer of a floor cannot be deleted.
     */
    fun deleteLayer(id: String, done: () -> Unit = {}) {
        val (s, floorId) = store() ?: return
        val live = viewModel.measurementData()
        activity.lifecycleScope.launch {
            val index = withContext(Dispatchers.IO) { runCatching { s.index(floorId, live) }.getOrNull() } ?: return@launch error(null)
            val target = index.measurements.firstOrNull { it.id == id } ?: return@launch
            if (index.measurements.size < 2) return@launch Toast.makeText(activity, R.string.layer_delete_only, Toast.LENGTH_LONG).show()
            val points = if (id == index.activeId) live else runCatching { withContext(Dispatchers.IO) { s.load(floorId, id, live) } }.getOrNull() ?: live
            val n = points.scanPoints.mapNotNull { it.pointId }.distinct().size
            MaterialAlertDialogBuilder(activity)
                .setMessage(activity.getString(R.string.layer_delete_confirm, label(target), n, points.continuousScanSessions.size))
                .setPositiveButton(R.string.measurements_delete) { _, _ ->
                    if (id != index.activeId) {
                        activity.lifecycleScope.launch {
                            withContext(Dispatchers.IO) { runCatching { s.delete(floorId, id, viewModel.measurementData()) } }
                            done()
                        }
                    } else {
                        val other = index.measurements.filter { it.id != id }.maxBy { it.createdAt }
                        // Put another layer on the plan, then the old one (now archived) can go.
                        switch(then = {
                            activity.lifecycleScope.launch {
                                withContext(Dispatchers.IO) { runCatching { s.delete(floorId, id, viewModel.measurementData()) } }
                                done()
                            }
                        }) { st, f, l -> st.switchTo(f, l, other.id) }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /**
     * Archive the live data, put the other one in its place, save it, and only then confirm. If the
     * process dies in between, [MeasurementStore.reconcile] settles it on the next open.
     */
    private fun switch(then: (baselineId: String?) -> Unit = {}, operation: (MeasurementStore, String, MeasurementData) -> MeasurementStore.Switch) {
        val (s, floorId) = store() ?: return
        val (projectId, _) = project() ?: return
        if (viewModel.screenState.value.interaction !is SurveyInteraction.Idle) {
            Toast.makeText(activity, R.string.measurements_busy_now, Toast.LENGTH_SHORT).show()
            return
        }
        val live = viewModel.measurementData()
        showBusy(R.string.measurements_busy)
        activity.lifecycleScope.launch {
            val switched = withContext(Dispatchers.IO) { runCatching { operation(s, floorId, live) } }
            val result = switched.getOrNull()
            if (result == null) {
                hideBusy()
                return@launch error(switched.exceptionOrNull())
            }
            if (!viewModel.replaceMeasurementData(result.data)) {
                hideBusy()
                return@launch Toast.makeText(activity, R.string.measurements_busy_now, Toast.LENGTH_SHORT).show()
            }
            val saved = snapshot()
            val committed = withContext(Dispatchers.IO) {
                runCatching {
                    if (saved != null) ProjectAutosave.saveNow(SaveKey(projectId, floorId)) { repository.saveProject(projectId, floorId, saved) }
                    s.commit(floorId)
                }
            }
            hideBusy()
            committed.exceptionOrNull()?.let { error(it) }
            onSwitched()
            // The measurement that was left (the baseline of a comparison) is the one the switch recorded as pending.
            then(result.index.pending?.fromId)
        }
    }

    private fun askRename(m: MeasurementMeta) {
        val (s, floorId) = store() ?: return
        val input = EditText(activity).apply { setText(m.name); hint = label(m); inputType = InputType.TYPE_CLASS_TEXT; setSingleLine() }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.measurements_rename)
            .setView(input)
            .setPositiveButton(R.string.action_ok) { _, _ ->
                val live = viewModel.measurementData()
                activity.lifecycleScope.launch { withContext(Dispatchers.IO) { runCatching { s.update(floorId, m.id, live, name = input.text.toString()) } }; show() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askDelete(m: MeasurementMeta) {
        val (s, floorId) = store() ?: return
        MaterialAlertDialogBuilder(activity)
            .setMessage(activity.getString(R.string.measurements_delete_confirm, label(m)))
            .setPositiveButton(R.string.measurements_delete) { _, _ ->
                val live = viewModel.measurementData()
                activity.lifecycleScope.launch { withContext(Dispatchers.IO) { runCatching { s.delete(floorId, m.id, live) } }; show() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Saves the node layout with a measurement (null: the active one): it is what explains a change between two dates. */
    fun setLayout(measurementId: String?, nodes: List<MeasurementNode>) {
        val (s, floorId) = store() ?: return
        val live = viewModel.measurementData()
        activity.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { s.update(floorId, measurementId ?: s.index(floorId, live).activeId, live, nodes = nodes) }
            }
        }
    }

    // --- Evolution and comparison ------------------------------------------------------------------------

    private fun evolution() {
        val (s, floorId) = store() ?: return
        val ssid = network() ?: return Toast.makeText(activity, R.string.measurements_no_network, Toast.LENGTH_LONG).show()
        val live = viewModel.measurementData()
        val scale = viewModel.screenState.value.metersPerUnit
        val short = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault())
        val shortWithTime = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault())
        activity.lifecycleScope.launch {
            val shown = withContext(Dispatchers.IO) {
                runCatching {
                    val index = s.index(floorId, live)
                    val ordered = index.measurements.sortedBy { it.createdAt }
                    val loaded = ordered.map { it to s.load(floorId, it.id, live) }
                    val evolution = MeasurementReport.evolution(EvolutionLabels.build(loaded.map { it.first.createdAt }, short, shortWithTime).zip(loaded.map { it.second }), ssid, scale, coverageMinDbm())
                    // Which APs changed between one measurement and the next, from the one inventory: a jump in the lines can be read against it.
                    val ends = loaded.map { (m, d) -> ApHistoryOps.spanOf(m.createdAt, d.scanPoints.map { it.timestamp } + d.continuousScanSessions.flatMap { listOf(it.startTime, it.endTime).filter { t -> t > 0 } }).second }
                    val apSteps = ApHistoryOps.changesBetween(apHistory(), ends)
                    val kScale = HomeBridge.scale(scale)
                    // The same, in words: one block per measurement, with its name, its note and the counts.
                    val text = loaded.mapIndexed { i, (m, data) ->
                        val byPoints = evolution.series.filter { !it.routes }.mapNotNull { sr -> sr.values[i]?.let { "${sr.band} GHz ${Math.round(it)}%" } }
                        val byRoutes = evolution.series.filter { it.routes }.mapNotNull { sr -> sr.values[i]?.let { "${sr.band} GHz ${Math.round(it)}%" } }
                        buildString {
                            append("${labelAndDate(m)}\n   ")
                            append(activity.getString(R.string.evolution_counts, evolution.points[i], evolution.routeScans[i]))
                            append("\n   ")
                            append(if (byPoints.isEmpty()) activity.getString(R.string.measurements_nothing_heard) else byPoints.joinToString(" · "))
                            if (byRoutes.isNotEmpty()) append("\n   " + activity.getString(R.string.evolution_routes, "~", byRoutes.joinToString(" · ")))
                            if (apSteps[i].isNotEmpty()) append("\n   " + activity.getString(R.string.evolution_aps_changed, apSteps[i].joinToString("; ") { apChangeText(it, kScale) }))
                            if (m.note.isNotBlank()) append("\n   “${m.note}”")
                        }
                    }
                    Triple(evolution, text, apSteps.map { it.isNotEmpty() })
                }
            }
            val (evolution, text, apChanged) = shown.getOrNull() ?: return@launch error(shown.exceptionOrNull())
            val view = activity.layoutInflater.inflate(R.layout.dialog_evolution, null)
            view.findViewById<EvolutionChartView>(R.id.evolutionChart).setEvolution(evolution.labels, evolution.series, apChanged, activity.getString(R.string.evolution_aps_legend))
            view.findViewById<android.widget.TextView>(R.id.evolutionLegend).setText(R.string.evolution_legend)
            view.findViewById<android.widget.TextView>(R.id.evolutionText).text = text.joinToString("\n\n")
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.measurements_evolution)
                .setView(view)
                .setPositiveButton(R.string.home_result_close, null)
                .show()
        }
    }

    /** Compares [beforeId] with [afterId] and shows where the signal improved and where it got worse. */
    fun compare(beforeId: String, afterId: String? = null, known: MeasurementIndex? = null) {
        val (s, floorId) = store() ?: return
        val ssid = network() ?: return Toast.makeText(activity, R.string.measurements_no_network, Toast.LENGTH_LONG).show()
        val live = viewModel.measurementData()
        val scale = viewModel.screenState.value.metersPerUnit
        activity.lifecycleScope.launch {
            val shown = withContext(Dispatchers.IO) {
                runCatching {
                    val index = known ?: s.index(floorId, live)
                    val afterId = afterId ?: index.activeId
                    val before = s.load(floorId, beforeId, live)
                    val after = s.load(floorId, afterId, live)
                    val k = HomeBridge.scale(scale)
                    fun span(id: String, data: MeasurementData) = ApHistoryOps.spanOf(
                        index.measurements.first { it.id == id }.createdAt,
                        data.scanPoints.map { it.timestamp } + data.continuousScanSessions.flatMap { listOf(it.startTime, it.endTime).filter { t -> t > 0 } }
                    )
                    // The nodes of a measurement are the APs of the inventory in force when it was taken; the copy saved with the
                    // measurement is only a fallback for projects that have no AP history (it is not a second source of truth).
                    fun nodes(id: String, data: MeasurementData): List<HomeNode> {
                        val h = apHistory()
                        val fromInventory = if (h.hasAps) h.nodesAt(span(id, data).second) else emptyList()
                        val chosen = fromInventory.ifEmpty { index.measurements.first { it.id == id }.nodes }
                        return chosen.map { HomeNode(it.id, it.x * k, it.y * k, it.bssids.map(String::lowercase).toSet()) }
                    }
                    val result = MeasurementReport.compare(before, after, ssid, scale, nodes(beforeId, before), nodes(afterId, after), MeshCompareParams(coverageMinDbm = coverageMinDbm()))
                    val apLines = apChangeLines(span(beforeId, before), span(afterId, after), scale)
                    // Names for the details: the points by label (the compared point is the earlier one) and the APs of the later layout.
                    val pointLabels = SsidCoverage.labels(after.scanPoints, after.plannedPoints) + SsidCoverage.labels(before.scanPoints, before.plannedPoints)
                    val h = apHistory()
                    val apNames = (h.layoutAt(span(beforeId, before).second).aps + h.layoutAt(span(afterId, after).second).aps).associate { it.id to it.name }
                    Triple(label(index.measurements.first { it.id == beforeId }) to label(index.measurements.first { it.id == afterId }), result, apLines to (pointLabels to apNames))
                }
            }
            val (names, result, extra) = shown.getOrNull() ?: return@launch error(shown.exceptionOrNull())
            val (a, b) = names
            val (apLines, labels) = extra
            onCompared(a, b, result, describe(result, labels.first, labels.second) + apLines.joinToString("") { "\n" + it })
        }
    }

    /**
     * What the layout of the APs did between the two measurements: which moved, were added or removed. A measurement that
     * crosses a change cannot be described by one layout, and it is said rather than a layout picked silently.
     */
    private fun apChangeText(c: ApChange, k: Double): String = when (c) {
        is ApChange.Moved -> activity.getString(R.string.aps_change_moved, c.name, c.distancePx * k)
        is ApChange.Added -> activity.getString(R.string.aps_change_added, c.name)
        is ApChange.Removed -> activity.getString(R.string.aps_change_removed, c.name)
        is ApChange.Renamed -> activity.getString(R.string.aps_change_renamed, c.from, c.to)
        is ApChange.RadiosChanged -> activity.getString(R.string.aps_change_radios, c.name)
    }

    private fun apChangeLines(before: Pair<Long?, Long?>, after: Pair<Long?, Long?>, metersPerUnit: Double?): List<String> {
        val h = apHistory()
        if (!h.hasAps) return emptyList()
        val k = HomeBridge.scale(metersPerUnit)
        val lines = mutableListOf<String>()
        val changes = ApHistoryOps.diff(h.layoutAt(before.second), h.layoutAt(after.second))
        if (changes.isEmpty()) lines += activity.getString(R.string.compare_aps_same)
        else {
            lines += activity.getString(R.string.compare_aps_changed)
            changes.forEach { c -> lines += "  " + apChangeText(c, k) }
        }
        if (h.spansChange(before.first, before.second)) lines += activity.getString(R.string.compare_aps_spans, activity.getString(R.string.compare_aps_spans_before))
        if (h.spansChange(after.first, after.second)) lines += activity.getString(R.string.compare_aps_spans, activity.getString(R.string.compare_aps_spans_after))
        return lines
    }

    private fun describe(result: MeshComparisonResult, pointLabels: Map<String, String>, apNames: Map<String, String>): String {
        if (result.bands.isEmpty()) return activity.getString(R.string.compare_nothing)
        val lines = mutableListOf<String>()
        for (b in result.bands) {
            lines += activity.getString(R.string.compare_band, b.band, Math.round(b.coveredBeforePct).toInt(), Math.round(b.coveredAfterPct).toInt(), b.improved, b.same, b.worse)
            b.meanDeltaDb?.let { mean ->
                val verdict = activity.getString(when (b.significant) { true -> R.string.compare_real; false -> R.string.compare_noise; null -> R.string.compare_few_points })
                lines += activity.getString(R.string.compare_mean, mean, verdict)
            }
            if (b.nowHeard + b.noLongerHeard > 0) lines += activity.getString(R.string.compare_heard, b.nowHeard, b.noLongerHeard)
            if (b.worst.isNotEmpty()) {
                lines += activity.getString(R.string.compare_worst)
                b.worst.take(3).forEach { c ->
                    lines += if (c.afterDbm == null) activity.getString(R.string.compare_worst_lost, CompareLabels.point(c.pointId, pointLabels))
                    else if (c.beforeDbm == null) activity.getString(R.string.compare_worst_new, CompareLabels.point(c.pointId, pointLabels), c.afterDbm)
                    else activity.getString(R.string.compare_worst_item, CompareLabels.point(c.pointId, pointLabels), c.beforeDbm, c.afterDbm)
                }
            }
            if (b.servedAfter.isNotEmpty()) lines += activity.getString(R.string.compare_served, CompareLabels.served(b.servedAfter, apNames))
            lines += ""
        }
        if (result.notComparable.isNotEmpty()) lines += activity.getString(R.string.compare_not_comparable, result.notComparable.size)
        result.skippedBands.forEach { lines += activity.getString(R.string.compare_skipped_band, it) }
        if (ComparisonWarning.BAND_REGRESSION in result.warnings) {
            val worse = result.bands.filter { it.coveredAfterPct < it.coveredBeforePct - 10.0 }.joinToString(", ") { activity.bandLabel(it.band) }
            lines += activity.getString(R.string.compare_regression, worse)
        }
        if (result.pairedByDistance > 0) lines += activity.getString(R.string.compare_paired, result.pairedByDistance, result.pairedFarthestM)
        if (ComparisonWarning.FEW_COMPARABLE_POINTS in result.warnings) lines += activity.getString(R.string.compare_few)
        lines += activity.getString(R.string.compare_signal_only)
        return lines.joinToString("\n")
    }

    private fun error(cause: Throwable?) {
        Toast.makeText(activity, activity.getString(R.string.measurements_error, cause?.message ?: activity.getString(R.string.unknown_error)), Toast.LENGTH_LONG).show()
    }
}
