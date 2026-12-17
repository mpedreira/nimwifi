package com.mpedreira.nimwifi

import com.google.gson.Gson
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/*
 * Dated measurements of one floor plan (docs/home-mode.md, «Dated measurements»).
 *
 * A floor keeps ONE live set of data, as it always has (survey.json). A measurement is a dated
 * version of that set: the live one is the active measurement; the others are archived here, in
 * the project directory, in files of their own. Nothing about survey.json or the project manifest
 * changes, so projects written before this exist keep loading, and nothing here can corrupt them.
 *
 * Plain java.io + Gson: no Android types, tested on the JVM.
 *
 * Never lose a measurement. Switching archives the live data first, then records the switch as
 * *pending*, and only after the caller has saved the new live data is it *committed*. If the
 * process dies in between, [reconcile] tells which side of the switch survived by comparing the
 * live data with the fingerprint of what was archived.
 */

/** What a measurement holds: everything that is measured. Notes, scale and limits belong to the floor and are shared. */
@JsonModel
data class MeasurementData(
    val scanPoints: List<ScanPoint> = emptyList(),
    val continuousScanSessions: List<ContinuousScanSession> = emptyList(),
    val activeRuns: List<ActiveRun> = emptyList(),
    val plannedPoints: List<PlannedPoint> = emptyList()
)

/** A node of the mesh as it was when this measurement was taken; position in floor-plan pixels. */
@JsonModel
data class MeasurementNode(val id: String, val x: Float, val y: Float, val bssids: List<String> = emptyList())

@JsonModel
data class MeasurementMeta(
    val id: String,
    /** Empty: the screen shows a default name with the date. */
    val name: String = "",
    val createdAt: Long,
    /** Free note: what changed (*moved the node to the hall*). */
    val note: String = "",
    /** The layout it was taken with, so two dates can be explained, not only shown. */
    val nodes: List<MeasurementNode> = emptyList()
)

@JsonModel
data class PendingSwitch(val fromId: String, val toId: String, val fromFingerprint: String)

@JsonModel
data class MeasurementIndex(
    val version: Int = 1,
    val activeId: String,
    val measurements: List<MeasurementMeta>,
    val pending: PendingSwitch? = null
) {
    val active: MeasurementMeta get() = measurements.first { it.id == activeId }
}

class MeasurementStore(
    /** The project's directory (the one that holds manifest.json). */
    private val projectDirectory: File,
    private val gson: Gson = Gson(),
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "").take(12) }
) {
    /** Index of a floor; created on first use with the live data as its only, implicit measurement. */
    fun index(floorId: String, live: MeasurementData, firstCreatedAt: Long? = null): MeasurementIndex {
        val file = indexFile(floorId)
        if (!file.isFile) {
            val first = MeasurementMeta(id = newId(), createdAt = firstCreatedAt ?: earliest(live) ?: now())
            return MeasurementIndex(activeId = first.id, measurements = listOf(first)).also { write(file, it) }
        }
        return reconcile(floorId, live)
    }

    /** The index of a floor if it ever had dated measurements; null for a floor that never used them (nothing is created). */
    fun indexIfAny(floorId: String, live: MeasurementData): MeasurementIndex? =
        if (indexFile(floorId).isFile) reconcile(floorId, live) else null

    /**
     * Called when a floor is opened. If a switch was left pending (the process died after archiving
     * and before committing), decide by the live data which side survived and settle the index.
     */
    fun reconcile(floorId: String, live: MeasurementData): MeasurementIndex {
        val current = read(floorId)
        val pending = current.pending ?: return current
        val settled = if (fingerprint(live) == pending.fromFingerprint) {
            // The live data is still the one that was being left: the switch never took effect.
            current.copy(pending = null)
        } else {
            current.copy(activeId = pending.toId, pending = null)
        }
        write(indexFile(floorId), settled)
        return settled
    }

    /**
     * Starts a new measurement. The live data is archived under its own id; the returned data is
     * what the floor must now hold. With [copyPoints], every point of the previous measurement
     * comes back as a pending point at the same exact position and with the same id, which is what
     * makes the two dates comparable. The caller saves the returned data, then calls [commit].
     */
    fun startNew(
        floorId: String,
        live: MeasurementData,
        name: String = "",
        note: String = "",
        nodes: List<MeasurementNode> = emptyList(),
        copyPoints: Boolean = true
    ): Switch {
        val current = index(floorId, live)
        require(current.measurements.size < MAX_MEASUREMENTS) { "Too many measurements" }
        val meta = MeasurementMeta(id = newId(), name = name.trim().take(MAX_NAME), createdAt = now(), note = note.take(MAX_NOTE), nodes = nodes)
        val data = MeasurementData(plannedPoints = if (copyPoints) pendingCopyOf(live, meta.id) else emptyList())
        archive(floorId, current.activeId, live)
        write(dataFile(floorId, meta.id), data)
        val next = current.copy(
            measurements = current.measurements + meta,
            pending = PendingSwitch(current.activeId, meta.id, fingerprint(live))
        )
        write(indexFile(floorId), next)
        return Switch(next, data)
    }

    /** Makes another measurement the live one: archives the live data, returns the target's. */
    fun switchTo(floorId: String, live: MeasurementData, targetId: String): Switch {
        val current = index(floorId, live)
        requireMeasurement(current, targetId)
        require(targetId != current.activeId) { "That measurement is already the active one" }
        val data = readData(floorId, targetId)
        archive(floorId, current.activeId, live)
        val next = current.copy(pending = PendingSwitch(current.activeId, targetId, fingerprint(live)))
        write(indexFile(floorId), next)
        return Switch(next, data)
    }

    /** The caller has saved the new live data: the switch is final. */
    fun commit(floorId: String): MeasurementIndex {
        val current = read(floorId)
        val pending = current.pending ?: return current
        return current.copy(activeId = pending.toId, pending = null).also { write(indexFile(floorId), it) }
    }

    /** Data of any measurement; the active one is the [live] data, never a file (a file may be stale). */
    fun load(floorId: String, id: String, live: MeasurementData): MeasurementData {
        val current = index(floorId, live)
        requireMeasurement(current, id)
        return if (id == current.activeId) live else readData(floorId, id)
    }

    fun update(floorId: String, id: String, live: MeasurementData, name: String? = null, note: String? = null, nodes: List<MeasurementNode>? = null): MeasurementIndex {
        val current = index(floorId, live)
        requireMeasurement(current, id)
        val next = current.copy(measurements = current.measurements.map {
            if (it.id != id) it else it.copy(name = name?.trim()?.take(MAX_NAME) ?: it.name, note = note?.take(MAX_NOTE) ?: it.note, nodes = nodes ?: it.nodes)
        })
        write(indexFile(floorId), next)
        return next
    }

    /** Removes an archived measurement. The active one cannot be removed: it is the floor itself. */
    fun delete(floorId: String, id: String, live: MeasurementData): MeasurementIndex {
        val current = index(floorId, live)
        requireMeasurement(current, id)
        require(id != current.activeId) { "The active measurement cannot be deleted" }
        val next = current.copy(measurements = current.measurements.filter { it.id != id })
        write(indexFile(floorId), next)
        dataFile(floorId, id).delete()
        return next
    }

    /** The result of starting or switching: the new index (switch pending) and the data the floor must now hold. */
    data class Switch(val index: MeasurementIndex, val data: MeasurementData)

    // --- Internals ------------------------------------------------------------------------------

    private fun pendingCopyOf(live: MeasurementData, batch: String): List<PlannedPoint> {
        val labels = live.plannedPoints.associate { it.pointId to it.label }
        val seen = LinkedHashMap<String, PlannedPoint>()
        // Measured points first, in the order they were measured; positions are the point's own, exact.
        for (scan in live.scanPoints.sortedBy { it.timestamp }) {
            val id = scan.pointId ?: continue
            if (id !in seen) seen[id] = PlannedPoint(id, labels[id] ?: "P${seen.size + 1}", scan.x, scan.y, batch = "measurement-$batch")
        }
        // Points planned but never measured stay planned.
        for (p in live.plannedPoints) if (p.pointId !in seen) seen[p.pointId] = p.copy(batch = "measurement-$batch")
        return seen.values.toList()
    }

    private fun earliest(live: MeasurementData): Long? =
        (live.scanPoints.map { it.timestamp } + live.continuousScanSessions.map { it.startTime }).filter { it > 0 }.minOrNull()

    private fun archive(floorId: String, id: String, live: MeasurementData) = write(dataFile(floorId, id), live)

    internal fun fingerprint(data: MeasurementData): String =
        MessageDigest.getInstance("SHA-256").digest(gson.toJson(data).toByteArray()).joinToString("") { "%02x".format(it) }

    private fun requireMeasurement(index: MeasurementIndex, id: String) {
        require(index.measurements.any { it.id == id }) { "Unknown measurement" }
    }

    private fun read(floorId: String): MeasurementIndex =
        gson.readJson(indexFile(floorId), MeasurementIndex::class.java, MAX_INDEX_BYTES, "The measurement index is missing or too large").also {
            require(it.measurements.isNotEmpty() && it.measurements.any { m -> m.id == it.activeId }) { "The measurement index is inconsistent" }
        }

    private fun readData(floorId: String, id: String): MeasurementData =
        gson.readJson(dataFile(floorId, id), MeasurementData::class.java, MAX_DATA_BYTES, "A measurement file is missing or too large")

    private fun write(file: File, value: Any) {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, ".${file.name}.${newId()}.tmp")
        try {
            gson.writeJson(temporary, value)
            if (!temporary.renameTo(file)) {
                // Some file systems refuse to rename over an existing file: replace, never leave a gap.
                file.delete()
                require(temporary.renameTo(file)) { "Cannot write ${file.name}" }
            }
        } finally {
            temporary.delete()
        }
    }

    private fun floorDirectory(floorId: String): File {
        require(SAFE_ID.matches(floorId)) { "Invalid floor id" }
        return File(File(projectDirectory, DIRECTORY), floorId)
    }

    private fun indexFile(floorId: String) = File(floorDirectory(floorId), INDEX_FILE)

    private fun dataFile(floorId: String, id: String): File {
        require(SAFE_ID.matches(id)) { "Invalid measurement id" }
        return File(floorDirectory(floorId), "$id.json")
    }

    companion object {
        const val DIRECTORY = "measurements"
        const val INDEX_FILE = "index.json"
        const val MAX_MEASUREMENTS = 200
        private const val MAX_NAME = 80
        private const val MAX_NOTE = 2_000
        private const val MAX_INDEX_BYTES = 4L * 1024L * 1024L
        private const val MAX_DATA_BYTES = 128L * 1024L * 1024L
        private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
