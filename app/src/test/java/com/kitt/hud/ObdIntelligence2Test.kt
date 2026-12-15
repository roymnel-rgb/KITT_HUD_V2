package com.kitt.hud

import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.obd.AdaptivePidScheduler
import com.kitt.hud.engine.obd.Elm327SessionController
import com.kitt.hud.engine.obd.ObdProtocolParser
import com.kitt.hud.engine.obd.ObdTransport
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ObdIntelligence2Test {

    @Test
    fun `read only policy strictly allows standard AT and Mode 01 and blocks write clear or undocumented commands`() {
        ObdProtocolParser.INIT_COMMANDS.forEach { cmd ->
            assertTrue("Init command $cmd must be allowed", ObdProtocolParser.isCommandReadOnlySafe(cmd))
        }
        listOf("0100", "0120", "0140", "010C", "010D", "0105", "010F", "010B", "0133", "012F", "0142", "0104", "0111", "ATRV", "ATDPN")
            .forEach { assertTrue("Read-only command $it must be allowed", ObdProtocolParser.isCommandReadOnlySafe(it)) }

        listOf("04", "14FFFFFF", "2E1234", "2F1234", "3101", "3B01", "1101", "22F40D", "03", "ATPP", "")
            .forEach { assertFalse("Command $it must be blocked", ObdProtocolParser.isCommandReadOnlySafe(it)) }
    }

    @Test
    fun `elm327 init validation and messy real world response parsing`() {
        assertTrue(ObdProtocolParser.isValidElmInitResponse("ATZ", "ATZ\r\rELM327 v1.5\r\r>"))
        assertTrue(ObdProtocolParser.isValidElmInitResponse("ATE0", "ATE0\rOK\r>"))
        assertTrue(ObdProtocolParser.isValidElmInitResponse("ATSP0", "OK\r>"))
        assertFalse(ObdProtocolParser.isValidElmInitResponse("ATZ", ""))
        assertFalse(ObdProtocolParser.isValidElmInitResponse("ATE0", "?\r>"))
        assertEquals("ELM327 V1.5", ObdProtocolParser.extractElmVersion("ATZ\r\rELM327 v1.5\r>"))
        assertEquals("ISO 15765-4 CAN (11-bit 500k)", ObdProtocolParser.describeProtocolCode("A6\r>"))

        // SEARCHING... and BUS INIT: ...OK before valid SAE frames must NOT be rejected
        assertEquals(1850, ObdProtocolParser.parseRpm("SEARCHING...\r41 0C 1C E8\r>"))
        assertEquals(1000, ObdProtocolParser.parseRpm("BUS INIT: ...OK\r410C0FA0\r>"))
        assertEquals(64.0, ObdProtocolParser.parseSpeedKmh("010D\r410D40\r>")!!, 0.001)

        // Error responses must be rejected cleanly
        listOf("NO DATA", "UNABLE TO CONNECT", "CAN ERROR", "BUS INIT: ERROR", "STOPPED", "?", "7F 01 12", "")
            .forEach { err ->
                assertNull("Expected null RPM for '$err'", ObdProtocolParser.parseRpm(err))
                assertNull("Expected null speed for '$err'", ObdProtocolParser.parseSpeedKmh(err))
            }
    }

    @Test
    fun `rpm and speed decoding handle genuine zero values and exact mph conversion without correction factors`() {
        // Genuine 0 RPM (engine off / auto start-stop) must decode as 0, never null
        assertEquals(0, ObdProtocolParser.parseRpm("41 0C 00 00\r>"))
        assertEquals(750, ObdProtocolParser.parseRpm("41 0C 0B B8\r>"))
        assertEquals(2450, ObdProtocolParser.parseRpm("410C2648>"))
        assertEquals(6500, ObdProtocolParser.parseRpm("41 0C 65 90\r>"))

        // Genuine 0 km/h (stationary vehicle) must decode as 0.0, never null
        assertEquals(0.0, ObdProtocolParser.parseSpeedKmh("41 0D 00\r>")!!, 0.0001)
        assertEquals(100.0, ObdProtocolParser.parseSpeedKmh("41 0D 64\r>")!!, 0.0001)
        assertEquals(255.0, ObdProtocolParser.parseSpeedKmh("41 0D FF\r>")!!, 0.0001)

        // Exact international statute mile conversion (100 km/h = 62.137119 mph, no arbitrary scaling)
        assertEquals(62.1371, SpeedAndTelemetrySelector.convertSpeed(100.0, SpeedUnit.MPH), 0.001)
        assertEquals(100.0, SpeedAndTelemetrySelector.convertSpeed(100.0, SpeedUnit.KMH), 0.001)
    }

    @Test
    fun `multi ecu supported pid discovery unions bitmaps across pcm and tcm responses`() {
        // Simulate 2020 Ford Explorer where TCM responds first with minimal PIDs and PCM responds second with full engine PIDs
        val multiEcu0100 = "SEARCHING...\r410000180001\r4100BE3FA813\r>"
        val supported = ObdProtocolParser.parseSupportedPids(multiEcu0100, "0100")

        assertTrue("010C (RPM) must be discovered", "010C" in supported)
        assertTrue("010D (Speed) must be discovered", "010D" in supported)
        assertTrue("0105 (Coolant) from PCM must not be hidden by TCM", "0105" in supported)
        assertTrue("010B (MAP) from PCM must be discovered", "010B" in supported)
        assertTrue("010F (Intake Air) from PCM must be discovered", "010F" in supported)
        assertTrue("0120 continuation flag must be discovered", "0120" in supported)

        // Verify 0120 and 0140 offsets
        // 0120 with bit 0x2F (bit index 14 -> 0x21 + 14 = 0x2F) and 0x33 (bit index 18 -> 0x21 + 18 = 0x33) and 0x40 (bit 31)
        val mask20 = (1L shl (31 - 14)) or (1L shl (31 - 18)) or 1L
        val hex20 = String.format("4120%08X", mask20)
        val pids20 = ObdProtocolParser.parseSupportedPids(hex20, "0120")
        assertTrue("012F" in pids20)
        assertTrue("0133" in pids20)
        assertTrue("0140" in pids20)

        // 0140 with 0142 (bit index 1 -> 0x41 + 1 = 0x42)
        val mask40 = 1L shl (31 - 1)
        val pids40 = ObdProtocolParser.parseSupportedPids(String.format("4140%08X", mask40), "0140")
        assertTrue("0142" in pids40)
    }

    @Test
    fun `all six drive telemetry pids decode accurately using sae formulas`() {
        val now = 1_000_000L
        var tel = VehicleTelemetry()

        val updates = listOf(
            "0105" to "410582>",        // Coolant: 130 - 40 = 90°C
            "010F" to "410F48>",        // Intake Air: 72 - 40 = 32°C
            "010B" to "410B87>",        // MAP: 135 kPa
            "0133" to "413365>",        // Baro: 101 kPa -> Boost = (135 - 101) * 0.1450377 = +4.93 PSI
            "012F" to "412FC0>",        // Fuel: 192 * 100 / 255 = 75.29%
            "0142" to "41423778>",      // Control Voltage: 0x3778 = 14200 / 1000 = 14.20V
            "0104" to "410466>"         // Engine Load: 102 * 100 / 255 = 40.0%
        )
        for ((cmd, raw) in updates) {
            val (next, ok) = Elm327SessionController.applyParsedPid(cmd, raw, tel, now)
            assertTrue("Expected $cmd to parse cleanly", ok)
            tel = next
        }

        assertEquals(90.0, tel.coolantTempC!!, 0.01)
        assertEquals(32.0, tel.intakeAirTempC!!, 0.01)
        assertEquals(135.0, tel.intakeManifoldKpa!!, 0.01)
        assertEquals(101.0, tel.barometricKpa!!, 0.01)
        assertEquals((135.0 - 101.0) * 0.1450377, tel.boostPsi!!, 0.01)
        assertEquals(75.294, tel.fuelLevelPct!!, 0.05)
        assertEquals(14.20, tel.controlModuleVoltage!!, 0.01)
        assertEquals(40.0, tel.engineLoadPct!!, 0.05)
    }

    @Test
    fun `centralized speed selector honors bounded freshness hold zero values and stale data rejection`() {
        val cfg = CockpitSettings(speedUnit = SpeedUnit.MPH)
        val t0 = 500_000L

        // 1. Fresh OBD-II speed wins over GPS even across a 2.5s hold gap (< 3.5s bound)
        val freshTel = VehicleTelemetry(
            obdSpeedKmh = 96.56, // 60 mph
            rpm = 2100,
            lastSpeedUpdateMs = t0,
            lastRpmUpdateMs = t0
        )
        val freshGps = GpsState(hasFix = true, speedKmh = 80.467, lastFixEpochMs = t0 + 2500L) // 50 mph
        val held = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(freshTel, freshGps, cfg, null, nowMs = t0 + 2500L)
        assertEquals(SpeedSource.OBD_II, held.speedSource)
        assertEquals(60, held.speedDisplayValue)
        assertEquals(2100, held.rpm)

        // 2. Genuine 0 km/h and 0 RPM from fresh OBD-II remain valid OBD-II (do NOT fall back to GPS or dashes)
        val zeroTel = VehicleTelemetry(obdSpeedKmh = 0.0, rpm = 0, lastSpeedUpdateMs = t0, lastRpmUpdateMs = t0)
        val zeroDisplay = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(zeroTel, freshGps, cfg, null, nowMs = t0 + 500L)
        assertEquals(SpeedSource.OBD_II, zeroDisplay.speedSource)
        assertEquals(0, zeroDisplay.speedDisplayValue)
        assertEquals(0, zeroDisplay.rpm)

        // 3. Stale OBD-II (> 3.5s) falls back to fresh GPS and clears stale RPM to null
        val staleObdTime = t0 + SpeedAndTelemetrySelector.OBD_SPEED_FRESHNESS_MS + 500L
        val gpsStillFresh = GpsState(hasFix = true, speedKmh = 80.467, lastFixEpochMs = staleObdTime - 500L)
        val fallback = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(freshTel, gpsStillFresh, cfg, null, nowMs = staleObdTime)
        assertEquals(SpeedSource.GPS, fallback.speedSource)
        assertEquals(50, fallback.speedDisplayValue)
        assertNull("Stale RPM must revert to null (dashes)", fallback.rpm)

        // 4. Both OBD-II and GPS stale -> unavailable (null + NONE)
        val bothStaleTime = t0 + 10_000L
        val unavailable = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(freshTel, freshGps, cfg, null, nowMs = bothStaleTime)
        assertEquals(SpeedSource.NONE, unavailable.speedSource)
        assertNull(unavailable.speedDisplayValue)
        assertNull(unavailable.rpm)

        // 5. Independent per-sensor pruning: stale MAP expires at 13s while fresh Coolant stays valid
        val mixedTel = VehicleTelemetry(
            coolantTempC = 89.0,
            lastCoolantUpdateMs = t0 + 5_000L,
            intakeManifoldKpa = 130.0,
            lastMapUpdateMs = t0,
            barometricKpa = 101.0,
            lastBaroUpdateMs = t0
        )
        val pruned = SpeedAndTelemetrySelector.pruneStaleTelemetry(mixedTel, nowMs = t0 + 13_000L)
        assertEquals(89.0, pruned.coolantTempC!!, 0.01)
        assertNull("Stale MAP (>12s) must be pruned", pruned.intakeManifoldKpa)
        assertNull("Boost must be null once MAP is pruned", pruned.boostPsi)
    }

    @Test
    fun `elm327 handshake distinguishes bt socket from elm init and live ecu verification`() = runBlocking {
        // Case A: Dead/silent socket -> neither ELM nor ECU ready
        val deadTransport = FakeObdTransport(mapOf())
        val deadResult = Elm327SessionController.initializeAndVerifyEcu(deadTransport, settleDelayMs = 0L)
        assertFalse(deadResult.elmInitialized)
        assertFalse(deadResult.ecuResponding)
        assertNotNull(deadResult.errorMessage)

        // Case B: ELM327 initialized OK, but vehicle ignition OFF (UNABLE TO CONNECT) -> ELM ready, ECU false!
        val ignitionOffTransport = FakeObdTransport(
            mapOf(
                "ATZ" to "ELM327 v1.5\r>",
                "ATE0" to "OK\r>",
                "ATL0" to "OK\r>",
                "ATS0" to "OK\r>",
                "ATH0" to "OK\r>",
                "ATSP0" to "OK\r>",
                "0100" to "SEARCHING...\rUNABLE TO CONNECT\r>",
                "010C" to "UNABLE TO CONNECT\r>",
                "010D" to "UNABLE TO CONNECT\r>",
                "ATDPN" to "0\r>"
            )
        )
        val igOffResult = Elm327SessionController.initializeAndVerifyEcu(ignitionOffTransport, settleDelayMs = 0L)
        assertTrue("ELM327 must be reported initialized", igOffResult.elmInitialized)
        assertFalse("ECU must NOT be reported online when ignition is off", igOffResult.ecuResponding)
        assertTrue(igOffResult.errorMessage!!.contains("waiting for vehicle ECU", ignoreCase = true))

        // Case C: Full 2020 Ford Explorer live handshake
        val liveTransport = FakeObdTransport(
            mapOf(
                "ATZ" to "ATZ\rELM327 v1.5\r>",
                "ATE0" to "ATE0\rOK\r>",
                "ATL0" to "OK\r>",
                "ATS0" to "OK\r>",
                "ATH0" to "OK\r>",
                "ATSP0" to "OK\r>",
                "0100" to "SEARCHING...\r4100BE3FA813\r>",
                "0120" to "412080028001\r>",
                "0140" to "414040000000\r>",
                "ATDPN" to "A6\r>",
                "010C" to "410C1AF8\r>", // 1726 RPM
                "010D" to "410D3C\r>"    // 60 km/h
            )
        )
        val liveResult = Elm327SessionController.initializeAndVerifyEcu(liveTransport, settleDelayMs = 0L)
        assertTrue(liveResult.elmInitialized)
        assertTrue(liveResult.ecuResponding)
        assertEquals("ISO 15765-4 CAN (11-bit 500k)", liveResult.protocolName)
        assertTrue("010C" in liveResult.supportedPids)
        assertTrue("010D" in liveResult.supportedPids)
        assertEquals(1726, liveResult.initialTelemetry.rpm)
        assertEquals(60.0, liveResult.initialTelemetry.obdSpeedKmh!!, 0.01)
    }

    @Test
    fun `reconnection backoff adaptive scheduler cooldown and prompt reader behave deterministically`() = runBlocking {
        // Bounded exponential reconnection backoff
        assertEquals(2_000L, Elm327SessionController.reconnectBackoffMs(1))
        assertEquals(3_000L, Elm327SessionController.reconnectBackoffMs(2))
        assertEquals(5_000L, Elm327SessionController.reconnectBackoffMs(3))
        assertEquals(12_000L, Elm327SessionController.reconnectBackoffMs(10))

        // Adaptive scheduler warms up all 6 DRIVE PIDs and puts failing PID on 60s cooldown
        val scheduler = AdaptivePidScheduler(emptySet(), cooldownMs = 60_000L)
        val now = 10_000L
        val warmed = (0 until 20).mapNotNull { scheduler.nextAuxPid(now) }.toSet()
        assertTrue("0105" in warmed)
        assertTrue("012F" in warmed)
        assertTrue("010F" in warmed)
        assertTrue("0142" in warmed)
        assertTrue("010B" in warmed)
        assertTrue("0133" in warmed)
        assertTrue("0104" in warmed)

        // 3 consecutive failures on 012F triggers cooldown
        scheduler.recordResult("012F", false, now)
        scheduler.recordResult("012F", false, now + 100)
        assertFalse(scheduler.isInCooldown("012F", now + 200))
        scheduler.recordResult("012F", false, now + 300)
        assertTrue(scheduler.isInCooldown("012F", now + 1_000))
        assertFalse(scheduler.isInCooldown("012F", now + 65_000))

        // Prompt reader stops immediately at '>'
        val stream = ByteArrayInputStream("410C1AF8\r>TRAILING".toByteArray(Charsets.US_ASCII))
        var fakeClock = 0L
        val read = Elm327SessionController.readUntilPrompt(stream, timeoutMs = 1000L, clockMs = { fakeClock += 1L; fakeClock })
        assertEquals("410C1AF8\r", read)
    }

    private class FakeObdTransport(
        private val responses: Map<String, String>
    ) : ObdTransport {
        override val isConnected: Boolean = true
        override suspend fun transact(command: String, timeoutMs: Long): String = responses[command] ?: ""
        override fun close() = Unit
    }
}
