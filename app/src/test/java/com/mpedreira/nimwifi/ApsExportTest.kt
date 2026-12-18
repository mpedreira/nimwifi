package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApsExportTest {
    private val day = 86_400_000L
    private val dec1 = 1_764_547_200_000L
    private val dec18 = dec1 + 17 * day

    private fun floor(id: String, mpu: Double?, scanTimes: List<Long> = emptyList()) = FloorExportSnapshot(
        id, "Planta $id", File("m.png"), "plan-$id", "img-$id", false, null,
        ProjectSnapshot(MapInfo("m.png", 1000, 600), mpu, scanTimes.map { ScanPoint(it, 10f, 10f, emptyList(), pointId = "p$it") }, emptyList(), emptyList())
    )

    private fun history(layout: ApLayout) = ApHistoryOps.initial(layout, "v1")

    @Test fun `no APs placed means no file`() {
        assertNull(ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05), null))))
        assertNull(ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05), history(ApLayout())))))
    }

    @Test fun `names, places in pixels and metres, router and radios are written`() {
        var l = ApLayoutOps.add(ApLayout(), 200f, 100f, name = "Router salón", router = true)
        l = ApLayoutOps.add(l, 600f, 300f, name = "Pasillo")
        l = ApLayoutOps.setBssids(l, "ap-2", listOf("AA:BB:CC:00:00:09"))
        l = ApLayoutOps.setConnection(l, "ap-2", ApMark.WIRED)
        val json = ApsExport.build("Casa.esx", 1_765_990_000_000L, listOf(ApsExport.FloorInput(floor("1", 0.05), history(l))))!!
        assertEquals("wiprober-aps", json["format"].asString)
        val f = json.getAsJsonArray("floors").single().asJsonObject
        assertFalse(f.getAsJsonObject("scale")["assumed"].asBoolean)
        val aps = f.getAsJsonArray("aps").map { it.asJsonObject }
        assertEquals(listOf("Router salón", "Pasillo"), aps.map { it["name"].asString })
        assertTrue(aps[0]["router"].asBoolean)
        assertTrue("the router is fixed by default", aps[0]["fixed"].asBoolean)
        assertFalse(aps[1]["fixed"].asBoolean)
        assertEquals("wired", aps[1]["connection"].asString)
        assertFalse(aps[0].has("connection"))
        assertEquals(10.0, aps[0]["xM"].asDouble, 0.001)
        assertEquals(15.0, aps[1]["yM"].asDouble, 0.001)
        assertEquals("aa:bb:cc:00:00:09", aps[1].getAsJsonArray("bssids").single().asString)
    }

    @Test fun `a floor without APs is left out and without a scale metres are marked as assumed`() {
        val l = ApLayoutOps.add(ApLayout(), 100f, 100f)
        val json = ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", null), history(l)), ApsExport.FloorInput(floor("2", 0.05), null)))!!
        val floors = json.getAsJsonArray("floors")
        assertEquals(1, floors.size())
        assertTrue(floors[0].asJsonObject.getAsJsonObject("scale")["assumed"].asBoolean)
    }

    @Test fun `each measurement lists the layout that was in force when it was taken and every version`() {
        val first = ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 100f, 100f, name = "Salón", router = true), 400f, 100f, name = "Cocina")
        var h = history(first)
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-2", 650f, 300f), dec18, "Cocina al fondo", "v2", dec18 + day)!!
        // Taken before the change, and taken after it: each gets its own layout under `aps`.
        val before = ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05, listOf(dec1 + day, dec1 + 2 * day)), h, dec1 + day)))!!
            .getAsJsonArray("floors").single().asJsonObject
        val after = ApsExport.build("b.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05, listOf(dec18 + day)), h, dec18 + day)))!!
            .getAsJsonArray("floors").single().asJsonObject
        assertEquals("v1", before["layoutVersionId"].asString)
        assertEquals(400.0, before.getAsJsonArray("aps")[1].asJsonObject["x"].asDouble, 0.001)
        assertFalse(before["layoutSpansChange"].asBoolean)
        assertEquals("v2", after["layoutVersionId"].asString)
        assertEquals(650.0, after.getAsJsonArray("aps")[1].asJsonObject["x"].asDouble, 0.001)
        // Both carry the whole history, with the ids that stay the same across versions and no invented date for the first.
        val versions = after.getAsJsonArray("versions").map { it.asJsonObject }
        assertEquals(listOf("v1", "v2"), versions.map { it["id"].asString })
        assertTrue(versions[0]["effectiveAt"].isJsonNull)
        assertEquals("2025-12-18T00:00:00Z", versions[1]["effectiveAt"].asString)
        assertEquals("Cocina al fondo", versions[1]["note"].asString)
        assertEquals(listOf("ap-1", "ap-2"), versions[1].getAsJsonArray("aps").map { it.asJsonObject["id"].asString })
    }

    @Test fun `a measurement that crosses a change is flagged instead of given one layout silently`() {
        var h = history(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true))
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-1", 200f, 200f), dec18, "", "v2", dec18 + day)!!
        val row = ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05, listOf(dec1 + 2 * day, dec18 + day)), h, dec1 + day)))!!
            .getAsJsonArray("floors").single().asJsonObject
        assertTrue(row["layoutSpansChange"].asBoolean)
        assertEquals("v2", row["layoutVersionId"].asString) // the one at its end, flagged: the reader resolves each observation by time
    }
}
