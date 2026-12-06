package com.schoolbustracker.icc.data.repositories

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.functions.FirebaseFunctions
import com.schoolbustracker.icc.data.mappers.toAssignment
import com.schoolbustracker.icc.data.mappers.toUserProfile
import com.schoolbustracker.icc.data.remote.snapshots
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.StudentAssignment
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.domain.repositories.MemberRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class MemberRepositoryImpl(
    private val db: FirebaseFirestore,
    private val functions: FirebaseFunctions,
) : MemberRepository {
    private val users get() = db.collection("users")
    private val assignments get() = db.collection("student_assignments")

    override fun observeMembers(institutionId: String, role: String): Flow<List<UserProfile>> =
        users.whereEqualTo("institution_id", institutionId).whereEqualTo("role", role).snapshots()
            .map { s -> s.documents.map { it.toUserProfile() }.sortedBy { it.displayName.lowercase() } }
            .flowOn(Dispatchers.Default)

    override fun observeAllMembers(institutionId: String): Flow<List<UserProfile>> =
        users.whereEqualTo("institution_id", institutionId).snapshots()
            .map { s -> s.documents.map { it.toUserProfile() } }
            .flowOn(Dispatchers.Default)

    override fun observeMember(uid: String): Flow<UserProfile?> =
        users.document(uid).snapshots().map { if (it.exists()) it.toUserProfile() else null }

    /** Pending self-registrations that asked to join this institution (rule-provable query). */
    override fun observePendingRegistrations(institutionId: String): Flow<List<UserProfile>> =
        users.whereEqualTo("requested_institution_id", institutionId).whereEqualTo("role", "user").snapshots()
            .map { s ->
                s.documents.map { it.toUserProfile() }
                    .filter { (it.approvalStatus ?: "pending") == "pending" }
                    .sortedByDescending { it.createdAt ?: 0L }
            }
            .flowOn(Dispatchers.Default)

    override fun observeAssignment(studentUid: String): Flow<StudentAssignment?> =
        assignments.document(studentUid).snapshots().map { if (it.exists()) it.toAssignment() else null }

    override suspend fun getAssignment(studentUid: String): StudentAssignment? =
        runCatching { assignments.document(studentUid).get().await() }.getOrNull()
            ?.let { if (it.exists()) it.toAssignment() else null }

    /** One batch: student_assignments/{uid} (doc id = uid → no duplicates) + the student's user doc. */
    override suspend fun assignStudent(
        institutionId: String, student: UserProfile, bus: Bus, route: BusRoute?, pickupStop: String?, dropStop: String?,
    ) {
        val existing = getAssignment(student.uid)
        val now = FieldValue.serverTimestamp()
        val pickupIdx = route?.stops?.sortedBy { it.order }?.indexOfFirst { it.name == pickupStop }?.takeIf { it >= 0 }
        val data = hashMapOf<String, Any?>(
            "student_id" to student.uid,
            "student_name" to student.displayName,
            "institution_id" to institutionId,
            "bus_id" to bus.id,
            "route_id" to route?.id,
            "pickup_stop" to pickupStop,
            "drop_stop" to dropStop,
            "status" to "active",
            "updated_at" to now,
        )
        if (existing == null) data["created_at"] = now
        val batch = db.batch()
        batch.set(assignments.document(student.uid), data, SetOptions.merge())
        batch.update(
            users.document(student.uid),
            mapOf(
                "assigned_bus_id" to bus.id, "assigned_route_id" to route?.id,
                "pickup_stop" to pickupStop, "drop_stop" to dropStop, "pickup_stop_index" to pickupIdx,
                "updated_at" to now,
            ),
        )
        batch.commit().await()
    }

    override suspend fun clearStudentAssignment(institutionId: String, student: UserProfile) {
        val now = FieldValue.serverTimestamp()
        val batch = db.batch()
        batch.set(
            assignments.document(student.uid),
            mapOf(
                "student_id" to student.uid, "institution_id" to institutionId, "bus_id" to null, "route_id" to null,
                "pickup_stop" to null, "drop_stop" to null, "status" to "inactive", "updated_at" to now,
            ),
            SetOptions.merge(),
        )
        batch.update(
            users.document(student.uid),
            mapOf(
                "assigned_bus_id" to null, "assigned_route_id" to null, "pickup_stop" to null, "drop_stop" to null,
                "pickup_stop_index" to null, "updated_at" to now,
            ),
        )
        batch.commit().await()
    }

    override suspend fun approve(uid: String, role: String) {
        functions.getHttpsCallable("departmentApproveUser").call(hashMapOf("uid" to uid, "role" to role)).await()
    }

    override suspend fun reject(uid: String) {
        functions.getHttpsCallable("departmentRejectUser").call(hashMapOf("uid" to uid)).await()
    }

    override suspend fun setStatus(uid: String, status: String) {
        functions.getHttpsCallable("departmentSetUserStatus").call(hashMapOf("uid" to uid, "status" to status)).await()
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun sendInstitutionNotification(title: String, message: String, type: String, roles: List<String>, busId: String?): Int {
        val payload = hashMapOf<String, Any>(
            "title" to title.trim(), "message" to message.trim(), "notification_type" to type, "roles" to roles,
        )
        if (!busId.isNullOrBlank()) payload["bus_id"] = busId
        val res = functions.getHttpsCallable("sendInstitutionNotification").call(payload).await()
        return ((res.getData() as? Map<String, Any?>)?.get("recipient_count") as? Number)?.toInt() ?: 0
    }
}
