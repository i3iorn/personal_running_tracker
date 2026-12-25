package dev.schrammel.personal_running_tracker.offline

import android.content.Context
import dev.schrammel.personal_running_tracker.domain.offline.OfflineMapBounds
import kotlinx.coroutines.suspendCancellableCoroutine
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.coroutines.resume

/**
 * Thin coroutine wrapper around MapLibre's OfflineManager. The SDK only exposes
 * callback APIs, so each operation is bridged to a suspend function. All tiles
 * and metadata stay on-device.
 */
class OfflineMapManager(context: Context) {

    private companion object {
        /** MapLibre's default limit is small; allow a city-sized region. */
        const val MAX_OFFLINE_TILES = 50_000L
    }

    private val appContext = context.applicationContext
    private val manager = OfflineManager.getInstance(appContext)
    private val pixelRatio: Float = appContext.resources.displayMetrics.density

    init {
        manager.setOfflineMapboxTileCountLimit(MAX_OFFLINE_TILES)
    }

    suspend fun listRegions(): Result<List<OfflineRegion>> =
        suspendCancellableCoroutine { continuation ->
            manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) {
                    if (continuation.isActive) {
                        continuation.resume(Result.success(offlineRegions?.toList() ?: emptyList()))
                    }
                }

                override fun onError(error: String) {
                    if (continuation.isActive) {
                        continuation.resume(Result.failure(IllegalStateException(error)))
                    }
                }
            })
        }

    /**
     * Starts downloading the tiles for [bounds]. The returned region can be used
     * to observe progress or delete the download later.
     */
    suspend fun createRegion(
        name: String,
        bounds: OfflineMapBounds,
        styleUrl: String,
        minZoom: Int,
        maxZoom: Int,
    ): Result<OfflineRegion> {
        if (!bounds.isValid) {
            return Result.failure(IllegalArgumentException("Invalid offline map bounds"))
        }
        val definition = OfflineTilePyramidRegionDefinition(
            styleUrl,
            LatLngBounds.from(
                bounds.maxLatitude,
                bounds.maxLongitude,
                bounds.minLatitude,
                bounds.minLongitude,
            ),
            minZoom.toDouble().coerceAtMost(maxZoom.toDouble()),
            maxZoom.toDouble().coerceAtLeast(minZoom.toDouble()),
            pixelRatio,
        )
        val metadata = name.toByteArray(Charsets.UTF_8)
        return suspendCancellableCoroutine { continuation ->
            manager.createOfflineRegion(
                definition,
                metadata,
                object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(offlineRegion: OfflineRegion) {
                        if (continuation.isActive) {
                            continuation.resume(Result.success(offlineRegion))
                        }
                    }

                    override fun onError(error: String) {
                        if (continuation.isActive) {
                            continuation.resume(Result.failure(IllegalStateException(error)))
                        }
                    }
                },
            )
        }
    }

    /** Returns the region object so observers can be reattached after activity recreation. */
    suspend fun getRegion(regionId: Long): Result<OfflineRegion?> =
        suspendCancellableCoroutine { continuation ->
            manager.getOfflineRegion(regionId, object : OfflineManager.GetOfflineRegionCallback {
                override fun onRegion(offlineRegion: OfflineRegion) {
                    if (continuation.isActive) continuation.resume(Result.success(offlineRegion))
                }

                override fun onRegionNotFound() {
                    if (continuation.isActive) continuation.resume(Result.success(null))
                }

                override fun onError(error: String) {
                    if (continuation.isActive) {
                        continuation.resume(Result.failure(IllegalStateException(error)))
                    }
                }
            })
        }

    /** Returns null when the region no longer exists on disk. */
    suspend fun getStatus(regionId: Long): Result<OfflineRegionStatus?> =
        suspendCancellableCoroutine { continuation ->
            manager.getOfflineRegion(regionId, object : OfflineManager.GetOfflineRegionCallback {
                override fun onRegion(offlineRegion: OfflineRegion) {
                    offlineRegion.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) {
                            if (continuation.isActive) {
                                if (status == null) {
                                    continuation.resume(
                                        Result.failure(IllegalStateException("No offline region status"))
                                    )
                                } else {
                                    continuation.resume(Result.success(status))
                                }
                            }
                        }

                        override fun onError(error: String?) {
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(IllegalStateException(error)))
                            }
                        }
                    })
                }

                override fun onRegionNotFound() {
                    if (continuation.isActive) {
                        continuation.resume(Result.success(null))
                    }
                }

                override fun onError(error: String) {
                    if (continuation.isActive) {
                        continuation.resume(Result.failure(IllegalStateException(error)))
                    }
                }
            })
        }

    suspend fun deleteRegion(regionId: Long): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            manager.getOfflineRegion(regionId, object : OfflineManager.GetOfflineRegionCallback {
                override fun onRegion(offlineRegion: OfflineRegion) {
                    offlineRegion.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() {
                            if (continuation.isActive) {
                                continuation.resume(Result.success(Unit))
                            }
                        }

                        override fun onError(error: String) {
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(IllegalStateException(error)))
                            }
                        }
                    })
                }

                override fun onRegionNotFound() {
                    if (continuation.isActive) {
                        continuation.resume(Result.success(Unit))
                    }
                }

                override fun onError(error: String) {
                    if (continuation.isActive) {
                        continuation.resume(Result.failure(IllegalStateException(error)))
                    }
                }
            })
        }

    /** Observes an in-flight download for the lifetime of the observer. */
    fun observe(
        region: OfflineRegion,
        onStatus: (OfflineRegionStatus) -> Unit,
        onError: (OfflineRegionError) -> Unit,
        onTileLimitExceeded: (Long) -> Unit,
    ) {
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) = onStatus(status)

            override fun onError(error: OfflineRegionError) = onError(error)

            override fun mapboxTileCountLimitExceeded(limit: Long) = onTileLimitExceeded(limit)
        })
    }
}
