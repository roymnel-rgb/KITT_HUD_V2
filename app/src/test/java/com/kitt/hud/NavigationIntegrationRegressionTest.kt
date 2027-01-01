package com.kitt.hud

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.LaneVisionState
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.NavigationDiagnostics
import com.kitt.hud.data.model.NavigationReading
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.RouteLaneItem
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.nav.NavigationStateEngine
import com.kitt.hud.engine.vision.LaneDetectionEngine
import com.kitt.hud.ui.components.ArHudStrip
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.theme.KittHudTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class NavigationIntegrationRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun navigationEngine_handlesReadingDistinctDistancesMissingFieldsAndClearRoute() {
        val engine = NavigationStateEngine()

        // Maneuver keyword mapping
        assertEquals(ManeuverType.TURN_LEFT, NavigationStateEngine.parseManeuverKeyword("Turn left onto US-27 N"))
        assertEquals(ManeuverType.TURN_RIGHT, NavigationStateEngine.parseManeuverKeyword("Turn right onto Maple St"))
        assertEquals(ManeuverType.EXIT_RIGHT, NavigationStateEngine.parseManeuverKeyword("Take exit 24 toward Carrollton"))
        assertEquals(ManeuverType.ROUNDABOUT, NavigationStateEngine.parseManeuverKeyword("Enter roundabout and take 2nd exit"))
        assertEquals(ManeuverType.U_TURN, NavigationStateEngine.parseManeuverKeyword("Make a U-turn at Bankhead Hwy"))
        assertEquals(ManeuverType.MERGE, NavigationStateEngine.parseManeuverKeyword("Merge onto I-20 W"))
        assertEquals(ManeuverType.DESTINATION, NavigationStateEngine.parseManeuverKeyword("Arrive at BP Station"))

        // Structured reading distinguishes next-turn distance from remaining trip distance
        engine.applyNavigationReading(
            NavigationReading(
                streetName = "US-27 N / Bankhead Hwy",
                nextInstruction = "Turn right onto Bankhead Hwy",
                maneuver = ManeuverType.TURN_RIGHT,
                etaText = "4:35 PM",
                remainingTimeText = "12 min",
                remainingDistanceText = "8.4 MI",
                nextTurnDistanceText = "600 FT",
                isDistanceExperimental = false,
                laneGuidance = listOf("↑", "↱"),
                sourceLabel = "GPS ROUTE"
            )
        )
        val active = engine.navState.value
        assertTrue(active.isActive)
        assertEquals("8.4 MI", active.remainingDistanceText)
        assertEquals("600 FT", active.nextTurnDistanceText)
        assertFalse(active.isDistanceExperimental)
        assertEquals("4:35 PM", active.etaText)
        assertTrue(engine.navDiagnostics.value.routeActive)

        // Missing fields are NEVER fabricated
        engine.applyNavigationReading(
            NavigationReading(
                streetName = "Maple St",
                nextInstruction = "Continue straight",
                maneuver = ManeuverType.STRAIGHT
            )
        )
        val partial = engine.navState.value
        assertEquals("--:--", partial.etaText)
        assertEquals("---", partial.remainingTimeText)
        assertEquals("---", partial.remainingDistanceText)
        assertEquals("---", partial.nextTurnDistanceText)

        // Route cancellation clears outdated state completely
        engine.clearRoute()
        val cleared = engine.navState.value
        assertFalse(cleared.isActive)
        assertEquals("", cleared.currentStreet)
        assertEquals("", cleared.nextInstruction)
        assertEquals("--:--", cleared.etaText)
        assertEquals("---", cleared.remainingDistanceText)
        assertFalse(engine.navDiagnostics.value.routeActive)
    }

    @Test
    fun driveScreen_displaysScrollingStreetManeuverArrowAndEtaWhenRouteActive() {
        val navState = NavState(
            isActive = true,
            destinationName = "BP Station",
            maneuver = ManeuverType.TURN_RIGHT,
            currentStreet = "US-27 N / Bankhead Hwy",
            nextInstruction = "Turn right onto Bankhead Hwy",
            etaText = "4:35 PM",
            remainingTimeText = "12 min",
            remainingDistanceText = "8.4 MI",
            nextTurnDistanceText = "600 FT"
        )

        composeRule.setContent { DriveScreenForTest(navState) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("drive_header_nav_pill").assertIsDisplayed()
        // No lane data from the provider: the single maneuver arrow remains as the fallback.
        composeRule.onNodeWithTag("drive_nav_maneuver_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("drive_lane_guidance", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("drive_scrolling_street_name", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("8.4 MI • NEXT TURN 600 FT • 12 min • ETA 4:35 PM", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun driveScreen_laneGuidanceArrowsReplaceSingleManeuverArrowWhenLaneDataExists() {
        val navState = NavState(
            isActive = true,
            destinationName = "250 Cedar Heights Rd",
            maneuver = ManeuverType.U_TURN,
            currentStreet = "Toward Central High Rd",
            nextInstruction = "Make a U-turn",
            etaText = "8:06 PM",
            remainingTimeText = "6 min",
            remainingDistanceText = "2.7 MI",
            nextTurnDistanceText = "90 FT",
            routeLaneRecommendations = listOf(
                RouteLaneItem(listOf(ManeuverType.U_TURN), isRecommended = true, label = "U_TURN"),
                RouteLaneItem(listOf(ManeuverType.TURN_LEFT), isRecommended = false, label = "TURN_LEFT"),
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "STRAIGHT"),
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "STRAIGHT")
            )
        )

        composeRule.setContent { DriveScreenForTest(navState) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("drive_lane_guidance", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("drive_nav_maneuver_icon", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("drive_scrolling_street_name", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("2.7 MI • NEXT TURN 90 FT • 6 min • ETA 8:06 PM", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun arHudStrip_hasOneFancyManeuverBadgeAndLaneRowWithoutReferenceCards() {
        val navState = NavState(
            isActive = true,
            destinationName = "250 Cedar Heights Rd",
            maneuver = ManeuverType.U_TURN,
            currentStreet = "Central High Rd",
            nextInstruction = "Make a U-turn",
            routeLaneRecommendations = listOf(
                RouteLaneItem(listOf(ManeuverType.U_TURN), isRecommended = true, label = "U_TURN"),
                RouteLaneItem(listOf(ManeuverType.TURN_LEFT), isRecommended = false, label = "TURN_LEFT"),
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "STRAIGHT"),
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "STRAIGHT")
            )
        )

        composeRule.setContent {
            KittHudTheme {
                ArHudStrip(
                    navState = navState,
                    speedText = "0",
                    speedUnit = "MPH",
                    speedLimit = null
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("ar_maneuver_badge", useUnmergedTree = true).assertCountEquals(1)
        composeRule.onNodeWithTag("ar_lane_row", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("ar_reference_cards", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("ar_destination_card", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("ar_maneuver_card", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun navInfoBanner_showsDriveStyleStreetDistanceTimeAndEta() {
        // Roy, 2027-01-01: the green DRIVE banner's contents must also appear on the
        // NAVIGATION screen while guiding.
        val navState = NavState(
            isActive = true,
            destinationName = "250 Cedar Heights Rd",
            maneuver = ManeuverType.STRAIGHT,
            currentStreet = "Toward Belva St",
            nextInstruction = "Continue straight",
            etaText = "5:06 PM",
            remainingTimeText = "7 min",
            remainingDistanceText = "2.3 MI",
            nextTurnDistanceText = "2.3 MI"
        )
        composeRule.setContent {
            KittHudTheme {
                com.kitt.hud.ui.components.NavInfoBanner(
                    navState = navState,
                    bannerTag = "nav_info_banner",
                    laneTag = "nav_lane_guidance",
                    maneuverTag = "nav_maneuver_icon",
                    streetTag = "nav_scrolling_street_name"
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_info_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_maneuver_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("2.3 MI • NEXT TURN 2.3 MI • 7 min • ETA 5:06 PM", useUnmergedTree = true).assertIsDisplayed()
    }

    @Composable
    private fun DriveScreenForTest(navState: NavState) {
        KittHudTheme {
            DriveScreen(
                driveDisplay = DriveDisplayState(speedDisplayValue = 45, rpm = 1850),
                telemetry = VehicleTelemetry(),
                obdDiagnostics = ObdDiagnostics(),
                gpsState = GpsState(hasFix = true),
                compassState = CompassState(),
                voiceState = VoiceState(),
                navState = navState,
                activeJourney = ActiveJourneyState(),
                settings = CockpitSettings(),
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
}
