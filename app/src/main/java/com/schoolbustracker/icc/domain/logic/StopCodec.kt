package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.Stop

/** Compact text encoding of stops for the offline cache (no JSON dependency, testable on the JVM). */
object StopCodec {
    fun encode(stops: List<Stop>): String = stops.joinToString(";") {
        listOf(escape(it.name), it.latitude.toString(), it.longitude.toString(), it.order.toString()).joinToString("|")
    }

    fun decode(text: String?): List<Stop> {
        if (text.isNullOrBlank()) return emptyList()
        return splitUnescaped(text, ';').mapNotNull { part ->
            val f = splitUnescaped(part, '|')
            if (f.size != 4) return@mapNotNull null
            val lat = f[1].toDoubleOrNull() ?: return@mapNotNull null
            val lng = f[2].toDoubleOrNull() ?: return@mapNotNull null
            Stop(unescape(f[0]), lat, lng, f[3].toIntOrNull() ?: 0)
        }
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("|", "\\p").replace(";", "\\s")
    private fun unescape(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                out.append(when (s[i + 1]) { 'p' -> '|'; 's' -> ';'; else -> s[i + 1] }); i += 2
            } else { out.append(c); i++ }
        }
        return out.toString()
    }
    private fun splitUnescaped(s: String, sep: Char): List<String> {
        val parts = mutableListOf<String>(); val cur = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { cur.append(c).append(s[i + 1]); i += 2; continue }
            if (c == sep) { parts += cur.toString(); cur.clear() } else cur.append(c)
            i++
        }
        parts += cur.toString()
        return parts
    }
}
