package com.kitt.hud.engine.obd

import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import kotlin.math.roundToInt

/**
 * Single centralized speed-selection and telemetry-freshness engine used across the entire
 * K.I.T.T. cockpit (Digital DRIVE, Porsche Analogue DRIVE, VISION AR, LINK, MEMORY).
 *
 * Priority rules:
 * 1. Fresh, valid OBD-II vehicle speed (PID 010D) — including valid 0.0 km/h — retained across
 *    short bounded gaps to prevent jittery fallback after a single missed frame. Zero artificial
 *    speed offsets.
 * 2. Fresh GPS speed strictly when OBD-II speed is unavailable or stale.
 * 3. Unavailable (null / SpeedSource.NONE) when neither source is fresh and valid.
 *
 * RPM originates strictly from fresh valid OBD-II PID 010C (genuine 0 RPM is valid; missing/stale -> null).
 */
object SpeedAndTelemetrySelector {

    const val KMH_TO_MPH = 0.62137119223733

    /** Bounded freshness hold so one delayed OBD response doesn't drop immediately to GPS. */
    const val OBD_SPEED_FRESHNESS_MS = 3_500L
    const val OBD_RPM_FRESHNESS_MS = 3_500L
    const val GPS_SPEED_FRESHNESS_MS = 5_000L

    /** Per-sensor staleness bounds for auxiliary telemetry instruments. */
    const val AUX_FAST_FRESHNESS_MS = 12_000L   // MAP, Engine Load, Throttle
    const val AUX_SLOW_FRESHNESS_MS = 45_000L   // Coolant, Oil Temp, Fuel, Intake Air, Voltage, Baro

    fun kmhToMph(kmh: Double): Double = kmh * KMH_TO_MPH

    fun convertSpeed(kmh: Double, unit: SpeedUnit): Double =
        if (unit == SpeedUnit.MPH) kmhToMph(kmh) else kmh

    /**
     * Applies the user's speed calibration trim to a raw OBD-II km/h reading.
     * PID 010D reports integer km/h (0.62 mph steps) and vehicle dash speedometers
     * commonly over-read by design, so the raw ECU value can sit 1-2 mph below the
     * dash at highway speed. Default factor 1.0 = raw ECU, no artificial offset.
     * Only OBD speed is trimmed; GPS speed is ground truth and stays uncalibrated.
     */
    fun calibratedObdKmh(rawObdKmh: Double, calibrationFactor: Double): Double =
        rawObdKmh * calibrationFactor.coerceIn(0.90, 1.10)

    /**
     * Checks whether [sampleEpochMs] is within [maxAgeMs] of [nowMs].
     * Allows up to 2s of minor backward system-clock NTP adjustment so fresh OBD frames
     * are never falsely rejected as stale.
     */
    fun isSampleFresh(sampleEpochMs: Long, nowMs: Long, maxAgeMs: Long): Boolean {
        if (sampleEpochMs <= 0L) return true // Backwards-compatible for stateless test models
        val age = nowMs - sampleEpochMs
        return age in -2_000L..maxAgeMs
    }

    /**
     * Independently prunes stale sensor readings so every gauge reverts to "---"/"N/A" when its
     * specific PID stops updating, without discarding still-fresh sensors.
     */
    fun pruneStaleTelemetry(current: VehicleTelemetry, nowMs: Long): VehicleTelemetry {
        val speedFresh = current.obdSpeedKmh != null &&
            isSampleFresh(current.lastSpeedUpdateMs, nowMs, OBD_SPEED_FRESHNESS_MS)
        val rpmFresh = current.rpm != null &&
            isSampleFresh(current.lastRpmUpdateMs, nowMs, OBD_RPM_FRESHNESS_MS)

        val coolantTs = if (current.lastCoolantUpdateMs > 0L) current.lastCoolantUpdateMs else current.lastAuxUpdateMs
        val fuelTs = if (current.lastFuelUpdateMs > 0L) current.lastFuelUpdateMs else current.lastAuxUpdateMs
        val iatTs = if (current.lastIntakeAirUpdateMs > 0L) current.lastIntakeAirUpdateMs else current.lastAuxUpdateMs
        val oilTs = if (current.lastOilTempUpdateMs > 0L) current.lastOilTempUpdateMs else current.lastAuxUpdateMs
        val mapTs = if (current.lastMapUpdateMs > 0L) current.lastMapUpdateMs else current.lastAuxUpdateMs
        val baroTs = if (current.lastBaroUpdateMs > 0L) current.lastBaroUpdateMs else current.lastAuxUpdateMs
        val voltTs = if (current.lastVoltageUpdateMs > 0L) current.lastVoltageUpdateMs else current.lastAuxUpdateMs
        val loadTs = if (current.lastLoadUpdateMs > 0L) current.lastLoadUpdateMs else current.lastAuxUpdateMs
        val throttleTs = if (current.lastThrottleUpdateMs > 0L) current.lastThrottleUpdateMs else current.lastAuxUpdateMs

        val coolantFresh = current.coolantTempC != null && isSampleFresh(coolantTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val fuelFresh = current.fuelLevelPct != null && isSampleFresh(fuelTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val iatFresh = current.intakeAirTempC != null && isSampleFresh(iatTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val oilFresh = current.engineOilTempC != null && isSampleFresh(oilTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val mapFresh = current.intakeManifoldKpa != null && isSampleFresh(mapTs, nowMs, AUX_FAST_FRESHNESS_MS)
        val baroFresh = current.barometricKpa != null && isSampleFresh(baroTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val ctrlVoltFresh = current.controlModuleVoltage != null && isSampleFresh(voltTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val battVoltFresh = current.adapterBatteryVoltage != null && isSampleFresh(voltTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        val loadFresh = current.engineLoadPct != null && isSampleFresh(loadTs, nowMs, AUX_FAST_FRESHNESS_MS)
        val throttleFresh = current.throttlePct != null && isSampleFresh(throttleTs, nowMs, AUX_FAST_FRESHNESS_MS)

        return current.copy(
            obdSpeedKmh = if (speedFresh) current.obdSpeedKmh else null,
            rpm = if (rpmFresh) current.rpm else null,
            coolantTempC = if (coolantFresh) current.coolantTempC else null,
            fuelLevelPct = if (fuelFresh) current.fuelLevelPct else null,
            intakeAirTempC = if (iatFresh) current.intakeAirTempC else null,
            engineOilTempC = if (oilFresh) current.engineOilTempC else null,
            intakeManifoldKpa = if (mapFresh) current.intakeManifoldKpa else null,
            barometricKpa = if (baroFresh) current.barometricKpa else null,
            controlModuleVoltage = if (ctrlVoltFresh) current.controlModuleVoltage else null,
            adapterBatteryVoltage = if (battVoltFresh) current.adapterBatteryVoltage else null,
            engineLoadPct = if (loadFresh) current.engineLoadPct else null,
            throttlePct = if (throttleFresh) current.throttlePct else null
        )
    }

    fun selectSpeedAndDriveDisplay(
        telemetry: VehicleTelemetry,
        gps: GpsState,
        settings: CockpitSettings,
        measuredAverageMpg: Double?,
        nowMs: Long = System.currentTimeMillis(),
        tripDistanceMiles: Double = 0.0,
        tripDurationSec: Long = 0L
    ): DriveDisplayState {
        // Fresh OBD-II speed (including valid 0.0 km/h) strictly overrides GPS
        val freshObdSpeed = telemetry.obdSpeedKmh?.takeIf { spd ->
            spd >= 0.0 && isSampleFresh(telemetry.lastSpeedUpdateMs, nowMs, OBD_SPEED_FRESHNESS_MS)
        }
        val freshGpsSpeed = if (gps.hasFix && gps.speedKmh != null && gps.speedKmh >= 0.0 &&
            isSampleFresh(gps.lastFixEpochMs, nowMs, GPS_SPEED_FRESHNESS_MS)
        ) {
            gps.speedKmh
        } else {
            null
        }
        val freshRpm = telemetry.rpm?.takeIf { r ->
            r >= 0 && isSampleFresh(telemetry.lastRpmUpdateMs, nowMs, OBD_RPM_FRESHNESS_MS)
        }
        val freshFuelPct = telemetry.fuelLevelPct?.takeIf {
            val fuelTs = if (telemetry.lastFuelUpdateMs > 0L) telemetry.lastFuelUpdateMs else telemetry.lastAuxUpdateMs
            isSampleFresh(fuelTs, nowMs, AUX_SLOW_FRESHNESS_MS)
        }

        val (rawKmh, source, sampleTs) = when {
            freshObdSpeed != null -> Triple(freshObdSpeed, SpeedSource.OBD_II, telemetry.lastSpeedUpdateMs)
            freshGpsSpeed != null -> Triple(freshGpsSpeed, SpeedSource.GPS, gps.lastFixEpochMs)
            else -> Triple(null, SpeedSource.NONE, 0L)
        }

        // Calibration trim applies to OBD-II speed only; GPS remains uncalibrated truth.
        val displayKmh = if (source == SpeedSource.OBD_II) {
            rawKmh?.let { calibratedObdKmh(it, settings.speedCalibrationFactor) }
        } else {
            rawKmh
        }
        val exactUnitSpeed = displayKmh?.let { kmh ->
            convertSpeed(kmh, settings.speedUnit).toFloat().coerceIn(0f, 999f)
        }
        val displaySpeed = exactUnitSpeed?.roundToInt()?.coerceIn(0, 999)

        // Raw (uncalibrated) ECU vs GPS delta, so LINK diagnostics stay an honest cross-check.
        val deltaKmh = if (freshObdSpeed != null && freshGpsSpeed != null) {
            freshObdSpeed - freshGpsSpeed
        } else {
            null
        }

        val mpg = measuredAverageMpg ?: settings.baselineMpg
        val rangeMiles = freshFuelPct?.let { pct ->
            (pct.coerceIn(0.0, 100.0) / 100.0) * settings.fuelTankCapacityGallons * mpg
        }

        return DriveDisplayState(
            speedDisplayValue = displaySpeed,
            exactSpeedValue = exactUnitSpeed,
            speedSource = source,
            speedSampleEpochMs = sampleTs,
            rpmSampleEpochMs = if (freshRpm != null) telemetry.lastRpmUpdateMs else 0L,
            ecuGpsDeltaKmh = deltaKmh,
            rpm = freshRpm,
            estimatedRangeMiles = rangeMiles,
            tripDistanceMiles = tripDistanceMiles,
            tripDurationSec = tripDurationSec
        )
    }
}
