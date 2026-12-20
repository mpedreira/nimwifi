package com.mpedreira.nimwifi

/** Names for what the compare details mention: points by their label (P1…) and APs by their name, never by internal id. */
internal object CompareLabels {
    /** The label of a point; the ids of points are UUIDs and mean nothing to the person reading. */
    fun point(id: String, labels: Map<String, String>): String = labels[id] ?: "?"

    /** «AP 1 ×2, AP 4 ×1»: how many points each AP served, by AP name (an id that is no longer in the layout keeps its id). */
    fun served(counts: Map<String, Int>, apNames: Map<String, String>): String =
        counts.entries.joinToString(", ") { (id, n) -> "${apNames[id] ?: id} ×$n" }
}
