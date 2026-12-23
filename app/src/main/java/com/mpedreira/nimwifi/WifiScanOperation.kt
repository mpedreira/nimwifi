package com.mpedreira.nimwifi

/** Android-free ownership and freshness state for one platform Wi-Fi scan request. */
internal class WifiScanOperationTracker(
    private val emptyResultMinimumAgeMicros: Long = 750_000L
) {
    private var nextOperationId = 1L
    private var active: ActiveOperation? = null

    fun begin(baselineNewestResultMicros: Long?): Long? {
        if (active != null) return null
        val operationId = nextOperationId++
        active = ActiveOperation(
            id = operationId,
            baselineNewestResultMicros = baselineNewestResultMicros
        )
        return operationId
    }

    fun markSystemScanRequested(operationId: Long, requestedAtMicros: Long): Boolean {
        val operation = active ?: return false
        if (operation.id != operationId || operation.requestedAtMicros != null) return false
        active = operation.copy(requestedAtMicros = requestedAtMicros)
        return true
    }

    fun acceptSuccessfulBroadcast(
        newestResultMicros: Long?,
        receivedAtMicros: Long
    ): WifiScanBroadcastDecision {
        val operation = active ?: return WifiScanBroadcastDecision.Ignored
        val requestedAt = operation.requestedAtMicros ?: return WifiScanBroadcastDecision.Ignored
        if (newestResultMicros == null) {
            return if (receivedAtMicros - requestedAt >= emptyResultMinimumAgeMicros) {
                WifiScanBroadcastDecision.Accepted(operation.id)
            } else {
                WifiScanBroadcastDecision.Ignored
            }
        }

        val isNewerThanBaseline = operation.baselineNewestResultMicros?.let {
            newestResultMicros > it
        } ?: true
        val isFromCurrentWindow = newestResultMicros >= requestedAt
        return if (isNewerThanBaseline && isFromCurrentWindow) {
            WifiScanBroadcastDecision.Accepted(operation.id)
        } else {
            WifiScanBroadcastDecision.Ignored
        }
    }

    fun activeOperationId(): Long? = active?.id

    fun isSystemScanRequested(operationId: Long): Boolean =
        active?.let { it.id == operationId && it.requestedAtMicros != null } == true

    fun finish(operationId: Long): Boolean {
        if (active?.id != operationId) return false
        active = null
        return true
    }

    private data class ActiveOperation(
        val id: Long,
        val baselineNewestResultMicros: Long?,
        val requestedAtMicros: Long? = null
    )
}

/** Whether a set of scan results belongs to the moment something was asked for: never a scan older than that. */
internal object WifiScanFreshness {
    /** [newestResultMicros] is the newest `ScanResult.timestamp` (elapsed-realtime µs); nothing to read is not fresh. */
    fun isFresh(newestResultMicros: Long?, sinceMicros: Long): Boolean = newestResultMicros != null && newestResultMicros >= sinceMicros
}

/**
 * How Wi-Fi scanning behaves, from the system's scan throttle (4 foreground scans per 2 minutes, which the developer option can switch off).
 * If the system cannot be asked, the limited cadence applies: it is the one that never asks for more than the system gives.
 */
internal enum class ScanThrottle {
    LIMITED, UNLIMITED;

    companion object {
        fun of(query: () -> Boolean): ScanThrottle = if (runCatching(query).getOrDefault(true)) LIMITED else UNLIMITED
    }
}

/** The scans a foreground app may ask for in a window (the system allows 4 in 2 minutes); Android-free. */
internal class ScanBudget(private val windowMillis: Long = 2 * 60 * 1_000L, private val maxScans: Int = 4) {
    private val requested = ArrayDeque<Long>()

    /** 0 if a scan may be requested at [now], else how long until the oldest one leaves the window. */
    fun waitMillis(now: Long): Long {
        while (requested.firstOrNull()?.let { now - it >= windowMillis } == true) requested.removeFirst()
        if (requested.size < maxScans) return 0L
        return (requested.first() + windowMillis - now).coerceAtLeast(1L)
    }

    /** Only a scan that was really requested counts; a fresh scan taken from the system costs nothing. */
    fun recordRequested(now: Long) { requested.addLast(now) }

    fun clear() = requested.clear()

    /** The smallest spacing that keeps a steady stream of requests inside the limit. */
    fun spacingMillis(): Long = windowMillis / maxScans
}

internal sealed interface WifiScanBroadcastDecision {
    data object Ignored : WifiScanBroadcastDecision
    data class Accepted(val operationId: Long) : WifiScanBroadcastDecision
}

internal data class WifiScanAccessSnapshot(
    val wifiEnabled: Boolean,
    val permissionsGranted: Boolean,
    val locationEnabled: Boolean
)

internal enum class WifiScanAccessRequirement {
    READY,
    ENABLE_WIFI,
    GRANT_PERMISSIONS,
    ENABLE_LOCATION
}

internal object WifiScanAccessPolicy {
    fun requirement(snapshot: WifiScanAccessSnapshot): WifiScanAccessRequirement = when {
        !snapshot.wifiEnabled -> WifiScanAccessRequirement.ENABLE_WIFI
        !snapshot.permissionsGranted -> WifiScanAccessRequirement.GRANT_PERMISSIONS
        !snapshot.locationEnabled -> WifiScanAccessRequirement.ENABLE_LOCATION
        else -> WifiScanAccessRequirement.READY
    }
}
