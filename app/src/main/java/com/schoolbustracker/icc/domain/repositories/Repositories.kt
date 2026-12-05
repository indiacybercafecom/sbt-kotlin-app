package com.schoolbustracker.icc.domain.repositories

import com.schoolbustracker.icc.domain.models.AppNotification
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.DriverStatus
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.PublicInstitution
import com.schoolbustracker.icc.domain.models.SosAlert
import com.schoolbustracker.icc.domain.models.Stop
import com.schoolbustracker.icc.domain.models.StudentAssignment
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.domain.models.UserProfile
import kotlinx.coroutines.flow.Flow

data class RegistrationInput(
    val name: String,
    val email: String,
    val phone: String,
    val requestedInstitutionId: String?,
    val requestedInstitutionName: String?,
    val studentCode: String?,
    val address: String?,
)

interface AuthRepository {
    val currentUid: String?
    suspend fun signIn(email: String, password: String)
    suspend fun signInWithGoogle(idToken: String)
    suspend fun createAccount(email: String, password: String): String
    suspend fun sendPasswordReset(email: String)
    suspend fun createOwnProfile(input: RegistrationInput)
    suspend fun listPublicInstitutions(): List<PublicInstitution>
    suspend fun requestInstitution(institutionId: String)
    suspend fun updateOwnProfile(name: String, phone: String)
    suspend fun recordLogin()
    suspend fun signOut()
}

data class BusInput(
    val registrationNumber: String,
    val busNumber: String,
    val capacity: Int,
    val vehicleModel: String?,
    val status: String,
)

interface FleetRepository {
    fun observeBuses(institutionId: String): Flow<List<Bus>>
    fun observeBus(busId: String): Flow<Bus?>
    suspend fun getBus(busId: String): Bus?
    suspend fun findBusForDriver(institutionId: String, driverUid: String): Bus?
    /** Creates (busId == null) or updates a bus; returns its id. */
    suspend fun saveBus(institutionId: String, busId: String?, input: BusInput): String
    suspend fun setBusStatus(busId: String, status: String)
    suspend fun deleteBus(bus: Bus)
    /** Batch: bus.driver_* + driver user doc assignment, and clears the driver's previous bus. */
    suspend fun assignDriver(institutionId: String, bus: Bus, driver: UserProfile?, allBuses: List<Bus>)
    /** Batch: bus.route_* + route.bus_id (+ assigned driver's assigned_route_id). */
    suspend fun assignRoute(bus: Bus, route: BusRoute?, allRoutes: List<BusRoute>)

    fun observeRoutes(institutionId: String): Flow<List<BusRoute>>
    fun observeRoute(routeId: String): Flow<BusRoute?>
    suspend fun getRoute(routeId: String): BusRoute?
    suspend fun saveRoute(institutionId: String, routeId: String?, name: String, status: String, stops: List<Stop>): String
    suspend fun deleteRoute(route: BusRoute)
}

interface MemberRepository {
    /** role is the stored value: "student" or "driver". Query is filtered by institution_id (rules). */
    fun observeMembers(institutionId: String, role: String): Flow<List<UserProfile>>
    fun observeAllMembers(institutionId: String): Flow<List<UserProfile>>
    fun observeMember(uid: String): Flow<UserProfile?>
    fun observePendingRegistrations(institutionId: String): Flow<List<UserProfile>>
    fun observeAssignment(studentUid: String): Flow<StudentAssignment?>
    suspend fun getAssignment(studentUid: String): StudentAssignment?
    suspend fun assignStudent(institutionId: String, student: UserProfile, bus: Bus, route: BusRoute?, pickupStop: String?, dropStop: String?)
    suspend fun clearStudentAssignment(institutionId: String, student: UserProfile)
    suspend fun approve(uid: String, role: String)
    suspend fun reject(uid: String)
    suspend fun setStatus(uid: String, status: String)
    suspend fun sendInstitutionNotification(title: String, message: String, type: String, roles: List<String>, busId: String?): Int
}

data class NewTrip(
    val tripId: String,
    val institutionId: String,
    val busId: String,
    val busNumber: String,
    val driverId: String,
    val driverName: String,
    val routeId: String?,
    val routeName: String?,
    val tripType: String,
    val startLocation: LatLngPoint?,
)

interface TripRepository {
    fun observeTripsByStatus(institutionId: String, status: TripStatus): Flow<List<Trip>>
    fun observeTripsForBus(institutionId: String, busId: String): Flow<List<Trip>>
    fun observeTripsForDriver(institutionId: String, driverId: String): Flow<List<Trip>>
    fun observeActiveTripForBus(institutionId: String, busId: String): Flow<Trip?>
    fun observeTrip(tripId: String): Flow<Trip?>
    suspend fun findActiveTripForBus(institutionId: String, busId: String): Trip?
    suspend fun findActiveTripForDriver(institutionId: String, driverId: String): Trip?
    suspend fun tripIdTaken(institutionId: String, tripId: String): Boolean
    suspend fun createTrip(t: NewTrip)
    suspend fun completeTrip(tripId: String, endLocation: LatLngPoint?, distanceKm: Double, path: List<LatLngPoint>)
    suspend fun getTripStatus(tripId: String): TripStatus?
    fun touchLastLocation(tripId: String, timeMs: Long)
}

interface LiveRepository {
    fun observeConnected(): Flow<Boolean>
    fun observeBusLocation(busId: String): Flow<BusLocation?>
    fun observeInstitutionBusLocations(institutionId: String): Flow<Map<String, BusLocation>>
    fun observeInstitutionDriverStatus(institutionId: String): Flow<Map<String, DriverStatus>>
    fun observeDriverStatus(driverUid: String): Flow<DriverStatus?>
    fun observeActiveTripPath(tripId: String): Flow<List<LatLngPoint>>
    /** driver_id of the server-written bus_assignments/{busId} mirror (null if missing / unreadable). */
    suspend fun busAssignmentDriver(busId: String): String?
}

interface SosRepository {
    /** Writes RTDB sos_alerts/{push}; returns the alert id. Completes when the server acknowledged. */
    suspend fun raise(driver: UserProfile, busId: String?, tripId: String?, location: LatLngPoint?, message: String): String
    fun observeInstitutionAlerts(institutionId: String): Flow<List<SosAlert>>
    suspend fun acknowledge(alert: SosAlert, byUid: String)
    suspend fun resolve(alert: SosAlert, byUid: String, note: String)
}

data class NotificationFeed(val items: List<AppNotification>, val failedSources: Int, val fromCache: Boolean)

interface NotificationRepository {
    fun observe(uid: String, institutionId: String?, storedRole: String?): Flow<NotificationFeed>
}
