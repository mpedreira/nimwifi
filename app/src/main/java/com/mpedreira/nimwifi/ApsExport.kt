package com.mpedreira.nimwifi

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.round

/**
 * `wiprober-aps.json`: the access points the user placed with *Place the APs*, next to the ESX of every
 * measurement (the APs belong to the floor, so each dated measurement carries the same ones). Names,
 * positions in pixels and metres, which one is the router, and the radios (BSSIDs) it is known by, so
 * an analysis tool can name what it hears and draw the APs on its maps. Written only when some floor has
 * APs placed: a project that never used the option exports exactly as before. Pure, tested on the JVM.
 */
object ApsExport {
    const val FORMAT = "wiprober-aps"
    const val VERSION = 1
    const val FILE_NAME = "wiprober-aps.json"

    /** [measurementStart]: when the measurement in force on this floor began (its layer's creation), if known. */
    class FloorInput(val floor: FloorExportSnapshot, val history: ApHistory?, val measurementStart: Long? = null)

    fun build(esxFileName: String, generatedAt: Long, floors: List<FloorInput>): JsonObject? {
        val rows = floors.filter { it.history?.hasAps == true }
        if (rows.isEmpty()) return null
        return JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("version", VERSION)
            addProperty("generatedAt", iso(generatedAt))
            addProperty("esxFile", esxFileName)
            add("floors", JsonArray().also { array -> rows.forEach { array.add(floorRow(it)) } })
        }
    }

    fun toBytes(json: JsonObject): ByteArray = json.toString().toByteArray(StandardCharsets.UTF_8)

    private fun apRow(ap: ApMark, k: Double) = JsonObject().apply {
        addProperty("id", ap.id)
        addProperty("name", ap.name)
        addProperty("router", ap.router)
        addProperty("fixed", ap.isFixed)
        ap.connection?.let { addProperty("connection", it) }
        addProperty("x", ap.x.toDouble())
        addProperty("y", ap.y.toDouble())
        addProperty("xM", round(ap.x * k * 100) / 100)
        addProperty("yM", round(ap.y * k * 100) / 100)
        add("bssids", JsonArray().also { b -> ap.bssids.forEach { b.add(JsonPrimitive(it.lowercase(Locale.ROOT))) } })
    }

    private fun floorRow(input: FloorInput): JsonObject {
        val survey = input.floor.survey
        val scale = survey.metersPerUnit
        val k = HomeBridge.scale(scale)
        val history = input.history!!
        // The measurement's own observations say when it was taken; the layout in force at its end is the one listed
        // under `aps`. If it crosses a change, no single layout describes it: it is flagged and every version is
        // listed so the reader can resolve each observation by its time.
        val (start, end) = ApHistoryOps.spanOf(
            input.measurementStart,
            survey.scanPoints.map { it.timestamp } + survey.continuousScanSessions.flatMap { listOf(it.startTime, it.endTime).filter { t -> t > 0 } }
        )
        val inForce = history.versionAt(end)
        return JsonObject().apply {
            inForce?.let { addProperty("layoutVersionId", it.id) }
            addProperty("layoutSpansChange", history.spansChange(start, end))
            add("versions", JsonArray().also { array ->
                history.versions.forEach { v ->
                    array.add(JsonObject().apply {
                        addProperty("id", v.id)
                        // Null: valid from the beginning (no date is invented for a layout whose past is unknown).
                        if (v.effectiveAt != null) addProperty("effectiveAt", iso(v.effectiveAt)) else add("effectiveAt", null)
                        addProperty("assumed", v.assumed)
                        if (v.note.isNotBlank()) addProperty("note", v.note)
                        add("aps", JsonArray().also { a -> v.layout.aps.forEach { a.add(apRow(it, k)) } })
                    })
                }
            })
            addProperty("floorPlanId", input.floor.esxFloorPlanId)
            addProperty("floorName", input.floor.name)
            add("scale", JsonObject().apply {
                if (HomeBridge.approximate(scale)) add("metersPerUnit", null) else addProperty("metersPerUnit", scale)
                addProperty("assumed", HomeBridge.approximate(scale))
            })
            add("aps", JsonArray().also { array -> (inForce?.layout ?: history.current).aps.forEach { array.add(apRow(it, k)) } })
        }
    }

    private fun iso(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
}
