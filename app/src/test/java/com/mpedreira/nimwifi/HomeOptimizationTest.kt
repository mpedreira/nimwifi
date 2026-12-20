package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wi-Fi optimization profiles, the connection mode, 2.4 GHz and the single place the parameters come from. */
class HomeOptimizationTest {
    private val long = { seed: Long, b24: Boolean ->
        SimHouse(30.0, 8.0, listOf(SimWall(10.0, 0.0, 10.0, 8.0, 7.0), SimWall(20.0, 0.0, 20.0, 8.0, 7.0)), 2.0, seed, withB24 = b24)
    }

    /** Measures the way a user following the app would, until it can advise (or gives up). */
    private fun advise(house: SimHouse, params: HomeParams, bands: Set<String> = house.physics.keys): HomeAdvice {
        val router = house.node("r", 1.5, 4.0)
        var readings = listOf(house.scan(listOf(router), 2.5, 4.0, bands))
        var advice: HomeAdvice = HomePlanner.advise(HomeInput(house.floor, listOf(router), readings, params))
        var rounds = 0
        while (advice is NeedMoreReadings && rounds++ < 8) {
            val input = HomeInput(house.floor, listOf(router), readings, params)
            readings = readings + HomePlanner.suggestReadings(input).map { house.scan(listOf(router), it.x, it.y, bands) }
            advice = HomePlanner.advise(HomeInput(house.floor, listOf(router), readings, params))
        }
        return advice
    }

    private fun effective(profile: OptimizationProfile = OptimizationProfile.BALANCED, connection: ConnectionMode = ConnectionMode.WIRELESS_MESH, band: String = "", min: Int = -62) =
        EffectiveHomeParams.from(SurveyGuideSettings(), WifiOptimization(profile, connection, band, min))

    // --- Profiles and weights -------------------------------------------------------------------

    @Test
    fun theThreeProfilesHaveTheAgreedWeightsAndBalancedIsTheDefault() {
        assertEquals(mapOf("2.4" to 80, "5" to 15, "6" to 5), OptimizationProfile.SMART_HOME.weights)
        assertEquals(mapOf("2.4" to 30, "5" to 40, "6" to 30), OptimizationProfile.BALANCED.weights)
        assertEquals(mapOf("2.4" to 10, "5" to 40, "6" to 50), OptimizationProfile.HIGH_PERFORMANCE.weights)
        OptimizationProfile.entries.forEach { assertEquals(100, it.weights.values.sum()) }
        assertEquals(OptimizationProfile.BALANCED, OptimizationProfile.DEFAULT)
        assertEquals(OptimizationProfile.BALANCED, OptimizationProfile.of("nonsense"))
        assertEquals(ConnectionMode.WIRELESS_MESH, ConnectionMode.DEFAULT)
    }

    @Test
    fun aBandThatCannotBeUsedLeavesItsShareToTheOthers() {
        val w = BandWeights.normalized(OptimizationProfile.BALANCED.weights, listOf("5", "6"))
        assertEquals(0.571, w.getValue("5"), 0.001)
        assertEquals(0.429, w.getValue("6"), 0.001)
        assertEquals(1.0, w.values.sum(), 1e-9)
        assertEquals(mapOf("5" to 1.0), BandWeights.normalized(OptimizationProfile.SMART_HOME.weights, listOf("5")))
        // Without weights every usable band counts the same; nothing usable, nothing to weigh.
        assertEquals(0.5, BandWeights.normalized(emptyMap(), listOf("5", "6")).getValue("5"), 1e-9)
        assertTrue(BandWeights.normalized(OptimizationProfile.BALANCED.weights, emptyList()).isEmpty())
    }

    @Test
    fun theEffectiveParametersComeFromTheSettingsAndLeaveTheSignalThresholdsAlone() {
        val guide = SurveyGuideSettings(profile = SignalProfile.DATA.id)
        val p = EffectiveHomeParams.from(guide, WifiOptimization(OptimizationProfile.HIGH_PERFORMANCE, ConnectionMode.WIRELESS_MESH, "", -60))
        assertEquals(WifiBands.ORDER, p.bands)
        assertEquals(SignalProfile.DATA.primaryDbm, p.coverageMinDbm) // the PDA / voice / data thresholds are untouched
        assertEquals(-60, p.backhaulMinDbm)
        assertNull(p.backhaulBand)
        assertFalse(p.newNodeWired)
        assertEquals("high_performance", p.profileId)
        assertEquals(OptimizationProfile.HIGH_PERFORMANCE.weights, p.bandWeights)
        assertTrue(EffectiveHomeParams.from(guide, WifiOptimization(connection = ConnectionMode.WIRED)).newNodeWired)
        assertEquals(-59, EffectiveHomeParams.from(guide, WifiOptimization(connection = ConnectionMode.UNKNOWN)).backhaulMinDbm) // -62 plus the margin
        assertEquals("6", EffectiveHomeParams.from(guide, WifiOptimization(backhaulBand = "6")).backhaulBand)
        val used = EffectiveHomeParams.used(p)
        assertEquals(listOf("2.4", "5", "6"), used.bands)
        assertEquals("high_performance", used.profile)
    }

    // --- 2.4 GHz in the planning ----------------------------------------------------------------

    @Test
    fun twoPointFourIsPlannedWithItsOwnModelAndTheWeightsAreNormalisedOverTheBandsHeard() {
        val house = long(3, true)
        val advice = advise(house, effective()) as HomeRecommendation
        assertEquals(setOf("2.4", "5", "6"), advice.bands.map { it.band }.toSet().intersect(setOf("2.4", "5", "6")) .let { it })
        assertEquals(100.0, advice.bands.sumOf { it.weightPct }, 0.01)
        assertEquals("balanced", advice.used.profile)
        assertTrue(advice.bands.all { it.coveredBeforePct in 0.0..100.0 && it.coveredAfterPct >= it.coveredBeforePct - 1e-9 })
    }

    @Test
    fun aBandNobodyHearsIsExcludedAndTheOthersShareItsWeight() {
        val house = long(4, true)
        val advice = advise(house, effective(), bands = setOf("5", "6")) as HomeRecommendation
        assertEquals(listOf("2.4"), advice.notHeard)
        assertEquals(100.0, advice.bands.sumOf { it.weightPct }, 0.01)
        assertEquals(57.1, advice.bands.single { it.band == "5" }.weightPct, 0.2)
    }

    @Test
    fun whenTheBandThatMattersMostWasNotHeardTheRecommendationSaysSo() {
        val house = long(5, true)
        // Smart Home cares about 2.4 GHz above all: with only 5 and 6 GHz heard the result is less sure, and says why.
        val smart = advise(house, effective(OptimizationProfile.SMART_HOME), bands = setOf("5", "6")) as HomeRecommendation
        assertEquals("2.4", smart.priorityBandMissing)
        val balanced = advise(long(6, true), effective(OptimizationProfile.BALANCED)) as HomeRecommendation
        assertNull(balanced.priorityBandMissing)
    }

    @Test
    fun theProfileOnlyChangesWhatWeighsNotWhatIsMeasured() {
        val smart = advise(long(7, true), effective(OptimizationProfile.SMART_HOME)) as HomeRecommendation
        val perf = advise(long(7, true), effective(OptimizationProfile.HIGH_PERFORMANCE)) as HomeRecommendation
        // The same readings: the same bands and the same coverage today; only the weights (and maybe the spot) differ.
        assertEquals(smart.bands.map { it.band }, perf.bands.map { it.band })
        assertEquals(smart.bands.map { it.coveredBeforePct }, perf.bands.map { it.coveredBeforePct })
        assertEquals(80.0, smart.bands.single { it.band == "2.4" }.weightPct, 0.01)
        assertEquals(10.0, perf.bands.single { it.band == "2.4" }.weightPct, 0.01)
        // Weighing 5 and 6 GHz more can only give them at least as much coverage as weighing them little.
        if (smart.best != null && perf.best != null) {
            assertTrue(perf.bands.single { it.band == "6" }.coveredAfterPct >= smart.bands.single { it.band == "6" }.coveredAfterPct - 1e-9)
        }
    }

    // --- Connection mode and backhaul -----------------------------------------------------------

    @Test
    fun aWiredNodeHasNoWirelessConstraintAndTheNoteSaysItNeedsEthernet() {
        val wired = advise(long(8, true), effective(connection = ConnectionMode.WIRED)) as HomeRecommendation
        val wireless = advise(long(8, true), effective()) as HomeRecommendation
        assertEquals(BackhaulNote.WIRED_NEEDS_ETHERNET, wired.backhaul)
        assertNull("no wireless link is estimated for a wired node", wired.linkDbm)
        assertEquals(BackhaulNote.ESTIMATED, wireless.backhaul)
        // Without the constraint it can cover at least as much as with it.
        assertTrue(wired.bands.sumOf { it.coveredAfterPct } >= wireless.bands.sumOf { it.coveredAfterPct } - 1e-9)
    }

    @Test
    fun anUnknownTopologyIsPlannedSaferAndNeverPresentedAsConfirmed() {
        val unknown = advise(long(9, true), effective(connection = ConnectionMode.UNKNOWN)) as HomeRecommendation
        assertEquals(BackhaulNote.UNKNOWN_NOT_CONFIRMED, unknown.backhaul)
        unknown.linkDbm?.let { assertTrue("the safer margin holds: $it", it >= -62 + EffectiveHomeParams.UNKNOWN_MARGIN_DB - 1e-9) }
        assertEquals(BackhaulNote.MIXED_ASSUMED_WIRELESS, (advise(long(9, true), effective(connection = ConnectionMode.MIXED)) as HomeRecommendation).backhaul)
    }

    @Test
    fun aBackhaulBandWithoutReadingsIsNeverReplacedByAnotherOne() {
        // 6 GHz chosen for the backhaul but only 2.4 and 5 GHz were heard: no recommendation, and it says why.
        val advice = advise(long(10, true), effective(band = "6"), bands = setOf("2.4", "5")) as HomeRecommendation
        assertEquals(BackhaulNote.BAND_WITHOUT_DATA, advice.backhaul)
        assertNull(advice.best)
    }

    @Test
    fun automaticBackhaulLeavesOutTwoPointFourUnlessItIsChosen() {
        val onlyB24 = setOf("2.4")
        // A long, walled building so that 2.4 GHz does not cover everything and a node is needed.
        val walls = (1..6).map { SimWall(it * 10.0, 0.0, it * 10.0, 8.0, 9.0) }
        fun building(seed: Long) = SimHouse(70.0, 8.0, walls, 2.0, seed, withB24 = true)
        val demanding = effective().copy(coverageMinDbm = -50) // a high bar so that 2.4 GHz alone does not cover it all
        val auto = advise(building(11), demanding, bands = onlyB24) as HomeRecommendation
        assertTrue("a node is needed in this building", auto.needed)
        assertEquals(BackhaulNote.BAND_WITHOUT_DATA, auto.backhaul) // 5 and 6 GHz are the candidates and nothing was heard there
        assertNull(auto.best)
        val chosen = advise(building(11), effective(band = "2.4").copy(coverageMinDbm = -50), bands = onlyB24) as HomeRecommendation
        assertTrue(chosen.backhaul != BackhaulNote.BAND_WITHOUT_DATA)
    }

    // --- A gain in one band does not hide a loss in another -------------------------------------

    @Test
    fun aSeriousLossInOneBandIsWarnedEvenWhenAnotherBandImproved() {
        fun scan(id: String, at: Long, b24: Int, b5: Int) = MeshScan(id, 1.0 + (id.hashCode() and 0xff) * 10.0, 1.0, at,
            listOf(HomeSignal("r-24", "2.4", b24), HomeSignal("r-5", "5", b5)))
        val ids = (1..6).map { "p$it" }
        val before = MeshSet(ids.map { scan(it, 1, -55, -80) })
        val after = MeshSet(ids.map { scan(it, 2, -85, -55) }) // 5 GHz gained everywhere, 2.4 GHz lost everywhere
        val r = MeshComparison.compare(before, after)
        assertEquals(listOf("2.4", "5"), r.bands.map { it.band })
        assertTrue(ComparisonWarning.BAND_REGRESSION in r.warnings)
        val calm = MeshComparison.compare(before, MeshSet(ids.map { scan(it, 2, -56, -55) }))
        assertFalse(ComparisonWarning.BAND_REGRESSION in calm.warnings)
    }

    // --- Mixed: how the new AP connects; and bands the phone cannot scan -------------------------------

    @Test
    fun inMixedTheNewApIsPlannedAsWirelessUntilTheUserSaysHowItWillConnect() {
        val house = long(12, true)
        val mixed = effective(connection = ConnectionMode.MIXED)
        assertEquals(BackhaulNote.MIXED_ASSUMED_WIRELESS, (advise(house, mixed) as HomeRecommendation).backhaul)
        // Said wired: no wireless link is required and the place needs Ethernet.
        val wired = advise(long(12, true), mixed.copy(newNodeWired = true, connectionChosen = true)) as HomeRecommendation
        assertEquals(BackhaulNote.WIRED_NEEDS_ETHERNET, wired.backhaul)
        assertNull(wired.linkDbm)
        // Said wireless: the link is estimated and no longer called an assumption.
        val wireless = advise(long(12, true), mixed.copy(newNodeWired = false, connectionChosen = true)) as HomeRecommendation
        assertEquals(BackhaulNote.ESTIMATED, wireless.backhaul)
    }

    @Test
    fun aBandThePhoneCannotScanIsToldApartFromOneThatWasNotDetected() {
        val house = long(13, true)
        // 6 GHz is not supported by the phone; 2.4 GHz is supported but nobody heard it in this run.
        val p = effective().copy(unsupportedBands = setOf("6"))
        val advice = advise(house, p, bands = setOf("5")) as HomeRecommendation
        assertEquals(listOf("6"), advice.unsupported)
        assertEquals(listOf("2.4"), advice.notHeard)
        assertEquals(100.0, advice.bands.sumOf { it.weightPct }, 0.01)
        // Without the declaration, 6 GHz would just be «not detected».
        val plain = advise(long(13, true), effective(), bands = setOf("5")) as HomeRecommendation
        assertTrue(plain.unsupported.isEmpty())
        assertEquals(listOf("2.4", "6"), plain.notHeard)
    }

    @Test
    fun theRadiosOfAnotherNetworkOfTheSameApDoNotChangeWhatIsPlannedForThisOne() {
        val h = long(14, true)
        val router = h.node("r", 1.5, 4.0)
        val spots = listOf(2.5 to 4.0, 6.0 to 2.0, 9.0 to 6.0, 12.0 to 3.0, 15.0 to 5.0, 18.0 to 2.5, 21.0 to 6.0, 24.0 to 4.0, 27.0 to 3.0, 4.0 to 6.0, 11.0 to 5.0, 20.0 to 4.5)
        val readings = spots.map { h.scan(listOf(router), it.first, it.second) }
        // The same AP also broadcasts a guest network: its radios are in the AP's list, but the readings of THIS network never contain them.
        val withGuest = router.copy(bssids = router.bssids + setOf("r-guest-2.4", "r-guest-5", "r-guest-6"))
        val p = effective()
        val plain = HomePlanner.advise(HomeInput(h.floor, listOf(router), readings, p))
        val both = HomePlanner.advise(HomeInput(h.floor, listOf(withGuest), readings, p))
        assertEquals(plain::class, both::class)
        if (plain is HomeRecommendation && both is HomeRecommendation) {
            assertEquals(plain.best, both.best)
            assertEquals(plain.bands.map { it.coveredBeforePct }, both.bands.map { it.coveredBeforePct })
            assertEquals(plain.bands.map { it.weightPct }, both.bands.map { it.weightPct })
        }
        assertEquals(HomePlanner.status(HomeInput(h.floor, listOf(router), readings, p)).map { it.readings },
            HomePlanner.status(HomeInput(h.floor, listOf(withGuest), readings, p)).map { it.readings })
    }
}
