package com.mpedreira.nimwifi

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What a project export holds when a floor has several dated measurements: one folder per
 * measurement inside the same zip, named `<project>-YYYYMMDDHHMM`, each with exactly what a
 * single export contains (the ESX, `wiprober-performance.json` and the report). An Ekahau project
 * cannot hold the same floor twice, so each date is its own project file; analysis tools read the
 * folders as the versions of one plan.
 *
 * Pure: it only builds, for each measurement, the snapshot to export. Measurements belong to one
 * floor (the open one); the other floors go out in their live state in every folder.
 */
object MeasurementExport {
    data class Entry(val folder: String, val measurementId: String, val snapshot: ProjectExportSnapshot)

    fun entries(
        live: ProjectExportSnapshot,
        floorId: String,
        index: MeasurementIndex,
        loadData: (String) -> MeasurementData,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<Entry> {
        val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.ROOT).apply { this.timeZone = timeZone }
        val used = mutableSetOf<String>()
        return index.measurements.sortedBy { it.createdAt }.map { m ->
            val data = loadData(m.id)
            val snapshot = live.copy(floors = live.floors.map { floor ->
                if (floor.id != floorId) floor
                else floor.copy(survey = floor.survey.copy(
                    scanPoints = data.scanPoints,
                    continuousScanSessions = data.continuousScanSessions,
                    activeRuns = data.activeRuns,
                    plannedPoints = data.plannedPoints
                ))
            })
            val base = "${folderSafe(live.title)}-${stamp.format(Date(m.createdAt))}"
            // Two measurements in the same minute must not share a folder.
            var name = base
            var n = 2
            while (!used.add(name)) name = "$base-${n++}"
            Entry(name, m.id, snapshot)
        }
    }

    /** A project title is free text; a folder name inside a zip is not. */
    internal fun folderSafe(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifBlank { "nimWifi-project" }
}
