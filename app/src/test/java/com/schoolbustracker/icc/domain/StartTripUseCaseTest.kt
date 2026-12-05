package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.domain.repositories.NewTrip
import com.schoolbustracker.icc.domain.repositories.TrackingWriter
import com.schoolbustracker.icc.domain.repositories.TripRepository
import com.schoolbustracker.icc.domain.repositories.TripSession
import com.schoolbustracker.icc.domain.repositories.TripSessionStore
import com.schoolbustracker.icc.domain.usecases.StartTripResult
import com.schoolbustracker.icc.domain.usecases.StartTripUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class FakeTrips : TripRepository {
    val created = mutableListOf<NewTrip>()
    var active: Trip? = null
    val takenIds = mutableSetOf<String>()
    var failCreate = false
    override fun observeTripsByStatus(institutionId: String, status: TripStatus): Flow<List<Trip>> = emptyFlow()
    override fun observeTripsForBus(institutionId: String, busId: String): Flow<List<Trip>> = emptyFlow()
    override fun observeTripsForDriver(institutionId: String, driverId: String): Flow<List<Trip>> = emptyFlow()
    override fun observeActiveTripForBus(institutionId: String, busId: String): Flow<Trip?> = emptyFlow()
    override fun observeTrip(tripId: String): Flow<Trip?> = emptyFlow()
    override suspend fun findActiveTripForBus(institutionId: String, busId: String) = active?.takeIf { it.busId == busId && it.institutionId == institutionId }
    override suspend fun findActiveTripForDriver(institutionId: String, driverId: String) = active?.takeIf { it.driverId == driverId }
    override suspend fun tripIdTaken(institutionId: String, tripId: String) = tripId in takenIds
    override suspend fun createTrip(t: NewTrip) { if (failCreate) error("offline"); created += t; takenIds += t.tripId }
    override suspend fun completeTrip(tripId: String, endLocation: LatLngPoint?, distanceKm: Double, path: List<LatLngPoint>) = Unit
    override suspend fun getTripStatus(tripId: String): TripStatus? = null
    override fun touchLastLocation(tripId: String, timeMs: Long) = Unit
}

class FakeStore : TripSessionStore {
    var session: TripSession? = null
    var pending: String? = null
    override fun current() = session
    override fun save(session: TripSession) { this.session = session }
    override fun updateProgress(distanceMeters: Double, last: LatLngPoint) = Unit
    override fun clear() { session = null }
    override fun pendingStartId() = pending
    override fun setPendingStartId(id: String?) { pending = id }
}

class FakeWriter : TrackingWriter {
    val starts = mutableListOf<TripSession>()
    override suspend fun publishTripStart(session: TripSession) { starts += session }
    override suspend fun publishTripEnd(session: TripSession) = Unit
}

class StartTripUseCaseTest {
    private val now = 1796474096000L // 2026-12-05 12:34 UTC
    private val trips = FakeTrips()
    private val store = FakeStore()
    private val writer = FakeWriter()
    private val useCase = StartTripUseCase(trips, store, writer) { now }
    private val driver = TestData.profile(role = "driver")

    init { TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }

    @Test fun `starts a trip with the contract id and publishes it`() = runTest {
        val r = useCase(driver, TestData.bus(), TestData.route(), LatLngPoint(18.5, 73.85), "pickup")
        assertTrue(r is StartTripResult.Started)
        val t = trips.created.single()
        assertEquals("bus1_202612051234", t.tripId)
        assertEquals("inst1", t.institutionId)
        assertEquals("u1", t.driverId)
        assertEquals("r1", t.routeId)
        assertEquals("pickup", t.tripType)
        assertEquals(t.tripId, store.session?.tripId)
        assertNull(store.pending)
        assertEquals(1, writer.starts.size)
    }

    @Test fun `blocked without bus, route, active bus or institution`() = runTest {
        assertEquals(StartTripResult.Reason.NO_BUS, (useCase(driver, null, TestData.route(), null, "pickup") as StartTripResult.Blocked).reason)
        assertEquals(StartTripResult.Reason.NO_ROUTE, (useCase(driver, TestData.bus(), null, null, "pickup") as StartTripResult.Blocked).reason)
        assertEquals(StartTripResult.Reason.BUS_INACTIVE, (useCase(driver, TestData.bus(status = "maintenance"), TestData.route(), null, "pickup") as StartTripResult.Blocked).reason)
        assertEquals(StartTripResult.Reason.NO_INSTITUTION, (useCase(TestData.profile(institutionId = null), TestData.bus(), TestData.route(), null, "pickup") as StartTripResult.Blocked).reason)
        assertTrue(trips.created.isEmpty())
    }

    @Test fun `another driver's active trip on the bus blocks a duplicate`() = runTest {
        trips.active = trip(driverId = "other", driverName = "Ravi")
        val r = useCase(driver, TestData.bus(), TestData.route(), null, "pickup") as StartTripResult.Blocked
        assertEquals(StartTripResult.Reason.DUPLICATE_ACTIVE_TRIP, r.reason)
        assertEquals("Ravi", r.detail)
        assertTrue(trips.created.isEmpty())
    }

    @Test fun `own active trip is resumed, not duplicated`() = runTest {
        trips.active = trip(driverId = "u1")
        val r = useCase(driver, TestData.bus(), TestData.route(), null, "pickup")
        assertTrue(r is StartTripResult.Resumed)
        assertEquals("bus1_202612050700", store.session?.tripId)
        assertTrue(trips.created.isEmpty())
    }

    @Test fun `interrupted attempt reuses its id and a taken id gets a suffix`() = runTest {
        trips.failCreate = true
        runCatching { useCase(driver, TestData.bus(), TestData.route(), null, "pickup") }
        assertEquals("bus1_202612051234", store.pending)
        trips.failCreate = false
        val retry = StartTripUseCase(trips, store, writer) { now + 120_000 } // two minutes later
        retry(driver, TestData.bus(), TestData.route(), null, "pickup")
        assertEquals("bus1_202612051234", trips.created.single().tripId)

        trips.created.clear(); store.session = null
        trips.takenIds += "bus1_202612051234"
        useCase(driver, TestData.bus(), TestData.route(), null, "drop")
        assertTrue(trips.created.single().tripId.startsWith("bus1_202612051234_"))
    }

    private fun trip(driverId: String, driverName: String = "Test") = Trip(
        id = "bus1_202612050700", institutionId = "inst1", busId = "bus1", busNumber = "Bus 7", driverId = driverId, driverName = driverName,
        routeId = "r1", routeName = "North", status = TripStatus.ACTIVE, startTime = now - 3_600_000, endTime = null, startLocation = null,
        endLocation = null, lastLocationUpdate = null, distanceKm = null, tripType = "pickup", path = emptyList(),
    )
}
