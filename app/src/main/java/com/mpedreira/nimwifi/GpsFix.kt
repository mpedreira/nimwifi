package com.mpedreira.nimwifi

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** How a position reading ended. Anything but [FIX] has no position: it is never filled in. */
object GpsStatus {
    const val FIX = "fix"
    /** The location permission is not granted. */
    const val NO_PERMISSION = "no_permission"
    /** Location is off in Android's settings. */
    const val LOCATION_OFF = "location_off"
    /** No provider gave a position in time (typical indoors). */
    const val NO_FIX = "no_fix"
    /** The phone has no location provider, or reading failed. */
    const val UNAVAILABLE = "unavailable"
}

/**
 * Where the phone was when a point was scanned or a route started or ended: what Android's
 * location providers (GPS, or the network's Wi-Fi and cell positioning) reported. It is the phone's
 * physical position, independent of where the point is on the floor plan, and is only written to
 * the results JSON (never the ESX).
 */
@JsonModel
data class GpsFix(
    val status: String,
    /** When the reading was made (UTC ms). */
    val readAt: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Horizontal accuracy radius in metres, as the provider states it. */
    val accuracyMeters: Float? = null,
    val altitudeMeters: Double? = null,
    /** `gps`, `network` or `fused`. */
    val provider: String? = null,
    /** When the system computed the position (UTC ms). */
    val fixAt: Long? = null
) {
    val hasPosition: Boolean get() = status == GpsStatus.FIX && latitude != null && longitude != null
}

/** A position one provider reported, before one is chosen. */
data class GpsCandidate(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val altitudeMeters: Double?,
    val provider: String,
    val fixAt: Long
) {
    val valid: Boolean get() = latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
        !(latitude == 0.0 && longitude == 0.0) && (accuracyMeters == null || accuracyMeters >= 0f)
}

/** The warehouse's place on the Earth, summed up from the readings of a project. */
data class SiteLocation(
    /** Readings with a position, and every reading tried. */
    val fixes: Int,
    val attempts: Int,
    /** The most accurate fix, which stands for the site; null without fixes. */
    val best: GpsFix?,
    /** Farthest another fix is from [best], in metres: how consistent the readings are. */
    val maxDistanceFromBestMeters: Double?
)

object GpsFixes {
    /** Most accurate valid candidate; unknown accuracy is the worst, ties go to GPS, then the newest. */
    fun choose(candidates: List<GpsCandidate>, readAt: Long): GpsFix? {
        val best = candidates.filter { it.valid }
            .sortedWith(compareBy<GpsCandidate> { it.accuracyMeters ?: Float.MAX_VALUE }
                .thenBy { if (it.provider == "gps") 0 else 1 }
                .thenByDescending { it.fixAt })
            .firstOrNull() ?: return null
        return GpsFix(GpsStatus.FIX, readAt, best.latitude, best.longitude, best.accuracyMeters, best.altitudeMeters, best.provider, best.fixAt)
    }

    fun site(readings: List<GpsFix>): SiteLocation {
        val fixes = readings.filter { it.hasPosition }
        val best = fixes.minWithOrNull(compareBy<GpsFix> { it.accuracyMeters ?: Float.MAX_VALUE }.thenByDescending { it.readAt })
        val spread = best?.let { b -> fixes.maxOfOrNull { distanceMeters(b.latitude!!, b.longitude!!, it.latitude!!, it.longitude!!) } }
        return SiteLocation(fixes.size, readings.size, best, spread)
    }

    /** Great-circle distance (haversine), metres. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * asin(sqrt(h))
    }
}
