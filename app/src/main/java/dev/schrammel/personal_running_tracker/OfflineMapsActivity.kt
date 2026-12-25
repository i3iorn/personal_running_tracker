package dev.schrammel.personal_running_tracker

import android.app.Application
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.OfflineRegionEntity
import dev.schrammel.personal_running_tracker.domain.offline.OfflineMapBounds
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.offline.OfflineMapManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos

/**
 * Lets the user select a rectangular area on the map and download its tiles for
 * offline use. Downloads run through MapLibre's OfflineManager; a local list of
 * regions is kept in Room so they can be inspected and deleted later.
 */
class OfflineMapsActivity : AppLockActivity() {

    companion object {
        private const val STYLE_URL = "https://demotiles.maplibre.org/style.json"
        private const val BOUNDS_SOURCE_ID = "offline-bounds-source"
        private const val BOUNDS_FILL_LAYER_ID = "offline-bounds-fill"
        private const val BOUNDS_OUTLINE_LAYER_ID = "offline-bounds-outline"
        private const val BOUNDS_COLOR = "#FF6F00"
        private const val DEFAULT_MIN_ZOOM = 10
        private const val DEFAULT_MAX_ZOOM = 15
        private const val MAX_RECOMMENDED_TILES = 25_000L
        private const val BYTES_PER_TILE_ESTIMATE = 40_000.0
        private const val STATE_SELECTION = "offline_selection"
        private const val STATE_MIN_ZOOM = "offline_min_zoom"
        private const val STATE_MAX_ZOOM = "offline_max_zoom"
    }

    private lateinit var mapView: MapView
    private lateinit var statusText: TextView
    private lateinit var selectionInfoText: TextView
    private lateinit var minZoomSeek: SeekBar
    private lateinit var maxZoomSeek: SeekBar
    private lateinit var minZoomValue: TextView
    private lateinit var maxZoomValue: TextView
    private lateinit var regionsList: ListView
    private lateinit var downloadButton: android.view.View
    private lateinit var offlineManager: OfflineMapManager

    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var firstCorner: LatLng? = null
    private var secondCorner: LatLng? = null
    private var downloadInProgress = false

    private lateinit var regionAdapter: ArrayAdapter<String>
    private val regions = mutableListOf<OfflineRegionEntity>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(applicationContext)
        setContentView(R.layout.activity_offline_maps)
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }

        offlineManager = OfflineMapManager(this)

        mapView = findViewById(R.id.offlineMapView)
        statusText = findViewById(R.id.offlineStatusText)
        selectionInfoText = findViewById(R.id.selectionInfoText)
        minZoomSeek = findViewById(R.id.minZoomSeek)
        maxZoomSeek = findViewById(R.id.maxZoomSeek)
        minZoomValue = findViewById(R.id.minZoomValue)
        maxZoomValue = findViewById(R.id.maxZoomValue)
        findViewById<TextView>(R.id.minZoomLabel).labelFor = minZoomSeek.id
        findViewById<TextView>(R.id.maxZoomLabel).labelFor = maxZoomSeek.id
        minZoomSeek.contentDescription = "Minimum zoom"
        maxZoomSeek.contentDescription = "Maximum zoom"
        val touchHeight = (48 * resources.displayMetrics.density).toInt()
        minZoomSeek.minimumHeight = touchHeight
        maxZoomSeek.minimumHeight = touchHeight
        regionsList = findViewById(R.id.offlineRegionsList)
        downloadButton = findViewById(R.id.downloadRegionButton)

        regionAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        regionsList.adapter = regionAdapter
        regionsList.setOnItemClickListener { _, _, position, _ ->
            regions.getOrNull(position)?.let { confirmDelete(it) }
        }

        val savedSelection = savedInstanceState?.getDoubleArray(STATE_SELECTION)
        if (savedSelection != null) {
            if (savedSelection.size >= 2) firstCorner = LatLng(savedSelection[0], savedSelection[1])
            if (savedSelection.size >= 4) secondCorner = LatLng(savedSelection[2], savedSelection[3])
        }
        val minZoom = savedInstanceState?.getInt(STATE_MIN_ZOOM, DEFAULT_MIN_ZOOM) ?: DEFAULT_MIN_ZOOM
        val maxZoom = savedInstanceState?.getInt(STATE_MAX_ZOOM, DEFAULT_MAX_ZOOM) ?: DEFAULT_MAX_ZOOM
        minZoomSeek.progress = minZoom
        maxZoomSeek.progress = maxZoom
        minZoomValue.text = minZoom.toString()
        maxZoomValue.text = maxZoom.toString()
        bindZoomControls()

        downloadButton.setOnClickListener { promptDownload() }
        findViewById<android.view.View>(R.id.clearSelectionButton).setOnClickListener {
            clearSelection()
        }

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.setStyle(STYLE_URL) { loadedStyle ->
                style = loadedStyle
                installLayers(loadedStyle)
                refreshSelection()
            }
            mapLibreMap.addOnMapClickListener { latLng ->
                handleMapTap(latLng)
                true
            }
        }
        updateSelectionInfo()
    }

    private fun bindZoomControls() {
        minZoomSeek.setOnSeekBarChangeListener(object : SimpleSeekBarListener() {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                minZoomValue.text = progress.toString()
                if (progress > maxZoomSeek.progress) {
                    maxZoomSeek.progress = progress
                }
                updateSelectionInfo()
            }
        })
        maxZoomSeek.setOnSeekBarChangeListener(object : SimpleSeekBarListener() {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                maxZoomValue.text = progress.toString()
                if (progress < minZoomSeek.progress) {
                    minZoomSeek.progress = progress
                }
                updateSelectionInfo()
            }
        })
    }

    private fun handleMapTap(latLng: LatLng) {
        when {
            firstCorner == null -> {
                firstCorner = latLng
                statusText.text = "First corner set. Tap the opposite corner."
            }
            secondCorner == null -> {
                secondCorner = latLng
                statusText.text = "Area selected. Choose zoom levels and download."
            }
            else -> {
                firstCorner = latLng
                secondCorner = null
                statusText.text = "First corner set. Tap the opposite corner."
            }
        }
        refreshSelection()
        updateSelectionInfo()
    }

    private fun currentBounds(): OfflineMapBounds? {
        val a = firstCorner ?: return null
        val b = secondCorner ?: return null
        return OfflineMapBounds.fromCorners(a.latitude, a.longitude, b.latitude, b.longitude)
    }

    private fun clearSelection() {
        firstCorner = null
        secondCorner = null
        statusText.text = "Tap two corners on the map to choose an area."
        refreshSelection()
        updateSelectionInfo()
    }

    private fun installLayers(style: Style) {
        if (style.getSource(BOUNDS_SOURCE_ID) == null) {
            style.addSource(
                GeoJsonSource(BOUNDS_SOURCE_ID, FeatureCollection.fromFeatures(emptyList()))
            )
            style.addLayer(
                FillLayer(BOUNDS_FILL_LAYER_ID, BOUNDS_SOURCE_ID).withProperties(
                    fillColor(BOUNDS_COLOR),
                    fillOpacity(0.2f),
                )
            )
            style.addLayer(
                LineLayer(BOUNDS_OUTLINE_LAYER_ID, BOUNDS_SOURCE_ID).withProperties(
                    lineColor(BOUNDS_COLOR),
                    lineWidth(2f),
                )
            )
        }
    }

    private fun refreshSelection() {
        val source = style?.getSourceAs<GeoJsonSource>(BOUNDS_SOURCE_ID) ?: return
        val bounds = currentBounds()
        if (bounds == null) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        val ring = listOf(
            Point.fromLngLat(bounds.minLongitude, bounds.minLatitude),
            Point.fromLngLat(bounds.maxLongitude, bounds.minLatitude),
            Point.fromLngLat(bounds.maxLongitude, bounds.maxLatitude),
            Point.fromLngLat(bounds.minLongitude, bounds.maxLatitude),
            Point.fromLngLat(bounds.minLongitude, bounds.minLatitude),
        )
        source.setGeoJson(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))))
    }

    private fun updateSelectionInfo() {
        val bounds = currentBounds()
        val validBounds = bounds?.takeIf { it.isValid }
        downloadButton.isEnabled = validBounds != null && !downloadInProgress
        if (validBounds == null) {
            selectionInfoText.text = if (bounds == null) "No area selected." else "Choose two distinct corners."
            return
        }
        val minZoom = minZoomSeek.progress
        val maxZoom = maxZoomSeek.progress
        val tiles = validBounds.estimatedTileCount(minZoom, maxZoom)
        val widthKm = (validBounds.maxLongitude - validBounds.minLongitude) *
            111.32 * cos(Math.toRadians(validBounds.centerLatitude))
        val heightKm = (validBounds.maxLatitude - validBounds.minLatitude) * 110.574
        val estimatedMb = tiles * BYTES_PER_TILE_ESTIMATE / (1024.0 * 1024.0)
        val warning = if (tiles > MAX_RECOMMENDED_TILES) " · large download" else ""
        selectionInfoText.text = Units.formatLocale(
            "%.1f × %.1f km · ~%,d tiles (≈%.0f MB)%s",
            widthKm,
            heightKm,
            tiles,
            estimatedMb,
            warning,
        )
    }

    private fun promptDownload() {
        val bounds = currentBounds()?.takeIf { it.isValid } ?: run {
            Toast.makeText(this, "Choose two distinct corners first", Toast.LENGTH_SHORT).show()
            updateSelectionInfo()
            return
        }
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val defaultName = "Region $timestamp"
        val input = EditText(this).apply {
            setText(defaultName)
            setSelectAllOnFocus(true)
            hint = "Region name"
        }
        AlertDialog.Builder(this)
            .setTitle("Download offline maps")
            .setMessage("Tiles are stored only on this device.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                val name = input.text.toString().trim().ifBlank { defaultName }
                startDownload(name, bounds)
            }
            .show()
    }

    private fun startDownload(name: String, bounds: OfflineMapBounds) {
        if (downloadInProgress) return
        if (!bounds.isValid) {
            Toast.makeText(this, "Choose two distinct corners first", Toast.LENGTH_SHORT).show()
            updateSelectionInfo()
            return
        }
        val minZoom = minZoomSeek.progress
        val maxZoom = maxZoomSeek.progress
        downloadInProgress = true
        downloadButton.isEnabled = false
        statusText.text = "Starting download for $name…"
        lifecycleScope.launch {
            val result = offlineManager.createRegion(name, bounds, STYLE_URL, minZoom, maxZoom)
            result.onSuccess { region ->
                try {
                    val entity = OfflineRegionEntity(
                        regionId = region.id,
                        name = name,
                        styleUrl = STYLE_URL,
                        minLatitude = bounds.minLatitude,
                        minLongitude = bounds.minLongitude,
                        maxLatitude = bounds.maxLatitude,
                        maxLongitude = bounds.maxLongitude,
                        minZoom = minZoom.toDouble(),
                        maxZoom = maxZoom.toDouble(),
                        createdAt = System.currentTimeMillis(),
                    )
                    val db = AppDatabase.getInstance(applicationContext as Application)
                    withContext(Dispatchers.IO) { db.offlineRegionDao().upsert(entity) }
                    observeRegion(region)
                    statusText.text = "Downloading $name…"
                    refreshRegions()
                } catch (e: Exception) {
                    downloadInProgress = false
                    statusText.text = "Could not start download: ${e.message}"
                    updateSelectionInfo()
                }
            }.onFailure { error ->
                downloadInProgress = false
                statusText.text = "Could not start download: ${error.message}"
                updateSelectionInfo()
            }
        }
    }

    private fun observeRegion(region: OfflineRegion) {
        offlineManager.observe(
            region,
            onStatus = { status ->
                if (status.isComplete) {
                    downloadInProgress = false
                    runOnUiThread { updateSelectionInfo() }
                }
                persistStatus(region.id, status, null)
            },
            onError = { error: OfflineRegionError ->
                downloadInProgress = false
                runOnUiThread { updateSelectionInfo() }
                persistStatus(region.id, null, "${error.reason}: ${error.message}")
            },
            onTileLimitExceeded = { limit ->
                downloadInProgress = false
                runOnUiThread {
                    statusText.text = "Map tile limit exceeded ($limit tiles)"
                    updateSelectionInfo()
                }
            },
        )
    }

    private fun persistStatus(regionId: Long, status: OfflineRegionStatus?, error: String?) {
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as Application)
            val existing = withContext(Dispatchers.IO) {
                db.offlineRegionDao().getByRegionId(regionId)
            } ?: return@launch
            val updated = if (status != null) {
                existing.copy(
                    completedResourceCount = status.completedResourceCount,
                    requiredResourceCount = status.requiredResourceCount,
                    completedResourceSizeBytes = status.completedResourceSize,
                    isComplete = status.isComplete,
                    lastError = error,
                )
            } else {
                existing.copy(lastError = error)
            }
            withContext(Dispatchers.IO) { db.offlineRegionDao().upsert(updated) }
            if (status?.isComplete == true) {
                statusText.text = "Download complete: ${updated.name}"
                refreshRegions()
            } else if (error != null) {
                statusText.text = "Download error: $error"
                refreshRegions()
            } else if (status != null) {
                updateRegionRow(updated)
            }
        }
    }

    private fun updateRegionRow(updated: OfflineRegionEntity) {
        val index = regions.indexOfFirst { it.regionId == updated.regionId }
        if (index < 0) {
            refreshRegions()
            return
        }
        regions[index] = updated
        regionAdapter.clear()
        regionAdapter.addAll(regions.map(::formatRegion))
        regionAdapter.notifyDataSetChanged()
    }

    private fun refreshRegions() {
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as Application)
            val stored = withContext(Dispatchers.IO) { db.offlineRegionDao().getAll() }
            val live = mutableListOf<OfflineRegionEntity>()
            val stale = mutableListOf<Long>()
            for (entity in stored) {
                if (entity.isComplete) {
                    live.add(entity)
                    continue
                }
                val regionResult = offlineManager.getRegion(entity.regionId)
                if (regionResult.isFailure) {
                    live.add(entity)
                    continue
                }
                val region = regionResult.getOrNull()
                val status = if (region != null) offlineManager.getStatus(entity.regionId).getOrNull() else null
                when {
                    status != null -> {
                        val updated = entity.copy(
                            completedResourceCount = status.completedResourceCount,
                            requiredResourceCount = status.requiredResourceCount,
                            completedResourceSizeBytes = status.completedResourceSize,
                            isComplete = status.isComplete,
                        )
                        live.add(updated)
                        if (!updated.isComplete) region?.let { observeRegion(it) }
                    }
                    region == null -> stale.add(entity.regionId)
                    else -> live.add(entity)
                }
            }
            if (stale.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    stale.forEach { db.offlineRegionDao().deleteByRegionId(it) }
                }
            }
            if (live.isNotEmpty()) {
                withContext(Dispatchers.IO) { db.offlineRegionDao().upsertAll(live) }
            }
            regions.clear()
            regions.addAll(live)
            regionAdapter.clear()
            regionAdapter.addAll(live.map { formatRegion(it) })
            regionAdapter.notifyDataSetChanged()
            downloadInProgress = live.any { !it.isComplete && it.lastError == null }
            updateSelectionInfo()
        }
    }

    private fun formatRegion(entity: OfflineRegionEntity): String {
        val state = when {
            entity.lastError != null -> "Error: ${entity.lastError}"
            entity.isComplete -> "Downloaded"
            entity.requiredResourceCount > 0 ->
                "Downloading ${entity.completedResourceCount * 100 / entity.requiredResourceCount}%"
            else -> "Preparing…"
        }
        val sizeMb = entity.completedResourceSizeBytes / (1024.0 * 1024.0)
        return Units.formatLocale(
            "%s\n%s · %.1f MB · zoom %.0f–%.0f",
            entity.name,
            state,
            sizeMb,
            entity.minZoom,
            entity.maxZoom,
        )
    }

    private fun confirmDelete(entity: OfflineRegionEntity) {
        AlertDialog.Builder(this)
            .setTitle("Delete offline region")
            .setMessage("Delete \"${entity.name}\" and its downloaded tiles?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> deleteRegion(entity) }
            .show()
    }

    private fun deleteRegion(entity: OfflineRegionEntity) {
        lifecycleScope.launch {
            val result = offlineManager.deleteRegion(entity.regionId)
            result.onSuccess {
                val db = AppDatabase.getInstance(applicationContext as Application)
                withContext(Dispatchers.IO) {
                    db.offlineRegionDao().deleteByRegionId(entity.regionId)
                }
                statusText.text = "Deleted ${entity.name}"
                refreshRegions()
            }.onFailure { error ->
                statusText.text = "Could not delete region: ${error.message}"
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        refreshRegions()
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
        val selection = buildList {
            firstCorner?.let { add(it.latitude); add(it.longitude) }
            secondCorner?.let { add(it.latitude); add(it.longitude) }
        }.toDoubleArray()
        outState.putDoubleArray(STATE_SELECTION, selection)
        outState.putInt(STATE_MIN_ZOOM, minZoomSeek.progress)
        outState.putInt(STATE_MAX_ZOOM, maxZoomSeek.progress)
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

    private open class SimpleSeekBarListener : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = Unit
        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }
}
