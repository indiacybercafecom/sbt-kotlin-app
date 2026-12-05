package com.schoolbustracker.icc.presentation.common

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.domain.logic.Freshness
import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.domain.models.TripStatus
import java.util.Date
import java.util.Locale

object Formatters {
    fun dateTime(context: Context, ms: Long?): String {
        if (ms == null || ms <= 0) return context.getString(R.string.dash)
        val d = Date(ms)
        return DateFormat.getMediumDateFormat(context).format(d) + ", " + DateFormat.getTimeFormat(context).format(d)
    }

    fun time(context: Context, ms: Long?): String =
        if (ms == null || ms <= 0) context.getString(R.string.dash) else DateFormat.getTimeFormat(context).format(Date(ms))

    fun relative(ms: Long?): String =
        if (ms == null || ms <= 0) "never" else DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

    fun lastUpdate(context: Context, ms: Long?): String = when (FreshnessPolicy.of(ms, System.currentTimeMillis())) {
        Freshness.UNKNOWN -> context.getString(R.string.no_location_yet)
        Freshness.LIVE -> context.getString(R.string.updated_x, relative(ms))
        Freshness.STALE -> context.getString(R.string.stale_updated_x, relative(ms))
    }

    fun distance(meters: Double?): String = when {
        meters == null -> "—"
        meters < 1000 -> "${meters.toInt()} m"
        else -> String.format(Locale.getDefault(), "%.1f km", meters / 1000.0)
    }

    fun duration(context: Context, start: Long?, end: Long?): String {
        if (start == null || end == null || end < start) return context.getString(R.string.dash)
        val min = (end - start) / 60_000
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    fun tripStatus(context: Context, s: TripStatus): String = context.getString(
        when (s) {
            TripStatus.ACTIVE -> R.string.trip_active
            TripStatus.COMPLETED -> R.string.trip_completed
            TripStatus.CANCELLED -> R.string.trip_cancelled
            TripStatus.SCHEDULED -> R.string.trip_scheduled
            TripStatus.UNKNOWN -> R.string.trip_unknown
        },
    )

    fun statusLabel(raw: String?): String = raw?.replace('_', ' ')?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: "—"

    fun statusColor(context: Context, raw: String?): Int = context.getColor(
        when (raw?.lowercase()) {
            "active", "approved", "online", "live", "resolved", "completed" -> R.color.sbt_success
            "inactive", "offline", "cancelled" -> R.color.sbt_text_secondary
            "maintenance", "pending", "acknowledged", "stale" -> R.color.sbt_warning
            "suspended", "rejected", "sos" -> R.color.sbt_danger
            else -> R.color.sbt_text_secondary
        },
    )
}
