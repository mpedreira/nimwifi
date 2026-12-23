package com.mpedreira.nimwifi

import java.io.BufferedReader
import java.io.Reader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** The drawn lines of a DXF as polylines in drawing units (x right, y up), and what the file says about its unit. Pure. */
class DxfDrawing(
    val polylines: List<FloatArray>,
    /** `$INSUNITS` (4 = mm, 5 = cm, 6 = m, 1 = in, 2 = ft…); 0 or null = unitless / not said. */
    val unitsCode: Int?,
    /** Entities skipped because they are not lines (text, hatches, dimensions, 3D…), by type, so the user can be told. */
    val skipped: Map<String, Int>,
    /** True if the drawing was cut at the limits (a huge or malicious file). */
    val truncated: Boolean
) {
    val isEmpty: Boolean get() = polylines.isEmpty()

    /**
     * The box that holds the drawing, ignoring strays: a plan often has an entity far away (a title block, a leftover) that would make
     * everything else tiny. The 0.5 % and 99.5 % of the vertices, widened a little. Returns minX, minY, maxX, maxY.
     */
    fun robustBounds(): FloatArray? {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        polylines.forEach { p -> for (i in p.indices step 2) { xs += p[i]; ys += p[i + 1] } }
        if (xs.isEmpty()) return null
        xs.sort(); ys.sort()
        fun q(list: List<Float>, f: Double) = list[((list.size - 1) * f).toInt().coerceIn(0, list.size - 1)]
        var x0 = q(xs, 0.005); var x1 = q(xs, 0.995); var y0 = q(ys, 0.005); var y1 = q(ys, 0.995)
        if (x1 - x0 <= 0f) { x0 -= 0.5f; x1 += 0.5f }
        if (y1 - y0 <= 0f) { y0 -= 0.5f; y1 += 0.5f }
        val mx = (x1 - x0) * 0.03f; val my = (y1 - y0) * 0.03f
        return floatArrayOf(x0 - mx, y0 - my, x1 + mx, y1 + my)
    }
}

class DxfException(message: String) : Exception(message)

/**
 * Reads an ASCII DXF: LINE, LWPOLYLINE, POLYLINE, CIRCLE, ARC, ELLIPSE, SPLINE (through its fit or control points) and INSERT of blocks
 * (with scale, rotation, arrays and nesting), leaving out entities on frozen or switched-off layers. Text, hatches, dimensions and 3D
 * entities are counted as skipped, not drawn: this is a floor-plan background, not a CAD viewer. Bounded: a limit on entities and on
 * the points of the result, so a big or hostile file cannot exhaust memory.
 */
object DxfParser {
    const val MAX_POINTS = 4_000_000
    private const val MAX_DEPTH = 8
    private const val MAX_INSERTS = 200_000
    private const val ARC_STEP_DEG = 4.0

    private class Entity(val type: String) {
        val codes = ArrayList<kotlin.Pair<Int, String>>()
        fun first(code: Int) = codes.firstOrNull { it.first == code }?.second
        fun num(code: Int) = first(code)?.trim()?.toDoubleOrNull()
        fun all(code: Int) = codes.filter { it.first == code }.mapNotNull { it.second.trim().toDoubleOrNull() }
    }

    private class Block(val name: String, val baseX: Double, val baseY: Double, val entities: List<Entity>)

    private class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
        fun x(px: Double, py: Double) = a * px + c * py + e
        fun y(px: Double, py: Double) = b * px + d * py + f
        fun then(o: Affine) = Affine(o.a * a + o.c * b, o.b * a + o.d * b, o.a * c + o.c * d, o.b * c + o.d * d, o.a * e + o.c * f + o.e, o.b * e + o.d * f + o.f)
        val flips: Boolean get() = a * d - b * c < 0

        companion object { val IDENTITY = Affine(1.0, 0.0, 0.0, 1.0, 0.0, 0.0) }
    }

    fun parse(reader: Reader): DxfDrawing {
        val input = BufferedReader(reader, 1 shl 16)
        var section: String? = null
        var unitsCode: Int? = null
        var lastVar: String? = null
        val layersOff = HashSet<String>()
        val blocks = HashMap<String, Block>()
        val modelEntities = ArrayList<Entity>()
        var currentBlock: Triple<String, ArrayList<Entity>, DoubleArray>? = null
        var current: Entity? = null
        var currentLayer: String? = null; var layerFlags = 0; var layerColor = 1
        var tableType: String? = null
        var polylineOwner: Entity? = null
        var any = false

        fun flush() {
            val e = current ?: return
            current = null
            when {
                section == "TABLES" && e.type == "LAYER" -> {
                    val name = e.first(2) ?: return
                    val flags = e.first(70)?.trim()?.toIntOrNull() ?: 0
                    val color = e.first(62)?.trim()?.toIntOrNull() ?: 1
                    if (flags and 1 != 0 || color < 0) layersOff += name
                }
                section == "BLOCKS" -> when (e.type) {
                    "BLOCK" -> currentBlock = Triple(e.first(2).orEmpty(), ArrayList(), doubleArrayOf(e.num(10) ?: 0.0, e.num(20) ?: 0.0))
                    "ENDBLK" -> currentBlock?.let { (name, list, base) -> blocks[name] = Block(name, base[0], base[1], list); currentBlock = null }
                    else -> addEntity(e, currentBlock?.second, { polylineOwner }, { polylineOwner = it })
                }
                section == "ENTITIES" -> addEntity(e, modelEntities, { polylineOwner }, { polylineOwner = it })
            }
        }

        while (true) {
            val code = input.readLine()?.trim()?.toIntOrNull() ?: break
            val value = input.readLine() ?: break
            any = true
            if (code == 0) {
                flush()
                val type = value.trim()
                if (type == "SECTION") { section = null; continue }
                if (type == "ENDSEC") { section = null; continue }
                if (type == "EOF") break
                current = Entity(type)
                continue
            }
            val e = current
            if (e == null) {
                // Outside an entity: the section name (2), header variables (9, then their value).
                if (code == 2 && section == null) section = value.trim()
                else if (section == "HEADER") {
                    if (code == 9) lastVar = value.trim()
                    else if (lastVar == "\$INSUNITS" && code == 70) unitsCode = value.trim().toIntOrNull()
                }
                continue
            }
            if (section == null && e.type == "SECTION") continue
            e.codes += code to value
        }
        flush()
        if (!any) throw DxfException("not a DXF")

        val out = Collector()
        val skipped = HashMap<String, Int>()
        val visible = { layer: String? -> layer == null || layer !in layersOff }
        fun draw(entities: List<Entity>, m: Affine, depth: Int) {
            for (e in entities) {
                if (out.full) return
                if (!visible(e.first(8))) continue
                when (e.type) {
                    "LINE" -> out.add(listOf(m.x(e.num(10) ?: 0.0, e.num(20) ?: 0.0), m.y(e.num(10) ?: 0.0, e.num(20) ?: 0.0),
                        m.x(e.num(11) ?: 0.0, e.num(21) ?: 0.0), m.y(e.num(11) ?: 0.0, e.num(21) ?: 0.0)))
                    "LWPOLYLINE" -> lwPolyline(e, m, out)
                    "POLYLINE" -> polyline(e, m, out)
                    "CIRCLE" -> arc(e.num(10) ?: 0.0, e.num(20) ?: 0.0, e.num(40) ?: 0.0, 0.0, 360.0, m, out)
                    "ARC" -> arc(e.num(10) ?: 0.0, e.num(20) ?: 0.0, e.num(40) ?: 0.0, e.num(50) ?: 0.0, e.num(51) ?: 360.0, m, out)
                    "ELLIPSE" -> ellipse(e, m, out)
                    "SPLINE" -> spline(e, m, out)
                    "INSERT" -> if (depth < MAX_DEPTH) insert(e, m, depth, blocks, ::draw, out) else skipped.merge("INSERT", 1, Int::plus)
                    "VERTEX", "SEQEND", "ATTRIB", "ATTDEF" -> Unit
                    else -> skipped.merge(e.type, 1, Int::plus)
                }
            }
        }
        draw(modelEntities, Affine.IDENTITY, 0)
        return DxfDrawing(out.polylines, unitsCode, skipped, out.full)
    }

    private fun addEntity(e: Entity, into: ArrayList<Entity>?, owner: () -> Entity?, setOwner: (Entity?) -> Unit) {
        if (into == null) return
        when (e.type) {
            "POLYLINE" -> { setOwner(e); into += e }
            "VERTEX" -> owner()?.let { it.codes += (-1) to "${e.num(10) ?: 0.0},${e.num(20) ?: 0.0},${e.num(42) ?: 0.0}" }
            "SEQEND" -> setOwner(null)
            else -> into += e
        }
    }

    /** Accumulates polylines with a cap on the total number of points. */
    private class Collector {
        val polylines = ArrayList<FloatArray>()
        private var points = 0
        var full = false
            private set

        fun add(xy: List<Double>) {
            if (xy.size < 4 || xy.any { !it.isFinite() }) return
            if (points + xy.size / 2 > MAX_POINTS) { full = true; return }
            points += xy.size / 2
            polylines += FloatArray(xy.size) { xy[it].toFloat() }
        }
    }

    private fun lwPolyline(e: Entity, m: Affine, out: Collector) {
        val xs = e.all(10); val ys = e.all(20)
        val n = min(xs.size, ys.size)
        if (n < 2) return
        // Bulges (42) belong to the vertex they follow: they come in vertex order, with the vertices that have one.
        val bulges = DoubleArray(n)
        var v = -1
        for ((code, value) in e.codes) when (code) { 10 -> v++; 42 -> if (v in 0 until n) bulges[v] = value.trim().toDoubleOrNull() ?: 0.0 }
        val closed = (e.first(70)?.trim()?.toIntOrNull() ?: 0) and 1 != 0
        path(xs.take(n), ys.take(n), bulges.toList(), closed, m, out)
    }

    private fun polyline(e: Entity, m: Affine, out: Collector) {
        val rows = e.codes.filter { it.first == -1 }.map { it.second.split(",") }
        val xs = rows.map { it[0].toDouble() }; val ys = rows.map { it[1].toDouble() }; val bulges = rows.map { it[2].toDouble() }
        if (xs.size < 2) return
        val closed = (e.first(70)?.trim()?.toIntOrNull() ?: 0) and 1 != 0
        path(xs, ys, bulges, closed, m, out)
    }

    private fun path(xs: List<Double>, ys: List<Double>, bulges: List<Double>, closed: Boolean, m: Affine, out: Collector) {
        val pts = ArrayList<Double>()
        val n = xs.size
        val last = if (closed) n else n - 1
        for (i in 0 until last) {
            val j = (i + 1) % n
            if (i == 0) { pts += m.x(xs[i], ys[i]); pts += m.y(xs[i], ys[i]) }
            val bulge = bulges.getOrElse(i) { 0.0 }
            if (abs(bulge) > 1e-9) {
                val dx = xs[j] - xs[i]; val dy = ys[j] - ys[i]
                val chord = hypot(dx, dy)
                if (chord > 0) {
                    val sagitta = bulge * chord / 2
                    val radius = (chord * chord / 4 + sagitta * sagitta) / (2 * abs(sagitta))
                    val theta = 4 * kotlin.math.atan(abs(bulge))
                    val sign = if (bulge > 0) 1 else -1
                    // Centre: from the chord midpoint, perpendicular, at the distance that makes the arc.
                    val mx = (xs[i] + xs[j]) / 2; val my = (ys[i] + ys[j]) / 2
                    val h = radius - abs(sagitta)
                    val off = if (abs(bulge) > 1) -h else h
                    val cx = mx - sign * off * dy / chord; val cy = my + sign * off * dx / chord
                    val a0 = atan2(ys[i] - cy, xs[i] - cx)
                    val steps = max(2, ceil(Math.toDegrees(theta) / ARC_STEP_DEG).toInt())
                    for (s in 1..steps) {
                        val a = a0 + sign * theta * s / steps
                        pts += m.x(cx + radius * cos(a), cy + radius * sin(a)); pts += m.y(cx + radius * cos(a), cy + radius * sin(a))
                    }
                    continue
                }
            }
            pts += m.x(xs[j], ys[j]); pts += m.y(xs[j], ys[j])
        }
        out.add(pts)
    }

    private fun arc(cx: Double, cy: Double, r: Double, startDeg: Double, endDeg: Double, m: Affine, out: Collector) {
        if (r <= 0) return
        var sweep = endDeg - startDeg
        if (sweep <= 0) sweep += 360.0
        val steps = max(4, ceil(sweep / ARC_STEP_DEG).toInt())
        val pts = ArrayList<Double>()
        for (s in 0..steps) {
            val a = Math.toRadians(startDeg + sweep * s / steps)
            pts += m.x(cx + r * cos(a), cy + r * sin(a)); pts += m.y(cx + r * cos(a), cy + r * sin(a))
        }
        out.add(pts)
    }

    private fun ellipse(e: Entity, m: Affine, out: Collector) {
        val cx = e.num(10) ?: return; val cy = e.num(20) ?: return
        val ax = e.num(11) ?: return; val ay = e.num(21) ?: return
        val ratio = e.num(40) ?: 1.0
        val t0 = e.num(41) ?: 0.0; var t1 = e.num(42) ?: (2 * PI)
        if (t1 <= t0) t1 += 2 * PI
        val steps = max(8, ceil(Math.toDegrees(t1 - t0) / ARC_STEP_DEG).toInt())
        val pts = ArrayList<Double>()
        for (s in 0..steps) {
            val t = t0 + (t1 - t0) * s / steps
            val px = cx + ax * cos(t) - ay * ratio * sin(t); val py = cy + ay * cos(t) + ax * ratio * sin(t)
            pts += m.x(px, py); pts += m.y(px, py)
        }
        out.add(pts)
    }

    private fun spline(e: Entity, m: Affine, out: Collector) {
        // Fit points when the file has them (the curve goes through them); otherwise the control polygon (a close, if rough, outline).
        var xs = e.all(11); var ys = e.all(21)
        if (xs.size < 2) { xs = e.all(10); ys = e.all(20) }
        val n = min(xs.size, ys.size)
        if (n < 2) return
        out.add((0 until n).flatMap { listOf(m.x(xs[it], ys[it]), m.y(xs[it], ys[it])) })
    }

    private fun insert(e: Entity, m: Affine, depth: Int, blocks: Map<String, Block>, draw: (List<Entity>, Affine, Int) -> Unit, out: Collector) {
        val block = blocks[e.first(2)] ?: return
        val ix = e.num(10) ?: 0.0; val iy = e.num(20) ?: 0.0
        val sx = e.num(41) ?: 1.0; val sy = e.num(42) ?: sx.takeIf { e.num(42) == null && e.num(41) != null } ?: 1.0
        val rot = Math.toRadians(e.num(50) ?: 0.0)
        val cols = max(1, e.first(70)?.trim()?.toIntOrNull() ?: 1); val rows = max(1, e.first(71)?.trim()?.toIntOrNull() ?: 1)
        val dc = e.num(44) ?: 0.0; val dr = e.num(45) ?: 0.0
        if (cols.toLong() * rows > MAX_INSERTS) return
        for (r in 0 until rows) for (c in 0 until cols) {
            if (out.full) return
            // Block coordinates → minus the base point, scaled, rotated, moved to the insertion point (and the array offset).
            val local = Affine(1.0, 0.0, 0.0, 1.0, -block.baseX, -block.baseY)
            val scale = Affine(sx, 0.0, 0.0, sy, 0.0, 0.0)
            val rotate = Affine(cos(rot), sin(rot), -sin(rot), cos(rot), 0.0, 0.0)
            val cx = c * dc; val cy = r * dr
            val place = Affine(1.0, 0.0, 0.0, 1.0, ix + cx * cos(rot) - cy * sin(rot), iy + cx * sin(rot) + cy * cos(rot))
            draw(block.entities, local.then(scale).then(rotate).then(place).then(m), depth + 1)
        }
    }
}
