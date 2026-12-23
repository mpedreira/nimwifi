package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossFloorApsTest {
    private fun net(bssid: String, level: Int) = WifiNetworkInfo("Casa", bssid, level, 5_180, "WPA2", emptyList(), "")
    private fun scan(id: String, vararg nets: WifiNetworkInfo) = ScanPoint(10L, 1f, 1f, nets.toList(), pointId = id)
    private fun history(vararg aps: ApMark) = ApHistoryOps.initial(ApLayout(aps.toList()), "v1")
    private fun ap(id: String, vararg bssids: String) = ApMark(id, "AP $id", 0f, 0f, bssids = bssids.toList())

    private val down = CrossFloorAps.FloorInput(
        "f0", "Ground", listOf(scan("a", net("aa:aa:aa:aa:aa:01", -40), net("bb:bb:bb:bb:bb:01", -80))), history(ap("ap-1", "aa:aa:aa:aa:aa:01"))
    )
    private val up = CrossFloorAps.FloorInput(
        "f1", "Upstairs",
        listOf(scan("b", net("aa:aa:aa:aa:aa:01", -65), net("bb:bb:bb:bb:bb:01", -45)), scan("c", net("aa:aa:aa:aa:aa:01", -72))),
        history(ap("ap-2", "bb:bb:bb:bb:bb:01"))
    )

    @Test fun `an AP of another floor is heard with its best level and its points`() {
        val report = CrossFloorAps.of(listOf(down, up)).first { it.floorId == "f1" }
        val heard = report.heard.single()
        assertEquals("f0", heard.apFloorId)
        assertEquals("ap-1", heard.apId)
        assertEquals(-65, heard.bestDbm)
        assertEquals(2, heard.points)
        assertEquals(2, report.points)
    }

    @Test fun `the own APs of a floor are not another floor's`() {
        val report = CrossFloorAps.of(listOf(down, up)).first { it.floorId == "f0" }
        // Ground hears the upstairs AP at -80, above the default minimum, and never its own.
        assertTrue(report.heard.none { it.apId == "ap-1" })
        assertEquals("ap-2", report.heard.single().apId)
    }

    @Test fun `readings below the minimum level are left out`() {
        val report = CrossFloorAps.of(listOf(down, up), minDbm = -75).first { it.floorId == "f0" }
        assertTrue(report.heard.isEmpty())
    }

    @Test fun `without the radios of any AP nothing can be told`() {
        val bare = listOf(down.copy(history = null), up.copy(history = null))
        assertFalse(CrossFloorAps.available(bare))
        assertTrue(CrossFloorAps.of(bare).all { it.heard.isEmpty() })
    }

    @Test fun `a single floor has nothing to compare`() {
        assertTrue(CrossFloorAps.of(listOf(down)).isEmpty())
    }
}
