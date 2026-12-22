package com.mpedreira.nimwifi

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Projects hold floor plans, Wi-Fi measurements (SSID, BSSID), routes and notes. Android's cloud backup and the
 * device-to-device transfer must never take them (the user's own "Back up project" copy is the way to move one),
 * and neither must they take the imported configuration or the device-local choices.
 */
class BackupRulesTest {
    private fun file(vararg candidates: String): File = candidates.map(::File).first { it.isFile }

    private val sourceDir = listOf("src/main/java/com/mpedreira/nimwifi", "app/src/main/java/com/mpedreira/nimwifi").map(::File).first { it.isDirectory }
    private val xmlDir = listOf("src/main/res/xml", "app/src/main/res/xml").map(::File).first { it.isDirectory }

    /** The folder names the code really writes to, read from the code so a rename cannot leave the rules behind. */
    private fun constant(source: String, name: String): String =
        Regex("""\b$name\s*=\s*"([^"]+)"""").find(File(sourceDir, source).readText())?.groupValues?.get(1)
            ?: error("$name not found in $source")

    private val projects = constant("ProjectRepository.kt", "PROJECTS_DIRECTORY")
    private val privateConfig = constant("WiproberConfigStore.kt", "DIRECTORY")

    private fun excludes(section: Element): Set<Pair<String, String>> =
        (0 until section.childNodes.length).map { section.childNodes.item(it) }.filterIsInstance<Element>()
            .filter { it.tagName == "exclude" }.map { it.getAttribute("domain") to it.getAttribute("path") }.toSet()

    private fun parse(name: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(xmlDir, name)).documentElement

    private val mustExclude = listOf(
        "file" to "$projects/",
        "file" to "$privateConfig/",
        "sharedpref" to "throughput_settings.xml",
        "sharedpref" to "app_update.xml",
        "sharedpref" to "survey_guide_settings.xml"
    )

    @Test
    fun theFoldersAreTheOnesTheCodeUses() {
        assertEquals("projects", projects)
        assertEquals("private-config", privateConfig)
    }

    @Test
    fun androidTwelveAndNewerExcludeProjectsFromCloudBackupAndDeviceTransfer() {
        val root = parse("data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val el = root.getElementsByTagName(section).item(0) as? Element ?: error("no <$section>")
            val found = excludes(el)
            for (rule in mustExclude) assertTrue("$section does not exclude $rule", rule in found)
            assertEquals("$section must only exclude: an <include> would take data the exclusions are meant to keep out", 0, el.getElementsByTagName("include").length)
        }
    }

    @Test
    fun androidElevenAndOlderExcludeProjectsToo() {
        val root = parse("backup_rules.xml")
        val found = excludes(root)
        for (rule in mustExclude) assertTrue("full-backup-content does not exclude $rule", rule in found)
        assertEquals(0, root.getElementsByTagName("include").length)
    }

    @Test
    fun theManifestUsesBothRuleFiles() {
        val manifest = file("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").readText()
        assertTrue("@xml/data_extraction_rules" in manifest)
        assertTrue("@xml/backup_rules" in manifest)
    }
}
