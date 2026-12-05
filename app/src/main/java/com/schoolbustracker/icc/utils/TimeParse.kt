package com.schoolbustracker.icc.utils

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object TimeParse {
    private val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd")

    fun parseIso(s: String): Long? {
        for (p in patterns) {
            try {
                val f = SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }
                return f.parse(s)?.time
            } catch (_: Exception) { }
        }
        return null
    }
}
