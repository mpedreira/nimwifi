package com.mpedreira.nimwifi

import android.annotation.SuppressLint
import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The only place the measuring mode is chosen: Stop-and-Go or Continuous, and, for Stop-and-Go,
 * what a tap measures (coverage, or coverage plus tests). It replaces the two rows of toggles the
 * footer used to carry; a choice applies at once, the button only closes the dialog.
 */
object SurveyModeDialog {
    /**
     * [onMode] returns false when the mode cannot be used now (the dialog then goes back to the
     * previous one and the caller explains why).
     */
    @SuppressLint("InflateParams") // dialog content has no parent until the dialog attaches it
    fun show(
        activity: AppCompatActivity,
        scanMode: SurveyScanMode,
        measure: PointMeasure,
        summary: CharSequence,
        onMode: (SurveyScanMode) -> Boolean,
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

        var current = scanMode
        fun showMode(mode: SurveyScanMode) {
            modes.check(if (mode == SurveyScanMode.CONTINUOUS) R.id.surveyModeContinuous else R.id.surveyModePoints)
            section.visibility = if (mode == SurveyScanMode.STOP_AND_GO) View.VISIBLE else View.GONE
        }
        showMode(current)
        measures.check(if (measure == PointMeasure.COVERAGE_AND_PERFORMANCE) R.id.surveyMeasurePerformance else R.id.surveyMeasureCoverage)

        modes.setOnCheckedChangeListener { _, checkedId ->
            val wanted = if (checkedId == R.id.surveyModeContinuous) SurveyScanMode.CONTINUOUS else SurveyScanMode.STOP_AND_GO
            if (wanted == current) return@setOnCheckedChangeListener
            if (onMode(wanted)) current = wanted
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
