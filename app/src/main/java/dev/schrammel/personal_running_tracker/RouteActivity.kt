package dev.schrammel.personal_running_tracker

import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.RouteEntity
import dev.schrammel.personal_running_tracker.data.RoutePointEntity
import dev.schrammel.personal_running_tracker.domain.route.RouteFingerprint
import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Draws and manages saved routes with MapLibre. Tapping the map appends a point;
 * Save persists the polyline, and Follow selects it for off-route monitoring
 * during the next run. Everything stays on-device.
 */
class RouteActivity : AppLockActivity() {

    companion object {
        const val EXTRA_ROUTE_ID = "route_id"
        private const val STYLE_URL = "https://demotiles.maplibre.org/style.json"
        private const val LINE_SOURCE_ID = "draft-route-source"
        private const val LINE_LAYER_ID = "draft-route-layer"
        private const val POINT_SOURCE_ID = "draft-points-source"
        private const val POINT_LAYER_ID = "draft-points-layer"
        private const val ROUTE_COLOR = "#FF5252"
        private const val STATE_DRAFT_LATITUDES = "draft_latitudes"
        private const val STATE_DRAFT_LONGITUDES = "draft_longitudes"
        private const val STATE_LOADED_ROUTE_ID = "loaded_route_id"
        private const val STATE_DRAFT_DIRTY = "draft_dirty"
        private const val STATE_ROUTE_NAME = "route_name"
    }

    private lateinit var mapView: MapView
    private lateinit var routeNameInput: EditText
    private lateinit var routeInfo: TextView
    private lateinit var routeTitle: TextView

    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var draftPoints: MutableList<LatLng> = mutableListOf()
    private var loadedRouteId: Long = 0L
    private var draftDirty = false
    private val prefs by lazy { TrackingPreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        setContentView(R.layout.activity_route_drawing)
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }

        mapView = findViewById(R.id.mapView)
        routeNameInput = findViewById(R.id.routeNameInput)
        routeInfo = findViewById(R.id.routeInfo)
        routeTitle = findViewById(R.id.routeTitle)

        findViewById<android.view.View>(R.id.savedRoutesButton).setOnClickListener { showSavedRoutes() }
        findViewById<android.view.View>(R.id.undoButton).setOnClickListener { undoPoint() }
        findViewById<android.view.View>(R.id.clearRouteButton).setOnClickListener { clearDraft() }
        findViewById<android.view.View>(R.id.saveRouteButton).setOnClickListener { saveRoute() }
        findViewById<android.view.View>(R.id.followRouteButton).setOnClickListener { followRoute() }
        findViewById<android.view.View>(R.id.cancelRouteButton).setOnClickListener { finish() }

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.setStyle(STYLE_URL) { loadedStyle ->
                style = loadedStyle
                installLayers(loadedStyle)
                refreshMap()
                fitToDraft()
            }
            mapLibreMap.addOnMapClickListener { latLng ->
                draftPoints.add(latLng)
                draftDirty = true
                refreshMap()
                updateInfo()
                true
            }
        }
        val state = savedInstanceState
        val savedLatitudes = state?.getDoubleArray(STATE_DRAFT_LATITUDES)
        if (state != null && savedLatitudes != null) {
            val savedLongitudes = state.getDoubleArray(STATE_DRAFT_LONGITUDES) ?: doubleArrayOf()
            draftPoints = savedLatitudes.indices.mapNotNull { index ->
                val longitude = savedLongitudes.getOrNull(index) ?: return@mapNotNull null
                LatLng(savedLatitudes[index], longitude)
            }.toMutableList()
            loadedRouteId = state.getLong(STATE_LOADED_ROUTE_ID)
            draftDirty = state.getBoolean(STATE_DRAFT_DIRTY)
            routeNameInput.setText(state.getString(STATE_ROUTE_NAME).orEmpty())
            routeTitle.text = if (loadedRouteId > 0L) "Route: ${routeNameInput.text}" else "Draw Route"
        } else {
            drawInitialRoute()
        }
        updateInfo()
    }

    private fun drawInitialRoute() {
        val requestedId = intent.getLongExtra(EXTRA_ROUTE_ID, prefs.activeRouteId)
        if (requestedId > 0L) loadRoute(requestedId)
    }

    private fun installLayers(style: Style) {
        if (style.getSource(LINE_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(LINE_SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
            style.addLayer(
                LineLayer(LINE_LAYER_ID, LINE_SOURCE_ID).withProperties(
                    lineColor(ROUTE_COLOR),
                    lineWidth(4f),
                )
            )
        }
        if (style.getSource(POINT_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(POINT_SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
            style.addLayer(
                CircleLayer(POINT_LAYER_ID, POINT_SOURCE_ID).withProperties(
                    circleColor(ROUTE_COLOR),
                    circleRadius(5f),
                )
            )
        }
    }

    private fun refreshMap() {
        val loadedStyle = style ?: return
        val lineSource = loadedStyle.getSourceAs<GeoJsonSource>(LINE_SOURCE_ID) ?: return
        val pointSource = loadedStyle.getSourceAs<GeoJsonSource>(POINT_SOURCE_ID) ?: return

        val lineGeoJson = if (draftPoints.size >= 2) {
            Feature.fromGeometry(
                LineString.fromLngLats(draftPoints.map { Point.fromLngLat(it.longitude, it.latitude) })
            )
        } else {
            FeatureCollection.fromFeatures(emptyList())
        }
        when (lineGeoJson) {
            is Feature -> lineSource.setGeoJson(lineGeoJson)
            is FeatureCollection -> lineSource.setGeoJson(lineGeoJson)
        }

        val pointFeatures = draftPoints.map { latLng ->
            Feature.fromGeometry(Point.fromLngLat(latLng.longitude, latLng.latitude))
        }
        pointSource.setGeoJson(FeatureCollection.fromFeatures(pointFeatures))
    }

    private fun updateInfo() {
        val distance = RouteFingerprint.from(
            draftPoints.map { RoutePoint(it.latitude, it.longitude) }
        )?.totalDistanceMeters ?: 0.0
        routeInfo.text = when {
            draftPoints.isEmpty() -> "Tap the map to add points, then save the route."
            draftPoints.size == 1 -> "1 point added — add at least one more."
            else -> Units.formatLocale(
                "%d points • %.2f %s",
                draftPoints.size,
                Units.distance(distance, prefs.distanceUnit.name),
                Units.distanceLabel(prefs.distanceUnit.name),
            )
        }
    }

    private fun undoPoint() {
        if (draftPoints.isEmpty()) return
        draftPoints.removeAt(draftPoints.lastIndex)
        draftDirty = true
        refreshMap()
        updateInfo()
    }

    private fun clearDraft() {
        draftPoints.clear()
        loadedRouteId = 0L
        draftDirty = false
        routeNameInput.setText("")
        routeTitle.text = "Draw Route"
        refreshMap()
        updateInfo()
    }

    private fun saveRoute() {
        val name = routeNameInput.text.toString().trim().ifBlank {
            "Route " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        }
        if (draftPoints.size < 2) {
            Toast.makeText(this, "Add at least two points before saving", Toast.LENGTH_SHORT).show()
            return
        }
        val points = draftPoints.toList()
        val routeIdToUpdate = loadedRouteId
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as android.app.Application)
            val savedId = withContext(Dispatchers.IO) {
                db.withTransaction {
                    val routeId = if (routeIdToUpdate > 0L && db.routeDao().getById(routeIdToUpdate) != null) {
                        db.routeDao().update(
                            db.routeDao().getById(routeIdToUpdate)!!.copy(name = name)
                        )
                        routeIdToUpdate
                    } else {
                        db.routeDao().insert(RouteEntity(name = name, createdAt = System.currentTimeMillis()))
                    }
                    db.routePointDao().deleteForRoute(routeId)
                    db.routePointDao().insertAll(
                        points.mapIndexed { index, point ->
                            RoutePointEntity(
                                routeId = routeId,
                                sequence = index,
                                latitude = point.latitude,
                                longitude = point.longitude,
                            )
                        }
                    )
                    routeId
                }
            }
            loadedRouteId = savedId
            draftDirty = false
            routeNameInput.setText(name)
            routeTitle.text = "Route: $name"
            updateInfo()
            Toast.makeText(this@RouteActivity, "Route saved", Toast.LENGTH_SHORT).show()
        }
    }

    private fun followRoute() {
        if (loadedRouteId <= 0L || draftDirty) {
            Toast.makeText(this, "Save the route before following it", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.activeRouteId = loadedRouteId
        Toast.makeText(this, "Off-route alert enabled for this route", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun showSavedRoutes() {
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as android.app.Application)
            val routes = withContext(Dispatchers.IO) { db.routeDao().getAll() }
            if (routes.isEmpty()) {
                Toast.makeText(this@RouteActivity, "No saved routes yet", Toast.LENGTH_SHORT).show()
                return@launch
            }
            AlertDialog.Builder(this@RouteActivity)
                .setTitle("Saved routes")
                .setItems(routes.map { it.name }.toTypedArray()) { _, which ->
                    loadRoute(routes[which].id)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun loadRoute(routeId: Long) {
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as android.app.Application)
            val route = withContext(Dispatchers.IO) { db.routeDao().getById(routeId) }
            if (route == null) {
                Toast.makeText(this@RouteActivity, "Route not found", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val routePoints = withContext(Dispatchers.IO) { db.routePointDao().getPointsForRoute(routeId) }
            loadedRouteId = route.id
            draftDirty = false
            routeNameInput.setText(route.name)
            routeTitle.text = "Route: ${route.name}"
            draftPoints = routePoints.map { LatLng(it.latitude, it.longitude) }.toMutableList()
            refreshMap()
            updateInfo()
            fitToDraft()
        }
    }

    private fun fitToDraft() {
        if (draftPoints.size < 2) return
        val bounds = LatLngBounds.from(
            draftPoints.maxOf { it.latitude },
            draftPoints.maxOf { it.longitude },
            draftPoints.minOf { it.latitude },
            draftPoints.minOf { it.longitude },
        )
        map?.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 120))
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { mapView.onPause(); super.onPause() }
    override fun onStop() { mapView.onStop(); super.onStop() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putDoubleArray(STATE_DRAFT_LATITUDES, draftPoints.map { it.latitude }.toDoubleArray())
        outState.putDoubleArray(STATE_DRAFT_LONGITUDES, draftPoints.map { it.longitude }.toDoubleArray())
        outState.putLong(STATE_LOADED_ROUTE_ID, loadedRouteId)
        outState.putBoolean(STATE_DRAFT_DIRTY, draftDirty)
        outState.putString(STATE_ROUTE_NAME, routeNameInput.text.toString())
        mapView.onSaveInstanceState(outState)
    }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { mapView.onDestroy(); super.onDestroy() }
}
