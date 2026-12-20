package com.mpedreira.nimwifi

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApLayoutTest {
    @Test fun `APs get the lowest free number and a distinct name`() {
        var l = ApLayoutOps.add(ApLayout(), 10f, 10f)
        l = ApLayoutOps.add(l, 20f, 20f)
        l = ApLayoutOps.remove(l, "ap-1")
        l = ApLayoutOps.add(l, 30f, 30f)
        assertEquals(listOf("ap-2", "ap-1"), l.aps.map { it.id })
        assertEquals(listOf("AP 2", "AP 1"), l.aps.map { it.name })
    }

    @Test fun `only one AP is the router`() {
        var l = ApLayoutOps.add(ApLayout(), 0f, 0f, router = true)
        l = ApLayoutOps.add(l, 5f, 5f, router = true)
        assertEquals(1, l.aps.count { it.router })
        assertEquals("ap-2", l.routerAp?.id)
        assertNull(ApLayoutOps.setRouter(l, "ap-2", false).routerAp)
    }

    @Test fun `a name cannot repeat and cannot be empty`() {
        var l = ApLayoutOps.add(ApLayout(), 0f, 0f, name = "Sala")
        l = ApLayoutOps.add(l, 5f, 5f, name = "Cocina")
        assertEquals(l, ApLayoutOps.rename(l, "ap-2", "sala"))
        assertEquals(l, ApLayoutOps.rename(l, "ap-2", "  "))
        assertEquals("Pasillo", ApLayoutOps.rename(l, "ap-2", " Pasillo ").aps[1].name)
    }

    @Test fun `a radio belongs to one AP only`() {
        var l = ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 0f, 0f), 5f, 5f)
        l = ApLayoutOps.setBssids(l, "ap-1", listOf("AA:BB:CC:00:00:01", "aa:bb:cc:00:00:02"))
        l = ApLayoutOps.setBssids(l, "ap-2", listOf("aa:bb:cc:00:00:02"))
        assertEquals(listOf("aa:bb:cc:00:00:01"), l.aps[0].bssids)
        assertEquals(listOf("aa:bb:cc:00:00:02"), l.aps[1].bssids)
    }

    @Test fun `moving keeps everything else and nearest respects the radius`() {
        var l = ApLayoutOps.add(ApLayout(), 100f, 100f, name = "Sala")
        l = ApLayoutOps.move(l, "ap-1", 200f, 50f)
        assertEquals("Sala", l.aps[0].name)
        assertEquals("ap-1", ApLayoutOps.nearest(l, 205f, 52f, 20f)?.id)
        assertNull(ApLayoutOps.nearest(l, 400f, 400f, 20f))
    }

    @Test fun `the router is fixed by default and the connection only takes the two known values`() {
        var l = ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 0f, 0f, router = true), 5f, 5f)
        assertTrue(l.aps[0].isFixed)
        assertFalse(l.aps[1].isFixed)
        l = ApLayoutOps.setFixed(l, "ap-2", true)
        assertTrue(l.aps[1].isFixed)
        l = ApLayoutOps.setFixed(l, "ap-1", false)
        assertFalse(l.aps[0].isFixed)
        l = ApLayoutOps.setConnection(l, "ap-2", ApMark.WIRED)
        assertEquals(ApMark.WIRED, l.aps[1].connection)
        assertNull(ApLayoutOps.setConnection(l, "ap-2", "satellite").aps[1].connection)
        assertNull(ApLayoutOps.setConnection(l, "ap-2", null).aps[1].connection)
    }

    @Test fun `dozens of APs fit and only the corrupt-file bound holds`() {
        var l = ApLayout()
        repeat(ApLayoutOps.MAX_APS + 5) { l = ApLayoutOps.add(l, it.toFloat(), 0f) }
        assertEquals(ApLayoutOps.MAX_APS, l.aps.size)
    }

    @Test fun `the store round trips and a broken file is no layout`() {
        val dir = Files.createTempDirectory("aps").toFile()
        val store = ApLayoutStore(dir)
        assertNull(store.load("floor-1"))
        val l = ApLayoutOps.add(ApLayout(), 1f, 2f, name = "Router", router = true)
        store.saveHistory("floor-1", ApHistoryOps.initial(l, "v1"))
        assertEquals(l, store.load("floor-1"))
        java.io.File(dir, "aps/floor-1.json").writeText("{not json")
        assertNull(store.load("floor-1"))
        assertTrue(runCatching { store.saveHistory("../x", ApHistoryOps.initial(l, "v1")) }.isFailure)
    }
}

class ApRadiosTest {
    private fun net(ssid: String, bssid: String, level: Int) = WifiNetworkInfo(ssid, bssid, level, 5_180, "WPA2", emptyList(), "")
    private fun scan(x: Float, y: Float, vararg nets: WifiNetworkInfo) = ScanPoint(1L, x, y, nets.toList(), pointId = "p-$x-$y")

    private val layout = ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 100f, 100f, name = "Salón"), 900f, 100f, name = "Pasillo")

    @Test fun `each radio family goes to the AP where it is heard strongest`() {
        val scans = listOf(
            scan(120f, 100f, net("Casa", "aa:00:00:00:01:01", -40), net("Casa", "aa:00:00:00:01:02", -45), net("Casa", "bb:00:00:00:02:01", -70)),
            scan(880f, 110f, net("Casa", "aa:00:00:00:01:01", -72), net("Casa", "bb:00:00:00:02:01", -38), net("Casa", "bb:00:00:00:02:02", -41))
        )
        val out = ApRadios.propose(layout, scans, "Casa", 300f)
        assertEquals(listOf("aa:00:00:00:01:01", "aa:00:00:00:01:02"), out.aps[0].bssids)
        assertEquals(listOf("bb:00:00:00:02:01", "bb:00:00:00:02:02"), out.aps[1].bssids)
    }

    @Test fun `the neighbours' networks and far away radios are left out`() {
        val scans = listOf(scan(500f, 500f, net("Vecino", "cc:00:00:00:03:01", -30), net("Casa", "dd:00:00:00:04:01", -50)))
        val out = ApRadios.propose(layout, scans, "Casa", 200f)
        assertTrue(out.aps.all { it.bssids.isEmpty() })
    }

    @Test fun `radios chosen by hand are never touched again`() {
        val edited = ApLayoutOps.setBssids(layout, "ap-1", emptyList())
        val scans = listOf(scan(100f, 100f, net("Casa", "aa:00:00:00:01:01", -40)))
        assertEquals(edited, ApRadios.propose(edited, scans, "Casa", 300f))
    }

    @Test fun `a radio already held by an AP is not proposed to another`() {
        val held = ApLayoutOps.setBssids(layout, "ap-2", listOf("aa:00:00:00:01:01"))
        val scans = listOf(scan(100f, 100f, net("Casa", "aa:00:00:00:01:01", -40)))
        val out = ApRadios.propose(held, scans, "Casa", 300f)
        assertTrue(out.aps[0].bssids.isEmpty())
        assertEquals(listOf("aa:00:00:00:01:01"), out.aps[1].bssids)
    }

    @Test fun `the other networks of the same AP come along with the proposal and a neighbour's do not`() {
        val scans = listOf(
            scan(120f, 100f,
                net("Casa", "aa:00:00:00:01:01", -40), net("Casa-Invitados", "aa:00:00:00:01:05", -42), net("Casa-IoT", "aa:00:00:00:01:09", -44),
                net("Vecino", "cc:00:00:00:07:01", -60))
        )
        val out = ApRadios.propose(layout, scans, "Casa", 300f)
        // The guest and IoT radios share the MAC but for the last byte: they are that AP's, not rogues.
        assertEquals(listOf("aa:00:00:00:01:01", "aa:00:00:00:01:05", "aa:00:00:00:01:09"), out.aps[0].bssids)
        assertTrue(out.aps[1].bssids.isEmpty())
        // And so they are not counted as foreign afterwards.
        val history = ApHistoryOps.initial(out, "v1")
        val foreign = RogueAps.radios(scans.map { it.copy(timestamp = 1) }, history, ownSsid = "Casa").map { it.bssid }
        assertEquals(listOf("cc:00:00:00:07:01"), foreign)
    }

    @Test fun `without a network nothing is proposed`() {
        assertEquals(layout, ApRadios.propose(layout, listOf(scan(100f, 100f, net("Casa", "aa:00:00:00:01:01", -40))), "", 300f))
    }
}

class RogueApsTest {
    private fun net(ssid: String, bssid: String, level: Int, freq: Int = 2_437) = WifiNetworkInfo(ssid, bssid, level, freq, "WPA2", emptyList(), "")
    private val layout = ApLayoutOps.setBssids(ApLayoutOps.add(ApLayout(), 0f, 0f), "ap-1", listOf("aa:00:00:00:00:01"))
    private val history = ApHistoryOps.initial(layout, "v1")

    @Test fun `without radios assigned nothing can be called foreign`() {
        val bare = ApHistoryOps.initial(ApLayoutOps.add(ApLayout(), 0f, 0f), "v1")
        assertFalse(RogueAps.available(bare))
        assertTrue(RogueAps.spots(listOf(ScanPoint(1, 5f, 5f, listOf(net("Vecino", "cc:00:00:00:00:01", -50)), pointId = "p")), bare).isEmpty())
        assertTrue(RogueAps.radios(listOf(ScanPoint(1, 5f, 5f, listOf(net("Vecino", "cc:00:00:00:00:01", -50)), pointId = "p")), bare).isEmpty())
    }

    @Test fun `the strongest foreign radio of each point is reported and mine are ignored`() {
        val scans = listOf(
            ScanPoint(1, 10f, 10f, listOf(net("Casa", "aa:00:00:00:00:01", -40), net("Vecino", "cc:00:00:00:00:01", -70), net("Otro", "dd:00:00:00:00:01", -62)), pointId = "p1"),
            ScanPoint(2, 20f, 20f, listOf(net("Casa", "AA:00:00:00:00:01", -45)), pointId = "p2")
        )
        val spots = RogueAps.spots(scans, history)
        assertEquals(1, spots.size)
        assertEquals(-62, spots[0].bestDbm)
        assertEquals("Otro", spots[0].ssid)
        assertEquals(2, spots[0].radios)
    }

    @Test fun `only the latest scan of a point counts`() {
        val scans = listOf(
            ScanPoint(1, 10f, 10f, listOf(net("Vecino", "cc:00:00:00:00:01", -50)), pointId = "p1"),
            ScanPoint(9, 10f, 10f, listOf(net("Casa", "aa:00:00:00:00:01", -40)), pointId = "p1")
        )
        assertTrue(RogueAps.spots(scans, history).isEmpty())
    }

    @Test fun `a radio weaker than the minimum is not counted`() {
        val scans = listOf(ScanPoint(1, 10f, 10f, listOf(net("Lejos", "cc:00:00:00:00:09", -92), net("Cerca", "cc:00:00:00:00:08", -60)), pointId = "p1"))
        assertEquals(listOf("cc:00:00:00:00:08"), RogueAps.radios(scans, history, minDbm = -85).map { it.bssid })
        assertEquals(2, RogueAps.radios(scans, history, minDbm = -95).size)
    }

    @Test fun `a radio with the name of my network that no placed AP owns is told apart and listed first`() {
        val scans = listOf(
            ScanPoint(1, 10f, 10f, listOf(net("Vecino", "cc:00:00:00:00:01", -50), net("Casa", "ee:00:00:00:00:07", -66)), pointId = "p1"),
            ScanPoint(2, 30f, 10f, listOf(net("Casa", "ee:00:00:00:00:07", -58)), pointId = "p2")
        )
        val radios = RogueAps.radios(scans, history, ownSsid = "Casa")
        assertEquals("ee:00:00:00:00:07", radios.first().bssid)
        assertEquals(RogueAps.Kind.SAME_NETWORK_UNPLACED, radios.first().kind)
        assertEquals(2, radios.first().points)
        assertEquals(-58, radios.first().bestDbm)
        assertEquals("2.4", radios.first().band)
        assertEquals(6, radios.first().channel)
        // The spot says so too, even though the neighbour is stronger at the first point.
        val spot = RogueAps.spots(scans, history, ownSsid = "Casa").first { it.x == 10f }
        assertEquals(RogueAps.Kind.SAME_NETWORK_UNPLACED, spot.kind)
        assertEquals(-66, spot.bestDbm)
        // Telling them apart can be switched off.
        assertTrue(RogueAps.radios(scans, history).all { it.kind == RogueAps.Kind.OTHER_NETWORK })
    }

    @Test fun `a radio is mine or foreign according to the layout in force when the scan was taken`() {
        val day = 86_400_000L
        // The router had radio :01 until day 10, then it was replaced by a unit with radio :02.
        var h = ApHistoryOps.initial(layout, "v1")
        val swapped = ApLayoutOps.setBssids(h.current, "ap-1", listOf("aa:00:00:00:00:02"))
        h = ApHistoryOps.newVersion(h, swapped, 10 * day, "unit replaced", "v2", 20 * day)!!
        val early = ScanPoint(2 * day, 10f, 10f, listOf(net("Casa", "aa:00:00:00:00:01", -40), net("Casa", "aa:00:00:00:00:02", -45)), pointId = "e")
        val late = ScanPoint(15 * day, 20f, 10f, listOf(net("Casa", "aa:00:00:00:00:01", -40), net("Casa", "aa:00:00:00:00:02", -45)), pointId = "l")
        // Early on :02 was somebody else's; later :01 is the stranger.
        assertEquals(listOf("aa:00:00:00:00:02"), RogueAps.radios(listOf(early), h).map { it.bssid })
        assertEquals(listOf("aa:00:00:00:00:01"), RogueAps.radios(listOf(late), h).map { it.bssid })
    }
}

