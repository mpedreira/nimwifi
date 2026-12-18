package com.mpedreira.nimwifi

import java.util.Random
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max

/**
 * Simulated houses for the home-mode tests: a floor with walls that cost signal, nodes with a
 * known transmit level and noisy readings. The truth is known, so what the planner recommends and
 * what the before/after comparison says can be judged against it.
 */
internal class SimWall(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val lossDb: Double)

/** Per band: level at 1 m, exponent and how much more a wall costs (6 GHz crosses walls worse). */
internal class SimBandPhysics(val p0: Double, val exponent: Double, val wallFactor: Double)

internal class SimHouse(
    val widthM: Double,
    val heightM: Double,
    val walls: List<SimWall>,
    val noiseDb: Double,
    seed: Long,
    val outline: List<HomePoint>? = null,
    /** Also a 2.4 GHz radio per node (it crosses walls better than 5 and 6 GHz). Off for the older tests. */
    withB24: Boolean = false
) {
    private val random = Random(seed)
    val physics = (if (withB24) mapOf(WifiBands.B24 to SimBandPhysics(-30.0, 2.4, 0.6)) else emptyMap()) +
        mapOf(WifiBands.B5 to SimBandPhysics(-34.0, 2.7, 1.0), WifiBands.B6 to SimBandPhysics(-37.0, 3.0, 1.3))
    val floor get() = HomeFloor(widthM, heightM, outline)

    private fun crosses(a: SimWall, x1: Double, y1: Double, x2: Double, y2: Double): Boolean {
        fun side(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double) = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        val d1 = side(a.x1, a.y1, a.x2, a.y2, x1, y1)
        val d2 = side(a.x1, a.y1, a.x2, a.y2, x2, y2)
        val d3 = side(x1, y1, x2, y2, a.x1, a.y1)
        val d4 = side(x1, y1, x2, y2, a.x2, a.y2)
        return d1 * d2 < 0 && d3 * d4 < 0
    }

    /** The true signal of a node (level [p0Shift] dB from the standard one) at a position, without noise. */
    fun truth(band: String, nx: Double, ny: Double, x: Double, y: Double): Double {
        val phy = physics.getValue(band)
        val wallLoss = walls.filter { crosses(it, nx, ny, x, y) }.sumOf { it.lossDb * phy.wallFactor }
        return phy.p0 - 10.0 * phy.exponent * log10(max(hypot(nx - x, ny - y), 1.0)) - wallLoss
    }

    fun node(id: String, x: Double, y: Double) = HomeNode(id, x, y, physics.keys.map { "$id-$it" }.toSet())

    /** A scan at a position: every node's radios per band, with noise; what is below −90 is not heard. */
    fun scan(nodes: List<HomeNode>, x: Double, y: Double, bands: Set<String> = physics.keys): HomeReading =
        HomeReading(x, y, nodes.flatMap { n ->
            bands.mapNotNull { b ->
                val rssi = truth(b, n.x, n.y, x, y) + random.nextGaussian() * noiseDb
                if (rssi < -90) null else HomeSignal("${n.id}-$b", b, Math.round(rssi).toInt())
            }
        })

    fun cells(step: Double = 1.0): List<HomePoint> {
        val out = mutableListOf<HomePoint>()
        var y = step / 2
        while (y < heightM) {
            var x = step / 2
            while (x < widthM) { if (floor.contains(x, y)) out += HomePoint(x, y); x += step }
            y += step
        }
        return out
    }
}
