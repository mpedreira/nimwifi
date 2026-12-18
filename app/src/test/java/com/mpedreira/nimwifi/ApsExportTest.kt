package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApsExportTest {
    private fun floor(id: String, mpu: Double?) = FloorExportSnapshot(
        id, "Planta $id", File("m.png"), "plan-$id", "img-$id", false, null,
        ProjectSnapshot(MapInfo("m.png", 1000, 600), mpu, emptyList(), emptyList(), emptyList())
    )

    @Test fun `no APs placed means no file`() {
        assertNull(ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05), null))))
        assertNull(ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", 0.05), ApLayout()))))
    }

    @Test fun `names, places in pixels and metres, router and radios are written`() {
        var l = ApLayoutOps.add(ApLayout(), 200f, 100f, name = "Router salón", router = true)
        l = ApLayoutOps.add(l, 600f, 300f, name = "Pasillo")
        l = ApLayoutOps.setBssids(l, "ap-2", listOf("AA:BB:CC:00:00:09"))
        l = ApLayoutOps.setConnection(l, "ap-2", ApMark.WIRED)
        val json = ApsExport.build("Casa.esx", 1_765_990_000_000L, listOf(ApsExport.FloorInput(floor("1", 0.05), l)))!!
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
        val json = ApsExport.build("a.esx", 0, listOf(ApsExport.FloorInput(floor("1", null), l), ApsExport.FloorInput(floor("2", 0.05), null)))!!
        val floors = json.getAsJsonArray("floors")
        assertEquals(1, floors.size())
        assertTrue(floors[0].asJsonObject.getAsJsonObject("scale")["assumed"].asBoolean)
    }
}
