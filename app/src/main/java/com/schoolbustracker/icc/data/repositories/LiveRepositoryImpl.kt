package com.schoolbustracker.icc.data.repositories

import com.google.firebase.database.FirebaseDatabase
import com.schoolbustracker.icc.data.mappers.activeTripPath
import com.schoolbustracker.icc.data.mappers.toBusLocation
import com.schoolbustracker.icc.data.mappers.toDriverStatus
import com.schoolbustracker.icc.data.remote.values
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.DriverStatus
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.repositories.LiveRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class LiveRepositoryImpl(private val rtdb: FirebaseDatabase) : LiveRepository {

    override fun observeConnected(): Flow<Boolean> =
        rtdb.getReference(".info/connected").values().map { it.getValue(Boolean::class.java) == true }.distinctUntilChanged()

    override fun observeBusLocation(busId: String): Flow<BusLocation?> =
        rtdb.getReference("bus_locations").child(busId).values().map { if (it.exists()) it.toBusLocation() else null }

    /** Rules allow this query only with orderByChild("institution_id").equalTo(own institution). */
    override fun observeInstitutionBusLocations(institutionId: String): Flow<Map<String, BusLocation>> =
        rtdb.getReference("bus_locations").orderByChild("institution_id").equalTo(institutionId).values()
            .map { snap -> snap.children.mapNotNull { c -> c.toBusLocation()?.let { (c.key ?: it.busId) to it.copy(busId = c.key ?: it.busId) } }.toMap() }
            .flowOn(Dispatchers.Default)

    override fun observeInstitutionDriverStatus(institutionId: String): Flow<Map<String, DriverStatus>> =
        rtdb.getReference("driver_status").orderByChild("institution_id").equalTo(institutionId).values()
            .map { snap -> snap.children.associate { (it.key ?: "") to it.toDriverStatus() } }
            .flowOn(Dispatchers.Default)

    override fun observeDriverStatus(driverUid: String): Flow<DriverStatus?> =
        rtdb.getReference("driver_status").child(driverUid).values().map { if (it.exists()) it.toDriverStatus() else null }

    override fun observeActiveTripPath(tripId: String): Flow<List<LatLngPoint>> =
        rtdb.getReference("active_trips").child(tripId).values().map { it.activeTripPath() }

    override suspend fun busAssignmentDriver(busId: String): String? =
        runCatching { rtdb.getReference("bus_assignments").child(busId).child("driver_id").get().await().value as? String }.getOrNull()
}
