package com.mpedreira.nimwifi

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.File
import java.security.MessageDigest

/**
 * Installs a downloaded update. Android itself refuses an APK that is not signed with the key of the
 * installed app; before handing it over this also checks it is this app (package and version) and
 * has the same signing certificate, so a wrong file never reaches the installer. The system asks
 * the user to confirm (and, from Android 12, may skip it for later updates of an app it installed).
 */
object ApkInstaller {
    sealed interface Verified {
        data object Ok : Verified
        data class Rejected(val reason: String) : Verified
    }

    /** The folder updates are downloaded to (cleaned at start and after an install). */
    fun updatesDirectory(context: Context): File = File(context.cacheDir, "updates")

    fun cleanUp(context: Context) {
        runCatching { updatesDirectory(context).deleteRecursively() }
    }

    @Suppress("DEPRECATION") // the PackageInfoFlags overloads need API 33; this app supports 30
    fun verify(context: Context, apk: File, expectedPackage: String, expectedCode: Int): Verified {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return Verified.Rejected("The file is not a valid APK")
        if (archive.packageName != expectedPackage) return Verified.Rejected("The APK is for another app (${archive.packageName})")
        if (archive.longVersionCode != expectedCode.toLong()) return Verified.Rejected("The APK has another version than the release")
        val installed = runCatching { pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()
            ?: return Verified.Rejected("Cannot read this app's signature")
        val wanted = signers(installed)
        val offered = signers(archive)
        if (wanted.isEmpty() || offered.isEmpty()) return Verified.Rejected("Cannot read the signature")
        if (wanted != offered) return Verified.Rejected("The APK is signed with another key")
        return Verified.Ok
    }

    /** SHA-256 of each signing certificate. */
    private fun signers(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners.orEmpty().map { sha256(it.toByteArray()) }.toSet()

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Hands [apk] to Android's installer; the result comes to [UpdateStatusReceiver]. */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Android 12+: an update of an app this installer installed may go without asking again.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("nimWifi.apk", 0, apk.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val intent = Intent(context, UpdateStatusReceiver::class.java).setAction(UpdateStatusReceiver.ACTION)
            // The system adds the result to this intent, so it has to be mutable; it is explicit and not exported.
            val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }
}

/** The installer's answer: asks the user to confirm when Android needs it, and remembers a failure. */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val store = UpdateSettingsStore(context)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                store.lastInstallError = null
                ApkInstaller.cleanUp(context)
            }
            else -> {
                // Closing the confirmation ("Cancel") is not an error worth showing.
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    store.lastInstallError = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android could not install the update ($status)"
                }
                ApkInstaller.cleanUp(context)
            }
        }
    }

    companion object {
        const val ACTION = "com.mpedreira.nimwifi.UPDATE_STATUS"
    }
}
