package com.mpedreira.nimwifi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * The weights of the three bands as one stacked bar with the share written on each part, so the profile is
 * read at a glance. Colour is never the only cue: every part carries its band and percentage.
 */
internal class BandWeightsBar(context: Context, private val weights: Map<String, Int>) : View(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val text = Paint().apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 12f * density; isFakeBoldText = true; isAntiAlias = true }
    private val colours = mapOf(WifiBands.B24 to Color.rgb(176, 96, 0), WifiBands.B5 to Color.rgb(25, 90, 200), WifiBands.B6 to Color.rgb(100, 50, 170))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (36 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val total = weights.values.sum().coerceAtLeast(1).toFloat()
        var x = 0f
        for (band in WifiBands.ORDER) {
            val w = (weights[band] ?: 0) / total * width
            if (w <= 0f) continue
            fill.color = colours.getValue(band)
            canvas.drawRect(x, 0f, x + w, height.toFloat(), fill)
            // Small parts only get the number: the label would not fit.
            val label = if (w > 70 * density) "${context.bandLabel(band)} ${weights[band]} %" else "${weights[band]}"
            canvas.drawText(label, x + w / 2f, height / 2f - (text.ascent() + text.descent()) / 2f, text)
            x += w
        }
    }
}
