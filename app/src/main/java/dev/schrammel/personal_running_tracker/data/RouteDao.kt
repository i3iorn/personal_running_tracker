package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface RouteDao {
    @Insert
    suspend fun insert(route: RouteEntity): Long

    @Update
    suspend fun update(route: RouteEntity)

    @Query("SELECT * FROM routes ORDER BY createdAt ASC")
    suspend fun getAll(): List<RouteEntity>

    @Query("SELECT * FROM routes WHERE id = :id")
    suspend fun getById(id: Long): RouteEntity?

    @Query("DELETE FROM routes WHERE id = :id")
    suspend fun delete(id: Long)
}
