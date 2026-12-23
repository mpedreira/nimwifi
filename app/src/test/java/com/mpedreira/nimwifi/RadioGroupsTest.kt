package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioGroupsTest {
    private val a = "aa:00:00:00:00:01"
    private val b = "aa:00:00:00:00:02"
    private val c = "bb:00:00:00:00:01"
    private val d = "cc:00:00:00:00:01"
    private var n = 0
    private fun join(groups: List<RadioGroup>, name: String, vararg radios: String) = RadioGroupOps.join(groups, name, radios.toList()) { "g${++n}" }

    @Test fun `radios are joined under a name, normalised, and a group needs two`() {
        val g = join(emptyList(), " Salon ", a.uppercase(), b, b)
        assertEquals(listOf(RadioGroup("g1", "Salon", listOf(a, b))), g)
        assertEquals(g, join(g, "Otro", c)) // one radio joins nothing
        assertEquals(g, join(g, "  ", c, d)) // a group needs a name
    }

    @Test fun `a radio belongs to one group, and a group left with one radio goes`() {
        val g = join(join(emptyList(), "Salon", a, b), "Cocina", b, c)
        assertEquals(listOf("Cocina"), g.map { it.name }) // Salon kept only a: it joins nothing
        assertEquals(listOf(b, c), g.single().bssids)
        val more = join(g, "cocina", d) // the same name adds to that group
        assertEquals(listOf(b, c, d), more.single().bssids)
        assertEquals(more.single().id, g.single().id)
        assertEquals(emptyList<RadioGroup>(), RadioGroupOps.remove(more, more.single().id))
        assertEquals(listOf(c, d), RadioGroupOps.leave(more, b).single().bssids)
        assertNull(RadioGroupOps.groupOf(more, "zz:00:00:00:00:09"))
    }

    @Test fun `the store round trips per floor and a broken file is no groups`() {
        val dir = java.nio.file.Files.createTempDirectory("radio-groups").toFile()
        try {
            val store = RadioGroupStore(dir)
            assertEquals(emptyList<RadioGroup>(), store.load("f1"))
            val g = join(emptyList(), "Salon", a, b)
            store.save("f1", g)
            assertEquals(g, store.load("f1"))
            assertEquals(emptyList<RadioGroup>(), store.load("f2"))
            File(dir, "radio-groups/f1.json").writeText("{ not json")
            assertEquals(emptyList<RadioGroup>(), store.load("f1"))
            store.save("f1", g); store.save("f1", emptyList())
            assertTrue(!File(dir, "radio-groups/f1.json").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun placed(vararg aps: ApMark) = ApHistoryOps.initial(ApLayout(aps.toList()), "v1")

    @Test fun `a placed AP wins over a group and a group applies to every capture`() {
        val history = placed(ApMark("ap-1", "AP 1", 0f, 0f, bssids = listOf(a)))
        val groups = listOf(RadioGroup("g", "Grp", listOf(a, c)))
        val physical = PhysicalAps(history, groups)
        assertEquals("ap-1", physical.resolve(a, 5))
        assertEquals("group:g", physical.resolve(c, 5))
        assertEquals("group:g", physical.resolve(c, 9_999_999))
        assertNull(physical.resolve(d, 5))
        assertTrue(PhysicalAps(null, groups).mapped)
        assertTrue(!PhysicalAps(null, emptyList()).mapped)
    }

    @Test fun `joining two radios of one AP makes the second-AP criterion see one AP, without placing it`() {
        fun net(bssid: String, level: Int) = WifiNetworkInfo("Ops", bssid, level, 5_180, "WPA2", emptyList(), "")
        val scans = listOf(ScanPoint(10, 1f, 1f, listOf(net(a, -50), net(b, -60), net(c, -65)), pointId = "p", scanId = "s"))
        fun second(physical: PhysicalAps) = SsidCoverage.points(scans, emptyList(), "Ops", -67, -75, physical = physical).single()
        // Without anything: three BSSIDs, "two APs" as before.
        assertEquals(SecondAp.BY_BSSID, second(PhysicalAps.NONE).secondApEvidence)
        assertTrue(second(PhysicalAps.NONE).secondaryOk)
        // a and b are one AP; c is unidentified: it could be a second AP, but it cannot be confirmed.
        assertEquals(SecondAp.UNCONFIRMED, second(PhysicalAps(null, listOf(RadioGroup("g", "AP", listOf(a, b))))).secondApEvidence)
        // Both APs known, one by a group and the other placed: confirmed.
        val both = PhysicalAps(placed(ApMark("ap-2", "AP 2", 0f, 0f, bssids = listOf(c))), listOf(RadioGroup("g", "AP", listOf(a, b))))
        assertEquals(SecondAp.CONFIRMED, second(both).secondApEvidence)
        // Only the group, nothing else heard: ruled out.
        val lone = listOf(ScanPoint(10, 1f, 1f, listOf(net(a, -50), net(b, -60)), pointId = "p", scanId = "s"))
        assertEquals(SecondAp.DISCARDED, SsidCoverage.points(lone, emptyList(), "Ops", -67, -75, physical = PhysicalAps(null, listOf(RadioGroup("g", "AP", listOf(a, b))))).single().secondApEvidence)
    }
}
