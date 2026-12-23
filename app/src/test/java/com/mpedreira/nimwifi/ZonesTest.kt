package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZonesTest {
    private fun planned(id: String, zone: String?) = PlannedPoint(id, id.uppercase(), 1f, 1f, zone = zone)
    private fun cov(id: String, state: String) = PointCoverage(id, id.uppercase(), 1f, 1f, state)
    private fun verdict(vararg states: Pair<String, String>) = SsidVerdict("Ops", "Baja", VerdictState.combine(states.map { it.second }),
        states.map { (id, s) -> PointVerdict(id, id.uppercase(), s, emptyList()) }, emptyList())

    @Test fun `a zone counts what was planned, measured, met, failed and is pending`() {
        val points = (1..12).map { planned("d$it", "Muelle 4") } + planned("p1", "Picking")
        val measured = (1..9).map { cov("d$it", PointState.OK) } + cov("p1", PointState.NOT_MEASURED)
        val v = verdict(*((1..7).map { "d$it" to VerdictState.PASS } + listOf("d8" to VerdictState.FAIL, "d9" to VerdictState.FAIL)).toTypedArray())
        val dock = Zones.summarize(points, measured, v).single { it.zone == "Muelle 4" }
        assertEquals(listOf(12, 9, 7, 2, 0, 3), listOf(dock.planned, dock.measured, dock.passing, dock.failing, dock.inconclusive, dock.pending))
        assertEquals("Muelle 4: 9 de 12 puntos medidos, 2 fallan y 3 pendientes", dock.sentence())
        // A zone with planned points and none measured is required and still to do; it is not excluded.
        val picking = Zones.summarize(points, measured, v).single { it.zone == "Picking" }
        assertEquals(listOf(1, 0, 1), listOf(picking.planned, picking.measured, picking.pending))
    }

    @Test fun `points without a zone are not a zone, and a zone nobody planned does not exist`() {
        val summary = Zones.summarize(listOf(planned("a", null), planned("b", "  "), planned("c", "Aisle")), emptyList(), null)
        assertEquals(listOf("Aisle"), summary.map { it.zone })
        assertEquals(1, summary.single().pending)
        assertTrue(Zones.summarize(listOf(planned("a", null)), emptyList(), null).isEmpty())
    }

    @Test fun `the template carries the zone in CSV and JSON`() {
        val csv = PointTemplateParser.parse("label,x,y,zone\nD1,10,10,Muelle 4\nD2,20,10,\n", 100, 100, "floor", "b")
        assertEquals(listOf("Muelle 4", null), csv.points.map { it.zone })
        val json = """{"format":"wiprober-points","version":1,"image":{"width":100,"height":100},"points":[{"label":"A","x":5,"y":5,"zone":"Picking"},{"label":"B","x":6,"y":6}]}"""
        assertEquals(listOf("Picking", null), PointTemplateParser.parse(json, 100, 100, "floor", "b").points.map { it.zone })
        assertNull(PointTemplateParser.parse("label,x,y\nD1,10,10\n", 100, 100, "floor", "b").points.single().zone)
    }
}
