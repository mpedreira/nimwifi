package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MeasurementStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var clock = 1_000L
    private var ids = 0
    private fun store(directory: File = folder.root) = MeasurementStore(directory, now = { clock }, newId = { "id${ids++}" })

    private fun net(level: Int) = WifiNetworkInfo("Casa", "00:11:22:33:44:55", level, 5_180, "WPA2", emptyList(), "")
    private fun scan(pointId: String, x: Float, y: Float, at: Long, level: Int = -60) =
        ScanPoint(at, x, y, listOf(net(level)), pointId = pointId, scanId = "s-$pointId-$at")

    private val first = MeasurementData(
        scanPoints = listOf(scan("p1", 10f, 20f, 100), scan("p2", 30f, 40f, 200), scan("p1", 10f, 20f, 300, -70)),
        plannedPoints = listOf(PlannedPoint("p9", "Hall", 50f, 60f), PlannedPoint("p2", "Cocina", 30f, 40f))
    )

    @Test
    fun theFirstUseCreatesOneImplicitMeasurementDatedByTheEarliestScan() {
        val index = store().index("floor-1", first)
        assertEquals(1, index.measurements.size)
        assertEquals(100L, index.active.createdAt)
        assertEquals(index.activeId, index.active.id)
        // Asking again returns the same measurement, not a new one.
        assertEquals(index, store().index("floor-1", first))
        // An empty floor is dated now.
        assertEquals(1_000L, store(folder.newFolder()).index("floor-1", MeasurementData()).active.createdAt)
    }

    @Test
    fun pointsRoutesAndHomePointsOfOneMeasurementTravelTogether() {
        // The three ways to measure on one plan: free points, a continuous route and the points home mode asked for.
        val route = ContinuousScanSession(
            "route-1", 1_000, 5_000,
            listOf(RoutePointWrapper(0, 10f, 10f), RoutePointWrapper(2_000, 50f, 10f)),
            listOf(ScanResultWrapper(500, 80, listOf(net(-58))), ScanResultWrapper(1_500, 90, listOf(net(-71))))
        )
        val mixed = MeasurementData(
            scanPoints = listOf(scan("free-1", 5f, 5f, 100), scan("home-ring-12-34", 12f, 34f, 200), scan("home-node-router-30-30", 30f, 30f, 300)),
            continuousScanSessions = listOf(route),
            plannedPoints = listOf(PlannedPoint("home-ring-56-78", "", 56f, 78f, batch = HomeFlow.RINGS_BATCH))
        )
        val s = store()
        val a = s.index("floor-1", mixed).activeId
        val switch = s.startNew("floor-1", mixed, copyPoints = true)
        s.commit("floor-1")
        // The route (and everything else) is archived intact and comes back as it was.
        assertEquals(mixed, s.load("floor-1", a, switch.data))
        assertEquals(1, s.load("floor-1", a, switch.data).continuousScanSessions.single().roamingStretches?.size ?: 1)
        val back = s.switchTo("floor-1", switch.data, a)
        assertEquals(mixed, back.data)
        assertEquals(listOf(-58, -71), back.data.continuousScanSessions.single().scanResults.map { it.wifiNetworks.single().level })
        // The pending copy brings back every point, the free one included (home mode itself ignores the node scans when choosing rings).
        assertTrue("free-1" in switch.data.plannedPoints.map { it.pointId })
    }

    @Test
    fun aFloorThatNeverUsedMeasurementsIsLeftAloneByALookup() {
        val s = store()
        assertEquals(null, s.indexIfAny("floor-1", first))
        assertEquals(0, folder.root.list().orEmpty().size) // asking created nothing
        s.index("floor-1", first)
        assertEquals(1, s.indexIfAny("floor-1", first)!!.measurements.size)
    }

    @Test
    fun aNewMeasurementCopiesEveryPointAsPendingAtTheSameExactPlaceAndKeepsTheOldOne() {
        val s = store()
        val old = s.index("floor-1", first).activeId
        clock = 5_000
        val switch = s.startNew("floor-1", first, name = "With the node in the hall", note = "moved it", nodes = listOf(MeasurementNode("n1", 1f, 2f, listOf("aa:bb"))))
        // What the floor must hold now: nothing measured, every point back as planned, same ids and positions.
        assertTrue(switch.data.scanPoints.isEmpty() && switch.data.activeRuns.isEmpty())
        assertEquals(listOf("p1", "p2", "p9"), switch.data.plannedPoints.map { it.pointId })
        assertEquals(listOf(10f to 20f, 30f to 40f, 50f to 60f), switch.data.plannedPoints.map { it.x to it.y })
        // A planned label is kept; a measured point without one gets a number.
        assertEquals(listOf("P1", "Cocina", "Hall"), switch.data.plannedPoints.map { it.label })
        assertEquals(5_000L, switch.index.measurements.last().createdAt)
        assertEquals("With the node in the hall", switch.index.measurements.last().name)
        assertEquals("n1", switch.index.measurements.last().nodes.single().id)
        // Until committed the old one is still the active one.
        assertEquals(old, switch.index.activeId)
        val committed = s.commit("floor-1")
        assertEquals(switch.index.measurements.last().id, committed.activeId)
        // The old measurement is intact, read back from its archive.
        assertEquals(first, s.load("floor-1", old, switch.data))
    }

    @Test
    fun copyingPointsCanBeSwitchedOff() {
        val s = store()
        s.index("floor-1", first)
        assertTrue(s.startNew("floor-1", first, copyPoints = false).data.plannedPoints.isEmpty())
    }

    @Test
    fun switchingBackAndForthReturnsEachMeasurementExactlyAsItWas() {
        val s = store()
        val a = s.index("floor-1", first).activeId
        val started = s.startNew("floor-1", first)
        s.commit("floor-1")
        val b = started.index.measurements.last().id
        // Measure something new in B, then go back to A and again to B.
        val liveB = started.data.copy(scanPoints = listOf(scan("p1", 10f, 20f, 9_000, -50)))
        val toA = s.switchTo("floor-1", liveB, a)
        assertEquals(first, toA.data)
        s.commit("floor-1")
        val toB = s.switchTo("floor-1", toA.data, b)
        assertEquals(liveB, toB.data)
        assertEquals(b, s.commit("floor-1").activeId)
        assertEquals(2, s.index("floor-1", toB.data).measurements.size)
    }

    @Test
    fun theActiveMeasurementIsAlwaysTheLiveDataNeverAStaleFile() {
        val s = store()
        val a = s.index("floor-1", first).activeId
        val started = s.startNew("floor-1", first)
        s.commit("floor-1")
        val b = started.index.measurements.last().id
        val liveB = started.data.copy(scanPoints = listOf(scan("p1", 10f, 20f, 9_000)))
        // B's file on disk holds the data it started with; the live data is newer, and wins.
        assertEquals(liveB, s.load("floor-1", b, liveB))
        assertEquals(first, s.load("floor-1", a, liveB))
    }

    // --- The process dies in the middle of a switch ------------------------------------------------

    @Test
    fun ifTheProcessDiesBeforeTheNewDataWasSavedTheOldMeasurementStaysActive() {
        val s = store()
        val a = s.index("floor-1", first).activeId
        s.startNew("floor-1", first) // archived and pending…; the new data was never saved: the floor still holds `first`
        val reopened = store().reconcile("floor-1", first)
        assertEquals(a, reopened.activeId)
        assertEquals(null, reopened.pending)
        assertEquals(2, reopened.measurements.size) // the new one exists, empty, and can be switched to later
    }

    @Test
    fun ifTheProcessDiesAfterTheNewDataWasSavedButBeforeTheCommitTheSwitchIsCompleted() {
        val s = store()
        s.index("floor-1", first)
        val switch = s.startNew("floor-1", first)
        // The new data reached the floor (saved), the commit did not run.
        val reopened = store().reconcile("floor-1", switch.data)
        assertEquals(switch.index.measurements.last().id, reopened.activeId)
        assertEquals(null, reopened.pending)
        // And the old measurement is still there to read.
        assertEquals(first, store().load("floor-1", switch.index.measurements.first().id, switch.data))
    }

    @Test
    fun noInterruptedSwitchEverLosesAMeasurement() {
        // Every possible stopping point of a switch from A to B and back, on a copy of the same project.
        for (savedNewData in listOf(false, true)) {
            val dir = folder.newFolder()
            val s = store(dir)
            val a = s.index("floor-1", first).activeId
            val switch = s.startNew("floor-1", first)
            val b = switch.index.measurements.last().id
            val liveAfterCrash = if (savedNewData) switch.data else first
            val reopened = store(dir)
            val index = reopened.reconcile("floor-1", liveAfterCrash)
            assertEquals(setOf(a, b), index.measurements.map { it.id }.toSet())
            // Whichever is active, the other one is readable and holds what it should.
            val other = if (index.activeId == a) b else a
            val expected = if (other == a) first else switch.data
            assertEquals("savedNewData=$savedNewData", expected, reopened.load("floor-1", other, liveAfterCrash))
        }
    }

    @Test
    fun aSwitchThatWasAbandonedIsRolledBackWhenAnotherOneStarts() {
        val s = store()
        val a = s.index("floor-1", first).activeId
        s.startNew("floor-1", first) // never applied: the floor still holds `first`
        val second = s.startNew("floor-1", first)
        // The first attempt was settled (rolled back) before the second began: no stuck state.
        assertEquals(a, second.index.activeId)
        assertEquals(a, second.index.pending!!.fromId)
        // Both attempts left an empty measurement behind; nothing measured was touched.
        assertEquals(3, second.index.measurements.size)
        assertEquals(first, s.load("floor-1", a, first))
    }

    // --- Housekeeping -------------------------------------------------------------------------------

    @Test
    fun theActiveMeasurementCannotBeDeletedButAnArchivedOneCan() {
        val s = store()
        val a = s.index("floor-1", first).activeId
        val switch = s.startNew("floor-1", first)
        val b = switch.index.measurements.last().id
        s.commit("floor-1")
        assertTrue(runCatching { s.delete("floor-1", b, switch.data) }.exceptionOrNull() is IllegalArgumentException)
        val after = s.delete("floor-1", a, switch.data)
        assertEquals(listOf(b), after.measurements.map { it.id })
        assertFalse(File(folder.root, "measurements/floor-1/$a.json").exists())
        assertTrue(runCatching { s.load("floor-1", a, switch.data) }.isFailure)
    }

    @Test
    fun renamingAndNotingNeverTouchTheData() {
        val s = store()
        val a = s.index("floor-1", first).activeId
        val index = s.update("floor-1", a, first, name = "  Before the new node  ", note = "router in the lounge")
        assertEquals("Before the new node", index.active.name)
        assertEquals("router in the lounge", index.active.note)
        assertEquals(first, s.load("floor-1", a, first))
    }

    @Test
    fun floorsAreIndependentAndIdsCannotEscapeTheProjectDirectory() {
        val s = store()
        s.index("floor-1", first)
        s.index("floor-2", MeasurementData())
        s.startNew("floor-1", first)
        assertEquals(1, s.reconcile("floor-2", MeasurementData()).measurements.size)
        for (bad in listOf("../escape", "a/b", "", "a b", ".hidden")) {
            assertTrue("floor '$bad'", runCatching { s.index(bad, first) }.exceptionOrNull() is IllegalArgumentException)
        }
        val a = s.reconcile("floor-1", first).activeId
        assertTrue(runCatching { s.load("floor-1", "../../manifest", first) }.isFailure)
        assertNotEquals("", a)
        // Everything lives under measurements/, and nothing else in the project was created.
        assertEquals(listOf("measurements"), folder.root.list().orEmpty().toList())
    }

    @Test
    fun theFilesAreVisibleToTheProjectBackupAndTheTemporariesAreNot() {
        val s = store()
        s.index("floor-1", first)
        s.startNew("floor-1", first)
        val names = File(folder.root, "measurements/floor-1").list().orEmpty().toList()
        // The backup walks the project directory and skips names starting with a dot: temporaries must be gone.
        assertTrue(names.toString(), names.none { it.startsWith(".") })
        assertTrue("index.json" in names && names.count { it.endsWith(".json") } == 3)
    }
}

/** The view model side of a measurement switch: what is read, what is replaced, what is left alone. */
class MeasurementViewModelTest {
    private fun vm() = MainViewModel({ 1L }, { "id" }, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)).apply {
        loadProject(
            MapInfo("m.png", 1000, 800), 0.05,
            listOf(ScanPoint(10, 1f, 2f, emptyList(), pointId = "p1")), emptyList(),
            listOf(AppNote("n1", "keep me", null, null, null, null, 5f, 5f, "pn1")),
            plannedPoints = listOf(PlannedPoint("p9", "Hall", 3f, 4f), PlannedPoint("home-ring-1-1", "", 1f, 1f, batch = HomeFlow.RINGS_BATCH), PlannedPoint("home-ring-2-2", "", 2f, 2f, batch = "measurement-x"))
        )
    }

    @Test
    fun theHomeRingsAreNotPartOfAMeasurement() {
        val data = vm().measurementData()
        // Suggested rings are left out; a copy of a point for a new measurement is the user's and stays, even with a ring-like id.
        assertEquals(listOf("p9", "home-ring-2-2"), data.plannedPoints.map { it.pointId })
        assertEquals(listOf("p1"), data.scanPoints.map { it.pointId })
    }

    @Test
    fun theSavedFloorNeverCarriesTheSuggestedRingsOnlyThePointsThatAreTheUsers() {
        val vm = vm()
        val saved = vm.projectSnapshot()!!.plannedPoints.map { it.pointId }
        assertEquals(listOf("p9", "home-ring-2-2"), saved) // the suggested ring is derived data: not saved, not exported, not left on another floor
        // The live state still has it: the screen draws it.
        assertTrue(vm.screenState.value.plannedPoints.any { it.pointId == "home-ring-1-1" })
    }

    @Test
    fun replacingTheDataKeepsTheFloorsNotesAndScaleAndClearsTheUndoHistory() {
        val vm = vm()
        val other = MeasurementData(plannedPoints = listOf(PlannedPoint("p1", "P1", 1f, 2f)))
        assertTrue(vm.replaceMeasurementData(other))
        val s = vm.screenState.value
        assertTrue(s.scanPoints.isEmpty())
        assertEquals(listOf("p1"), s.plannedPoints.map { it.pointId })
        assertEquals(listOf("n1"), s.notes.map { it.id })
        assertEquals(0.05, s.metersPerUnit!!, 0.0)
        assertTrue(s.actionHistory.isEmpty())
    }

    @Test
    fun aSwitchIsRefusedWhileSomethingIsInProgress() {
        val vm = vm()
        vm.requestMeasureAtPoint("p9")
        assertFalse(vm.replaceMeasurementData(MeasurementData()))
        assertEquals(listOf("p1"), vm.screenState.value.scanPoints.map { it.pointId })
    }
}
