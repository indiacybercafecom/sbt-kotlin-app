package com.schoolbustracker.icc.domain.repositories

import com.schoolbustracker.icc.domain.models.LatLngPoint

/** The driver's running trip, persisted locally so tracking can resume safely after process death. */
data class TripSession(
    val tripId: String,
    val institutionId: String,
    val busId: String,
    val busLabel: String,
    val routeId: String?,
    val routeName: String?,
    val driverId: String,
    val driverName: String,
    val startedAt: Long,
    val distanceMeters: Double = 0.0,
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
) {
    val lastPoint: LatLngPoint? get() = if (lastLatitude != null && lastLongitude != null) LatLngPoint(lastLatitude, lastLongitude) else null
}

interface TripSessionStore {
    fun current(): TripSession?
    fun save(session: TripSession)
    fun updateProgress(distanceMeters: Double, last: LatLngPoint)
    fun clear()
    fun pendingStartId(): String?
    fun setPendingStartId(id: String?)
}

interface TripPointStore {
    suspend fun points(tripId: String): List<LatLngPoint>
    suspend fun clear(tripId: String)
}

/** Realtime Database side of a trip (active_trips, driver_status, bus_locations). */
interface TrackingWriter {
    suspend fun publishTripStart(session: TripSession)
    suspend fun publishTripEnd(session: TripSession)
}

interface PendingOps {
    suspend fun enqueueEndTrip(session: TripSession, distanceKm: Double, end: LatLngPoint?, path: List<LatLngPoint>)
}

interface PushTokenRegistry {
    suspend fun register()
    suspend fun unregister()
}

interface UserDataCache {
    suspend fun clearAll()
}
