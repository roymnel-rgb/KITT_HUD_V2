package com.kitt.hud

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.LaneVisionState
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.NavigationDiagnostics
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.vision.LaneDetectionEngine
import com.kitt.hud.ui.components.DESTINATION_EDIT_TEXT_TAG
import com.kitt.hud.ui.screens.ArNavigationScreen
import com.kitt.hud.ui.theme.KittHudTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class NavDestinationEntryRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun findTaggedEditText(root: View): EditText? {
        if (root is EditText && root.tag == DESTINATION_EDIT_TEXT_TAG) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findTaggedEditText(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    @Test
    fun `destination entry configures no extract ui flags allows typing clear and keyboard go launch`() {
        var rootView: View? = null
        var portraitMode by mutableStateOf(false)
        var launchedQuery: String? = null
        var launchedProvider: NavProvider? = null
        var setDestName: String? = null

        composeTestRule.setContent {
            rootView = LocalView.current
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(),
                    driveDisplay = DriveDisplayState(),
                    laneState = LaneVisionState(),
                    navState = NavState(),
                    navDiagnostics = NavigationDiagnostics(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    watchState = SystemWatchState(),
                    activeJourney = ActiveJourneyState(),
                    recordedVideos = emptyList(),
                    laneEngine = LaneDetectionEngine(),
                    isVehicleMoving = false,
                    isPortraitEntryMode = portraitMode,
                    onSetPortraitEntryMode = { portraitMode = it },
                    onLaneStateUpdated = {},
                    onCameraHealthChanged = {},
                    onUpdateCropAndZoom = { _, _, _, _, _ -> },
                    onSelectNavProvider = {},
                    onSetDestination = { name, _, _, _ -> setDestName = name },
                    onLaunchNavigation = { query, provider ->
                        launchedQuery = query
                        launchedProvider = provider
                    },
                    onClearRoute = {},
                    onRefreshNotificationAccess = {},
                    onToggleSpeedUnit = {},
                    onVoiceCommandTap = {},
                    onOpenObdLink = {},
                    onCreateVideoFile = { File("tmp.mp4") },
                    onVideoRecordingChanged = { _, _ -> },
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Tap destination trigger while stationary -> enters dedicated Destination Entry Mode
        composeTestRule.onNodeWithTag("nav_destination_input").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_destination_entry_mode").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_entry_input_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ar_navigation_screen").assertDoesNotExist()

        // Inspect native EditText configuration for Samsung/Android landscape extract prevention
        val editText = findTaggedEditText(rootView!!)
        assertNotNull("Expected native destination EditText", editText)
        val imeOpts = editText!!.imeOptions
        assertTrue(
            "IME_FLAG_NO_EXTRACT_UI must be set",
            (imeOpts and EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0
        )
        assertTrue(
            "IME_FLAG_NO_FULLSCREEN must be set",
            (imeOpts and EditorInfo.IME_FLAG_NO_FULLSCREEN) != 0
        )
        assertEquals(EditorInfo.IME_ACTION_GO, imeOpts and EditorInfo.IME_MASK_ACTION)
        assertTrue(editText.isCursorVisible)

        // Toggle temporary Portrait Mode ON
        composeTestRule.onNodeWithTag("nav_entry_portrait_toggle").performClick()
        composeTestRule.waitForIdle()
        assertTrue("Portrait toggle should enable temporary portrait mode", portraitMode)

        // Type address and test Clear button
        composeTestRule.runOnUiThread {
            editText.setText("1979 US-27, Carrollton, GA")
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_entry_clear_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_entry_clear_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("", editText.text.toString())

        // Re-type destination and submit via keyboard GO action
        composeTestRule.runOnUiThread {
            editText.setText("100 Adamson Sq, Carrollton, GA")
            editText.onEditorAction(EditorInfo.IME_ACTION_GO)
        }
        composeTestRule.waitForIdle()

        // Verify navigation handoff preserved, HUD route set, entry mode exited, and landscape restored
        assertEquals("100 Adamson Sq, Carrollton, GA", setDestName)
        assertEquals("100 Adamson Sq, Carrollton, GA", launchedQuery)
        assertEquals(NavProvider.GOOGLE_MAPS, launchedProvider)
        assertFalse("Orientation must automatically restore to landscape after submission", portraitMode)
        composeTestRule.onNodeWithTag("nav_destination_entry_mode").assertDoesNotExist()
        composeTestRule.onNodeWithTag("ar_navigation_screen").assertIsDisplayed()
    }

    @Test
    fun `cancel exits destination entry restores landscape and does not launch maps`() {
        var portraitMode by mutableStateOf(false)
        var launchedQuery: String? = null

        composeTestRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(),
                    driveDisplay = DriveDisplayState(),
                    laneState = LaneVisionState(),
                    navState = NavState(),
                    navDiagnostics = NavigationDiagnostics(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    watchState = SystemWatchState(),
                    activeJourney = ActiveJourneyState(),
                    recordedVideos = emptyList(),
                    laneEngine = LaneDetectionEngine(),
                    isVehicleMoving = false,
                    isPortraitEntryMode = portraitMode,
                    onSetPortraitEntryMode = { portraitMode = it },
                    onLaneStateUpdated = {},
                    onCameraHealthChanged = {},
                    onUpdateCropAndZoom = { _, _, _, _, _ -> },
                    onSelectNavProvider = {},
                    onSetDestination = { _, _, _, _ -> },
                    onLaunchNavigation = { query, _ -> launchedQuery = query },
                    onClearRoute = {},
                    onRefreshNotificationAccess = {},
                    onToggleSpeedUnit = {},
                    onVoiceCommandTap = {},
                    onOpenObdLink = {},
                    onCreateVideoFile = { File("tmp.mp4") },
                    onVideoRecordingChanged = { _, _ -> },
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_destination_input").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_entry_portrait_toggle").performClick()
        composeTestRule.waitForIdle()
        assertTrue(portraitMode)

        composeTestRule.onNodeWithTag("nav_entry_cancel_button").performClick()
        composeTestRule.waitForIdle()

        assertNull(launchedQuery)
        assertFalse("Orientation must automatically restore to landscape after cancel", portraitMode)
        composeTestRule.onNodeWithTag("nav_destination_entry_mode").assertDoesNotExist()
        composeTestRule.onNodeWithTag("ar_navigation_screen").assertIsDisplayed()
    }

    @Test
    fun `destination entry is locked when vehicle is in motion and auto closes if motion starts`() {
        var isMoving by mutableStateOf(true)
        var portraitMode by mutableStateOf(false)

        composeTestRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(),
                    driveDisplay = DriveDisplayState(),
                    laneState = LaneVisionState(),
                    navState = NavState(),
                    navDiagnostics = NavigationDiagnostics(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    watchState = SystemWatchState(),
                    activeJourney = ActiveJourneyState(),
                    recordedVideos = emptyList(),
                    laneEngine = LaneDetectionEngine(),
                    isVehicleMoving = isMoving,
                    isPortraitEntryMode = portraitMode,
                    onSetPortraitEntryMode = { portraitMode = it },
                    onLaneStateUpdated = {},
                    onCameraHealthChanged = {},
                    onUpdateCropAndZoom = { _, _, _, _, _ -> },
                    onSelectNavProvider = {},
                    onSetDestination = { _, _, _, _ -> },
                    onLaunchNavigation = { _, _ -> },
                    onClearRoute = {},
                    onRefreshNotificationAccess = {},
                    onToggleSpeedUnit = {},
                    onVoiceCommandTap = {},
                    onOpenObdLink = {},
                    onCreateVideoFile = { File("tmp.mp4") },
                    onVideoRecordingChanged = { _, _ -> },
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // While moving, tapping destination input does NOT open Destination Entry Mode
        composeTestRule.onNodeWithTag("nav_destination_input").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_destination_entry_mode").assertDoesNotExist()

        // When stationary, user opens Destination Entry Mode and toggles portrait
        isMoving = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_destination_input").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_destination_entry_mode").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_entry_portrait_toggle").performClick()
        composeTestRule.waitForIdle()
        assertTrue(portraitMode)

        // If vehicle starts moving while typing, entry mode auto-closes and restores landscape
        isMoving = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_destination_entry_mode").assertDoesNotExist()
        assertFalse("Portrait mode must auto-restore to landscape when vehicle moves", portraitMode)
    }

    @Test
    fun activeRouteLeavesRouteManagementToMaps() {
        var active by mutableStateOf(true)
        composeTestRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(),
                    driveDisplay = DriveDisplayState(),
                    laneState = LaneVisionState(),
                    navState = NavState(isActive = active),
                    navDiagnostics = NavigationDiagnostics(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    watchState = SystemWatchState(),
                    activeJourney = ActiveJourneyState(),
                    recordedVideos = emptyList(),
                    laneEngine = LaneDetectionEngine(),
                    isVehicleMoving = false,
                    isPortraitEntryMode = false,
                    onSetPortraitEntryMode = {},
                    onLaneStateUpdated = {},
                    onCameraHealthChanged = {},
                    onUpdateCropAndZoom = { _, _, _, _, _ -> },
                    onSelectNavProvider = {},
                    onSetDestination = { _, _, _, _ -> },
                    onLaunchNavigation = { _, _ -> },
                    onClearRoute = {},
                    onRefreshNotificationAccess = {},
                    onToggleSpeedUnit = {},
                    onVoiceCommandTap = {},
                    onOpenObdLink = {},
                    onCreateVideoFile = { File("tmp.mp4") },
                    onVideoRecordingChanged = { _, _ -> },
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("vision_nav_panel").assertExists()
        composeTestRule.onNodeWithTag("nav_destination_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("vision_calibration_button").performClick()
        composeTestRule.onNodeWithTag("vision_calibration_panel").assertExists()
        composeTestRule.onNodeWithTag("ar_clear_route_button").assertDoesNotExist()
        composeTestRule.runOnIdle { active = false }
        composeTestRule.onNodeWithTag("nav_destination_input").assertExists()
    }

    @Test
    fun arRecordTogglesGpsWithoutStartingDashcam() {
        var trip by mutableStateOf(ActiveJourneyState())
        var taps = 0
        composeTestRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(),
                    driveDisplay = DriveDisplayState(),
                    laneState = LaneVisionState(),
                    navState = NavState(isActive = true),
                    navDiagnostics = NavigationDiagnostics(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    watchState = SystemWatchState(),
                    activeJourney = trip,
                    recordedVideos = emptyList(),
                    laneEngine = LaneDetectionEngine(),
                    isVehicleMoving = false,
                    isPortraitEntryMode = false,
                    onSetPortraitEntryMode = {},
                    onLaneStateUpdated = {},
                    onCameraHealthChanged = {},
                    onUpdateCropAndZoom = { _, _, _, _, _ -> },
                    onSelectNavProvider = {},
                    onSetDestination = { _, _, _, _ -> },
                    onLaunchNavigation = { _, _ -> },
                    onClearRoute = {},
                    onRefreshNotificationAccess = {},
                    onToggleSpeedUnit = {},
                    onVoiceCommandTap = {},
                    onOpenObdLink = {},
                    onCreateVideoFile = { error("GPS must not start CameraX") },
                    onToggleJourneyRecording = {
                        taps++
                        trip = trip.copy(isRecordingJourney = !trip.isRecordingJourney)
                    },
                    onVideoRecordingChanged = { _, _ -> },
                    onOpenMenu = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("ar_dashcam_button").assertIsDisplayed()
        val mic = composeTestRule.onNodeWithTag("ar_dashcam_mic")
        mic.assertIsDisplayed().assertTextEquals("MIC ON").performClick()
        mic.assertTextEquals("MUTED")
        composeTestRule.runOnIdle {
            assertEquals(0, taps)
            assertFalse(trip.isRecordingJourney)
        }
        composeTestRule.onNodeWithTag("vision_record_button").assertIsDisplayed().performClick()
        composeTestRule.runOnIdle { assertTrue(trip.isRecordingJourney) }
        composeTestRule.onNodeWithTag("vision_record_button").performClick()
        composeTestRule.runOnIdle {
            assertEquals(2, taps)
            assertFalse(trip.isRecordingJourney)
        }
    }
}
