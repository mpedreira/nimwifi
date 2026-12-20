package com.mpedreira.nimwifi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.text.TextUtils
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/**
 * The coverage of a plan across its measurements: one line per band (solid: points; dashed: routes),
 * 0–100 % on the vertical, one column per measurement, each value written next to its dot. A gap in
 * a line is a measurement where that was not heard or not done (never a 0). The text under the chart
 * in the evolution dialog says the same, so the chart is never the only way to read it.
 */
class EvolutionChartView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var labels: List<String> = emptyList()
    private var series: List<MeasurementReport.Series> = emptyList()
    private val density = resources.displayMetrics.density
    private val ink = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
    private val grid = Paint().apply { color = (ink and 0x00FFFFFF) or (0x33 shl 24); strokeWidth = 1f * density; style = Paint.Style.STROKE }
    private val axis = TextPaint().apply { color = ink; textSize = 11f * density; isAntiAlias = true }
    private val valueText = TextPaint().apply { textSize = 10f * density; isAntiAlias = true; isFakeBoldText = true }
    private val line = Paint().apply { strokeWidth = 2.5f * density; style = Paint.Style.STROKE; isAntiAlias = true; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    /** `apChanged[i]`: the AP layout changed between measurement i-1 and i (drawn as a dashed mark between them). */
    private var apChanged: List<Boolean> = emptyList()
    private val apMark = Paint().apply { color = Color.rgb(176, 96, 0); strokeWidth = 2f * density; style = Paint.Style.STROKE; isAntiAlias = true }
    private val apTriangle = Paint().apply { color = Color.rgb(176, 96, 0); style = Paint.Style.FILL; isAntiAlias = true }
    private val trianglePath = android.graphics.Path()
    private var apLegend = ""

    // Everything drawn is prepared outside onDraw: nothing is allocated per frame.
    private val dashRoutes = DashPathEffect(floatArrayOf(10f * density, 6f * density), 0f)
    private val dashLegend = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    private val gridValues = intArrayOf(0, 25, 50, 75, 100)
    private val gridTexts = Array(gridValues.size) { "${gridValues[it]}%" }
    private var clipped: List<String> = emptyList()
    private var valueTexts: List<List<String?>> = emptyList()

    fun setEvolution(labels: List<String>, series: List<MeasurementReport.Series>, apChanged: List<Boolean> = emptyList(), apLegend: String = "") {
        this.labels = labels
        this.series = series
        this.apChanged = apChanged
        this.apLegend = apLegend
        valueTexts = series.map { s -> s.values.map { v -> v?.let { Math.round(it).toString() } } }
        contentDescription = describe()
        clip()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clip()
    }

    /** One label per measurement, clipped to its column; recomputed when the labels or the width change, never while drawing. */
    private fun clip() {
        if (width == 0 || labels.isEmpty()) { clipped = labels; return }
        val slot = if (labels.size == 1) width - 52f * density else (width - 52f * density) / (labels.size - 1)
        clipped = labels.map { TextUtils.ellipsize(it, axis, minOf(slot, 90f * density), TextUtils.TruncateAt.END).toString() }
    }

    /** The chart in words, for a screen reader. */
    private fun describe(): String = series.joinToString(". ") { s ->
        s.name + ": " + labels.indices.joinToString(", ") { i -> labels[i] + " " + (s.values.getOrNull(i)?.let { "${Math.round(it)} %" } ?: "—") }
    }

    private fun colour(s: MeasurementReport.Series) = if (s.band == WifiBands.B6) Color.rgb(123, 31, 162) else Color.rgb(21, 101, 192)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (240 * density).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (labels.isEmpty() || series.isEmpty()) return
        val left = 38f * density
        val right = width - 14f * density
        val top = 30f * density
        val bottom = height - 30f * density
        fun y(v: Double) = (bottom - (v / 100.0) * (bottom - top)).toFloat()
        fun x(i: Int) = if (labels.size == 1) (left + right) / 2 else left + (right - left) * i / (labels.size - 1)

        // Grid and the vertical scale.
        for (g in gridValues.indices) {
            val gy = y(gridValues[g].toDouble())
            canvas.drawLine(left, gy, right, gy, grid)
            axis.textAlign = Paint.Align.RIGHT
            canvas.drawText(gridTexts[g], left - 6f * density, gy + axis.textSize / 3f, axis)
        }
        // One label per measurement, clipped to its column.
        axis.textAlign = Paint.Align.CENTER
        for (i in clipped.indices) canvas.drawText(clipped[i], x(i), bottom + 18f * density, axis)
        // The APs changed between two measurements: a dashed mark between their columns, so a jump in the lines can be read against it.
        apMark.pathEffect = dashLegend
        for (i in apChanged.indices) {
            if (!apChanged[i] || i == 0 || i >= labels.size) continue
            val mx = (x(i - 1) + x(i)) / 2f
            canvas.drawLine(mx, top, mx, bottom, apMark)
            trianglePath.reset()
            trianglePath.moveTo(mx - 5f * density, top - 2f * density)
            trianglePath.lineTo(mx + 5f * density, top - 2f * density)
            trianglePath.lineTo(mx, top + 7f * density)
            trianglePath.close()
            canvas.drawPath(trianglePath, apTriangle)
        }
        // The lines: broken at a gap, never joined across it.
        for (si in series.indices) {
            val s = series[si]
            line.color = colour(s)
            line.pathEffect = if (s.routes) dashRoutes else null
            dot.color = line.color
            valueText.color = line.color
            var previous = -1
            for (i in s.values.indices) {
                val v = s.values[i]
                if (v == null) { previous = -1; continue }
                if (previous >= 0) canvas.drawLine(x(previous), y(s.values[previous]!!), x(i), y(v), line)
                previous = i
            }
            for (i in s.values.indices) {
                val v = s.values[i] ?: continue
                canvas.drawCircle(x(i), y(v), 4f * density, dot)
                valueText.textAlign = Paint.Align.CENTER
                canvas.drawText(valueTexts[si][i] ?: continue, x(i), y(v) - 8f * density, valueText)
            }
        }
        // Legend, top.
        var cursor = left
        for (s in series) {
            line.color = colour(s)
            line.pathEffect = if (s.routes) dashLegend else null
            canvas.drawLine(cursor, 12f * density, cursor + 22f * density, 12f * density, line)
            axis.textAlign = Paint.Align.LEFT
            canvas.drawText(s.name, cursor + 26f * density, 12f * density + axis.textSize / 3f, axis)
            cursor += 26f * density + axis.measureText(s.name) + 16f * density
        }
        if (apLegend.isNotEmpty() && apChanged.any { it }) {
            trianglePath.reset()
            trianglePath.moveTo(cursor, 8f * density)
            trianglePath.lineTo(cursor + 10f * density, 8f * density)
            trianglePath.lineTo(cursor + 5f * density, 16f * density)
            trianglePath.close()
            canvas.drawPath(trianglePath, apTriangle)
            axis.textAlign = Paint.Align.LEFT
            canvas.drawText(apLegend, cursor + 14f * density, 12f * density + axis.textSize / 3f, axis)
        }
    }
}
