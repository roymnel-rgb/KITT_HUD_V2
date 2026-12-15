package com.kitt.hud.engine.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.GpsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class GpsAndCompassEngine(private val context: Context) : LocationListener, SensorEventListener {

    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val _gpsState = MutableStateFlow(GpsState())
    val gpsState: StateFlow<GpsState> = _gpsState.asStateFlow()

    private val _compassState = MutableStateFlow(CompassState())
    val compassState: StateFlow<CompassState> = _compassState.asStateFlow()

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravity = false
    private var hasGeo = false
    private var smoothedAzimuth: Float? = null
    private var isLocationStarted = false
    private var isSensorsStarted = false

    @Volatile
    var onRawLocationListener: ((Location) -> Unit)? = null

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    fun start() {
        startCompassSensors()
        val granted = hasLocationPermission()
        val gpsEnabled = runCatching {
            locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        }.getOrDefault(false)

        _gpsState.update {
            it.copy(permissionGranted = granted, providerEnabled = gpsEnabled)
        }

        val lm = locationManager
        if (granted && !isLocationStarted && lm != null) {
            runCatching {
                if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        500L,
                        0f,
                        this,
                        Looper.getMainLooper()
                    )
                    isLocationStarted = true
                }
            }
        }
    }

    fun stop() {
        if (isLocationStarted) {
            runCatching { locationManager?.removeUpdates(this) }
            isLocationStarted = false
        }
        if (isSensorsStarted) {
            runCatching { sensorManager?.unregisterListener(this) }
            isSensorsStarted = false
        }
    }

    private fun startCompassSensors() {
        if (isSensorsStarted || sensorManager == null) return
        val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVector != null) {
            sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_UI)
            isSensorsStarted = true
        } else {
            val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val mag = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
            if (accel != null && mag != null) {
                sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI)
                sensorManager.registerListener(this, mag, SensorManager.SENSOR_DELAY_UI)
                isSensorsStarted = true
            }
        }
    }

    override fun onLocationChanged(location: Location) {
        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6).coerceAtLeast(0.0) else null
        val bearing = if (location.hasBearing() && (speedKmh ?: 0.0) > 5.0) location.bearing else null
        _gpsState.value = GpsState(
            hasFix = true,
            permissionGranted = true,
            providerEnabled = true,
            speedKmh = speedKmh,
            latitude = location.latitude,
            longitude = location.longitude,
            bearingDeg = bearing,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
            lastFixEpochMs = System.currentTimeMillis()
        )
        // Prefer GPS course over ground when moving at highway/city speeds
        if (bearing != null) {
            val normalized = ((bearing % 360f) + 360f) % 360f
            _compassState.value = CompassState(
                headingDeg = normalized,
                cardinal = degreesToCardinal(normalized),
                source = "GPS"
            )
        }
        onRawLocationListener?.invoke(location)
    }

    override fun onProviderEnabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            _gpsState.update { it.copy(providerEnabled = true) }
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            _gpsState.update { it.copy(providerEnabled = false, hasFix = false, speedKmh = null) }
        }
    }

    @Deprecated("Deprecated in Android API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
        // No-op
    }

    override fun onSensorChanged(event: SensorEvent) {
        // If GPS bearing is actively fresh while moving, let GPS hold heading stability
        val gps = _gpsState.value
        val gpsMovingFresh = gps.hasFix && (gps.speedKmh ?: 0.0) > 10.0 &&
            (System.currentTimeMillis() - gps.lastFixEpochMs) < 3000L
        if (gpsMovingFresh && gps.bearingDeg != null) return

        val rotationMatrix = FloatArray(9)
        var computed = false

        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                computed = true
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, gravity, 0, 3)
                hasGravity = true
                if (hasGeo) {
                    computed = SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)
                }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                hasGeo = true
                if (hasGravity) {
                    computed = SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)
                }
            }
        }

        if (!computed) return

        // Remap for landscape orientation mounted upright in vehicle
        val remapped = FloatArray(9)
        @Suppress("DEPRECATION")
        val displayRotation = (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.defaultDisplay?.rotation ?: Surface.ROTATION_90

        val ok = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(
                rotationMatrix, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remapped
            )
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(
                rotationMatrix, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, remapped
            )
            else -> {
                System.arraycopy(rotationMatrix, 0, remapped, 0, 9)
                true
            }
        }
        if (!ok) return

        val orientation = FloatArray(3)
        SensorManager.getOrientation(remapped, orientation)
        val rawDeg = ((Math.toDegrees(orientation[0].toDouble()).toFloat() % 360f) + 360f) % 360f
        val smooth = smoothAngle(smoothedAzimuth, rawDeg, alpha = 0.18f)
        smoothedAzimuth = smooth

        _compassState.value = CompassState(
            headingDeg = smooth,
            cardinal = degreesToCardinal(smooth),
            source = "SENSOR"
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        fun degreesToCardinal(deg: Float): String {
            val normalized = ((deg % 360f) + 360f) % 360f
            val sectors = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
            val index = ((normalized + 22.5f) / 45f).toInt() % 8
            return sectors[index]
        }

        fun smoothAngle(prev: Float?, current: Float, alpha: Float): Float {
            if (prev == null) return current
            val prevRad = Math.toRadians(prev.toDouble())
            val currRad = Math.toRadians(current.toDouble())
            val x = (1.0 - alpha) * cos(prevRad) + alpha * cos(currRad)
            val y = (1.0 - alpha) * sin(prevRad) + alpha * sin(currRad)
            val deg = Math.toDegrees(atan2(y, x)).toFloat()
            return ((deg % 360f) + 360f) % 360f
        }
    }
}
