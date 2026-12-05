package com.schoolbustracker.icc.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.schoolbustracker.icc.R

object NotificationChannels {
    const val TRIPS = "trips"
    const val ALERTS = "alerts"
    const val ANNOUNCEMENTS = "announcements"
    const val GENERAL = "general"
    /** Local channel for the foreground tracking notification (not used by FCM). */
    const val TRACKING = "tracking"

    fun create(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(TRIPS, context.getString(R.string.channel_trips), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_trips_desc) },
                NotificationChannel(ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_alerts_desc); enableVibration(true) },
                NotificationChannel(ANNOUNCEMENTS, context.getString(R.string.channel_announcements), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_announcements_desc) },
                NotificationChannel(GENERAL, context.getString(R.string.channel_general), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_general_desc) },
                NotificationChannel(TRACKING, context.getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = context.getString(R.string.channel_tracking_desc); setShowBadge(false) },
            ),
        )
    }

    fun forType(type: String?): String = when (type) {
        "trip", "trip_started", "trip_completed" -> TRIPS
        "sos", "alert", "emergency" -> ALERTS
        "announcement" -> ANNOUNCEMENTS
        else -> GENERAL
    }
}
