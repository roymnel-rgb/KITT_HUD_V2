package com.kitt.hud.engine.ar

import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.GeoMath
import com.kitt.hud.engine.route.LatLng
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * ARCore's compass-derived heading can be many degrees off in a car (metal body, the mount's magnet),
 * which swings the whole arrow trail sideways. While driving straight we know the true direction from
 * GPS; ARCore's own camera track (accurate in shape, rotated by its heading error) gives the error.
 *
 * [correctionDeg] is "how many degrees ARCore's geographic frame is rotated clockwise from the truth".
 */
class ArHeadingCorrector(
    private val minTrackM: Double = 30.0,
    private val maxAgeMs: Long = 12_000L,
    private val minSpeedMps: Double = 6.0,
    private val maxAbsDeg: Double = 45.0,
    private val deadbandDeg: Double = 3.0,
    private val smoothing: Double = 0.25
) {
    private class Sample(val t: Long, val pos: LatLng, val gpsBearing: Double)

    private val samples = ArrayList<Sample>()
    private var estimate: Double? = null

    /** Smoothed estimate, 0 until the first valid straight stretch. */
    val estimateDeg: Double get() = estimate ?: 0.0
    /** What is actually applied: ignores tiny values so a good lock is left alone. */
    val appliedDeg: Double get() = if (abs(estimateDeg) < deadbandDeg) 0.0 else estimateDeg

    fun add(nowMs: Long, earthPos: LatLng, gpsBearingDeg: Double?, speedMps: Double?) {
        if (gpsBearingDeg == null || speedMps == null || speedMps < minSpeedMps) { samples.clear(); return }
        if (samples.isNotEmpty() && nowMs - samples.last().t < 500) return
        samples.add(Sample(nowMs, earthPos, gpsBearingDeg))
        samples.removeAll { nowMs - it.t > maxAgeMs }
        val newest = samples.last()
        var fromIdx = -1
        for (i in samples.size - 2 downTo 0) {
            if (GeoMath.distanceM(samples[i].pos, newest.pos) >= minTrackM) { fromIdx = i; break }
        }
        if (fromIdx < 0) return
        val window = samples.subList(fromIdx, samples.size)
        // Only straight driving: GPS course must not have turned during the window.
        if (window.any { GeoMath.absAngleDiffDeg(it.gpsBearing, newest.gpsBearing) > 8.0 }) return
        val earthB = GeoMath.bearingDeg(window.first().pos, newest.pos)
        val gpsB = circularMean(window.map { it.gpsBearing })
        val err = GeoMath.angleDiffDeg(gpsB, earthB).coerceIn(-maxAbsDeg, maxAbsDeg)
        val cur = estimate
        estimate = if (cur == null) err else (cur + smoothing * GeoMath.angleDiffDeg(cur, err)).coerceIn(-maxAbsDeg, maxAbsDeg)
    }

    fun reset() { samples.clear(); estimate = null }

    private fun circularMean(deg: List<Double>): Double {
        var s = 0.0; var c = 0.0
        for (d in deg) { val r = Math.toRadians(d); s += sin(r); c += cos(r) }
        return (Math.toDegrees(atan2(s, c)) + 360.0) % 360.0
    }

    companion object {
        /**
         * Re-places route chevrons relative to ARCore's own camera position, rotated by [correctionDeg],
         * so they land on the real road as seen through ARCore's (rotated) frame.
         */
        fun place(
            poses: List<ArRoutePlanner.ChevronPose>,
            truthCenter: LatLng,
            earthCenter: LatLng,
            correctionDeg: Double
        ): List<ArRoutePlanner.ChevronPose> = poses.map { p ->
            val b = GeoMath.bearingDeg(truthCenter, p.position)
            val d = GeoMath.distanceM(truthCenter, p.position)
            ArRoutePlanner.ChevronPose(
                GeoMath.destination(earthCenter, (b + correctionDeg + 720.0) % 360.0, d),
                (p.bearingDeg + correctionDeg + 720.0) % 360.0,
                p.distanceAheadM
            )
        }
    }
}
