package com.mpedreira.nimwifi

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Home mode planner (docs/home-mode.md): where to measure and where to put the next mesh node.
 *
 * Plain Kotlin, no Android types, everything in METRES (the screen converts plan pixels with the
 * floor's scale). It learns from the readings: one log-distance model per band, fitted on the
 * readings of the nodes already in place, plus the residuals interpolated over the floor so a wall
 * that clearly costs signal in one direction is not averaged away. It is an estimate, not a
 * simulation of the house, and says how sure it is.
 */

data class HomePoint(val x: Double, val y: Double)

/**
 * The floor in metres. [outline] is the house's outline (a polygon); without it the whole
 * rectangle counts as house, which dilutes every percentage with rooms that do not exist.
 * [holes] are parts inside the outline that are not usable or not yours (a light well, a
 * staircase and lift): nothing is measured, counted or recommended inside them.
 */
data class HomeFloor(
    val widthM: Double,
    val heightM: Double,
    val outline: List<HomePoint>? = null,
    val holes: List<List<HomePoint>> = emptyList()
) {
    fun contains(x: Double, y: Double): Boolean {
        if (x < 0.0 || y < 0.0 || x > widthM || y > heightM) return false
        val polygon = outline?.takeIf { it.size >= 3 }
        if (polygon != null && !inside(polygon, x, y)) return false
        return holes.none { it.size >= 3 && inside(it, x, y) }
    }

    private fun inside(polygon: List<HomePoint>, x: Double, y: Double): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }
}

/** A node already in place. [bssids] are the radios the user confirmed as this node's. */
data class HomeNode(val id: String, val x: Double, val y: Double, val bssids: Set<String>)

data class HomeSignal(val bssid: String, val band: String, val rssi: Int)

/** One valid scan at a position: every radio heard there. */
data class HomeReading(val x: Double, val y: Double, val signals: List<HomeSignal>)

data class HomeParams(
    /** Bands planned together; a band nobody hears is left out, never guessed. */
    val bands: List<String> = WifiBands.ORDER,
    /** A cell is covered when its best signal is at least this (the global primary threshold). */
    val coverageMinDbm: Int = SignalProfile.DEFAULT.primaryDbm,
    /** A wireless node needs at least this from the nearest existing node, in some planned band. */
    val backhaulMinDbm: Int = -62,
    /**
     * Band the backhaul is checked on. Null = automatic: 5 and 6 GHz (2.4 GHz is a backhaul band only when it is
     * chosen here). A chosen band without readings is never replaced by another one.
     */
    val backhaulBand: String? = null,
    val cellM: Double = 1.0,
    val maxCells: Int = 4_000,
    val minReadings: Int = 8,
    val minDistanceBands: Int = 3,
    val minSectors: Int = 4,
    /** Readings asked for the first node; fewer once more nodes already constrain the model. */
    val targetReadings: Int = 10,
    val suggestSpacingM: Double = 2.0,
    val nearMeasuredM: Double = 1.5,
    val edgeMarginM: Double = 0.5,
    /** Path-loss exponent used while the readings cannot tell (all at the same distance). */
    val defaultExponent: Double = 3.0,
    /** A drop this big between two close readings marks a wall: the next reading goes behind it. */
    val wallDropDb: Double = 8.0,
    val residualRadiusM: Double = 3.0,
    /** The zone is every valid position scoring at least this fraction of the best. */
    val zoneFraction: Double = 0.9,
    val goodRmseDb: Double = 5.0,
    val mediumRmseDb: Double = 8.0,
    val outlierSigmas: Double = 2.5,
    /** The new node is wired: no backhaul constraint, only coverage decides. */
    val newNodeWired: Boolean = false,
    /**
     * Without an outline, the house is taken to be what has been measured: cells near a reading or
     * a node. Percentages and recommendations count only that area. A fixed radius here overrides
     * the adaptive one, which follows how far apart the readings are (a walk is dense, spot
     * readings are metres apart): [areaSpacingFactor] times their median nearest-neighbour
     * distance, kept between [areaMinM] and [areaMaxM].
     */
    val areaRadiusM: Double? = null,
    val areaSpacingFactor: Double = 0.8,
    val areaMinM: Double = 1.5,
    val areaMaxM: Double = 3.5,
    /** Without an outline, readings are suggested only this near to what is already measured, so the walk grows outward. */
    val maxStepM: Double = 10.0,
    /** How the extra nodes reach the network (see [ConnectionMode]); [newNodeWired] follows it. */
    val connection: ConnectionMode = ConnectionMode.DEFAULT,
    /** Id of the optimization profile in force and its raw weights per band (percent); empty = every band counts the same. */
    val profileId: String = "",
    val bandWeights: Map<String, Int> = emptyMap(),
    /** In Mixed, the user said how the new AP will connect: then it is planned as that, not as the stricter wireless case. */
    val connectionChosen: Boolean = false,
    /** Bands this phone cannot scan (e.g. 6 GHz): told apart from a band that was simply not detected. */
    val unsupportedBands: Set<String> = emptySet()
)

data class HomeInput(
    val floor: HomeFloor,
    val nodes: List<HomeNode>,
    val readings: List<HomeReading>,
    val params: HomeParams = HomeParams(),
    /** Spots the user dropped («can't measure here»): never suggested again, nor anything next to them. */
    val blocked: List<HomePoint> = emptyList()
)

enum class ReadingReason { DISTANCE, DIRECTION, BEHIND_WALL, SPREAD }

/** A position to measure next, in the order to walk it. */
data class SuggestedReading(val x: Double, val y: Double, val reason: ReadingReason)

/**
 * What the gates ask of a band: the configured minimums, capped by what the house allows (a small
 * flat has no point 12 m from the router, and fits fewer readings two metres apart).
 */
data class GateNeeds(val readings: Int, val distanceBands: Int, val sectors: Int)

/** What a band still needs before it can be used. */
data class BandStatus(
    val band: String,
    val readings: Int,
    val distanceBands: Int,
    val sectors: Int,
    val needs: GateNeeds
) {
    val ready: Boolean
        get() = readings >= needs.readings && distanceBands >= needs.distanceBands && sectors >= needs.sectors
}

enum class Confidence { GOOD, MEDIUM, LOW }

data class BandAdvice(
    val band: String,
    /** Share of the house covered now and with the new node at [HomeRecommendation.best], 0..100. */
    val coveredBeforePct: Double,
    val coveredAfterPct: Double,
    /** Leave-one-out error of the model, dB: how far its predictions were from readings it had not seen. */
    val rmseDb: Double,
    val confidence: Confidence,
    /** Indexes (in [HomeInput.readings]) of readings far from what the model expects. */
    val probableOutliers: List<Int>,
    /** Share of this band in the choice (0..100), normalised over the bands that could be used. */
    val weightPct: Double = 0.0
)

sealed interface HomeAdvice

/** Not enough to say anything yet: what is missing per band, and where to measure. */
data class NeedMoreReadings(val bands: List<BandStatus>, val suggestions: List<SuggestedReading>) : HomeAdvice

data class HomeRecommendation(
    /** Best position, or null when no valid position covers anything more (see [needed]). */
    val best: HomePoint?,
    /** Every valid position within the zone fraction of the best: draw it as a zone, not a pin. */
    val zone: List<HomePoint>,
    /** What the model predicts the new node hears from the nodes in place at [best], dBm; null if none. */
    val linkDbm: Double? = null,
    /** Side of one cell of the zone, metres: it grows on a big house so the grid stays small. */
    val cellM: Double = 1.0,
    /** False when every planned band already covers the house: no extra node is needed. */
    val needed: Boolean,
    val bands: List<BandAdvice>,
    /** Planned bands that were heard but are not ready yet: left out, with what they lack. */
    val notReady: List<BandStatus>,
    /** Planned bands nobody heard (no radio on the AP, or a phone that cannot scan them). */
    val notHeard: List<String>,
    /** What the estimate of the link of the new AP means (never a measurement of the real link). */
    val backhaul: BackhaulNote = BackhaulNote.ESTIMATED,
    /** The parameters this was made with (profile, weights, connection, backhaul, thresholds, bands). */
    val used: PlanningParams = PlanningParams(),
    /** The band that weighs most in the profile, when it could not be used: the recommendation is less sure. */
    val priorityBandMissing: String? = null,
    /** Planned bands this phone cannot scan: left out, and said apart from the ones that were simply not detected. */
    val unsupported: List<String> = emptyList()
) : HomeAdvice

object HomePlanner {
    private val DISTANCE_EDGES = doubleArrayOf(3.0, 6.0, 12.0)
    private const val SECTORS = 8
    private const val BEHIND_CONE_RAD = 0.61 // about 35 degrees either side
    private const val MIN_SPREAD_DISTANCES = 2
    private const val MIN_SPREAD_SECTORS = 3

    // --- Public ---------------------------------------------------------------------------------

    /** The state of every planned band that somebody hears. */
    fun status(input: HomeInput): List<BandStatus> =
        heardBands(input).map { band -> bandStatus(input, band) }

    /** Where to measure next; empty once the readings are enough and spread. */
    fun suggestReadings(input: HomeInput, count: Int? = null): List<SuggestedReading> {
        val p = input.params
        val statuses = status(input)
        val unready = statuses.isEmpty() || statuses.any { !it.ready }
        val wanted = count ?: max(p.targetReadings - input.readings.size, if (unready) 3 else 0)
        if (wanted <= 0 || input.nodes.isEmpty()) return emptyList()
        val cells = suggestionCells(input)
        val occupied = input.readings.map { HomePoint(it.x, it.y) }.toMutableList()
        val coveredDistance = input.readings.mapTo(mutableSetOf()) { distanceBand(nearest(input.nodes, it.x, it.y).second) }
        val coveredSector = input.readings.mapTo(mutableSetOf()) { sector(input.nodes, it.x, it.y) }
        val wallSpots = wallSpots(input).toMutableList()
        val picked = mutableListOf<SuggestedReading>()
        repeat(wanted) {
            val free = { c: HomePoint ->
                occupied.all { hypot(it.x - c.x, it.y - c.y) >= p.nearMeasuredM } &&
                    input.blocked.all { hypot(it.x - c.x, it.y - c.y) >= p.nearMeasuredM } &&
                    picked.all { hypot(it.x - c.x, it.y - c.y) >= p.suggestSpacingM } &&
                    input.nodes.all { hypot(it.x - c.x, it.y - c.y) >= 1.0 }
            }
            val wall = wallSpots.firstOrNull { input.floor.contains(it.x, it.y) && free(it) }
            val choice: SuggestedReading? = if (wall != null) {
                wallSpots.remove(wall)
                SuggestedReading(wall.x, wall.y, ReadingReason.BEHIND_WALL)
            } else {
                cells.filter(free).maxWithOrNull(compareBy<HomePoint>({ score(input, it, coveredDistance, coveredSector, occupied + picked.map { s -> HomePoint(s.x, s.y) }) }, { -it.y }, { -it.x }))
                    ?.let { c ->
                        val d = distanceBand(nearest(input.nodes, c.x, c.y).second)
                        val s = sector(input.nodes, c.x, c.y)
                        val reason = when {
                            d !in coveredDistance -> ReadingReason.DISTANCE
                            s !in coveredSector -> ReadingReason.DIRECTION
                            else -> ReadingReason.SPREAD
                        }
                        SuggestedReading(c.x, c.y, reason)
                    }
            }
            if (choice != null) {
                picked += choice
                coveredDistance += distanceBand(nearest(input.nodes, choice.x, choice.y).second)
                coveredSector += sector(input.nodes, choice.x, choice.y)
            }
        }
        return walkOrder(picked, input.readings.lastOrNull()?.let { HomePoint(it.x, it.y) } ?: HomePoint(input.nodes.first().x, input.nodes.first().y))
    }

    /** The advice: a recommendation when the data allows it, else what to measure. */
    fun advise(input: HomeInput): HomeAdvice {
        val p = input.params
        val statuses = status(input)
        val ready = statuses.filter { it.ready }
        if (input.nodes.isEmpty() || ready.isEmpty()) return NeedMoreReadings(statuses, suggestReadings(input))

        val models = ready.associate { it.band to fitBand(input.nodes, input.readings, it.band, p.defaultExponent, p.residualRadiusM) }
            .filterValues { it != null }.mapValues { it.value!! }
        if (models.isEmpty()) return NeedMoreReadings(statuses, suggestReadings(input))

        val cells = coverageCells(input)
        if (cells.isEmpty()) return NeedMoreReadings(statuses, suggestReadings(input))
        val before = models.mapValues { (_, m) -> cells.map { m.predictExisting(it.x, it.y) } }
        val below = before.mapValues { (_, v) -> v.map { it < p.coverageMinDbm } }
        val belowCount = below.mapValues { (_, v) -> v.count { it } }
        val loo = models.mapValues { (band, _) -> leaveOneOut(input.nodes, input.readings, band, p) }
        val notReady = statuses.filter { !it.ready }
        // Not detected is not the same as not supported: a phone that cannot scan a band is told so, apart.
        val notHeard = p.bands.filter { band -> statuses.none { it.band == band } && band !in p.unsupportedBands }
        val unsupported = p.bands.filter { it in p.unsupportedBands }
        // What each band weighs in the choice, over the bands that could be used (a missing band leaves its share to the others).
        val weights = BandWeights.normalized(p.bandWeights, models.keys)
        val used = EffectiveHomeParams.used(p)
        // The band the profile cares most about, if it could not be used: the result is less sure.
        val priorityMissing = p.bandWeights.filterKeys { it in p.bands && it !in models }.maxByOrNull { it.value }
            ?.takeIf { it.value > 0 && it.value >= (p.bandWeights.filterKeys { b -> b in models }.values.maxOrNull() ?: 0) }?.key
        val note = when (p.connection) {
            ConnectionMode.WIRED -> BackhaulNote.WIRED_NEEDS_ETHERNET
            ConnectionMode.UNKNOWN -> BackhaulNote.UNKNOWN_NOT_CONFIRMED
            ConnectionMode.MIXED -> if (!p.connectionChosen) BackhaulNote.MIXED_ASSUMED_WIRELESS else if (p.newNodeWired) BackhaulNote.WIRED_NEEDS_ETHERNET else BackhaulNote.ESTIMATED
            ConnectionMode.WIRELESS_MESH -> BackhaulNote.ESTIMATED
        }

        fun adviceAt(best: HomePoint?): List<BandAdvice> = models.map { (band, model) ->
            val v = before.getValue(band)
            val covered = v.count { it >= p.coverageMinDbm }
            val after = if (best == null) covered else {
                val extra = model.newNodeSignals(best, cells)
                v.indices.count { max(v[it], extra[it]) >= p.coverageMinDbm }
            }
            val (rmse, outliers) = loo.getValue(band)
            BandAdvice(
                band = band,
                coveredBeforePct = 100.0 * covered / cells.size, coveredAfterPct = 100.0 * after / cells.size,
                rmseDb = rmse,
                confidence = when { rmse <= p.goodRmseDb -> Confidence.GOOD; rmse <= p.mediumRmseDb -> Confidence.MEDIUM; else -> Confidence.LOW },
                probableOutliers = outliers,
                weightPct = 100.0 * (weights[band] ?: 0.0)
            )
        }

        fun result(best: HomePoint?, zone: List<HomePoint>, link: Double?, needed: Boolean, backhaul: BackhaulNote = note) = HomeRecommendation(
            best, zone, linkDbm = link, cellM = effectiveCell(input.floor, p), needed = needed, bands = adviceAt(best),
            notReady = notReady, notHeard = notHeard, backhaul = backhaul, used = used, priorityBandMissing = priorityMissing, unsupported = unsupported
        )

        if (belowCount.values.all { it == 0 }) return result(null, emptyList(), null, needed = false)

        // A wireless node must hear a node in place well enough, on the band chosen for the backhaul: that one
        // only, never another instead (automatic = 5 and 6 GHz; 2.4 GHz is a backhaul band only when chosen).
        // A wired node has no such constraint.
        val needsBackhaul = !p.newNodeWired
        val backhaulBands = when {
            !needsBackhaul -> emptyList()
            p.backhaulBand != null -> listOf(p.backhaulBand).filter { it in models }
            else -> models.keys.filter { it != WifiBands.B24 }
        }
        if (needsBackhaul && backhaulBands.isEmpty()) return result(null, emptyList(), null, needed = true, backhaul = BackhaulNote.BAND_WITHOUT_DATA)
        val scored = cells.mapNotNull { c ->
            if (input.nodes.any { hypot(it.x - c.x, it.y - c.y) < p.nearMeasuredM }) return@mapNotNull null
            val backhaul = if (needsBackhaul) backhaulBands.maxOf { models.getValue(it).predictExisting(c.x, c.y) } else Double.NaN
            if (needsBackhaul && backhaul < p.backhaulMinDbm) return@mapNotNull null
            var total = 0.0
            for ((band, model) in models) {
                val needed = belowCount.getValue(band)
                if (needed == 0) continue
                val extra = model.newNodeSignals(c, cells)
                val weak = below.getValue(band)
                var gained = 0
                for (i in cells.indices) if (weak[i] && extra[i] >= p.coverageMinDbm) gained++
                // Each band's gain is a share of what it lacked (a normalised coverage), weighed by the profile.
                total += weights.getValue(band) * gained.toDouble() / needed
            }
            Triple(c, total, if (needsBackhaul) backhaul else 0.0)
        }
        val bestTotal = scored.maxOfOrNull { it.second } ?: 0.0
        if (bestTotal <= 0.0) return result(null, emptyList(), null, needed = true)
        val top = scored.filter { it.second >= bestTotal - 1e-9 }
            .maxWithOrNull(compareBy<Triple<HomePoint, Double, Double>>({ it.third }, { -it.first.y }, { -it.first.x }))!!.first
        val zone = scored.filter { it.second >= bestTotal * p.zoneFraction }.map { it.first }
        val link = if (needsBackhaul) backhaulBands.maxOf { models.getValue(it).predictExisting(top.x, top.y) } else null
        return result(top, zone, link, needed = true)
    }

    // --- Model ----------------------------------------------------------------------------------

    internal class Residual(val x: Double, val y: Double, val value: Double)

    internal class BandModel(
        val exponent: Double,
        val p0: Map<String, Double>,
        val nodes: Map<String, HomeNode>,
        val residuals: List<Residual>,
        val radiusM: Double
    ) {
        fun loss(d: Double) = 10.0 * exponent * log10(max(d, 1.0))

        fun predictExisting(x: Double, y: Double): Double = base(x, y) + residual(x, y)

        fun base(x: Double, y: Double): Double =
            p0.maxOf { (id, power) -> val n = nodes.getValue(id); power - loss(hypot(n.x - x, n.y - y)) }

        fun residual(x: Double, y: Double): Double {
            var weights = 0.0
            var sum = 0.0
            for (r in residuals) {
                val d = hypot(r.x - x, r.y - y)
                if (d > radiusM) continue
                val w = 1.0 / (d * d + 0.25)
                weights += w
                sum += w * r.value
            }
            // Shrinks to 0 away from every reading: nothing is invented where nothing was measured.
            return sum / (weights + 1.0 / (radiusM * radiusM + 0.25))
        }

        /** What a new node at [at] would give each cell: same hardware as the ones in place, no walls known. */
        fun newNodeSignals(at: HomePoint, cells: List<HomePoint>): DoubleArray {
            val power = p0.values.average()
            return DoubleArray(cells.size) { power - loss(hypot(at.x - cells[it].x, at.y - cells[it].y)) }
        }
    }

    internal fun strongestFrom(node: HomeNode, reading: HomeReading, band: String): Int? =
        reading.signals.filter { it.band == band && it.bssid in node.bssids }.maxOfOrNull { it.rssi }

    /** Fit of one band: a pooled exponent, a transmit level per node, and the residuals of the best signal. */
    internal fun fitBand(nodes: List<HomeNode>, readings: List<HomeReading>, band: String, defaultExponent: Double, radiusM: Double): BandModel? {
        val perNode = nodes.associate { node ->
            node.id to readings.mapNotNull { r ->
                strongestFrom(node, r, band)?.let { rssi -> -10.0 * log10(max(hypot(node.x - r.x, node.y - r.y), 1.0)) to rssi.toDouble() }
            }
        }.filterValues { it.isNotEmpty() }
        if (perNode.isEmpty()) return null
        var sxx = 0.0
        var sxy = 0.0
        for (obs in perNode.values) {
            val mx = obs.map { it.first }.average()
            val my = obs.map { it.second }.average()
            for ((x, y) in obs) { sxx += (x - mx) * (x - mx); sxy += (x - mx) * (y - my) }
        }
        val exponent = (if (sxx < 1e-6) defaultExponent else sxy / sxx).coerceIn(1.5, 6.0)
        val p0 = perNode.mapValues { (_, obs) -> obs.map { it.second }.average() - exponent * obs.map { it.first }.average() }
        val byId = nodes.filter { it.id in p0 }.associateBy { it.id }
        val bare = BandModel(exponent, p0, byId, emptyList(), radiusM)
        val residuals = readings.mapNotNull { r ->
            val observed = byId.values.mapNotNull { strongestFrom(it, r, band) }.maxOrNull() ?: return@mapNotNull null
            Residual(r.x, r.y, observed - bare.predictExisting(r.x, r.y))
        }
        return BandModel(exponent, p0, byId, residuals, radiusM)
    }

    /** RMSE of predicting each reading from a model that has not seen it, and the readings far off. */
    internal fun leaveOneOut(nodes: List<HomeNode>, readings: List<HomeReading>, band: String, defaults: HomeParams): Pair<Double, List<Int>> {
        val errors = mutableMapOf<Int, Double>()
        for (i in readings.indices) {
            val observed = nodes.mapNotNull { strongestFrom(it, readings[i], band) }.maxOrNull() ?: continue
            val model = fitBand(nodes, readings.filterIndexed { j, _ -> j != i }, band, defaults.defaultExponent, defaults.residualRadiusM) ?: continue
            errors[i] = observed - model.predictExisting(readings[i].x, readings[i].y)
        }
        if (errors.size < 3) return Double.POSITIVE_INFINITY to emptyList()
        val rmse = sqrt(errors.values.sumOf { it * it } / errors.size)
        val outliers = errors.filterValues { abs(it) > defaults.outlierSigmas * rmse }.keys.sorted()
        return rmse to outliers
    }

    // --- Where to measure -----------------------------------------------------------------------

    private fun heardBands(input: HomeInput): List<String> =
        input.params.bands.filter { band ->
            input.readings.any { r -> input.nodes.any { strongestFrom(it, r, band) != null } }
        }

    /** The minimums of the gates, capped to what this floor and these nodes make possible. */
    private fun gateNeeds(input: HomeInput): GateNeeds {
        val p = input.params
        if (input.nodes.isEmpty()) return GateNeeds(p.minReadings, p.minDistanceBands, p.minSectors)
        val cells = grid(input.floor, p, margin = p.edgeMarginM)
        val kept = mutableListOf<HomePoint>()
        for (c in cells) if (kept.all { hypot(it.x - c.x, it.y - c.y) >= p.suggestSpacingM }) kept += c
        val reachableDistances = max(1, min(p.minDistanceBands, cells.mapTo(mutableSetOf()) { distanceBand(nearest(input.nodes, it.x, it.y).second) }.size))
        val reachableSectors = max(1, min(p.minSectors, cells.mapTo(mutableSetOf()) { sector(input.nodes, it.x, it.y) }.size))
        // Without the house's outline the plan is not the house (it usually holds margins, other floors, the
        // street): asking for readings "in every direction and distance" of the whole image never ends, as the
        // spots asked for fall outside the walls. Then the spread asked for is a reasonable minimum; how well the
        // readings are spread is told by the model's error, not by an endless gate.
        val noOutline = input.floor.outline == null
        return GateNeeds(
            readings = min(p.minReadings, max(3, kept.size)),
            distanceBands = if (noOutline) min(reachableDistances, MIN_SPREAD_DISTANCES) else reachableDistances,
            sectors = if (noOutline) min(reachableSectors, MIN_SPREAD_SECTORS) else reachableSectors
        )
    }

    private fun bandStatus(input: HomeInput, band: String): BandStatus {
        val used = input.readings.filter { r -> input.nodes.any { strongestFrom(it, r, band) != null } }
        return BandStatus(
            band = band, readings = used.size,
            distanceBands = used.mapTo(mutableSetOf()) { distanceBand(nearest(input.nodes, it.x, it.y).second) }.size,
            sectors = used.mapTo(mutableSetOf()) { sector(input.nodes, it.x, it.y) }.size,
            needs = gateNeeds(input)
        )
    }

    internal fun nearest(nodes: List<HomeNode>, x: Double, y: Double): Pair<HomeNode, Double> =
        nodes.map { it to hypot(it.x - x, it.y - y) }.minBy { it.second }

    private fun distanceBand(d: Double): Int = DISTANCE_EDGES.count { d >= it }

    private fun sector(nodes: List<HomeNode>, x: Double, y: Double): Int {
        val node = nearest(nodes, x, y).first
        val angle = atan2(y - node.y, x - node.x) + PI
        return min(SECTORS - 1, floor(angle / (2 * PI) * SECTORS).toInt())
    }

    /**
     * The part of the plan the planner takes to be the house: the outline if one was drawn, else
     * what has been measured. It is what percentages and recommendations count, so the screen
     * shows it: when it is wrong, the user draws the outline.
     */
    fun assumedArea(input: HomeInput): List<HomePoint> = coverageCells(input)

    /**
     * The house, for coverage and for where a node may go. With an outline, the outline. Without
     * one (the usual case: drawing it is optional), what has been measured: near a reading or a node.
     */
    internal fun coverageCells(input: HomeInput): List<HomePoint> {
        val all = grid(input.floor, input.params, margin = 0.0)
        if (input.floor.outline != null) return all
        val anchors = input.readings.map { HomePoint(it.x, it.y) } + input.nodes.map { HomePoint(it.x, it.y) }
        val radius = areaRadius(input.params, anchors)
        return all.filter { c -> anchors.any { hypot(it.x - c.x, it.y - c.y) <= radius } }
    }

    /** Radius of the guessed house around each reading: wide enough to join readings that are spots metres apart. */
    internal fun areaRadius(p: HomeParams, anchors: List<HomePoint>): Double {
        p.areaRadiusM?.let { return it }
        if (anchors.size < 2) return p.areaMaxM
        val nearest = anchors.map { a -> anchors.filter { it !== a }.minOf { hypot(it.x - a.x, it.y - a.y) } }.sorted()
        val median = (nearest[(nearest.size - 1) / 2] + nearest[nearest.size / 2]) / 2.0
        return (p.areaSpacingFactor * median).coerceIn(p.areaMinM, p.areaMaxM)
    }

    /** Where a reading may be asked for: the whole outline, or without one, close to what is already measured. */
    private fun suggestionCells(input: HomeInput): List<HomePoint> {
        val all = grid(input.floor, input.params, margin = input.params.edgeMarginM)
        val cells = if (input.floor.outline != null) all else {
            val anchors = input.readings.map { HomePoint(it.x, it.y) } + input.nodes.map { HomePoint(it.x, it.y) }
            if (anchors.isEmpty()) all else all.filter { c -> anchors.any { hypot(it.x - c.x, it.y - c.y) <= input.params.maxStepM } }
        }
        return if (input.floor.outline != null) cells else cells.filterNot { behindDropped(input, it) }
    }

    /**
     * «Can't measure here» usually means the spot is outside the house or shut off. Without an outline the app
     * cannot know it, so what lies further out in the same direction (seen from the nearest node) is not asked
     * for either: otherwise the walk across a big plan keeps proposing the next spot beyond the same wall.
     */
    private fun behindDropped(input: HomeInput, c: HomePoint): Boolean {
        if (input.blocked.isEmpty() || input.nodes.isEmpty()) return false
        val (node, dc) = nearest(input.nodes, c.x, c.y)
        val angleC = atan2(c.y - node.y, c.x - node.x)
        return input.blocked.any { b ->
            val (bn, db) = nearest(input.nodes, b.x, b.y)
            if (bn !== node || dc < db) return@any false
            val diff = abs(atan2(sin(atan2(b.y - node.y, b.x - node.x) - angleC), cos(atan2(b.y - node.y, b.x - node.x) - angleC)))
            diff <= BEHIND_CONE_RAD
        }
    }

    /** The cell side actually used: [HomeParams.cellM], made larger on a big floor so the grid stays small. */
    internal fun effectiveCell(floor: HomeFloor, p: HomeParams): Double {
        var cell = p.cellM
        while ((ceil(floor.widthM / cell) * ceil(floor.heightM / cell)) > p.maxCells) cell *= 1.25
        return cell
    }

    internal fun grid(floor: HomeFloor, p: HomeParams, margin: Double): List<HomePoint> {
        val cell = effectiveCell(floor, p)
        val out = mutableListOf<HomePoint>()
        var y = cell / 2
        while (y < floor.heightM) {
            var x = cell / 2
            while (x < floor.widthM) {
                if (floor.contains(x, y) && x >= margin && y >= margin && x <= floor.widthM - margin && y <= floor.heightM - margin) out += HomePoint(x, y)
                x += cell
            }
            y += cell
        }
        return out
    }

    /** More distance and direction coverage first, then spread: far from everything already measured. */
    private fun score(input: HomeInput, c: HomePoint, coveredDistance: Set<Int>, coveredSector: Set<Int>, occupied: List<HomePoint>): Double {
        val d = nearest(input.nodes, c.x, c.y).second
        val newDistance = if (distanceBand(d) !in coveredDistance) 2.0 else 0.0
        val newSector = if (sector(input.nodes, c.x, c.y) !in coveredSector) 1.0 else 0.0
        val spread = min(occupied.minOfOrNull { hypot(it.x - c.x, it.y - c.y) } ?: 6.0, 6.0) / 6.0
        return newDistance + newSector + spread
    }

    /** Spots just behind a sudden drop between two close readings: where a wall is likely. */
    private fun wallSpots(input: HomeInput): List<HomePoint> {
        val p = input.params
        val spots = mutableListOf<HomePoint>()
        for (band in heardBands(input)) {
            val best = input.readings.map { r -> input.nodes.mapNotNull { strongestFrom(it, r, band) }.maxOrNull() }
            for (i in input.readings.indices) for (j in input.readings.indices) {
                val a = best[i] ?: continue
                val b = best[j] ?: continue
                val ra = input.readings[i]
                val rb = input.readings[j]
                val d = hypot(ra.x - rb.x, ra.y - rb.y)
                if (i == j || d > 4.0 || d < 0.1 || a - b < p.wallDropDb) continue
                val spot = HomePoint(rb.x + (rb.x - ra.x) / d * 2.0, rb.y + (rb.y - ra.y) / d * 2.0)
                if (spots.none { hypot(it.x - spot.x, it.y - spot.y) < p.suggestSpacingM }) spots += spot
            }
        }
        return spots
    }

    /** Nearest-neighbour walk from where the user is, so the rings come in a sensible order. */
    private fun walkOrder(spots: List<SuggestedReading>, from: HomePoint): List<SuggestedReading> {
        val left = spots.toMutableList()
        val out = mutableListOf<SuggestedReading>()
        var here = from
        while (left.isNotEmpty()) {
            val next = left.minBy { hypot(it.x - here.x, it.y - here.y) }
            left.remove(next)
            out += next
            here = HomePoint(next.x, next.y)
        }
        return out
    }
}
