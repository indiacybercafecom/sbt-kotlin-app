package com.schoolbustracker.icc.data.repositories

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.schoolbustracker.icc.data.mappers.toTrip
import com.schoolbustracker.icc.data.remote.snapshots
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.domain.repositories.NewTrip
import com.schoolbustracker.icc.domain.repositories.TripRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Every query carries the institution_id equality filter so security rules can verify it.
 * Sorting happens on the client to avoid requiring composite indexes.
 */
class TripRepositoryImpl(private val db: FirebaseFirestore) : TripRepository {
    private val trips get() = db.collection("trips")

    private fun sorted(list: List<Trip>) = list.sortedByDescending { it.startTime ?: 0L }

    override fun observeTripsByStatus(institutionId: String, status: TripStatus): Flow<List<Trip>> =
        trips.whereEqualTo("institution_id", institutionId).whereEqualTo("status", status.stored).limit(300).snapshots()
            .map { s -> sorted(s.documents.map { it.toTrip() }) }
            .flowOn(Dispatchers.Default)

    override fun observeTripsForBus(institutionId: String, busId: String): Flow<List<Trip>> =
        trips.whereEqualTo("institution_id", institutionId).whereEqualTo("bus_id", busId).limit(200).snapshots()
            .map { s -> sorted(s.documents.map { it.toTrip() }) }
            .flowOn(Dispatchers.Default)

    override fun observeTripsForDriver(institutionId: String, driverId: String): Flow<List<Trip>> =
        trips.whereEqualTo("institution_id", institutionId).whereEqualTo("driver_id", driverId).limit(200).snapshots()
            .map { s -> sorted(s.documents.map { it.toTrip() }) }
            .flowOn(Dispatchers.Default)

    override fun observeActiveTripForBus(institutionId: String, busId: String): Flow<Trip?> =
        trips.whereEqualTo("institution_id", institutionId).whereEqualTo("bus_id", busId).whereEqualTo("status", "active").snapshots()
            .map { s -> sorted(s.documents.map { it.toTrip() }).firstOrNull() }

    override fun observeTrip(tripId: String): Flow<Trip?> =
        trips.document(tripId).snapshots().map { if (it.exists()) it.toTrip() else null }

    override suspend fun findActiveTripForBus(institutionId: String, busId: String): Trip? =
        trips.whereEqualTo("institution_id", institutionId).whereEqualTo("bus_id", busId).whereEqualTo("status", "active")
            .get(Source.SERVER).await().documents.map { it.toTrip() }.let(::sorted).firstOrNull()

    override suspend fun findActiveTripForDriver(institutionId: String, driverId: String): Trip? =
        trips.whereEqualTo("institution_id", institutionId).whereEqualTo("driver_id", driverId).whereEqualTo("status", "active")
            .get().await().documents.map { it.toTrip() }.let(::sorted).firstOrNull()

    override suspend fun tripIdTaken(institutionId: String, tripId: String): Boolean =
        !trips.whereEqualTo("institution_id", institutionId).whereEqualTo("trip_id", tripId).limit(1)
            .get(Source.SERVER).await().isEmpty

    override suspend fun createTrip(t: NewTrip) {
        val data = hashMapOf<String, Any?>(
            "trip_id" to t.tripId,
            "institution_id" to t.institutionId,
            "bus_id" to t.busId,
            "bus_number" to t.busNumber,
            "driver_id" to t.driverId,
            "driver_name" to t.driverName,
            "route_id" to t.routeId,
            "route_name" to t.routeName,
            "status" to "active",
            "trip_type" to t.tripType,
            "start_time" to FieldValue.serverTimestamp(),
            "end_time" to null,
            "start_location" to t.startLocation?.let { mapOf("latitude" to it.latitude, "longitude" to it.longitude) },
            "end_location" to null,
            "last_location_update" to System.currentTimeMillis(),
            "distance" to 0.0,
            "path" to emptyList<Any>(),
            "created_at" to FieldValue.serverTimestamp(),
            "updated_at" to FieldValue.serverTimestamp(),
        )
        trips.document(t.tripId).set(data).await()
    }

    override suspend fun completeTrip(tripId: String, endLocation: LatLngPoint?, distanceKm: Double, path: List<LatLngPoint>) {
        trips.document(tripId).update(
            mapOf(
                "status" to "completed",
                "end_time" to FieldValue.serverTimestamp(),
                "end_location" to endLocation?.let { mapOf("latitude" to it.latitude, "longitude" to it.longitude) },
                "distance" to Math.round(distanceKm * 100) / 100.0,
                "path" to path.map { mapOf("latitude" to it.latitude, "longitude" to it.longitude) },
                "updated_at" to FieldValue.serverTimestamp(),
            ),
        ).await()
    }

    override suspend fun getTripStatus(tripId: String): TripStatus? =
        runCatching { trips.document(tripId).get(Source.SERVER).await() }.getOrNull()
            ?.let { if (it.exists()) TripStatus.fromStored(it.getString("status")) else null }

    override fun touchLastLocation(tripId: String, timeMs: Long) {
        trips.document(tripId).update("last_location_update", timeMs)
    }
}
