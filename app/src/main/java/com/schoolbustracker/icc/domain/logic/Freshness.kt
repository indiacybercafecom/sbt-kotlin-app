package com.schoolbustracker.icc.domain.logic

enum class Freshness { LIVE, STALE, UNKNOWN }

object FreshnessPolicy {
    /** A bus location older than this is shown as stale, never as current (PRD §14). */
    const val STALE_AFTER_MS = 2 * 60_000L

    fun of(lastUpdateMs: Long?, nowMs: Long, staleAfterMs: Long = STALE_AFTER_MS): Freshness = when {
        lastUpdateMs == null || lastUpdateMs <= 0 -> Freshness.UNKNOWN
        nowMs - lastUpdateMs > staleAfterMs -> Freshness.STALE
        else -> Freshness.LIVE
    }

    /** "just now", "5 min ago", "3 h ago", "2 d ago". */
    fun relative(lastUpdateMs: Long?, nowMs: Long): String {
        if (lastUpdateMs == null || lastUpdateMs <= 0) return "never"
        val diff = (nowMs - lastUpdateMs).coerceAtLeast(0)
        val min = diff / 60_000
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 60 * 24 -> "${min / 60} h ago"
            else -> "${min / (60 * 24)} d ago"
        }
    }
}
