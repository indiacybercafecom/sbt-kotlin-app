package com.schoolbustracker.icc.data.remote

import com.google.android.gms.tasks.Task
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.schoolbustracker.icc.domain.logic.GpsFix
import com.schoolbustracker.icc.domain.repositories.TrackingWriter
import com.schoolbustracker.icc.domain.repositories.TripSession
import kotlinx.coroutines.tasks.await

/** Realtime Database writes for an active trip; field names per SHARED_CONTRACT_ANDROID.md. */
class TrackingRemoteDataSource(private val rtdb: FirebaseDatabase) : TrackingWriter {
    private fun activeTrip(id: String) = rtdb.getReference("active_trips").child(id)
    private fun busLocation(id: String) = rtdb.getReference("bus_locations").child(id)
    private fun driverStatus(uid: String) = rtdb.getReference("driver_status").child(uid)

    override suspend fun publishTripStart(session: TripSession) {
        activeTrip(session.tripId).setValue(
            mapOf(
                "trip_id" to session.tripId, "bus_id" to session.busId, "driver_id" to session.driverId,
                "institution_id" to session.institutionId, "route_id" to session.routeId, "start_time" to session.startedAt,
                "status" to "active", "last_update" to ServerValue.TIMESTAMP,
            ),
        ).await()
        markOnTrip(session).await()
    }

    /** Sets driver_status online and arms onDisconnect (call again after every reconnect). */
    fun markOnTrip(session: TripSession): Task<Void> {
        val ref = driverStatus(session.driverId)
        ref.onDisconnect().updateChildren(mapOf("online" to false, "status" to "offline", "updated_at" to ServerValue.TIMESTAMP))
        return ref.setValue(
            mapOf(
                "online" to true, "status" to "on_trip", "bus_id" to session.busId, "institution_id" to session.institutionId,
                "trip_id" to session.tripId, "updated_at" to ServerValue.TIMESTAMP,
            ),
        )
    }

    fun publishLocation(session: TripSession, fix: GpsFix, speedKmh: Double?, headingDeg: Float?): Task<Void> {
        val data = hashMapOf<String, Any?>(
            "bus_id" to session.busId,
            "latitude" to fix.latitude,
            "longitude" to fix.longitude,
            "accuracy" to fix.accuracyM?.toDouble(),
            "updated_at" to ServerValue.TIMESTAMP,
            "timestamp" to fix.timeMs,
            "driver_id" to session.driverId,
            "institution_id" to session.institutionId,
            "trip_id" to session.tripId,
            "is_active" to true,
        )
        speedKmh?.let { data["speed"] = Math.round(it * 10) / 10.0 }
        headingDeg?.let { data["heading"] = it.toDouble() }
        return busLocation(session.busId).setValue(data)
    }

    fun appendPath(session: TripSession, fix: GpsFix) {
        val trip = activeTrip(session.tripId)
        trip.child("path").push().setValue(mapOf("latitude" to fix.latitude, "longitude" to fix.longitude, "t" to fix.timeMs))
        trip.child("last_update").setValue(ServerValue.TIMESTAMP)
    }

    override suspend fun publishTripEnd(session: TripSession) {
        activeTrip(session.tripId).removeValue().await()
        runCatching { busLocation(session.busId).updateChildren(mapOf("is_active" to false, "trip_id" to null)).await() }
        val status = driverStatus(session.driverId)
        status.onDisconnect().cancel()
        status.setValue(
            mapOf("online" to false, "status" to "idle", "institution_id" to session.institutionId, "updated_at" to ServerValue.TIMESTAMP),
        ).await()
    }
}
