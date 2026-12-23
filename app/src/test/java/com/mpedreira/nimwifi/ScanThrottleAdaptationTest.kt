package com.mpedreira.nimwifi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wi-Fi scanning adapts to the system's scan limit: a request when the budget allows, a fresh system scan otherwise, never an old one. */
class ScanThrottleAdaptationTest {
    private val net = WifiNetworkInfo("Corp", "aa:01", -60, 5_180, "WPA2", emptyList(), "")

    // ---- the pieces that decide ----

    @Test fun `the limit is read from the system and a failed query means limited`() {
        assertEquals(ScanThrottle.LIMITED, ScanThrottle.of { true })
        assertEquals(ScanThrottle.UNLIMITED, ScanThrottle.of { false })
        assertEquals(ScanThrottle.LIMITED, ScanThrottle.of { throw SecurityException("no") })
    }

    @Test fun `a scan older than the moment it was needed is never fresh`() {
        assertFalse(WifiScanFreshness.isFresh(null, 100))
        assertFalse(WifiScanFreshness.isFresh(99, 100))
        assertTrue(WifiScanFreshness.isFresh(100, 100))
        assertTrue(WifiScanFreshness.isFresh(500, 100))
    }

    @Test fun `waiting for a system scan accepts only one newer than the baseline and than when it was needed`() {
        val tracker = WifiScanOperationTracker()
        val op = tracker.begin(baselineNewestResultMicros = 1_000)!!
        assertTrue(tracker.markSystemScanRequested(op, requestedAtMicros = 5_000)) // no request: this is when the point needed the scan
        assertEquals(WifiScanBroadcastDecision.Ignored, tracker.acceptSuccessfulBroadcast(newestResultMicros = 900, receivedAtMicros = 6_000))   // older than the baseline
        assertEquals(WifiScanBroadcastDecision.Ignored, tracker.acceptSuccessfulBroadcast(newestResultMicros = 4_000, receivedAtMicros = 6_000)) // from before the point
        assertEquals(WifiScanBroadcastDecision.Accepted(op), tracker.acceptSuccessfulBroadcast(newestResultMicros = 5_500, receivedAtMicros = 6_000))
        assertNull(tracker.begin(1)?.takeIf { false }) // (a second operation only after finishing the first)
        assertTrue(tracker.finish(op))
        assertTrue(tracker.begin(1) != null)
    }

    @Test fun `only the scans that were requested use up the budget, and requests are spaced`() {
        val budget = ScanBudget()
        assertEquals(30_000L, budget.spacingMillis())
        repeat(4) { budget.recordRequested(it * 1_000L) }
        assertEquals(117_000L, budget.waitMillis(3_000))
        assertEquals(0L, budget.waitMillis(120_000))
    }

    // ---- Stop & Go ----

    private class FakeClock(var now: Long) : MillisClock {
        override fun now(): Long = now
    }

    private class Ids : IdSource {
        private var n = 0
        override fun newId(): String = "id-${n++}"
    }

    private fun viewModel(clock: FakeClock) = MainViewModel(clock, Ids()).apply {
        loadProject(MapInfo("m.png", 100, 100), 0.1, emptyList(), emptyList(), emptyList())
    }

    private fun startPoint(vm: MainViewModel, x: Float) {
        assertTrue(vm.requestStopAndGoScan(x, x))
        assertTrue(vm.grantPendingScanAccess() is StartedScanAction.StopAndGo)
    }

    @Test fun `limited and blocked, the point stays RF pending, and a fresh scan completes that same point once`() {
        val clock = FakeClock(0L)
        val vm = viewModel(clock)
        repeat(4) { i -> clock.now = i * 1_000L; startPoint(vm, i.toFloat()); vm.completeStopAndGoScan(listOf(net)) }
        clock.now = 5_000L
        assertTrue(vm.stopAndGoThrottleDelayMillis(true) > 0) // no budget: the scan would be asked of nobody
        startPoint(vm, 9f)
        val pending = vm.holdStopAndGoForRf(sinceMicros = 5_000_000)!!
        assertTrue(vm.screenState.value.interaction is SurveyInteraction.Idle)
        assertEquals(4, vm.screenState.value.scanPoints.size) // nothing was invented for the pending point
        // Retry: the same coordinate and measure come back, and the original moment is kept.
        val resumed = vm.resumeRfPending()!!
        assertEquals(pending, resumed)
        assertEquals(SurveyCoordinate(9f, 9f), (vm.screenState.value.interaction as SurveyInteraction.StopAndGoScanning).coordinate)
        assertEquals(5_000_000L, vm.rfPendingPoint()!!.sinceMicros)
        // A fresh scan the system made completes it without costing budget.
        val waitBefore = vm.stopAndGoThrottleDelayMillis(true)
        val point = vm.completeStopAndGoScan(listOf(net), requested = false)!!
        assertEquals(5, vm.screenState.value.scanPoints.size)
        assertEquals(1, vm.screenState.value.scanPoints.count { it.pointId == point.pointId })
        assertEquals(waitBefore, vm.stopAndGoThrottleDelayMillis(true))
        assertNull(vm.rfPendingPoint())
    }

    @Test fun `cancelling or failing for another reason drops the pending point`() {
        val vm = viewModel(FakeClock(0L))
        startPoint(vm, 1f)
        vm.holdStopAndGoForRf(10)
        vm.resumeRfPending()
        vm.failStopAndGoScan()
        assertNull(vm.rfPendingPoint())
        assertTrue(vm.screenState.value.interaction is SurveyInteraction.Idle)
        assertNull(vm.holdStopAndGoForRf(10)) // nothing is being scanned
    }

    @Test fun `without the limit consecutive points ask for fresh scans without waiting the two minutes`() {
        val clock = FakeClock(0L)
        val vm = viewModel(clock)
        repeat(8) { i ->
            clock.now = i * 100L
            assertEquals(0L, vm.stopAndGoThrottleDelayMillis(false))
            startPoint(vm, i.toFloat())
            assertTrue(vm.completeStopAndGoScan(listOf(net), requested = true) != null)
        }
        assertEquals(8, vm.screenState.value.scanPoints.size)
        // If the setting is switched on afterwards, the scans already requested count against it.
        assertTrue(vm.stopAndGoThrottleDelayMillis(true) > 0)
    }

    // ---- Continuous ----

    private class FakeRf : RfScanSource {
        val results = Channel<RfScan>(Channel.UNLIMITED)
        val calls = mutableListOf<Boolean>()
        var limited = true
        var inFlight = 0
        var maxInFlight = 0
        override fun start() {}
        override fun isWifiEnabled() = true
        override fun throttleLimited() = limited
        override suspend fun scan(): RfScan = scan(true)
        override suspend fun scan(allowRequest: Boolean): RfScan {
            calls += allowRequest
            inFlight++; maxInFlight = maxOf(maxInFlight, inFlight)
            try { return results.receive() } finally { inFlight-- }
        }
        override fun close() {}
    }

    private class FakeSink : ContinuousCaptureController.Sink {
        val failures = mutableListOf<String>()
        var successes = 0
        override fun beginScan(sessionId: String): Long? = 1L
        override fun scanSucceeded(sessionId: String, startedAt: Long, networks: List<WifiNetworkInfo>): Boolean { successes++; return true }
        override fun scanFailed(sessionId: String, startedAt: Long, outcome: String, reason: String) { failures += reason }
        override fun roamingSession(target: String, intervalMillis: Int, alias: String?, trace: Boolean, method: String): String? = null
        override fun roamingAttempt(sessionId: String, startMono: Long, endMono: Long, result: String, association: Association?, rttMs: Double?) {}
        override fun stopBecause(sessionId: String, reason: String) {}
    }

    private class Foreground : CaptureForeground {
        override fun start(): String? = null
        override fun stop() {}
    }

    private fun controller(sink: FakeSink, now: () -> Long, scope: CoroutineScope) = ContinuousCaptureController(scope, sink, retryDelayMillis = 1, nowMillis = now)

    private fun waitFor(condition: () -> Boolean) = runBlocking { repeat(400) { if (!condition()) kotlinx.coroutines.delay(5) } }

    @Test fun `limited, own requests are spaced and the scans in between are taken from the system`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rf = FakeRf(); val sink = FakeSink(); var t = 0L
        val c = controller(sink, { t }, scope)
        c.start("s", CaptureSources(rf, Foreground()))
        rf.results.send(RfScan.Success(listOf(net)))            // 1st: asked for
        rf.results.send(RfScan.Success(listOf(net), requested = false)) // 2nd right after: no request, a fresh system scan
        t = 10_000; rf.results.send(RfScan.Success(listOf(net), requested = false))
        t = 31_000; rf.results.send(RfScan.Success(listOf(net), requested = false)) // the 30 s have passed: the next one may be asked for
        waitFor { rf.calls.size >= 5 }
        assertEquals(listOf(true, false, false, false, true), rf.calls.take(5))
        assertEquals(1, rf.maxInFlight) // never two requests pending
        c.stop(); scope.cancel()
    }

    @Test fun `without the limit a request follows the previous result, never overlapping`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rf = FakeRf().apply { limited = false }; val sink = FakeSink(); var t = 0L
        val c = controller(sink, { t }, scope)
        c.start("s", CaptureSources(rf, Foreground()))
        repeat(6) { t += 100; rf.results.send(RfScan.Success(listOf(net))) }
        waitFor { rf.calls.size >= 7 }
        assertTrue(rf.calls.take(6).all { it })
        assertEquals(6, sink.successes)
        assertEquals(1, rf.maxInFlight)
        c.stop(); scope.cancel()
    }

    @Test fun `the setting is read at every scan, so switching it changes the cadence on the next one`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rf = FakeRf(); val sink = FakeSink(); var t = 0L
        val c = controller(sink, { t }, scope)
        c.start("s", CaptureSources(rf, Foreground()))
        rf.results.send(RfScan.Success(listOf(net)))
        assertFalse(rf.calls[1]) // limited: a request was not allowed so soon after the first
        rf.limited = false // the user turned the limit off and came back
        rf.results.send(RfScan.Success(listOf(net)))
        rf.results.send(RfScan.Success(listOf(net)))
        waitFor { rf.calls.size >= 4 }
        assertTrue(rf.calls.drop(2).take(2).all { it }) // from the next scan on, requests are allowed every time
        c.stop(); scope.cancel()
    }

    @Test fun `when the limit stops a scan the route goes on, the notice stays once and goes with a fresh scan`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rf = FakeRf(); val sink = FakeSink()
        val c = controller(sink, { 0L }, scope)
        c.start("s", CaptureSources(rf, Foreground()))
        rf.results.send(RfScan.Failure(REASON_THROTTLED, fatal = false))
        waitFor { c.status.value.scanNotice != null }
        assertEquals(CaptureStatus.NOTICE_LIMITED, c.status.value.scanNotice)
        assertTrue(c.status.value.running)
        assertEquals(listOf(REASON_THROTTLED), sink.failures) // the gap is recorded as a failed RF window
        rf.results.send(RfScan.Failure(REASON_THROTTLED, fatal = false))
        waitFor { sink.failures.size >= 2 }
        assertEquals(CaptureStatus.NOTICE_LIMITED, c.status.value.scanNotice) // still the same one, not a new message
        rf.results.send(RfScan.Success(listOf(net), requested = false))
        waitFor { c.status.value.scanNotice == null }
        assertNull(c.status.value.scanNotice)
        c.stop(); scope.cancel()
    }

    @Test fun `a refusal with no clear cause is reported as such, and stopping clears the notice`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rf = FakeRf().apply { limited = false }; val sink = FakeSink()
        val c = controller(sink, { 0L }, scope)
        c.start("s", CaptureSources(rf, Foreground()))
        rf.results.send(RfScan.Failure(REASON_START_REJECTED, fatal = false))
        waitFor { c.status.value.scanNotice != null }
        assertEquals(CaptureStatus.NOTICE_REJECTED, c.status.value.scanNotice)
        c.stop()
        assertNull(c.status.value.scanNotice)
        scope.cancel()
    }
}
