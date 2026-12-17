package com.mpedreira.nimwifi

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What a project export holds when floors have dated measurements: one folder per moment in the
 * project's history inside the same zip, named `<project>-YYYYMMDDHHMM`, each with exactly what a
 * single export contains (the ESX, `wiprober-performance.json` and the report). An Ekahau project
 * cannot hold the same floor twice, so each date is its own project file; analysis tools read the
 * folders as the versions of one project.
 *
 * With several floors, every floor has its own history. The folders are the **moments** at which
 * any floor got a new measurement, and in each one every floor shows the measurement that was in
 * force then: its latest one started at or before that moment (a floor whose first measurement
 * came later shows that first one). A floor that never used dated measurements is as it is.
 *
 * Pure: it only builds, for each moment, the snapshot to export.
 */
object MeasurementExport {
    /**
     * [inForce]: the measurement each floor shows in this folder (floors that never used dated
     * measurements are not in it). [extras]: files to add beside the three usual ones, set by the caller.
     */
    data class Entry(
        val folder: String, val snapshot: ProjectExportSnapshot,
        val inForce: Map<String, MeasurementMeta> = emptyMap(), val extras: Map<String, ByteArray> = emptyMap()
    )

    /** The history of one floor: its index of measurements and how to read the data of one. */
    class FloorHistory(val index: MeasurementIndex, val load: (measurementId: String) -> MeasurementData)

    fun entries(
        live: ProjectExportSnapshot,
        histories: Map<String, FloorHistory>,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<Entry> {
        val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.ROOT).apply { this.timeZone = timeZone }
        // Moments with the same minute are one folder: two floors measured in the same minute are one version.
        val moments = histories.values.flatMap { h -> h.index.measurements.map { it.createdAt } }
            .groupBy { stamp.format(Date(it)) }
            .map { (label, times) -> label to times.max() }
            .sortedBy { it.second }
        return moments.map { (label, moment) ->
            val chosen = mutableMapOf<String, MeasurementMeta>()
            val snapshot = live.copy(floors = live.floors.map { floor ->
                val history = histories[floor.id] ?: return@map floor
                val sorted = history.index.measurements.sortedBy { it.createdAt }
                val inForce = (sorted.lastOrNull { it.createdAt <= moment } ?: sorted.first()).also { chosen[floor.id] = it }
                val data = history.load(inForce.id)
                floor.copy(survey = floor.survey.copy(
                    scanPoints = data.scanPoints,
                    continuousScanSessions = data.continuousScanSessions,
                    activeRuns = data.activeRuns,
                    plannedPoints = data.plannedPoints
                ))
            })
            Entry("${folderSafe(live.title)}-$label", snapshot, chosen)
        }
    }

    /** A project title is free text; a folder name inside a zip is not. */
    internal fun folderSafe(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifBlank { "nimWifi-project" }
}
