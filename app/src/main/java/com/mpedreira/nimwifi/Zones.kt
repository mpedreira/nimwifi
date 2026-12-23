package com.mpedreira.nimwifi

/**
 * Zones of work (docks, picking, forklift aisles) as a label on planned points: a point template can carry a `zone` for each point.
 * A zone is only the set of its points, so the summary says how many were planned, measured, met the criteria, failed or are still to
 * measure. A zone nobody planned points for does not exist here: leaving it out is deliberate, a planned point not measured is pending.
 * Pure, tested on the JVM.
 */
object Zones {
    /** [passing] + [failing] + [inconclusive] = [measured]; [pending] = planned points with no valid scan yet. */
    data class Summary(
        val zone: String,
        val planned: Int,
        val measured: Int,
        val passing: Int,
        val failing: Int,
        val inconclusive: Int,
        val pending: Int
    ) {
        /** «Muelle 4: 9 de 12 puntos medidos, 2 fallan y 3 pendientes». */
        fun sentence(): String = "$zone: $measured de $planned puntos medidos, $failing ${if (failing == 1) "falla" else "fallan"} y $pending ${if (pending == 1) "pendiente" else "pendientes"}"
    }

    fun summarize(planned: List<PlannedPoint>, coverage: List<PointCoverage>, verdict: SsidVerdict?): List<Summary> {
        val byPoint = coverage.associateBy { it.pointId }
        val states = verdict?.points?.associate { it.pointId to it.state }.orEmpty()
        return planned.filter { !it.zone.isNullOrBlank() }.groupBy { it.zone!!.trim() }.map { (zone, points) ->
            val measured = points.filter { (byPoint[it.pointId]?.state ?: PointState.NOT_MEASURED) != PointState.NOT_MEASURED }
            val of = measured.map { states[it.pointId] }
            Summary(
                zone = zone,
                planned = points.size,
                measured = measured.size,
                passing = of.count { it == VerdictState.PASS },
                failing = of.count { it == VerdictState.FAIL },
                inconclusive = of.count { it == VerdictState.MISSING || it == null },
                pending = points.size - measured.size
            )
        }.sortedBy { it.zone.lowercase() }
    }
}
