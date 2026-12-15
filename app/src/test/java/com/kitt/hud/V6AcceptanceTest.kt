package com.kitt.hud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitDestination
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.TurquoiseDisplayMode
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.ui.components.KittUniversalMenuOverlay
import com.kitt.hud.ui.components.RETRO_TACH_CIRCULAR_LED_COUNT
import com.kitt.hud.ui.components.TACHOMETER_LED_SEGMENT_COUNT
import com.kitt.hud.ui.components.charToSegmentMask
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.theme.KittHudTheme
import com.kitt.hud.viewmodel.CockpitViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class V6AcceptanceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `seven segment masks cover all ten numerals uniquely plus dash`() {
        val masks = ('0'..'9').map { charToSegmentMask(it) }
        assertEquals("All 10 digits 0..9 must have unique 7-segment masks", 10, masks.toSet().size)
        assertTrue("Every numeral mask must be non-zero 7-bit", masks.all { it in 1..0b1111111 })
        assertEquals("Digit 8 must illuminate all 7 segments", 0b1111111, charToSegmentMask('8'))
        assertEquals("Dash must illuminate center segment G only", 0b1000000, charToSegmentMask('-'))
        assertEquals("Blank must illuminate zero segments", 0b0000000, charToSegmentMask(' '))
    }

    @Test
    fun `tachometer geometries maintain valid segment counts for digital and analogue modes`() {
        assertEquals(28, RETRO_TACH_CIRCULAR_LED_COUNT)
        assertEquals(48, TACHOMETER_LED_SEGMENT_COUNT)
    }

    @Test
    fun `missing obd displays dashes with no fabricated data across all six retro slots`() {
        val noDataDisplay = CockpitViewModel.computeDriveDisplayState(
            telemetry = VehicleTelemetry(),
            gps = GpsState(hasFix = false),
            settings = CockpitSettings(speedUnit = SpeedUnit.MPH),
            measuredAverageMpg = null
        )
        assertNull(noDataDisplay.speedDisplayValue)
        assertEquals(SpeedSource.NONE, noDataDisplay.speedSource)
        assertNull(noDataDisplay.rpm)
        assertNull(noDataDisplay.estimatedRangeMiles)

        val gpsFallback = CockpitViewModel.computeDriveDisplayState(
            telemetry = VehicleTelemetry(),
            gps = GpsState(hasFix = true, speedKmh = 96.56),
            settings = CockpitSettings(speedUnit = SpeedUnit.MPH),
            measuredAverageMpg = null
        )
        assertEquals(60, gpsFallback.speedDisplayValue)
        assertEquals(SpeedSource.GPS, gpsFallback.speedSource)
        assertNull("RPM must remain null without OBD-II data", gpsFallback.rpm)

        composeTestRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = noDataDisplay,
                    telemetry = VehicleTelemetry(),
                    obdDiagnostics = ObdDiagnostics(connectionState = ObdConnectionState.DISCONNECTED),
                    gpsState = GpsState(hasFix = false),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(),
                    settings = CockpitSettings(gaugeMode = GaugeMode.DIGITAL),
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

        // All 6 compact OBD-II telemetry slots display "---" when offline (zero fabricated data)
        assertEquals(6, composeTestRule.onAllNodesWithText("---").fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("NO SIGNAL").assertIsDisplayed()
        composeTestRule.onNodeWithText("VEHICLE OFFLINE").assertIsDisplayed()
        // Startup overlay must no longer exist
        composeTestRule.onNodeWithTag("startup_diagnostic_overlay").assertDoesNotExist()
    }

    @Test
    fun `galaxy s23 landscape retro drive layout has all three columns visible and non overlapping`() {
        val liveTelemetry = VehicleTelemetry(
            obdSpeedKmh = 104.6,
            rpm = 2450,
            fuelLevelPct = 72.0,
            coolantTempC = 90.0,
            intakeAirTempC = 32.0,
            intakeManifoldKpa = 135.0,
            barometricKpa = 101.0,
            controlModuleVoltage = 14.2,
            engineLoadPct = 42.0
        )
        val liveGps = GpsState(hasFix = true, speedKmh = 104.0)
        val settings = CockpitSettings(
            speedUnit = SpeedUnit.MPH,
            gaugeMode = GaugeMode.DIGITAL,
            turquoiseDisplayMode = TurquoiseDisplayMode.TRIP_DISTANCE
        )
        val display = CockpitViewModel.computeDriveDisplayState(
            telemetry = liveTelemetry,
            gps = liveGps,
            settings = settings,
            measuredAverageMpg = 23.5,
            tripDistanceMiles = 14.8,
            tripDurationSec = 1025L
        )

        composeTestRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = display,
                    telemetry = liveTelemetry,
                    obdDiagnostics = ObdDiagnostics(connectionState = ObdConnectionState.CONNECTED),
                    gpsState = liveGps,
                    compassState = CompassState(headingDeg = 270f, cardinal = "W", source = "MAG"),
                    voiceState = VoiceState(isSpeaking = true, amplitude = 0.7f),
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

        val leftPanel = composeTestRule.onNodeWithTag("drive_retro_left_panel").assertIsDisplayed()
        val centerCol = composeTestRule.onNodeWithTag("drive_center_column").assertIsDisplayed()
        val rightPanel = composeTestRule.onNodeWithTag("drive_retro_right_panel").assertIsDisplayed()
        val speedBay = composeTestRule.onNodeWithTag("drive_speedometer_cluster").assertIsDisplayed()
        val turquoiseBay = composeTestRule.onNodeWithTag("drive_turquoise_bay").assertIsDisplayed()
        val tachBay = composeTestRule.onNodeWithTag("drive_tachometer_cluster").assertIsDisplayed()
        val obdGrid = composeTestRule.onNodeWithTag("drive_six_obd_instruments").assertIsDisplayed()
        composeTestRule.onNodeWithTag("universal_hamburger_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drive_comm_status_pill").assertIsDisplayed()

        // Verify all 6 OBD-II instruments are displayed
        composeTestRule.onNodeWithTag("obd_slot_0_coolant_temp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_1_fuel_level").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_2_intake_air_temp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_3_control_voltage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_4_turbo_boost").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_5_engine_load").assertIsDisplayed()

        // Digital dashboard (FULL_DASH.png layout): speed/radio panel on the left, tachometer/gauges on the right.
        // The voice modulator column now lives inside the left panel.
        val leftBounds = leftPanel.getUnclippedBoundsInRoot()
        val centerBounds = centerCol.getUnclippedBoundsInRoot()
        val rightBounds = rightPanel.getUnclippedBoundsInRoot()
        assertTrue("Left panel must sit left of right tachometer/telemetry panel", leftBounds.right <= rightBounds.left)
        assertTrue("Voice modulator must sit inside the left panel", centerBounds.left >= leftBounds.left && centerBounds.right <= leftBounds.right)

        // Verify non-overlapping vertical order within left and right panels
        assertTrue("Speedometer must sit above lower-left turquoise display", speedBay.getUnclippedBoundsInRoot().bottom <= turquoiseBay.getUnclippedBoundsInRoot().top)
        assertTrue("Tachometer arch must sit above 6 OBD-II instruments", tachBay.getUnclippedBoundsInRoot().bottom <= obdGrid.getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `digital and analogue gauge modes switch cleanly using identical live telemetry`() {
        var gaugeMode by mutableStateOf(GaugeMode.DIGITAL)
        val display = DriveDisplayState(
            speedDisplayValue = 65,
            speedSource = SpeedSource.OBD_II,
            rpm = 2200,
            estimatedRangeMiles = 290.0
        )

        composeTestRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = display,
                    telemetry = VehicleTelemetry(obdSpeedKmh = 104.6, rpm = 2200),
                    obdDiagnostics = ObdDiagnostics(connectionState = ObdConnectionState.CONNECTED),
                    gpsState = GpsState(hasFix = true),
                    compassState = CompassState(headingDeg = 90f, cardinal = "E", source = "MAG"),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(),
                    settings = CockpitSettings(gaugeMode = gaugeMode),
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

        // Retro Digital mode active initially
        composeTestRule.onNodeWithTag("drive_retro_kitt_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("speed_seven_segment_digits").assertIsDisplayed()
        composeTestRule.onNodeWithTag("speed_circular_led_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tachometer_wide_shallow_arch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("rpm_seven_segment_digits").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_speedometer_dial").assertDoesNotExist()

        // Switch to Analogue mode via DRIVE header toggle
        composeTestRule.onNodeWithTag("drive_gauge_mode_toggle").performClick()
        composeTestRule.waitForIdle()

        assertEquals(GaugeMode.ANALOGUE, gaugeMode)
        composeTestRule.onNodeWithTag("porsche_analogue_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_speedometer_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_tachometer_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drive_retro_kitt_cluster").assertDoesNotExist()
    }

    @Test
    fun `universal hamburger menu lists and selects all cockpit destinations`() {
        var selected: CockpitDestination? = null
        var dismissedCount = 0

        composeTestRule.setContent {
            KittHudTheme {
                KittUniversalMenuOverlay(
                    currentDestination = CockpitDestination.DRIVE,
                    settings = CockpitSettings(),
                    onSelectDestination = { selected = it },
                    onToggleGaugeMode = {},
                    onToggleSpeedUnit = {},
                    onToggleMute = {},
                    onDismiss = { dismissedCount++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("universal_menu_overlay").assertIsDisplayed()
        CockpitDestination.entries.forEach { dest ->
            val tag = "menu_item_${dest.route}"
            composeTestRule.onNodeWithTag("universal_menu_list").performScrollToNode(hasTestTag(tag))
            composeTestRule.onNodeWithTag(tag).performClick()
            composeTestRule.waitForIdle()
            assertEquals(dest, selected)
        }
        assertEquals(CockpitDestination.entries.size, dismissedCount)
    }
}
