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
        return ProjectExportSnapshot("p1", title, null, listOf(floor("floor-1", listOf(scan("live"))), floor("floor-2", listOf(scan("other floor")))))
    }

    private val index = MeasurementIndex(
        activeId = "b",
        measurements = listOf(
            MeasurementMeta("b", "With node", createdAt = 1_765_988_160_000L), // 2025-12-17 16:16 UTC
            MeasurementMeta("a", "First", createdAt = 1_764_600_000_000L) // 2025-12-01 14:40 UTC
        )
    )

    private val data = mapOf(
        "a" to MeasurementData(scanPoints = listOf(scan("old"))),
        "b" to MeasurementData(scanPoints = listOf(scan("live"), scan("new")))
    )

    @Test
    fun oneFolderPerMeasurementOldestFirstNamedWithTheDateAndTime() {
        val entries = MeasurementExport.entries(project(), "floor-1", index, data::getValue, utc)
        assertEquals(listOf("Casa-202512011440", "Casa-202512171616"), entries.map { it.folder })
        assertEquals(listOf("a", "b"), entries.map { it.measurementId })
    }

    @Test
    fun eachFolderCarriesItsOwnMeasurementOfTheOpenFloorAndTheOtherFloorsAsTheyAre() {
        val entries = MeasurementExport.entries(project(), "floor-1", index, data::getValue, utc)
        val first = entries.first().snapshot.floors
        assertEquals(listOf("old"), first.first { it.id == "floor-1" }.survey.scanPoints.map { it.pointId })
        assertEquals(listOf("other floor"), first.first { it.id == "floor-2" }.survey.scanPoints.map { it.pointId })
        assertEquals(listOf("live", "new"), entries.last().snapshot.floors.first { it.id == "floor-1" }.survey.scanPoints.map { it.pointId })
        // The floor's own things are shared: scale and map.
        assertEquals(0.05, first.first().survey.metersPerUnit!!, 0.0)
    }

    @Test
    fun twoMeasurementsInTheSameMinuteGetDifferentFoldersAndATitleCannotEscapeTheZip() {
        val same = MeasurementIndex(activeId = "a", measurements = listOf(MeasurementMeta("a", createdAt = 1_765_988_160_000L), MeasurementMeta("b", createdAt = 1_765_988_165_000L)))
        val names = MeasurementExport.entries(project("../Mi: casa?"), "floor-1", same, { MeasurementData() }, utc).map { it.folder }
        assertEquals(2, names.toSet().size)
        assertTrue(names.toString(), names.all { '/' !in it && '\\' !in it && ':' !in it && '?' !in it && !it.startsWith(".") })
        assertEquals(listOf("_Mi_ casa_-202512171616", "_Mi_ casa_-202512171616-2"), names)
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
    fun repeatedFoldersAreRefusedSoNothingIsOverwritten() {
        val a = bundle("same", "A")
        val error = runCatching { PerformanceExport.writeFolders(java.io.ByteArrayOutputStream(), listOf(a, a)) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
