package com.mpedreira.nimwifi

/**
 * What the screens of dated measurements show: the coverage of each measurement (the evolution),
 * and the comparison of two. Plain Kotlin over [MeasurementData]; signal only, never Internet speed.
 */
object MeasurementReport {
    /** Every valid scan of the measurement as a scan of the mesh's network, positions in metres. */
    fun meshScans(data: MeasurementData, ssid: String, metersPerUnit: Double?): List<MeshScan> {
        val k = HomeBridge.scale(metersPerUnit)
        return data.scanPoints.filter(SsidCoverage::isValidScan).map { p ->
            MeshScan(
                pointId = p.pointId ?: "${p.x.toInt()},${p.y.toInt()}",
                x = p.x * k, y = p.y * k, at = p.timestamp,
                signals = p.wifiNetworks.filter { it.ssid == ssid }.mapNotNull { n ->
                    WifiBands.of(n.frequency)?.let { HomeSignal(n.bssid.lowercase(), it, n.level) }
                }
            )
        }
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
        MeshSet(meshScans(before, ssid, metersPerUnit), nodesBefore), MeshSet(meshScans(after, ssid, metersPerUnit), nodesAfter), params
    )
}
