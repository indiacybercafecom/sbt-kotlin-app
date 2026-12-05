package com.schoolbustracker.icc.notifications

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.presentation.MainActivity
import kotlinx.coroutines.launch

class SbtMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        val c = applicationContext.appContainer
        c.appScope.launch { c.pushTokens.onNewToken(token) }
    }

    /** Foreground messages (and data-only messages in background) are shown here, de-duplicated by id. */
    override fun onMessageReceived(message: RemoteMessage) {
        val payload = message.data
        val type = payload[DeepLink.KEY_TYPE] ?: "general"
        val title = message.notification?.title ?: payload["title"] ?: getString(R.string.app_name)
        val body = message.notification?.body ?: payload["body"] ?: payload["message"] ?: return
        val dedupeKey = payload["notification_id"] ?: payload["alert_id"] ?: payload["trip_id"]?.let { "$type:$it" } ?: message.messageId ?: "$title|$body"
        if (!Dedupe.firstTime(dedupeKey)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            payload.forEach { (k, v) -> putExtra(k, v) }
        }
        val pi = PendingIntent.getActivity(this, dedupeKey.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val channel = message.notification?.channelId ?: NotificationChannels.forType(type)
        val n = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_stat_sbt)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(if (channel == NotificationChannels.ALERTS) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (type == "sos") NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(this).notify(dedupeKey.hashCode(), n)
    }

    private object Dedupe {
        private val seen = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 100
        }
        @Synchronized fun firstTime(key: String): Boolean = seen.put(key, System.currentTimeMillis()) == null
    }
}
