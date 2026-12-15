package com.kitt.hud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.PairedObdDevice
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.memory.JourneyAnalyticsAndExport
import com.kitt.hud.engine.obd.AdaptivePidScheduler
import com.kitt.hud.engine.obd.Elm327SessionController
import com.kitt.hud.engine.obd.ObdProtocolParser
import com.kitt.hud.engine.obd.ObdTransport
import com.kitt.hud.engine.obd.PollingRateTracker
import com.kitt.hud.engine.obd.PrimaryCommandOptimizer
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import com.kitt.hud.ui.components.resolvePorscheLeftTempState
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.screens.ObdLinkScreen
import com.kitt.hud.ui.theme.KittHudTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class V71RealTimeInstrumentationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private class ScriptedObdTransport(
        private val responder: (String) -> String
    ) : ObdTransport {
        val sentCommands = mutableListOf<String>()
        override val isConnected: Boolean = true
        override suspend fun transact(command: String, timeoutMs: Long): String {
            sentCommands.add(command)
            return responder(command)
        }
        override fun close() {}
    }

    @Test
    fun `handshake probes optimized 010C1 and 010D1 and falls back cleanly when unsupported`() = runBlocking {
        // Case A: Adapter & Ford ECU support optimized single-response commands
        val fastTransport = ScriptedObdTransport { cmd ->
            when (cmd) {
                "ATZ" -> "ELM327 v1.5"
                "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0" -> "OK"
                "0100" -> "4100BE3EA813"
                "0120" -> "412080018001"
                "0140" -> "414040000010" // includes 015C bit
                "ATDPN" -> "A6"
                "010C1" -> "410C1AF8" // 1726 RPM
                "010D1" -> "410D50"   // 80 km/h
                else -> "NO DATA"
            }
        }
        val fastResult = Elm327SessionController.initializeAndVerifyEcu(fastTransport, settleDelayMs = 0L)
        assertTrue(fastResult.elmInitialized)
        assertTrue(fastResult.ecuResponding)
        assertEquals("010C1", fastResult.rpmCommandActive)
        assertEquals("010D1", fastResult.speedCommandActive)
        assertEquals(1726, fastResult.initialTelemetry.rpm)
        assertEquals(80.0, fastResult.initialTelemetry.obdSpeedKmh!!, 0.01)

        // Case B: Adapter rejects 010C1 / 010D1 -> automatic fallback to standard 010C / 010D
        val fallbackTransport = ScriptedObdTransport { cmd ->
            when (cmd) {
                "ATZ" -> "ELM327 v2.1"
                "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0" -> "OK"
                "0100" -> "4100BE3EA813"
                "ATDPN" -> "A6"
                "010C1" -> "?"
                "010C" -> "410C0FA0" // 1000 RPM
                "010D1" -> "NO DATA"
                "010D" -> "410D3C"   // 60 km/h
                else -> "NO DATA"
            }
        }
        val fallbackResult = Elm327SessionController.initializeAndVerifyEcu(fallbackTransport, settleDelayMs = 0L)
        assertTrue(fallbackResult.elmInitialized)
        assertTrue(fallbackResult.ecuResponding)
        assertEquals("010C", fallbackResult.rpmCommandActive)
        assertEquals("010D", fallbackResult.speedCommandActive)
        assertEquals(1000, fallbackResult.initialTelemetry.rpm)
        assertEquals(60.0, fallbackResult.initialTelemetry.obdSpeedKmh!!, 0.01)
    }

    @Test
    fun `polling cycle publishes rpm and speed immediately before aux pid and falls back on live error`() = runBlocking {
        val events = mutableListOf<Triple<String, Boolean, VehicleTelemetry>>()
        val transport = ScriptedObdTransport { cmd ->
            when (cmd) {
                "010C1" -> "410C1F40" // 2000 RPM
                "010D1" -> "?"        // simulate adapter suddenly rejecting 010D1
                "010D" -> "410D64"    // 100 km/h via fallback
                "0105" -> "410582"    // 90 C coolant
                else -> "NO DATA"
            }
        }
        val optimizer = PrimaryCommandOptimizer("010D1", "010C1")
        val scheduler = AdaptivePidScheduler(setOf("010C", "010D", "0105"))
        var current = VehicleTelemetry()
        var clock = 10_000L

        val ok = Elm327SessionController.executePollingCycle(
            transport = transport,
            optimizer = optimizer,
            scheduler = scheduler,
            currentTelemetry = { current },
            onTelemetryPublished = { updated, cmd, success, _ ->
                current = updated
                events.add(Triple(cmd, success, updated))
            },
            nowProvider = {
                clock += 40L
                clock
            },
            elapsedProvider = { clock }
        )

        assertTrue(ok)
        // Event 0: RPM published immediately before speed or aux even ran
        assertEquals("010C1", events[0].first)
        assertTrue(events[0].second)
        assertEquals(2000, events[0].third.rpm)
        assertNull("Speed should not have been polled yet when RPM published", events[0].third.obdSpeedKmh)

        // Event 1: 010D1 failed -> optimizer immediately switches to 010D
        assertEquals("010D1", events[1].first)
        assertFalse(events[1].second)
        assertEquals("010D", optimizer.speedCommand)

        // Event 2: 010D succeeded and published BEFORE aux PID 0105 ran
        assertEquals("010D", events[2].first)
        assertTrue(events[2].second)
        assertEquals(100.0, events[2].third.obdSpeedKmh!!, 0.01)
        assertNull("Coolant aux must not block speed publication", events[2].third.coolantTempC)

        // Event 3: Aux PID 0105 ran strictly after RPM & Speed
        assertEquals("0105", events[3].first)
        assertTrue(events[3].second)
        assertEquals(90.0, events[3].third.coolantTempC!!, 0.01)

        // PollingRateTracker calculates positive Hz over sliding window
        val tracker = PollingRateTracker(windowMs = 3_000L)
        tracker.recordPoll(1_000L)
        tracker.recordPoll(1_100L)
        tracker.recordPoll(1_200L)
        val hz = tracker.recordPoll(1_300L)
        assertEquals(10.0, hz, 0.5)
    }

    @Test
    fun `valid zero speed and zero rpm retain obd priority while stale obd falls back to gps`() {
        val now = 1_750_000_000_000L
        val settings = CockpitSettings(speedUnit = SpeedUnit.MPH)

        // 1. Valid 0.0 km/h and 0 RPM from OBD-II MUST stay OBD_II even if GPS drifts at 3 km/h
        val zeroObd = VehicleTelemetry(
            obdSpeedKmh = 0.0,
            rpm = 0,
            lastSpeedUpdateMs = now - 250L,
            lastRpmUpdateMs = now - 250L
        )
        val driftingGps = GpsState(hasFix = true, speedKmh = 3.2, lastFixEpochMs = now - 200L)
        val zeroDisplay = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            telemetry = zeroObd,
            gps = driftingGps,
            settings = settings,
            measuredAverageMpg = null,
            nowMs = now
        )
        assertEquals(SpeedSource.OBD_II, zeroDisplay.speedSource)
        assertEquals(0, zeroDisplay.speedDisplayValue)
        assertEquals(0.0f, zeroDisplay.exactSpeedValue!!, 0.001f)
        assertEquals(0, zeroDisplay.rpm)

        // 2. Fresh OBD-II speed takes strict priority over GPS with zero artificial offset
        val movingObd = VehicleTelemetry(
            obdSpeedKmh = 100.0, // exact 62.137 MPH -> 62 MPH
            rpm = 2150,
            lastSpeedUpdateMs = now - 150L,
            lastRpmUpdateMs = now - 150L
        )
        val slowerGps = GpsState(hasFix = true, speedKmh = 85.0, lastFixEpochMs = now - 100L)
        val obdPriorityDisplay = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            telemetry = movingObd,
            gps = slowerGps,
            settings = settings,
            measuredAverageMpg = 22.0,
            nowMs = now
        )
        assertEquals(SpeedSource.OBD_II, obdPriorityDisplay.speedSource)
        assertEquals(62, obdPriorityDisplay.speedDisplayValue)
        assertEquals(62.137f, obdPriorityDisplay.exactSpeedValue!!, 0.05f)

        // 3. Minor negative NTP clock skew (-500ms) does not falsely drop fresh OBD speed
        val skewedObd = VehicleTelemetry(
            obdSpeedKmh = 80.467, // 50 MPH
            rpm = 1800,
            lastSpeedUpdateMs = now + 500L,
            lastRpmUpdateMs = now + 500L
        )
        val skewedDisplay = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            telemetry = skewedObd,
            gps = slowerGps,
            settings = settings,
            measuredAverageMpg = null,
            nowMs = now
        )
        assertEquals(SpeedSource.OBD_II, skewedDisplay.speedSource)
        assertEquals(50, skewedDisplay.speedDisplayValue)

        // 4. Stale OBD-II (>3.5s) falls back cleanly to fresh GPS
        val staleObd = VehicleTelemetry(
            obdSpeedKmh = 100.0,
            rpm = 2150,
            lastSpeedUpdateMs = now - 4_500L,
            lastRpmUpdateMs = now - 4_500L
        )
        val gpsFallback = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            telemetry = staleObd,
            gps = GpsState(hasFix = true, speedKmh = 96.56, lastFixEpochMs = now - 400L),
            settings = settings,
            measuredAverageMpg = null,
            nowMs = now
        )
        assertEquals(SpeedSource.GPS, gpsFallback.speedSource)
        assertEquals(60, gpsFallback.speedDisplayValue)
        assertNull("Stale RPM must be cleared to null", gpsFallback.rpm)

        // 5. Both OBD-II and GPS stale -> NONE / null
        val bothStale = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
            telemetry = staleObd,
            gps = GpsState(hasFix = true, speedKmh = 96.56, lastFixEpochMs = now - 10_000L),
            settings = settings,
            measuredAverageMpg = null,
            nowMs = now
        )
        assertEquals(SpeedSource.NONE, bothStale.speedSource)
        assertNull(bothStale.speedDisplayValue)
    }

    @Test
    fun `battery friendly auto reconnect backoff and genuine 015C oil temp fallback work reliably`() {
        // Intelligent backoff progression
        assertEquals(2_000L, Elm327SessionController.reconnectBackoffMs(1))
        assertEquals(3_000L, Elm327SessionController.reconnectBackoffMs(2))
        assertEquals(5_000L, Elm327SessionController.reconnectBackoffMs(3))
        assertEquals(8_000L, Elm327SessionController.reconnectBackoffMs(4))
        assertEquals(10_000L, Elm327SessionController.reconnectBackoffMs(5))
        assertEquals(12_000L, Elm327SessionController.reconnectBackoffMs(10))
        assertEquals(20_000L, Elm327SessionController.reconnectBackoffMs(15))
        assertEquals(30_000L, Elm327SessionController.reconnectBackoffMs(25))

        // PID 015C Engine Oil Temperature parsing: 0x8C = 140 -> 140 - 40 = 100 C
        assertEquals(100.0, ObdProtocolParser.parseEngineOilTempC("415C8C")!!, 0.01)
        assertTrue(ObdProtocolParser.isCommandReadOnlySafe("015C"))
        assertTrue(ObdProtocolParser.isCommandReadOnlySafe("010D1"))
        assertTrue(ObdProtocolParser.isCommandReadOnlySafe("010C1"))
        assertFalse("Unsafe non-Mode-01 command must be rejected", ObdProtocolParser.isCommandReadOnlySafe("04"))

        // Porsche Dial 1: Oil Temp priority -> IAT fallback -> N/A
        val oilState = resolvePorscheLeftTempState(
            VehicleTelemetry(engineOilTempC = 100.0, intakeAirTempC = 28.0),
            SpeedUnit.MPH
        )
        assertTrue(oilState.isOilTemp)
        assertEquals("OIL", oilState.title)
        assertEquals("212°F", oilState.formattedValue)

        val iatState = resolvePorscheLeftTempState(
            VehicleTelemetry(engineOilTempC = null, intakeAirTempC = 30.0),
            SpeedUnit.MPH
        )
        assertFalse(iatState.isOilTemp)
        assertEquals("IAT", iatState.title)
        assertEquals("86°F", iatState.formattedValue)

        val naState = resolvePorscheLeftTempState(VehicleTelemetry(), SpeedUnit.MPH)
        assertEquals("N/A", naState.formattedValue)
        assertNull(naState.normalizedFraction)

        // Boost is strictly MAP - BARO (null if either is missing)
        assertNull(VehicleTelemetry(intakeManifoldKpa = 140.0, barometricKpa = null).boostPsi)
        assertNull(VehicleTelemetry(intakeManifoldKpa = null, barometricKpa = 101.0).boostBar)
        val liveBoost = VehicleTelemetry(intakeManifoldKpa = 161.0, barometricKpa = 101.0)
        assertEquals(0.60, liveBoost.boostBar!!, 0.01)
        assertEquals(8.70, liveBoost.boostPsi!!, 0.05)
    }

    @Test
    fun `csv export includes millisecond resolution telemetry timestamps and speed source`() {
        val journey = JourneyEntity(
            id = 7L,
            startTimeMs = 1_750_000_000_123L,
            endTimeMs = 1_750_000_010_456L,
            distanceMiles = 0.25,
            avgSpeedMph = 45.0,
            maxSpeedMph = 46.0,
            durationSec = 10L
        )
        val point = JourneyPointEntity(
            journeyId = 7L,
            timestampMs = 1_750_000_005_678L,
            latitude = 32.7767,
            longitude = -96.7970,
            gpsSpeedKmh = 72.4,
            obdSpeedKmh = 74.0,
            rpm = 1950,
            fuelLevelPct = 68.5,
            bearingDeg = 180f,
            obdSpeedTimestampMs = 1_750_000_005_612L,
            obdRpmTimestampMs = 1_750_000_005_590L,
            speedSource = "OBD_II"
        )

        val csv = JourneyAnalyticsAndExport.buildJourneyCsv(journey, listOf(point))
        val nonCommentLines = csv.trim().lines().filterNot { it.startsWith("#") }
        assertEquals(2, nonCommentLines.size)
        assertTrue(nonCommentLines[0].contains("speed_source,obd_speed_timestamp_utc,obd_speed_epoch_ms,obd_rpm_timestamp_utc,obd_rpm_epoch_ms"))
        assertTrue("Point timestamp_utc must have millisecond resolution (.678Z)", nonCommentLines[1].contains(".678Z"))
        assertTrue("OBD speed timestamp must have millisecond resolution (.612Z)", nonCommentLines[1].contains(".612Z"))
        assertTrue("OBD rpm timestamp must have millisecond resolution (.590Z)", nonCommentLines[1].contains(".590Z"))
        assertTrue("Speed source must be recorded in CSV", nonCommentLines[1].contains(",OBD_II,"))
        assertTrue("OBD speed epoch ms must be recorded", nonCommentLines[1].contains(",1750000005612,"))
        assertTrue("OBD rpm epoch ms must be recorded", nonCommentLines[1].contains(",1750000005590"))
    }

    @Test
    fun `digital and porsche five dial analogue modes display consistent live telemetry and honest NA when offline`() {
        val now = System.currentTimeMillis()
        var gaugeMode by mutableStateOf(GaugeMode.ANALOGUE)
        var liveTelemetry by mutableStateOf(
            VehicleTelemetry(
                obdSpeedKmh = 104.6, // 65 MPH
                rpm = 2450,
                coolantTempC = 90.0,
                engineOilTempC = 98.0,
                intakeAirTempC = 30.0,
                intakeManifoldKpa = 146.0,
                barometricKpa = 101.0, // +0.45 bar / +6.5 PSI
                fuelLevelPct = 74.0,
                controlModuleVoltage = 14.2,
                engineLoadPct = 38.0,
                lastSpeedUpdateMs = now,
                lastRpmUpdateMs = now,
                lastCoolantUpdateMs = now,
                lastOilTempUpdateMs = now,
                lastIntakeAirUpdateMs = now,
                lastMapUpdateMs = now,
                lastBaroUpdateMs = now,
                lastFuelUpdateMs = now,
                lastVoltageUpdateMs = now,
                lastLoadUpdateMs = now
            )
        )
        var gps by mutableStateOf(GpsState(hasFix = true, speedKmh = 103.0, lastFixEpochMs = now))

        composeTestRule.setContent {
            val settings = CockpitSettings(speedUnit = SpeedUnit.MPH, gaugeMode = gaugeMode)
            val display = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
                telemetry = liveTelemetry,
                gps = gps,
                settings = settings,
                measuredAverageMpg = 23.0,
                nowMs = now
            )
            KittHudTheme {
                DriveScreen(
                    driveDisplay = display,
                    telemetry = liveTelemetry,
                    obdDiagnostics = ObdDiagnostics(
                        connectionState = ObdConnectionState.CONNECTED,
                        bluetoothConnected = true,
                        elmInitialized = true,
                        ecuResponding = true
                    ),
                    gpsState = gps,
                    compassState = CompassState(headingDeg = 0f, cardinal = "N", source = "MAG"),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(isRecordingJourney = true, distanceMiles = 12.4),
                    settings = settings,
                    onOpenMenu = {},
                    onToggleGaugeMode = {
                        gaugeMode = if (gaugeMode == GaugeMode.DIGITAL) GaugeMode.ANALOGUE else GaugeMode.DIGITAL
                    },
                    onToggleSpeedUnit = {},
                    onToggleMute = {},
                    onCycleTurquoiseMode = {},
                    onVoiceCommandTap = {},
                    onAutoCruiseTap = {},
                    onNormalCruiseTap = {},
                    onPursuitTap = {},
                    onOpenObdLink = {},
                    onOpenNav = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // All 5 overlapping Porsche dials are displayed in Analogue mode
        composeTestRule.onNodeWithTag("porsche_analogue_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_temp_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_tachometer_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_center_mfd_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_speedometer_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_boost_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_mfd_digital_speed").assertTextContains("65")
        composeTestRule.onNodeWithTag("speed_source_indicator").assertTextContains("OBD-II")
        composeTestRule.onNodeWithTag("analogue_rpm_readout").assertTextContains("2450")

        // Switch to Digital K.I.T.T. mode -> consumes exact same centralized state
        composeTestRule.onNodeWithTag("drive_gauge_mode_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drive_retro_kitt_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("speed_source_indicator").assertTextContains("OBD-II")

        // Switch back to Analogue with empty telemetry -> displays N/A, never fabricated data
        composeTestRule.runOnUiThread {
            liveTelemetry = VehicleTelemetry()
            gps = GpsState(hasFix = false)
            gaugeMode = GaugeMode.ANALOGUE
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("analogue_mfd_digital_speed").assertTextContains("---")
        composeTestRule.onNodeWithTag("analogue_rpm_readout").assertTextContains("N/A")
        assertTrue(
            "Unavailable Porsche dials must display N/A when offline",
            composeTestRule.onAllNodesWithText("N/A", substring = true).fetchSemanticsNodes().size >= 3
        )
    }

    @Test
    fun `kitt link displays real time polling hz sample age pid mode and manual reconnect control`() {
        val now = System.currentTimeMillis()
        var reconnectClicks = 0
        val diag = ObdDiagnostics(
            connectionState = ObdConnectionState.RECONNECTING,
            bluetoothPermissionGranted = true,
            bluetoothConnected = false,
            elmInitialized = false,
            ecuResponding = false,
            deviceName = "Veepeak VP11",
            deviceAddress = "00:1D:A5:68:98:8B",
            lastLatencyMs = 34L,
            avgLatencyMs = 41L,
            pollingHz = 9.4,
            speedCommandActive = "010D1",
            rpmCommandActive = "010C1",
            autoReconnectEnabled = true,
            nextReconnectDelayMs = 5_000L,
            reconnectAttempts = 3,
            lastResponseEpochMs = now - 800L
        )
        val tel = VehicleTelemetry(
            obdSpeedKmh = 64.37,
            rpm = 1800,
            engineOilTempC = 96.0,
            lastSpeedUpdateMs = now - 300L,
            lastRpmUpdateMs = now - 250L
        )
        val gps = GpsState(hasFix = true, speedKmh = 64.0, lastFixEpochMs = now)
        val display = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(tel, gps, CockpitSettings(), 22.0, nowMs = now)

        composeTestRule.setContent {
            KittHudTheme {
                ObdLinkScreen(
                    diagnostics = diag,
                    telemetry = tel,
                    gpsState = gps,
                    driveDisplay = display,
                    pairedDevices = listOf(PairedObdDevice("Veepeak VP11", "00:1D:A5:68:98:8B", true)),
                    hasBtPermission = true,
                    savedDeviceName = "Veepeak VP11",
                    savedDeviceAddress = "00:1D:A5:68:98:8B",
                    unit = SpeedUnit.MPH,
                    onRefreshDevices = {},
                    onQuickConnect = {},
                    onConnectDevice = {},
                    onDisconnect = {},
                    onReconnect = { reconnectClicks++ },
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("obd_reconnect_button").assertIsDisplayed().performClick()
        assertEquals(1, reconnectClicks)
        composeTestRule.onNodeWithTag("obd_disconnect_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("diag_sample_age").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_pid_cmd_mode").performScrollTo().assertTextContains("010D1 / 010C1", substring = true)
        composeTestRule.onNodeWithTag("diag_polling_hz").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_auto_reconnect").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_oil_or_iat").performScrollTo().assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("9.4 Hz", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("RETRY 5s", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("OIL 96°C", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
}
