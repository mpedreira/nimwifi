package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `AlertDialog.Builder.setMessage` together with `setItems` / `setSingleChoiceItems` / `setMultiChoiceItems` /
 * `setAdapter` draws only the message: the list is **hidden** and the dialog shows just its buttons. JVM tests
 * never see it; on a device it left «Place the APs» (kind of change) and the actions of a measurement with a
 * note unusable. A message above a list goes through [MessageListDialog].
 */
class DialogMessageWithItemsTest {
    @Test
    fun noDialogCombinesAMessageWithAList() {
        val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("main sources not found", sources.isNotEmpty())
        val problems = sources.flatMap { file ->
            val text = file.readText()
            offendingBuilders(text).map { line -> "${file.name}:$line" }
        }
        assertTrue(
            "These dialogs set a message and a list, and Android hides the list (use MessageListDialog):\n" + problems.joinToString("\n"),
            problems.isEmpty()
        )
    }

    @Test
    fun checkerFlagsTheCombinationAndOnlyThat() {
        val bad = """
            fun a() {
                MaterialAlertDialogBuilder(activity)
                    .setTitle("t")
                    .setMessage("m")
                    .setItems(arrayOf("x")) { _, _ -> }
                    .show()
            }
        """.trimIndent()
        assertEquals(listOf(2), offendingBuilders(bad))
        val messageOnly = "AlertDialog.Builder(c).setTitle(\"t\").setMessage(\"m\").setPositiveButton(1, null).show()"
        val itemsOnly = "MaterialAlertDialogBuilder(c).setTitle(\"t\").setItems(arrayOf(\"x\")) { _, _ -> }.show()"
        assertTrue(offendingBuilders(messageOnly).isEmpty())
        assertTrue(offendingBuilders(itemsOnly).isEmpty())
        // Two dialogs one after the other: the message of the first must not taint the list of the second.
        val two = messageOnly + "\n" + itemsOnly
        assertTrue(offendingBuilders(two).isEmpty())
    }

    /** Line numbers (1-based) where a builder chain that sets a message and a list starts. */
    private fun offendingBuilders(source: String): List<Int> {
        val start = Regex("""(MaterialAlertDialogBuilder|AlertDialog\.Builder)\(""")
        val list = Regex("""\.(setItems|setSingleChoiceItems|setMultiChoiceItems|setAdapter)\(""")
        return start.findAll(source).mapNotNull { m ->
            val ends = listOf(".show()", ".create()").map { source.indexOf(it, m.range.first) }.filter { it >= 0 }
            val end = ends.minOrNull() ?: return@mapNotNull null
            val chain = source.substring(m.range.first, end)
            if (chain.contains(".setMessage(") && list.containsMatchIn(chain)) source.substring(0, m.range.first).count { it == '\n' } + 1 else null
        }.toList()
    }
}
