package com.schoolbustracker.icc.data.repositories

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.schoolbustracker.icc.data.mappers.toBus
import com.schoolbustracker.icc.data.mappers.toRoute
import com.schoolbustracker.icc.data.remote.snapshots
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.Stop
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.domain.repositories.BusInput
import com.schoolbustracker.icc.domain.repositories.FleetRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FleetRepositoryImpl(private val db: FirebaseFirestore) : FleetRepository {
    private val buses get() = db.collection("buses")
    private val routes get() = db.collection("routes")
    private val users get() = db.collection("users")

    override fun observeBuses(institutionId: String): Flow<List<Bus>> =
        buses.whereEqualTo("institution_id", institutionId).snapshots()
            .map { s -> s.documents.map { it.toBus() }.sortedBy { it.label.lowercase() } }
            .flowOn(Dispatchers.Default)

    override fun observeBus(busId: String): Flow<Bus?> =
        buses.document(busId).snapshots().map { if (it.exists()) it.toBus() else null }

    override suspend fun getBus(busId: String): Bus? =
        buses.document(busId).get().await().let { if (it.exists()) it.toBus() else null }

    override suspend fun findBusForDriver(institutionId: String, driverUid: String): Bus? =
        buses.whereEqualTo("institution_id", institutionId).whereEqualTo("driver_id", driverUid).limit(1)
            .get().await().documents.firstOrNull()?.toBus()

    override suspend fun saveBus(institutionId: String, busId: String?, input: BusInput): String {
        val fields = mutableMapOf<String, Any?>(
            "registration_number" to input.registrationNumber.trim().uppercase(),
            "bus_number" to input.busNumber.trim(),
            "capacity" to input.capacity,
            "vehicle_model" to input.vehicleModel?.trim()?.ifBlank { null },
            "status" to input.status,
            "updated_at" to FieldValue.serverTimestamp(),
        )
        return if (busId == null) {
            val ref = buses.document()
            fields["bus_id"] = ref.id
            fields["institution_id"] = institutionId
            fields["created_at"] = FieldValue.serverTimestamp()
            ref.set(fields).await()
            ref.id
        } else {
            buses.document(busId).update(fields).await()
            busId
        }
    }

    override suspend fun setBusStatus(busId: String, status: String) {
        buses.document(busId).update(mapOf("status" to status, "updated_at" to FieldValue.serverTimestamp())).await()
    }

    override suspend fun deleteBus(bus: Bus) {
        val batch = db.batch()
        bus.driverId?.let { batch.update(users.document(it), clearUserAssignment()) }
        if (bus.routeId != null) {
            val route = runCatching { routes.document(bus.routeId).get().await() }.getOrNull()
            if (route != null && route.exists() && route.getString("bus_id") == bus.id) {
                batch.update(route.reference, mapOf("bus_id" to null, "updated_at" to FieldValue.serverTimestamp()))
            }
        }
        batch.delete(buses.document(bus.id))
        batch.commit().await()
    }

    override suspend fun assignDriver(institutionId: String, bus: Bus, driver: UserProfile?, allBuses: List<Bus>) {
        val batch = db.batch()
        val now = FieldValue.serverTimestamp()
        if (driver != null) {
            allBuses.filter { it.id != bus.id && it.driverId == driver.uid }.forEach {
                batch.update(buses.document(it.id), mapOf("driver_id" to null, "driver_name" to null, "driver_phone" to null, "updated_at" to now))
            }
        }
        if (bus.driverId != null && bus.driverId != driver?.uid) {
            batch.update(users.document(bus.driverId), clearUserAssignment())
        }
        batch.update(
            buses.document(bus.id),
            mapOf("driver_id" to driver?.uid, "driver_name" to driver?.displayName, "driver_phone" to driver?.phone, "updated_at" to now),
        )
        if (driver != null) {
            batch.update(
                users.document(driver.uid),
                mapOf("assigned_bus_id" to bus.id, "assigned_route_id" to bus.routeId, "updated_at" to now),
            )
        }
        batch.commit().await()
    }

    override suspend fun assignRoute(bus: Bus, route: BusRoute?, allRoutes: List<BusRoute>) {
        val batch = db.batch()
        val now = FieldValue.serverTimestamp()
        // Unlink the bus's previous route.
        allRoutes.filter { it.busId == bus.id && it.id != route?.id }.forEach {
            batch.update(routes.document(it.id), mapOf("bus_id" to null, "updated_at" to now))
        }
        if (route != null) {
            batch.update(routes.document(route.id), mapOf("bus_id" to bus.id, "updated_at" to now))
            if (route.busId != null && route.busId != bus.id) {
                runCatching { buses.document(route.busId).get().await() }.getOrNull()?.takeIf { it.exists() && it.getString("route_id") == route.id }?.let {
                    batch.update(it.reference, mapOf("route_id" to null, "route_name" to null, "updated_at" to now))
                }
            }
        }
        batch.update(buses.document(bus.id), mapOf("route_id" to route?.id, "route_name" to route?.name, "updated_at" to now))
        bus.driverId?.let { batch.update(users.document(it), mapOf("assigned_route_id" to route?.id, "updated_at" to now)) }
        batch.commit().await()
    }

    override fun observeRoutes(institutionId: String): Flow<List<BusRoute>> =
        routes.whereEqualTo("institution_id", institutionId).snapshots()
            .map { s -> s.documents.map { it.toRoute() }.sortedBy { it.name.lowercase() } }

    override fun observeRoute(routeId: String): Flow<BusRoute?> =
        routes.document(routeId).snapshots().map { if (it.exists()) it.toRoute() else null }

    override suspend fun getRoute(routeId: String): BusRoute? =
        routes.document(routeId).get().await().let { if (it.exists()) it.toRoute() else null }

    override suspend fun saveRoute(institutionId: String, routeId: String?, name: String, status: String, stops: List<Stop>): String {
        val stopMaps = stops.mapIndexed { i, s -> mapOf("name" to s.name.trim(), "latitude" to s.latitude, "longitude" to s.longitude, "order" to i) }
        val fields = mutableMapOf<String, Any?>(
            "name" to name.trim(), "status" to status, "stops" to stopMaps, "updated_at" to FieldValue.serverTimestamp(),
        )
        return if (routeId == null) {
            val ref = routes.document()
            fields["route_id"] = ref.id
            fields["institution_id"] = institutionId
            fields["bus_id"] = null
            fields["created_at"] = FieldValue.serverTimestamp()
            ref.set(fields).await()
            ref.id
        } else {
            val batch = db.batch()
            batch.update(routes.document(routeId), fields)
            // Keep the denormalised route_name on linked buses in sync.
            buses.whereEqualTo("institution_id", institutionId).whereEqualTo("route_id", routeId).get().await().documents.forEach {
                batch.update(it.reference, mapOf("route_name" to name.trim(), "updated_at" to FieldValue.serverTimestamp()))
            }
            batch.commit().await()
            routeId
        }
    }

    override suspend fun deleteRoute(route: BusRoute) {
        val linked = buses.whereEqualTo("institution_id", route.institutionId).whereEqualTo("route_id", route.id).get().await().documents
        val batch = db.batch()
        linked.forEach {
            batch.update(it.reference, mapOf("route_id" to null, "route_name" to null, "updated_at" to FieldValue.serverTimestamp()))
            it.getString("driver_id")?.let { d -> batch.update(users.document(d), mapOf("assigned_route_id" to null, "updated_at" to FieldValue.serverTimestamp())) }
        }
        batch.delete(routes.document(route.id))
        batch.commit().await()
    }

    private fun clearUserAssignment() = mapOf("assigned_bus_id" to null, "assigned_route_id" to null, "updated_at" to FieldValue.serverTimestamp())
}
