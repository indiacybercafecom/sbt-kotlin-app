package com.schoolbustracker.icc.data.local

import android.content.Context
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.repositories.PendingOps
import com.schoolbustracker.icc.domain.repositories.TripSession
import com.schoolbustracker.icc.domain.repositories.UserDataCache
import com.schoolbustracker.icc.workers.SyncScheduler
import org.json.JSONArray
import org.json.JSONObject

class PendingOpsImpl(private val context: Context, private val dao: PendingOpDao) : PendingOps {
    override suspend fun enqueueEndTrip(session: TripSession, distanceKm: Double, end: LatLngPoint?, path: List<LatLngPoint>) {
        if (dao.count(session.driverId, PendingOpEntity.TYPE_END_TRIP, session.tripId) == 0) {
            dao.insert(
                PendingOpEntity(
                    ownerUid = session.driverId, type = PendingOpEntity.TYPE_END_TRIP, targetId = session.tripId,
                    payload = encode(session, distanceKm, end, path), createdAt = System.currentTimeMillis(),
                ),
            )
        }
        SyncScheduler.scheduleFinalize(context)
    }

    companion object {
        fun encode(session: TripSession, distanceKm: Double, end: LatLngPoint?, path: List<LatLngPoint>): String = JSONObject().apply {
            put("session", TripSessionJson.encode(session))
            put("distanceKm", distanceKm)
            end?.let { put("endLat", it.latitude); put("endLng", it.longitude) }
            put("path", JSONArray().apply { path.forEach { put(JSONArray().put(it.latitude).put(it.longitude)) } })
        }.toString()

        data class Decoded(val session: TripSession, val distanceKm: Double, val end: LatLngPoint?, val path: List<LatLngPoint>)

        fun decode(text: String): Decoded? = try {
            val o = JSONObject(text)
            val s = TripSessionJson.decode(o.getString("session")) ?: throw IllegalStateException()
            val arr = o.optJSONArray("path") ?: JSONArray()
            val path = (0 until arr.length()).map { i -> arr.getJSONArray(i).let { LatLngPoint(it.getDouble(0), it.getDouble(1)) } }
            val end = if (o.has("endLat")) LatLngPoint(o.getDouble("endLat"), o.getDouble("endLng")) else null
            Decoded(s, o.optDouble("distanceKm", 0.0), end, path)
        } catch (_: Exception) { null }
    }
}

class UserDataCacheImpl(private val db: SbtDatabase) : UserDataCache {
    override suspend fun clearAll() {
        db.cacheDao().clearAssignments()
        db.cacheDao().clearAllNotifications()
        db.cacheDao().clearAllTrips()
    }
}
