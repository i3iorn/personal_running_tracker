package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface SafetyContactDao {
    @Insert
    suspend fun insert(contact: SafetyContactEntity): Long

    @Update
    suspend fun update(contact: SafetyContactEntity)

    @Query("SELECT * FROM safety_contacts ORDER BY name ASC")
    suspend fun getAll(): List<SafetyContactEntity>

    @Query("SELECT * FROM safety_contacts WHERE id = :id")
    suspend fun getById(id: Long): SafetyContactEntity?

    @Query("DELETE FROM safety_contacts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM safety_contacts")
    suspend fun clear()
}
