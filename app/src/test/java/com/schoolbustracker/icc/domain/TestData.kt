package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.Institution
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.domain.models.Stop
import com.schoolbustracker.icc.domain.models.UserProfile

object TestData {
    fun profile(
        role: String? = "driver",
        status: String? = "active",
        approval: String? = "approved",
        institutionId: String? = "inst1",
        uid: String = "u1",
    ) = UserProfile(
        uid = uid, name = "Test User", email = "t@example.com", phone = "+911234567890", role = Role.fromStored(role), rawRole = role,
        status = status, approvalStatus = approval, institutionId = institutionId, institutionType = "school",
        requestedInstitutionId = null, requestedInstitutionName = null, assignedBusId = "bus1", assignedRouteId = "r1",
        pickupStop = null, dropStop = null, studentCode = null, address = null, photoUrl = null, createdAt = null,
    )

    fun institution(status: String? = "active") = Institution("inst1", "Green Valley School", "school", status, "Pune", null, null, null)

    fun bus(status: String = "active", driverId: String? = "u1") = Bus(
        id = "bus1", registrationNumber = "MH12AB1234", busNumber = "Bus 7", capacity = 40, institutionId = "inst1", driverId = driverId,
        driverName = "Test User", driverPhone = null, routeId = "r1", routeName = "North", status = status, vehicleModel = null, updatedAt = null,
    )

    /** A straight north-south route of ~1.1 km per stop near Pune. */
    val stops = listOf(
        Stop("A", 18.500, 73.850, 0),
        Stop("B", 18.510, 73.850, 1),
        Stop("C", 18.520, 73.850, 2),
        Stop("D", 18.530, 73.850, 3),
    )

    fun route() = BusRoute("r1", "North", "inst1", "bus1", "active", stops, null)
}
