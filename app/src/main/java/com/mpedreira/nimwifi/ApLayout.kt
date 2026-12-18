package com.mpedreira.nimwifi

import java.util.Locale

/**
 * An access point the user placed on the plan, in floor-plan pixels. The placement belongs to the
 * **floor**, not to a measurement: the same APs are there in every dated measurement of the plan,
 * whatever the mode used to measure. A small house has 1 to 3; a big site can have dozens.
 */
@JsonModel
data class ApMark(
    val id: String,
    val name: String,
    val x: Float,
    val y: Float,
    /** The main router of the network (at most one per floor); Home mode starts from it. */
    val router: Boolean = false,
    /** Radios (BSSIDs, lower case) this AP is known by; optional, they let the analysis name what it hears. */
    val bssids: List<String> = emptyList()
)

@JsonModel
data class ApLayout(val aps: List<ApMark> = emptyList()) {
    val routerAp: ApMark? get() = aps.firstOrNull { it.router }
}

/** Edits of an [ApLayout]. Pure: every call returns a new layout, nothing is shared. */
object ApLayoutOps {
    const val MAX_APS = 200

    /** Adds an AP at [x],[y] named «AP n» with the lowest free number; refused (same layout) beyond [MAX_APS]. */
    fun add(layout: ApLayout, x: Float, y: Float, name: String? = null, router: Boolean = false): ApLayout {
        if (layout.aps.size >= MAX_APS) return layout
        var n = 1
        while (layout.aps.any { it.id == "ap-$n" }) n++
        val label = name?.trim().takeUnless { it.isNullOrEmpty() } ?: uniqueName(layout, "AP $n")
        val mark = ApMark("ap-$n", label, x, y, router = false)
        val added = layout.copy(aps = layout.aps + mark)
        return if (router) setRouter(added, mark.id) else added
    }

    private fun uniqueName(layout: ApLayout, wanted: String): String {
        if (layout.aps.none { it.name == wanted }) return wanted
        var i = 2
        while (layout.aps.any { it.name == "$wanted ($i)" }) i++
        return "$wanted ($i)"
    }

    fun move(layout: ApLayout, id: String, x: Float, y: Float) = update(layout, id) { it.copy(x = x, y = y) }

    fun rename(layout: ApLayout, id: String, name: String): ApLayout {
        val clean = name.trim()
        if (clean.isEmpty() || layout.aps.any { it.id != id && it.name.equals(clean, ignoreCase = true) }) return layout
        return update(layout, id) { it.copy(name = clean) }
    }

    /** Marks [id] as the router (and no other); clearing it leaves the floor without one. */
    fun setRouter(layout: ApLayout, id: String, router: Boolean = true) =
        layout.copy(aps = layout.aps.map { it.copy(router = router && it.id == id) })

    fun setBssids(layout: ApLayout, id: String, bssids: List<String>): ApLayout {
        val clean = bssids.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
        // A radio belongs to one AP: it leaves the others.
        return layout.copy(aps = layout.aps.map { if (it.id == id) it.copy(bssids = clean) else it.copy(bssids = it.bssids - clean.toSet()) })
    }

    fun remove(layout: ApLayout, id: String) = layout.copy(aps = layout.aps.filterNot { it.id == id })

    /** The AP closest to [x],[y] within [radiusPx], or null. */
    fun nearest(layout: ApLayout, x: Float, y: Float, radiusPx: Float): ApMark? =
        layout.aps.minByOrNull { Math.hypot((it.x - x).toDouble(), (it.y - y).toDouble()) }
            ?.takeIf { Math.hypot((it.x - x).toDouble(), (it.y - y).toDouble()) <= radiusPx }

    private fun update(layout: ApLayout, id: String, change: (ApMark) -> ApMark) =
        layout.copy(aps = layout.aps.map { if (it.id == id) change(it) else it })
}
