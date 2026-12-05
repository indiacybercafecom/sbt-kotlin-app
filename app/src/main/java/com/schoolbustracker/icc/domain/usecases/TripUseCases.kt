package com.schoolbustracker.icc.domain.usecases

import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.logic.PathSimplifier
import com.schoolbustracker.icc.domain.logic.TripIds
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.domain.repositories.NewTrip
import com.schoolbustracker.icc.domain.repositories.PendingOps
import com.schoolbustracker.icc.domain.repositories.TrackingWriter
import com.schoolbustracker.icc.domain.repositories.TripPointStore
import com.schoolbustracker.icc.domain.repositories.TripRepository
import com.schoolbustracker.icc.domain.repositories.TripSession
import com.schoolbustracker.icc.domain.repositories.TripSessionStore
import kotlinx.coroutines.withTimeoutOrNull

sealed interface StartTripResult {
    data class Started(val session: TripSession) : StartTripResult
    data class Resumed(val session: TripSession) : StartTripResult
    data class Blocked(val reason: Reason, val detail: String? = null) : StartTripResult
    enum class Reason { NO_BUS, NO_ROUTE, BUS_INACTIVE, DUPLICATE_ACTIVE_TRIP, NO_INSTITUTION }
}

class StartTripUseCase(
    private val trips: TripRepository,
    private val store: TripSessionStore,
    private val writer: TrackingWriter,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend operator fun invoke(driver: UserProfile, bus: Bus?, route: BusRoute?, startLocation: LatLngPoint?, tripType: String): StartTripResult {
        val inst = driver.institutionId ?: return StartTripResult.Blocked(StartTripResult.Reason.NO_INSTITUTION)
        if (bus == null) return StartTripResult.Blocked(StartTripResult.Reason.NO_BUS)
        if (route == null) return StartTripResult.Blocked(StartTripResult.Reason.NO_ROUTE)
        if (!bus.status.equals("active", true)) return StartTripResult.Blocked(StartTripResult.Reason.BUS_INACTIVE)

        // Duplicate prevention: one active trip per bus (server read, not cache).
        trips.findActiveTripForBus(inst, bus.id)?.let { existing ->
            return if (existing.driverId == driver.uid) StartTripResult.Resumed(resume(existing, bus, driver)) else
                StartTripResult.Blocked(StartTripResult.Reason.DUPLICATE_ACTIVE_TRIP, existing.driverName)
        }

        // Idempotent id: reuse the id of an interrupted attempt for this bus, else a fresh minute-based id.
        var tripId = store.pendingStartId()?.takeIf { it.startsWith(bus.id) } ?: TripIds.create(bus.id, now())
        store.setPendingStartId(tripId)
        if (trips.tripIdTaken(inst, tripId)) {
            tripId = TripIds.withSuffix(tripId, now())
            store.setPendingStartId(tripId)
        }
        trips.createTrip(
            NewTrip(
                tripId = tripId, institutionId = inst, busId = bus.id, busNumber = bus.label, driverId = driver.uid,
                driverName = driver.displayName, routeId = route.id, routeName = route.name, tripType = tripType,
                startLocation = startLocation,
            ),
        )
        val session = TripSession(
            tripId = tripId, institutionId = inst, busId = bus.id, busLabel = bus.label, routeId = route.id,
            routeName = route.name, driverId = driver.uid, driverName = driver.displayName, startedAt = now(),
            lastLatitude = startLocation?.latitude, lastLongitude = startLocation?.longitude,
        )
        store.save(session)
        store.setPendingStartId(null)
        withTimeoutOrNull(10_000) { runCatching { writer.publishTripStart(session) } }
        return StartTripResult.Started(session)
    }

    private suspend fun resume(existing: Trip, bus: Bus, driver: UserProfile): TripSession {
        val local = store.current()
        val session = if (local != null && local.tripId == existing.id) local else TripSession(
            tripId = existing.id, institutionId = existing.institutionId, busId = bus.id, busLabel = bus.label,
            routeId = existing.routeId, routeName = existing.routeName, driverId = driver.uid,
            driverName = driver.displayName, startedAt = existing.startTime ?: now(),
        )
        store.save(session)
        withTimeoutOrNull(10_000) { runCatching { writer.publishTripStart(session) } }
        return session
    }
}

sealed interface EndTripResult {
    data class Completed(val distanceKm: Double) : EndTripResult
    /** Saved locally; Firebase will sync (and WorkManager re-checks) when the connection returns. */
    data class Queued(val distanceKm: Double) : EndTripResult
}

class EndTripUseCase(
    private val trips: TripRepository,
    private val store: TripSessionStore,
    private val points: TripPointStore,
    private val writer: TrackingWriter,
    private val pending: PendingOps,
) {
    suspend operator fun invoke(session: TripSession): EndTripResult {
        val recorded = points.points(session.tripId)
        val distanceKm = maxOf(GeoMath.pathLengthMeters(recorded), session.distanceMeters) / 1000.0
        val path = PathSimplifier.downsample(recorded, MAX_PATH_POINTS)
        val end = recorded.lastOrNull() ?: session.lastPoint
        val firestoreDone = withTimeoutOrNull(15_000) { trips.completeTrip(session.tripId, end, distanceKm, path); true } == true
        withTimeoutOrNull(8_000) { runCatching { writer.publishTripEnd(session) } }
        if (!firestoreDone) pending.enqueueEndTrip(session, distanceKm, end, path)
        store.clear()
        points.clear(session.tripId)
        return if (firestoreDone) EndTripResult.Completed(distanceKm) else EndTripResult.Queued(distanceKm)
    }

    companion object { const val MAX_PATH_POINTS = 400 }
}
