package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface RoutePointDao {
    @Insert
    suspend fun insert(point: RoutePointEntity)

    @Insert
    suspend fun insertAll(points: List<RoutePointEntity>)

    @Query("SELECT * FROM route_points WHERE routeId = :routeId ORDER BY sequence ASC")
    suspend fun getPointsForRoute(routeId: Long): List<RoutePointEntity>

    @Query("DELETE FROM route_points WHERE routeId = :routeId")
    suspend fun deleteForRoute(routeId: Long)
}
