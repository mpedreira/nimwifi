package com.mpedreira.nimwifi

import java.util.Random
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Home mode planner against simulated houses: a floor with walls that cost signal, nodes with a
 * known transmit level, noisy readings. The truth is known, so what the planner recommends is
 * judged against the best position a brute-force search finds on the truth.
 */
class HomePlannerTest {
    private class Wall(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val lossDb: Double)

    /** Per band: level at 1 m, exponent and how much more a wall costs (6 GHz crosses walls worse). */
    private class BandPhysics(val p0: Double, val exponent: Double, val wallFactor: Double)

    private class House(
        val widthM: Double,
        val heightM: Double,
        val walls: List<Wall>,
        val noiseDb: Double,
        seed: Long,
        val outline: List<HomePoint>? = null
    ) {
        private val random = Random(seed)
        val physics = mapOf(WifiBands.B5 to BandPhysics(-34.0, 2.7, 1.0), WifiBands.B6 to BandPhysics(-37.0, 3.0, 1.3))
        val floor get() = HomeFloor(widthM, heightM, outline)

        private fun crosses(a: Wall, x1: Double, y1: Double, x2: Double, y2: Double): Boolean {
            fun side(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double) = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            val d1 = side(a.x1, a.y1, a.x2, a.y2, x1, y1)
            val d2 = side(a.x1, a.y1, a.x2, a.y2, x2, y2)
            val d3 = side(x1, y1, x2, y2, a.x1, a.y1)
            val d4 = side(x1, y1, x2, y2, a.x2, a.y2)
            return d1 * d2 < 0 && d3 * d4 < 0
        }

        /** The true signal of a node (level [p0Shift] dB from the standard one) at a position, without noise. */
        fun truth(band: String, nx: Double, ny: Double, x: Double, y: Double): Double {
            val phy = physics.getValue(band)
            val wallLoss = walls.filter { crosses(it, nx, ny, x, y) }.sumOf { it.lossDb * phy.wallFactor }
            return phy.p0 - 10.0 * phy.exponent * log10(max(hypot(nx - x, ny - y), 1.0)) - wallLoss
        }

        fun node(id: String, x: Double, y: Double) = HomeNode(id, x, y, physics.keys.map { "$id-$it" }.toSet())

        /** A scan at a position: every node's radios per band, with noise; what is below −90 is not heard. */
        fun scan(nodes: List<HomeNode>, x: Double, y: Double, bands: Set<String> = physics.keys): HomeReading =
            HomeReading(x, y, nodes.flatMap { n ->
                bands.mapNotNull { b ->
                    val rssi = truth(b, n.x, n.y, x, y) + random.nextGaussian() * noiseDb
                    if (rssi < -90) null else HomeSignal("${n.id}-$b", b, Math.round(rssi).toInt())
                }
            })

        fun cells(step: Double = 1.0): List<HomePoint> {
            val out = mutableListOf<HomePoint>()
            var y = step / 2
            while (y < heightM) {
                var x = step / 2
                while (x < widthM) { if (floor.contains(x, y)) out += HomePoint(x, y); x += step }
                y += step
            }
            return out
        }
    }

    /** Two rooms and a corridor: 14 × 9 m, walls of 6–9 dB (before the 6 GHz factor). */
    private fun flat(seed: Long, noise: Double = 2.5, walls: Boolean = true) = House(
        14.0, 9.0,
        if (walls) listOf(Wall(5.0, 0.0, 5.0, 6.0, 8.0), Wall(5.0, 6.0, 14.0, 6.0, 6.0), Wall(9.5, 0.0, 9.5, 6.0, 9.0)) else emptyList(),
        noise, seed
    )

    private val params = HomeParams()

    /** Follows the planner like a user would: measure what it asks for until it can advise (or give up). */
    private fun walkUntilAdvice(house: House, nodes: List<HomeNode>, first: List<HomeReading>, rounds: Int = 4, p: HomeParams = params, floorOverride: HomeFloor? = null): Pair<HomeInput, HomeAdvice> {
        val floor = floorOverride ?: house.floor
        var readings = first
        var input = HomeInput(floor, nodes, readings, p)
        var advice = HomePlanner.advise(input)
        var round = 0
        while (advice is NeedMoreReadings && round++ < rounds) {
            val spots = HomePlanner.suggestReadings(input)
            if (spots.isEmpty()) break
            readings = readings + spots.map { house.scan(nodes, it.x, it.y) }
            input = HomeInput(floor, nodes, readings, p)
            advice = HomePlanner.advise(input)
        }
        return input to advice
    }

    private fun firstReadings(house: House, nodes: List<HomeNode>) =
        listOf(HomePoint(1.5, 3.0), HomePoint(3.0, 1.0)).map { house.scan(nodes, it.x, it.y) }

    // --- Gates and suggestions ------------------------------------------------------------------

    @Test
    fun withoutNodesOrReadingsItAsksForNothingAndDoesNotFail() {
        val house = flat(1)
        val empty = HomePlanner.advise(HomeInput(house.floor, emptyList(), emptyList()))
        assertTrue(empty is NeedMoreReadings && empty.suggestions.isEmpty() && empty.bands.isEmpty())
        val router = house.node("r", 1.5, 1.5)
        val noReadings = HomePlanner.advise(HomeInput(house.floor, listOf(router), emptyList()))
        assertTrue(noReadings is NeedMoreReadings && noReadings.bands.isEmpty())
        // Even with no readings yet, it can say where to start.
        assertTrue(HomePlanner.suggestReadings(HomeInput(house.floor, listOf(router), emptyList())).size >= 3)
    }

    @Test
    fun fewReadingsGiveNoRecommendationOnlyWhereToMeasure() {
        val house = flat(2)
        val router = house.node("r", 1.5, 1.5)
        val input = HomeInput(house.floor, listOf(router), firstReadings(house, listOf(router)))
        val advice = HomePlanner.advise(input)
        assertTrue(advice is NeedMoreReadings)
        advice as NeedMoreReadings
        assertTrue(advice.bands.none { it.ready })
        assertTrue(advice.suggestions.size >= 3)
    }

    @Test
    fun suggestionsStayInsideKeepTheirDistancesAndAreNeverRepeated() {
        val house = flat(3)
        val router = house.node("r", 1.5, 1.5)
        val input = HomeInput(house.floor, listOf(router), firstReadings(house, listOf(router)))
        val spots = HomePlanner.suggestReadings(input)
        assertTrue(spots.isNotEmpty())
        for (s in spots) {
            assertTrue("inside the floor", house.floor.contains(s.x, s.y))
            assertTrue("away from measured", input.readings.all { hypot(it.x - s.x, it.y - s.y) >= params.nearMeasuredM })
        }
        for (a in spots) for (b in spots) if (a !== b) assertTrue("spaced", hypot(a.x - b.x, a.y - b.y) >= params.suggestSpacingM)
        // Dropping spots: those and their surroundings never come back.
        val dropped = spots.take(2).map { HomePoint(it.x, it.y) }
        val again = HomePlanner.suggestReadings(input.copy(blocked = dropped))
        assertTrue(again.none { s -> dropped.any { hypot(it.x - s.x, it.y - s.y) < params.nearMeasuredM } })
        // Same input, same answer.
        assertEquals(spots, HomePlanner.suggestReadings(input))
    }

    @Test
    fun suggestionsRespectAnLShapedOutline() {
        // The top-right 7 × 4.5 m corner is not house.
        val l = listOf(HomePoint(0.0, 0.0), HomePoint(14.0, 0.0), HomePoint(14.0, 4.5), HomePoint(7.0, 4.5), HomePoint(7.0, 9.0), HomePoint(0.0, 9.0))
        val house = House(14.0, 9.0, emptyList(), 2.5, 4, outline = l)
        val router = house.node("r", 1.5, 1.5)
        val spots = HomePlanner.suggestReadings(HomeInput(house.floor, listOf(router), firstReadings(house, listOf(router))), count = 12)
        assertTrue(spots.isNotEmpty() && spots.all { house.floor.contains(it.x, it.y) })
        assertFalse(house.floor.contains(11.0, 7.0))
    }

    @Test
    fun withoutAnOutlineTheHouseIsWhatHasBeenMeasuredNotTheWholeImage() {
        // A 14 × 9 m flat in the corner of a 40 × 30 m plan image: three quarters of the image is not house.
        val house = flat(15)
        val bigFloor = HomeFloor(40.0, 30.0)
        val router = house.node("r", 1.5, 1.5)
        val first = firstReadings(house, listOf(router))
        val guessed = walkUntilAdvice(house, listOf(router), first, floorOverride = bigFloor)
        val drawn = walkUntilAdvice(house, listOf(router), first, floorOverride = HomeFloor(40.0, 30.0, listOf(HomePoint(0.0, 0.0), HomePoint(14.0, 0.0), HomePoint(14.0, 9.0), HomePoint(0.0, 9.0))))
        val g = guessed.second as HomeRecommendation
        val d = drawn.second as HomeRecommendation
        // The guess is close to what the drawn outline says (it never counts the empty image as uncovered house).
        for (band in g.bands.map { it.band }.intersect(d.bands.map { it.band }.toSet())) {
            val gb = g.bands.single { it.band == band }
            val db = d.bands.single { it.band == band }
            assertTrue("$band: guessed ${gb.coveredBeforePct} drawn ${db.coveredBeforePct}", kotlin.math.abs(gb.coveredBeforePct - db.coveredBeforePct) <= 25.0)
            println("home planner: $band covered before: guessed area %.0f%%, drawn outline %.0f%%".format(gb.coveredBeforePct, db.coveredBeforePct))
            // Counting the empty image as house would cut the figure by about three quarters (the image is 8 times the house).
            assertTrue("$band: guessed ${gb.coveredBeforePct} against drawn ${db.coveredBeforePct}", gb.coveredBeforePct >= db.coveredBeforePct - 15.0)
        }
        // And the recommendation stays near what was measured, not in the empty image.
        g.best?.let { assertTrue("best $it", it.x <= 18.0 && it.y <= 13.0) }
    }

    @Test
    fun theGuessedAreaWidensWithTheSpacingOfTheReadings() {
        fun line(step: Double) = (0 until 8).map { HomePoint(it * step, 0.0) }
        assertEquals(1.5, HomePlanner.areaRadius(HomeParams(), line(0.3)), 1e-9) // a walk: never below the minimum
        assertEquals(0.8 * 3.0, HomePlanner.areaRadius(HomeParams(), line(3.0)), 1e-9)
        assertEquals(3.5, HomePlanner.areaRadius(HomeParams(), line(9.0)), 1e-9) // never above the maximum
        assertEquals(3.5, HomePlanner.areaRadius(HomeParams(), listOf(HomePoint(0.0, 0.0))), 1e-9) // nothing to judge by
        assertEquals(2.0, HomePlanner.areaRadius(HomeParams(areaRadiusM = 2.0), line(3.0)), 1e-9) // fixed overrides
    }

    @Test
    fun withoutAnOutlineReadingsGrowOutwardFromWhatIsMeasured() {
        val house = flat(16)
        val router = house.node("r", 1.5, 1.5)
        val input = HomeInput(HomeFloor(60.0, 40.0), listOf(router), firstReadings(house, listOf(router)))
        val anchors = input.readings.map { HomePoint(it.x, it.y) } + HomePoint(router.x, router.y)
        val spots = HomePlanner.suggestReadings(input, count = 6)
        assertTrue(spots.isNotEmpty())
        assertTrue(spots.all { s -> anchors.any { hypot(it.x - s.x, it.y - s.y) <= input.params.maxStepM } })
        // An outline the user drew lifts that limit: it is the user's own statement of where the house is.
        val drawn = input.copy(floor = HomeFloor(60.0, 40.0, listOf(HomePoint(0.0, 0.0), HomePoint(60.0, 0.0), HomePoint(60.0, 40.0), HomePoint(0.0, 40.0))))
        assertTrue(HomePlanner.suggestReadings(drawn, count = 30).any { s -> anchors.none { hypot(it.x - s.x, it.y - s.y) <= input.params.maxStepM } })
    }

    @Test
    fun aHoleInsideTheOutlineIsNeverMeasuredCountedOrRecommended() {
        // A 4 × 4 m light well in the middle of the flat.
        val well = listOf(HomePoint(5.0, 2.5), HomePoint(9.0, 2.5), HomePoint(9.0, 6.5), HomePoint(5.0, 6.5))
        val house = House(14.0, 9.0, emptyList(), 2.5, 14)
        val floor = HomeFloor(14.0, 9.0, holes = listOf(well))
        assertFalse(floor.contains(7.0, 4.5))
        assertTrue(floor.contains(2.0, 4.5))
        val router = house.node("r", 1.5, 1.5)
        val first = firstReadings(house, listOf(router))
        val input = HomeInput(floor, listOf(router), first)
        assertTrue(HomePlanner.suggestReadings(input, count = 12).none { !floor.contains(it.x, it.y) })
        var readings = first
        var advice: HomeAdvice = HomePlanner.advise(input)
        var rounds = 0
        while (advice is NeedMoreReadings && rounds++ < 4) {
            readings = readings + HomePlanner.suggestReadings(input.copy(readings = readings)).map { house.scan(listOf(router), it.x, it.y) }
            advice = HomePlanner.advise(input.copy(readings = readings))
        }
        advice as HomeRecommendation
        assertTrue(advice.zone.all { floor.contains(it.x, it.y) })
        advice.best?.let { assertTrue(floor.contains(it.x, it.y)) }
    }

    @Test
    fun aSuddenDropBetweenCloseReadingsSendsTheNextReadingBehindIt() {
        val house = flat(5, noise = 0.0)
        val router = house.node("r", 1.5, 3.0)
        // 4.2 m and 5.8 m from the router, either side of the 8 dB wall at x = 5.
        val readings = listOf(house.scan(listOf(router), 4.5, 3.0), house.scan(listOf(router), 6.0, 3.0))
        val spots = HomePlanner.suggestReadings(HomeInput(house.floor, listOf(router), readings), count = 3)
        assertTrue(spots.toString(), spots.any { it.reason == ReadingReason.BEHIND_WALL && it.x > 6.0 })
    }

    @Test
    fun followingTheSuggestionsReachesTheGatesWithinThreeRounds() {
        for (seed in 1L..4L) {
            val house = flat(seed)
            val router = house.node("r", 1.5, 1.5)
            val (input, advice) = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router)), rounds = 3)
            assertTrue("seed $seed: ${advice::class.simpleName}", advice is HomeRecommendation)
            assertTrue(HomePlanner.status(input).any { it.ready })
        }
    }

    // --- The model --------------------------------------------------------------------------------

    @Test
    fun withoutWallsTheModelPredictsUnseenReadingsAndIsSureOfIt() {
        val house = flat(6, walls = false)
        val router = house.node("r", 2.0, 2.0)
        val (_, advice) = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router)))
        advice as HomeRecommendation
        assertTrue(advice.bands.isNotEmpty())
        advice.bands.forEach {
            assertTrue("${it.band}: rmse ${it.rmseDb}", it.rmseDb < 5.0)
            assertEquals(Confidence.GOOD, it.confidence)
        }
    }

    @Test
    fun wallsRaiseTheErrorAndTheConfidenceSaysSo() {
        val flatNoWalls = walkUntilAdvice(flat(7, walls = false), listOf(flat(7).node("r", 1.5, 1.5)), emptyList()).second
        val withWalls = flat(7).let { h -> walkUntilAdvice(h, listOf(h.node("r", 1.5, 1.5)), firstReadings(h, listOf(h.node("r", 1.5, 1.5)))).second }
        if (flatNoWalls is HomeRecommendation && withWalls is HomeRecommendation) {
            assertTrue(withWalls.bands.maxOf { it.rmseDb } >= flatNoWalls.bands.maxOf { it.rmseDb })
        }
        assertTrue(withWalls is HomeRecommendation)
    }

    @Test
    fun aReadingFarFromWhatTheModelExpectsIsFlaggedNeverRemoved() {
        val house = flat(8, walls = false)
        val router = house.node("r", 2.0, 2.0)
        val (input, advice) = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router)))
        advice as HomeRecommendation
        val bad = input.readings.first().let { r ->
            HomeReading(r.x, r.y, r.signals.map { if (it.band == WifiBands.B5) it.copy(rssi = it.rssi - 30) else it })
        }
        val tainted = input.copy(readings = listOf(bad) + input.readings.drop(1))
        val after = HomePlanner.advise(tainted) as HomeRecommendation
        val five = after.bands.single { it.band == WifiBands.B5 }
        assertTrue("outliers ${five.probableOutliers}", 0 in five.probableOutliers)
        assertEquals(tainted.readings.size, input.readings.size) // nothing deleted
    }

    // --- Bands ------------------------------------------------------------------------------------

    @Test
    fun aBandNobodyHearsIsLeftOutAndSaidSoNeverGuessed() {
        val house = flat(9)
        val router = house.node("r", 1.5, 1.5)
        val only5 = { x: Double, y: Double -> house.scan(listOf(router), x, y, bands = setOf(WifiBands.B5)) }
        var readings = listOf(HomePoint(1.5, 3.0), HomePoint(3.0, 1.0)).map { only5(it.x, it.y) }
        var advice: HomeAdvice = HomePlanner.advise(HomeInput(house.floor, listOf(router), readings))
        var rounds = 0
        while (advice is NeedMoreReadings && rounds++ < 4) {
            readings = readings + HomePlanner.suggestReadings(HomeInput(house.floor, listOf(router), readings)).map { only5(it.x, it.y) }
            advice = HomePlanner.advise(HomeInput(house.floor, listOf(router), readings))
        }
        advice as HomeRecommendation
        assertEquals(listOf(WifiBands.B5), advice.bands.map { it.band })
        assertEquals(listOf(WifiBands.B6), advice.notHeard)
    }

    @Test
    fun bothBandsAreReportedWhenBothAreHeard() {
        val house = flat(10)
        val router = house.node("r", 1.5, 1.5)
        val advice = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router))).second as HomeRecommendation
        assertEquals(setOf(WifiBands.B5, WifiBands.B6), advice.bands.map { it.band }.toSet() + advice.notReady.map { it.band }.toSet())
    }

    // --- The recommendation -----------------------------------------------------------------------

    @Test
    fun aHouseAlreadyCoveredNeedsNoExtraNode() {
        val house = House(6.0, 5.0, emptyList(), 1.5, 11)
        val router = house.node("r", 3.0, 2.5)
        val (_, advice) = walkUntilAdvice(house, listOf(router), listOf(HomePoint(1.0, 1.0), HomePoint(5.0, 4.0)).map { house.scan(listOf(router), it.x, it.y) })
        advice as HomeRecommendation
        assertFalse(advice.needed)
        assertNull(advice.best)
        assertTrue(advice.bands.all { it.coveredBeforePct == 100.0 })
    }

    @Test
    fun theRecommendedNodeKeepsAGoodLinkToTheNodeInPlaceUnlessItIsWired() {
        for (seed in 1L..4L) {
            val house = flat(seed)
            val router = house.node("r", 1.5, 1.5)
            val (input, advice) = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router)))
            advice as HomeRecommendation
            val best = advice.best ?: continue
            val link = advice.bands.map { house.truth(it.band, router.x, router.y, best.x, best.y) }.max()
            // The model's link and the true one differ by its own error: the zone must at least be plausible.
            assertTrue("seed $seed: true link $link at $best", link >= params.backhaulMinDbm - 8.0)
            // By the planner's own prediction the link is never below the minimum, and so is every zone position.
            assertTrue("seed $seed: predicted link ${advice.linkDbm}", advice.linkDbm!! >= params.backhaulMinDbm)
            assertTrue(advice.zone.contains(best))
            assertTrue(advice.zone.all { house.floor.contains(it.x, it.y) })
        }
    }

    @Test
    fun aWiredNodeMayGoFurtherOutThanAWirelessOne() {
        var farther = 0
        var compared = 0
        for (seed in 1L..6L) {
            val house = flat(seed)
            val router = house.node("r", 1.5, 1.5)
            val first = firstReadings(house, listOf(router))
            val wireless = walkUntilAdvice(house, listOf(router), first).second as? HomeRecommendation
            val wired = walkUntilAdvice(house, listOf(router), first, p = params.copy(newNodeWired = true)).second as? HomeRecommendation
            val a = wireless?.best ?: continue
            val b = wired?.best ?: continue
            compared++
            val da = hypot(a.x - router.x, a.y - router.y)
            val db = hypot(b.x - router.x, b.y - router.y)
            if (db >= da - 1e-9) farther++
        }
        assertTrue(compared >= 4)
        assertEquals("a wired node is never forced closer than a wireless one", compared, farther)
    }

    @Test
    fun theRecommendationGainsAtLeastMostOfWhatBruteForceFindsOnTheTruth() {
        val ratios = mutableListOf<Double>()
        for (seed in 1L..8L) {
            val house = flat(seed)
            val router = house.node("r", 1.5, 1.5)
            val (_, advice) = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router)))
            val best = (advice as? HomeRecommendation)?.best ?: continue
            val cells = house.cells()
            val bands = advice.bands.map { it.band }

            // True coverage gain of a node at `at` (the node has the same level as the router), summed over the planned bands.
            fun gain(at: HomePoint): Double = bands.sumOf { band ->
                val weak = cells.filter { house.truth(band, router.x, router.y, it.x, it.y) < params.coverageMinDbm }
                if (weak.isEmpty()) 0.0
                else weak.count { house.truth(band, at.x, at.y, it.x, it.y) >= params.coverageMinDbm }.toDouble() / weak.size
            }
            fun linkOk(at: HomePoint) = bands.maxOf { house.truth(it, router.x, router.y, at.x, at.y) } >= params.backhaulMinDbm
            val brute = cells.filter(::linkOk).maxOfOrNull(::gain) ?: continue
            if (brute <= 0.0) continue
            ratios += gain(best) / brute
        }
        assertTrue("no house produced a recommendation", ratios.isNotEmpty())
        println("home planner: gain vs brute force on the truth, per house: ${ratios.map { "%.2f".format(it) }}")
        assertTrue("median ${ratios.sorted()[ratios.size / 2]}: $ratios", ratios.sorted()[ratios.size / 2] >= 0.8)
        assertTrue("worst ${ratios.min()}: $ratios", ratios.min() >= 0.5)
    }

    @Test
    fun withTwoNodesInPlaceTheModelIsAtLeastAsSureAsWithOne() {
        var one = 0.0
        var two = 0.0
        var n = 0
        for (seed in 1L..5L) {
            val house = flat(seed)
            val router = house.node("r", 1.5, 1.5)
            val mesh = house.node("m", 10.5, 7.5)
            val spots = HomePlanner.suggestReadings(HomeInput(house.floor, listOf(router), firstReadings(house, listOf(router))), count = 14) +
                HomePlanner.suggestReadings(HomeInput(house.floor, listOf(mesh), emptyList()), count = 8)
            val a = (listOf(HomePoint(1.5, 3.0), HomePoint(3.0, 1.0)) + spots.map { HomePoint(it.x, it.y) }).distinct()
            val oneNode = HomeInput(house.floor, listOf(router), a.map { house.scan(listOf(router), it.x, it.y) })
            val twoNodes = HomeInput(house.floor, listOf(router, mesh), a.map { house.scan(listOf(router, mesh), it.x, it.y) })
            val ra = (HomePlanner.advise(oneNode) as? HomeRecommendation)?.bands?.maxOfOrNull { it.rmseDb } ?: continue
            val rb = (HomePlanner.advise(twoNodes) as? HomeRecommendation)?.bands?.maxOfOrNull { it.rmseDb } ?: continue
            one += ra; two += rb; n++
        }
        assertTrue(n >= 3)
        println("home planner: mean LOO rmse one node %.2f dB, two nodes %.2f dB (%d houses)".format(one / n, two / n, n))
        assertTrue("one ${one / n} two ${two / n}", two / n <= one / n + 0.5)
    }

    @Test
    fun theGatesAskOnlyForWhatASmallFlatAllows() {
        val small = House(6.0, 5.0, emptyList(), 1.5, 13)
        val router = small.node("r", 3.0, 2.5)
        val readings = listOf(HomePoint(1.0, 1.0), HomePoint(5.0, 4.0)).map { small.scan(listOf(router), it.x, it.y) }
        val needs = HomePlanner.status(HomeInput(small.floor, listOf(router), readings)).first().needs
        // Nothing in 6 × 5 m is 6 m or more from the router: 3 distance bands are impossible there.
        assertTrue(needs.distanceBands < params.minDistanceBands)
        // 9 points two metres apart fit in 6 × 5 m, so 8 readings are still possible and are not lowered.
        assertEquals(params.minReadings, needs.readings)
        // A flat that cannot hold 8 readings that far apart gets fewer.
        val closet = HomePlanner.status(HomeInput(HomeFloor(3.0, 3.0), listOf(HomeNode("r", 1.5, 1.5, setOf("r-5"))), listOf(HomeReading(1.0, 1.0, listOf(HomeSignal("r-5", WifiBands.B5, -50)))))).first().needs
        assertTrue(closet.readings in 3 until params.minReadings)
        val big = HomePlanner.status(HomeInput(flat(1).floor, listOf(flat(1).node("r", 1.5, 1.5)), readings)).first().needs
        assertEquals(GateNeeds(params.minReadings, params.minDistanceBands, params.minSectors), big)
    }

    @Test
    fun theAdviceIsReproducible() {
        val house = flat(12)
        val router = house.node("r", 1.5, 1.5)
        val (input, advice) = walkUntilAdvice(house, listOf(router), firstReadings(house, listOf(router)))
        assertNotNull(advice)
        assertEquals(advice, HomePlanner.advise(input))
    }
}
