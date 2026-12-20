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
 * `wiprober-home.json`: what only home mode knows, next to the ESX and `wiprober-performance.json` of the
 * same measurement, so an analysis tool can name the nodes, see the limits, tell the home points from the
 * free ones and compare the recommendation with what was measured. It is written only when a floor has
 * home data: a project that never used home mode exports exactly as before.
 *
 * Points and routes from every mode stay together in the ESX and the results JSON; this file adds, it
 * does not split them. Pure, tested on the JVM.
 */
object HomeExport {
    const val FORMAT = "wiprober-home"
    const val VERSION = 1
    const val FILE_NAME = "wiprober-home.json"

    /** One floor as it is exported: the session of home mode, if any, and the measurement in force. */
    /** [apHistory]: the floor's AP inventory over time; the nodes of a measurement are read from it (the copy saved with the measurement is only a fallback). */
    class FloorInput(val floor: FloorExportSnapshot, val session: HomeSession?, val measurement: MeasurementMeta?, val apHistory: ApHistory? = null)

    /** Null when no floor has home data (then there is no file). */
    fun build(esxFileName: String, generatedAt: Long, floors: List<FloorInput>, params: HomeParams = HomeParams()): JsonObject? {
        val rows = floors.mapNotNull { floorRow(it, params) }
        if (rows.isEmpty()) return null
        return JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("version", VERSION)
            addProperty("generatedAt", iso(generatedAt))
            addProperty("esxFile", esxFileName)
            add("floors", JsonArray().also { array -> rows.forEach(array::add) })
        }
    }

    fun toBytes(json: JsonObject): ByteArray = json.toString().toByteArray(StandardCharsets.UTF_8)

    /**
     * The nodes of a measurement: the APs of the floor's inventory (with their radios) in force when it was taken; failing that,
     * the layout saved with the measurement, else (the live floor) the nodes of the session.
     */
    private fun nodesOf(input: FloorInput): List<HomeNodeMark> {
        val survey = input.floor.survey
        val history = input.apHistory
        if (history != null && history.hasAps) {
            val (_, end) = ApHistoryOps.spanOf(
                input.measurement?.createdAt,
                survey.scanPoints.map { it.timestamp } + survey.continuousScanSessions.flatMap { listOf(it.startTime, it.endTime).filter { t -> t > 0 } }
            )
            val fromInventory = history.nodesAt(end).map { HomeNodeMark(it.id, it.x, it.y, it.bssids) }
            if (fromInventory.isNotEmpty()) return fromInventory
        }
        val saved = input.measurement?.nodes.orEmpty().map { HomeNodeMark(it.id, it.x, it.y, it.bssids) }
        return saved.takeIf { it.isNotEmpty() } ?: input.session?.nodes.orEmpty().filter { it.known }
    }

    private fun floorRow(input: FloorInput, params: HomeParams): JsonObject? {
        val session = input.session
        val nodes = nodesOf(input)
        if (session == null && nodes.isEmpty()) return null
        val floor = input.floor
        val survey = floor.survey
        val scale = survey.metersPerUnit
        val k = HomeBridge.scale(scale)
        return JsonObject().apply {
            addProperty("floorPlanId", floor.esxFloorPlanId)
            addProperty("floorName", floor.name)
            input.measurement?.let { m ->
                add("measurement", JsonObject().apply {
                    addProperty("id", m.id)
                    addProperty("name", m.name)
                    addProperty("startedAt", iso(m.createdAt))
                    addProperty("note", m.note)
                })
            }
            add("scale", JsonObject().apply {
                if (HomeBridge.approximate(scale)) add("metersPerUnit", null) else addProperty("metersPerUnit", scale)
                addProperty("assumed", HomeBridge.approximate(scale))
            })
            addProperty("network", session?.ssid.orEmpty())
            add("nodes", JsonArray().also { array ->
                nodes.forEach { n ->
                    array.add(JsonObject().apply {
                        addProperty("id", n.id)
                        addProperty("x", n.x.toDouble())
                        addProperty("y", n.y.toDouble())
                        addProperty("xM", round(n.x * k))
                        addProperty("yM", round(n.y * k))
                        add("bssids", JsonArray().also { b -> n.bssids.forEach { b.add(JsonPrimitive(it.lowercase())) } })
                    })
                }
            })
            add("limits", limits(session))
            add("points", JsonArray().also { array ->
                survey.scanPoints.filter { !it.importedFromEsx }.mapNotNull { p -> p.pointId?.let { id -> kind(id)?.let { id to it } } }
                    .distinct().forEach { (id, kind) -> array.add(JsonObject().apply { addProperty("pointId", id); addProperty("kind", kind) }) }
            })
            add("planning", planning(EffectiveHomeParams.used(params)))
            add("reconfiguration", session?.reconfig?.let(::reconfigJson) ?: com.google.gson.JsonNull.INSTANCE)
            // The earlier ones (carried out), oldest first: the process can be repeated with another AP and the history stays.
            add("reconfigurationHistory", JsonArray().also { a -> session?.reconfigHistory?.forEach { a.add(reconfigJson(it)) } })
            add("recommendation", recommendation(input, nodes, params))
        }
    }

    private fun kind(pointId: String): String? = when {
        HomeFlow.isNodePoint(pointId) -> "node"
        HomeFlow.isRing(pointId) -> "ring"
        else -> null
    }

    private fun limits(session: HomeSession?): com.google.gson.JsonElement {
        val outline = session?.outline ?: return com.google.gson.JsonNull.INSTANCE
        fun polygon(p: List<HomeSpot>) = JsonArray().also { a -> p.forEach { a.add(JsonObject().apply { addProperty("x", it.x.toDouble()); addProperty("y", it.y.toDouble()) }) } }
        return JsonObject().apply {
            add("outline", polygon(outline))
            add("holes", JsonArray().also { a -> session.holes.forEach { a.add(polygon(it)) } })
        }
    }

    /**
     * What the planner says from this measurement's readings and its layout: the same advice the app
     * gave (or would give), so it can be set against what happened next.
     */
    private fun planning(u: PlanningParams) = JsonObject().apply {
        addProperty("profile", u.profile)
        add("weights", JsonObject().also { w -> u.weights.forEach { (band, pct) -> w.addProperty(band, pct) } })
        addProperty("connection", u.connection)
        addProperty("backhaulBand", u.backhaulBand.ifEmpty { "auto" })
        addProperty("backhaulMinDbm", u.backhaulMinDbm)
        addProperty("coverageMinDbm", u.coverageMinDbm)
        add("bands", JsonArray().also { a -> u.bands.forEach { a.add(JsonPrimitive(it)) } })
    }

    /**
     * The last reconfiguration, as it was recommended and what came of it. Experimental, and always the saved one: it is
     * never calculated again with today's settings. `predictions` are what the estimate said at the points measured then.
     */
    private fun reconfigJson(r: SavedReconfig) = JsonObject().apply {
        addProperty("experimental", true)
        addProperty("source", "saved")
        addProperty("savedAt", iso(r.at))
        addProperty("status", r.status)
        addProperty("apId", r.apId)
        add("from", JsonObject().apply { addProperty("x", r.fromX.toDouble()); addProperty("y", r.fromY.toDouble()) })
        add("proposed", JsonObject().apply { addProperty("x", r.toX.toDouble()); addProperty("y", r.toY.toDouble()); addProperty("xM", round(r.toXM)); addProperty("yM", round(r.toYM)) })
        addProperty("confidence", r.confidence)
        addProperty("gainPoints", round(r.gainPoints))
        r.linkDbm?.let { addProperty("linkDbm", round(it)) }
        addProperty("backhaul", r.backhaul)
        add("params", planning(r.used))
        // Estimated coverage of the house (an area), per band, before and after the move: an estimate, not a measurement.
        add("estimated", JsonArray().also { a -> r.bands.forEach { b ->
            a.add(JsonObject().apply {
                addProperty("band", b.band); addProperty("weightPct", round(b.weightPct))
                addProperty("coveredBeforePct", round(b.coveredBeforePct)); addProperty("coveredAfterPct", round(b.coveredAfterPct))
            })
        } })
        add("possibleRegressions", JsonArray().also { a -> r.regressions.forEach { a.add(JsonPrimitive(it)) } })
        add("predictions", JsonArray().also { a -> r.predictions.forEach { p ->
            a.add(JsonObject().apply {
                addProperty("xM", round(p.x)); addProperty("yM", round(p.y)); addProperty("band", p.band)
                addProperty("beforeDbm", p.beforeDbm); addProperty("predictedAfterDbm", p.afterDbm)
            })
        } })
        r.baselineId?.let { addProperty("baselineMeasurementId", it) }
        r.movedAt?.let { addProperty("movedAt", iso(it)) }
        r.validation?.let { v ->
            add("validation", JsonObject().apply {
                addProperty("at", iso(v.at)); addProperty("conclusion", v.conclusion); addProperty("why", v.why)
                addProperty("decision", v.decision); addProperty("weightedGainPoints", round(v.weightedGainPoints))
                addProperty("comparablePoints", v.comparablePoints); addProperty("pairedByDistance", v.pairedByDistance)
                // Measured, on the physical points in common (a share of points, not of the area).
                add("measured", JsonArray().also { a -> v.bands.forEach { b ->
                    a.add(JsonObject().apply {
                        addProperty("band", b.band); addProperty("weightPct", round(b.weightPct)); addProperty("points", b.points)
                        addProperty("beforeCoveredPct", round(b.beforeCoveredPct)); addProperty("afterCoveredPct", round(b.afterCoveredPct))
                        b.meanDeltaDb?.let { addProperty("meanDeltaDb", round(it)) }
                    })
                } })
                add("forecastVsMeasured", JsonArray().also { a -> v.predicted.forEach { p ->
                    a.add(JsonObject().apply {
                        addProperty("band", p.band); addProperty("points", p.points); addProperty("meanErrorDb", round(p.meanErrorDb))
                        addProperty("predictedCoveredPct", round(p.predictedCoveredPct)); addProperty("measuredCoveredPct", round(p.realCoveredPct))
                    })
                } })
            })
        }
    }

    /** The recommendation as it was shown at the time, with the parameters it was made with (never recomputed). */
    private fun savedJson(r: SavedRecommendation) = JsonObject().apply {
        addProperty("source", "saved")
        addProperty("savedAt", iso(r.at))
        addProperty("state", r.state)
        if (r.x != null && r.y != null) add("best", JsonObject().apply {
            addProperty("x", r.x.toDouble()); addProperty("y", r.y.toDouble())
            r.xM?.let { addProperty("xM", round(it)) }; r.yM?.let { addProperty("yM", round(it)) }
        })
        r.linkDbm?.let { addProperty("linkDbm", round(it)) }
        addProperty("backhaul", r.backhaul)
        r.priorityBandMissing?.let { addProperty("priorityBandMissing", it) }
        add("params", planning(r.used))
        add("bands", JsonArray().also { a -> r.bands.forEach { b ->
            a.add(JsonObject().apply {
                addProperty("band", b.band)
                addProperty("coveredBeforePct", round(b.coveredBeforePct))
                addProperty("coveredAfterPct", round(b.coveredAfterPct))
                addProperty("rmseDb", round(b.rmseDb))
                addProperty("confidence", b.confidence)
                addProperty("weightPct", round(b.weightPct))
            })
        } })
        add("notHeard", JsonArray().also { a -> r.notHeard.forEach { a.add(JsonPrimitive(it)) } })
        add("notReady", JsonArray().also { a -> r.notReady.forEach { a.add(JsonPrimitive(it)) } })
        add("unsupported", JsonArray().also { a -> r.unsupported.forEach { a.add(JsonPrimitive(it)) } })
    }

    private fun recommendation(input: FloorInput, nodes: List<HomeNodeMark>, params: HomeParams): com.google.gson.JsonElement {
        val session = input.session ?: return com.google.gson.JsonNull.INSTANCE
        // What was recommended at the time wins over a new calculation with today's settings.
        session.savedRecommendation?.let { return savedJson(it) }
        val known = nodes.filter { it.known }
        if (session.ssid.isBlank() || known.isEmpty()) return com.google.gson.JsonNull.INSTANCE
        val survey = input.floor.survey
        val scale = survey.metersPerUnit
        val readings = HomeBridge.readings(survey.scanPoints.filterNot { it.pointId?.let(HomeFlow::isNodePoint) == true }, session.ssid, scale)
        val planner = HomeInput(HomeBridge.floor(survey.mapInfo, scale, session), HomeBridge.nodes(known, scale), readings, params, HomeBridge.blocked(session, scale))
        return when (val advice = HomePlanner.advise(planner)) {
            is NeedMoreReadings -> JsonObject().apply {
                addProperty("source", "recomputed")
                addProperty("state", "needMoreReadings")
                add("bands", JsonArray().also { a -> advice.bands.forEach { s ->
                    a.add(JsonObject().apply { addProperty("band", s.band); addProperty("readings", s.readings); addProperty("ready", s.ready) })
                } })
            }
            is HomeRecommendation -> JsonObject().apply {
                // Not saved when it was made: calculated now, from this measurement's readings, with the settings in force.
                addProperty("source", "recomputed")
                add("params", planning(advice.used))
                addProperty("backhaul", advice.backhaul.name.lowercase())
                advice.priorityBandMissing?.let { addProperty("priorityBandMissing", it) }
                addProperty("state", if (!advice.needed) "notNeeded" else if (advice.best == null) "noGain" else "recommended")
                advice.best?.let { best ->
                    val px = HomeBridge.toPixel(best, scale)
                    add("best", JsonObject().apply {
                        addProperty("x", px.x.toDouble()); addProperty("y", px.y.toDouble())
                        addProperty("xM", round(best.x)); addProperty("yM", round(best.y))
                    })
                }
                advice.linkDbm?.let { addProperty("linkDbm", round(it)) }
                addProperty("zoneCells", advice.zone.size)
                add("bands", JsonArray().also { a -> advice.bands.forEach { b ->
                    a.add(JsonObject().apply {
                        addProperty("band", b.band)
                        addProperty("coveredBeforePct", round(b.coveredBeforePct))
                        addProperty("coveredAfterPct", round(b.coveredAfterPct))
                        addProperty("rmseDb", round(b.rmseDb))
                        addProperty("confidence", b.confidence.name.lowercase())
                        addProperty("weightPct", round(b.weightPct))
                    })
                } })
                add("notHeard", JsonArray().also { a -> advice.notHeard.forEach { a.add(JsonPrimitive(it)) } })
                add("unsupported", JsonArray().also { a -> advice.unsupported.forEach { a.add(JsonPrimitive(it)) } })
                add("notReady", JsonArray().also { a -> advice.notReady.forEach { a.add(JsonPrimitive(it.band)) } })
            }
        }
    }

    private fun round(v: Double) = Math.round(v * 100.0) / 100.0

    private fun iso(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
}
