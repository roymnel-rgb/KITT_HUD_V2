package com.kitt.hud.engine.memory

import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.engine.nav.NavigationStateEngine
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

data class JourneyStats(
    val distanceMiles: Double = 0.0,
    val durationSec: Long = 0L,
    val movingTimeSec: Long = 0L,
    val stationaryTimeSec: Long = 0L,
    val avgSpeedMph: Double = 0.0,
    val maxSpeedMph: Double = 0.0,
    val estimatedFuelUsedGallons: Double? = null,
    val validGpsPoints: Int = 0,
    val syncedObdSamples: Int = 0
)

data class PeriodSummary(
    val label: String,
    val tripCount: Int = 0,
    val totalMiles: Double = 0.0,
    val totalDurationSec: Long = 0L
)

data class JourneySummaryBundle(
    val cumulative: PeriodSummary = PeriodSummary("ALL TIME"),
    val daily: PeriodSummary = PeriodSummary("TODAY"),
    val weekly: PeriodSummary = PeriodSummary("THIS WEEK"),
    val monthly: PeriodSummary = PeriodSummary("THIS MONTH"),
    val annual: PeriodSummary = PeriodSummary("THIS YEAR")
)

object JourneyAnalyticsAndExport {

    const val MAX_ACCEPTABLE_GPS_ACCURACY_METERS = 35.0f
    const val MOVING_SPEED_THRESHOLD_KMH = 2.5
    const val MIN_MOVEMENT_STEP_METERS = 3.5
    const val GPS_GAP_MS = 15_000L
    const val MAX_SINGLE_STEP_METERS = 500.0
    const val MAX_PLAUSIBLE_SPEED_MPH = 165.0
    private const val METERS_PER_MILE = 1609.344
    private const val KMH_TO_MPH = 0.621371192

    fun isValidGpsSample(
        latitude: Double?,
        longitude: Double?,
        accuracyMeters: Float?
    ): Boolean {
        if (latitude == null || longitude == null) return false
        if (latitude.isNaN() || longitude.isNaN()) return false
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
        if (abs(latitude) < 1e-6 && abs(longitude) < 1e-6) return false
        if (accuracyMeters != null && (accuracyMeters <= 0f || accuracyMeters > MAX_ACCEPTABLE_GPS_ACCURACY_METERS)) {
            return false
        }
        return true
    }

    /**
     * Evaluates whether movement between two valid GPS coordinates represents genuine travel
     * (rejecting stationary GPS wander and impossible location teleports).
     * Returns incremental distance in miles (0.0 if rejected).
     */
    fun evaluateSegmentDistanceMiles(
        prevLat: Double,
        prevLng: Double,
        prevTimestampMs: Long,
        lat: Double,
        lng: Double,
        timestampMs: Long,
        accuracyMeters: Float?,
        effectiveSpeedKmh: Double?
    ): Double {
        if (!isValidGpsSample(lat, lng, accuracyMeters)) return 0.0
        val deltaMeters = NavigationStateEngine.haversineMeters(prevLat, prevLng, lat, lng)
        if (deltaMeters < MIN_MOVEMENT_STEP_METERS || deltaMeters > MAX_SINGLE_STEP_METERS) {
            return 0.0
        }

        val dtSec = ((timestampMs - prevTimestampMs) / 1000.0).coerceAtLeast(0.5)
        val impliedMph = (deltaMeters / METERS_PER_MILE) / (dtSec / 3600.0)
        if (impliedMph > MAX_PLAUSIBLE_SPEED_MPH) {
            return 0.0
        }

        // Stationary drift suppression: if speed indicates stationary, require movement clearly beyond GPS error circle
        if (effectiveSpeedKmh != null && effectiveSpeedKmh < MOVING_SPEED_THRESHOLD_KMH) {
            val accuracyFloor = maxOf(12.0, (accuracyMeters ?: 10f).toDouble() * 1.4)
            if (deltaMeters < accuracyFloor) {
                return 0.0
            }
        }

        return deltaMeters / METERS_PER_MILE
    }

    /**
     * Recomputes complete journey statistics from persisted journey points.
     * Used on trip stop and crash recovery to guarantee consistent metrics.
     */
    fun recomputeJourneyStats(
        startTimeMs: Long,
        endTimeMs: Long,
        points: List<JourneyPointEntity>,
        tankCapacityGallons: Double = 17.9,
        fallbackMpg: Double? = null
    ): JourneyStats {
        val sorted = points.sortedBy { it.timestampMs }
        val effectiveEnd = maxOf(endTimeMs, sorted.lastOrNull()?.timestampMs ?: startTimeMs)
        val totalDurationSec = ((effectiveEnd - startTimeMs) / 1000L).coerceAtLeast(0L)

        var distanceMiles = 0.0
        var movingSec = 0L
        var stationarySec = 0L
        var maxSpeedMph = 0.0
        var speedSumMph = 0.0
        var speedCount = 0
        var validGpsCount = 0
        var syncedObdCount = 0

        var prevAcceptedLat: Double? = null
        var prevAcceptedLng: Double? = null
        var prevAcceptedTs: Long? = null
        var prevPointTs: Long? = null

        var firstFuelPct: Double? = null
        var lastFuelPct: Double? = null

        for (pt in sorted) {
            val effectiveSpeedKmh = pt.obdSpeedKmh ?: pt.gpsSpeedKmh
            val effectiveSpeedMph = effectiveSpeedKmh?.times(KMH_TO_MPH)

            if (pt.obdSpeedKmh != null || pt.rpm != null || pt.fuelLevelPct != null) {
                syncedObdCount++
            }

            if (pt.fuelLevelPct != null && pt.fuelLevelPct in 0.0..100.0) {
                if (firstFuelPct == null) firstFuelPct = pt.fuelLevelPct
                lastFuelPct = pt.fuelLevelPct
            }

            if (effectiveSpeedMph != null && effectiveSpeedMph in 0.0..MAX_PLAUSIBLE_SPEED_MPH) {
                speedSumMph += effectiveSpeedMph
                speedCount++
                if (effectiveSpeedMph > maxSpeedMph) {
                    maxSpeedMph = effectiveSpeedMph
                }
            }

            // Moving vs stationary duration accounting across consecutive telemetry timestamps
            val lastTs = prevPointTs
            if (lastTs != null && pt.timestampMs > lastTs) {
                val deltaSec = ((pt.timestampMs - lastTs) / 1000L).coerceIn(0L, 15L)
                val isMoving = (effectiveSpeedKmh ?: 0.0) >= MOVING_SPEED_THRESHOLD_KMH
                if (isMoving) {
                    movingSec += deltaSec
                } else {
                    stationarySec += deltaSec
                }
            }
            prevPointTs = pt.timestampMs

            // GPS coordinate distance accumulation with accuracy and drift filtering
            if (isValidGpsSample(pt.latitude, pt.longitude, pt.accuracyMeters)) {
                validGpsCount++
                val lat = pt.latitude!!
                val lng = pt.longitude!!
                if (prevAcceptedLat != null && prevAcceptedLng != null && prevAcceptedTs != null &&
                    pt.timestampMs - prevAcceptedTs <= GPS_GAP_MS) {
                    val stepMiles = evaluateSegmentDistanceMiles(
                        prevLat = prevAcceptedLat,
                        prevLng = prevAcceptedLng,
                        prevTimestampMs = prevAcceptedTs,
                        lat = lat,
                        lng = lng,
                        timestampMs = pt.timestampMs,
                        accuracyMeters = pt.accuracyMeters,
                        effectiveSpeedKmh = effectiveSpeedKmh
                    )
                    if (stepMiles > 0.0) {
                        distanceMiles += stepMiles
                        prevAcceptedLat = lat
                        prevAcceptedLng = lng
                        prevAcceptedTs = pt.timestampMs
                    } else if ((effectiveSpeedKmh ?: 0.0) < MOVING_SPEED_THRESHOLD_KMH) {
                        // Refresh timestamp anchor while stationary without advancing drifted coordinates
                        prevAcceptedTs = pt.timestampMs
                    }
                } else {
                    prevAcceptedLat = lat
                    prevAcceptedLng = lng
                    prevAcceptedTs = pt.timestampMs
                }
            }
        }

        // Reconcile moving + stationary time with total duration when gaps occurred
        if (totalDurationSec > 0L && (movingSec + stationarySec) == 0L) {
            stationarySec = totalDurationSec
        } else if (movingSec > totalDurationSec) {
            movingSec = totalDurationSec
            stationarySec = 0L
        } else if (movingSec + stationarySec < totalDurationSec) {
            stationarySec = (totalDurationSec - movingSec).coerceAtLeast(0L)
        }

        val avgSpeedMph = when {
            movingSec >= 5L && distanceMiles > 0.01 -> (distanceMiles / (movingSec / 3600.0)).coerceAtMost(MAX_PLAUSIBLE_SPEED_MPH)
            speedCount > 0 -> speedSumMph / speedCount
            totalDurationSec > 0L && distanceMiles > 0.0 -> distanceMiles / (totalDurationSec / 3600.0)
            else -> 0.0
        }

        // Estimate fuel used only when genuine valid telemetry supports it
        val estimatedFuelGallons: Double? = run {
            val fuelDropPct = if (firstFuelPct != null && lastFuelPct != null) firstFuelPct - lastFuelPct else null
            when {
                fuelDropPct != null && fuelDropPct >= 0.4 && distanceMiles >= 0.5 && tankCapacityGallons > 0.0 -> {
                    (fuelDropPct / 100.0) * tankCapacityGallons
                }
                distanceMiles >= 0.25 && fallbackMpg != null && fallbackMpg in 5.0..120.0 -> {
                    distanceMiles / fallbackMpg
                }
                else -> null
            }
        }

        return JourneyStats(
            distanceMiles = distanceMiles,
            durationSec = totalDurationSec,
            movingTimeSec = movingSec,
            stationaryTimeSec = stationarySec,
            avgSpeedMph = avgSpeedMph,
            maxSpeedMph = maxSpeedMph,
            estimatedFuelUsedGallons = estimatedFuelGallons,
            validGpsPoints = validGpsCount,
            syncedObdSamples = syncedObdCount
        )
    }

    fun computeJourneySummaries(
        journeys: List<JourneyEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): JourneySummaryBundle {
        val completedOrLogged = journeys.filter { it.isCompleted || it.distanceMiles > 0.0 || it.durationSec > 0L }

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val startOfDayMs = (cal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val startOfWeekMs = (cal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
            if (timeInMillis > nowMs) add(Calendar.WEEK_OF_YEAR, -1)
        }.timeInMillis

        val startOfMonthMs = (cal.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val startOfYearMs = (cal.clone() as Calendar).apply {
            set(Calendar.MONTH, Calendar.JANUARY)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        fun summarize(label: String, list: List<JourneyEntity>): PeriodSummary {
            return PeriodSummary(
                label = label,
                tripCount = list.size,
                totalMiles = list.sumOf { it.distanceMiles },
                totalDurationSec = list.sumOf { it.durationSec }
            )
        }

        return JourneySummaryBundle(
            cumulative = summarize("ALL TIME", completedOrLogged),
            daily = summarize("TODAY", completedOrLogged.filter { it.startTimeMs >= startOfDayMs }),
            weekly = summarize("THIS WEEK", completedOrLogged.filter { it.startTimeMs >= startOfWeekMs }),
            monthly = summarize("THIS MONTH", completedOrLogged.filter { it.startTimeMs >= startOfMonthMs }),
            annual = summarize("THIS YEAR", completedOrLogged.filter { it.startTimeMs >= startOfYearMs })
        )
    }

    fun buildJourneyCsv(journey: JourneyEntity, points: List<JourneyPointEntity>): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.appendLine("# K.I.T.T. HUD V7.1 Journey Export (Millisecond Telemetry Timestamps)")
        sb.appendLine("# JourneyID,${journey.id},StartUTC,${isoFmt.format(Date(journey.startTimeMs))},EndUTC,${isoFmt.format(Date(journey.endTimeMs))},DistanceMiles,${String.format(Locale.US, "%.4f", journey.distanceMiles)},DurationSec,${journey.durationSec},MovingSec,${journey.movingTimeSec},StationarySec,${journey.stationaryTimeSec},AvgMph,${String.format(Locale.US, "%.2f", journey.avgSpeedMph)},MaxMph,${String.format(Locale.US, "%.2f", journey.maxSpeedMph)}")
        sb.appendLine("timestamp_utc,epoch_ms,latitude,longitude,altitude_m,accuracy_m,bearing_deg,obd_speed_kmh,gps_speed_kmh,effective_speed_mph,rpm,fuel_level_pct,speed_source,obd_speed_timestamp_utc,obd_speed_epoch_ms,obd_rpm_timestamp_utc,obd_rpm_epoch_ms")

        for (pt in points.sortedBy { it.timestampMs }) {
            val effectiveMph = (pt.obdSpeedKmh ?: pt.gpsSpeedKmh)?.times(KMH_TO_MPH)
            val resolvedSource = pt.speedSource.ifBlank {
                when {
                    pt.obdSpeedKmh != null -> "OBD_II"
                    pt.gpsSpeedKmh != null -> "GPS"
                    else -> "NONE"
                }
            }
            sb.append(isoFmt.format(Date(pt.timestampMs))).append(',')
            sb.append(pt.timestampMs).append(',')
            sb.append(pt.latitude?.let { String.format(Locale.US, "%.7f", it) } ?: "").append(',')
            sb.append(pt.longitude?.let { String.format(Locale.US, "%.7f", it) } ?: "").append(',')
            sb.append(pt.altitudeMeters?.let { String.format(Locale.US, "%.1f", it) } ?: "").append(',')
            sb.append(pt.accuracyMeters?.let { String.format(Locale.US, "%.1f", it) } ?: "").append(',')
            sb.append(pt.bearingDeg?.let { String.format(Locale.US, "%.1f", it) } ?: "").append(',')
            sb.append(pt.obdSpeedKmh?.let { String.format(Locale.US, "%.2f", it) } ?: "").append(',')
            sb.append(pt.gpsSpeedKmh?.let { String.format(Locale.US, "%.2f", it) } ?: "").append(',')
            sb.append(effectiveMph?.let { String.format(Locale.US, "%.2f", it) } ?: "").append(',')
            sb.append(pt.rpm?.toString() ?: "").append(',')
            sb.append(pt.fuelLevelPct?.let { String.format(Locale.US, "%.1f", it) } ?: "").append(',')
            sb.append(resolvedSource).append(',')
            sb.append(if (pt.obdSpeedTimestampMs > 0L) isoFmt.format(Date(pt.obdSpeedTimestampMs)) else "").append(',')
            sb.append(if (pt.obdSpeedTimestampMs > 0L) pt.obdSpeedTimestampMs.toString() else "").append(',')
            sb.append(if (pt.obdRpmTimestampMs > 0L) isoFmt.format(Date(pt.obdRpmTimestampMs)) else "").append(',')
            sb.append(if (pt.obdRpmTimestampMs > 0L) pt.obdRpmTimestampMs.toString() else "")
            sb.appendLine()
        }
        return sb.toString()
    }

    fun buildJourneyGpx(journey: JourneyEntity, points: List<JourneyPointEntity>): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val titleDate = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(journey.startTimeMs))
        val validPoints = points
            .filter { isValidGpsSample(it.latitude, it.longitude, it.accuracyMeters) }
            .sortedBy { it.timestampMs }

        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="K.I.T.T. HUD V6" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <metadata>")
        sb.appendLine("    <name>K.I.T.T. Journey #$titleDate</name>")
        sb.appendLine("    <time>${isoFmt.format(Date(journey.startTimeMs))}</time>")
        sb.appendLine("  </metadata>")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>Journey ${journey.id} (${String.format(Locale.US, "%.2f", journey.distanceMiles)} mi)</name>")
        sb.appendLine("    <trkseg>")
        for (pt in validPoints) {
            val latStr = String.format(Locale.US, "%.7f", pt.latitude!!)
            val lonStr = String.format(Locale.US, "%.7f", pt.longitude!!)
            sb.appendLine("""      <trkpt lat="$latStr" lon="$lonStr">""")
            pt.altitudeMeters?.let {
                sb.appendLine("        <ele>${String.format(Locale.US, "%.1f", it)}</ele>")
            }
            sb.appendLine("        <time>${isoFmt.format(Date(pt.timestampMs))}</time>")
            val speedKmh = pt.obdSpeedKmh ?: pt.gpsSpeedKmh
            if (speedKmh != null || pt.rpm != null) {
                sb.appendLine("        <extensions>")
                speedKmh?.let {
                    sb.appendLine("          <speed_kmh>${String.format(Locale.US, "%.2f", it)}</speed_kmh>")
                }
                pt.rpm?.let {
                    sb.appendLine("          <rpm>$it</rpm>")
                }
                sb.appendLine("        </extensions>")
            }
            sb.appendLine("      </trkpt>")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }
}
