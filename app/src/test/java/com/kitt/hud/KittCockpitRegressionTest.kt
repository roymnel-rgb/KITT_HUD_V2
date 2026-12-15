package com.kitt.hud

import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.data.model.CockpitDestination
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.economy.FuelEconomyRepository
import com.kitt.hud.engine.nav.NavigationStateEngine
import com.kitt.hud.engine.obd.ObdProtocolParser
import com.kitt.hud.engine.sensors.GpsAndCompassEngine
import com.kitt.hud.engine.voice.VoiceCommandAction
import com.kitt.hud.engine.voice.VoiceCommandParser
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.ObdTelemetrySlot
import com.kitt.hud.data.model.TurquoiseDisplayMode
import com.kitt.hud.ui.components.TACHOMETER_LED_SEGMENT_COUNT
import com.kitt.hud.ui.components.TelemetryZone
import com.kitt.hud.ui.components.charToSegmentMask
import com.kitt.hud.ui.components.evaluateSlotReading
import com.kitt.hud.ui.components.formatTurquoiseReadout
import com.kitt.hud.viewmodel.CockpitViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KittCockpitRegressionTest {

    @Test
    fun `obd parser enforces strict read only policy`() {
        assertTrue(ObdProtocolParser.isCommandReadOnlySafe("010D"))
        assertTrue(ObdProtocolParser.isCommandReadOnlySafe("010C"))
        assertTrue(ObdProtocolParser.isCommandReadOnlySafe("ATRV"))
        assertFalse(ObdProtocolParser.isCommandReadOnlySafe("04"))
        assertFalse(ObdProtocolParser.isCommandReadOnlySafe("2E1234"))
        assertFalse(ObdProtocolParser.isCommandReadOnlySafe("3101"))
        assertFalse(ObdProtocolParser.isCommandReadOnlySafe("14FFFFFF"))
    }

    @Test
    fun `obd parser decodes standard speed rpm fuel coolant voltage and rejects errors`() {
        assertEquals(100.0, ObdProtocolParser.parseSpeedKmh("41 0D 64\r>")!!, 0.001)
        assertEquals(2500, ObdProtocolParser.parseRpm("41 0C 27 10\r>"))
        assertEquals(50.196, ObdProtocolParser.parseFuelLevelPct("41 2F 80")!!, 0.05)
        assertEquals(90.0, ObdProtocolParser.parseCoolantTempC("41 05 82")!!, 0.001)
        assertEquals(14.25, ObdProtocolParser.parseControlModuleVoltage("41 42 37 AA")!!, 0.01)
        assertEquals(13.9, ObdProtocolParser.parseAdapterBatteryVoltage("13.9V\r>")!!, 0.01)

        assertNull(ObdProtocolParser.parseSpeedKmh("NO DATA"))
        assertNull(ObdProtocolParser.parseRpm("UNABLE TO CONNECT"))
        assertNull(ObdProtocolParser.parseRpm("7F 01 12"))
        assertNull(ObdProtocolParser.parseRpm("41 0C 1A")) // truncated single byte
    }

    @Test
    fun `obd parser decodes supported pid bitmask`() {
        // 0xBE1FA813 -> standard common bitmask including 010C (bit 11) and 010D (bit 12)
        val pids = ObdProtocolParser.parseSupportedPids("41 00 BE 1F A8 13", "0100")
        assertTrue("010C" in pids)
        assertTrue("010D" in pids)
        assertTrue("0105" in pids)
    }

    @Test
    fun `drive display prefers obd speed and uses gps only as fallback`() {
        val cfg = CockpitSettings(speedUnit = SpeedUnit.MPH)
        val gps = GpsState(hasFix = true, speedKmh = 80.467) // 50 mph
        val obdTel = VehicleTelemetry(obdSpeedKmh = 96.56, rpm = 2200, fuelLevelPct = 50.0) // 60 mph

        val withObd = CockpitViewModel.computeDriveDisplayState(obdTel, gps, cfg, measuredAverageMpg = 24.0)
        assertEquals(SpeedSource.OBD_II, withObd.speedSource)
        assertEquals(60, withObd.speedDisplayValue)
        assertEquals(2200, withObd.rpm)
        assertEquals(50.0 / 100.0 * 17.9 * 24.0, withObd.estimatedRangeMiles!!, 0.01)

        // When OBD is absent, GPS acts as fallback, RPM stays strictly null (never fabricated)
        val gpsFallback = CockpitViewModel.computeDriveDisplayState(VehicleTelemetry(), gps, cfg, null)
        assertEquals(SpeedSource.GPS, gpsFallback.speedSource)
        assertEquals(50, gpsFallback.speedDisplayValue)
        assertNull(gpsFallback.rpm)
        assertNull(gpsFallback.estimatedRangeMiles)

        // When both absent, display stays null so UI renders dashes
        val offline = CockpitViewModel.computeDriveDisplayState(VehicleTelemetry(), GpsState(), cfg, null)
        assertEquals(SpeedSource.NONE, offline.speedSource)
        assertNull(offline.speedDisplayValue)
        assertNull(offline.rpm)
    }

    @Test
    fun `tachometer specification has exactly 48 led segments and valid 7-segment masks`() {
        assertEquals(48, TACHOMETER_LED_SEGMENT_COUNT)
        assertEquals(0b1111111, charToSegmentMask('8'))
        assertEquals(0b1000000, charToSegmentMask('-'))
        assertEquals(0b0000000, charToSegmentMask(' '))
    }

    @Test
    fun `economy repository computes gross net upside cashback and refill estimate`() {
        val now = System.currentTimeMillis()
        val entries = listOf(
            FuelEntryEntity(
                id = 1,
                timestampMs = now,
                stationName = "BP",
                stationAddress = "1979 US-27, Carrollton, Georgia 30116",
                fuelGrade = "Regular 87",
                gallons = 12.0,
                pricePerGallon = 3.00,
                grossCost = 36.00,
                expectedCashbackPerGallon = 0.15,
                confirmedCashbackTotal = 1.80,
                cashbackConfirmed = true,
                tripMilesSinceLastFill = 288.0
            )
        )
        val summary = FuelEconomyRepository.computeSummary(entries, emptyList(), now)
        assertEquals(36.00, summary.monthlyGrossSpend, 0.01)
        assertEquals(34.20, summary.monthlyNetSpend, 0.01)
        assertEquals(1.80, summary.totalExpectedCashback, 0.01)
        assertEquals(1.80, summary.totalConfirmedCashback, 0.01)
        assertEquals(24.0, summary.averageMpg!!, 0.01)

        // 17.9 gal tank at 25% -> 13.425 gal needed
        assertEquals(13.425, FuelEconomyRepository.estimateRefillGallons(25.0, 17.9)!!, 0.001)
        assertNull(FuelEconomyRepository.estimateRefillGallons(null, 17.9))
    }

    @Test
    fun `voice command parser and nav maneuver parser classify actions accurately`() {
        assertEquals(VoiceCommandAction.Navigate(CockpitDestination.AR_NAVIGATION), VoiceCommandParser.parse("Open vision camera"))
        assertEquals(VoiceCommandAction.ToggleGaugeMode, VoiceCommandParser.parse("Switch to analogue gauges"))
        assertEquals(VoiceCommandAction.RequestStatusReport, VoiceCommandParser.parse("KITT status report"))
        assertEquals(ManeuverType.TURN_LEFT, NavigationStateEngine.parseManeuverKeyword("Turn left onto US-27"))
        assertEquals(ManeuverType.ROUNDABOUT, NavigationStateEngine.parseManeuverKeyword("Enter roundabout"))
        assertEquals("NE", GpsAndCompassEngine.degreesToCardinal(45f))
        assertEquals("N", GpsAndCompassEngine.degreesToCardinal(359f))
    }

    @Test
    fun `evaluateSlotReading enforces sensor thresholds zero fabrication and strict MAP minus BARO turbo boost`() {
        val settings = CockpitSettings(speedUnit = SpeedUnit.MPH)
        val empty = VehicleTelemetry()

        // Every default slot must display "---" and isAvailable = false when telemetry is missing
        ObdTelemetrySlot.DEFAULT_SIX.forEach { slot ->
            val r = evaluateSlotReading(slot, empty, settings)
            assertFalse("Slot $slot must be unavailable without OBD data", r.isAvailable)
            assertEquals("---", r.formattedValue)
            assertNull(r.normalizedFraction)
        }

        // Raw MAP alone without Barometric pressure MUST NOT be labeled as Turbo Boost
        val mapOnly = VehicleTelemetry(intakeManifoldKpa = 140.0, barometricKpa = null)
        val boostMissingBaro = evaluateSlotReading(ObdTelemetrySlot.TURBO_BOOST, mapOnly, settings)
        assertFalse(boostMissingBaro.isAvailable)
        assertEquals("---", boostMissingBaro.formattedValue)

        // Vacuum (MAP < BARO) vs Positive Boost (MAP > BARO)
        val vacuumTel = VehicleTelemetry(intakeManifoldKpa = 45.0, barometricKpa = 101.0)
        val vacuumRead = evaluateSlotReading(ObdTelemetrySlot.TURBO_BOOST, vacuumTel, settings)
        assertTrue(vacuumRead.isAvailable)
        assertTrue("Expected VAC prefix for negative boost, got ${vacuumRead.formattedValue}", vacuumRead.formattedValue.startsWith("VAC -"))
        assertEquals(TelemetryZone.NORMAL, vacuumRead.currentZone)

        val highBoostTel = VehicleTelemetry(intakeManifoldKpa = 230.0, barometricKpa = 101.0) // ~18.7 PSI
        val highBoostRead = evaluateSlotReading(ObdTelemetrySlot.TURBO_BOOST, highBoostTel, settings)
        assertTrue(highBoostRead.isAvailable)
        assertTrue("Expected +PSI for positive boost, got ${highBoostRead.formattedValue}", highBoostRead.formattedValue.startsWith("+") && highBoostRead.formattedValue.endsWith("PSI"))
        assertEquals(TelemetryZone.RED, highBoostRead.currentZone)

        // Sensor-specific warning zones: low voltage & low fuel & hot coolant
        val warnTel = VehicleTelemetry(
            coolantTempC = 108.0,
            fuelLevelPct = 10.0,
            controlModuleVoltage = 11.7,
            intakeAirTempC = 55.0,
            engineLoadPct = 94.0
        )
        assertEquals(TelemetryZone.RED, evaluateSlotReading(ObdTelemetrySlot.COOLANT_TEMP, warnTel, settings).currentZone)
        assertEquals(TelemetryZone.RED, evaluateSlotReading(ObdTelemetrySlot.FUEL_LEVEL, warnTel, settings).currentZone)
        assertEquals(TelemetryZone.RED, evaluateSlotReading(ObdTelemetrySlot.CONTROL_VOLTAGE, warnTel, settings).currentZone)
        assertEquals(TelemetryZone.AMBER, evaluateSlotReading(ObdTelemetrySlot.INTAKE_AIR_TEMP, warnTel, settings).currentZone)
        assertEquals(TelemetryZone.RED, evaluateSlotReading(ObdTelemetrySlot.ENGINE_LOAD, warnTel, settings).currentZone)
    }

    @Test
    fun `formatTurquoiseReadout formats all four modes cleanly from real state`() {
        val display = DriveDisplayState(
            estimatedRangeMiles = 245.4,
            tripDistanceMiles = 12.6,
            tripDurationSec = 3725L // 01:02:05
        )
        val compass = CompassState(headingDeg = 90f, cardinal = "E", source = "MAG")

        assertEquals("012.6 MI", formatTurquoiseReadout(TurquoiseDisplayMode.TRIP_DISTANCE, display, compass, SpeedUnit.MPH))
        assertEquals("RNG 245 MI", formatTurquoiseReadout(TurquoiseDisplayMode.ESTIMATED_RANGE, display, compass, SpeedUnit.MPH))
        assertEquals("T 01:02:05", formatTurquoiseReadout(TurquoiseDisplayMode.JOURNEY_DURATION, display, compass, SpeedUnit.MPH))
        assertEquals("E   090", formatTurquoiseReadout(TurquoiseDisplayMode.COMPASS_HEADING, display, compass, SpeedUnit.MPH))

        // Unavailable range & compass render dashes
        assertEquals("RNG --- MI", formatTurquoiseReadout(TurquoiseDisplayMode.ESTIMATED_RANGE, DriveDisplayState(), CompassState(), SpeedUnit.MPH))
        assertEquals("HDG  ---", formatTurquoiseReadout(TurquoiseDisplayMode.COMPASS_HEADING, DriveDisplayState(), CompassState(), SpeedUnit.MPH))
    }
}
