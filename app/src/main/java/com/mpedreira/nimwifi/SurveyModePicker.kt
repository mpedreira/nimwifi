package com.mpedreira.nimwifi

import android.app.Dialog
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/** The modes of the survey screen: the guided one for a home, and the two free ones. */
enum class SurveyModeChoice { HOME, POINTS, CONTINUOUS }

/**
 * The full-screen choice of *how to measure*: three big buttons (Home, Stop-and-Go, Continuous) and,
 * below, the helpers of the plan (place the APs, the house limits, the measurement settings).
 *
 * The guided parts need the plan's scale: without it they are shown disabled, with the reason,
 * instead of leading to a half-working screen. A mode is started from here and the picker closes;
 * the helpers keep it open only when they have nothing to show.
 */
object SurveyModePicker {
    class Actions(
        /** Starts a mode; false when it cannot be used now (the picker stays open). */
        val onMode: (SurveyModeChoice) -> Boolean,
        val onPlaceAps: () -> Unit,
        val onLimits: () -> Unit,
        val onSettings: () -> Unit,
        val onMeasure: (PointMeasure) -> Unit
    )

    fun show(activity: AppCompatActivity, hasScale: Boolean, measure: PointMeasure, summary: CharSequence, actions: Actions): Dialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val dialog = Dialog(activity, R.style.Theme_NimWifi)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        fun text(res: Int, appearance: Int) = TextView(activity).apply {
            setText(res)
            setTextAppearance(appearance)
        }
        column.addView(text(R.string.mode_dialog_title, com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall))
        if (summary.isNotBlank()) column.addView(TextView(activity).apply {
            text = summary
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setPadding(0, dp(4), 0, 0)
        })
        if (!hasScale) column.addView(TextView(activity).apply {
            setText(R.string.picker_needs_scale)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, dp(12), 0, 0)
        })

        fun button(label: Int, enabled: Boolean = true, outlined: Boolean = false, run: () -> Unit) = MaterialButton(
            activity, null, if (outlined) com.google.android.material.R.attr.materialButtonOutlinedStyle else com.google.android.material.R.attr.materialButtonStyle
        ).apply {
            setText(label)
            isEnabled = enabled
            minHeight = dp(if (outlined) 52 else 72)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
            setOnClickListener { run() }
        }
        fun mode(label: Int, choice: SurveyModeChoice, needsScale: Boolean) =
            button(label, enabled = hasScale || !needsScale) { if (actions.onMode(choice)) dialog.dismiss() }.also {
                it.id = when (choice) {
                    SurveyModeChoice.HOME -> R.id.surveyModeHome
                    SurveyModeChoice.POINTS -> R.id.surveyModePoints
                    SurveyModeChoice.CONTINUOUS -> R.id.surveyModeContinuous
                }
            }

        column.addView(mode(R.string.picker_home, SurveyModeChoice.HOME, needsScale = true).also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(24) })
        column.addView(mode(R.string.scan_mode_stop_and_go, SurveyModeChoice.POINTS, needsScale = false))
        column.addView(CheckBox(activity).apply {
            setText(R.string.measure_coverage_performance)
            isChecked = measure == PointMeasure.COVERAGE_AND_PERFORMANCE
            setOnCheckedChangeListener { _, on -> actions.onMeasure(if (on) PointMeasure.COVERAGE_AND_PERFORMANCE else PointMeasure.COVERAGE) }
        })
        column.addView(mode(R.string.scan_mode_continuous, SurveyModeChoice.CONTINUOUS, needsScale = false))

        column.addView(button(R.string.picker_place_aps, enabled = hasScale, outlined = true) { dialog.dismiss(); actions.onPlaceAps() }.also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(32) })
        column.addView(button(R.string.action_house_limits, enabled = hasScale, outlined = true) { dialog.dismiss(); actions.onLimits() })
        column.addView(button(R.string.picker_settings, outlined = true) { actions.onSettings() })
        column.addView(button(R.string.home_result_close, outlined = true) { dialog.dismiss() })

        dialog.setContentView(ScrollView(activity).apply { addView(column) })
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        dialog.show()
        return dialog
    }
}
