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

    class FloorInput(val floor: FloorExportSnapshot, val layout: ApLayout?)

    fun build(esxFileName: String, generatedAt: Long, floors: List<FloorInput>): JsonObject? {
        val rows = floors.filter { it.layout?.aps?.isNotEmpty() == true }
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

    private fun floorRow(input: FloorInput): JsonObject {
        val scale = input.floor.survey.metersPerUnit
        val k = HomeBridge.scale(scale)
        return JsonObject().apply {
            addProperty("floorPlanId", input.floor.esxFloorPlanId)
            addProperty("floorName", input.floor.name)
            add("scale", JsonObject().apply {
                if (HomeBridge.approximate(scale)) add("metersPerUnit", null) else addProperty("metersPerUnit", scale)
                addProperty("assumed", HomeBridge.approximate(scale))
            })
            add("aps", JsonArray().also { array ->
                input.layout!!.aps.forEach { ap ->
                    array.add(JsonObject().apply {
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
                    })
                }
            })
        }
    }

    private fun iso(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
}
