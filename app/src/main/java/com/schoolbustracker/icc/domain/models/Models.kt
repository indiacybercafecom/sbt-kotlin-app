package com.schoolbustracker.icc.domain.models

/** Operational roles. Stored values follow SHARED_CONTRACT_ANDROID.md (Department is stored as "school"). */
enum class Role(val label: String) {
    DEPARTMENT("Department"), DRIVER("Driver"), STUDENT("Student"), USER("Registration"), ADMIN("Main Admin"), UNKNOWN("Unknown");

    companion object {
        fun fromStored(value: String?): Role = when (value?.trim()?.lowercase()) {
            "school", "department" -> DEPARTMENT
            "driver" -> DRIVER
            "student" -> STUDENT
            "user" -> USER
            "admin" -> ADMIN
            else -> UNKNOWN
        }
    }
}

data class LatLngPoint(val latitude: Double, val longitude: Double)

data class UserProfile(
    val uid: String,
    val name: String,
    val email: String,
    val phone: String?,
    val role: Role,
    val rawRole: String?,
    val status: String?,
    val approvalStatus: String?,
    val institutionId: String?,
    val institutionType: String?,
    val requestedInstitutionId: String?,
    val requestedInstitutionName: String?,
    val assignedBusId: String?,
    val assignedRouteId: String?,
    val pickupStop: String?,
    val dropStop: String?,
    val studentCode: String?,
    val address: String?,
    val photoUrl: String?,
    val createdAt: Long?,
    val fcmTokens: List<String> = emptyList(),
) {
    val displayName: String get() = name.ifBlank { email.ifBlank { uid } }
}

data class Institution(
    val id: String,
    val name: String,
    val type: String?,
    val status: String?,
    val city: String?,
    val address: String?,
    val email: String?,
    val phone: String?,
) {
    val typeLabel: String get() = if (type.equals("college", true)) "College" else "School"
}

data class PublicInstitution(val id: String, val name: String, val type: String, val city: String) {
    override fun toString(): String = if (city.isBlank()) name else "$name, $city"
}

data class Bus(
    val id: String,
    val registrationNumber: String,
    val busNumber: String,
    val capacity: Int?,
    val institutionId: String,
    val driverId: String?,
    val driverName: String?,
    val driverPhone: String?,
    val routeId: String?,
    val routeName: String?,
    val status: String,
    val vehicleModel: String?,
    val updatedAt: Long?,
) {
    val label: String get() = busNumber.ifBlank { registrationNumber.ifBlank { id } }
}

data class Stop(val name: String, val latitude: Double, val longitude: Double, val order: Int) {
    val point: LatLngPoint get() = LatLngPoint(latitude, longitude)
}

data class BusRoute(
    val id: String,
    val name: String,
    val institutionId: String,
    val busId: String?,
    val status: String,
    val stops: List<Stop>,
    val updatedAt: Long?,
)

enum class TripStatus(val stored: String) {
    ACTIVE("active"), COMPLETED("completed"), CANCELLED("cancelled"), SCHEDULED("scheduled"), UNKNOWN("unknown");

    companion object {
        /** Legacy values started/ongoing/ended are understood as active/completed (FIREBASE_SCHEMA.md). */
        fun fromStored(value: String?): TripStatus = when (value?.lowercase()) {
            "active", "started", "ongoing" -> ACTIVE
            "completed", "ended" -> COMPLETED
            "cancelled", "canceled" -> CANCELLED
            "scheduled" -> SCHEDULED
            else -> UNKNOWN
        }
    }
}

data class Trip(
    val id: String,
    val institutionId: String,
    val busId: String,
    val busNumber: String?,
    val driverId: String?,
    val driverName: String?,
    val routeId: String?,
    val routeName: String?,
    val status: TripStatus,
    val startTime: Long?,
    val endTime: Long?,
    val startLocation: LatLngPoint?,
    val endLocation: LatLngPoint?,
    val lastLocationUpdate: Long?,
    val distanceKm: Double?,
    val tripType: String?,
    val path: List<LatLngPoint>,
)

data class BusLocation(
    val busId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double?,
    val speedKmh: Double?,
    val heading: Double?,
    val updatedAt: Long?,
    val timestamp: Long?,
    val driverId: String?,
    val institutionId: String?,
    val tripId: String?,
    val isActive: Boolean,
) {
    val point: LatLngPoint get() = LatLngPoint(latitude, longitude)
    val lastUpdate: Long? get() = updatedAt ?: timestamp
}

data class DriverStatus(
    val driverId: String,
    val online: Boolean,
    val status: String?,
    val busId: String?,
    val tripId: String?,
    val updatedAt: Long?,
)

data class StudentAssignment(
    val studentId: String,
    val studentName: String?,
    val institutionId: String,
    val busId: String?,
    val routeId: String?,
    val pickupStop: String?,
    val dropStop: String?,
    val status: String?,
    val updatedAt: Long?,
)

data class SosAlert(
    val id: String,
    val institutionId: String?,
    val busId: String?,
    val driverId: String?,
    val driverName: String?,
    val tripId: String?,
    val latitude: Double?,
    val longitude: Double?,
    val message: String?,
    val status: String,
    val createdAt: Long?,
    val acknowledgedAt: Long?,
    val resolvedAt: Long?,
    val resolutionNote: String?,
)

data class AppNotification(
    val id: String,
    val title: String,
    val message: String,
    val type: String,
    val createdAt: Long?,
    val busId: String? = null,
    /** Delivery roles (`roles[]`); empty = everyone the record was addressed to. */
    val roles: List<String> = emptyList(),
    val userIds: List<String> = emptyList(),
)

/** A member of the department's institution (driver, student) or a pending registration. */
data class Member(
    val profile: UserProfile,
    val status: String,
)

data class DepartmentStats(
    val students: Int = 0,
    val drivers: Int = 0,
    val buses: Int = 0,
    val routes: Int = 0,
    val activeTrips: Int = 0,
    val busesOnline: Int = 0,
    val pendingRequests: Int = 0,
    val activeSos: Int = 0,
)
