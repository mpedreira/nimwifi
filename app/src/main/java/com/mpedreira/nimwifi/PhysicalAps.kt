package com.mpedreira.nimwifi

/**
 * Which **physical** AP a radio (BSSID) belongs to, from the APs the user placed on the floor: each AP's radios (`ApMark.bssids`)
 * as they were in the layout in force **when the reading was taken**. Never inferred from a likeness of MACs or from the vendor:
 * a radio that no placed AP claims is simply unidentified. Pure, tested on the JVM.
 */
data class PhysicalAps(private val history: ApHistory?, private val groups: List<RadioGroup> = emptyList()) {
    /** Whether any radio is known to be some AP's (a placed AP's or a group's): without it every radio stands for itself, as before. */
    val mapped: Boolean get() = groups.isNotEmpty() || history?.versions?.any { v -> v.layout.aps.any { it.bssids.isNotEmpty() } } == true

    /**
     * The identity of the AP that owned [bssid] at [instant]: a placed AP (the layout in force then), else a group the user made, else
     * null (no one claims it). A placed AP wins over a group; a group has no history, so it applies to every capture.
     */
    fun resolve(bssid: String, instant: Long): String? {
        val wanted = bssid.lowercase()
        history?.layoutAt(instant)?.aps?.firstOrNull { wanted in it.bssids }?.let { return it.id }
        return groups.firstOrNull { wanted in it.bssids }?.let { "group:${it.id}" }
    }

    companion object {
        val NONE = PhysicalAps(null)
    }
}

/** What a point can say about its second AP. */
object SecondAp {
    /** No radios are mapped to APs: judged by distinct BSSIDs, as before. */
    const val BY_BSSID = "by_bssid"
    /** Two different physical APs reach the thresholds. */
    const val CONFIRMED = "confirmed"
    /** Even counting every unidentified radio as a different AP there is no second one: ruled out. */
    const val DISCARDED = "discarded"
    /** Only unidentified radios could be the second AP: it can be neither confirmed nor ruled out. */
    const val UNCONFIRMED = "unconfirmed"

    data class Heard(val bssid: String, val level: Int)

    data class Result(
        val evidence: String,
        /** The strongest radio of the second AP (a physical one when it is confirmed), for display. */
        val second: Heard?,
        /** Radios heard at or above the second-AP threshold that no placed AP claims. */
        val unidentified: List<Heard>
    )

    /**
     * [heard]: the radios of the SSID (in the scope judged) in the latest valid scan, strongest first, one per BSSID; [instant] is when
     * that scan was taken, which decides which version of the layout resolves them.
     */
    fun evaluate(heard: List<Heard>, physical: PhysicalAps, instant: Long, weakDbm: Int, secondaryDbm: Int): Result {
        fun reaches(first: Int?, second: Int?) = first != null && first >= weakDbm && second != null && second >= secondaryDbm
        if (!physical.mapped) {
            val second = heard.getOrNull(1)
            return Result(BY_BSSID, second, emptyList())
        }
        // One entry per physical AP (its strongest radio); every unidentified radio stands for itself.
        val resolved = LinkedHashMap<String, Heard>()
        val unidentified = mutableListOf<Heard>()
        for (h in heard) {
            val id = physical.resolve(h.bssid, instant)
            if (id == null) unidentified += h else if (id !in resolved) resolved[id] = h
        }
        val confirmed = resolved.values.sortedByDescending { it.level }
        val optimistic = (confirmed + unidentified).sortedByDescending { it.level }
        val stranger = unidentified.filter { it.level >= secondaryDbm }
        return when {
            reaches(confirmed.getOrNull(0)?.level, confirmed.getOrNull(1)?.level) -> Result(CONFIRMED, confirmed[1], stranger)
            reaches(optimistic.getOrNull(0)?.level, optimistic.getOrNull(1)?.level) -> Result(UNCONFIRMED, optimistic[1], stranger)
            else -> Result(DISCARDED, optimistic.getOrNull(1), stranger)
        }
    }
}
