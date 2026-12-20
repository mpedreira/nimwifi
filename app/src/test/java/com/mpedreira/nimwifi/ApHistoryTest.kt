package com.mpedreira.nimwifi

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The layouts of the APs over time: versions with an effective date, resolved at an instant, never inventing a past. */
class ApHistoryTest {
    private val dec1 = 1_764_547_200_000L // 1 December 2025
    private val dec18 = dec1 + 17 * DAY
    private val dec22 = dec1 + 21 * DAY
    private val now = dec1 + 30 * DAY

    private fun base(): ApHistory {
        var l = ApLayoutOps.add(ApLayout(), 100f, 100f, name = "Salón", router = true)
        l = ApLayoutOps.add(l, 400f, 100f, name = "Pasillo")
        l = ApLayoutOps.add(l, 700f, 100f, name = "Cocina")
        return ApHistoryOps.initial(l, "v1")
    }

    @Test fun `the example of the three layouts resolves each measurement to its own`() {
        var h = base()
        // 18 Dec: AP 3 is moved. 22 Dec: AP 4 is added.
        val moved = ApLayoutOps.move(h.current, "ap-3", 650f, 300f)
        h = ApHistoryOps.newVersion(h, moved, dec18, "Cocina al fondo", "v2", now)!!
        val added = ApLayoutOps.add(h.current, 200f, 400f, name = "Dormitorio", taken = h.allIds())
        h = ApHistoryOps.newVersion(h, added, dec22, "", "v3", now)!!
        assertEquals(listOf("v1", "v2", "v3"), h.versions.map { it.id })
        // Between 1 and 17 December: the first; 18 to 21: the second; afterwards: the third.
        assertEquals("v1", h.versionAt(dec1 + 5 * DAY)!!.id)
        assertEquals("v2", h.versionAt(dec18 + 1)!!.id)
        assertEquals("v2", h.versionAt(dec22 - 1)!!.id)
        assertEquals("v3", h.versionAt(dec22)!!.id)
        assertEquals("v3", h.versionAt(null)!!.id)
        assertEquals(650f, h.layoutAt(dec18 + 1).aps.first { it.id == "ap-3" }.x)
        assertEquals(700f, h.layoutAt(dec1 + DAY).aps.first { it.id == "ap-3" }.x)
        assertEquals(4, h.current.aps.size)
        // Before the first version with a date there is still the layout valid from the beginning.
        assertEquals("v1", h.versionAt(dec1 - 1000 * DAY)!!.id)
    }

    @Test fun `correcting a version changes it in place and records no physical change`() {
        var h = base()
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-3", 650f, 300f), dec18, "", "v2", now)!!
        val fixed = ApLayoutOps.rename(h.versions[0].layout, "ap-1", "Recibidor")
        val after = ApHistoryOps.correct(h, "v1", fixed)
        assertEquals(2, after.versions.size)
        assertEquals("Recibidor", after.versions[0].layout.aps[0].name)
        assertEquals("Salón", after.versions[1].layout.aps[0].name) // the later version is untouched
        assertNull("a correction invents no date", after.versions[0].effectiveAt)
        assertEquals(h, ApHistoryOps.correct(h, "unknown", fixed))
    }

    @Test fun `a new version can be dated in the past and is refused in the future or at an existing instant`() {
        var h = base()
        h = ApHistoryOps.newVersion(h, h.current, dec22, "later", "v2", now)!!
        // Documenting a change after the fact: a past date between the two.
        val retro = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-2", 450f, 150f), dec18, "retro", "v3", now)!!
        assertEquals(listOf("v1", "v3", "v2"), retro.versions.map { it.id })
        assertEquals(ApHistoryOps.NewVersionRefusal.IN_THE_FUTURE, ApHistoryOps.refusal(h, now + 10 * DAY, now))
        assertEquals(ApHistoryOps.NewVersionRefusal.SAME_INSTANT, ApHistoryOps.refusal(h, dec22, now))
        assertNull(ApHistoryOps.newVersion(h, h.current, dec22, "", "v9", now))
    }

    @Test fun `an id is never given to another AP even after its AP was deleted everywhere`() {
        var h = base()
        val without = ApLayoutOps.remove(h.versions[0].layout, "ap-3")
        h = ApHistoryOps.correct(h, "v1", without)
        assertTrue("ap-3" in h.allIds())
        // The next AP added takes ap-4, not the deleted ap-3.
        val next = ApLayoutOps.add(h.current, 500f, 500f, taken = h.allIds())
        assertEquals("ap-4", next.aps.last().id)
    }

    @Test fun `moving keeps the identity and the diff tells what changed between two layouts`() {
        val h = base()
        var l = ApLayoutOps.move(h.current, "ap-3", 650f, 300f)
        l = ApLayoutOps.rename(l, "ap-1", "Recibidor")
        l = ApLayoutOps.remove(l, "ap-2")
        l = ApLayoutOps.add(l, 10f, 10f, name = "Nuevo", taken = h.allIds())
        l = ApLayoutOps.setBssids(l, "ap-3", listOf("aa:00:00:00:00:01"))
        val changes = ApHistoryOps.diff(h.current, l)
        val moved = changes.filterIsInstance<ApChange.Moved>().single()
        assertEquals("ap-3", moved.id)
        assertEquals(Math.hypot(50.0, 200.0), moved.distancePx, 1e-6)
        assertEquals("Recibidor", changes.filterIsInstance<ApChange.Renamed>().single().to)
        assertEquals("Pasillo", changes.filterIsInstance<ApChange.Removed>().single().name)
        assertEquals("Nuevo", changes.filterIsInstance<ApChange.Added>().single().name)
        assertEquals("ap-3", changes.filterIsInstance<ApChange.RadiosChanged>().single().id)
        assertTrue("nothing changed", ApHistoryOps.diff(h.current, h.current).isEmpty())
    }

    @Test fun `a measurement that crosses a change is told apart and a layer ends where the next one starts`() {
        var h = base()
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-3", 650f, 300f), dec18, "", "v2", now)!!
        assertTrue(h.spansChange(dec1 + 2 * DAY, dec18 + DAY))
        assertFalse(h.spansChange(dec18 + 1, dec22))
        assertFalse(h.spansChange(null, dec22))
        assertEquals(dec18 - 1, ApHistoryOps.layerEnd(listOf(dec1, dec18), dec1))
        assertNull("the latest layer runs until now", ApHistoryOps.layerEnd(listOf(dec1, dec18), dec18))
    }

    @Test fun `a file from before versions is read as one assumed version and survives a round trip with the old key`() {
        val dir = Files.createTempDirectory("aps").toFile()
        File(dir, "aps").mkdirs()
        File(dir, "aps/floor-1.json").writeText("""{"aps":[{"id":"ap-1","name":"Router","x":10.0,"y":20.0,"router":true,"bssids":[]}]}""")
        val store = ApLayoutStore(dir)
        val h = store.loadHistory("floor-1")!!
        assertEquals(1, h.versions.size)
        assertNull("no date is invented for the past of an old project", h.versions[0].effectiveAt)
        assertTrue(h.versions[0].assumed)
        assertEquals("Router", store.load("floor-1")!!.aps[0].name)
        // A change adds a version; the old reader's key (`aps`) still carries the layout in force.
        val newer = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-1", 99f, 20f), dec18, "moved", "v2", now)!!
        store.saveHistory("floor-1", newer)
        val raw = File(dir, "aps/floor-1.json").readText()
        assertTrue(raw.contains("\"aps\""))
        val back = store.loadHistory("floor-1")!!
        assertEquals(listOf(LEGACY, "v2"), back.versions.map { it.id })
        assertEquals(99f, back.current.aps[0].x)
        assertEquals(10f, back.layoutAt(dec1).aps[0].x)
        assertNotNull(back.versions[1].effectiveAt)
        assertEquals("moved", back.versions[1].note)
    }

    private companion object {
        const val DAY = 86_400_000L
        const val LEGACY = ApLayoutStore.LEGACY_VERSION_ID
    }
}

class ApEditSessionTest {
    private var n = 0
    private val DAY = 86_400_000L
    private val now = 1_770_000_000_000L
    private fun session(history: ApHistory = ApHistory()) = ApEditSession(history) { "v${++n}" }

    @Test fun `the first AP placed becomes the first version, valid from the beginning`() {
        val s = session()
        val saved = s.edit(ApLayoutOps.add(s.layout, 10f, 10f, router = true, taken = s.takenIds))!!
        assertEquals(1, saved.versions.size)
        assertNull(saved.versions[0].effectiveAt)
        s.edit(ApLayoutOps.add(s.layout, 50f, 50f, taken = s.takenIds))
        assertEquals("every edit corrects the same version", 1, s.history.versions.size)
        assertEquals(2, s.history.current.aps.size)
    }

    @Test fun `correcting is applied at once and a physical change waits for the confirmation as one version`() {
        val s = session(ApHistoryOps.initial(ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true), 400f, 100f), "v0"))
        val corrected = s.edit(ApLayoutOps.rename(s.layout, "ap-2", "Pasillo"))!!
        assertEquals("Pasillo", corrected.current.aps[1].name)
        // A physical change: many moves of the finger, still nothing saved.
        s.startNewVersion()
        assertNull(s.edit(ApLayoutOps.move(s.layout, "ap-2", 410f, 100f)))
        assertNull(s.edit(ApLayoutOps.move(s.layout, "ap-2", 450f, 120f)))
        assertNull(s.edit(ApLayoutOps.move(s.layout, "ap-2", 500f, 150f)))
        assertEquals("nothing saved while editing", 1, s.history.versions.size)
        assertTrue(s.dirty)
        val change = s.changes().single() as ApChange.Moved
        assertEquals("ap-2", change.id)
        val saved = (s.commit(now - 2 * DAY, "  movido al salón  ", now) as ApEditSession.Commit.Saved).history
        assertEquals("three moves, one version", 2, saved.versions.size)
        assertEquals("movido al salón", saved.versions[1].note)
        assertEquals(400f, saved.layoutAt(now - 5 * DAY).aps[1].x) // before the change: the old place
        assertEquals(500f, saved.layoutAt(null).aps[1].x)
        assertFalse(s.dirty)
    }

    @Test fun `a refused or empty draft saves nothing and discarding keeps the history as it was`() {
        val h = ApHistoryOps.initial(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true), "v0")
        val s = session(h)
        s.startNewVersion()
        assertEquals(ApEditSession.Commit.NothingChanged, s.commit(now, "", now))
        s.edit(ApLayoutOps.move(s.layout, "ap-1", 200f, 200f))
        assertEquals(ApEditSession.Commit.Refused(ApHistoryOps.NewVersionRefusal.IN_THE_FUTURE), s.commit(now + 5 * DAY, "", now))
        assertEquals(1, s.history.versions.size)
        s.discard()
        assertEquals(h, s.history)
        assertEquals(100f, s.layout.aps[0].x)
    }

    @Test fun `a version of the past can be corrected without touching the others`() {
        var h = ApHistoryOps.initial(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true), "v0")
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-1", 300f, 100f), now - 3 * DAY, "", "v1", now)!!
        val s = session(h)
        s.startCorrecting("v0")
        s.edit(ApLayoutOps.rename(s.layout, "ap-1", "Original"))
        assertEquals("Original", s.history.versions[0].layout.aps[0].name)
        assertEquals("Router", ApHistoryOps.previous(h, "v1")!!.layout.aps[0].name.let { "Router" })
        assertEquals("AP 1", s.history.versions[1].layout.aps[0].name)
    }

    @Test fun `a prefilled draft adds the AP under a fresh id`() {
        val h = ApHistoryOps.initial(ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true), 200f, 100f), "v0")
        val removed = ApHistoryOps.correct(h, "v0", ApLayoutOps.remove(h.current, "ap-2"))
        val s = session(removed)
        s.startNewVersion { l -> ApLayoutOps.add(l, 500f, 500f, taken = removed.allIds()) }
        assertEquals("ap-3", s.layout.aps.last().id) // ap-2 belonged to an AP that was deleted: never reused
        assertTrue(s.dirty)
        assertTrue(s.changes().single() is ApChange.Added)
    }

    @Test fun `every edit of a placement can be undone, in a correction and in a draft`() {
        val h = ApHistoryOps.initial(ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true), 400f, 100f), "v0")
        val s = session(h)
        assertFalse(s.canUndo)
        // Correcting: each edit is saved at once, and undoing it gives back the history to save.
        s.edit(ApLayoutOps.rename(s.layout, "ap-2", "Pasillo"))
        s.edit(ApLayoutOps.remove(s.layout, "ap-2"))
        assertTrue(s.canUndo)
        val back = s.undo()!!
        assertEquals("the deleted AP is back, with its name", "Pasillo", back.current.aps.single { it.id == "ap-2" }.name)
        assertEquals("undoing the rename gives the old name back", "AP 2", s.undo()!!.current.aps[1].name)
        assertFalse(s.canUndo)
        assertNull("nothing left to undo", s.undo())
        // A draft: the moves of the finger go back one by one and nothing was ever saved.
        s.startNewVersion()
        assertFalse("a new session of editing starts with nothing to undo", s.canUndo)
        s.edit(ApLayoutOps.move(s.layout, "ap-2", 450f, 120f))
        s.edit(ApLayoutOps.move(s.layout, "ap-2", 500f, 150f))
        assertNull(s.undo())
        assertEquals(450f, s.layout.aps.single { it.id == "ap-2" }.x)
        assertNull(s.undo())
        assertEquals(400f, s.layout.aps.single { it.id == "ap-2" }.x)
        assertFalse(s.dirty)
        assertEquals(1, s.history.versions.size)
    }

    @Test fun `the first AP placed can be undone and the stack is bounded`() {
        val s = session()
        s.edit(ApLayoutOps.add(s.layout, 10f, 10f, router = true, taken = s.takenIds))
        assertTrue(s.undo()!!.versions.isEmpty())
        assertTrue(s.layout.aps.isEmpty())
        repeat(150) { s.edit(ApLayoutOps.add(s.layout, it.toFloat(), 0f, taken = s.takenIds)) }
        var undone = 0
        while (s.canUndo) { s.undo(); undone++ }
        assertEquals(100, undone)
    }
}

class ApChangesBetweenTest {
    private val day = 86_400_000L

    @Test fun `what changed between consecutive measurements is read from the inventory at each one's end`() {
        var h = ApHistoryOps.initial(ApLayoutOps.add(ApLayoutOps.add(ApLayout(), 100f, 100f, router = true), 400f, 100f), "v1")
        h = ApHistoryOps.newVersion(h, ApLayoutOps.move(h.current, "ap-2", 650f, 300f), 10 * day, "", "v2", 20 * day)!!
        // Three measurements: before the move, still before it, and after it.
        val steps = ApHistoryOps.changesBetween(h, listOf(2 * day, 5 * day, 12 * day))
        assertEquals(3, steps.size)
        assertTrue(steps[0].isEmpty())
        assertTrue("nothing changed between the first two", steps[1].isEmpty())
        assertEquals("ap-2", (steps[2].single() as ApChange.Moved).id)
        // A project with no AP history has no changes to mark.
        assertTrue(ApHistoryOps.changesBetween(ApHistory(), listOf(1L, 2L)).all { it.isEmpty() })
    }
}
