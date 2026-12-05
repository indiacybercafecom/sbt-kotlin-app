package com.schoolbustracker.icc.domain.logic

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Client-generated idempotent trip ids: `${busId}_${yyyyMMddHHmm}` (contract). */
object TripIds {
    fun create(busId: String, nowMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val f = SimpleDateFormat("yyyyMMddHHmm", Locale.US).apply { this.timeZone = timeZone }
        return "${sanitize(busId)}_${f.format(Date(nowMs))}"
    }

    /** Alternative id when the minute-based id is already taken by a finished trip. */
    fun withSuffix(base: String, nowMs: Long): String = "${base}_${(nowMs / 1000) % 60}"

    private fun sanitize(id: String) = id.replace(Regex("[/.#$\\[\\]]"), "-")
}
