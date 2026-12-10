package com.mpedreira.nimwifi

import android.content.Context
import androidx.core.content.edit

/**
 * The update check's settings on this device. Local only: not part of the importable configuration
 * (an imported file can never turn it on) and excluded from backups. Off until the user turns it on.
 */
class UpdateSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Check automatically when the app starts. Off by default. */
    var enabled: Boolean
        get() = prefs.getBoolean(ENABLED, false)
        set(value) = prefs.edit { putBoolean(ENABLED, value) }

    /** When the last check ended (UTC ms), 0 if never. */
    var lastCheckAt: Long
        get() = prefs.getLong(LAST_CHECK_AT, 0L)
        set(value) = prefs.edit { putLong(LAST_CHECK_AT, value) }

    /** The version the user answered "not now" to; automatic checks do not ask again about it. */
    var skippedVersionCode: Int
        get() = prefs.getInt(SKIPPED_VERSION_CODE, 0)
        set(value) = prefs.edit { putInt(SKIPPED_VERSION_CODE, value) }

    /** Why the last installation did not finish (from Android's installer), shown once. */
    var lastInstallError: String?
        get() = prefs.getString(LAST_INSTALL_ERROR, null)
        set(value) = prefs.edit { if (value == null) remove(LAST_INSTALL_ERROR) else putString(LAST_INSTALL_ERROR, value) }

    private companion object {
        const val PREFS = "app_update"
        const val ENABLED = "enabled"
        const val LAST_CHECK_AT = "last_check_at"
        const val SKIPPED_VERSION_CODE = "skipped_version_code"
        const val LAST_INSTALL_ERROR = "last_install_error"
    }
}
