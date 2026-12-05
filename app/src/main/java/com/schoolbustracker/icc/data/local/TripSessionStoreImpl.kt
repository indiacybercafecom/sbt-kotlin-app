package com.schoolbustracker.icc.data.local

import android.content.Context
import androidx.core.content.edit
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.repositories.TripPointStore
import com.schoolbustracker.icc.domain.repositories.TripSession
import com.schoolbustracker.icc.domain.repositories.TripSessionStore
import org.json.JSONObject

object TripSessionJson {
    fun encode(s: TripSession): String = JSONObject().apply {
        put("tripId", s.tripId); put("institutionId", s.institutionId); put("busId", s.busId); put("busLabel", s.busLabel)
        put("routeId", s.routeId ?: JSONObject.NULL); put("routeName", s.routeName ?: JSONObject.NULL)
        put("driverId", s.driverId); put("driverName", s.driverName); put("startedAt", s.startedAt)
        put("distanceMeters", s.distanceMeters)
        s.lastLatitude?.let { put("lastLatitude", it) }; s.lastLongitude?.let { put("lastLongitude", it) }
    }.toString()

    fun decode(text: String?): TripSession? = try {
        if (text.isNullOrBlank()) null else JSONObject(text).let { o ->
            TripSession(
                tripId = o.getString("tripId"), institutionId = o.getString("institutionId"), busId = o.getString("busId"),
                busLabel = o.optString("busLabel"), routeId = o.optStringOrNull("routeId"), routeName = o.optStringOrNull("routeName"),
                driverId = o.getString("driverId"), driverName = o.optString("driverName"), startedAt = o.optLong("startedAt"),
                distanceMeters = o.optDouble("distanceMeters", 0.0),
                lastLatitude = if (o.has("lastLatitude")) o.getDouble("lastLatitude") else null,
                lastLongitude = if (o.has("lastLongitude")) o.getDouble("lastLongitude") else null,
            )
        }
    } catch (_: Exception) { null }

    private fun JSONObject.optStringOrNull(k: String): String? = if (isNull(k)) null else optString(k).ifBlank { null }
}

class TripSessionStoreImpl(context: Context) : TripSessionStore {
    private val prefs = context.getSharedPreferences("sbt_trip_session", Context.MODE_PRIVATE)

    @Synchronized override fun current(): TripSession? = TripSessionJson.decode(prefs.getString(KEY, null))
    @Synchronized override fun save(session: TripSession) = prefs.edit { putString(KEY, TripSessionJson.encode(session)) }
    @Synchronized override fun updateProgress(distanceMeters: Double, last: LatLngPoint) {
        val cur = current() ?: return
        save(cur.copy(distanceMeters = distanceMeters, lastLatitude = last.latitude, lastLongitude = last.longitude))
    }
    @Synchronized override fun clear() = prefs.edit { remove(KEY) }
    override fun pendingStartId(): String? = prefs.getString(KEY_PENDING, null)
    override fun setPendingStartId(id: String?) = prefs.edit { if (id == null) remove(KEY_PENDING) else putString(KEY_PENDING, id) }

    private companion object { const val KEY = "session"; const val KEY_PENDING = "pending_start_id" }
}

class TripPointStoreImpl(private val dao: TripPointDao) : TripPointStore {
    override suspend fun points(tripId: String): List<LatLngPoint> = dao.pointsFor(tripId).map { LatLngPoint(it.latitude, it.longitude) }
    override suspend fun clear(tripId: String) = dao.deleteFor(tripId)
}
