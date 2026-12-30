package com.kitt.hud

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.theme.KittHudTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("KITT HUD 6", appName)
    }

    @Test
    fun `permanent retro digital drive screen renders all reconstructed kitt instruments and interactive controls`() {
        var unitTapped = false
        var turquoiseTapped = false
        var autoCruiseTapped = false
        var normalCruiseTapped = false
        var pursuitTapped = false

        composeTestRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = DriveDisplayState(),
                    telemetry = VehicleTelemetry(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(),
                    settings = CockpitSettings(gaugeMode = GaugeMode.DIGITAL),
                    onOpenMenu = {},
                    onToggleGaugeMode = {},
                    onToggleSpeedUnit = { unitTapped = true },
                    onToggleMute = {},
                    onCycleTurquoiseMode = { turquoiseTapped = true },
                    onVoiceCommandTap = {},
                    onAutoCruiseTap = { autoCruiseTapped = true },
                    onNormalCruiseTap = { normalCruiseTapped = true },
                    onPursuitTap = { pursuitTapped = true },
                    onOpenObdLink = {},
                    onOpenNav = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("drive_retro_kitt_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drive_speedometer_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("speed_circular_led_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("speed_seven_segment_digits").assertIsDisplayed()
        composeTestRule.onNodeWithTag("speed_unit_selector").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drive_turquoise_display").assertIsDisplayed()

        composeTestRule.onNodeWithTag("drive_center_column").assertIsDisplayed()
        composeTestRule.onNodeWithTag("kitt_voice_modulator").assertIsDisplayed()
        composeTestRule.onNodeWithTag("kitt_btn_auto_cruise").assertIsDisplayed()
        composeTestRule.onNodeWithTag("kitt_btn_normal_cruise").assertIsDisplayed()
        composeTestRule.onNodeWithTag("kitt_btn_pursuit").assertIsDisplayed()

        composeTestRule.onNodeWithTag("drive_tachometer_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tachometer_wide_shallow_arch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("rpm_seven_segment_digits").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drive_six_obd_instruments").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_0_coolant_temp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_1_fuel_level").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_2_intake_air_temp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_3_control_voltage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_4_turbo_boost").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obd_slot_5_engine_load").assertIsDisplayed()

        composeTestRule.onNodeWithTag("universal_hamburger_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drive_comm_status_pill").assertIsDisplayed()

        // Interactive controls invoke callbacks cleanly
        composeTestRule.onNodeWithTag("speed_unit_selector").performClick()
        composeTestRule.onNodeWithTag("drive_turquoise_display").performClick()
        composeTestRule.onNodeWithTag("kitt_btn_auto_cruise").performClick()
        composeTestRule.onNodeWithTag("kitt_btn_normal_cruise").performClick()
        composeTestRule.onNodeWithTag("kitt_btn_pursuit").performClick()
        composeTestRule.waitForIdle()

        assertTrue(unitTapped)
        assertTrue(turquoiseTapped)
        assertTrue(autoCruiseTapped)
        assertTrue(normalCruiseTapped)
        assertTrue(pursuitTapped)
    }

    @Test
    fun `analogue drive mode remains intact and renders analogue speedometer and bottom strip`() {
        composeTestRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = DriveDisplayState(speedDisplayValue = 55, rpm = 2100),
                    telemetry = VehicleTelemetry(obdSpeedKmh = 88.5, rpm = 2100),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(),
                    settings = CockpitSettings(gaugeMode = GaugeMode.ANALOGUE),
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
        composeTestRule.onNodeWithTag("porsche_analogue_cluster").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_temp_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_tachometer_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_center_mfd_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_speedometer_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("analogue_boost_dial").assertIsDisplayed()
        composeTestRule.onNodeWithTag("universal_hamburger_button").assertIsDisplayed()
    }
}
