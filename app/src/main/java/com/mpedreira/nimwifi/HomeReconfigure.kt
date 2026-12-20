package com.mpedreira.nimwifi

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * **Reconfigure my access points** (experimental): can the APs I already have be placed better, without buying any?
 * It reuses the planner's propagation model (a path-loss fit per band plus the residuals of the readings) and looks at
 * moving **one** AP at a time, always against the reference of leaving things as they are.
 *
 * The honest limit, said everywhere it is shown: the model's residuals were fitted on the *joint* signal of all the APs,
 * so the contribution of one AP cannot be taken out of it cleanly. The estimate is therefore conservative and rough:
 *  * where the AP is not the one expected to be the strongest, nothing changes when it is taken away;
 *  * where it is, what the other APs would give is their path loss plus only the *negative* part of the residual (a
 *    wall already seen is kept, a lucky reading is not credited);
 *  * from its new spot the AP is predicted by path loss with a margin ([MOVE_MARGIN_DB]) because the walls there are unknown.
 * An AP whose radios were heard in too few readings ([MIN_HEARINGS]) cannot be characterised and is never moved. It is not
 * a radio simulation, and no recommendation is "validated" until the user measures again.
 */
object HomeReconfigure {
    const val MIN_HEARINGS = 5
    /** Signal taken off a moved AP's new place beyond [NEAR_M] metres: its walls there are unknown. */
    const val MOVE_MARGIN_DB = 5.0
    const val NEAR_M = 2.0
    /** The weighted coverage (percentage points) a move must gain to be worth recommending. */
    const val MIN_GAIN_POINTS = 3.0
    const val MIN_MOVE_M = 2.0
    /** A band that loses more than this (points of coverage) rules a position out; a smaller loss is reported. */
    const val SEVERE_REGRESSION_POINTS = 10.0
    const val REPORT_REGRESSION_POINTS = 2.0
    const val MAX_CANDIDATES = 300
    const val MAX_CELLS_LISTED = 400
    private const val UNDERUSED_DOMINANCE_PCT = 10.0
    private const val UNDERUSED_EXCLUSIVE_PCT = 3.0

    /** Everything the engine needs: the planner's input (nodes = the APs with radios) and what is known about each AP. */
    class Input(
        val home: HomeInput,
        val fixedIds: Set<String> = emptySet(),
        val wiredIds: Set<String> = emptySet(),
        val rootId: String? = null
    )

    enum class KeepReason { NO_MOVABLE_AP, NOT_CHARACTERISED, NO_CONVINCING_GAIN }

    data class BandOutcome(
        val band: String, val weightPct: Double,
        val coveredBeforePct: Double, val coveredAfterPct: Double
    ) { val deltaPct: Double get() = coveredAfterPct - coveredBeforePct }

    /** A signal predicted at a measured point if the AP moves: the basis for judging the prediction afterwards. */
    data class PredictedPoint(val x: Double, val y: Double, val band: String, val beforeDbm: Int, val afterDbm: Int)

    data class ApCharacterisation(val apId: String, val hearings: Map<String, Int>) {
        val characterised: Boolean get() = hearings.values.any { it >= MIN_HEARINGS }
    }

    sealed interface Advice

    /** Not enough readings yet for the bands that matter: the planner's own request for more. */
    data class NeedData(val request: NeedMoreReadings) : Advice

    /** The current distribution is the one to keep (or nothing could be moved reliably). */
    data class Keep(
        val reason: KeepReason, val bands: List<BandOutcome>, val notCharacterised: List<String>,
        val used: PlanningParams, val priorityBandMissing: String?, val notHeard: List<String>, val notReady: List<String>
    ) : Advice

    data class Move(
        val apId: String, val from: HomePoint, val best: HomePoint, val zone: List<HomePoint>,
        val bands: List<BandOutcome>,
        /** Bands that lose coverage with the move (more than [REPORT_REGRESSION_POINTS]): the possible regressions. */
        val regressions: List<BandOutcome>,
        val improvedCells: List<HomePoint>, val regressedCells: List<HomePoint>,
        val predictions: List<PredictedPoint>,
        val linkDbm: Double?, val backhaul: BackhaulNote,
        val confidence: Confidence, val gainPoints: Double,
        val alternative: Alternative?, val notCharacterised: List<String>,
        /** Side of one cell of the zone and of the estimated cells, metres. */
        val cellM: Double,
        val used: PlanningParams, val priorityBandMissing: String?, val notHeard: List<String>, val notReady: List<String>
    ) : Advice {
        /** Always experimental and never validated until the user measures again. */
        val experimental: Boolean get() = true
    }

    data class Alternative(val apId: String, val best: HomePoint, val gainPoints: Double)

    /** One band at the readings: how each AP stands. */
    data class ApDiagnostic(
        val apId: String,
        /** Share of the measured points where this AP's radios are the strongest (by signal; not the AP the client is associated to). */
        val dominantPointsPct: Double,
        /** Share of the house covered only thanks to this AP (estimated). */
        val exclusiveAreaPct: Double,
        /** Share of the house covered by this AP and at least one other (estimated). */
        val overlapAreaPct: Double,
        /** Strongest estimated link to another AP (dBm), for a wireless one; null for the root or when it cannot be said. */
        val linkDbm: Double?,
        /** Dominates few points and covers nothing exclusive: it may be underused, but it can still be a mesh relay. */
        val possiblyUnderused: Boolean
    )

    /** Which AP is the strongest by signal at a measured point (metres). It is **not** the AP the client is associated to. */
    data class PointDominant(val x: Double, val y: Double, val apId: String, val dbm: Int)

    data class BandDiagnostic(
        val band: String,
        val measuredCoveredPct: Double, val weakPointsPct: Double, val noSignalPointsPct: Double,
        val medianDbm: Double?, val p10Dbm: Double?,
        val estimatedCoveredPct: Double, val aps: List<ApDiagnostic>,
        val dominant: List<PointDominant> = emptyList()
    )

    data class Diagnostics(val bands: List<BandDiagnostic>, val notCharacterised: List<String>)

    // --- The estimate of moving one AP ---------------------------------------------------------------

    private class BandCtx(
        val band: String, val model: HomePlanner.BandModel, val cells: List<HomePoint>,
        val existing: DoubleArray, val covered: BooleanArray
    )

    private fun context(home: HomeInput, models: Map<String, HomePlanner.BandModel>, cells: List<HomePoint>): Map<String, BandCtx> =
        models.mapValues { (band, m) ->
            val existing = DoubleArray(cells.size) { m.predictExisting(cells[it].x, cells[it].y) }
            BandCtx(band, m, cells, existing, BooleanArray(cells.size) { existing[it] >= home.params.coverageMinDbm })
        }

    /** What the other APs give at [c] if [k] is taken away (conservative, see the class comment); existing when [k] does not dominate. */
    private fun withoutK(m: HomePlanner.BandModel, k: String, c: HomePoint, existing: Double): Double {
        val others = m.p0.filterKeys { it != k }
        if (others.isEmpty()) return Double.NEGATIVE_INFINITY
        val baseOthers = others.maxOf { (id, power) -> val n = m.nodes.getValue(id); power - m.loss(hypot(n.x - c.x, n.y - c.y)) }
        val nodeK = m.nodes[k]
        val baseK = if (nodeK != null && k in m.p0) m.p0.getValue(k) - m.loss(hypot(nodeK.x - c.x, nodeK.y - c.y)) else Double.NEGATIVE_INFINITY
        // Where another AP is the expected strongest (with a 1 dB benefit of the doubt), taking k away changes nothing.
        if (baseK < baseOthers - 1.0) return existing
        return baseOthers + min(m.residual(c.x, c.y), 0.0)
    }

    /** What AP [k] would give at [c] from [q]: its path loss, less a margin where its walls are unknown. */
    private fun fromNewSpot(m: HomePlanner.BandModel, k: String, q: HomePoint, c: HomePoint): Double {
        val d = hypot(q.x - c.x, q.y - c.y)
        return m.p0.getValue(k) - m.loss(d) - (if (d > NEAR_M) MOVE_MARGIN_DB else 0.0)
    }

    private fun weights(p: HomeParams, bands: Collection<String>) = BandWeights.normalized(p.bandWeights, bands)

    fun hearings(home: HomeInput, ap: HomeNode, band: String) = home.readings.count { r -> HomePlanner.strongestFrom(ap, r, band) != null }

    /** Whether each AP can be told apart in the readings: with fewer hearings no recommendation can be made about it. */
    fun characterise(home: HomeInput, bands: Collection<String>): List<ApCharacterisation> =
        home.nodes.map { ap -> ApCharacterisation(ap.id, bands.associateWith { hearings(home, ap, it) }) }

    private fun backhaulBands(p: HomeParams, models: Map<String, *>): List<String> = when {
        p.backhaulBand != null -> listOf(p.backhaulBand).filter { it in models }
        else -> models.keys.filter { it != WifiBands.B24 }
    }

    /** The best estimated link of [ap] (at [at]) to any other AP, on the backhaul bands; null when it cannot be said. */
    private fun linkOf(apId: String, at: HomePoint, nodes: Map<String, HomePoint>, models: Map<String, HomePlanner.BandModel>, bands: List<String>): Double? {
        var best: Double? = null
        for (band in bands) {
            val m = models[band] ?: continue
            for ((id, pos) in nodes) {
                if (id == apId || id !in m.p0) continue
                val sig = m.p0.getValue(id) - m.loss(hypot(pos.x - at.x, pos.y - at.y)) - MOVE_MARGIN_DB
                if (best == null || sig > best) best = sig
            }
        }
        return best
    }

    /** Whether the wireless APs keep a reasonable link after [k] is placed at [q]; the root and the wired ones need none. */
    private fun linksHold(inp: Input, k: String, q: HomePoint, models: Map<String, HomePlanner.BandModel>, bands: List<String>): Pair<Boolean, Double?> {
        val p = inp.home.params
        if (p.newNodeWired || bands.isEmpty()) return true to null
        val positions = inp.home.nodes.associate { it.id to HomePoint(it.x, it.y) }
        val after = positions + (k to q)
        fun needsLink(id: String) = id != inp.rootId && id !in inp.wiredIds
        var kLink: Double? = null
        for (id in after.keys) {
            if (!needsLink(id)) continue
            val link = linkOf(id, after.getValue(id), after, models, bands)
            if (id == k) kLink = link
            val was = linkOf(id, positions.getValue(id), positions, models, bands)
            // Cannot say (no data) is not a pass for the moved AP; for the others it is only a pass if it was not known before either.
            if (link == null) { if (id == k || was != null) return false to kLink else continue }
            if (link < p.backhaulMinDbm && (id == k || (was != null && was >= p.backhaulMinDbm))) return false to kLink
        }
        return true to kLink
    }

    private fun candidates(inp: Input, cells: List<HomePoint>): List<HomePoint> {
        val home = inp.home
        val p = home.params
        val grid = HomePlanner.grid(home.floor, p, margin = p.edgeMarginM)
        val area = cells.toSet()
        val ok = grid.filter { c -> c in area || home.floor.outline != null }
            .filter { c -> home.blocked.none { hypot(it.x - c.x, it.y - c.y) < p.nearMeasuredM } }
        // Thinned to about 2 m (more on a big site) so the search stays small.
        val spacing = max(2.0, sqrt(ok.size.toDouble() / MAX_CANDIDATES) * HomePlanner.effectiveCell(home.floor, p))
        val kept = mutableListOf<HomePoint>()
        for (c in ok) if (kept.none { hypot(it.x - c.x, it.y - c.y) < spacing }) kept += c
        return kept
    }


    /** The advice: a move of one AP, keeping things as they are, or what is still missing. */
    fun recommend(inp: Input): Advice {
        val home = inp.home
        val p = home.params
        val base = HomePlanner.advise(home)
        if (base is NeedMoreReadings) return NeedData(base)
        val statuses = HomePlanner.status(home)
        val usable = statuses.filter { it.ready }.map { it.band }
        val notHeard = p.bands.filter { band -> statuses.none { it.band == band } }
        val notReady = statuses.filter { !it.ready }.map { it.band }
        val models = usable.mapNotNull { b -> HomePlanner.fitBand(home.nodes, home.readings, b, p.defaultExponent, p.residualRadiusM)?.let { b to it } }.toMap()
        val cells = HomePlanner.coverageCells(home)
        val used = EffectiveHomeParams.used(p)
        val priority = p.bandWeights.filterKeys { it in p.bands && it !in models }.maxByOrNull { it.value }
            ?.takeIf { it.value > 0 && it.value >= (p.bandWeights.filterKeys { b -> b in models }.values.maxOrNull() ?: 0) }?.key
        val w = weights(p, models.keys)
        val ctx = context(home, models, cells)
        fun outcomes(afterCovered: Map<String, Int>, only: Set<String>? = null) = models.keys.filter { only == null || it in only }.map { b ->
            val before = 100.0 * ctx.getValue(b).covered.count { it } / cells.size
            BandOutcome(b, 100.0 * (weights(p, only ?: models.keys)[b] ?: 0.0), before, 100.0 * (afterCovered[b] ?: ctx.getValue(b).covered.count { it }) / cells.size)
        }
        val chars = characterise(home, models.keys)
        val notCharacterised = chars.filter { !it.characterised }.map { it.apId }
        val movable = home.nodes.filter { it.id !in inp.fixedIds && chars.first { c -> c.apId == it.id }.characterised }
        val reference = outcomes(emptyMap())
        fun keep(reason: KeepReason) = Keep(reason, reference, notCharacterised, used, priority, notHeard, notReady)
        if (cells.isEmpty() || models.isEmpty()) return keep(KeepReason.NO_CONVINCING_GAIN)
        if (home.nodes.all { it.id in inp.fixedIds }) return keep(KeepReason.NO_MOVABLE_AP)
        if (movable.isEmpty()) return keep(KeepReason.NOT_CHARACTERISED)

        val backhaul = backhaulBands(p, models)
        val places = candidates(inp, cells)
        class Scored(val ap: HomeNode, val q: HomePoint, val gain: Double, val after: Map<String, Int>, val evaluated: Set<String>, val link: Double?)
        val scored = mutableListOf<Scored>()
        for (ap in movable) {
            val evaluated = models.keys.filter { b -> ap.id in models.getValue(b).p0 && hearings(home, ap, b) >= MIN_HEARINGS }.toSet()
            if (evaluated.isEmpty()) continue
            val wk = weights(p, evaluated)
            val without = evaluated.associateWith { b -> val c = ctx.getValue(b); DoubleArray(cells.size) { withoutK(c.model, ap.id, cells[it], c.existing[it]) } }
            for (q in places) {
                if (hypot(q.x - ap.x, q.y - ap.y) < MIN_MOVE_M) continue
                if (home.nodes.any { it.id != ap.id && hypot(it.x - q.x, it.y - q.y) < MIN_MOVE_M }) continue
                val after = mutableMapOf<String, Int>()
                var gain = 0.0
                var severe = false
                for (b in evaluated) {
                    val c = ctx.getValue(b)
                    val wo = without.getValue(b)
                    var n = 0
                    for (i in cells.indices) if (max(wo[i], fromNewSpot(c.model, ap.id, q, cells[i])) >= p.coverageMinDbm) n++
                    after[b] = n
                    val deltaPts = 100.0 * (n - c.covered.count { it }) / cells.size
                    if (deltaPts < -SEVERE_REGRESSION_POINTS) severe = true
                    gain += (wk[b] ?: 0.0) * deltaPts
                }
                if (severe) continue
                val (hold, link) = linksHold(inp, ap.id, q, models, backhaul)
                if (!hold) continue
                scored += Scored(ap, q, gain, after, evaluated, link)
            }
        }
        val best = scored.maxWithOrNull(compareBy<Scored>({ it.gain }, { -hypot(it.q.x - it.ap.x, it.q.y - it.ap.y) })) ?: return keep(KeepReason.NO_CONVINCING_GAIN)
        if (best.gain < MIN_GAIN_POINTS) return keep(KeepReason.NO_CONVINCING_GAIN)

        val ap = best.ap
        val ev = best.evaluated
        val bandOutcomes = outcomes(best.after, ev)
        val zone = scored.filter { it.ap.id == ap.id && it.gain >= best.gain * p.zoneFraction }.map { it.q }
        // Where the estimate says the coverage gets better or worse (for the map, as estimated, never as measured).
        val improved = mutableListOf<HomePoint>()
        val regressed = mutableListOf<HomePoint>()
        val wo = ev.associateWith { b -> val c = ctx.getValue(b); DoubleArray(cells.size) { withoutK(c.model, ap.id, cells[it], c.existing[it]) } }
        for (i in cells.indices) {
            var better = false
            var worse = false
            for (b in ev) {
                val c = ctx.getValue(b)
                val after = max(wo.getValue(b)[i], fromNewSpot(c.model, ap.id, best.q, cells[i])) >= p.coverageMinDbm
                if (after && !c.covered[i]) better = true
                if (!after && c.covered[i]) worse = true
            }
            if (better && improved.size < MAX_CELLS_LISTED) improved += cells[i]
            if (worse && regressed.size < MAX_CELLS_LISTED) regressed += cells[i]
        }
        val predictions = mutableListOf<PredictedPoint>()
        for (r in home.readings) for (b in ev) {
            val observed = home.nodes.mapNotNull { HomePlanner.strongestFrom(it, r, b) }.maxOrNull() ?: continue
            val c = ctx.getValue(b)
            val at = HomePoint(r.x, r.y)
            val existing = c.model.predictExisting(r.x, r.y)
            val after = max(withoutK(c.model, ap.id, at, existing), fromNewSpot(c.model, ap.id, best.q, at))
            predictions += PredictedPoint(r.x, r.y, b, observed, Math.round(after).toInt())
        }
        val rmse = ev.maxOf { b -> HomePlanner.leaveOneOut(home.nodes, home.readings, b, p).first }
        // The error of the existing distribution says little about a place nobody measured: never above medium.
        val confidence = if (rmse <= p.goodRmseDb) Confidence.MEDIUM else Confidence.LOW
        val note = when {
            p.newNodeWired || ap.id in inp.wiredIds -> BackhaulNote.WIRED_NEEDS_ETHERNET
            p.connection == ConnectionMode.UNKNOWN -> BackhaulNote.UNKNOWN_NOT_CONFIRMED
            else -> BackhaulNote.ESTIMATED
        }
        val alt = scored.filter { it.ap.id != ap.id && it.gain >= MIN_GAIN_POINTS && it.gain >= best.gain * 0.5 }
            .maxByOrNull { it.gain }?.let { Alternative(it.ap.id, it.q, it.gain) }
        return Move(
            ap.id, HomePoint(ap.x, ap.y), best.q, zone, bandOutcomes, bandOutcomes.filter { it.deltaPct < -REPORT_REGRESSION_POINTS },
            improved, regressed, predictions, if (note == BackhaulNote.WIRED_NEEDS_ETHERNET) null else best.link, note, confidence, best.gain, alt,
            notCharacterised, HomePlanner.effectiveCell(home.floor, p), used, priority, notHeard, notReady
        )
    }

    // --- Diagnosis of the current distribution -------------------------------------------------------

    /** Where the current distribution stands, from the measured points and (marked as estimated) the model. */
    fun diagnose(inp: Input): Diagnostics? {
        val home = inp.home
        val p = home.params
        val statuses = HomePlanner.status(home)
        val usable = statuses.filter { it.ready }.map { it.band }
        if (usable.isEmpty()) return null
        val models = usable.mapNotNull { b -> HomePlanner.fitBand(home.nodes, home.readings, b, p.defaultExponent, p.residualRadiusM)?.let { b to it } }.toMap()
        val cells = HomePlanner.coverageCells(home)
        if (cells.isEmpty() || models.isEmpty()) return null
        val ctx = context(home, models, cells)
        val chars = characterise(home, models.keys)
        val perBand = models.keys.map { b ->
            val best = home.readings.map { r -> home.nodes.mapNotNull { HomePlanner.strongestFrom(it, r, b) }.maxOrNull() }
            val heard = best.filterNotNull().sorted()
            val total = home.readings.size.coerceAtLeast(1)
            val covered = heard.count { it >= p.coverageMinDbm }
            val c = ctx.getValue(b)
            val dominant = home.nodes.associate { ap ->
                ap.id to home.readings.count { r ->
                    val own = HomePlanner.strongestFrom(ap, r, b) ?: return@count false
                    own >= (home.nodes.filter { it !== ap }.mapNotNull { HomePlanner.strongestFrom(it, r, b) }.maxOrNull() ?: Int.MIN_VALUE)
                }
            }
            val aps = home.nodes.map { ap ->
                val k = ap.id
                val has = k in c.model.p0
                var exclusive = 0
                var overlap = 0
                if (has) for (i in cells.indices) {
                    val without = withoutK(c.model, k, cells[i], c.existing[i])
                    if (c.covered[i] && without < p.coverageMinDbm) exclusive++
                    // Overlap: covered with k and still covered without it (another AP serves it well too).
                    if (c.covered[i] && without >= p.coverageMinDbm) overlap++
                }
                val link = if (k == inp.rootId || k in inp.wiredIds || p.newNodeWired) null
                else linkOf(k, HomePoint(ap.x, ap.y), home.nodes.associate { it.id to HomePoint(it.x, it.y) }, models.mapValues { it.value }, backhaulBands(p, models))
                val domPct = 100.0 * (dominant[k] ?: 0) / total
                val exclPct = 100.0 * exclusive / cells.size
                ApDiagnostic(k, domPct, exclPct, 100.0 * overlap / cells.size, link,
                    possiblyUnderused = has && k != inp.rootId && domPct < UNDERUSED_DOMINANCE_PCT && exclPct < UNDERUSED_EXCLUSIVE_PCT)
            }
            fun pct(q: Double) = if (heard.isEmpty()) null else heard[(q * (heard.size - 1)).toInt().coerceIn(0, heard.size - 1)].toDouble()
            BandDiagnostic(
                b, 100.0 * covered / total, 100.0 * (heard.size - covered) / total, 100.0 * (home.readings.size - heard.size) / total,
                pct(0.5), pct(0.1), 100.0 * c.covered.count { it } / cells.size, aps,
                home.readings.mapNotNull { r ->
                    home.nodes.mapNotNull { n -> HomePlanner.strongestFrom(n, r, b)?.let { n.id to it } }.maxByOrNull { it.second }
                        ?.let { (id, dbm) -> PointDominant(r.x, r.y, id, dbm) }
                }
            )
        }
        return Diagnostics(perBand, chars.filter { !it.characterised }.map { it.apId })
    }
}

/**
 * After the AP was moved and the same spots were measured again: was it better? Judged on the **common physical
 * points** only (a share of measured points, never to be mixed up with the estimated share of the house's area), with
 * the same ±5 dB tolerance as every comparison. A gain in the band that matters never hides a serious loss in another.
 * The prediction made before is set against what was measured at those same points.
 */
object ReconfigValidation {
    enum class Conclusion { KEEP_NEW, REVERT_TO_PREVIOUS, MORE_MEASUREMENTS }
    enum class Why { IMPROVED, WORSE, SEVERE_REGRESSION, FEW_POINTS, NOT_ALL_REPEATED, NO_CLEAR_CHANGE }

    /** The weighted change in covered points (percentage points) beyond which it counts as better or worse. */
    const val CLEAR_CHANGE_POINTS = 2.0
    const val MIN_COMMON_POINTS = 5

    data class BandResult(
        val band: String, val weightPct: Double, val points: Int,
        val beforeCoveredPct: Double, val afterCoveredPct: Double, val meanDeltaDb: Double?
    ) { val deltaPct: Double get() = afterCoveredPct - beforeCoveredPct }

    data class PredictedVsReal(
        val band: String, val points: Int,
        /** Mean of predicted minus measured at the same points, dB (a positive number means it promised too much). */
        val meanErrorDb: Double, val predictedCoveredPct: Double, val realCoveredPct: Double
    )

    data class Result(
        val conclusion: Conclusion, val why: Why, val bands: List<BandResult>, val weightedGainPoints: Double,
        val predicted: List<PredictedVsReal>, val comparablePoints: Int, val pairedByDistance: Int, val pendingPoints: Int
    )

    fun evaluate(
        before: MeshSet, after: MeshSet, predictions: List<HomeReconfigure.PredictedPoint>, weights: Map<String, Int>,
        coverageMinDbm: Int, pendingPoints: Int, params: MeshCompareParams = MeshCompareParams(coverageMinDbm = coverageMinDbm)
    ): Result {
        val cmp = MeshComparison.compare(before, after, params)
        val w = BandWeights.normalized(weights, cmp.bands.map { it.band })
        val bands = cmp.bands.map { b ->
            BandResult(b.band, 100.0 * (w[b.band] ?: 0.0), b.comparablePoints, b.coveredBeforePct, b.coveredAfterPct, b.meanDeltaDb)
        }
        val common = cmp.bands.maxOfOrNull { it.comparablePoints } ?: 0
        val gain = bands.sumOf { (w[it.band] ?: 0.0) * it.deltaPct }
        val severe = bands.any { it.deltaPct < -params.severeRegressionPct }
        val conclusion: Pair<Conclusion, Why> = when {
            pendingPoints > 0 -> Conclusion.MORE_MEASUREMENTS to Why.NOT_ALL_REPEATED
            common < MIN_COMMON_POINTS -> Conclusion.MORE_MEASUREMENTS to Why.FEW_POINTS
            severe -> Conclusion.REVERT_TO_PREVIOUS to Why.SEVERE_REGRESSION
            gain <= -CLEAR_CHANGE_POINTS -> Conclusion.REVERT_TO_PREVIOUS to Why.WORSE
            gain >= CLEAR_CHANGE_POINTS -> Conclusion.KEEP_NEW to Why.IMPROVED
            else -> Conclusion.MORE_MEASUREMENTS to Why.NO_CLEAR_CHANGE
        }
        return Result(conclusion.first, conclusion.second, bands, gain, predictedVsReal(cmp, predictions, coverageMinDbm, params.matchRadiusM), common, cmp.pairedByDistance, pendingPoints)
    }

    /** At the points the prediction was made for, what was predicted and what was measured, band by band. */
    private fun predictedVsReal(cmp: MeshComparisonResult, predictions: List<HomeReconfigure.PredictedPoint>, minDbm: Int, radiusM: Double): List<PredictedVsReal> =
        predictions.groupBy { it.band }.mapNotNull { (band, ps) ->
            val real = cmp.changes.filter { it.band == band && it.afterDbm != null }
            val used = HashSet<PointChange>()
            val pairs = ps.mapNotNull { p ->
                val c = real.filter { it !in used }.minByOrNull { hypot(it.x - p.x, it.y - p.y) }?.takeIf { hypot(it.x - p.x, it.y - p.y) <= radiusM } ?: return@mapNotNull null
                used += c
                p to c.afterDbm!!
            }
            if (pairs.isEmpty()) null else PredictedVsReal(
                band, pairs.size, pairs.map { (p, a) -> (p.afterDbm - a).toDouble() }.average(),
                100.0 * pairs.count { (p, _) -> p.afterDbm >= minDbm } / pairs.size, 100.0 * pairs.count { (_, a) -> a >= minDbm } / pairs.size
            )
        }.sortedBy { WifiBands.ORDER.indexOf(it.band) }
}
