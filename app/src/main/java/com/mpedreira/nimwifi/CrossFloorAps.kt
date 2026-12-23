package com.mpedreira.nimwifi

/**
 * *APs of other floors*: which of the APs placed on **another** floor are heard on a floor, from the readings
 * alone. No model of the building, no alignment between plans and no loss between floors: an AP placed on
 * floor A owns some radios (BSSIDs); if a reading taken on floor B hears one of them, that AP reaches floor B.
 * It needs the radios of the APs to be known. Pure, tested on the JVM.
 */
object CrossFloorAps {
    /** One floor's readings and the APs placed on it (the layout in force at each reading is the one used). */
    data class FloorInput(val id: String, val name: String, val scans: List<ScanPoint>, val history: ApHistory?)

    /** An AP of another floor heard on a floor: where it was placed, how strongly at best and in how many points. */
    data class Heard(
        val apFloorId: String, val apFloorName: String, val apId: String, val apName: String,
        val bestDbm: Int, val points: Int
    )

    /** What reaches [floorId] from the other floors, strongest first (empty if nothing does). */
    data class FloorReport(val floorId: String, val floorName: String, val points: Int, val heard: List<Heard>)

    private class Acc(val owner: FloorInput, val ap: ApMark, val points: MutableSet<String> = HashSet(), var best: Int = Int.MIN_VALUE)

    /** Only floors that have readings are reported; a floor whose neighbours have no known radios reports nothing heard. */
    fun of(floors: List<FloorInput>, minDbm: Int = RogueAps.DEFAULT_MIN_DBM): List<FloorReport> {
        if (floors.size < 2) return emptyList()
        return floors.filter { it.scans.isNotEmpty() }.map { floor ->
            val latest = floor.scans.groupBy { it.pointId ?: "${it.x}-${it.y}" }.mapValues { (_, v) -> v.maxBy { s -> s.timestamp } }
            val by = LinkedHashMap<String, Acc>()
            for ((pointId, scan) in latest) {
                for (n in scan.wifiNetworks) {
                    if (!n.hasSignal() || n.level < minDbm) continue
                    val bssid = n.bssid.lowercase()
                    // A radio of this floor's own APs is not "another floor's".
                    val ownHere = floor.history?.layoutAt(scan.timestamp)?.aps?.any { bssid in it.bssids } == true
                    if (ownHere) continue
                    val owner = floors.asSequence().filter { it.id != floor.id }.mapNotNull { other ->
                        val ap = other.history?.layoutAt(scan.timestamp)?.aps?.firstOrNull { bssid in it.bssids }
                        ap?.let { other to it }
                    }.firstOrNull() ?: continue
                    val a = by.getOrPut("${owner.first.id}/${owner.second.id}") { Acc(owner.first, owner.second) }
                    a.points += pointId
                    if (n.level > a.best) a.best = n.level
                }
            }
            val heard = by.values.map { Heard(it.owner.id, it.owner.name, it.ap.id, it.ap.name, it.best, it.points.size) }
                .sortedByDescending { it.bestDbm }
            FloorReport(floor.id, floor.name, latest.size, heard)
        }
    }

    /** Whether any floor has APs with radios, which is what makes the question answerable. */
    fun available(floors: List<FloorInput>) = floors.count { f -> f.history?.let(RogueAps::available) == true } > 0
}
