package com.kitt.hud.engine.ar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.asin
import kotlin.math.atan2

/** Camera orientation in the world: heading (0 = true north), pitch (+ up) and roll (+ right side up). */
data class DevicePose(val headingDeg: Double, val pitchDeg: Double, val rollDeg: Double)

/**
 * Fused orientation for the sensor-AR mode: uses the game-grade rotation vector, then reads where
 * the BACK camera points. Smoothed with a light low-pass filter so arrows do not jitter.
 */
class DevicePoseSensor(
    context: Context,
    private val displayRotation: () -> Int
) : SensorEventListener {

    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val matrix = FloatArray(9)
    private var smoothed: DevicePose? = null

    /** Magnetic declination (true minus magnetic north) in degrees; set from the GPS location. */
    @Volatile var declinationDeg: Float = 0f
    @Volatile var latest: DevicePose? = null
        private set
    var onPose: ((DevicePose) -> Unit)? = null

    val isAvailable: Boolean get() = rotationSensor != null

    fun start() {
        rotationSensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        manager.unregisterListener(this)
        smoothed = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        // matrix maps device axes -> world (x East, y North, z Up). Back camera looks along -Z.
        val east = -matrix[2].toDouble()
        val north = -matrix[5].toDouble()
        val up = -matrix[8].toDouble()
        val heading = (Math.toDegrees(atan2(east, north)) + declinationDeg + 360.0) % 360.0
        val pitch = Math.toDegrees(asin(up.coerceIn(-1.0, 1.0)))

        // Image-right direction in device coordinates depends on how the screen is rotated.
        val (rx, ry) = when (displayRotation()) {
            Surface.ROTATION_90 -> 0.0 to -1.0
            Surface.ROTATION_180 -> -1.0 to 0.0
            Surface.ROTATION_270 -> 0.0 to 1.0
            else -> 1.0 to 0.0
        }
        val rightUp = matrix[6] * rx + matrix[7] * ry
        val roll = Math.toDegrees(asin(rightUp.coerceIn(-1.0, 1.0)))

        val prev = smoothed
        val next = if (prev == null) DevicePose(heading, pitch, roll) else {
            val a = 0.25
            DevicePose(
                (prev.headingDeg + a * wrap(heading - prev.headingDeg) + 360.0) % 360.0,
                prev.pitchDeg + a * (pitch - prev.pitchDeg),
                prev.rollDeg + a * (roll - prev.rollDeg)
            )
        }
        smoothed = next
        latest = next
        onPose?.invoke(next)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun wrap(d: Double): Double {
        var x = d % 360.0
        if (x > 180) x -= 360
        if (x < -180) x += 360
        return x
    }
}
