package dev.schrammel.personal_running_tracker.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Minimal bar chart for rolling distance; pure Canvas, no chart library. */
class BarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var values: List<Float> = emptyList()
    private var chartBitmap: Bitmap? = null
    private val barPaint = Paint().apply { color = Color.parseColor("#2E7D32") }
    private val axisPaint = Paint().apply {
        color = Color.GRAY; strokeWidth = 2f
    }

    fun setValues(newValues: List<Float>) {
        values = newValues.toList()
        rebuildBitmap(width, height)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildBitmap(w, h)
    }

    private fun rebuildBitmap(chartWidth: Int, chartHeight: Int) {
        chartBitmap?.recycle()
        chartBitmap = null
        if (values.isEmpty() || chartWidth <= 0 || chartHeight <= 0) return

        val bitmap = Bitmap.createBitmap(chartWidth, chartHeight, Bitmap.Config.ARGB_8888)
        val chartCanvas = Canvas(bitmap)
        chartCanvas.drawLine(0f, chartHeight - 4f, chartWidth.toFloat(), chartHeight - 4f, axisPaint)
        val maxV = values.max().coerceAtLeast(1f)
        val barWidth = chartWidth.toFloat() / values.size
        values.forEachIndexed { index, value ->
            val barHeight = (chartHeight - 8f) * (value / maxV)
            val left = index * barWidth + barWidth * 0.15f
            val right = (index + 1) * barWidth - barWidth * 0.15f
            chartCanvas.drawRect(left, chartHeight - 4f - barHeight, right, chartHeight - 4f, barPaint)
        }
        chartBitmap = bitmap
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        chartBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }
    }
}
