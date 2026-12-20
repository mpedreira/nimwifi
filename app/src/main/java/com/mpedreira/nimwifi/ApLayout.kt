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
    val bssids: List<String> = emptyList(),
    /** The user chose this AP's radios (even none): the app's proposal never touches them again. */
    val radiosEdited: Boolean = false,
    /** How this AP reaches the network: `wired` or `wireless`. Only asked for when the connection mode is Mixed; null = not said. */
    val connection: String? = null,
    /** Whether the AP may be moved. Null = the default: the router is fixed, the others can be moved. */
    val fixed: Boolean? = null
) {
    val isFixed: Boolean get() = fixed ?: router

    companion object {
        const val WIRED = "wired"
        const val WIRELESS = "wireless"
    }
}

@JsonModel
data class ApLayout(val aps: List<ApMark> = emptyList()) {
    val routerAp: ApMark? get() = aps.firstOrNull { it.router }
}

/** Edits of an [ApLayout]. Pure: every call returns a new layout, nothing is shared. */
object ApLayoutOps {
    /** Not a usage limit (a big site has dozens): only a bound to reject a corrupt file. */
    const val MAX_APS = 2_000

    /** Adds an AP at [x],[y] named «AP n» with the lowest free number; refused (same layout) beyond [MAX_APS]. */
    fun add(layout: ApLayout, x: Float, y: Float, name: String? = null, router: Boolean = false, taken: Set<String> = emptySet()): ApLayout {
        if (layout.aps.size >= MAX_APS) return layout
        var n = 1
        // An id that any AP ever had (in any version) is not given again, even if that AP was deleted.
        while (layout.aps.any { it.id == "ap-$n" } || "ap-$n" in taken) n++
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
        // A radio belongs to one AP: it leaves the others. Setting them by hand protects them from the proposal.
        return layout.copy(aps = layout.aps.map { if (it.id == id) it.copy(bssids = clean, radiosEdited = true) else it.copy(bssids = it.bssids - clean.toSet()) })
    }

    fun setConnection(layout: ApLayout, id: String, connection: String?) =
        update(layout, id) { it.copy(connection = connection?.takeIf { c -> c == ApMark.WIRED || c == ApMark.WIRELESS }) }

    fun setFixed(layout: ApLayout, id: String, fixed: Boolean) = update(layout, id) { it.copy(fixed = fixed) }

    fun remove(layout: ApLayout, id: String) = layout.copy(aps = layout.aps.filterNot { it.id == id })

    /** The AP closest to [x],[y] within [radiusPx], or null. */
    fun nearest(layout: ApLayout, x: Float, y: Float, radiusPx: Float): ApMark? =
        layout.aps.minByOrNull { Math.hypot((it.x - x).toDouble(), (it.y - y).toDouble()) }
            ?.takeIf { Math.hypot((it.x - x).toDouble(), (it.y - y).toDouble()) <= radiusPx }

    private fun update(layout: ApLayout, id: String, change: (ApMark) -> ApMark) =
        layout.copy(aps = layout.aps.map { if (it.id == id) change(it) else it })
}

/**
 * The app's proposal of which radios (BSSIDs) belong to which placed AP, made after the first readings:
 * a radio is taken to belong to the AP closest to where it was heard strongest, and the radios of one
 * AP share their MAC apart from the last byte, so a family follows its strongest member. Only APs whose
 * radios were never chosen are filled; the user edits them with a long press. Pure, tested on the JVM.
 */
object ApRadios {
    private class Heard(val bssid: String, val level: Int, val x: Float, val y: Float)

    /**
     * [ssid] is the network being surveyed (other networks are the neighbours'); [maxDistancePx] is how
     * far from an AP the strongest reading of a radio may be for the AP to claim it.
     */
    fun propose(layout: ApLayout, scans: List<ScanPoint>, ssid: String, maxDistancePx: Float): ApLayout {
        val open = layout.aps.filter { !it.radiosEdited && it.bssids.isEmpty() }
        if (open.isEmpty() || ssid.isBlank()) return layout
        val taken = layout.aps.flatMap { it.bssids }.toSet()
        val strongest = HashMap<String, Heard>()
        for (scan in scans) for (n in scan.wifiNetworks) {
            if (n.ssid != ssid) continue
            val b = n.bssid.lowercase()
            if (b in taken) continue
            val best = strongest[b]
            if (best == null || n.level > best.level) strongest[b] = Heard(b, n.level, scan.x, scan.y)
        }
        // A family (same MAC but the last byte) is one AP: it follows the AP of its strongest radio.
        val families = strongest.values.groupBy { family(it.bssid) }
        val assigned = HashMap<String, MutableList<String>>()
        for (members in families.values) {
            val lead = members.maxByOrNull { it.level } ?: continue
            val ap = open.minByOrNull { Math.hypot((it.x - lead.x).toDouble(), (it.y - lead.y).toDouble()) } ?: continue
            if (Math.hypot((ap.x - lead.x).toDouble(), (ap.y - lead.y).toDouble()) > maxDistancePx) continue
            assigned.getOrPut(ap.id) { mutableListOf() }.addAll(members.map { it.bssid })
        }
        if (assigned.isEmpty()) return layout
        // An AP often broadcasts several networks (the main one, a guest one, IoT…), each with its own radio but the same MAC apart from the
        // last byte: those radios are the same AP's whatever their network, so they come along (they are not foreign).
        val otherNetworks = HashMap<String, MutableSet<String>>()
        for (scan in scans) for (n in scan.wifiNetworks) {
            val b = n.bssid.lowercase()
            if (b !in taken) otherNetworks.getOrPut(family(b)) { HashSet() } += b
        }
        for ((_, list) in assigned) {
            val known = list.map(::family).toSet()
            known.forEach { f -> otherNetworks[f]?.let { list += it } }
        }
        return layout.copy(aps = layout.aps.map { ap -> assigned[ap.id]?.let { ap.copy(bssids = it.distinct().sorted()) } ?: ap })
    }

    /** The MAC without its last byte: the radios of one AP usually differ only there. */
    fun family(bssid: String): String = bssid.lowercase().substringBeforeLast(':')
}

/**
 * *Rogue APs*: the radios heard at a point that belong to none of the user's placed APs (neighbours,
 * an unplaced AP of the same network, a rogue). It needs the radios of the APs to be known: without
 * them nothing can be called foreign, so [available] is false. Pure, tested on the JVM.
 */
object RogueAps {
    const val DEFAULT_MIN_DBM = -85
    const val MIN_ALLOWED_DBM = -100
    const val MAX_ALLOWED_DBM = -40

    /** What a foreign radio is: another network's (a neighbour, a rogue), or one with the name of **your** network that no placed AP owns. */
    enum class Kind { OTHER_NETWORK, SAME_NETWORK_UNPLACED }

    /** What is heard at one measured point: the strongest foreign radio, how many there are and which network. */
    data class Spot(val x: Float, val y: Float, val bestDbm: Int, val radios: Int, val ssid: String, val kind: Kind = Kind.OTHER_NETWORK)

    /** One foreign radio over the whole floor: where it is heard and how strongly. */
    data class Radio(
        val bssid: String, val ssid: String, val band: String?, val channel: Int?,
        val points: Int, val bestDbm: Int, val kind: Kind
    )

    /** The radios of the APs placed in [layout]. */
    fun mine(layout: ApLayout): Set<String> = layout.aps.flatMapTo(HashSet()) { it.bssids }

    /** Foreign radios can only be told apart once at least one AP has its radios. */
    fun available(layout: ApLayout) = mine(layout).isNotEmpty()

    fun available(history: ApHistory) = history.versions.any { available(it.layout) }

    private fun latestPerPoint(scans: List<ScanPoint>) =
        scans.groupBy { it.pointId ?: "${it.x}-${it.y}" }.values.mapNotNull { it.maxByOrNull { s -> s.timestamp } }

    /**
     * What is foreign at each scan: radios that belong to none of the APs **in force when the scan was taken** (so a radio that
     * was yours then is not foreign now, and the other way round), heard at [minDbm] or more. [ownSsid] is the network being
     * surveyed: a foreign radio with its name is told apart (it is usually one of your APs that was never placed).
     */
    private fun foreignAt(scan: ScanPoint, history: ApHistory, minDbm: Int): List<WifiNetworkInfo> {
        val own = mine(history.layoutAt(scan.timestamp))
        return scan.wifiNetworks.filter { it.hasSignal() && it.level >= minDbm && it.bssid.lowercase() !in own }
    }

    private fun kind(n: WifiNetworkInfo, ownSsid: String) =
        if (ownSsid.isNotBlank() && n.ssid == ownSsid) Kind.SAME_NETWORK_UNPLACED else Kind.OTHER_NETWORK

    /** One spot per measured point (its latest scan) that hears at least one foreign radio. */
    fun spots(scans: List<ScanPoint>, history: ApHistory, minDbm: Int = DEFAULT_MIN_DBM, ownSsid: String = ""): List<Spot> {
        if (!available(history)) return emptyList()
        return latestPerPoint(scans).mapNotNull { scan ->
            val foreign = foreignAt(scan, history, minDbm)
            val best = foreign.maxByOrNull { it.level } ?: return@mapNotNull null
            // A radio with the name of your own network is the one that matters most: it makes the spot say so even if a neighbour is stronger.
            val unplaced = foreign.filter { kind(it, ownSsid) == Kind.SAME_NETWORK_UNPLACED }.maxByOrNull { it.level }
            val shown = unplaced ?: best
            Spot(scan.x, scan.y, shown.level, foreign.map { it.bssid.lowercase() }.distinct().size, shown.ssid, kind(shown, ownSsid))
        }
    }

    /** The foreign radios of the whole floor, strongest first, with where and how strongly each is heard. */
    fun radios(scans: List<ScanPoint>, history: ApHistory, minDbm: Int = DEFAULT_MIN_DBM, ownSsid: String = ""): List<Radio> {
        if (!available(history)) return emptyList()
        class Acc(val first: WifiNetworkInfo, val points: MutableSet<String> = HashSet(), var best: Int = Int.MIN_VALUE)
        val by = LinkedHashMap<String, Acc>()
        for (scan in latestPerPoint(scans)) {
            val id = scan.pointId ?: "${scan.x}-${scan.y}"
            for (n in foreignAt(scan, history, minDbm)) {
                val a = by.getOrPut(n.bssid.lowercase()) { Acc(n) }
                a.points += id
                if (n.level > a.best) a.best = n.level
            }
        }
        return by.map { (bssid, a) ->
            Radio(bssid, a.first.ssid, WifiBands.of(a.first.frequency), WifiChannels.channel(a.first.frequency), a.points.size, a.best, kind(a.first, ownSsid))
        }.sortedWith(compareBy<Radio>({ it.kind != Kind.SAME_NETWORK_UNPLACED }, { -it.bestDbm }))
    }
}
