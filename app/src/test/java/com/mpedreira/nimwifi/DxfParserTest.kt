package com.mpedreira.nimwifi

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DxfParserTest {
    /** A DXF from groups: `0 SECTION / 2 NAME … 0 ENDSEC`, then EOF. */
    private fun dxf(vararg sections: Pair<String, String>): String =
        sections.joinToString("") { (name, body) -> "0\nSECTION\n2\n$name\n$body" + "0\nENDSEC\n" } + "0\nEOF\n"

    private fun g(code: Int, value: Any) = "$code\n$value\n"
    private fun line(x1: Double, y1: Double, x2: Double, y2: Double, layer: String = "0") =
        g(0, "LINE") + g(8, layer) + g(10, x1) + g(20, y1) + g(11, x2) + g(21, y2)

    private fun parse(text: String) = DxfParser.parse(StringReader(text))

    @Test fun `a line is a polyline of two points`() {
        val d = parse(dxf("ENTITIES" to line(0.0, 0.0, 10.0, 5.0)))
        assertEquals(1, d.polylines.size)
        assertEquals(listOf(0f, 0f, 10f, 5f), d.polylines[0].toList())
    }

    @Test fun `a closed LWPOLYLINE closes and a bulge makes an arc`() {
        val square = g(0, "LWPOLYLINE") + g(90, 4) + g(70, 1) + g(10, 0) + g(20, 0) + g(10, 4) + g(20, 0) + g(10, 4) + g(20, 4) + g(10, 0) + g(20, 4)
        val sq = parse(dxf("ENTITIES" to square)).polylines.single()
        assertEquals(5, sq.size / 2); assertEquals(sq[0], sq[8]); assertEquals(sq[1], sq[9])
        // A bulge of 1 over a chord of 2 is a half circle of radius 1: the arc passes at distance 1 from the middle.
        val half = g(0, "LWPOLYLINE") + g(90, 2) + g(70, 0) + g(10, 0) + g(20, 0) + g(42, 1) + g(10, 2) + g(20, 0)
        val p = parse(dxf("ENTITIES" to half)).polylines.single()
        assertTrue(p.size / 2 > 10)
        val farthest = (0 until p.size / 2).maxOf { kotlin.math.abs(p[it * 2 + 1]) }
        assertEquals(1f, farthest, 0.05f)
        for (i in 0 until p.size / 2) assertEquals(1f, kotlin.math.hypot((p[i * 2] - 1).toDouble(), p[i * 2 + 1].toDouble()).toFloat(), 0.05f)
    }

    @Test fun `a circle and an arc follow their radius`() {
        val c = parse(dxf("ENTITIES" to (g(0, "CIRCLE") + g(10, 5) + g(20, 5) + g(40, 3)))).polylines.single()
        for (i in 0 until c.size / 2) assertEquals(3.0, kotlin.math.hypot(c[i * 2] - 5.0, c[i * 2 + 1] - 5.0), 0.01)
        val a = parse(dxf("ENTITIES" to (g(0, "ARC") + g(10, 0) + g(20, 0) + g(40, 2) + g(50, 0) + g(51, 90)))).polylines.single()
        assertEquals(2f, a[0], 0.01f); assertEquals(0f, a[1], 0.01f)
        assertEquals(0f, a[a.size - 2], 0.01f); assertEquals(2f, a[a.size - 1], 0.01f)
    }

    @Test fun `a block is inserted with its base point, scale and rotation, also nested and as an array`() {
        val blocks = g(0, "BLOCK") + g(2, "B") + g(10, 1) + g(20, 0) + line(1.0, 0.0, 2.0, 0.0) + g(0, "ENDBLK") +
            g(0, "BLOCK") + g(2, "OUTER") + g(10, 0) + g(20, 0) + g(0, "INSERT") + g(2, "B") + g(10, 0) + g(20, 0) + g(0, "ENDBLK")
        val one = g(0, "INSERT") + g(2, "B") + g(10, 10) + g(20, 10) + g(41, 2) + g(42, 2) + g(50, 90)
        val d1 = parse(dxf("BLOCKS" to blocks, "ENTITIES" to one)).polylines.single()
        // The line runs 1 unit from the base point; scaled by 2 and turned 90° it goes up from the insertion point.
        assertEquals(listOf(10f, 10f, 10f, 12f), d1.map { Math.round(it * 100) / 100f })
        val nested = parse(dxf("BLOCKS" to blocks, "ENTITIES" to (g(0, "INSERT") + g(2, "OUTER") + g(10, 5) + g(20, 5)))).polylines.single()
        assertEquals(listOf(5f, 5f, 6f, 5f), nested.toList())
        val array = g(0, "INSERT") + g(2, "B") + g(10, 0) + g(20, 0) + g(70, 2) + g(71, 2) + g(44, 10) + g(45, 10)
        assertEquals(4, parse(dxf("BLOCKS" to blocks, "ENTITIES" to array)).polylines.size)
    }

    @Test fun `frozen and switched off layers are left out, text and hatches are counted as skipped`() {
        val layers = g(0, "TABLE") + g(2, "LAYER") + g(0, "LAYER") + g(2, "HIDDEN") + g(70, 1) + g(62, 7) + g(0, "LAYER") + g(2, "OFF") + g(70, 0) + g(62, -3) +
            g(0, "LAYER") + g(2, "WALLS") + g(70, 0) + g(62, 7) + g(0, "ENDTAB")
        val entities = line(0.0, 0.0, 1.0, 0.0, "WALLS") + line(0.0, 1.0, 1.0, 1.0, "HIDDEN") + line(0.0, 2.0, 1.0, 2.0, "OFF") +
            g(0, "TEXT") + g(8, "WALLS") + g(0, "HATCH") + g(8, "WALLS")
        val d = parse(dxf("TABLES" to layers, "ENTITIES" to entities))
        assertEquals(1, d.polylines.size)
        assertEquals(mapOf("TEXT" to 1, "HATCH" to 1), d.skipped)
    }

    @Test fun `the unit of the drawing is read`() {
        val header = g(9, "\$INSUNITS") + g(70, 6)
        assertEquals(6, parse(dxf("HEADER" to header, "ENTITIES" to line(0.0, 0.0, 1.0, 1.0))).unitsCode)
    }

    @Test fun `a stray far from the plan does not shrink it`() {
        val plan = (0..99).joinToString("") { line(it.toDouble(), 0.0, it + 1.0, 100.0) }
        val d = parse(dxf("ENTITIES" to plan + line(1_000_000.0, 1_000_000.0, 1_000_001.0, 1_000_001.0)))
        val b = d.robustBounds()!!
        assertTrue("box ${b.toList()}", b[2] < 200f && b[3] < 200f)
    }

    @Test fun `something that is not a DXF is refused`() {
        try { parse("hello\nworld\n"); fail("expected an error") } catch (e: DxfException) { assertNotNull(e.message) }
        assertTrue(parse(dxf("ENTITIES" to "")).isEmpty)
    }

    @Test fun `the format is told from the name and the first bytes`() {
        val ascii = "0\nSECTION\n2\nHEADER\n".toByteArray()
        assertEquals(FloorPlanFormat.PDF, FloorPlanFormat.detect("a.bin", "%PDF-1.7".toByteArray()))
        assertEquals(FloorPlanFormat.DXF, FloorPlanFormat.detect("plan.dxf", ascii))
        assertEquals(FloorPlanFormat.DXF, FloorPlanFormat.detect("plan", ascii)) // by content, a picker may call it octet-stream
        assertEquals(FloorPlanFormat.DXF, FloorPlanFormat.detect("plan", "999\ncomment\n0\nSECTION\n2\nHEADER\n".toByteArray()))
        assertEquals(FloorPlanFormat.DWG, FloorPlanFormat.detect("plan.dwg", "AC1032\u0000\u0000".toByteArray()))
        assertEquals(FloorPlanFormat.DWG, FloorPlanFormat.detect("x", "AC1027....".toByteArray()))
        assertEquals(FloorPlanFormat.DXF_BINARY, FloorPlanFormat.detect("plan.dxf", "AutoCAD Binary DXF\r\n".toByteArray()))
        assertEquals(FloorPlanFormat.IMAGE, FloorPlanFormat.detect("a.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0)))
        assertEquals(FloorPlanFormat.IMAGE, FloorPlanFormat.detect("a.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals(FloorPlanFormat.UNKNOWN, FloorPlanFormat.detect("notes.txt", "just text".toByteArray()))
        assertFalse(FloorPlanFormat.looksLikeAsciiDxf("%PDF-1.4".toByteArray()))
    }
}
