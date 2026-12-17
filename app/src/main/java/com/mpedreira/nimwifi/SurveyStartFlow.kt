package com.mpedreira.nimwifi

import android.widget.CheckBox
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * What happens when a floor is opened for the first time: choose how to measure (one list, the
 * three modes), and, unless the user turned it off, one confirmation before starting. It is asked
 * once per floor; the mode can always be changed from the footer. The scale is not a question:
 * the dialog only says what skipping it means.
 */
internal class SurveyStartFlow(
    private val activity: AppCompatActivity,
    private val store: SurveyGuideSettingsStore,
    private val choose: (SurveyModeChoice) -> Boolean
) {
    fun maybeAsk(projectId: String, floorId: String, hasScale: Boolean, alreadyInHome: Boolean) {
        if (alreadyInHome || store.modeChosen(projectId, floorId)) return
        val options = listOf(
            SurveyModeChoice.HOME to R.string.start_mode_home,
            SurveyModeChoice.POINTS to R.string.start_mode_points,
            SurveyModeChoice.CONTINUOUS to R.string.start_mode_continuous
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.start_mode_title)
            .setMessage(if (hasScale) null else activity.getString(R.string.start_scale_missing))
            .setItems(options.map { activity.getString(it.second) }.toTypedArray()) { _, which ->
                val choice = options[which].first
                if (!choose(choice)) return@setItems
                store.setModeChosen(projectId, floorId)
                if (store.askBeforeStarting()) confirm(choice)
            }
            // Dismissing is not choosing: it is asked again the next time the floor is opened.
            .show()
    }

    private fun confirm(choice: SurveyModeChoice) {
        val text = when (choice) {
            SurveyModeChoice.HOME -> activity.getString(R.string.start_confirm_home, HomeParams().targetReadings)
            SurveyModeChoice.POINTS -> activity.getString(R.string.start_confirm_points)
            SurveyModeChoice.CONTINUOUS -> activity.getString(R.string.start_confirm_continuous)
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * activity.resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        val dontAsk = CheckBox(activity).apply { setText(R.string.start_dont_ask) }
        box.addView(dontAsk)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.start_confirm_title)
            .setMessage(text)
            .setView(box)
            .setPositiveButton(R.string.start_confirm_go) { _, _ -> if (dontAsk.isChecked) store.setAskBeforeStarting(false) }
            .show()
    }
}
