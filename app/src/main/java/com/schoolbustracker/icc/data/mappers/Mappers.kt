package com.schoolbustracker.icc.data.mappers

import com.google.firebase.Timestamp
import com.google.firebase.database.DataSnapshot
import com.google.firebase.firestore.DocumentSnapshot
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.models.AppNotification
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.DriverStatus
import com.schoolbustracker.icc.domain.models.Institution
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.domain.models.SosAlert
import com.schoolbustracker.icc.domain.models.Stop
import com.schoolbustracker.icc.domain.models.StudentAssignment
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.utils.TimeParse
import java.util.Date

/**
 * Explicit field-by-field mapping (no reflection), so R8 cannot break it and mixed timestamp
 * formats written by the website (Timestamp / millis / ISO) are all understood.
 */
internal fun anyToMillis(v: Any?): Long? = when (v) {
    null -> null
    is Timestamp -> v.toDate().time
    is Date -> v.time
    is Number -> v.toLong().let { if (it in 1..99_999_999_999L) it * 1000 else it } // seconds → ms
    is String -> TimeParse.parseIso(v) ?: v.toLongOrNull()
    else -> null
}

internal fun anyToDouble(v: Any?): Double? = when (v) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}

private fun DocumentSnapshot.s(field: String): String? = get(field)?.let { if (it is String) it.ifBlank { null } else it.toString() }
private fun DocumentSnapshot.ms(field: String): Long? = anyToMillis(get(field))
private fun DocumentSnapshot.d(field: String): Double? = anyToDouble(get(field))

@Suppress("UNCHECKED_CAST")
private fun pointOf(v: Any?): LatLngPoint? {
    val m = v as? Map<String, Any?> ?: return (v as? com.google.firebase.firestore.GeoPoint)?.let { LatLngPoint(it.latitude, it.longitude) }
    val lat = anyToDouble(m["latitude"] ?: m["lat"]); val lng = anyToDouble(m["longitude"] ?: m["lng"])
    return if (GeoMath.isValid(lat, lng)) LatLngPoint(lat!!, lng!!) else null
}

fun DocumentSnapshot.toUserProfile(): UserProfile {
    @Suppress("UNCHECKED_CAST")
    val tokens = (get("fcm_tokens") as? List<Any?>)?.filterIsInstance<String>().orEmpty()
    val raw = s("role")
    return UserProfile(
        uid = id,
        name = s("name") ?: s("full_name") ?: "",
        email = s("email") ?: "",
        phone = s("phone"),
        role = Role.fromStored(raw),
        rawRole = raw,
        status = s("status"),
        approvalStatus = s("approval_status"),
        institutionId = s("institution_id"),
        institutionType = s("institution_type"),
        requestedInstitutionId = s("requested_institution_id"),
        requestedInstitutionName = s("requested_institution_name"),
        assignedBusId = s("assigned_bus_id"),
        assignedRouteId = s("assigned_route_id"),
        pickupStop = s("pickup_stop"),
        dropStop = s("drop_stop"),
        studentCode = s("student_code"),
        address = s("address"),
        photoUrl = s("photo_url"),
        createdAt = ms("created_at"),
        fcmTokens = tokens,
    )
}

fun DocumentSnapshot.toInstitution(): Institution = Institution(
    id = id,
    name = s("name") ?: id,
    type = s("institution_type"),
    status = s("status"),
    city = s("city"),
    address = s("address"),
    email = s("email") ?: s("contact_email"),
    phone = s("phone") ?: s("contact_phone"),
)

fun DocumentSnapshot.toBus(): Bus = Bus(
    id = id,
    registrationNumber = s("registration_number") ?: "",
    busNumber = s("bus_number") ?: "",
    capacity = (get("capacity") as? Number)?.toInt() ?: s("capacity")?.toIntOrNull(),
    institutionId = s("institution_id") ?: "",
    driverId = s("driver_id"),
    driverName = s("driver_name"),
    driverPhone = s("driver_phone"),
    routeId = s("route_id"),
    routeName = s("route_name"),
    status = s("status") ?: "active",
    vehicleModel = s("vehicle_model"),
    updatedAt = ms("updated_at") ?: ms("created_at"),
)

@Suppress("UNCHECKED_CAST")
fun DocumentSnapshot.toRoute(): BusRoute {
    val stops = (get("stops") as? List<Any?>).orEmpty().mapIndexedNotNull { i, raw ->
        val m = raw as? Map<String, Any?> ?: return@mapIndexedNotNull null
        val lat = anyToDouble(m["latitude"] ?: m["lat"]) ?: return@mapIndexedNotNull null
        val lng = anyToDouble(m["longitude"] ?: m["lng"]) ?: return@mapIndexedNotNull null
        Stop(name = (m["name"] as? String).orEmpty(), latitude = lat, longitude = lng, order = (m["order"] as? Number)?.toInt() ?: i)
    }.sortedBy { it.order }
    return BusRoute(
        id = id,
        name = s("name") ?: s("route_name") ?: id,
        institutionId = s("institution_id") ?: "",
        busId = s("bus_id"),
        status = s("status") ?: "active",
        stops = stops,
        updatedAt = ms("updated_at") ?: ms("created_at"),
    )
}

@Suppress("UNCHECKED_CAST")
fun DocumentSnapshot.toTrip(): Trip = Trip(
    id = id,
    institutionId = s("institution_id") ?: "",
    busId = s("bus_id") ?: "",
    busNumber = s("bus_number"),
    driverId = s("driver_id") ?: s("driver_uid"),
    driverName = s("driver_name"),
    routeId = s("route_id"),
    routeName = s("route_name"),
    status = TripStatus.fromStored(s("status")),
    startTime = ms("start_time") ?: ms("started_at"),
    endTime = ms("end_time") ?: ms("ended_at"),
    startLocation = pointOf(get("start_location")),
    endLocation = pointOf(get("end_location")),
    lastLocationUpdate = ms("last_location_update"),
    distanceKm = d("distance"),
    tripType = s("trip_type"),
    path = (get("path") as? List<Any?>).orEmpty().mapNotNull { pointOf(it) },
)

fun DocumentSnapshot.toAssignment(): StudentAssignment = StudentAssignment(
    studentId = s("student_id") ?: id,
    studentName = s("student_name"),
    institutionId = s("institution_id") ?: "",
    busId = s("bus_id"),
    routeId = s("route_id"),
    pickupStop = s("pickup_stop") ?: s("stop"),
    dropStop = s("drop_stop"),
    status = s("status"),
    updatedAt = ms("updated_at") ?: ms("created_at"),
)

fun DocumentSnapshot.toSos(): SosAlert = SosAlert(
    id = id,
    institutionId = s("institution_id"),
    busId = s("bus_id"),
    driverId = s("driver_id"),
    driverName = s("driver_name"),
    tripId = s("trip_id"),
    latitude = d("latitude"),
    longitude = d("longitude"),
    message = s("message"),
    status = s("status") ?: "active",
    createdAt = ms("raised_at_ms") ?: ms("created_at"),
    acknowledgedAt = ms("acknowledged_at"),
    resolvedAt = ms("resolved_at"),
    resolutionNote = s("resolution_note"),
)

fun DocumentSnapshot.toNotification(): AppNotification = AppNotification(
    id = id,
    title = s("title") ?: "Notification",
    message = s("message") ?: s("body") ?: "",
    type = s("notification_type") ?: "general",
    createdAt = ms("created_at"),
    busId = s("bus_id"),
    roles = (get("roles") as? List<*>)?.filterIsInstance<String>().orEmpty(),
    userIds = (get("user_ids") as? List<*>)?.filterIsInstance<String>().orEmpty(),
)

private fun DataSnapshot.dbl(key: String): Double? = anyToDouble(child(key).value)
private fun DataSnapshot.str(key: String): String? = child(key).value?.toString()?.ifBlank { null }
private fun DataSnapshot.millis(key: String): Long? = anyToMillis(child(key).value)

fun DataSnapshot.toBusLocation(): BusLocation? {
    val lat = dbl("latitude") ?: dbl("lat"); val lng = dbl("longitude") ?: dbl("lng")
    if (!GeoMath.isValid(lat, lng)) return null
    return BusLocation(
        busId = str("bus_id") ?: key.orEmpty(),
        latitude = lat!!, longitude = lng!!,
        accuracy = dbl("accuracy"),
        speedKmh = dbl("speed")?.takeIf { it >= 0 },
        heading = dbl("heading"),
        updatedAt = millis("updated_at"),
        timestamp = millis("timestamp"),
        driverId = str("driver_id"),
        institutionId = str("institution_id"),
        tripId = str("trip_id"),
        isActive = child("is_active").value as? Boolean ?: false,
    )
}

fun DataSnapshot.toDriverStatus(): DriverStatus = DriverStatus(
    driverId = key.orEmpty(),
    online = child("online").value as? Boolean ?: false,
    status = str("status"),
    busId = str("bus_id"),
    tripId = str("trip_id"),
    updatedAt = millis("updated_at"),
)

fun DataSnapshot.activeTripPath(): List<LatLngPoint> = child("path").children.mapNotNull { p ->
    val lat = anyToDouble(p.child("latitude").value); val lng = anyToDouble(p.child("longitude").value)
    val t = anyToMillis(p.child("t").value) ?: 0L
    if (GeoMath.isValid(lat, lng)) (t to LatLngPoint(lat!!, lng!!)) else null
}.sortedBy { it.first }.map { it.second }
