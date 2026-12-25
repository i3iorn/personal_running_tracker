package dev.schrammel.personal_running_tracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import dev.schrammel.personal_running_tracker.data.GpsEntity

/**
 * History list rows: route thumbnail + run name + summary line.
 * Thumbnails are rendered off-thread by the owner and delivered via [setThumbnail].
 */
class HistoryAdapter(
    private val context: Context,
) : BaseAdapter() {

    data class Row(val runId: Long, val title: String, val subtitle: String)

    private val rows = mutableListOf<Row>()
    private val thumbnails = mutableMapOf<Long, Bitmap>()

    fun setRows(newRows: List<Row>) {
        rows.clear()
        rows.addAll(newRows)
        notifyDataSetChanged()
    }

    /** Called from the main thread after the bitmap was rendered off-thread. */
    fun setThumbnail(runId: Long, bitmap: Bitmap) {
        thumbnails[runId] = bitmap
        notifyDataSetChanged()
    }

    fun hasThumbnail(runId: Long): Boolean = thumbnails.containsKey(runId)

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): Row = rows[position]
    override fun getItemId(position: Int): Long = rows[position].runId

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context)
            .inflate(R.layout.item_run, parent, false)
        val row = rows[position]
        view.findViewById<TextView>(R.id.rowTitle).text = row.title
        view.findViewById<TextView>(R.id.rowSubtitle).text = row.subtitle
        val image = view.findViewById<ImageView>(R.id.rowThumb)
        image.setImageBitmap(thumbnails[row.runId] ?: placeholder())
        return view
    }

    private fun placeholder(): Bitmap =
        Bitmap.createBitmap(52, 52, Bitmap.Config.ARGB_8888).also { bmp ->
            Canvas(bmp).drawColor(Color.argb(40, 128, 128, 128))
        }

    companion object {
        /** Renders a small route polyline thumbnail; call off the main thread. */
        fun renderThumbnail(points: List<GpsEntity>, sizePx: Int = 104): Bitmap {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.argb(30, 128, 128, 128))
            if (points.size < 2) return bmp
            val lats = points.map { it.latitude }
            val lngs = points.map { it.longitude }
            val minLat = lats.min(); val maxLat = lats.max()
            val minLng = lngs.min(); val maxLng = lngs.max()
            val meanLat = (minLat + maxLat) / 2.0
            val longitudeScale = kotlin.math.cos(meanLat * Math.PI / 180.0).coerceAtLeast(0.01)
            // Project to a local metre-like plane and use one scale for both axes.
            val projected = points.map { point ->
                val x = (point.longitude - minLng) * longitudeScale * 111_320.0
                val y = (point.latitude - minLat) * 110_574.0
                x to y
            }
            val minX = projected.minOf { it.first }
            val maxX = projected.maxOf { it.first }
            val minY = projected.minOf { it.second }
            val maxY = projected.maxOf { it.second }
            val spanX = (maxX - minX).coerceAtLeast(1e-6)
            val spanY = (maxY - minY).coerceAtLeast(1e-6)
            val pad = sizePx * 0.12
            val usable = sizePx - 2 * pad
            val scale = minOf(usable / spanX, usable / spanY)
            val offsetX = pad + (usable - spanX * scale) / 2
            val offsetY = pad + (usable - spanY * scale) / 2
            fun x(index: Int) = (offsetX + (projected[index].first - minX) * scale).toFloat()
            fun y(index: Int) = (offsetY + (maxY - projected[index].second) * scale).toFloat()
            val path = Path()
            path.moveTo(x(0), y(0))
            for (index in 1 until points.size) path.lineTo(x(index), y(index))
            val paint = Paint().apply {
                color = Color.parseColor("#2E7D32")
                style = Paint.Style.STROKE
                strokeWidth = sizePx / 24f
                isAntiAlias = true
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawPath(path, paint)
            return bmp
        }
    }
}
