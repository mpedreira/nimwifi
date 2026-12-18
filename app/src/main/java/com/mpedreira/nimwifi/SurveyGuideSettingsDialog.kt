package com.mpedreira.nimwifi

import android.annotation.SuppressLint
import android.content.Context
import android.widget.CheckBox
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import java.util.Locale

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

    private companion object {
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

/** Dialog that edits [SurveyGuideSettingsStore]; [onSaved] lets the screen redraw the guide. */
object SurveyGuideSettingsDialog {
    @SuppressLint("InflateParams") // dialog content has no parent until the dialog attaches it
    fun show(activity: AppCompatActivity, store: SurveyGuideSettingsStore, onSaved: () -> Unit) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_survey_guide_settings, null)
        val enabled = view.findViewById<CheckBox>(R.id.guideEnabled)
        val suggest = view.findViewById<CheckBox>(R.id.guideSuggest)
        val gps = view.findViewById<CheckBox>(R.id.guideRecordGps)
        val byVerdict = view.findViewById<CheckBox>(R.id.guidePointsByVerdict)
        gps.isChecked = store.recordGps()
        byVerdict.isChecked = store.pointsByVerdict()
        // Turning the position on is always an explicit choice, after being told what it does.
        gps.setOnCheckedChangeListener { box, on ->
            if (!on || !box.isPressed) return@setOnCheckedChangeListener
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.record_gps_title)
                .setMessage(R.string.record_gps_message)
                .setPositiveButton(R.string.record_gps_turn_on, null)
                .setNegativeButton(android.R.string.cancel) { _, _ -> box.isChecked = false }
                .setOnCancelListener { box.isChecked = false }
                .show()
        }
        val askBeforeStart = view.findViewById<CheckBox>(R.id.guideAskBeforeStart)
        askBeforeStart.isChecked = store.askBeforeStarting()
        val spacing = view.findViewById<TextInputEditText>(R.id.guideSpacing)
        val radius = view.findViewById<TextInputEditText>(R.id.guideRadius)
        val ssid = view.findViewById<TextInputEditText>(R.id.guideSsid)
        val profiles = view.findViewById<android.widget.RadioGroup>(R.id.guideProfile)
        val customPrimary = view.findViewById<TextInputEditText>(R.id.guideCustomPrimary)
        val customSecondary = view.findViewById<TextInputEditText>(R.id.guideCustomSecondary)
        val profileButtons = mapOf(
            SignalProfile.PDA.id to R.id.guideProfilePda, SignalProfile.VOICE.id to R.id.guideProfileVoice,
            SignalProfile.DATA.id to R.id.guideProfileData, SignalProfile.CUSTOM_ID to R.id.guideProfileCustom
        )
        fun customChosen() = profiles.checkedRadioButtonId == R.id.guideProfileCustom
        fun syncCustomFields() {
            customPrimary.isEnabled = customChosen()
            customSecondary.isEnabled = customChosen()
        }
        profiles.setOnCheckedChangeListener { _, _ -> syncCustomFields() }

        fun fill(settings: SurveyGuideSettings) {
            enabled.isChecked = settings.enabled
            suggest.isChecked = settings.suggestPoint
            spacing.setText(meters(settings.spacingMeters))
            radius.setText(meters(settings.coverageRadiusMeters))
            ssid.setText(settings.ssidFilter)
            profiles.check(profileButtons.getValue(settings.signal.id))
            // Before any custom value exists the fields start from the thresholds in force.
            customPrimary.setText(dbm(settings.customPrimaryDbm ?: settings.signal.primaryDbm))
            customSecondary.setText(dbm(settings.customSecondaryDbm ?: settings.signal.secondaryDbm))
            syncCustomFields()
        }

        val current = store.load()
        fill(current)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.guide_settings_title)
            .setView(view)
            .setPositiveButton(R.string.action_ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.throughput_restore_defaults, null)
            .show()
        // OK stays open while the custom numbers are not valid dBm levels, and says why.
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val primary = parseDbm(customPrimary)
            val secondary = parseDbm(customSecondary)
            if (customChosen() && (primary == null || secondary == null)) {
                val message = activity.getString(R.string.guide_custom_invalid, SignalThresholds.MIN_DBM, SignalThresholds.MAX_DBM)
                (if (primary == null) customPrimary else customSecondary).error = message
                return@setOnClickListener
            }
            store.setAskBeforeStarting(askBeforeStart.isChecked)
            store.setRecordGps(gps.isChecked)
            store.setPointsByVerdict(byVerdict.isChecked)
            store.save(
                SurveyGuideSettings(
                    enabled = enabled.isChecked,
                    suggestPoint = suggest.isChecked,
                    spacingMeters = parse(spacing) ?: current.spacingMeters,
                    coverageRadiusMeters = parse(radius) ?: current.coverageRadiusMeters,
                    ssidFilter = ssid.text?.toString().orEmpty(),
                    profile = profileButtons.entries.firstOrNull { it.value == profiles.checkedRadioButtonId }?.key ?: current.profile,
                    // Kept even with a preset chosen, but only when both are valid.
                    customPrimaryDbm = primary.takeIf { secondary != null } ?: current.customPrimaryDbm,
                    customSecondaryDbm = secondary.takeIf { primary != null } ?: current.customSecondaryDbm
                )
            )
            dialog.dismiss()
            onSaved()
        }
        // Keep the dialog open: restoring defaults only refills the fields.
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            fill(SurveyGuideSettings(ssidFilter = ssid.text?.toString().orEmpty()))
            gps.isChecked = false
            byVerdict.isChecked = false
        }
    }

    /** A signal level in dBm: "-67" or "67" (the sign is implied), within [SignalThresholds.MIN_DBM]..[SignalThresholds.MAX_DBM]. */
    private fun parseDbm(field: TextInputEditText): Int? =
        field.text?.toString()?.trim()?.toIntOrNull()?.let { if (it > 0) -it else it }
            ?.takeIf { it in SignalThresholds.MIN_DBM..SignalThresholds.MAX_DBM }

    /** Accepts "7.5" and "7,5". */
    private fun parse(field: TextInputEditText): Double? =
        field.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull()

    private fun dbm(value: Int): String = String.format(Locale.ROOT, "%d", value)

    private fun meters(value: Double): String =
        if (value % 1.0 == 0.0) String.format(Locale.ROOT, "%d", value.toLong()) else String.format(Locale.ROOT, "%.1f", value)
}
