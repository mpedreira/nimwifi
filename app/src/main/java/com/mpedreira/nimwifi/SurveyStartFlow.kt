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
    /** Whether the floor has a scale right now (it may have just been set). */
    private val hasScaleNow: () -> Boolean,
    /** Starts the scale calibration on the plan. */
    private val calibrate: () -> Unit,
    /** Shows the full-screen choice of how to measure. */
    private val showPicker: () -> Unit
) {
    private var projectId = ""
    private var floorId = ""
    private var waitingForScale = false

    /** The first time a floor is opened: the scale (it can be skipped), then how to measure. */
    fun maybeAsk(projectId: String, floorId: String, hasScale: Boolean, alreadyInHome: Boolean) {
        this.projectId = projectId
        this.floorId = floorId
        if (alreadyInHome || store.modeChosen(projectId, floorId)) return
        if (!hasScale && !store.scaleAsked(projectId, floorId)) return askScale()
        askMode(hasScale)
    }

    /** The calibration on the plan is over (set, corrected away from, or cancelled): on to the mode. */
    fun calibrationEnded() {
        if (!waitingForScale) return
        waitingForScale = false
        askMode(hasScaleNow())
    }

    private fun askScale() {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.scale_dialog_title)
            .setMessage(R.string.scale_dialog_message)
            .setPositiveButton(R.string.scale_dialog_now) { _, _ ->
                store.setScaleAsked(projectId, floorId)
                waitingForScale = true
                calibrate()
            }
            .setNegativeButton(R.string.scale_dialog_later) { _, _ ->
                store.setScaleAsked(projectId, floorId)
                askMode(false)
            }
            // Back is allowed: it counts as «later», so nobody is trapped in the question.
            .setOnCancelListener { store.setScaleAsked(projectId, floorId); askMode(false) }
            .show()
    }

    private fun askMode(hasScale: Boolean) {
        if (store.modeChosen(projectId, floorId)) return
        // Dismissing is not choosing: it is asked again the next time the floor is opened.
        showPicker()
    }

    /** A mode was chosen (from the picker, at any time): remembered, and confirmed once unless turned off. */
    fun chosen(choice: SurveyModeChoice) {
        if (projectId.isEmpty()) return
        store.setModeChosen(projectId, floorId)
        if (store.askBeforeStarting()) confirm(choice)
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
