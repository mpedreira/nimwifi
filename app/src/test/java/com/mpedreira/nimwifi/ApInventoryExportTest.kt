package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApInventoryExportTest {
    private val registry = OuiRegistry(mapOf("004096" to "Cisco Systems, Inc"))
    private val a = "00:40:96:00:00:01"
    private val b = "00:40:96:00:00:02"
    private val c = "00:11:22:00:00:03"

    private fun net(bssid: String, level: Int = -60, ssid: String = "Casa") =
        WifiNetworkInfo(ssid, bssid, level, 5_180, "WPA2", emptyList(), "")

    private fun floor(vararg heard: Pair<String, Int>) = FloorExportSnapshot(
        "1", "Planta 1", File("m.png"), "plan-1", "img-1", false, null,
        ProjectSnapshot(
            MapInfo("m.png", 1000, 600), 0.05,
            listOf(ScanPoint(1_765_000_000_000L, 10f, 10f, heard.map { net(it.first, it.second) }, pointId = "p1")),
            emptyList(), emptyList()
        )
    )

    private fun build(captures: List<ApInventoryExport.Capture>, history: ApHistory? = null) =
        ApInventoryExport.build(1_766_000_000_000L, captures, mapOf("1" to history), ApDirectory.EMPTY, registry)

    private fun radios(json: com.google.gson.JsonObject) =
        json.getAsJsonArray("floors").single().asJsonObject.getAsJsonArray("radios").associate { it.asJsonObject["bssid"].asString to it.asJsonObject }

    @Test fun `no scans means no file`() {
        val empty = floor().let { it.copy(survey = it.survey.copy(scanPoints = emptyList())) }
        assertNull(build(listOf(ApInventoryExport.Capture("P-202612010900", null, listOf(empty)))))
    }

    @Test fun `each radio carries its OUI and the manufacturer, unknown ones have none`() {
        val json = build(listOf(ApInventoryExport.Capture("P-1", 1L, listOf(floor(a to -50, c to -70)))))!!
        assertEquals("wiprober-ap-inventory", json["format"].asString)
        val r = radios(json)
        assertEquals("004096", r.getValue(a)["oui"].asString)
        assertEquals("Cisco Systems, Inc", r.getValue(a)["vendor"].asString)
        assertEquals("oui", r.getValue(a)["vendorSource"].asString)
        assertEquals("001122", r.getValue(c)["oui"].asString)
        assertTrue(r.getValue(c)["vendor"].isJsonNull)
        assertFalse(r.getValue(a)["locallyAdministered"].asBoolean)
    }

    @Test fun `a locally administered address is flagged and gets no vendor from its OUI`() {
        val virtual = "02:40:96:00:00:09"
        val r = radios(build(listOf(ApInventoryExport.Capture("P-1", 1L, listOf(floor(virtual to -55)))))!!)
        assertTrue(r.getValue(virtual)["locallyAdministered"].asBoolean)
        assertTrue(r.getValue(virtual)["vendor"].isJsonNull)
    }

    @Test fun `it says in which captures each radio was heard and what appeared or disappeared`() {
        val json = build(listOf(
            ApInventoryExport.Capture("P-202612010900", 1L, listOf(floor(a to -50, b to -60))),
            ApInventoryExport.Capture("P-202612181000", 2L, listOf(floor(a to -48, c to -65)))
        ))!!
        val r = radios(json)
        assertEquals(listOf("P-202612010900", "P-202612181000"), r.getValue(a).getAsJsonArray("seenIn").map { it.asJsonObject["capture"].asString })
        assertEquals("P-202612010900", r.getValue(b)["lastSeenIn"].asString)
        assertEquals("P-202612181000", r.getValue(c)["firstSeenIn"].asString)
        assertEquals(-48, r.getValue(a).getAsJsonArray("seenIn")[1].asJsonObject["bestRssi"].asInt)

        val changes = json.getAsJsonArray("floors").single().asJsonObject.getAsJsonArray("changes").map { it.asJsonObject }
        assertTrue(changes[0]["first"].asBoolean)
        assertEquals(listOf(a, b), changes[0].getAsJsonArray("appeared").map { it.asString })
        assertFalse(changes[1]["first"].asBoolean)
        assertEquals(listOf(c), changes[1].getAsJsonArray("appeared").map { it.asString })
        assertEquals(listOf(b), changes[1].getAsJsonArray("disappeared").map { it.asString })
    }

    @Test fun `a sighting names the placed AP that owns the radio`() {
        var layout = ApLayoutOps.add(ApLayout(), 100f, 100f, name = "Salón", router = true)
        layout = ApLayoutOps.setBssids(layout, "ap-1", listOf(a))
        val json = build(listOf(ApInventoryExport.Capture("P-1", 1L, listOf(floor(a to -50, b to -60)))), ApHistoryOps.initial(layout, "v1"))!!
        val r = radios(json)
        val seen = r.getValue(a).getAsJsonArray("seenIn").single().asJsonObject
        assertEquals("Salón", seen["apName"].asString)
        assertEquals("ap-1", seen["apId"].asString)
        assertFalse(r.getValue(b).getAsJsonArray("seenIn").single().asJsonObject.has("apName"))
    }
}
