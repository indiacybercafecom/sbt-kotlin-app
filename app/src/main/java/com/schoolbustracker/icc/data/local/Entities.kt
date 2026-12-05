package com.schoolbustracker.icc.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Last known assignment (bus/route/stops) for the signed-in driver or student, for offline display. */
@Entity(tableName = "cached_assignment")
data class CachedAssignmentEntity(
    @PrimaryKey val ownerUid: String,
    val institutionName: String?,
    val busId: String?,
    val busLabel: String?,
    val registration: String?,
    val driverName: String?,
    val driverPhone: String?,
    val routeId: String?,
    val routeName: String?,
    val stopsEncoded: String?,
    val pickupStop: String?,
    val dropStop: String?,
    val savedAt: Long,
)

@Entity(tableName = "cached_notification", primaryKeys = ["ownerUid", "id"])
data class CachedNotificationEntity(
    val ownerUid: String,
    val id: String,
    val title: String,
    val message: String,
    val type: String,
    val createdAt: Long?,
)

@Entity(tableName = "cached_trip", primaryKeys = ["ownerUid", "id"])
data class CachedTripEntity(
    val ownerUid: String,
    val id: String,
    val busLabel: String?,
    val routeName: String?,
    val driverName: String?,
    val status: String,
    val startTime: Long?,
    val endTime: Long?,
    val distanceKm: Double?,
)

/** Accepted GPS points of the running trip, durable across process death; used for the trip summary. */
@Entity(tableName = "trip_point", indices = [Index("tripId")])
data class TripPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: String,
    val latitude: Double,
    val longitude: Double,
    val timeMs: Long,
)

/** Safe, idempotent operations retried by WorkManager when connectivity returns. */
@Entity(tableName = "pending_op")
data class PendingOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ownerUid: String,
    val type: String,
    val targetId: String,
    val payload: String,
    val createdAt: Long,
    val attempts: Int = 0,
) {
    companion object {
        const val TYPE_END_TRIP = "end_trip"
    }
}
