package com.mpedreira.nimwifi

/**
 * What the screens of dated measurements show: the coverage of each measurement (the evolution),
 * and the comparison of two. Plain Kotlin over [MeasurementData]; signal only, never Internet speed.
 */
object MeasurementReport {
    /** Every valid scan of the measurement as a scan of the mesh's network, positions in metres. */
    fun meshScans(data: MeasurementData, ssid: String, metersPerUnit: Double?, includeRoutes: Boolean = false): List<MeshScan> {
        val k = HomeBridge.scale(metersPerUnit)
        fun signals(networks: List<WifiNetworkInfo>) = networks.filter { it.ssid == ssid }.mapNotNull { n ->
            WifiBands.of(n.frequency)?.let { HomeSignal(n.bssid.lowercase(), it, n.level) }
        }
        val points = data.scanPoints.filter(SsidCoverage::isValidScan).map { p ->
            MeshScan(pointId = p.pointId ?: "${p.x.toInt()},${p.y.toInt()}", x = p.x * k, y = p.y * k, at = p.timestamp, signals = signals(p.wifiNetworks))
        }
        if (!includeRoutes) return points
        // A continuous route has no points: each of its scans sits where the walk was at that time (interpolated).
        val routes = data.continuousScanSessions.flatMap { session ->
            session.scanResults.mapIndexedNotNull { i, scan ->
                val at = routePosition(session.waypoints, scan.timestamp) ?: return@mapIndexedNotNull null
                if (scan.wifiNetworks.isEmpty()) return@mapIndexedNotNull null
                MeshScan("route-${session.id}-$i", at.first * k, at.second * k, session.startTime + scan.timestamp, signals(scan.wifiNetworks))
            }
        }
        return points + routes
    }

    /** Where the walk was at [t] (ms from its start): linear between the taps, the ends held. Null without taps. */
    fun routePosition(waypoints: List<RoutePointWrapper>, t: Long): Pair<Double, Double>? {
        val w = waypoints.sortedBy { it.timestamp }
        if (w.isEmpty()) return null
        if (t <= w.first().timestamp || w.size == 1) return w.first().x.toDouble() to w.first().y.toDouble()
        if (t >= w.last().timestamp) return w.last().x.toDouble() to w.last().y.toDouble()
        val next = w.indexOfFirst { it.timestamp >= t }
        val a = w[next - 1]
        val b = w[next]
        val span = (b.timestamp - a.timestamp).toDouble()
        val f = if (span <= 0.0) 0.0 else (t - a.timestamp) / span
        return (a.x + (b.x - a.x) * f) to (a.y + (b.y - a.y) * f)
    }

    /** Share of the measured points with enough signal in a band: one line of the evolution. */
    data class BandCoverage(val band: String, val points: Int, val covered: Int) {
        val pct: Double get() = if (points == 0) 0.0 else 100.0 * covered / points
    }

    data class Summary(val points: Int, val bands: List<BandCoverage>)

    /** Bands nobody heard in this measurement are left out, not reported as 0 %. */
    fun summary(data: MeasurementData, ssid: String, metersPerUnit: Double?, coverageMinDbm: Int, bands: List<String> = listOf(WifiBands.B5, WifiBands.B6)): Summary {
        val latest = meshScans(data, ssid, metersPerUnit).groupBy { it.pointId }.values.map { s -> s.maxBy { it.at } }
        val heard = bands.filter { band -> latest.any { s -> s.signals.any { it.band == band } } }
        return Summary(latest.size, heard.map { band ->
            BandCoverage(band, latest.size, latest.count { s -> (s.signals.filter { it.band == band }.maxOfOrNull { it.rssi } ?: Int.MIN_VALUE) >= coverageMinDbm })
        })
    }

    /** The comparison of two measurements of the mesh's network; [nodesBefore]/[nodesAfter] tell which node serves each point. */
    fun compare(
        before: MeasurementData, after: MeasurementData, ssid: String, metersPerUnit: Double?,
        nodesBefore: List<HomeNode> = emptyList(), nodesAfter: List<HomeNode> = emptyList(), params: MeshCompareParams = MeshCompareParams()
    ): MeshComparisonResult = MeshComparison.compare(
        MeshSet(meshScans(before, ssid, metersPerUnit, includeRoutes = true), nodesBefore), MeshSet(meshScans(after, ssid, metersPerUnit, includeRoutes = true), nodesAfter), params
    )

    // --- What the plan shows for a comparison ---------------------------------------------------------

    enum class ChangeKind { BETTER, SAME, WORSE, LOST, GAINED }

    /** One point of the comparison as drawn: where, how it changed and what is written on it. */
    data class ChangeMarker(
        val pointId: String, val x: Double, val y: Double, val kind: ChangeKind, val label: String,
        val beforeDbm: Int?, val afterDbm: Int?
    )

    /**
     * The points of one band, ready to draw. The change is also written (+9, −7, ·, ✕), so colour is
     * never the only way to read it. A point heard in neither measurement has nothing to show.
     */
    fun markers(result: MeshComparisonResult, band: String): List<ChangeMarker> =
        result.changes.filter { it.band == band }.map { c ->
            val kind = when (c.change) {
                Change.IMPROVED -> ChangeKind.BETTER
                Change.WORSE -> ChangeKind.WORSE
                Change.SAME -> ChangeKind.SAME
                Change.NO_LONGER_HEARD -> ChangeKind.LOST
                Change.NOW_HEARD -> ChangeKind.GAINED
            }
            val label = when (kind) {
                ChangeKind.LOST -> "✕"
                ChangeKind.GAINED -> "+"
                ChangeKind.SAME -> "·"
                else -> (c.deltaDb ?: 0).let { if (it > 0) "+$it" else "\u2212${-it}" }
            }
            ChangeMarker(c.pointId, c.x, c.y, kind, label, c.beforeDbm, c.afterDbm)
        }

    /** The bands of a comparison that can be shown, in display order. */
    fun bands(result: MeshComparisonResult): List<String> = result.bands.map { it.band }

    // --- Evolution: the coverage of every measurement, to draw and to read -----------------------------

    /**
     * Share of the scans of the continuous routes of a measurement with enough signal in a band.
     * Null when no route scan heard the band (nothing was measured: it is not a 0 %).
     */
    fun routeCoverage(data: MeasurementData, ssid: String, band: String, coverageMinDbm: Int): BandCoverage? {
        val scans = data.continuousScanSessions.filterNot { it.importedFromEsx }.flatMap { it.scanResults }
        val strongest = scans.map { scan ->
            scan.wifiNetworks.filter { it.ssid == ssid && WifiBands.of(it.frequency) == band }.maxOfOrNull { it.level }
        }
        if (strongest.none { it != null }) return null
        return BandCoverage(band, scans.size, strongest.count { it != null && it >= coverageMinDbm })
    }

    /** One line of the chart: a band measured by points or by routes, one value per measurement (null = not heard). */
    data class Series(val band: String, val routes: Boolean, val values: List<Double?>) {
        val name: String get() = "$band GHz" + if (routes) " ~" else ""
    }

    data class Evolution(val labels: List<String>, val points: List<Int>, val routeScans: List<Int>, val series: List<Series>)

    /**
     * The evolution of a plan: for each measurement, in order, the coverage by points and by routes per
     * band. Bands nobody heard in any measurement have no line. [labels] are one short text per measurement.
     */
    fun evolution(
        measurements: List<Pair<String, MeasurementData>>, ssid: String, metersPerUnit: Double?, coverageMinDbm: Int,
        bands: List<String> = listOf(WifiBands.B5, WifiBands.B6)
    ): Evolution {
        val point = measurements.map { (_, d) -> summary(d, ssid, metersPerUnit, coverageMinDbm, bands) }
        val routes = measurements.map { (_, d) -> bands.associateWith { routeCoverage(d, ssid, it, coverageMinDbm) } }
        val series = buildList {
            for (band in bands) {
                val byPoints = point.map { s -> s.bands.firstOrNull { it.band == band }?.pct }
                if (byPoints.any { it != null }) add(Series(band, false, byPoints))
                val byRoutes = routes.map { it.getValue(band)?.pct }
                if (byRoutes.any { it != null }) add(Series(band, true, byRoutes))
            }
        }
        return Evolution(measurements.map { it.first }, point.map { it.points }, routes.map { r -> r.values.filterNotNull().maxOfOrNull { it.points } ?: 0 }, series)
    }
}
