package com.mpedreira.nimwifi

import java.io.File
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MeasurementExportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val utc = TimeZone.getTimeZone("UTC")
    private fun scan(id: String) = ScanPoint(1, 1f, 1f, emptyList(), pointId = id)

    private fun project(title: String = "Casa"): ProjectExportSnapshot {
        fun floor(id: String, points: List<ScanPoint>) = FloorExportSnapshot(
            id, id, File(folder.root, "$id.png"), "plan-$id", "image-$id", false, null,
            ProjectSnapshot(MapInfo("$id.png", 100, 100), 0.05, points, emptyList(), emptyList())
        )
        return ProjectExportSnapshot("p1", title, null, listOf(floor("floor-1", listOf(scan("live-1"))), floor("floor-2", listOf(scan("live-2")))))
    }

    private fun history(vararg measurements: Pair<String, Long>, data: Map<String, MeasurementData>) =
        MeasurementExport.FloorHistory(
            MeasurementIndex(activeId = measurements.last().first, measurements = measurements.map { (id, at) -> MeasurementMeta(id, createdAt = at) }),
            data::getValue
        )

    // 2025-12-01 14:40 UTC, 2025-12-10 09:00 UTC, 2025-12-17 16:16 UTC
    private val dec1 = 1_764_600_000_000L
    private val dec10 = 1_765_357_200_000L
    private val dec17 = 1_765_988_160_000L

    private val one = history("a" to dec1, "b" to dec17, data = mapOf(
        "a" to MeasurementData(scanPoints = listOf(scan("old"))),
        "b" to MeasurementData(scanPoints = listOf(scan("live-1"), scan("new")))
    ))

    private fun points(e: MeasurementExport.Entry, floor: String) = e.snapshot.floors.first { it.id == floor }.survey.scanPoints.map { it.pointId }

    @Test
    fun oneFolderPerMomentOldestFirstNamedWithTheDateAndTime() {
        val entries = MeasurementExport.entries(project(), mapOf("floor-1" to one), utc)
        assertEquals(listOf("Casa-202512011440", "Casa-202512171616"), entries.map { it.folder })
        assertEquals(listOf("old"), points(entries[0], "floor-1"))
        assertEquals(listOf("live-1", "new"), points(entries[1], "floor-1"))
    }

    @Test
    fun aFloorWithoutMeasurementsGoesOutAsItIsInEveryFolderAndKeepsItsScale() {
        val entries = MeasurementExport.entries(project(), mapOf("floor-1" to one), utc)
        assertEquals(listOf("live-2"), points(entries[0], "floor-2"))
        assertEquals(listOf("live-2"), points(entries[1], "floor-2"))
        assertEquals(0.05, entries[0].snapshot.floors.first().survey.metersPerUnit!!, 0.0)
    }

    @Test
    fun withTwoFloorsEveryFolderShowsEachFloorAsItWasAtThatMoment() {
        val upstairs = history("u1" to dec10, "u2" to dec17 + 60_000L, data = mapOf(
            "u1" to MeasurementData(scanPoints = listOf(scan("up-before"))),
            "u2" to MeasurementData(scanPoints = listOf(scan("up-after")))
        ))
        val entries = MeasurementExport.entries(project(), mapOf("floor-1" to one, "floor-2" to upstairs), utc)
        // Moments: floor 1 on 1 Dec, floor 2 on 10 Dec, floor 1 on 17 Dec 16:16 and floor 2 a minute later.
        assertEquals(listOf("Casa-202512011440", "Casa-202512100900", "Casa-202512171616", "Casa-202512171617"), entries.map { it.folder })
        // 1 Dec: floor 2 had no measurement yet: it shows its first one.
        assertEquals(listOf("old") to listOf("up-before"), points(entries[0], "floor-1") to points(entries[0], "floor-2"))
        // 10 Dec: floor 1 still its first, floor 2 its first.
        assertEquals(listOf("old") to listOf("up-before"), points(entries[1], "floor-1") to points(entries[1], "floor-2"))
        // 17 Dec 16:16: floor 1 got its new measurement, floor 2 still the old one.
        assertEquals(listOf("live-1", "new") to listOf("up-before"), points(entries[2], "floor-1") to points(entries[2], "floor-2"))
        // A minute later floor 2 changed too, and floor 1 stays as it was.
        assertEquals(listOf("live-1", "new") to listOf("up-after"), points(entries[3], "floor-1") to points(entries[3], "floor-2"))
    }

    @Test
    fun floorsMeasuredInTheSameMinuteAreOneVersionNotTwo() {
        val a = history("a" to dec17, data = mapOf("a" to MeasurementData(scanPoints = listOf(scan("one")))))
        val b = history("b" to dec17 + 20_000L, data = mapOf("b" to MeasurementData(scanPoints = listOf(scan("two")))))
        val entries = MeasurementExport.entries(project(), mapOf("floor-1" to a, "floor-2" to b), utc)
        assertEquals(listOf("Casa-202512171616"), entries.map { it.folder })
        assertEquals(listOf("one") to listOf("two"), points(entries[0], "floor-1") to points(entries[0], "floor-2"))
    }

    @Test
    fun aTitleCannotEscapeTheZip() {
        val entries = MeasurementExport.entries(project("../Mi: casa?"), mapOf("floor-1" to one), utc)
        assertTrue(entries.toString(), entries.all { e -> '/' !in e.folder && '\\' !in e.folder && ':' !in e.folder && '?' !in e.folder && !e.folder.startsWith(".") })
        assertEquals("_Mi_ casa_-202512011440", entries.first().folder)
    }
}

class MeasurementExportZipTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun bundle(name: String, esx: String): PerformanceExport.FolderBundle {
        val e = folder.newFile("$name.esx").apply { writeText(esx) }
        val r = folder.newFile("$name.html").apply { writeText("<html>$name</html>") }
        return PerformanceExport.FolderBundle(name, "$name.esx", e, """{"esxFile":"$name.esx"}""".toByteArray(), r)
    }

    @Test
    fun theZipHoldsTheSameThreeFilesAsASingleExportInAFolderPerMeasurement() {
        val out = folder.newFile("export.zip")
        val a = bundle("Casa-202512011440", "ESX A")
        val b = bundle("Casa-202512171616", "ESX B")
        out.outputStream().use { PerformanceExport.writeFolders(it, listOf(a, b)) }
        java.util.zip.ZipFile(out).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(
                listOf("Casa-202512011440/Casa-202512011440.esx", "Casa-202512011440/wiprober-performance.json", "Casa-202512011440/wiprober-report.html",
                    "Casa-202512171616/Casa-202512171616.esx", "Casa-202512171616/wiprober-performance.json", "Casa-202512171616/wiprober-report.html"),
                names
            )
            assertEquals("ESX B", zip.getInputStream(zip.getEntry("Casa-202512171616/Casa-202512171616.esx")).readBytes().decodeToString())
            assertEquals("<html>Casa-202512011440</html>", zip.getInputStream(zip.getEntry("Casa-202512011440/wiprober-report.html")).readBytes().decodeToString())
        }
        assertEquals(PerformanceExport.entryNames(a).size, 3)
        assertTrue(PerformanceExport.entryNames(a).all { it.startsWith("Casa-202512011440/") })
    }

    @Test
    fun aMeasurementCanCarryExtraFilesNextToTheThreeUsualOnes() {
        val e = folder.newFile("e.esx").apply { writeText("ESX") }
        val r = folder.newFile("r.html").apply { writeText("<html/>") }
        val home = PerformanceExport.FolderBundle("Casa-1", "Casa-1.esx", e, "{}".toByteArray(), r, mapOf(HomeExport.FILE_NAME to """{"format":"wiprober-home"}""".toByteArray()))
        val plain = PerformanceExport.FolderBundle("Casa-0", "Casa-0.esx", e, "{}".toByteArray(), r)
        val out = folder.newFile("x.zip")
        out.outputStream().use { PerformanceExport.writeFolders(it, listOf(plain, home)) }
        java.util.zip.ZipFile(out).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue("Casa-1/wiprober-home.json" in names)
            assertTrue("a measurement without home data has no such file", "Casa-0/wiprober-home.json" !in names)
            assertEquals("""{"format":"wiprober-home"}""", zip.getInputStream(zip.getEntry("Casa-1/wiprober-home.json")).readBytes().decodeToString())
        }
        assertTrue("Casa-1/wiprober-home.json" in PerformanceExport.entryNames(home))
        assertEquals(3, PerformanceExport.entryNames(plain).size)
    }

    @Test
    fun repeatedFoldersAreRefusedSoNothingIsOverwritten() {
        val a = bundle("same", "A")
        val error = runCatching { PerformanceExport.writeFolders(java.io.ByteArrayOutputStream(), listOf(a, a)) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
