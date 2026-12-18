package com.mpedreira.nimwifi

import java.nio.file.Files
import org.junit.Assert.assertEquals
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

    @Test fun `twenty APs fit and the limit holds`() {
        var l = ApLayout()
        repeat(ApLayoutOps.MAX_APS + 5) { l = ApLayoutOps.add(l, it.toFloat(), 0f) }
        assertEquals(ApLayoutOps.MAX_APS, l.aps.size)
    }

    @Test fun `the store round trips and a broken file is no layout`() {
        val dir = Files.createTempDirectory("aps").toFile()
        val store = ApLayoutStore(dir)
        assertNull(store.load("floor-1"))
        val l = ApLayoutOps.add(ApLayout(), 1f, 2f, name = "Router", router = true)
        store.save("floor-1", l)
        assertEquals(l, store.load("floor-1"))
        java.io.File(dir, "aps/floor-1.json").writeText("{not json")
        assertNull(store.load("floor-1"))
        assertTrue(runCatching { store.save("../x", l) }.isFailure)
    }
}
