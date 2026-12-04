package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Query

@Dao
interface RoutePointDao {
    @Query("SELECT * FROM route_points WHERE routeId = :routeId ORDER BY sequence ASC")
    suspend fun getPointsForRoute(routeId: Long): List<RoutePointEntity>
}
