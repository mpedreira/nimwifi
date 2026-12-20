package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A level of 0 is «no reading», not a 0 dBm signal: it must not be ranked, listed or called a good signal. */
class NoSignalLevelTest {
    private fun net(ssid: String, bssid: String, level: Int) = WifiNetworkInfo(ssid, bssid, level, 5_180, "WPA2", emptyList(), "")

    @Test fun `only a negative level is a signal`() {
        assertTrue(net("a", "aa:00:00:00:00:01", -1).hasSignal())
        assertTrue(net("a", "aa:00:00:00:00:01", -90).hasSignal())
        assertFalse(net("a", "aa:00:00:00:00:01", 0).hasSignal())
        assertFalse(net("a", "aa:00:00:00:00:01", 5).hasSignal())
    }

    @Test fun `a foreign radio with level 0 is not listed and never the best`() {
        val layout = ApLayoutOps.setBssids(ApLayoutOps.add(ApLayout(), 0f, 0f), "ap-1", listOf("aa:00:00:00:00:01"))
        val history = ApHistoryOps.initial(layout, "v1")
        val scans = listOf(
            ScanPoint(1, 10f, 10f, listOf(net("Vecino", "cc:00:00:00:00:01", 0), net("Otro", "cc:00:00:00:00:02", -70)), pointId = "p1"),
            ScanPoint(1, 20f, 20f, listOf(net("Vecino", "cc:00:00:00:00:01", -60)), pointId = "p2")
        )
        val radios = RogueAps.radios(scans, history).associateBy { it.bssid }
        assertEquals(-60, radios.getValue("cc:00:00:00:00:01").bestDbm)
        assertEquals(1, radios.getValue("cc:00:00:00:00:01").points)
        val onlyZero = RogueAps.radios(scans.take(1).map { it.copy(wifiNetworks = listOf(net("Vecino", "cc:00:00:00:00:01", 0))) }, history)
        assertTrue(onlyZero.isEmpty())
    }

    @Test fun `a point whose only reading of the network is 0 does not hear it`() {
        val scan = ScanPoint(1, 10f, 10f, listOf(net("Casa", "aa:00:00:00:00:01", 0)), pointId = "p1")
        val point = SsidCoverage.points(listOf(scan), emptyList(), "Casa").single()
        assertEquals(PointState.SSID_NOT_DETECTED, point.state)
        assertEquals(null, point.strongestRssi)
    }
}
