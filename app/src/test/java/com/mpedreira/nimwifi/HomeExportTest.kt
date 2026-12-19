package com.mpedreira.nimwifi

import com.google.gson.JsonObject
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeExportTest {
    private val scale = 0.05
    private val house = SimHouse(14.0, 9.0, listOf(SimWall(5.0, 0.0, 5.0, 6.0, 8.0)), 2.0, 61)
    private val router = house.node("router", 1.5, 1.5)
    private val map = MapInfo("m.png", (14.0 / scale).toInt(), (9.0 / scale).toInt())

    private fun scan(id: String, x: Double, y: Double, at: Long): ScanPoint {
        val nets = house.scan(listOf(router), x, y).signals.map { WifiNetworkInfo("Casa", it.bssid, it.rssi, if (it.band == "6") 6_055 else 5_180, "WPA2", emptyList(), "") }
        return ScanPoint(at, (x / scale).toFloat(), (y / scale).toFloat(), nets, pointId = id)
    }

    private fun floor(points: List<ScanPoint>, mpu: Double? = scale) = FloorExportSnapshot(
        "floor-1", "Planta 1", File("m.png"), "plan-1", "img-1", false, null,
        ProjectSnapshot(map, mpu, points, emptyList(), emptyList())
    )

    private val spots = listOf(1.5 to 3.0, 3.0 to 1.0, 4.0 to 4.0, 6.0 to 2.0, 8.0 to 5.0, 10.0 to 3.0, 12.0 to 7.0, 6.0 to 7.0, 9.0 to 8.0, 2.0 to 6.0)
    private val session = HomeSession(
        ssid = "Casa", step = HomeStep.MEASURE,
        nodes = listOf(HomeNodeMark("router", (1.5 / scale).toFloat(), (1.5 / scale).toFloat(), router.bssids.toList()))
    )

    private fun points() = listOf(scan(HomeFlow.NODE_PREFIX + "router-30-30", 1.5, 1.5, 1)) +
        spots.mapIndexed { i, (x, y) -> scan("${HomeFlow.RING_PREFIX}$i-$i", x, y, 10L + i) } + scan("libre-1", 7.0, 4.0, 99)

    @Test
    fun aProjectThatNeverUsedHomeModeHasNoFile() {
        assertNull(HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(points()), null, null))))
        assertNull(HomeExport.build("a.esx", 0, emptyList()))
    }

    @Test
    fun theFileNamesTheNetworkTheNodesAndTellsHomePointsFromFreeOnes() {
        val meta = MeasurementMeta("m1", "Con el nodo", createdAt = 1_765_988_160_000L, note = "movido al pasillo")
        val json = HomeExport.build("Casa-1.esx", 1_765_990_000_000L, listOf(HomeExport.FloorInput(floor(points()), session, meta)))!!
        assertEquals("wiprober-home", json["format"].asString)
        assertEquals(1, json["version"].asInt)
        assertEquals("Casa-1.esx", json["esxFile"].asString)
        val f = json.getAsJsonArray("floors").single().asJsonObject
        assertEquals("plan-1", f["floorPlanId"].asString)
        assertEquals("Casa", f["network"].asString)
        assertEquals("Con el nodo", f.getAsJsonObject("measurement")["name"].asString)
        assertEquals("movido al pasillo", f.getAsJsonObject("measurement")["note"].asString)
        assertEquals("2025-12-17T16:16:00.000Z", f.getAsJsonObject("measurement")["startedAt"].asString)
        val node = f.getAsJsonArray("nodes").single().asJsonObject
        assertEquals("router", node["id"].asString)
        assertEquals(1.5, node["xM"].asDouble, 0.01)
        assertTrue(node.getAsJsonArray("bssids").size() == 2)
        // Kinds: the router's scan is a node point, the rings are home points, the free point is not listed.
        val kinds = f.getAsJsonArray("points").associate { it.asJsonObject["pointId"].asString to it.asJsonObject["kind"].asString }
        assertEquals("node", kinds[HomeFlow.NODE_PREFIX + "router-30-30"])
        assertEquals(spots.size, kinds.values.count { it == "ring" })
        assertFalse("libre-1" in kinds)
    }

    @Test
    fun theRecommendationIsWhatThePlannerSaysFromThatMeasurementAndItsLayout() {
        val json = HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(points()), session, null)))!!
        val rec = json.getAsJsonArray("floors").single().asJsonObject.getAsJsonObject("recommendation")
        assertNotNull(rec)
        assertTrue(rec["state"].asString in setOf("recommended", "notNeeded", "noGain"))
        if (rec["state"].asString == "recommended") {
            assertTrue(rec.getAsJsonObject("best")["xM"].asDouble in 0.0..14.0)
            assertTrue(rec["zoneCells"].asInt > 0)
        }
        val bands = rec.getAsJsonArray("bands").map { it.asJsonObject }
        assertTrue(bands.isNotEmpty())
        assertTrue(bands.all { it["confidence"].asString in setOf("good", "medium", "low") && it["coveredAfterPct"].asDouble >= it["coveredBeforePct"].asDouble - 1e-9 })
    }

    @Test
    fun withTooFewReadingsItSaysSoAndNeverInventsARecommendation() {
        val few = listOf(scan(HomeFlow.NODE_PREFIX + "router-30-30", 1.5, 1.5, 1), scan("${HomeFlow.RING_PREFIX}0-0", 3.0, 1.0, 2))
        val rec = HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(few), session, null)))!!
            .getAsJsonArray("floors").single().asJsonObject.getAsJsonObject("recommendation")
        assertEquals("needMoreReadings", rec["state"].asString)
        assertFalse(rec.has("best"))
        // No network chosen yet, or no node known: nothing to recommend.
        val none = HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(few), HomeSession(), null)))
        assertTrue(none == null || none.getAsJsonArray("floors").single().asJsonObject["recommendation"].isJsonNull)
    }

    @Test
    fun aSkippedScaleIsSaidAndTheLimitsTravelInPixels() {
        val limited = session.copy(outline = listOf(HomeSpot(0f, 0f), HomeSpot(100f, 0f), HomeSpot(0f, 100f)), holes = listOf(listOf(HomeSpot(10f, 10f), HomeSpot(20f, 10f), HomeSpot(10f, 20f))))
        val f = HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(points(), mpu = null), limited, null)))!!
            .getAsJsonArray("floors").single().asJsonObject
        assertTrue(f.getAsJsonObject("scale")["assumed"].asBoolean)
        assertTrue(f.getAsJsonObject("scale")["metersPerUnit"].isJsonNull)
        val limits: JsonObject = f.getAsJsonObject("limits")
        assertEquals(3, limits.getAsJsonArray("outline").size())
        assertEquals(1, limits.getAsJsonArray("holes").size())
        // Without limits drawn the field is null: the guess is the analysis tool's to make or not.
        val plain = HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(points()), session, null)))!!
        assertTrue(plain.getAsJsonArray("floors").single().asJsonObject["limits"].isJsonNull)
    }

    @Test
    fun theLayoutSavedWithAMeasurementWinsOverTheLiveSession() {
        val old = MeasurementMeta("m0", "Antes", createdAt = 1L, nodes = listOf(MeasurementNode("router", 10f, 10f, listOf("aa:bb:cc:dd:ee:01"))))
        val f = HomeExport.build("a.esx", 0, listOf(HomeExport.FloorInput(floor(points()), session, old)))!!.getAsJsonArray("floors").single().asJsonObject
        assertEquals(listOf("aa:bb:cc:dd:ee:01"), f.getAsJsonArray("nodes").single().asJsonObject.getAsJsonArray("bssids").map { it.asString })
    }

    @Test
    fun aReconfigurationIsExportedAsItWasSavedWithItsForecastAndItsVerdict() {
        val reconfig = SavedReconfig(
            at = 1_765_990_000_000L, apId = "ap-2", fromX = 90f, fromY = 80f, toX = 300f, toY = 160f, toXM = 4.65, toYM = 8.0,
            bands = listOf(SavedBandOutcome("5", 57.1, 62.0, 80.0)), regressions = listOf("6"), confidence = "medium", gainPoints = 7.5, linkDbm = -58.0,
            backhaul = "estimated", used = PlanningParams(profile = "balanced", weights = mapOf("5" to 40), connection = "wireless", backhaulMinDbm = -62, coverageMinDbm = -67, bands = listOf("5")),
            predictions = listOf(SavedPredictedPoint(3.0, 4.0, "5", -70, -62)), status = "validated", baselineId = "m1", movedAt = 1_765_990_100_000L,
            validation = SavedValidation(1_765_991_000_000L, "keep_new", "improved", 6.0, 12, 1,
                listOf(SavedValidationBand("5", 100.0, 12, 58.0, 75.0, 4.2)), listOf(SavedPredictedVsReal("5", 10, 1.5, 80.0, 75.0)), "keep")
        )
        val withIt = session.copy(intent = HomeIntent.RECONFIGURE, reconfig = reconfig)
        val f = HomeExport.build("a.esx", 1_765_992_000_000L, listOf(HomeExport.FloorInput(floor(points()), withIt, null)))!!
            .getAsJsonArray("floors").single().asJsonObject
        val r = f.getAsJsonObject("reconfiguration")
        assertTrue(r["experimental"].asBoolean)
        assertEquals("saved", r["source"].asString)
        assertEquals("ap-2", r["apId"].asString)
        assertEquals(4.65, r.getAsJsonObject("proposed")["xM"].asDouble, 0.001)
        assertEquals("balanced", r.getAsJsonObject("params")["profile"].asString)
        assertEquals(80.0, r.getAsJsonArray("estimated")[0].asJsonObject["coveredAfterPct"].asDouble, 0.001)
        assertEquals(-62, r.getAsJsonArray("predictions")[0].asJsonObject["predictedAfterDbm"].asInt)
        val v = r.getAsJsonObject("validation")
        assertEquals("keep", v["decision"].asString)
        assertEquals(75.0, v.getAsJsonArray("measured")[0].asJsonObject["afterCoveredPct"].asDouble, 0.001)
        assertEquals(1.5, v.getAsJsonArray("forecastVsMeasured")[0].asJsonObject["meanErrorDb"].asDouble, 0.001)
        // No reconfiguration: the key is null, nothing else changes.
        val without = HomeExport.build("a.esx", 1L, listOf(HomeExport.FloorInput(floor(points()), session, null)))!!.getAsJsonArray("floors").single().asJsonObject
        assertTrue(without["reconfiguration"].isJsonNull)
    }

    @Test
    fun theNodesOfAMeasurementAreTheApsOfTheInventoryInForceThenNotACopySavedApart() {
        val day = 86_400_000L
        val first = ApLayoutOps.setBssids(ApLayoutOps.add(ApLayout(), 100f, 100f, name = "Salón", router = true), "ap-1", listOf("aa:00:00:00:00:01"))
        var h = ApHistoryOps.initial(first, "v1")
        // The router is moved later, in a new version of the layout: a measurement taken before keeps the old place.
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-1", 500f, 500f), 1_700_000_000_000L + 10 * day, "", "v2", 1_700_000_000_000L + 20 * day)!!
        val old = MeasurementMeta("m1", "Antes", createdAt = 1_700_000_000_000L + day, note = "", nodes = listOf(MeasurementNode("router", 1f, 1f, listOf("zz:00"))))
        val f = floor(listOf(ScanPoint(1_700_000_000_000L + 2 * day, 10f, 10f, emptyList(), pointId = "p1")))
        val row = HomeExport.build("a.esx", 1L, listOf(HomeExport.FloorInput(f, session, old, h)))!!.getAsJsonArray("floors").single().asJsonObject
        val node = row.getAsJsonArray("nodes").single().asJsonObject
        assertEquals("ap-1", node["id"].asString)
        assertEquals(100.0, node["x"].asDouble, 0.001) // in force when it was taken, not the place it has now
        assertEquals("aa:00:00:00:00:01", node.getAsJsonArray("bssids").single().asString)
        // Without an inventory the copy saved with the measurement still serves (projects from before).
        val legacy = HomeExport.build("a.esx", 1L, listOf(HomeExport.FloorInput(f, session, old)))!!.getAsJsonArray("floors").single().asJsonObject
        assertEquals("router", legacy.getAsJsonArray("nodes").single().asJsonObject["id"].asString)
    }
}
