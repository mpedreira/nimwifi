package com.mpedreira.nimwifi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moving a point put in the wrong place: what moves with it, what blocks it, Undo, and the long-press tracker. */
class PointMoveTest {
    private var now = 1_000L
    private var ids = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private fun net(level: Int) = WifiNetworkInfo("Corp", "00:00:00:00:00:01", level, 5_180, "WPA2", emptyList(), "")

    private val a1 = ScanPoint(1L, 100f, 100f, listOf(net(-55)), pointId = "a", scanId = "a-s1")
    private val a2 = ScanPoint(2L, 100f, 100f, listOf(net(-57)), pointId = "a", scanId = "a-s2") // measured again at the same place
    private val b = ScanPoint(3L, 400f, 100f, listOf(net(-60)), pointId = "b", scanId = "b-s1")
    private val imported = ScanPoint(4L, 700f, 500f, emptyList(), importedFromEsx = true, pointId = "imp", scanId = "imp-s")
    private val planned = PlannedPoint("planned-1", "Dock 1", 200f, 400f, batch = "t")
    private val runOnA = ActiveRun("r-a", "a", "a-s2", 5L, 6L, RunStatus.COMPLETED)
    private val runOnPlanned = ActiveRun("r-p", "planned-1", null, 7L, 8L, RunStatus.COMPLETED, x = 200f, y = 400f)

    private fun viewModel() = MainViewModel({ now }, { "id-${ids++}" }, scope).apply {
        loadProject(MapInfo("m.png", 1000, 800), 0.1, listOf(a1, a2, b, imported), emptyList(), emptyList(),
            activeRuns = listOf(runOnA, runOnPlanned), plannedPoints = listOf(planned))
    }

    @Test
    fun aMovedPointTakesAllItsScansWithItAndNothingElse() {
        val vm = viewModel()
        val outcome = vm.movePoint("a", 150f, 250f, minSeparation = 30f) as PointMover.Outcome.Moved
        assertEquals(PointMove("a", 100f, 100f, 150f, 250f), outcome.move)
        val state = vm.screenState.value
        assertEquals(listOf(150f to 250f, 150f to 250f), state.scanPoints.filter { it.pointId == "a" }.map { it.x to it.y })
        // The other points, the imported one and the runs of a scanned point are not touched.
        assertEquals(400f to 100f, state.scanPoints.single { it.pointId == "b" }.let { it.x to it.y })
        assertEquals(700f to 500f, state.scanPoints.single { it.pointId == "imp" }.let { it.x to it.y })
        assertEquals(listOf(null, 200f), state.activeRuns.map { it.x })
        assertEquals(listOf(a1.pointId, a2.pointId), state.scanPoints.filter { it.pointId == "a" }.map { it.pointId }) // same identity
        assertEquals(LastAction.MOVE_POINT, state.actionHistory.last())
    }

    @Test
    fun aPlannedPointAndItsSavedRunPositionMoveTogether() {
        val vm = viewModel()
        assertTrue(vm.movePoint("planned-1", 260f, 420f, 30f) is PointMover.Outcome.Moved)
        val state = vm.screenState.value
        assertEquals(260f to 420f, state.plannedPoints.single().let { it.x to it.y })
        assertEquals(260f to 420f, state.activeRuns.single { it.pointId == "planned-1" }.let { it.x to it.y })
        assertEquals(260f to 420f, state.pointPosition("planned-1")!!.let { it.x to it.y })
    }

    @Test
    fun undoPutsEverythingBackAndKeepsTheOrderOfActions() {
        val vm = viewModel()
        vm.movePoint("a", 150f, 250f, 30f)
        vm.movePoint("planned-1", 260f, 420f, 30f)
        assertEquals(LastAction.MOVE_POINT, vm.undoLastAction())
        assertEquals(200f to 400f, vm.screenState.value.plannedPoints.single().let { it.x to it.y })
        assertEquals(150f, vm.screenState.value.scanPoints.first { it.pointId == "a" }.x) // the earlier move stays
        assertEquals(LastAction.MOVE_POINT, vm.undoLastAction())
        assertEquals(listOf(100f to 100f, 100f to 100f), vm.screenState.value.scanPoints.filter { it.pointId == "a" }.map { it.x to it.y })
        assertTrue(vm.screenState.value.pointMoves.isEmpty())
        assertEquals(runOnA, vm.screenState.value.activeRuns.first())
    }

    @Test
    fun anImportedPointAndAPointMeasuredAgainOnAnImportedOneCannotMove() {
        val vm = viewModel()
        assertEquals(PointMover.Block.IMPORTED, vm.movePointBlock("imp"))
        assertEquals(PointMover.Outcome.Blocked(PointMover.Block.IMPORTED), vm.movePoint("imp", 10f, 10f, 30f))
        // A local re-measure at an imported point shares its pointId: still the imported point.
        val mixed = MainViewModel({ now }, { "id-${ids++}" }, scope).apply {
            loadProject(MapInfo("m.png", 1000, 800), 0.1, listOf(imported, imported.copy(importedFromEsx = false, scanId = "local")),
                emptyList(), emptyList())
        }
        assertEquals(PointMover.Block.IMPORTED, mixed.movePointBlock("imp"))
        assertEquals(700f, mixed.screenState.value.scanPoints.first().x)
    }

    @Test
    fun aPlaceTooCloseToAnotherPointIsRefusedAndNothingChanges() {
        val vm = viewModel()
        val before = vm.screenState.value
        val outcome = vm.movePoint("a", 410f, 100f, minSeparation = 30f)
        assertTrue(outcome is PointMover.Outcome.TooClose)
        assertEquals("P2", (outcome as PointMover.Outcome.TooClose).otherLabel)
        assertEquals(before, vm.screenState.value)
        assertEquals("P2", vm.tooCloseTo("a", 410f, 100f, 30f))
        assertEquals(null, vm.tooCloseTo("a", 480f, 100f, 30f))
        // The point itself and the same place are not "other points".
        assertEquals(PointMover.Outcome.Unchanged, vm.movePoint("a", 100.2f, 100.1f, 30f))
        assertFalse(vm.screenState.value.actionHistory.contains(LastAction.MOVE_POINT))
    }

    @Test
    fun aPointDroppedOutsideThePlanStopsAtItsEdge() {
        val vm = viewModel()
        val moved = vm.movePoint("b", 1_500f, -40f, 30f) as PointMover.Outcome.Moved
        assertEquals(1_000f to 0f, moved.move.toX to moved.move.toY)
    }

    @Test
    fun nothingMovesWhileSomethingRunsOrOutsideStopAndGo() {
        val vm = viewModel()
        vm.requestStopAndGoScan(10f, 10f)
        assertEquals(PointMover.Block.BUSY, vm.movePointBlock("a"))
        vm.cancelPendingScanRequest()
        vm.setScanMode(SurveyScanMode.CONTINUOUS)
        assertEquals(PointMover.Block.NOT_STOP_AND_GO, vm.movePointBlock("a"))
        assertEquals(PointMover.Block.UNKNOWN_POINT, vm.movePointBlock("nope"))
    }

    @Test
    fun theResultsFileFollowsTheMovedPoint() {
        val vm = viewModel()
        vm.movePoint("planned-1", 260f, 420f, 30f)
        val survey = vm.screenState.value.let {
            ProjectSnapshot(it.mapInfo!!, it.metersPerUnit, it.scanPoints, it.continuousScanSessions, it.notes,
                activeRuns = it.activeRuns, plannedPoints = it.plannedPoints)
        }
        val export = ProjectExportSnapshot("p", "Site", null, listOf(
            FloorExportSnapshot("f", "Ground", java.io.File("m.png"), "11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222", false, null, survey)))
        val rows = PerformanceExport.build(null, "Site.esx", now, export).getAsJsonArray("activeRuns").map { it.asJsonObject }
        val row = rows.single { it["pointId"].asString == "planned-1" }
        assertEquals(260.0, row["x"].asDouble, 0.0)
        assertEquals(420.0, row["y"].asDouble, 0.0)
    }

    @Test
    fun aLongPressOnlyCountsIfTheFingerStaysStill() {
        val tracker = LongPressDragTracker(touchSlop = 8f)
        tracker.down(100f, 100f)
        assertEquals(LongPressDragTracker.Phase.PENDING, tracker.move(104f, 103f)) // jitter inside the slop
        assertTrue(tracker.longPressElapsed())
        assertEquals(LongPressDragTracker.Phase.DRAGGING, tracker.move(300f, 300f))
        assertTrue(tracker.up())
        assertEquals(LongPressDragTracker.Phase.IDLE, tracker.phase)

        // Moving before the long press time is a pan: no drag, and the timer finding nothing to start.
        tracker.down(100f, 100f)
        assertEquals(LongPressDragTracker.Phase.IDLE, tracker.move(130f, 100f))
        assertFalse(tracker.longPressElapsed())
        assertFalse(tracker.up())

        // Cancelled (a second finger, a cancel event): nothing to drop.
        tracker.down(5f, 5f)
        tracker.longPressElapsed()
        tracker.cancel()
        assertFalse(tracker.up())
    }
}
