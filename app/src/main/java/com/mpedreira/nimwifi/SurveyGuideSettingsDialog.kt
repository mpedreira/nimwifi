package com.mpedreira.nimwifi

import android.content.Context
import androidx.core.content.edit

/**
 * Per-device storage of [SurveyGuideSettings] and the other survey options.
 *
 * Two levels: the **defaults** (edited from the projects screen) and, when [projectId] is set, the
 * project's own values. A project reads the default of every option it has not changed; changing
 * one in the project writes only that option for that project, so later changes to the defaults
 * still reach the options it never touched.
 */
class SurveyGuideSettingsStore(context: Context, projectId: String? = null) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The project whose values are read and written; null = the defaults. Set when a project is opened. */
    var projectId: String? = projectId

    private fun scoped(key: String) = projectId?.let { "project/$it/$key" }

    private fun bool(key: String, fallback: Boolean): Boolean =
        scoped(key)?.takeIf(prefs::contains)?.let { prefs.getBoolean(it, fallback) } ?: prefs.getBoolean(key, fallback)

    private fun float(key: String, fallback: Float): Float =
        scoped(key)?.takeIf(prefs::contains)?.let { prefs.getFloat(it, fallback) } ?: prefs.getFloat(key, fallback)

    private fun int(key: String): Int? =
        scoped(key)?.takeIf(prefs::contains)?.let { prefs.getInt(it, 0) } ?: if (prefs.contains(key)) prefs.getInt(key, 0) else null

    private fun string(key: String): String? =
        scoped(key)?.takeIf(prefs::contains)?.let { prefs.getString(it, null) } ?: prefs.getString(key, null)

    private fun putBool(key: String, v: Boolean) = prefs.edit { putBoolean(scoped(key) ?: key, v) }

    /** *Foreign APs*: show them on the plan, the weakest signal that counts, and whether radios with your own network's name are told apart. */
    fun rogueEnabled(): Boolean = bool(ROGUE_ENABLED, false)
    fun setRogueEnabled(v: Boolean) = putBool(ROGUE_ENABLED, v)
    fun rogueMinDbm(): Int = (int(ROGUE_MIN) ?: RogueAps.DEFAULT_MIN_DBM).coerceIn(RogueAps.MIN_ALLOWED_DBM, RogueAps.MAX_ALLOWED_DBM)
    fun setRogueMinDbm(v: Int) { prefs.edit { putInt(scoped(ROGUE_MIN) ?: ROGUE_MIN, v.coerceIn(RogueAps.MIN_ALLOWED_DBM, RogueAps.MAX_ALLOWED_DBM)) } }
    fun rogueFlagOwnNetwork(): Boolean = bool(ROGUE_OWN, true)
    fun setRogueFlagOwnNetwork(v: Boolean) = putBool(ROGUE_OWN, v)

    /** The Wi-Fi optimization options (profile, connection mode, backhaul), the project's over the defaults. */
    fun optimization(): WifiOptimization = WifiOptimization(
        profile = OptimizationProfile.of(string(OPT_PROFILE)),
        connection = ConnectionMode.of(string(OPT_CONNECTION)),
        backhaulBand = string(OPT_BACKHAUL_BAND)?.takeIf { it in WifiBands.ORDER }.orEmpty(),
        backhaulMinDbm = (int(OPT_BACKHAUL_MIN) ?: WifiOptimization.DEFAULT_BACKHAUL_MIN_DBM)
            .coerceIn(WifiOptimization.MIN_BACKHAUL_DBM, WifiOptimization.MAX_BACKHAUL_DBM)
    )

    fun saveOptimization(o: WifiOptimization) {
        prefs.edit {
            putString(scoped(OPT_PROFILE) ?: OPT_PROFILE, o.profile.id)
            putString(scoped(OPT_CONNECTION) ?: OPT_CONNECTION, o.connection.id)
            putString(scoped(OPT_BACKHAUL_BAND) ?: OPT_BACKHAUL_BAND, o.backhaulBand)
            putInt(scoped(OPT_BACKHAUL_MIN) ?: OPT_BACKHAUL_MIN, o.backhaulMinDbm)
        }
    }

    /** What Home mode plans with: the guide settings and the optimization options, from the one place. */
    fun homeParams(unsupportedBands: Set<String> = emptySet()): HomeParams = EffectiveHomeParams.from(load(), optimization(), unsupportedBands = unsupportedBands)

    fun load(): SurveyGuideSettings {
        val defaults = SurveyGuideSettings()
        return SurveyGuideSettings(
            enabled = bool(ENABLED, defaults.enabled),
            suggestPoint = bool(SUGGEST, defaults.suggestPoint),
            spacingMeters = float(SPACING, defaults.spacingMeters.toFloat()).toDouble(),
            coverageRadiusMeters = float(RADIUS, defaults.coverageRadiusMeters.toFloat()).toDouble(),
            ssidFilter = string(SSID) ?: defaults.ssidFilter,
            bandFilter = string(BAND) ?: defaults.bandFilter,
            profile = string(PROFILE) ?: defaults.profile,
            customPrimaryDbm = int(CUSTOM_PRIMARY),
            customSecondaryDbm = int(CUSTOM_SECONDARY)
        ).sanitized()
    }

    fun save(settings: SurveyGuideSettings) {
        val clean = settings.sanitized()
        prefs.edit {
            putBoolean(scoped(ENABLED) ?: ENABLED, clean.enabled)
            putBoolean(scoped(SUGGEST) ?: SUGGEST, clean.suggestPoint)
            putFloat(scoped(SPACING) ?: SPACING, clean.spacingMeters.toFloat())
            putFloat(scoped(RADIUS) ?: RADIUS, clean.coverageRadiusMeters.toFloat())
            putString(scoped(SSID) ?: SSID, clean.ssidFilter)
            putString(scoped(BAND) ?: BAND, clean.bandFilter)
            putString(scoped(PROFILE) ?: PROFILE, clean.profile)
            // The custom numbers are kept while a preset is chosen, so going back to «Custom» finds them.
            clean.customPrimaryDbm?.let { putInt(scoped(CUSTOM_PRIMARY) ?: CUSTOM_PRIMARY, it) } ?: remove(scoped(CUSTOM_PRIMARY) ?: CUSTOM_PRIMARY)
            clean.customSecondaryDbm?.let { putInt(scoped(CUSTOM_SECONDARY) ?: CUSTOM_SECONDARY, it) } ?: remove(scoped(CUSTOM_SECONDARY) ?: CUSTOM_SECONDARY)
        }
    }

    /** Whether a mode was already chosen for this floor: the start dialogs are asked once per floor. */
    fun modeChosen(projectId: String, floorId: String): Boolean = prefs.getBoolean("mode_chosen/$projectId/$floorId", false)

    fun setModeChosen(projectId: String, floorId: String) = prefs.edit { putBoolean("mode_chosen/$projectId/$floorId", true) }

    /** Whether the scale was already offered for this floor (once; skipping it is allowed). */
    fun scaleAsked(projectId: String, floorId: String): Boolean = prefs.getBoolean("scale_asked/$projectId/$floorId", false)

    fun setScaleAsked(projectId: String, floorId: String) = prefs.edit { putBoolean("scale_asked/$projectId/$floorId", true) }

    /** The confirmation before measuring starts; on by default, and the user can turn it off. */
    fun askBeforeStarting(): Boolean = bool(ASK_BEFORE_START, true)

    fun setAskBeforeStarting(value: Boolean) = putBool(ASK_BEFORE_START, value)

    /** Map points coloured by the report's verdict instead of the signal (the coverage layer stays by signal). */
    fun pointsByVerdict(): Boolean = bool(POINTS_BY_VERDICT, false)

    fun setPointsByVerdict(value: Boolean) = putBool(POINTS_BY_VERDICT, value)

    /**
     * Whether the phone's position is read and recorded (GPS). Off until the user turns it on: no
     * coordinates are read without their say-so, on top of the location permission.
     */
    fun recordGps(): Boolean = bool(RECORD_GPS, false)

    fun setRecordGps(value: Boolean) = putBool(RECORD_GPS, value)

    /** The layer in progress on a floor: set when a mode is chosen, cleared by *Finish*. */
    fun layerActive(projectId: String, floorId: String): Boolean = prefs.getBoolean("layer_active/$projectId/$floorId", false)

    fun setLayerActive(projectId: String, floorId: String, value: Boolean) = prefs.edit { putBoolean("layer_active/$projectId/$floorId", value) }

    /** Whether *Measure here* also runs the throughput tests (iPerf3 / Internet), or coverage only. Coverage only by default. */
    fun measureWithPerformance(): Boolean = bool(MEASURE_PERF, false)

    fun setMeasureWithPerformance(value: Boolean) = putBool(MEASURE_PERF, value)

    private companion object {
        const val ROGUE_ENABLED = "rogue_enabled"
        const val ROGUE_MIN = "rogue_min_dbm"
        const val ROGUE_OWN = "rogue_flag_own"
        const val OPT_PROFILE = "opt_profile"
        const val OPT_CONNECTION = "opt_connection"
        const val OPT_BACKHAUL_BAND = "opt_backhaul_band"
        const val OPT_BACKHAUL_MIN = "opt_backhaul_min"
        const val MEASURE_PERF = "measure_performance"

        const val POINTS_BY_VERDICT = "points_by_verdict"
        const val ASK_BEFORE_START = "ask_before_start"
        const val RECORD_GPS = "record_gps"
        const val PREFS = "survey_guide_settings"
        const val ENABLED = "enabled"
        const val SUGGEST = "suggest_point"
        const val SPACING = "spacing_m"
        const val RADIUS = "radius_m"
        const val SSID = "ssid_filter"
        const val BAND = "band_filter"
        const val PROFILE = "signal_profile"
        const val CUSTOM_PRIMARY = "custom_primary_dbm"
        const val CUSTOM_SECONDARY = "custom_secondary_dbm"
    }
}
