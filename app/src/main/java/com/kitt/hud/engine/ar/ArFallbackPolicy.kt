package com.kitt.hud.engine.ar

/** Which positioning source should draw the route arrows. */
enum class ArSource { GEOSPATIAL, SENSOR_FALLBACK }

data class ArDecision(val source: ArSource, val reason: String)

/**
 * Pure decision logic: use ARCore Geospatial only while it is authorised, tracking and accurate;
 * otherwise fall back to GPS + compass + pitch (the sensor projector) with a human-readable reason.
 */
object ArFallbackPolicy {
    const val ACQUIRE_TIMEOUT_MS = 20_000L
    const val MAX_HORIZONTAL_ACCURACY_M = 25.0
    const val MAX_HEADING_ACCURACY_DEG = 40.0

    fun decide(
        locationGranted: Boolean,
        earthState: String,
        earthTracking: Boolean,
        horizontalAccuracyM: Double?,
        headingAccuracyDeg: Double?,
        elapsedMs: Long
    ): ArDecision {
        if (!locationGranted) return fallback("LOCATION PERMISSION NEEDED FOR GEOSPATIAL")
        when (earthState) {
            "ENABLED", "NONE" -> Unit
            "ERROR_NOT_AUTHORIZED" -> return fallback("NOT AUTHORIZED: CHECK CLOUD PROJECT / SHA-1")
            "ERROR_RESOURCE_EXHAUSTED" -> return fallback("QUOTA EXHAUSTED")
            "ERROR_APK_VERSION_TOO_OLD" -> return fallback("UPDATE GOOGLE PLAY SERVICES FOR AR")
            "ERROR_GEOSPATIAL_MODE_DISABLED" -> return fallback("GEOSPATIAL MODE DISABLED")
            else -> return fallback("GEOSPATIAL ERROR: $earthState")
        }
        if (earthTracking && horizontalAccuracyM != null && headingAccuracyDeg != null) {
            if (horizontalAccuracyM <= MAX_HORIZONTAL_ACCURACY_M && headingAccuracyDeg <= MAX_HEADING_ACCURACY_DEG) {
                return ArDecision(ArSource.GEOSPATIAL, "GEOSPATIAL LOCKED")
            }
            return fallback("GEOSPATIAL ACCURACY LOW")
        }
        return fallback(if (elapsedMs < ACQUIRE_TIMEOUT_MS) "ACQUIRING GEOSPATIAL..." else "GEOSPATIAL NOT LOCKING")
    }

    private fun fallback(reason: String) = ArDecision(ArSource.SENSOR_FALLBACK, reason)
}
