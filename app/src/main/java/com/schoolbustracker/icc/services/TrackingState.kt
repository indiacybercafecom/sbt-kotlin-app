package com.schoolbustracker.icc.services

import com.schoolbustracker.icc.domain.logic.GpsFix
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class UploadStatus {
    IDLE,
    WAITING_FOR_GPS,
    UPLOADING,
    LIVE,
    POOR_GPS,
    LOCATION_UNAVAILABLE,
    OFFLINE_QUEUED,
    UPLOAD_DENIED,
    PERMISSION_MISSING,
    STOPPED,
}

data class TrackingSnapshot(
    val running: Boolean = false,
    val tripId: String? = null,
    val status: UploadStatus = UploadStatus.IDLE,
    val lastFix: GpsFix? = null,
    val lastUploadAt: Long? = null,
    val lastAccuracyM: Float? = null,
    val connected: Boolean = true,
    val distanceMeters: Double = 0.0,
    val error: String? = null,
)

/** Process-wide state published by [LocationTrackingService] for the driver UI. */
object TrackingState {
    private val _state = MutableStateFlow(TrackingSnapshot())
    val state: StateFlow<TrackingSnapshot> = _state.asStateFlow()
    fun update(block: (TrackingSnapshot) -> TrackingSnapshot) = _state.update(block)
    fun reset() { _state.value = TrackingSnapshot() }
}
