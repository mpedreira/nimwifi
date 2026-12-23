package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Zero losses is a pass only if a probe watched that SSID: «nothing happened» and «nobody was looking» are different verdicts.
 * Precedence stays FAIL > MISSING > PASS.
 */
class RoamingEvidenceVerdictTest {
    private val both = Requirements(roaming = RoamingRequirement(maxOutageMs = 500, maxLossesPerFloor = 1))
    private val lossesOnly = Requirements(roaming = RoamingRequirement(maxLossesPerFloor = 1))
    private val durationOnly = Requirements(roaming = RoamingRequirement(maxOutageMs = 500))

    private fun span(attempts: Map<String, Int>? = mapOf("Ops" to 50), valid: Int = attempts?.values?.sum() ?: 50, interval: Long = 200, gaps: Int = 0) =
        RoamingEvidence.Span("s", attempts, valid, interval, gaps)

    private fun evidence(vararg spans: RoamingEvidence.Span) = RoamingEvidence(spans.toList())

    private fun outage(key: String, upper: Long, ssid: String = "Ops") =
        SurveyReport.FloorEvent(SurveyReport.Event(RoamingEvent.REACHABILITY_LOSS, 1, "aa:00:00:00:00:01", "aa:00:00:00:00:02", "corte",
            fromSsid = ssid, toSsid = ssid, source = "roaming", key = key, outageLowerMs = upper, outageUpperMs = upper), true, setOf(ssid), false)

    private fun verdict(requirements: Requirements, evidence: RoamingEvidence, events: List<SurveyReport.FloorEvent> = emptyList()) =
        VerdictEvaluator.evaluate(requirements, "Ops", "Baja", emptyList(), emptyList(), events, -67, roamingEvidence = evidence)

    private fun state(v: SsidVerdict, requirement: String) = v.floorChecks.filter { it.requirement.startsWith(requirement) }.map { it.state }

    @Test fun `no probe ran gives MISSING for losses and for duration, each on its own`() {
        assertEquals(listOf(VerdictState.MISSING), state(verdict(lossesOnly, RoamingEvidence.NONE), "roaming:losses"))
        assertEquals(listOf(VerdictState.MISSING), state(verdict(durationOnly, RoamingEvidence.NONE), "roaming:outage"))
        assertEquals(VerdictState.MISSING, verdict(both, RoamingEvidence.NONE).state)
    }

    @Test fun `a probe with no valid attempts, evidence of another SSID or an old log is not evidence`() {
        val noAttempts = evidence(span(attempts = null, valid = 0))
        val otherSsid = evidence(span(attempts = mapOf("Guests" to 50)))
        val oldLog = evidence(span(attempts = null, valid = 40)) // attempts that no SSID can be attributed to
        for (e in listOf(noAttempts, otherSsid, oldLog)) {
            assertEquals(listOf(VerdictState.MISSING), state(verdict(lossesOnly, e), "roaming:losses"))
            assertEquals(listOf(VerdictState.MISSING), state(verdict(durationOnly, e), "roaming:outage"))
        }
        assertTrue(oldLog.anyUnattributable)
        assertTrue(verdict(lossesOnly, oldLog).pending.single().contains("anterior"))
    }

    @Test fun `a watched route without cuts passes both criteria and says what was seen`() {
        val v = verdict(both, evidence(span()))
        assertEquals(VerdictState.PASS, v.state)
        assertEquals(listOf(VerdictState.PASS), state(v, "roaming:losses"))
        assertEquals(listOf(VerdictState.PASS), state(v, "roaming:outage"))
        assertTrue(v.floorChecks.first { it.requirement == "roaming:losses" }.reason!!.contains("50 intentos"))
    }

    @Test fun `a gap without samples or a cadence too slow for the duration is MISSING for the criterion it affects`() {
        val gap = evidence(span(gaps = 2))
        assertEquals(listOf(VerdictState.MISSING), state(verdict(lossesOnly, gap), "roaming:losses"))
        assertEquals(listOf(VerdictState.MISSING), state(verdict(durationOnly, gap), "roaming:outage"))
        // A 1 s cadence cannot see a 500 ms cut, but it counts losses fine.
        val slow = evidence(span(interval = 1_000))
        assertEquals(listOf(VerdictState.MISSING), state(verdict(durationOnly, slow), "roaming:outage"))
        assertEquals(listOf(VerdictState.PASS), state(verdict(lossesOnly, slow), "roaming:losses"))
    }

    @Test fun `a confirmed cut over the threshold fails even on a route with gaps`() {
        val v = verdict(both, evidence(span(gaps = 3)), listOf(outage("a", 900), outage("b", 800)))
        assertEquals(VerdictState.FAIL, v.state)
        assertEquals(listOf(VerdictState.FAIL), state(v, "roaming:losses"))
        assertTrue(state(v, "roaming:outage").containsAll(listOf(VerdictState.FAIL, VerdictState.MISSING)))
    }

    @Test fun `another SSID's cuts do not count against this one`() {
        val v = verdict(both, evidence(span()), listOf(outage("x", 9_000, ssid = "Guests")))
        assertEquals(VerdictState.PASS, v.state)
        assertEquals(0, v.outagesOnFloor)
    }

    @Test fun `evidence is read from the logs of the capture, newest format first and old formats as far as they allow`() {
        fun session(log: RoamingLog) = ContinuousScanSession("r", 0, 1, emptyList(), emptyList(), roaming = log)
        fun snap(vararg logs: RoamingLog) = ProjectSnapshot(MapInfo("", 1, 1), 1.0, emptyList(), logs.map(::session), emptyList())
        val tracked = RoamingLog("gw", 500, 20, 0, 3.0, emptyList(), schema = 2, validAttemptsBySsid = mapOf("Ops" to 18), tcpAttempts = 18)
        assertEquals(18, RoamingEvidence.of(snap(tracked)).observation("Ops").attempts)
        assertFalse(RoamingEvidence.of(snap(tracked)).observation("Guests").watched)
        // An old log with a trace can still be attributed; without it, or with no events naming an SSID, it cannot.
        val traced = RoamingLog("gw", 500, 3, 0, 3.0, emptyList(), schema = 2, tcpAttempts = 3,
            trace = listOf(ProbeAttempt(0, 10, ProbeResult.CONNECTED, ssid = "Ops"), ProbeAttempt(500, 510, ProbeResult.CONNECTED, ssid = "Ops"), ProbeAttempt(1_000, 1_010, ProbeResult.NO_WIFI, ssid = "Ops")))
        assertEquals(2, RoamingEvidence.of(snap(traced)).observation("Ops").attempts)
        val bare = RoamingLog("gw", 500, 30, 0, 3.0, emptyList(), tcpAttempts = 30)
        assertTrue(RoamingEvidence.of(snap(bare)).anyUnattributable)
        assertFalse(RoamingEvidence.of(snap(bare)).observation("Ops").watched)
        assertFalse(RoamingEvidence.of(snap()).anyProbe)
    }
}
