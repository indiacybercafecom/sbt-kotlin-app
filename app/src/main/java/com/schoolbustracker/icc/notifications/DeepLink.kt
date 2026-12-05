package com.schoolbustracker.icc.notifications

import android.content.Intent
import android.os.Bundle

/** FCM data payload keys sent by the backend (contract) and how they map to in-app destinations. */
object DeepLink {
    const val KEY_TYPE = "type"
    const val KEY_TRIP_ID = "trip_id"
    const val KEY_BUS_ID = "bus_id"
    const val KEY_ALERT_ID = "alert_id"
    const val KEY_NOTIFICATION_ID = "notification_id"
    const val EXTRA_CONFIRM_END_TRIP = "sbt_confirm_end_trip"
    const val EXTRA_OPEN_TRIP = "sbt_open_active_trip"

    enum class Target { TRIP, SOS, NOTIFICATIONS, REGISTRATIONS, HOME }

    fun targetFor(type: String?): Target? = when (type) {
        null, "" -> null
        "trip", "trip_started", "trip_completed" -> Target.TRIP
        "sos", "emergency" -> Target.SOS
        "announcement", "alert", "general" -> Target.NOTIFICATIONS
        "registration" -> Target.REGISTRATIONS
        "assignment" -> Target.HOME
        else -> Target.NOTIFICATIONS
    }

    /** Copies only the known keys, so a deep link survives hand-off from MainActivity to a role activity. */
    fun extract(intent: Intent?): Bundle? {
        val ex = intent?.extras ?: return null
        val out = Bundle()
        listOf(KEY_TYPE, KEY_TRIP_ID, KEY_BUS_ID, KEY_ALERT_ID, KEY_NOTIFICATION_ID).forEach { k -> ex.getString(k)?.let { out.putString(k, it) } }
        if (ex.getBoolean(EXTRA_CONFIRM_END_TRIP, false)) out.putBoolean(EXTRA_CONFIRM_END_TRIP, true)
        if (ex.getBoolean(EXTRA_OPEN_TRIP, false)) out.putBoolean(EXTRA_OPEN_TRIP, true)
        return if (out.isEmpty) null else out
    }
}
