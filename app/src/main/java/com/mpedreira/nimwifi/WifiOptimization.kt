package com.mpedreira.nimwifi

/**
 * What the user wants from the Wi-Fi of a house, as weights over the three bands. It decides which bands
 * count most when a node is placed (and, later, when one is moved). It is **not** a signal profile (those
 * are the thresholds of PDA, voice and data, and are untouched), and it says nothing about speed or
 * stability: it is only how much each band's coverage weighs in the choice.
 */
enum class OptimizationProfile(val id: String, val weights: Map<String, Int>) {
    SMART_HOME("smart_home", mapOf(WifiBands.B24 to 80, WifiBands.B5 to 15, WifiBands.B6 to 5)),
    BALANCED("balanced", mapOf(WifiBands.B24 to 30, WifiBands.B5 to 40, WifiBands.B6 to 30)),
    HIGH_PERFORMANCE("high_performance", mapOf(WifiBands.B24 to 10, WifiBands.B5 to 40, WifiBands.B6 to 50));

    companion object {
        val DEFAULT = BALANCED
        fun of(id: String?): OptimizationProfile = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** How the extra APs reach the network. */
enum class ConnectionMode(val id: String) {
    WIRELESS_MESH("wireless"), WIRED("wired"), MIXED("mixed"), UNKNOWN("unknown");

    companion object {
        val DEFAULT = WIRELESS_MESH
        fun of(id: String?): ConnectionMode = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** The options of Wi-Fi optimization, as stored (project over defaults). */
data class WifiOptimization(
    val profile: OptimizationProfile = OptimizationProfile.DEFAULT,
    val connection: ConnectionMode = ConnectionMode.DEFAULT,
    /** Band of the wireless backhaul: empty = automatic (5 and 6 GHz; 2.4 GHz only when chosen here). */
    val backhaulBand: String = "",
    val backhaulMinDbm: Int = DEFAULT_BACKHAUL_MIN_DBM
) {
    companion object {
        const val DEFAULT_BACKHAUL_MIN_DBM = -62
        const val MIN_BACKHAUL_DBM = -90
        const val MAX_BACKHAUL_DBM = -30
    }
}

/** What the estimate says about the link of the new AP, so the screen and the export never overstate it. */
enum class BackhaulNote {
    /** Wireless, estimated from the readings: it is not a measurement of the real link between APs. */
    ESTIMATED,
    /** Wired: no wireless link is required, but the proposed place needs Ethernet. */
    WIRED_NEEDS_ETHERNET,
    /** The topology is unknown: the link cannot be confirmed and a safer margin was asked for. */
    UNKNOWN_NOT_CONFIRMED,
    /** Mixed: the new AP is planned as wireless (the stricter case); if it will be wired, the constraint is lighter. */
    MIXED_ASSUMED_WIRELESS,
    /** The band chosen for the backhaul has no usable readings (or automatic found none in 5/6 GHz): nothing is substituted. */
    BAND_WITHOUT_DATA
}

/** The parameters a recommendation was made with, saved with it: traceability, never recomputed with today's settings. */
@JsonModel
data class PlanningParams(
    val profile: String = "",
    /** Raw weights of the profile per band (percent), before being normalised over the usable bands. */
    val weights: Map<String, Int> = emptyMap(),
    val connection: String = "",
    val backhaulBand: String = "",
    val backhaulMinDbm: Int = 0,
    val coverageMinDbm: Int = 0,
    val bands: List<String> = emptyList()
)

object BandWeights {
    /**
     * Weights of the usable bands, normalised to sum 1: a band that cannot be used (not heard, not enough
     * readings) leaves its share to the others. Without weights (or all zero) the bands count the same.
     */
    fun normalized(weights: Map<String, Int>, usable: Collection<String>): Map<String, Double> {
        if (usable.isEmpty()) return emptyMap()
        val raw = usable.associateWith { (weights[it] ?: 0).coerceAtLeast(0).toDouble() }
        val sum = raw.values.sum()
        return if (sum <= 0.0) usable.associateWith { 1.0 / usable.size } else raw.mapValues { it.value / sum }
    }
}

/**
 * The single place that turns the user's settings into what Home mode uses. Everything that plans,
 * recommends, compares or exports takes its [HomeParams] from here, so no component keeps its own defaults.
 */
object EffectiveHomeParams {
    /** A wireless link whose topology is unknown must clear the threshold by this much more. */
    const val UNKNOWN_MARGIN_DB = 3

    fun from(guide: SurveyGuideSettings, optimization: WifiOptimization, base: HomeParams = HomeParams(), unsupportedBands: Set<String> = emptySet()): HomeParams {
        val auto = optimization.backhaulBand.isEmpty()
        val minDbm = if (optimization.connection == ConnectionMode.UNKNOWN) optimization.backhaulMinDbm + UNKNOWN_MARGIN_DB else optimization.backhaulMinDbm
        return base.copy(
            bands = WifiBands.ORDER,
            coverageMinDbm = guide.signal.primaryDbm,
            backhaulMinDbm = minDbm,
            backhaulBand = if (auto) null else optimization.backhaulBand,
            newNodeWired = optimization.connection == ConnectionMode.WIRED,
            connection = optimization.connection,
            profileId = optimization.profile.id,
            bandWeights = optimization.profile.weights,
            unsupportedBands = unsupportedBands
        )
    }

    /** What is saved with a recommendation. */
    fun used(p: HomeParams) = PlanningParams(
        profile = p.profileId, weights = p.bandWeights, connection = p.connection.id,
        backhaulBand = p.backhaulBand.orEmpty(), backhaulMinDbm = p.backhaulMinDbm, coverageMinDbm = p.coverageMinDbm, bands = p.bands
    )
}
