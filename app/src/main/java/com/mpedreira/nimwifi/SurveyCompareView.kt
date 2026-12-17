package com.mpedreira.nimwifi

import android.graphics.Color
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mpedreira.nimwifi.databinding.ActivitySurveyBinding
import kotlin.math.hypot

/**
 * A comparison of two measurements drawn on the plan: the smooth change map under, each point with
 * its change written on it, one band at a time. While it is open it takes over the footer: the band
 * is the chip, *Details* opens the full text, *Close* goes back. Taps on the plan read a point.
 */
internal class SurveyCompareView(
    private val activity: AppCompatActivity,
    private val binding: ActivitySurveyBinding,
    private val viewModel: MainViewModel,
    private val rerender: () -> Unit,
    private val refreshControls: () -> Unit
) {
    private var result: MeshComparisonResult? = null
    private var title = ""
    private var beforeLabel = ""
    private var afterLabel = ""
    private var detail = ""
    private var band = ""

    val active: Boolean get() = result != null

    fun show(before: String, after: String, comparison: MeshComparisonResult, detailText: String) {
        val bands = MeasurementReport.bands(comparison)
        if (bands.isEmpty()) {
            MaterialAlertDialogBuilder(activity).setMessage(detailText).setPositiveButton(R.string.cmp_close, null).show()
            return
        }
        result = comparison
        beforeLabel = before
        afterLabel = after
        title = activity.getString(R.string.compare_title, before, after)
        detail = detailText
        band = bands.first()
        publish()
    }

    fun close() {
        result = null
        binding.pointsOverlay.setChanges(emptyList(), emptyList(), 0f)
        binding.surveyGuideLegend.visibility = View.GONE
        refreshControls()
        rerender()
    }

    fun cycleBand() {
        val bands = result?.let(MeasurementReport::bands) ?: return
        band = bands[(bands.indexOf(band) + 1) % bands.size]
        publish()
    }

    fun showDetail() {
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(detail).setPositiveButton(R.string.cmp_close, null).show()
    }

    /** A tap on the plan, in plan pixels: reads the nearest point's dBm before and after. */
    fun onTap(x: Float, y: Float) {
        val r = result ?: return
        val scale = HomeBridge.scale(viewModel.screenState.value.metersPerUnit)
        val near = MeasurementReport.markers(r, band).minByOrNull { hypot(it.x / scale - x, it.y / scale - y) } ?: return
        if (hypot(near.x / scale - x, near.y / scale - y) > TAP_RADIUS_PX) return
        fun dbm(v: Int?) = v?.let { activity.getString(R.string.cmp_point_dbm, it) } ?: activity.getString(R.string.cmp_point_none)
        Toast.makeText(activity, activity.getString(R.string.cmp_point, near.pointId, dbm(near.beforeDbm), dbm(near.afterDbm)), Toast.LENGTH_LONG).show()
    }

    /** The footer while a comparison is open. */
    fun applyFooter() {
        val r = result ?: return
        val b = r.bands.firstOrNull { it.band == band } ?: return
        binding.surveyStatusText.text = activity.getString(
            R.string.cmp_summary, title,
            band, Math.round(b.coveredBeforePct).toInt(), Math.round(b.coveredAfterPct).toInt(), b.improved, b.same, b.worse + b.noLongerHeard
        )
        binding.modeChipButton.text = activity.getString(R.string.cmp_band_chip, band)
        binding.continuousActionButton.visibility = View.VISIBLE
        binding.continuousActionButton.setText(R.string.cmp_detail)
        binding.continuousActionButton.icon = null
        binding.homeDropButton.setText(R.string.cmp_close)
        binding.homeDropButton.visibility = View.VISIBLE
    }

    private fun publish() {
        val r = result ?: return
        val scale = HomeBridge.scale(viewModel.screenState.value.metersPerUnit)
        val map = viewModel.screenState.value.mapInfo
        val colours = mapOf(
            MeasurementReport.ChangeKind.BETTER to GREEN, MeasurementReport.ChangeKind.GAINED to GREEN,
            MeasurementReport.ChangeKind.WORSE to RED, MeasurementReport.ChangeKind.LOST to RED,
            MeasurementReport.ChangeKind.SAME to GREY
        )
        val markers = MeasurementReport.markers(r, band).map {
            PointsOverlayView.ChangeMarker((it.x / scale).toFloat(), (it.y / scale).toFloat(), colours.getValue(it.kind), it.label)
        }
        val cells = if (map == null) emptyList() else {
            val floor = HomeFloor(map.width * scale, map.height * scale)
            MeshComparison.changeMap(r.changes.filter { it.band == band }, floor).map {
                PointsOverlayView.ChangeCell((it.x / scale).toFloat(), (it.y / scale).toFloat(), it.deltaDb.toFloat(), it.confidence.toFloat())
            }
        }
        binding.pointsOverlay.setChanges(markers, cells, (1.0 / scale).toFloat())
        binding.surveyGuideLegend.text = activity.getString(R.string.cmp_legend)
        binding.surveyGuideLegend.visibility = View.VISIBLE
        refreshControls()
        rerender()
    }

    private companion object {
        const val TAP_RADIUS_PX = 40f
        val GREEN = Color.rgb(27, 110, 32)
        val RED = Color.rgb(198, 40, 40)
        val GREY = Color.rgb(117, 117, 117)
    }
}
