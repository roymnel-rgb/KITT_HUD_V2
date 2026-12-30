package com.kitt.hud.engine.ar

import com.kitt.hud.engine.route.GeoMath
import kotlin.math.abs

/**
 * Learns the sensor-AR heading offset (mount angle + magnetic interference from the car /
 * MagSafe mount) by comparing the compass heading with GPS course while driving straight.
 * The ARCore path already had this correction; sensor mode did not, which is why its arrows
 * could sit rotated off the road or drift off-screen. Learning freezes during turns (GPS
 * course lags the car's nose there) and at low speed (GPS course is meaningless), and the
 * learned offset is kept and applied through the turn.
 */
class SensorHeadingCorrector(
    private val minSpeedMps: Double = 6.0,
    private val maxTurnDegPerSample: Double = 4.0,
    private val maxAbsDeg: Double = 60.0,
    private val smoothing: Double = 0.15
) {
    private var estimate: Double? = null
    private var lastGpsBearing: Double? = null
    private var straightSamples = 0

    /** Degrees to add to the device heading; 0 until learned on a straight stretch. */
    val correctionDeg: Double get() = estimate ?: 0.0
    val isLearned: Boolean get() = estimate != null

    fun add(deviceHeadingDeg: Double?, gpsBearingDeg: Double?, speedMps: Double?) {
        if (deviceHeadingDeg == null || gpsBearingDeg == null || speedMps == null || speedMps < minSpeedMps) {
            lastGpsBearing = null
            straightSamples = 0
            return
        }
        val last = lastGpsBearing
        lastGpsBearing = gpsBearingDeg
        if (last == null || GeoMath.absAngleDiffDeg(last, gpsBearingDeg) > maxTurnDegPerSample) {
            // Turning (or first sample): freeze the estimate, do not learn from a lagging course.
            straightSamples = 0
            return
        }
        straightSamples++
        if (straightSamples < 2) return
        val diff = GeoMath.angleDiffDeg(deviceHeadingDeg, gpsBearingDeg)
        if (abs(diff) > maxAbsDeg) return // implausible: phone not facing forward / bad fix
        val cur = estimate
        estimate = if (cur == null) diff
        else (cur + smoothing * GeoMath.angleDiffDeg(cur, diff)).coerceIn(-maxAbsDeg, maxAbsDeg)
    }

    fun reset() {
        estimate = null
        lastGpsBearing = null
        straightSamples = 0
    }
}
