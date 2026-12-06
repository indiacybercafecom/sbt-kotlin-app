package com.schoolbustracker.icc.domain.logic

/** Where a map include is in its loading sequence (see MapHost). */
enum class MapLoadPhase { LOADING, SLOW, READY, TILES_FAILED, INIT_FAILED }

/**
 * Timings and failure classification for map loading. The Maps SDK has no "tiles failed" callback: when the API key
 * is not authorised (Maps SDK for Android disabled, billing off, package / SHA-1 restriction) the map stays grey and
 * `onMapLoaded` never fires. So the only reliable signal is a timeout after `onMapReady`.
 */
object MapLoadPolicy {
    const val SLOW_AFTER_MS = 8_000L
    const val TIMEOUT_MS = 20_000L

    enum class Reason { OFFLINE, TILES_NOT_AUTHORISED, INIT_FAILED }

    fun failureReason(mapReady: Boolean, online: Boolean): Reason = when {
        !online -> Reason.OFFLINE
        mapReady -> Reason.TILES_NOT_AUTHORISED
        else -> Reason.INIT_FAILED
    }
}
