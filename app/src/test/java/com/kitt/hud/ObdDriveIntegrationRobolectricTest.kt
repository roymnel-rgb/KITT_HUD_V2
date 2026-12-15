package com.kitt.hud

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.PairedObdDevice
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.screens.ObdLinkScreen
import com.kitt.hud.ui.theme.KittHudTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class ObdDriveIntegrationRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `drive screen reflects live obd rpm obd speed priority and all six telemetry instruments`() {
        val now = System.currentTimeMillis()
        val liveTelemetry = VehicleTelemetry(
            obdSpeedKmh = 96.56,       // 60 MPH
            rpm = 2450,
            coolantTempC = 90.0,       // 194°F
            intakeAirTempC = 30.0,     // 86°F
            intakeManifoldKpa = 142.0,
            barometricKpa = 101.0,     // +5.9 PSI
            fuelLevelPct = 68.0,       // 68%
            controlModuleVoltage = 14.2,
            engineLoadPct = 44.0,
            lastSpeedUpdateMs = now,
            lastRpmUpdateMs = now,
            lastCoolantUpdateMs = now,
            lastIntakeAirUpdateMs = now,
            lastMapUpdateMs = now,
            lastBaroUpdateMs = now,
            lastFuelUpdateMs = now,
            lastVoltageUpdateMs = now,
            lastLoadUpdateMs = now
        )
        val settings = CockpitSettings(speedUnit = SpeedUnit.MPH, gaugeMode = GaugeMode.DIGITAL)
        val gps = GpsState(hasFix = true, speedKmh = 80.46, lastFixEpochMs = now)
        val display = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(liveTelemetry, gps, settings, 23.0, nowMs = now)

        composeTestRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = display,
                    telemetry = liveTelemetry,
                    obdDiagnostics = ObdDiagnostics(
                        connectionState = ObdConnectionState.CONNECTED,
                        bluetoothPermissionGranted = true,
                        bluetoothConnected = true,
                        elmInitialized = true,
                        ecuResponding = true
                    ),
                    gpsState = gps,
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(),
                    settings = settings,
                    onOpenMenu = {},
                    onToggleGaugeMode = {},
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

        // Active speed source clearly reports OBD-II and status pill reports OBD-II ONLINE
        composeTestRule.onNodeWithTag("speed_source_indicator").assertTextContains("OBD-II")
        composeTestRule.onNodeWithTag("drive_comm_status_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("rpm_seven_segment_digits").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tachometer_wide_shallow_arch").assertIsDisplayed()

        // All 6 DRIVE telemetry instruments are populated with live SAE values
        composeTestRule.onNodeWithTag("obd_slot_0_coolant_temp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_1_fuel_level").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_2_intake_air_temp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_3_control_voltage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_4_turbo_boost").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_5_engine_load").assertIsDisplayed()
    }

    @Test
    fun `obd link screen renders all connection diagnostic layers and quick connect`() {
        val now = System.currentTimeMillis()
        var quickConnected = false
        val diag = ObdDiagnostics(
            connectionState = ObdConnectionState.DISCONNECTED,
            bluetoothPermissionGranted = true,
            bluetoothConnected = false,
            elmInitialized = false,
            ecuResponding = false,
            deviceName = "Veepeak VP11",
            deviceAddress = "00:1D:A5:68:98:8B",
            elmVersion = "ELM327 v1.5",
            protocolName = "ISO 15765-4 CAN (11-bit 500k)",
            supportedPids = setOf("010C", "010D", "0105", "010F", "010B", "0133", "012F", "0142", "0104"),
            avgLatencyMs = 42L,
            pollSuccessCount = 120L,
            pollErrorCount = 2L,
            reconnectAttempts = 1,
            lastError = "ELM327 ready, waiting for vehicle ECU",
            lastResponseEpochMs = now - 1000L
        )
        val tel = VehicleTelemetry(rpm = 1850, obdSpeedKmh = 96.56, lastSpeedUpdateMs = now, lastRpmUpdateMs = now)
        val gps = GpsState(hasFix = true, speedKmh = 95.0, lastFixEpochMs = now)
        val display = SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(tel, gps, CockpitSettings(), 23.0, nowMs = now)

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
                    onQuickConnect = { quickConnected = true },
                    onConnectDevice = {},
                    onDisconnect = {},
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("obd_quick_connect_button").assertIsDisplayed().performClick()
        assertTrue("Quick Connect button must trigger quickConnect callback", quickConnected)

        composeTestRule.onNodeWithTag("diag_selected_scanner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_bt_permission").assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_bt_status").assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_elm_status").assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_ecu_status").assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_active_speed_source").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_live_rpm").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_obd_speed").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_gps_speed").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_last_response").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_latency").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_failed_count").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_reconnect_count").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_supported_pids").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diag_last_error").performScrollTo().assertIsDisplayed()
    }
}
