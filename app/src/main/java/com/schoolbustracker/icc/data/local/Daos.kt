package com.schoolbustracker.icc.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface CacheDao {
    @Upsert suspend fun saveAssignment(e: CachedAssignmentEntity)
    @Query("SELECT * FROM cached_assignment WHERE ownerUid = :uid") fun observeAssignment(uid: String): Flow<CachedAssignmentEntity?>
    @Query("SELECT * FROM cached_assignment WHERE ownerUid = :uid") suspend fun getAssignment(uid: String): CachedAssignmentEntity?

    @Query("DELETE FROM cached_notification WHERE ownerUid = :uid") suspend fun clearNotifications(uid: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertNotifications(items: List<CachedNotificationEntity>)
    @Transaction
    suspend fun replaceNotifications(uid: String, items: List<CachedNotificationEntity>) { clearNotifications(uid); insertNotifications(items) }
    @Query("SELECT * FROM cached_notification WHERE ownerUid = :uid ORDER BY createdAt DESC") suspend fun getNotifications(uid: String): List<CachedNotificationEntity>

    @Query("DELETE FROM cached_trip WHERE ownerUid = :uid") suspend fun clearTrips(uid: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTrips(items: List<CachedTripEntity>)
    @Transaction
    suspend fun replaceTrips(uid: String, items: List<CachedTripEntity>) { clearTrips(uid); insertTrips(items) }
    @Query("SELECT * FROM cached_trip WHERE ownerUid = :uid ORDER BY startTime DESC") suspend fun getTrips(uid: String): List<CachedTripEntity>

    @Query("DELETE FROM cached_assignment") suspend fun clearAssignments()
    @Query("DELETE FROM cached_notification") suspend fun clearAllNotifications()
    @Query("DELETE FROM cached_trip") suspend fun clearAllTrips()
}

@Dao
interface TripPointDao {
    @Insert suspend fun insert(p: TripPointEntity)
    @Query("SELECT * FROM trip_point WHERE tripId = :tripId ORDER BY timeMs ASC") suspend fun pointsFor(tripId: String): List<TripPointEntity>
    @Query("DELETE FROM trip_point WHERE tripId = :tripId") suspend fun deleteFor(tripId: String)
    @Query("DELETE FROM trip_point") suspend fun clear()
}

@Dao
interface PendingOpDao {
    @Insert suspend fun insert(op: PendingOpEntity): Long
    @Query("SELECT * FROM pending_op WHERE ownerUid = :uid ORDER BY createdAt ASC") suspend fun forOwner(uid: String): List<PendingOpEntity>
    @Query("SELECT COUNT(*) FROM pending_op WHERE ownerUid = :uid AND type = :type AND targetId = :targetId") suspend fun count(uid: String, type: String, targetId: String): Int
    @Query("DELETE FROM pending_op WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE pending_op SET attempts = attempts + 1 WHERE id = :id") suspend fun bumpAttempts(id: Long)
    @Query("DELETE FROM pending_op WHERE ownerUid != :uid") suspend fun deleteOthers(uid: String)
}
