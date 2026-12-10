package com.mpedreira.nimwifi

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.mpedreira.nimwifi.databinding.ActivityProjectHubBinding
import java.io.File
import java.io.IOException
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Updates section of the start screen: an opt-in switch for an automatic check when the app
 * starts, and "Check now". Offers a newer release, downloads its APK for this build, verifies it
 * (published SHA-256, package, version, signing certificate) and hands it to Android's installer,
 * which asks the user to confirm. Nothing is contacted unless the user turned it on or pressed
 * "Check now"; never while a project operation is busy.
 */
class UpdateFlow(
    private val activity: AppCompatActivity,
    private val binding: ActivityProjectHubBinding,
    private val isBusy: () -> Boolean
) {
    private val store = UpdateSettingsStore(activity)
    private val checker = UpdateChecker()
    private val cancelled = AtomicBoolean(false)
    private var working = false
    private var progressDialog: AlertDialog? = null

    fun bind() {
        binding.updatesSection.isVisible = BuildConfig.SELF_UPDATE
        if (!BuildConfig.SELF_UPDATE) return
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                cancelled.set(true)
                progressDialog?.dismiss()
            }
        })
        binding.updatesSwitch.isChecked = store.enabled
        binding.updatesSwitch.setOnClickListener {
            if (binding.updatesSwitch.isChecked) {
                // On only after the user has read what it does and confirmed.
                binding.updatesSwitch.isChecked = false
                confirmOptIn()
            } else {
                store.enabled = false
                renderStatus()
            }
        }
        binding.checkUpdatesButton.setOnClickListener { check(manual = true) }
        renderStatus()
        store.lastInstallError?.let { reason ->
            store.lastInstallError = null
            MaterialAlertDialogBuilder(activity).setTitle(R.string.update_install_error_title).setMessage(reason)
                .setPositiveButton(R.string.action_ok, null).show()
        }
        ApkInstaller.cleanUp(activity)
    }

    /** Called when the screen is first created: checks only if the user turned it on and it is due. */
    fun autoCheckIfDue() {
        if (!BuildConfig.SELF_UPDATE) return
        check(manual = false)
    }

    private fun confirmOptIn() {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.update_opt_in_title)
            .setMessage(R.string.update_opt_in_message)
            .setPositiveButton(R.string.update_opt_in_turn_on) { _, _ ->
                store.enabled = true
                binding.updatesSwitch.isChecked = true
                renderStatus()
                check(manual = false, force = true)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun check(manual: Boolean, force: Boolean = false) {
        if (working || isBusy()) return
        val now = System.currentTimeMillis()
        if (!manual && !force && !UpdatePolicy.shouldAutoCheck(store.enabled, store.lastCheckAt, now, unmetered())) return
        if (manual && !online()) {
            Toast.makeText(activity, R.string.update_offline, Toast.LENGTH_LONG).show()
            return
        }
        working = true
        binding.checkUpdatesButton.isEnabled = false
        binding.updatesStatus.setText(R.string.update_checking)
        activity.lifecycleScope.launch {
            val offer = withContext(Dispatchers.IO) { checker.check(activity.packageName, installedCode()) }
            working = false
            binding.checkUpdatesButton.isEnabled = true
            if (offer !is UpdateOffer.Failed) store.lastCheckAt = System.currentTimeMillis()
            renderStatus(offer)
            if (isBusy() || activity.isFinishing) return@launch
            when (offer) {
                is UpdateOffer.UpToDate -> if (manual) Toast.makeText(activity, activity.getString(R.string.update_latest, installedName()), Toast.LENGTH_LONG).show()
                is UpdateOffer.Available ->
                    if (UpdatePolicy.shouldOffer(offer.release.versionCode, store.skippedVersionCode, manual)) offerUpdate(offer)
                is UpdateOffer.NoApkForThisBuild -> if (manual) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.update_no_apk_title)
                        .setMessage(activity.getString(R.string.update_no_apk_message, offer.release.versionName, buildKind()))
                        .setPositiveButton(R.string.update_open_page) { _, _ -> openPage(offer.release.pageUrl) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is UpdateOffer.Failed -> if (manual) {
                    MaterialAlertDialogBuilder(activity).setTitle(R.string.update_check_failed_title).setMessage(offer.reason)
                        .setPositiveButton(R.string.action_ok, null).show()
                }
            }
        }
    }

    private fun offerUpdate(offer: UpdateOffer.Available) {
        val notes = offer.release.notes.takeIf { it.isNotBlank() }?.let { "\n\n$it" }.orEmpty()
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.update_offer_title, offer.release.versionName))
            .setMessage(activity.getString(R.string.update_offer_message, Formatter.formatShortFileSize(activity, offer.apk.size.coerceAtLeast(0)), notes))
            .setPositiveButton(R.string.update_btn_update) { _, _ -> startUpdate(offer) }
            .setNegativeButton(R.string.update_btn_not_now) { _, _ -> store.skippedVersionCode = offer.release.versionCode }
            .show()
    }

    private fun startUpdate(offer: UpdateOffer.Available) {
        if (working || isBusy()) return
        // The user has to allow this app to install apps (once, in Android's settings).
        if (!activity.packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_permission_title)
                .setMessage(R.string.update_permission_message)
                .setPositiveButton(R.string.update_open_settings) { _, _ ->
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        working = true
        cancelled.set(false)
        binding.checkUpdatesButton.isEnabled = false
        val file = File(ApkInstaller.updatesDirectory(activity), offer.apk.name)
        val total = Formatter.formatShortFileSize(activity, offer.apk.size.coerceAtLeast(0))
        val bar = LinearProgressIndicator(activity).apply { max = 100; isIndeterminate = false }
        val label = TextView(activity).apply { text = activity.getString(R.string.update_downloading_progress, 0, total) }
        val view = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(label, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 2 })
        }
        progressDialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.update_downloading_title)
            .setView(view)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled.set(true) }
            .show()
        var lastPercent = -1
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    UpdateHttp().downloadVerified(offer.apk.url, file, offer.sha256, offer.apk.size, UpdateChecker.MAX_APK_BYTES, cancelled) { done, size ->
                        val percent = if (size > 0) (done * 100 / size).toInt().coerceIn(0, 100) else 0
                        if (percent != lastPercent) {
                            lastPercent = percent
                            activity.runOnUiThread {
                                bar.progress = percent
                                label.text = activity.getString(R.string.update_downloading_progress, percent, total)
                            }
                        }
                    }
                    when (val verified = ApkInstaller.verify(activity, file, activity.packageName, offer.release.versionCode)) {
                        is ApkInstaller.Verified.Rejected -> {
                            file.delete()
                            throw IOException(verified.reason)
                        }
                        ApkInstaller.Verified.Ok -> ApkInstaller.install(activity, file)
                    }
                }
            }
            progressDialog?.dismiss()
            progressDialog = null
            working = false
            binding.checkUpdatesButton.isEnabled = true
            result.onSuccess {
                Toast.makeText(activity, R.string.update_installing, Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                file.delete()
                if (error is UpdateCancelled) {
                    Toast.makeText(activity, R.string.update_cancelled, Toast.LENGTH_SHORT).show()
                } else if (!activity.isFinishing) {
                    MaterialAlertDialogBuilder(activity).setTitle(R.string.update_failed_title)
                        .setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton(R.string.action_ok, null).show()
                }
            }
        }
    }

    private fun renderStatus(offer: UpdateOffer? = null) {
        val installed = installedName()
        val last = store.lastCheckAt
        binding.updatesStatus.text = when {
            offer is UpdateOffer.Available -> activity.getString(R.string.update_available_status, offer.release.versionName)
            offer is UpdateOffer.Failed -> activity.getString(R.string.update_failed, offer.reason)
            last > 0 -> activity.getString(R.string.update_status_last_check, installed, DateFormat.getMediumDateFormat(activity).format(Date(last)) +
                " " + DateFormat.getTimeFormat(activity).format(Date(last)))
            else -> activity.getString(R.string.update_status_never, installed)
        }
    }

    private fun openPage(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun installedName(): String = runCatching {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
    }.getOrNull() ?: "?"

    @Suppress("DEPRECATION")
    private fun installedCode(): Int = runCatching {
        activity.packageManager.getPackageInfo(activity.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(Int.MAX_VALUE) // unknown: offer nothing

    private fun buildKind(): String = activity.getString(if (activity.packageName.endsWith(".debug")) R.string.update_kind_debug else R.string.update_kind_release)

    private fun capabilities(): NetworkCapabilities? {
        val manager = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return manager.getNetworkCapabilities(manager.activeNetwork)
    }

    private fun online(): Boolean = capabilities()?.let {
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } == true

    /** Wi-Fi (or any network) without data limits, and with Internet: never mobile data for an automatic check. */
    private fun unmetered(): Boolean = online() && capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
}
