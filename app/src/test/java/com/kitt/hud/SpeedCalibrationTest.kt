package com.kitt.hud

import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.obd.ObdProtocolParser
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Speed accuracy: PID 010D is integer km/h, conversion must be exact, display
 * rounds to nearest (never truncates), and the user calibration trim applies
 * to OBD speed only — GPS stays uncalibrated ground truth. RPM untouched.
 */
class SpeedCalibrationTest {

    @Test
    fun kmhToMphConversionIsExact() {
        assertEquals(62.137119223733, SpeedAndTelemetrySelector.kmhToMph(100.0), 1e-9)
        assertEquals(0.62137119223733, SpeedAndTelemetrySelector.KMH_TO_MPH, 0.0)
    }

    @Test
    fun pid010dParsesIntegerKmh() {
        // 0x64 = 100 km/h; quantization is inherent: 1 km/h steps = 0.62 mph steps.
        assertEquals(100.0, ObdProtocolParser.parseSpeedKmh("41 0D 64")!!, 0.0)
        assertEquals(0.0, ObdProtocolParser.parseSpeedKmh("410D00")!!, 0.0)
    }

    @Test
    fun displayRoundsToNearestNotTruncates() {
        val now = 1_000_000L
        // 97 km/h = 60.27 mph -> 60; 98 km/h = 60.89 mph -> 61 (truncation would give 60).
        val tel98 = VehicleTelemetry(obdSpeedKmh = 98.0, lastSpeedUpdateMs = now)
        val d = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            tel98, GpsState(), CockpitSettings(speedUnit = SpeedUnit.MPH), null, nowMs = now
        )
        assertEquals(61, d.speedDisplayValue)
        assertEquals(SpeedSource.OBD_II, d.speedSource)
    }

    @Test
    fun calibrationTrimAppliesToObdSpeed() {
        val now = 1_000_000L
        // Raw ECU 97 km/h = 60.3 mph; dash reads 62 -> +3% trim = 62.1 mph -> displays 62.
        val tel = VehicleTelemetry(obdSpeedKmh = 97.0, lastSpeedUpdateMs = now)
        val raw = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            tel, GpsState(), CockpitSettings(), null, nowMs = now
        )
        val trimmed = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            tel, GpsState(), CockpitSettings(speedCalibrationFactor = 1.03), null, nowMs = now
        )
        assertEquals(60, raw.speedDisplayValue)
        assertEquals(62, trimmed.speedDisplayValue)
    }

    @Test
    fun calibrationFactorIsClamped() {
        assertEquals(110.0, SpeedAndTelemetrySelector.calibratedObdKmh(100.0, 1.50), 1e-9)
        assertEquals(90.0, SpeedAndTelemetrySelector.calibratedObdKmh(100.0, 0.50), 1e-9)
        assertEquals(100.0, SpeedAndTelemetrySelector.calibratedObdKmh(100.0, 1.0), 1e-9)
        assertEquals(0.0, SpeedAndTelemetrySelector.calibratedObdKmh(0.0, 1.10), 0.0)
    }

    @Test
    fun gpsSpeedIsNeverTrimmed() {
        val now = 1_000_000L
        val gps = GpsState(hasFix = true, speedKmh = 97.0, lastFixEpochMs = now)
        val d = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            VehicleTelemetry(), gps,
            CockpitSettings(speedCalibrationFactor = 1.10), null, nowMs = now
        )
        assertEquals(SpeedSource.GPS, d.speedSource)
        assertEquals(60, d.speedDisplayValue) // 97 km/h raw, no +10%
    }

    @Test
    fun ecuGpsDeltaStaysRawForHonestDiagnostics() {
        val now = 1_000_000L
        val tel = VehicleTelemetry(obdSpeedKmh = 97.0, lastSpeedUpdateMs = now)
        val gps = GpsState(hasFix = true, speedKmh = 100.0, lastFixEpochMs = now)
        val d = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            tel, gps, CockpitSettings(speedCalibrationFactor = 1.03), null, nowMs = now
        )
        assertEquals(-3.0, d.ecuGpsDeltaKmh!!, 1e-9)
    }
}
