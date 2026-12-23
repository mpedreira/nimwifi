package com.mpedreira.nimwifi

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** The page before the file picker: which files it offers and that its texts exist in both languages. */
class FileChoiceTest {
    @Test
    fun theFloorPlanPagesOfferImagesAndOnlyANewProjectKeepsThePermission() {
        // Images, PDF and the CAD types a picker may report a DXF under (a DXF is often octet-stream, so the file's content decides).
        for (choice in listOf(FileChoice.FLOOR_PLAN, FileChoice.ADD_FLOOR_PLAN)) {
            assertTrue(choice.mimeTypes.toList().containsAll(listOf("image/*", "application/pdf", "image/vnd.dxf", "application/dxf", "application/octet-stream")))
        }
        assertArrayEquals(FileChoice.FLOOR_PLAN.mimeTypes, FileChoice.ADD_FLOOR_PLAN.mimeTypes)
        assertTrue(FileChoice.FLOOR_PLAN.persistGrant)
        assertFalse("an added floor is copied at once", FileChoice.ADD_FLOOR_PLAN.persistGrant)
        assertTrue(FileChoice.FLOOR_PLAN.isImage && FileChoice.ADD_FLOOR_PLAN.isImage)
    }

    @Test
    fun theProjectFilePageOffersTheSameTypesTheHubAlwaysDid() {
        assertArrayEquals(arrayOf("application/vnd.ekahau.esx", "application/zip", "application/octet-stream"), FileChoice.PROJECT_FILE.mimeTypes)
        assertFalse(FileChoice.PROJECT_FILE.isImage)
        assertFalse(FileChoice.PROJECT_FILE.persistGrant)
    }

    @Test
    fun anUnknownChoiceFallsBackToTheFloorPlan() {
        assertEquals(FileChoice.PROJECT_FILE, FileChoice.of("PROJECT_FILE"))
        assertEquals(FileChoice.FLOOR_PLAN, FileChoice.of(null))
        assertEquals(FileChoice.FLOOR_PLAN, FileChoice.of("nope"))
    }

    private fun parse(path: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).documentElement

    private fun strings(root: Element): Map<String, String> = root.getElementsByTagName("string").let { nodes ->
        (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
    }

    private fun arrays(root: Element): Map<String, List<String>> = root.getElementsByTagName("string-array").let { nodes ->
        (0 until nodes.length).map { nodes.item(it) as Element }.associate { array ->
            val items = array.getElementsByTagName("item")
            array.getAttribute("name") to (0 until items.length).map { items.item(it).textContent }
        }
    }

    @Test
    fun everyTextOfThePageIsTranslatedWithTheSameNumberOfLines() {
        val en = parse("src/main/res/values/strings.xml")
        val es = parse("src/main/res/values-es/strings.xml")
        val keys = strings(en).keys.filter { it.startsWith("select_file_") }
        assertTrue(keys.size >= 10)
        keys.forEach { key -> assertTrue("$key is not translated", strings(es)[key]?.isNotBlank() == true) }
        val tips = arrays(en).keys.filter { it.startsWith("select_") && it.endsWith("_tips") }.toSet()
        assertEquals(setOf("select_floor_plan_tips", "select_add_floor_tips", "select_project_file_tips"), tips)
        tips.forEach { name ->
            assertEquals("$name has another number of lines in Spanish", arrays(en).getValue(name).size, arrays(es).getValue(name).size)
            assertTrue(arrays(es).getValue(name).all { it.isNotBlank() && it !in arrays(en).getValue(name) })
        }
    }
}
