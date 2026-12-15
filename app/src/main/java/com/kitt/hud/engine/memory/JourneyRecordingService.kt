package com.kitt.hud.engine.memory

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kitt.hud.KittCockpitApplication
import com.kitt.hud.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Foreground location service that keeps continuous GPS journey recording alive while
 * switching between K.I.T.T. screens, during OBD-II disconnections, or while Google Maps
 * is in the foreground.
 */
class JourneyRecordingService : Service(), LocationListener {

    private var locationManager: LocationManager? = null
    private var isListeningLocation = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationUpdateJob: Job? = null

    private val controller: JourneyRecordingController?
        get() = (application as? KittCockpitApplication)?.journeyRecordingController

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopLocationUpdates()
            controller?.setServiceRunning(false)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(distanceMiles = 0.0, elapsedSec = 0L, points = 0)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            controller?.setServiceRunning(true)
        }.onFailure { err ->
            controller?.setServiceRunning(false, "Foreground service start failed: ${err.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        startLocationUpdates()
        startNotificationUpdater()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (isListeningLocation) return
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            controller?.reportError("Location permission missing for background trip logging")
            return
        }

        val lm = locationManager ?: return
        runCatching {
            if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1_000L,
                    0f,
                    this,
                    Looper.getMainLooper()
                )
                isListeningLocation = true
            } else if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    2_000L,
                    0f,
                    this,
                    Looper.getMainLooper()
                )
                isListeningLocation = true
            }
        }.onFailure { err ->
            controller?.reportError("GPS listener failed: ${err.message}")
        }
    }

    private fun stopLocationUpdates() {
        if (isListeningLocation) {
            runCatching { locationManager?.removeUpdates(this) }
            isListeningLocation = false
        }
    }

    private fun startNotificationUpdater() {
        notificationUpdateJob?.cancel()
        notificationUpdateJob = serviceScope.launch {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            while (isActive) {
                delay(5_000L)
                val active = controller?.activeJourney?.value ?: continue
                if (!active.isRecordingJourney) {
                    stopSelf()
                    break
                }
                val notif = buildNotification(
                    distanceMiles = active.distanceMiles,
                    elapsedSec = active.elapsedSec,
                    points = active.samplesLogged
                )
                runCatching { nm?.notify(NOTIFICATION_ID, notif) }
            }
        }
    }

    override fun onLocationChanged(location: Location) {
        controller?.onLocationUpdate(location)
    }

    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            controller?.reportError("GPS provider disabled during journey recording")
        }
    }

    override fun onProviderEnabled(provider: String) = Unit

    @Deprecated("Deprecated in Android API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onDestroy() {
        notificationUpdateJob?.cancel()
        stopLocationUpdates()
        controller?.setServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "K.I.T.T. Journey Recording",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active GPS journey tracking notification"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(distanceMiles: Double, elapsedSec: Long, points: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 0, openIntent, pendingFlags)

        val min = elapsedSec / 60
        val sec = elapsedSec % 60
        val contentText = String.format(
            Locale.US,
            "%.2f mi • %02dm %02ds • %d GPS pts",
            distanceMiles,
            min,
            sec,
            points
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("K.I.T.T. Journey Recording Active")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.kitt.hud.engine.memory.ACTION_START_JOURNEY"
        const val ACTION_STOP = "com.kitt.hud.engine.memory.ACTION_STOP_JOURNEY"
        const val CHANNEL_ID = "kitt_journey_recording_channel"
        const val NOTIFICATION_ID = 6014
    }
}
