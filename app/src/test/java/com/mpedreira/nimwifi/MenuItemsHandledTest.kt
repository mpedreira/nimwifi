package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A menu item with no handler does nothing when tapped, and no JVM test notices: «Versions of the APs…» and
 * «Compare measurements…» in the survey menu were dead on a device. Every item declared in a menu XML must be
 * referenced as `R.id.<name>` somewhere in the main sources (the click handler).
 */
class MenuItemsHandledTest {
    @Test
    fun everyMenuItemHasAHandler() {
        val menus = File("src/main/res/menu").listFiles { f -> f.extension == "xml" }.orEmpty()
        assertTrue("menus not found", menus.isNotEmpty())
        val code = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val dead = menus.flatMap { menu -> declaredIds(menu.readText()).map { menu.name to it } }
            .filter { (_, id) -> !code.contains("R.id.$id") }
            .map { (menu, id) -> "$menu: $id" }
        assertTrue("Menu items without a handler:\n" + dead.joinToString("\n"), dead.isEmpty())
    }

    @Test
    fun checkerReadsTheDeclaredIds() {
        val xml = """<menu><item android:id="@+id/action_a" android:title="x"/><item
            android:id="@+id/action_b" /></menu>"""
        assertEquals(listOf("action_a", "action_b"), declaredIds(xml))
    }

    private fun declaredIds(xml: String) = Regex("""android:id="@\+id/(\w+)"""").findAll(xml).map { it.groupValues[1] }.toList()
}
