package com.mpedreira.nimwifi

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/*
 * «Validate my mesh» (docs/home-mode.md): compares two measurements of the same plan, point by point
 * and band by band, and says where the signal improved, where it got worse, and whether the average
 * change is distinguishable from the scan-to-scan noise.
 *
 * Plain Kotlin over two plain lists of scans, so it does not care how measurements are stored.
 * SIGNAL ONLY: speeds towards the Internet are deliberately not compared (they depend on the
 * provider, the server and the hour as much as on the Wi-Fi).
 */

/** One valid scan at a physical point: the radios of the mesh's network heard there. */
data class MeshScan(val pointId: String, val x: Double, val y: Double, val at: Long, val signals: List<HomeSignal>)

/** One measurement: its scans and the nodes (with their BSSIDs) it was taken with, if known. */
data class MeshSet(val scans: List<MeshScan>, val nodes: List<HomeNode> = emptyList())

data class MeshCompareParams(
    /** Every band is compared when it was heard in both measurements (2.4, 5 and 6 GHz); the others are left out and said so. */
    val bands: List<String> = WifiBands.ORDER,
    /** Changes smaller than this are noise: two scans of one unchanged spot differ by several dB on their own. */
    val deadBandDb: Double = 5.0,
    val coverageMinDbm: Int = SignalProfile.DEFAULT.primaryDbm,
    /** Fewer comparable points than this and the result carries a warning. */
    val fewPoints: Int = 5,
    val listed: Int = 5,
    /** The mean change counts as real beyond this many standard errors. */
    val significanceSigmas: Double = 2.0,
    /**
     * Points that are not the same physical point in both measurements (a free Stop-and-Go point, a route)
     * are paired with the closest unpaired reading of the other one within this distance, one to one.
     */
    val matchRadiusM: Double = 2.0,
    /** A band whose covered share falls by more than this many points is a regression, whatever the other bands did. */
    val severeRegressionPct: Double = 10.0
)

enum class Change { IMPROVED, SAME, WORSE, NOW_HEARD, NO_LONGER_HEARD }

enum class Crossing { NOW_COVERED, NO_LONGER_COVERED, NONE }

data class PointChange(
    val pointId: String,
    val x: Double,
    val y: Double,
    val band: String,
    val beforeDbm: Int?,
    val afterDbm: Int?,
    /** After minus before, dB; null when the band was not heard in one of them. */
    val deltaDb: Int?,
    val change: Change,
    val crossing: Crossing,
    /** Node whose radio was strongest at the point (null: unknown node, or no node list). */
    val servedBefore: String?,
    val servedAfter: String?
)

data class BandChange(
    val band: String,
    /** Points present in both measurements. */
    val comparablePoints: Int,
    val improved: Int,
    val same: Int,
    val worse: Int,
    val nowHeard: Int,
    val noLongerHeard: Int,
    /** Share of the comparable points covered (strongest ≥ threshold) before and after, 0..100. */
    val coveredBeforePct: Double,
    val coveredAfterPct: Double,
    /** Mean change over the points heard in both; null with fewer than 3. */
    val meanDeltaDb: Double?,
    val standardErrorDb: Double?,
    /** Whether the mean change stands out from the noise; null when it cannot be told. */
    val significant: Boolean?,
    val worst: List<PointChange>,
    val best: List<PointChange>,
    /** Points per node that are served by it after; "?" collects radios of no known node. */
    val servedAfter: Map<String, Int>
)

enum class ComparisonWarning { FEW_COMPARABLE_POINTS, BAND_IN_ONE_MEASUREMENT_ONLY, PAIRED_BY_DISTANCE, BAND_REGRESSION }

data class MeshComparisonResult(
    val changes: List<PointChange>,
    val bands: List<BandChange>,
    /** Points measured in only one of the two measurements. */
    val notComparable: List<String>,
    /** Bands heard in one measurement but not in the other (e.g. a phone that cannot scan 6 GHz): left out. */
    val skippedBands: List<String>,
    val warnings: List<ComparisonWarning>,
    /** Pairs made by distance, not by being the same point: less reliable than the same spot measured twice. */
    val pairedByDistance: Int = 0,
    /** Largest distance (metres) between the two readings of a pair made by distance. */
    val pairedFarthestM: Double = 0.0
)

/** Change of the signal over the floor, only where measured points support it. */
data class ChangeCell(val x: Double, val y: Double, val deltaDb: Double, val confidence: Double)

/** Predicted (by the planner, over the house area) against measured (over the measured points), per band. */
data class PredictedVsMeasured(val band: String, val predictedPct: Double, val measuredPct: Double)

object MeshComparison {
    fun compare(before: MeshSet, after: MeshSet, params: MeshCompareParams = MeshCompareParams()): MeshComparisonResult {
        val a = latestPerPoint(before)
        val b = latestPerPoint(after)
        // The same point in both comes first; what is left is paired by distance (measurements of any mode).
        val sameIds = a.keys.filter { it in b }.sorted()
        val near = pairByDistance(a.filterKeys { it !in b }.values.toList(), b.filterKeys { it !in a }.values.toList(), params.matchRadiusM)
        val pairs = sameIds.map { a.getValue(it) to b.getValue(it) } + near.map { it.first to it.second }
        val paired = near.flatMap { listOf(it.first.pointId, it.second.pointId) }.toSet()
        val notComparable = (a.keys + b.keys).filter { (it in a) != (it in b) && it !in paired }.distinct().sorted()

        val heardBefore = params.bands.filter { band -> before.scans.any { s -> s.signals.any { it.band == band } } }.toSet()
        val heardAfter = params.bands.filter { band -> after.scans.any { s -> s.signals.any { it.band == band } } }.toSet()
        val bands = params.bands.filter { it in heardBefore && it in heardAfter }
        val skipped = params.bands.filter { (it in heardBefore) != (it in heardAfter) }

        val changes = mutableListOf<PointChange>()
        val summaries = bands.map { band ->
            val perPoint = pairs.map { (was, now) -> change(was, now, band, before.nodes, after.nodes, params) }
            changes += perPoint.filter { it.beforeDbm != null || it.afterDbm != null }
            summarise(band, perPoint, params, pairs.size)
        }
        val warnings = buildList {
            if (pairs.size < params.fewPoints) add(ComparisonWarning.FEW_COMPARABLE_POINTS)
            if (near.isNotEmpty()) add(ComparisonWarning.PAIRED_BY_DISTANCE)
            // An improvement in one band (the one the profile cares about) never hides a serious loss in another.
            if (summaries.any { it.coveredAfterPct < it.coveredBeforePct - params.severeRegressionPct }) add(ComparisonWarning.BAND_REGRESSION)
            if (skipped.isNotEmpty()) add(ComparisonWarning.BAND_IN_ONE_MEASUREMENT_ONLY)
        }
        return MeshComparisonResult(changes, summaries, notComparable, skipped, warnings, near.size, near.maxOfOrNull { it.third } ?: 0.0)
    }

    /** Greedy one-to-one pairing by distance, the closest pairs first; nothing farther than [radiusM] is paired. */
    private fun pairByDistance(left: List<MeshScan>, right: List<MeshScan>, radiusM: Double): List<Triple<MeshScan, MeshScan, Double>> {
        if (radiusM <= 0.0 || left.isEmpty() || right.isEmpty()) return emptyList()
        val candidates = left.flatMap { l -> right.map { r -> Triple(l, r, Math.hypot(l.x - r.x, l.y - r.y)) } }
            .filter { it.third <= radiusM }.sortedBy { it.third }
        val usedL = HashSet<String>()
        val usedR = HashSet<String>()
        return candidates.filter { (l, r, _) -> usedL.add(l.pointId) && usedR.add(r.pointId).also { ok -> if (!ok) usedL.remove(l.pointId) } }
    }

    /** The last valid scan of each point in a measurement: repeating a point in it replaces, not adds. */
    private fun latestPerPoint(set: MeshSet): Map<String, MeshScan> =
        set.scans.groupBy { it.pointId }.mapValues { (_, scans) -> scans.maxBy { it.at } }

    private fun strongest(scan: MeshScan, band: String): HomeSignal? =
        scan.signals.filter { it.band == band }.maxByOrNull { it.rssi }

    private fun serving(signal: HomeSignal?, nodes: List<HomeNode>): String? =
        if (signal == null || nodes.isEmpty()) null else nodes.firstOrNull { signal.bssid in it.bssids }?.id

    private fun change(
        was: MeshScan, now: MeshScan, band: String, nodesBefore: List<HomeNode>, nodesAfter: List<HomeNode>, p: MeshCompareParams
    ): PointChange {
        val sb = strongest(was, band)
        val sa = strongest(now, band)
        val before = sb?.rssi
        val after = sa?.rssi
        val delta = if (before != null && after != null) after - before else null
        val kind = when {
            before == null && after == null -> Change.SAME
            before == null -> Change.NOW_HEARD
            after == null -> Change.NO_LONGER_HEARD
            delta!! > p.deadBandDb -> Change.IMPROVED
            delta < -p.deadBandDb -> Change.WORSE
            else -> Change.SAME
        }
        val coveredBefore = before != null && before >= p.coverageMinDbm
        val coveredAfter = after != null && after >= p.coverageMinDbm
        // A crossing inside the dead band is the scan noise of a point near the threshold, not a change.
        val crossing = when {
            kind == Change.SAME -> Crossing.NONE
            !coveredBefore && coveredAfter -> Crossing.NOW_COVERED
            coveredBefore && !coveredAfter -> Crossing.NO_LONGER_COVERED
            else -> Crossing.NONE
        }
        return PointChange(was.pointId, now.x, now.y, band, before, after, delta, kind, crossing,
            serving(sb, nodesBefore), serving(sa, nodesAfter))
    }

    private fun summarise(band: String, points: List<PointChange>, p: MeshCompareParams, comparable: Int): BandChange {
        fun count(c: Change) = points.count { it.change == c && (it.beforeDbm != null || it.afterDbm != null) }
        fun pct(n: Int) = if (comparable == 0) 0.0 else 100.0 * n / comparable
        val deltas = points.mapNotNull { it.deltaDb?.toDouble() }
        val mean = if (deltas.size >= 3) deltas.average() else null
        val se = if (deltas.size >= 3) sqrt(deltas.sumOf { (it - deltas.average()) * (it - deltas.average()) } / (deltas.size - 1)) / sqrt(deltas.size.toDouble()) else null
        // Lost radios sort first: they are the worst change a point can have.
        val badness = { c: PointChange -> if (c.change == Change.NO_LONGER_HEARD) Double.NEGATIVE_INFINITY else (c.deltaDb ?: 0).toDouble() }
        return BandChange(
            band = band, comparablePoints = comparable,
            improved = count(Change.IMPROVED), same = count(Change.SAME),
            worse = count(Change.WORSE), nowHeard = count(Change.NOW_HEARD), noLongerHeard = count(Change.NO_LONGER_HEARD),
            coveredBeforePct = pct(points.count { it.beforeDbm != null && it.beforeDbm >= p.coverageMinDbm }),
            coveredAfterPct = pct(points.count { it.afterDbm != null && it.afterDbm >= p.coverageMinDbm }),
            meanDeltaDb = mean, standardErrorDb = se,
            significant = if (mean != null && se != null && se > 0.0) abs(mean) > p.significanceSigmas * se else null,
            worst = points.filter { it.change == Change.WORSE || it.change == Change.NO_LONGER_HEARD }.sortedBy(badness).take(p.listed),
            best = points.filter { it.change == Change.IMPROVED || it.change == Change.NOW_HEARD }
                .sortedByDescending { if (it.change == Change.NOW_HEARD) Double.POSITIVE_INFINITY else (it.deltaDb ?: 0).toDouble() }.take(p.listed),
            servedAfter = points.filter { it.afterDbm != null }.groupingBy { it.servedAfter ?: "?" }.eachCount().toSortedMap()
        )
    }

    /**
     * The change over the floor, interpolated from the measured points and faded away from them:
     * a cell farther than [radiusM] from every measured point is left out, never filled in.
     */
    fun changeMap(changes: List<PointChange>, floor: HomeFloor, cellM: Double = 1.0, radiusM: Double = 3.0): List<ChangeCell> {
        val known = changes.filter { it.deltaDb != null }
        if (known.isEmpty()) return emptyList()
        val out = mutableListOf<ChangeCell>()
        var y = cellM / 2
        while (y < floor.heightM) {
            var x = cellM / 2
            while (x < floor.widthM) {
                if (floor.contains(x, y)) {
                    var weights = 0.0
                    var sum = 0.0
                    var nearest = Double.MAX_VALUE
                    for (c in known) {
                        val d = hypot(c.x - x, c.y - y)
                        nearest = minOf(nearest, d)
                        if (d > radiusM) continue
                        val w = 1.0 / (d * d + 0.25)
                        weights += w
                        sum += w * c.deltaDb!!
                    }
                    if (weights > 0.0) out += ChangeCell(x, y, sum / weights, max(0.0, 1.0 - nearest / radiusM))
                }
                x += cellM
            }
            y += cellM
        }
        return out
    }

    /**
     * How the planner's promise held: its predicted coverage after the node (a share of the house
     * area) against the share of the measured points that ended up covered. The bases differ (area
     * against measured spots), so it is a sanity check, not an equality.
     */
    fun predictedVsMeasured(advice: HomeRecommendation, result: MeshComparisonResult): List<PredictedVsMeasured> =
        advice.bands.mapNotNull { predicted ->
            result.bands.firstOrNull { it.band == predicted.band }?.let { PredictedVsMeasured(predicted.band, predicted.coveredAfterPct, it.coveredAfterPct) }
        }
}
