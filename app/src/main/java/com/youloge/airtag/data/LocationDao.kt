package com.youloge.airtag.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LocationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(point: LocationPoint): Long

    @Query("SELECT * FROM location_points WHERE uploaded = 0 ORDER BY located ASC, id ASC LIMIT :limit")
    suspend fun pending(limit: Int): List<LocationPoint>

    @Query("UPDATE location_points SET uploaded = 1 WHERE id IN (:ids)")
    suspend fun markUploaded(ids: List<Long>)

    @Query("SELECT * FROM location_points ORDER BY located DESC, id DESC LIMIT 1")
    suspend fun latest(): LocationPoint?

    @Query("SELECT COUNT(*) FROM location_points WHERE uploaded = 0")
    fun pendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM location_points WHERE uploaded = 1")
    fun uploadedCount(): Flow<Int>

    /** 定期清理已上报的历史点位，避免本地库无限膨胀。 */
    @Query("DELETE FROM location_points WHERE uploaded = 1 AND located < :before")
    suspend fun deleteUploadedBefore(before: Long): Int
}
