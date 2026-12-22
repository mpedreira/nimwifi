package com.mpedreira.nimwifi

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * `wiprober-ap-inventory.json`: every radio (BSSID) heard on each floor, with the manufacturer its OUI
 * (the first three bytes of the BSSID) was assigned to, and in which **captures** (dated measurements,
 * the folders of the export) it was heard. Where the user placed APs and gave them radios, each sighting
 * also names the AP it belongs to under the layout in force when that capture was taken.
 *
 * Because every capture lists what it heard, the file also says what changed: per floor, `changes` gives
 * for each capture the radios that appeared and the ones that are no longer heard since the previous one.
 * The same file goes in every capture's folder, so one folder read alone still tells the whole history.
 * Only scans made on this phone count (imported ones are not listed). Pure, tested on the JVM.
 */
object ApInventoryExport {
    const val FORMAT = "wiprober-ap-inventory"
    const val VERSION = 1
    const val FILE_NAME = "wiprober-ap-inventory.json"

    /** One capture: its folder name in the export, when it began (if known) and the floors as they were in it. */
    class Capture(val folder: String, val startedAt: Long?, val floors: List<FloorExportSnapshot>)

    private class Sighting(val capture: Capture, val entry: ApInventoryEntry, val apId: String?, val apName: String?)

    fun build(
        generatedAt: Long,
        captures: List<Capture>,
        histories: Map<String, ApHistory?>,
        directory: ApDirectory,
        registry: OuiRegistry
    ): JsonObject? {
        // floor id -> capture -> what was heard in it
        val floorIds = captures.flatMap { c -> c.floors.map { it.id } }.distinct()
        val floors = floorIds.mapNotNull { id -> floorRow(id, captures, histories[id], directory, registry) }
        if (floors.isEmpty()) return null
        return JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("version", VERSION)
            addProperty("generatedAt", iso(generatedAt))
            add("captures", JsonArray().also { a ->
                captures.forEach { c ->
                    a.add(JsonObject().apply {
                        addProperty("folder", c.folder)
                        if (c.startedAt != null) addProperty("startedAt", iso(c.startedAt)) else add("startedAt", null)
                    })
                }
            })
            add("floors", JsonArray().also { a -> floors.forEach(a::add) })
        }
    }

    fun toBytes(json: JsonObject): ByteArray = json.toString().toByteArray(StandardCharsets.UTF_8)

    private fun floorRow(
        floorId: String, captures: List<Capture>, history: ApHistory?, directory: ApDirectory, registry: OuiRegistry
    ): JsonObject? {
        val seenByCapture = linkedMapOf<Capture, List<Sighting>>()
        var floorName = floorId
        var planId = ""
        captures.forEach { capture ->
            val floor = capture.floors.firstOrNull { it.id == floorId } ?: return@forEach
            floorName = floor.name
            planId = floor.esxFloorPlanId
            val survey = floor.survey
            val (_, end) = ApHistoryOps.spanOf(
                capture.startedAt,
                survey.scanPoints.map { it.timestamp } +
                    survey.continuousScanSessions.flatMap { listOf(it.startTime, it.endTime).filter { t -> t > 0 } }
            )
            val layout = history?.let { (it.versionAt(end)?.layout ?: it.current) }
            seenByCapture[capture] = ApInventory.of(survey, directory, registry).map { entry ->
                val ap = layout?.aps?.firstOrNull { mark -> mark.bssids.any { Bssids.normalize(it) == entry.bssid } }
                Sighting(capture, entry, ap?.id, ap?.name)
            }
        }
        val all = seenByCapture.values.flatten()
        if (all.isEmpty()) return null
        val order = seenByCapture.keys.toList()

        val radios = all.groupBy { it.entry.bssid }.map { (bssid, sightings) ->
            val latest = sightings.last().entry
            JsonObject().apply {
                addProperty("bssid", bssid)
                addProperty("oui", bssid.replace(":", "").take(6).uppercase(Locale.ROOT))
                latest.identity.vendor?.let { addProperty("vendor", it) } ?: add("vendor", null)
                latest.identity.vendorSource?.let { addProperty("vendorSource", it) }
                latest.identity.model?.let { addProperty("model", it) }
                latest.identity.advertisedName?.let { addProperty("advertisedName", it) }
                addProperty("locallyAdministered", latest.identity.locallyAdministered)
                latest.userName?.let { addProperty("userName", it) }
                add("ssids", JsonArray().also { a -> sightings.flatMap { it.entry.ssids }.distinct().forEach { a.add(JsonPrimitive(it)) } })
                latest.frequency?.let { addProperty("frequencyMhz", it) }
                addProperty("firstSeenIn", sightings.first().capture.folder)
                addProperty("lastSeenIn", sightings.last().capture.folder)
                add("seenIn", JsonArray().also { a ->
                    sightings.forEach { s ->
                        a.add(JsonObject().apply {
                            addProperty("capture", s.capture.folder)
                            s.entry.bestRssi?.let { addProperty("bestRssi", it) }
                            s.apId?.let { addProperty("apId", it) }
                            s.apName?.let { addProperty("apName", it) }
                        })
                    }
                })
            }
        }.sortedBy { it["bssid"].asString }

        val changes = JsonArray()
        order.forEachIndexed { i, capture ->
            val now = seenByCapture.getValue(capture).map { it.entry.bssid }.toSet()
            val before = if (i == 0) null else seenByCapture.getValue(order[i - 1]).map { it.entry.bssid }.toSet()
            changes.add(JsonObject().apply {
                addProperty("capture", capture.folder)
                if (before == null) {
                    addProperty("first", true)
                    add("appeared", strings(now))
                    add("disappeared", JsonArray())
                } else {
                    addProperty("first", false)
                    add("appeared", strings(now - before))
                    add("disappeared", strings(before - now))
                }
            })
        }
        return JsonObject().apply {
            addProperty("floorPlanId", planId)
            addProperty("floorName", floorName)
            add("radios", JsonArray().also { a -> radios.forEach(a::add) })
            add("changes", changes)
        }
    }

    private fun strings(values: Set<String>) = JsonArray().also { a -> values.sorted().forEach { a.add(JsonPrimitive(it)) } }

    private fun iso(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
}
