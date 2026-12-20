package dev.schrammel.personal_running_tracker

import android.app.Application
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.domain.heatmap.HeatmapCell
import dev.schrammel.personal_running_tracker.domain.heatmap.HeatmapGridBuilder
import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.util.Locale

/**
 * Personal heatmap: every stored GPS fix is aggregated into a metric grid and
 * drawn as circles whose size/opacity scale with visit density.
 */
class HeatmapActivity : AppCompatActivity() {

    private companion object {
        const val STYLE_URL = "https://demotiles.maplibre.org/style.json"
        const val SOURCE_ID = "heatmap-source"
        const val LAYER_ID = "heatmap-layer"
        const val HEATMAP_COLOR = "#FF6F00"
    }

    private lateinit var mapView: MapView
    private lateinit var statusText: TextView
    private var map: MapLibreMap? = null
    private var style: Style? = null

    private var pendingCells: List<HeatmapCell> = emptyList()
    private var pendingBounds: LatLngBounds? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(applicationContext)
        setContentView(R.layout.activity_heatmap)
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }

        mapView = findViewById(R.id.heatmapMapView)
        statusText = findViewById(R.id.heatmapStatus)

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.setStyle(STYLE_URL) { loadedStyle ->
                style = loadedStyle
                installLayers(loadedStyle)
                applyCells()
                fitCamera()
            }
        }
        loadHeatmap()
    }

    private fun loadHeatmap() {
        lifecycleScope.launch {
            statusText.text = "Loading GPS history…"
            val db = AppDatabase.getInstance(applicationContext as Application)
            val prefs = TrackingPreferences(this@HeatmapActivity)
            val grid = withContext(Dispatchers.IO) {
                val points = db.gpsDao().getAllGps().map {
                    RoutePoint(it.latitude, it.longitude)
                }
                HeatmapGridBuilder.build(points, prefs.heatmapCellSizeMeters.toDouble())
            }
            pendingCells = grid.cells
            pendingBounds = boundsOf(grid.cells)
            statusText.text = if (grid.isEmpty) {
                "No GPS data yet. Record an outdoor run to start building your heatmap."
            } else {
                String.format(
                    Locale.US,
                    "%d GPS points · %d cells · %.0f m cells · brighter = more visits",
                    grid.pointCount,
                    grid.cells.size,
                    grid.cellSizeMeters,
                )
            }
            applyCells()
            fitCamera()
        }
    }

    private fun installLayers(style: Style) {
        if (style.getSource(SOURCE_ID) != null) return
        style.addSource(GeoJsonSource(SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
        val radius = interpolate(
            exponential(1.5),
            get("intensity"),
            stop(0f, 4f),
            stop(1f, 20f),
        )
        val opacity = interpolate(
            linear(),
            get("intensity"),
            stop(0f, 0.25f),
            stop(1f, 0.85f),
        )
        style.addLayer(
            CircleLayer(LAYER_ID, SOURCE_ID).withProperties(
                circleColor(HEATMAP_COLOR),
                circleRadius(radius),
                circleOpacity(opacity),
            )
        )
    }

    private fun applyCells() {
        val source = style?.getSourceAs<GeoJsonSource>(SOURCE_ID) ?: return
        val features = pendingCells.map { cell ->
            Feature.fromGeometry(Point.fromLngLat(cell.longitude, cell.latitude)).apply {
                addNumberProperty("intensity", cell.intensity.toDouble())
                addNumberProperty("count", cell.count.toDouble())
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun boundsOf(cells: List<HeatmapCell>): LatLngBounds? {
        if (cells.isEmpty()) return null
        return LatLngBounds.from(
            cells.maxOf { it.latitude },
            cells.maxOf { it.longitude },
            cells.minOf { it.latitude },
            cells.minOf { it.longitude },
        )
    }

    private fun fitCamera() {
        val mapLibreMap = map ?: return
        if (pendingCells.isEmpty()) return
        if (pendingCells.size == 1) {
            val cell = pendingCells.first()
            mapLibreMap.moveCamera(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(cell.latitude, cell.longitude),
                    14.0,
                )
            )
            return
        }
        pendingBounds?.let { bounds ->
            mapLibreMap.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 100))
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        mapView.onDestroy()
        super.onDestroy()
    }
}
