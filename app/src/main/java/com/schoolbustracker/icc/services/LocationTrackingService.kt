package com.schoolbustracker.icc.services

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.data.local.TripPointEntity
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.logic.FixDecision
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.logic.GpsFix
import com.schoolbustracker.icc.domain.logic.LocationFilter
import com.schoolbustracker.icc.domain.logic.PathSamplingPolicy
import com.schoolbustracker.icc.domain.repositories.TripSession
import com.schoolbustracker.icc.notifications.DeepLink
import com.schoolbustracker.icc.notifications.NotificationChannels
import com.schoolbustracker.icc.presentation.driver.DriverActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Foreground service (type=location) that runs only during an active trip. Uses the Fused Location
 * Provider (~5 s / 10 m), drops fixes worse than [LocationFilter.MAX_ACCURACY_M], and writes
 * bus_locations / active_trips / driver_status. No wake locks, no polling.
 */
class LocationTrackingService : LifecycleService() {

    private lateinit var fused: FusedLocationProviderClient
    private val filter = LocationFilter()
    private val pathPolicy = PathSamplingPolicy()
    private var session: TripSession? = null
    private var updatesActive = false
    private var lastSent: GpsFix? = null
    private var lastPath: GpsFix? = null
    private var lastTripTouch = 0L
    private var distance = 0.0
    private var connectedJob: Job? = null

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.locations.forEach(::handle) }
        override fun onLocationAvailability(availability: LocationAvailability) {
            if (!availability.isLocationAvailable) TrackingState.update { it.copy(status = UploadStatus.LOCATION_UNAVAILABLE) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) { stopTracking(); return START_NOT_STICKY }

        val s = appContainer.tripSessionStore.current()
        if (s == null) { stopTracking(); return START_NOT_STICKY }
        if (!hasLocationPermission()) {
            TrackingState.update { it.copy(running = false, status = UploadStatus.PERMISSION_MISSING) }
            stopTracking(); return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(s),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            // Android 12+ refuses to start a location FGS from the background (e.g. sticky restart):
            // the driver sees "Resume trip" in the app instead. We never claim tracking continues.
            TrackingState.update { it.copy(running = false, status = UploadStatus.STOPPED, error = e.message) }
            stopSelf(); return START_NOT_STICKY
        }
        if (session?.tripId != s.tripId) {
            session = s
            distance = s.distanceMeters
            lastSent = null; lastPath = null
        }
        if (!updatesActive) startUpdates(s)
        return START_STICKY
    }

    private fun startUpdates(s: TripSession) {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LocationFilter.UPDATE_INTERVAL_MS)
            .setMinUpdateDistanceMeters(LocationFilter.MIN_UPDATE_DISTANCE_M)
            .setMinUpdateIntervalMillis(LocationFilter.UPDATE_INTERVAL_MS / 2)
            .setWaitForAccurateLocation(false)
            .build()
        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
            updatesActive = true
            TrackingState.update { it.copy(running = true, tripId = s.tripId, status = UploadStatus.WAITING_FOR_GPS, distanceMeters = distance, error = null) }
        } catch (e: SecurityException) {
            TrackingState.update { it.copy(running = false, status = UploadStatus.PERMISSION_MISSING) }
            stopTracking(); return
        }
        val remote = appContainer.trackingRemote
        // One `.info/connected` listener per running trip: a repeated start used to add another one each time.
        connectedJob?.cancel()
        connectedJob = lifecycleScope.launch {
            appContainer.liveRepository.observeConnected().collect { connected ->
                if (connected) session?.let { cur -> remote.markOnTrip(cur) } // re-arm onDisconnect after reconnect
                TrackingState.update {
                    it.copy(
                        connected = connected,
                        status = when {
                            !connected && it.status == UploadStatus.LIVE -> UploadStatus.OFFLINE_QUEUED
                            connected && it.status == UploadStatus.OFFLINE_QUEUED -> UploadStatus.LIVE
                            else -> it.status
                        },
                    )
                }
            }
        }
    }

    private fun handle(loc: Location) {
        val s = session ?: return
        val fix = GpsFix(
            latitude = loc.latitude, longitude = loc.longitude,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
            speedMps = if (loc.hasSpeed()) loc.speed else null,
            bearingDeg = if (loc.hasBearing()) loc.bearing else null,
            timeMs = loc.time,
        )
        when (filter.evaluate(fix, lastSent)) {
            FixDecision.REJECT_INACCURATE -> {
                TrackingState.update { it.copy(status = UploadStatus.POOR_GPS, lastAccuracyM = fix.accuracyM) }
                return
            }
            FixDecision.REJECT_INVALID, FixDecision.REJECT_STALE, FixDecision.SKIP_INSIGNIFICANT -> return
            FixDecision.ACCEPT -> Unit
        }
        lastSent?.let { distance += GeoMath.distanceMeters(it.point, fix.point) }
        lastSent = fix
        val c = appContainer
        c.trackingRemote.publishLocation(s, fix, filter.speedKmh(fix), fix.bearingDeg)
            .addOnSuccessListener {
                TrackingState.update { st -> st.copy(status = UploadStatus.LIVE, lastUploadAt = System.currentTimeMillis(), error = null) }
            }
            .addOnFailureListener { e ->
                TrackingState.update { st -> st.copy(status = UploadStatus.UPLOAD_DENIED, error = e.message) }
            }
        TrackingState.update {
            it.copy(
                lastFix = fix, lastAccuracyM = fix.accuracyM, distanceMeters = distance,
                status = when {
                    !it.connected -> UploadStatus.OFFLINE_QUEUED
                    it.status == UploadStatus.LIVE || it.status == UploadStatus.UPLOAD_DENIED -> it.status
                    else -> UploadStatus.UPLOADING
                },
            )
        }
        if (pathPolicy.shouldAppend(fix, lastPath)) { c.trackingRemote.appendPath(s, fix); lastPath = fix }
        val now = System.currentTimeMillis()
        if (now - lastTripTouch > 60_000) { c.tripRepository.touchLastLocation(s.tripId, fix.timeMs); lastTripTouch = now }
        c.tripSessionStore.updateProgress(distance, fix.point)
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { c.database.tripPointDao().insert(TripPointEntity(tripId = s.tripId, latitude = fix.latitude, longitude = fix.longitude, timeMs = fix.timeMs)) }
        }
    }

    private fun stopTracking() {
        if (updatesActive) fused.removeLocationUpdates(callback)
        updatesActive = false
        connectedJob?.cancel(); connectedJob = null
        session = null
        TrackingState.update { it.copy(running = false, status = UploadStatus.STOPPED) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (updatesActive) fused.removeLocationUpdates(callback)
        updatesActive = false
        connectedJob?.cancel(); connectedJob = null
        TrackingState.update { it.copy(running = false) }
        super.onDestroy()
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun buildNotification(s: TripSession): Notification {
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, DriverActivity::class.java).putExtra(DeepLink.EXTRA_OPEN_TRIP, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // "End trip" opens the app with a confirmation dialog: ending is never a one-tap accident.
        val end = PendingIntent.getActivity(
            this, 2,
            Intent(this, DriverActivity::class.java).putExtra(DeepLink.EXTRA_CONFIRM_END_TRIP, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, NotificationChannels.TRACKING)
            .setSmallIcon(R.drawable.ic_stat_sbt)
            .setContentTitle(getString(R.string.tracking_notification_title, s.busLabel))
            .setContentText(getString(R.string.tracking_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(R.drawable.ic_stop, getString(R.string.end_trip), end)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.schoolbustracker.icc.action.STOP_TRACKING"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, LocationTrackingService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LocationTrackingService::class.java).setAction(ACTION_STOP))
        }
    }
}
