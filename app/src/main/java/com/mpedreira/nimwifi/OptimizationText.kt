package com.mpedreira.nimwifi

import androidx.annotation.StringRes

/** The words for the optimization options and the notes of a recommendation (one place, used by the settings and the result). */
internal object OptimizationText {
    @StringRes
    fun profileName(id: String): Int = when (id) {
        OptimizationProfile.SMART_HOME.id -> R.string.opt_profile_smart_home
        OptimizationProfile.HIGH_PERFORMANCE.id -> R.string.opt_profile_high_performance
        else -> R.string.opt_profile_balanced
    }

    @StringRes
    fun profileDescription(p: OptimizationProfile): Int = when (p) {
        OptimizationProfile.SMART_HOME -> R.string.opt_profile_smart_home_desc
        OptimizationProfile.BALANCED -> R.string.opt_profile_balanced_desc
        OptimizationProfile.HIGH_PERFORMANCE -> R.string.opt_profile_high_performance_desc
    }

    @StringRes
    fun connectionName(c: ConnectionMode): Int = when (c) {
        ConnectionMode.WIRELESS_MESH -> R.string.opt_connection_wireless
        ConnectionMode.WIRED -> R.string.opt_connection_wired
        ConnectionMode.MIXED -> R.string.opt_connection_mixed
        ConnectionMode.UNKNOWN -> R.string.opt_connection_unknown
    }

    /** The sentence that says what the link estimate of the new AP is (and is not); null when nothing needs saying. */
    @StringRes
    fun backhaulNote(n: BackhaulNote): Int? = when (n) {
        BackhaulNote.ESTIMATED -> R.string.opt_backhaul_estimated
        BackhaulNote.WIRED_NEEDS_ETHERNET -> R.string.opt_backhaul_wired
        BackhaulNote.UNKNOWN_NOT_CONFIRMED -> R.string.opt_backhaul_unknown
        BackhaulNote.MIXED_ASSUMED_WIRELESS -> R.string.opt_backhaul_mixed
        BackhaulNote.BAND_WITHOUT_DATA -> R.string.opt_backhaul_no_data
    }
}
