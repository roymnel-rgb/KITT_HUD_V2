package com.kitt.hud.engine.memory

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.JourneyRecordingDiagnostics
import com.kitt.hud.data.model.VehicleTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * Application-scoped controller responsible for reliable, background-safe journey recording,
 * crash recovery, GPS accuracy/drift filtering, optional auto-trip detection, and diagnostics.
 *
 * Independent of OBD-II connectivity and Activity lifecycle: continues recording cleanly across
 * cockpit screen changes, OBD-II disconnections, and when Google Maps is in the foreground via
 * [JourneyRecordingService].
 */
class JourneyRecordingController(
    private val context: Context,
    private val journeyRepo: JourneyRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val startForegroundServiceAction: () -> Unit = {
        val intent = Intent(context, JourneyRecordingService::class.java).apply {
            action = JourneyRecordingService.ACTION_START
        }
        ContextCompat.startForegroundService(context, intent)
    },
    private val stopForegroundServiceAction: () -> Unit = {
        val intent = Intent(context, JourneyRecordingService::class.java).apply {
            action = JourneyRecordingService.ACTION_STOP
        }
        context.stopService(intent)
    },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val stateMutex = Mutex()

    private val _activeJourney = MutableStateFlow(ActiveJourneyState())
    val activeJourney: StateFlow<ActiveJourneyState> = _activeJourney.asStateFlow()

    private val _diagnostics = MutableStateFlow(JourneyRecordingDiagnostics())
    val diagnostics: StateFlow<JourneyRecordingDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    private var latestTelemetry: VehicleTelemetry = VehicleTelemetry()

    @Volatile
    private var tankCapacityGallons: Double = 17.9

    @Volatile
    private var fallbackMpg: Double? = null

    private var lastAcceptedLat: Double? = null
    private var lastAcceptedLng: Double? = null
    private var lastAcceptedLocationTs: Long = 0L
    private var lastProcessedRawLocationTs: Long = 0L
    private var lastTickTimestampMs: Long = 0L
    private var lastCheckpointMs: Long = 0L
    private var speedSumMph: Double = 0.0
    private var speedSamples: Int = 0
    private var syncedObdSamples: Int = 0
    private var startFuelPct: Double? = null
    private var lastFuelPct: Double? = null

    // Optional automatic trip detection state
    private var sustainedMovingSec: Int = 0
    private var sustainedStoppedSec: Int = 0

    private var timerJob: Job? = null

    init {
        refreshPermissionAndProviderDiagnostics()
        scope.launch {
            recoverUnfinishedJourneys()
        }
    }

    fun updateTelemetryContext(
        telemetry: VehicleTelemetry,
        tankCapacityGal: Double,
        measuredOrBaselineMpg: Double?
    ) {
        latestTelemetry = telemetry
        tankCapacityGallons = tankCapacityGal
        fallbackMpg = measuredOrBaselineMpg
    }

    fun updateVideoState(recording: Boolean, filePath: String?) {
        _activeJourney.update {
            it.copy(
                isRecordingVideo = recording,
                currentVideoFile = filePath ?: it.currentVideoFile
            )
        }
    }

    fun setServiceRunning(running: Boolean, error: String? = null) {
        _diagnostics.update {
            it.copy(
                serviceRunning = running,
                lastError = error ?: it.lastError
            )
        }
    }

    fun reportError(message: String) {
        _diagnostics.update { it.copy(lastError = message) }
    }

    fun refreshDiagnostics(gpsState: GpsState, freeStorageGb: Double?) {
        val storageLabel = when {
            freeStorageGb == null -> "AVAILABLE"
            freeStorageGb < 0.5 -> String.format(Locale.US, "LOW (%.2f GB FREE)", freeStorageGb)
            else -> String.format(Locale.US, "OK (%.1f GB FREE)", freeStorageGb)
        }
        _diagnostics.update {
            it.copy(
                gpsPermissionGranted = gpsState.permissionGranted || hasLocationPermission(),
                gpsProviderEnabled = gpsState.providerEnabled || isGpsProviderEnabled(),
                hasGpsFix = gpsState.hasFix || it.hasGpsFix,
                lastAccuracyMeters = gpsState.accuracyMeters ?: it.lastAccuracyMeters,
                lastLocationTimestampMs = maxOf(gpsState.lastFixEpochMs, it.lastLocationTimestampMs),
                currentDistanceMiles = _activeJourney.value.distanceMiles,
                localStorageStatus = storageLabel
            )
        }
    }

    private fun refreshPermissionAndProviderDiagnostics() {
        _diagnostics.update {
            it.copy(
                gpsPermissionGranted = hasLocationPermission(),
                gpsProviderEnabled = isGpsProviderEnabled()
            )
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun isGpsProviderEnabled(): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        return runCatching { lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true }.getOrDefault(false)
    }

    /**
     * Recovers any unfinished journeys (`isCompleted = false`) left behind by unexpected process
     * termination or crash, recomputing their exact final statistics from persisted points.
     */
    suspend fun recoverUnfinishedJourneys(): Int {
        return stateMutex.withLock {
            val activeId = _activeJourney.value.currentJourneyId
            val unfinished = runCatching { journeyRepo.getUnfinishedJourneys() }.getOrElse { err ->
                reportError("Recovery error: ${err.message}")
                return@withLock 0
            }
            var recovered = 0
            for (journey in unfinished) {
                if (journey.id == activeId) continue
                val pts = journeyRepo.getPointsForJourney(journey.id)
                if (pts.isEmpty() && journey.distanceMiles <= 0.0 && journey.durationSec <= 0L) {
                    journeyRepo.deleteJourney(journey.id)
                    continue
                }
                val endTs = maxOf(journey.endTimeMs, pts.lastOrNull()?.timestampMs ?: journey.startTimeMs)
                val stats = JourneyAnalyticsAndExport.recomputeJourneyStats(
                    startTimeMs = journey.startTimeMs,
                    endTimeMs = endTs,
                    points = pts,
                    tankCapacityGallons = tankCapacityGallons,
                    fallbackMpg = fallbackMpg
                )
                journeyRepo.updateJourney(
                    journey.copy(
                        endTimeMs = endTs,
                        distanceMiles = stats.distanceMiles,
                        avgSpeedMph = stats.avgSpeedMph,
                        maxSpeedMph = stats.maxSpeedMph,
                        durationSec = stats.durationSec,
                        movingTimeSec = stats.movingTimeSec,
                        stationaryTimeSec = stats.stationaryTimeSec,
                        estimatedFuelUsedGallons = stats.estimatedFuelUsedGallons,
                        routePointsCount = stats.validGpsPoints.coerceAtLeast(pts.size),
                        syncedObdSamples = stats.syncedObdSamples,
                        isCompleted = true
                    )
                )
                recovered++
            }
            if (recovered > 0) {
                _diagnostics.update { it.copy(recoveredJourneyCount = it.recoveredJourneyCount + recovered) }
            }
            recovered
        }
    }

    suspend fun startRecording(autoDetected: Boolean = false): Long? {
        return stateMutex.withLock {
            if (_activeJourney.value.isRecordingJourney) {
                return@withLock _activeJourney.value.currentJourneyId
            }
            val now = clockMs()
            val journeyId = runCatching {
                journeyRepo.startJourney(startTimeMs = now, autoDetected = autoDetected)
            }.getOrElse { err ->
                reportError("Failed to start journey: ${err.message}")
                return@withLock null
            }

            lastAcceptedLat = null
            lastAcceptedLng = null
            lastAcceptedLocationTs = 0L
            lastProcessedRawLocationTs = 0L
            lastTickTimestampMs = now
            lastCheckpointMs = now
            speedSumMph = 0.0
            speedSamples = 0
            syncedObdSamples = 0
            startFuelPct = latestTelemetry.fuelLevelPct
            lastFuelPct = latestTelemetry.fuelLevelPct
            sustainedStoppedSec = 0

            _activeJourney.update {
                it.copy(
                    isRecordingJourney = true,
                    currentJourneyId = journeyId,
                    startTimeMs = now,
                    elapsedSec = 0L,
                    movingTimeSec = 0L,
                    stationaryTimeSec = 0L,
                    distanceMiles = 0.0,
                    maxSpeedMph = 0.0,
                    avgSpeedMph = 0.0,
                    estimatedFuelUsedGallons = null,
                    autoDetected = autoDetected,
                    samplesLogged = 0
                )
            }
            _diagnostics.update {
                it.copy(
                    recordedPointsCount = 0,
                    currentDistanceMiles = 0.0,
                    lastError = null
                )
            }

            runCatching { startForegroundServiceAction() }
                .onFailure { err ->
                    reportError("Background location service notice: ${err.message ?: "unavailable"}")
                }

            startElapsedTimer()
            journeyId
        }
    }

    suspend fun stopRecording(): JourneyEntity? {
        return stateMutex.withLock {
            val active = _activeJourney.value
            val journeyId = active.currentJourneyId
            if (!active.isRecordingJourney || journeyId == null) {
                return@withLock null
            }


            val now = clockMs()
            val points = runCatching { journeyRepo.getPointsForJourney(journeyId) }.getOrElse {
                reportError("Cannot read trip. Recording continues. Retry STOP.")
                return@withLock null
            }
            val stats = JourneyAnalyticsAndExport.recomputeJourneyStats(
                startTimeMs = active.startTimeMs,
                endTimeMs = now,
                points = points,
                tankCapacityGallons = tankCapacityGallons,
                fallbackMpg = fallbackMpg
            )

            // Prefer recomputed stats from persisted points when available, falling back to live totals
            val finalDist = if (stats.distanceMiles > 0.0) stats.distanceMiles else active.distanceMiles
            val finalDuration = stats.durationSec.coerceAtLeast(((now - active.startTimeMs) / 1000L).coerceAtLeast(1L))
            val finalMoving = if (stats.movingTimeSec > 0L) stats.movingTimeSec else active.movingTimeSec
            val finalStationary = (finalDuration - finalMoving).coerceAtLeast(0L)
            val finalMax = maxOf(stats.maxSpeedMph, active.maxSpeedMph)
            val finalAvg = if (stats.avgSpeedMph > 0.0) stats.avgSpeedMph else active.avgSpeedMph

            val finalEntity = JourneyEntity(
                id = journeyId,
                startTimeMs = active.startTimeMs,
                endTimeMs = now,
                distanceMiles = finalDist,
                avgSpeedMph = finalAvg,
                maxSpeedMph = finalMax,
                durationSec = finalDuration,
                videoFilePath = active.currentVideoFile,
                routePointsCount = stats.validGpsPoints.coerceAtLeast(points.size),
                syncedObdSamples = maxOf(stats.syncedObdSamples, syncedObdSamples),
                movingTimeSec = finalMoving,
                stationaryTimeSec = finalStationary,
                estimatedFuelUsedGallons = stats.estimatedFuelUsedGallons ?: active.estimatedFuelUsedGallons,
                isCompleted = true,
                autoDetected = active.autoDetected
            )

            runCatching { journeyRepo.updateJourney(finalEntity) }
                .onFailure {
                    reportError("Cannot save trip. Recording continues. Retry STOP.")
                    return@withLock null
                }
            timerJob?.cancel()
            timerJob = null

            _activeJourney.update {
                it.copy(
                    isRecordingJourney = false,
                    currentJourneyId = null,
                    autoDetected = false
                )
            }
            _diagnostics.update {
                it.copy(
                    currentDistanceMiles = finalDist,
                    serviceRunning = false
                )
            }

            runCatching { stopForegroundServiceAction() }
            finalEntity
        }
    }

    /**
     * Ingests a raw Android [Location] from [JourneyRecordingService] or [GpsAndCompassEngine].
     */
    fun onLocationUpdate(location: Location) {
        val sampleTs = if (location.time > 0L) location.time else clockMs()
        val gpsSpeedKmh = if (location.hasSpeed()) (location.speed * 3.6).coerceAtLeast(0.0) else null
        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        val altitude = if (location.hasAltitude()) location.altitude else null
        val bearing = if (location.hasBearing()) location.bearing else null
        scope.launch {
            recordLocationSample(
                latitude = location.latitude,
                longitude = location.longitude,
                gpsSpeedKmh = gpsSpeedKmh,
                accuracyMeters = accuracy,
                altitudeMeters = altitude,
                bearingDeg = bearing,
                timestampMs = sampleTs
            )
        }
    }

    /**
     * Core location ingestion pipeline (public suspend entry point for deterministic JVM/Robolectric tests).
     * Deduplicates near-identical timestamps, filters poor GPS accuracy and stationary drift,
     * persists each point to Room immediately, and checkpoints the parent Journey row periodically.
     */
    suspend fun recordLocationSample(
        latitude: Double,
        longitude: Double,
        gpsSpeedKmh: Double?,
        accuracyMeters: Float?,
        altitudeMeters: Double? = null,
        bearingDeg: Float? = null,
        timestampMs: Long = clockMs()
    ) {
        stateMutex.withLock {
            _diagnostics.update {
                it.copy(
                    hasGpsFix = true,
                    gpsPermissionGranted = true,
                    gpsProviderEnabled = true,
                    lastAccuracyMeters = accuracyMeters,
                    lastLocationTimestampMs = timestampMs
                )
            }

            val active = _activeJourney.value
            val journeyId = active.currentJourneyId
            if (!active.isRecordingJourney || journeyId == null) return@withLock

            // Deduplicate dual-listener fixes arriving within 400ms of the same timestamp
            if (timestampMs < active.startTimeMs || (lastProcessedRawLocationTs > 0L && timestampMs <= lastProcessedRawLocationTs + 400L)) {
                return@withLock
            }

            val validGps = JourneyAnalyticsAndExport.isValidGpsSample(latitude, longitude, accuracyMeters)
            if (!validGps) {
                return@withLock
            }

            lastProcessedRawLocationTs = timestampMs
            val tel = latestTelemetry
            val freshObdSpeedKmh = if (tel.obdSpeedKmh != null && (timestampMs - tel.lastSpeedUpdateMs) <= 4_000L) {
                tel.obdSpeedKmh
            } else {
                null
            }
            val effectiveSpeedKmh = freshObdSpeedKmh ?: gpsSpeedKmh
            val effectiveSpeedMph = effectiveSpeedKmh?.times(0.621371192)

            var distMiles = active.distanceMiles
            val prevLat = lastAcceptedLat
            val prevLng = lastAcceptedLng
            if (prevLat != null && prevLng != null && lastAcceptedLocationTs > 0L &&
                timestampMs - lastAcceptedLocationTs <= JourneyAnalyticsAndExport.GPS_GAP_MS) {
                val deltaMiles = JourneyAnalyticsAndExport.evaluateSegmentDistanceMiles(
                    prevLat = prevLat,
                    prevLng = prevLng,
                    prevTimestampMs = lastAcceptedLocationTs,
                    lat = latitude,
                    lng = longitude,
                    timestampMs = timestampMs,
                    accuracyMeters = accuracyMeters,
                    effectiveSpeedKmh = effectiveSpeedKmh
                )
                if (deltaMiles > 0.0) {
                    distMiles += deltaMiles
                    lastAcceptedLat = latitude
                    lastAcceptedLng = longitude
                    lastAcceptedLocationTs = timestampMs
                } else if ((effectiveSpeedKmh ?: 0.0) < JourneyAnalyticsAndExport.MOVING_SPEED_THRESHOLD_KMH) {
                    lastAcceptedLocationTs = timestampMs
                }
            } else {
                lastAcceptedLat = latitude
                lastAcceptedLng = longitude
                lastAcceptedLocationTs = timestampMs
            }

            // Moving vs stationary seconds since previous tick
            var movingSec = active.movingTimeSec
            var stationarySec = active.stationaryTimeSec
            if (lastTickTimestampMs > 0L && timestampMs > lastTickTimestampMs) {
                val deltaSec = ((timestampMs - lastTickTimestampMs) / 1000L).coerceIn(0L, 15L)
                if ((effectiveSpeedKmh ?: 0.0) >= JourneyAnalyticsAndExport.MOVING_SPEED_THRESHOLD_KMH) {
                    movingSec += deltaSec
                } else {
                    stationarySec += deltaSec
                }
            }
            lastTickTimestampMs = timestampMs

            if (effectiveSpeedMph != null && effectiveSpeedMph in 0.0..JourneyAnalyticsAndExport.MAX_PLAUSIBLE_SPEED_MPH) {
                speedSumMph += effectiveSpeedMph
                speedSamples++
            }
            if (freshObdSpeedKmh != null || tel.rpm != null || tel.fuelLevelPct != null) {
                syncedObdSamples++
            }
            tel.fuelLevelPct?.let { pct ->
                if (startFuelPct == null) startFuelPct = pct
                lastFuelPct = pct
            }

            val elapsedSec = ((timestampMs - active.startTimeMs) / 1000L).coerceAtLeast(0L)
            val maxMph = maxOf(active.maxSpeedMph, effectiveSpeedMph ?: 0.0)
            val avgMph = when {
                movingSec >= 5L && distMiles > 0.01 -> (distMiles / (movingSec / 3600.0)).coerceAtMost(JourneyAnalyticsAndExport.MAX_PLAUSIBLE_SPEED_MPH)
                speedSamples > 0 -> speedSumMph / speedSamples
                else -> active.avgSpeedMph
            }

            val estFuelGal: Double? = run {
                val drop = if (startFuelPct != null && lastFuelPct != null) startFuelPct!! - lastFuelPct!! else null
                when {
                    drop != null && drop >= 0.4 && distMiles >= 0.5 -> (drop / 100.0) * tankCapacityGallons
                    distMiles >= 0.25 && fallbackMpg != null && fallbackMpg!! in 5.0..120.0 -> distMiles / fallbackMpg!!
                    else -> null
                }
            }

            val newCount = active.samplesLogged + 1
            val freshRpm = if (tel.rpm != null && (timestampMs - tel.lastRpmUpdateMs) in -2_000L..4_000L) tel.rpm else null
            val activeSpeedSrc = when {
                freshObdSpeedKmh != null -> "OBD_II"
                gpsSpeedKmh != null -> "GPS"
                else -> "NONE"
            }
            val point = JourneyPointEntity(
                journeyId = journeyId,
                timestampMs = timestampMs,
                latitude = latitude,
                longitude = longitude,
                gpsSpeedKmh = gpsSpeedKmh,
                obdSpeedKmh = freshObdSpeedKmh,
                rpm = freshRpm,
                fuelLevelPct = tel.fuelLevelPct,
                accuracyMeters = accuracyMeters,
                altitudeMeters = altitudeMeters,
                bearingDeg = bearingDeg,
                obdSpeedTimestampMs = if (freshObdSpeedKmh != null) tel.lastSpeedUpdateMs else 0L,
                obdRpmTimestampMs = if (freshRpm != null) tel.lastRpmUpdateMs else 0L,
                speedSource = activeSpeedSrc
            )
            runCatching { journeyRepo.logTelemetryPoint(point) }
                .onFailure { err ->
                    reportError("DB point write error: ${err.message}")
                    return@withLock
                }

            _activeJourney.update {
                it.copy(
                    elapsedSec = elapsedSec,
                    movingTimeSec = movingSec,
                    stationaryTimeSec = stationarySec,
                    distanceMiles = distMiles,
                    avgSpeedMph = avgMph,
                    maxSpeedMph = maxMph,
                    estimatedFuelUsedGallons = estFuelGal,
                    samplesLogged = newCount
                )
            }
            _diagnostics.update {
                it.copy(
                    recordedPointsCount = newCount,
                    currentDistanceMiles = distMiles
                )
            }

            // Checkpoint parent JourneyEntity every 10 seconds so process death preserves live progress
            if ((timestampMs - lastCheckpointMs) >= 10_000L) {
                lastCheckpointMs = timestampMs
                runCatching {
                    journeyRepo.updateJourney(
                        JourneyEntity(
                            id = journeyId,
                            startTimeMs = active.startTimeMs,
                            endTimeMs = timestampMs,
                            distanceMiles = distMiles,
                            avgSpeedMph = avgMph,
                            maxSpeedMph = maxMph,
                            durationSec = elapsedSec,
                            videoFilePath = active.currentVideoFile,
                            routePointsCount = newCount,
                            syncedObdSamples = syncedObdSamples,
                            movingTimeSec = movingSec,
                            stationaryTimeSec = stationarySec,
                            estimatedFuelUsedGallons = estFuelGal,
                            isCompleted = false,
                            autoDetected = active.autoDetected
                        )
                    )
                }.onFailure { err -> reportError("Checkpoint error: ${err.message}") }
            }
        }
    }

    /**
     * Evaluates optional automatic trip detection once per second.
     * - Auto-starts after 10 consecutive seconds >= 10 mph (16.1 km/h).
     * - Auto-stops an auto-detected trip after 180 consecutive seconds < 2 mph (3.2 km/h).
     * Manual trips are never auto-stopped.
     */
    suspend fun evaluateAutoTripTick(
        effectiveSpeedKmh: Double?,
        autoDetectionEnabled: Boolean
    ) {
        if (!autoDetectionEnabled) {
            sustainedMovingSec = 0
            sustainedStoppedSec = 0
            return
        }
        val speedMph = (effectiveSpeedKmh ?: 0.0) * 0.621371192
        val active = _activeJourney.value
        if (!active.isRecordingJourney) {
            if (speedMph >= 10.0) {
                sustainedMovingSec++
                if (sustainedMovingSec >= 10) {
                    sustainedMovingSec = 0
                    startRecording(autoDetected = true)
                }
            } else {
                sustainedMovingSec = 0
            }
        } else if (active.autoDetected) {
            if (speedMph < 2.0) {
                sustainedStoppedSec++
                if (sustainedStoppedSec >= 180) {
                    sustainedStoppedSec = 0
                    stopRecording()
                }
            } else {
                sustainedStoppedSec = 0
            }
        }
    }

    private fun startElapsedTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                val active = _activeJourney.value
                if (!active.isRecordingJourney) break
                val elapsed = ((clockMs() - active.startTimeMs) / 1000L).coerceAtLeast(0L)
                _activeJourney.update { it.copy(elapsedSec = elapsed) }
            }
        }
    }
}
