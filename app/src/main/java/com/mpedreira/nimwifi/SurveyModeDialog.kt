package com.mpedreira.nimwifi

import android.annotation.SuppressLint
import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The modes of the survey screen: the guided one for a home, and the two free ones. */
enum class SurveyModeChoice { HOME, POINTS, CONTINUOUS }

/**
 * The only place the measuring mode is chosen: Home (guided), Stop-and-Go or Continuous, and, for
 * Stop-and-Go, what a tap measures (coverage, or coverage plus tests). It replaces the two rows of
 * toggles the footer used to carry; a choice applies at once, the button only closes the dialog.
 */
object SurveyModeDialog {
    /**
     * [onChoice] returns false when the mode cannot be used now (the dialog then goes back to the
     * previous one and the caller explains why).
     */
    @SuppressLint("InflateParams") // dialog content has no parent until the dialog attaches it
    fun show(
        activity: AppCompatActivity,
        choice: SurveyModeChoice,
        measure: PointMeasure,
        summary: CharSequence,
        onChoice: (SurveyModeChoice) -> Boolean,
        onMeasure: (PointMeasure) -> Unit
    ) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_survey_mode, null)
        val modes = view.findViewById<RadioGroup>(R.id.surveyModeGroup)
        val measures = view.findViewById<RadioGroup>(R.id.surveyMeasureGroup)
        val section = view.findViewById<View>(R.id.surveyMeasureSection)
        view.findViewById<TextView>(R.id.surveyModeSummary).apply {
            text = summary
            visibility = if (summary.isBlank()) View.GONE else View.VISIBLE
        }

        var current = choice
        fun showMode(mode: SurveyModeChoice) {
            modes.check(when (mode) {
                SurveyModeChoice.HOME -> R.id.surveyModeHome
                SurveyModeChoice.POINTS -> R.id.surveyModePoints
                SurveyModeChoice.CONTINUOUS -> R.id.surveyModeContinuous
            })
            section.visibility = if (mode == SurveyModeChoice.POINTS) View.VISIBLE else View.GONE
        }
        showMode(current)
        measures.check(if (measure == PointMeasure.COVERAGE_AND_PERFORMANCE) R.id.surveyMeasurePerformance else R.id.surveyMeasureCoverage)

        modes.setOnCheckedChangeListener { _, checkedId ->
            val wanted = when (checkedId) {
                R.id.surveyModeHome -> SurveyModeChoice.HOME
                R.id.surveyModeContinuous -> SurveyModeChoice.CONTINUOUS
                else -> SurveyModeChoice.POINTS
            }
            if (wanted == current) return@setOnCheckedChangeListener
            if (onChoice(wanted)) current = wanted
            showMode(current)
        }
        measures.setOnCheckedChangeListener { _, checkedId ->
            onMeasure(if (checkedId == R.id.surveyMeasurePerformance) PointMeasure.COVERAGE_AND_PERFORMANCE else PointMeasure.COVERAGE)
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.mode_dialog_title)
            .setView(view)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }
}
