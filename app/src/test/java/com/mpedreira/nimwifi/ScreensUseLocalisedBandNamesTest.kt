package com.mpedreira.nimwifi

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [WifiBands.label] is the Spanish text of the exported reports ("2,4 GHz"). A screen that used it showed
 * "2,4 GHz" next to "2.4 GHz" in the English app; screens go through Context.bandLabel instead.
 */
class ScreensUseLocalisedBandNamesTest {
    private val screens = listOf(
        "SurveyHomeMode.kt", "SurveyMeasurements.kt", "SurveyActivity.kt", "ConfigurationActivity.kt", "BandWeightsBar.kt"
    )

    @Test
    fun noScreenWritesTheSpanishReportBandName() {
        val dir = listOf("src/main/java/com/mpedreira/nimwifi", "app/src/main/java/com/mpedreira/nimwifi").map(::File).first { it.isDirectory }
        val offenders = screens.filter { "WifiBands.label(" in File(dir, it).readText() }
        assertTrue("These screens use WifiBands.label (use bandLabel): $offenders", offenders.isEmpty())
    }
}
