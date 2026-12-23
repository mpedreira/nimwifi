package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The optional trace keeps the seconds around each event, not the first attempts of a long route. */
class RoamingTraceAroundTest {
    private fun attempt(startMs: Long) = ProbeAttempt(startMs, startMs + 10, ProbeResult.CONNECTED)
    private fun route(minutes: Int) = (0 until minutes * 120).map { attempt(it * 500L) } // one attempt every 500 ms
    private fun cut(at: Long, last: Long = at - 500, first: Long = at + 500) =
        RoamingEvent(RoamingEvent.REACHABILITY_LOSS, at, lastReachableAtMillis = last, firstReachableAtMillis = first)

    @Test fun `without events the first attempts are kept, as before`() {
        val all = route(60)
        assertEquals(all.take(3_000), RoamingTracker.traceAround(all, emptyList(), 3_000))
    }

    @Test fun `a cut late in a long route has its seconds around it`() {
        val all = route(60) // an hour: the first 3000 attempts cover only 25 minutes
        val at = 50 * 60_000L
        val kept = RoamingTracker.traceAround(all, listOf(cut(at)), 3_000)
        assertTrue(kept.isNotEmpty())
        assertTrue(kept.all { it.startMs in (at - 500 - 31_000)..(at + 500 + 31_000) })
        assertTrue(kept.any { it.startMs < at } && kept.any { it.startMs > at })
        assertTrue(kept.zipWithNext().all { (a, b) -> a.startMs <= b.startMs }) // chronological
        // The old rule would have had nothing of it.
        assertTrue(all.take(3_000).none { it.startMs >= at - 31_000 })
    }

    @Test fun `several events share the budget and over the limit the closest attempts stay`() {
        val all = route(30)
        val events = listOf(cut(5 * 60_000L), cut(20 * 60_000L))
        val kept = RoamingTracker.traceAround(all, events, 100)
        assertEquals(100, kept.size)
        assertTrue(kept.all { a -> events.any { kotlin.math.abs(a.startMs - it.atMillis) <= 15_000 } })
        val both = RoamingTracker.traceAround(all, events, 3_000)
        assertTrue(both.any { it.startMs < 10 * 60_000L } && both.any { it.startMs > 10 * 60_000L })
    }
}
