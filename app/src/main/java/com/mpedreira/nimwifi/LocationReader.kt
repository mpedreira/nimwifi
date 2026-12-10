package com.mpedreira.nimwifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume

/**
 * Reads the phone's position from Android's own location providers (no Google Play Services, which
 * warehouse handhelds often lack): GPS and the network provider in parallel, the most accurate
 * answer wins. Uses the location permission the app already needs for Wi-Fi scans; only while a
 * point is scanned or a route starts or ends. Indoors there is often no fix: the result then says
 * why instead of inventing a position.
 */
class LocationReader(context: Context, private val clock: Clock = SystemClock) {
    private val appContext = context.applicationContext

    fun interface Clock { fun now(): Long }
    private object SystemClock : Clock { override fun now() = System.currentTimeMillis() }

    /** [timeoutMillis]: longest wait; once a provider answers, the others get [settleMillis] more. */
    suspend fun read(timeoutMillis: Long = 12_000L, settleMillis: Long = 2_000L): GpsFix {
        val readAt = clock.now()
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!fine && !coarse) return GpsFix(GpsStatus.NO_PERMISSION, readAt)
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return GpsFix(GpsStatus.UNAVAILABLE, readAt)
        if (!manager.isLocationEnabled) return GpsFix(GpsStatus.LOCATION_OFF, readAt)
        // GPS needs the precise permission; the network provider works with either.
        val providers = buildList {
            if (fine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return GpsFix(GpsStatus.UNAVAILABLE, readAt)

        val answers = CopyOnWriteArrayList<GpsCandidate>()
        coroutineScope {
            val jobs: List<Job> = providers.map { provider ->
                launch { current(manager, provider)?.let { answers += it } }
            }
            withTimeoutOrNull(timeoutMillis) {
                var settleUntil: Long? = null
                while (jobs.any { it.isActive }) {
                    if (answers.isNotEmpty()) {
                        val until = settleUntil ?: (clock.now() + settleMillis).also { settleUntil = it }
                        if (clock.now() >= until) break
                    }
                    delay(100)
                }
            }
            jobs.forEach { it.cancel() }
        }
        return GpsFixes.choose(answers.toList(), readAt) ?: GpsFix(GpsStatus.NO_FIX, readAt)
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    /** One fresh position from [provider], or null when it has none; cancelling stops the request. */
    private suspend fun current(manager: LocationManager, provider: String): GpsCandidate? = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { runCatching { signal.cancel() } }
        try {
            manager.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(appContext)) { location: Location? ->
                if (continuation.isActive) continuation.resume(location?.let(::candidate))
            }
        } catch (e: SecurityException) {
            if (continuation.isActive) continuation.resume(null)
        } catch (e: IllegalArgumentException) {
            if (continuation.isActive) continuation.resume(null)
        }
    }

    private fun candidate(location: Location) = GpsCandidate(
        latitude = location.latitude,
        longitude = location.longitude,
        accuracyMeters = location.takeIf { it.hasAccuracy() }?.accuracy,
        altitudeMeters = location.takeIf { it.hasAltitude() }?.altitude,
        provider = location.provider ?: "unknown",
        fixAt = location.time
    )
}
