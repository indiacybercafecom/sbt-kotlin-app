package com.schoolbustracker.icc.data.repositories

import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.schoolbustracker.icc.data.mappers.toSos
import com.schoolbustracker.icc.data.remote.snapshots
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.SosAlert
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.domain.repositories.SosRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class SosRepositoryImpl(private val rtdb: FirebaseDatabase, private val db: FirebaseFirestore) : SosRepository {

    override suspend fun raise(driver: UserProfile, busId: String?, tripId: String?, location: LatLngPoint?, message: String): String {
        val ref = rtdb.getReference("sos_alerts").push()
        val id = ref.key ?: error("Could not create alert id")
        val data = hashMapOf<String, Any?>(
            "alert_id" to id,
            "driver_id" to driver.uid,
            "driver_name" to driver.displayName,
            "bus_id" to busId,
            "institution_id" to driver.institutionId,
            "trip_id" to tripId,
            "latitude" to location?.latitude,
            "longitude" to location?.longitude,
            "message" to message.trim().ifBlank { "SOS raised by driver" },
            "status" to "active",
            "created_at" to ServerValue.TIMESTAMP,
        ).filterValues { it != null }
        ref.setValue(data).await()
        return id
    }

    override fun observeInstitutionAlerts(institutionId: String): Flow<List<SosAlert>> =
        db.collection("sos_alerts").whereEqualTo("institution_id", institutionId).limit(200).snapshots()
            .map { s -> s.documents.map { it.toSos() }.sortedByDescending { it.createdAt ?: 0L } }

    override suspend fun acknowledge(alert: SosAlert, byUid: String) {
        db.collection("sos_alerts").document(alert.id).update(
            mapOf(
                "status" to "acknowledged", "acknowledged_at" to FieldValue.serverTimestamp(), "acknowledged_by" to byUid,
                "updated_at" to FieldValue.serverTimestamp(),
            ),
        ).await()
        mirror(alert.id, mapOf("status" to "acknowledged", "acknowledged_at" to ServerValue.TIMESTAMP, "acknowledged_by" to byUid))
    }

    override suspend fun resolve(alert: SosAlert, byUid: String, note: String) {
        db.collection("sos_alerts").document(alert.id).update(
            mapOf(
                "status" to "resolved", "resolved_at" to FieldValue.serverTimestamp(), "resolved_by" to byUid,
                "resolution_note" to note.trim(), "updated_at" to FieldValue.serverTimestamp(),
            ),
        ).await()
        mirror(alert.id, mapOf("status" to "resolved", "resolved_at" to ServerValue.TIMESTAMP, "resolved_by" to byUid, "resolution_note" to note.trim()))
    }

    /** Best effort: keep the live RTDB node's status in sync (it may not exist for older alerts). */
    private fun mirror(id: String, values: Map<String, Any>) {
        rtdb.getReference("sos_alerts").child(id).updateChildren(values)
    }
}
