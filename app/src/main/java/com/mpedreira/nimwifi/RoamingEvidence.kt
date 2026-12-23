package com.mpedreira.nimwifi

/**
 * What the roaming probe actually observed, per SSID: the difference between «no outage» and «nothing was watching».
 * A verdict of zero losses is only a pass when an attempt made on that SSID could have seen one. Pure, tested on the JVM.
 *
 * One [Span] per roaming log (one per probe of a resumed route). The SSID of the attempts comes from, in this order:
 * the log's own count ([RoamingLog.validAttemptsBySsid]), its trace, and the SSIDs its events name. Anything older that
 * has none of them cannot be attributed to an SSID, and that is insufficient evidence, never a pass.
 */
class RoamingEvidence(private val spans: List<Span>) {
    class Span(
        val sessionId: String,
        /** Valid attempts on each SSID; null when they cannot be attributed (an old log with nothing to say which SSID). */
        val attemptsBySsid: Map<String, Int>?,
        val validAttempts: Int,
        /** Cadence the probe really had (median between attempts), else the configured interval. */
        val intervalMs: Long,
        /** Stretches without attempts longer than the tracker's gap threshold: nothing was observed in them. */
        val gaps: Int
    )

    /** What the probe observed on [ssid]: the spans where it made valid attempts. */
    data class Observation(val ssid: String, val spans: Int, val attempts: Int, val gaps: Int, val worstIntervalMs: Long?) {
        /** Whether anything watched this SSID at all. */
        val watched: Boolean get() = attempts > 0
    }

    val anyProbe: Boolean get() = spans.isNotEmpty()
    val anyUnattributable: Boolean get() = spans.any { it.attemptsBySsid == null && it.validAttempts > 0 }

    fun observation(ssid: String): Observation {
        val mine = spans.filter { (it.attemptsBySsid?.get(ssid) ?: 0) > 0 }
        return Observation(ssid, mine.size, mine.sumOf { it.attemptsBySsid!![ssid]!! }, mine.sumOf { it.gaps }, mine.maxOfOrNull { it.intervalMs })
    }

    companion object {
        /** No probe ran: the safe default for every caller that has no evidence to give. */
        val NONE = RoamingEvidence(emptyList())

        fun of(survey: ProjectSnapshot): RoamingEvidence = RoamingEvidence(
            survey.continuousScanSessions.filterNot { it.importedFromEsx }.flatMap { session -> session.roamingLogs.map { span(session.id, it) } }
        )

        private fun span(sessionId: String, log: RoamingLog): Span {
            val valid = log.validAttemptsBySsid?.values?.sum() ?: log.tcpAttempts ?: 0
            val bySsid = log.validAttemptsBySsid
                ?: log.trace?.filter { it.result in VALID && !it.ssid.isNullOrBlank() }?.groupingBy { it.ssid!! }?.eachCount()?.takeIf { it.isNotEmpty() }
                // Events only name the SSIDs that were involved: it is the weakest attribution, and counts the attempts as one per SSID named.
                ?: log.events.flatMap { listOfNotNull(it.fromSsid, it.toSsid) }.distinct().takeIf { it.isNotEmpty() && valid > 0 }
                    ?.associateWith { valid }
            return Span(sessionId, bySsid, valid, log.observedMedianIntervalMs ?: log.intervalMillis.toLong(), log.unobserved?.size ?: log.samplingGaps ?: 0)
        }

        private val VALID = setOf(ProbeResult.CONNECTED, ProbeResult.REFUSED, ProbeResult.REPLIED, ProbeResult.TIMEOUT, ProbeResult.UNREACHABLE)
    }
}
