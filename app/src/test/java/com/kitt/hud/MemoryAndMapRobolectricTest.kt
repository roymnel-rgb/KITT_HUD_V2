package com.kitt.hud

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.JourneyRecordingDiagnostics
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.memory.JourneyAnalyticsAndExport
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.screens.MemoryScreen
import com.kitt.hud.ui.theme.KittHudTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port")
class MemoryAndMapRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleJourney = JourneyEntity(
        id = 101L,
        startTimeMs = 1_700_000_000_000L,
        endTimeMs = 1_700_000_900_000L,
        distanceMiles = 14.32,
        avgSpeedMph = 52.4,
        maxSpeedMph = 68.0,
        durationSec = 900L,
        movingTimeSec = 820L,
        stationaryTimeSec = 80L,
        estimatedFuelUsedGallons = 0.61,
        routePointsCount = 3,
        syncedObdSamples = 3,
        isCompleted = true
    )

    private val samplePoints = listOf(
        JourneyPointEntity(
            id = 1L, journeyId = 101L, timestampMs = 1_700_000_000_000L,
            latitude = 33.5801, longitude = -85.0766, gpsSpeedKmh = 45.0, obdSpeedKmh = 46.0,
            rpm = 1800, fuelLevelPct = 70.0, accuracyMeters = 5.0f
        ),
        JourneyPointEntity(
            id = 2L, journeyId = 101L, timestampMs = 1_700_000_450_000L,
            latitude = 33.6105, longitude = -85.0550, gpsSpeedKmh = 88.0, obdSpeedKmh = 90.0,
            rpm = 2250, fuelLevelPct = 68.5, accuracyMeters = 6.0f
        ),
        JourneyPointEntity(
            id = 3L, journeyId = 101L, timestampMs = 1_700_000_900_000L,
            latitude = 33.6420, longitude = -85.0290, gpsSpeedKmh = 105.0, obdSpeedKmh = 109.0,
            rpm = 2500, fuelLevelPct = 66.8, accuracyMeters = 5.5f
        )
    )

    @Test
    fun memoryScreen_displaysSummariesRouteMapExportDiagnosticsAndDeleteConfirmation() {
        var deletedId: Long? = null
        var csvExported = false
        var gpxExported = false
        var autoTripToggled = false

        val summaries = JourneyAnalyticsAndExport.computeJourneySummaries(
            listOf(sampleJourney),
            nowMs = sampleJourney.endTimeMs + 10_000L
        )

        composeRule.setContent {
            KittHudTheme {
                MemoryScreen(
                    activeJourney = ActiveJourneyState(
                        isRecordingJourney = true,
                        currentJourneyId = 101L,
                        elapsedSec = 900L,
                        movingTimeSec = 820L,
                        distanceMiles = 14.32,
                        avgSpeedMph = 52.4,
                        maxSpeedMph = 68.0,
                        samplesLogged = 3
                    ),
                    journeyDiagnostics = JourneyRecordingDiagnostics(
                        gpsPermissionGranted = true,
                        gpsProviderEnabled = true,
                        hasGpsFix = true,
                        lastAccuracyMeters = 5.5f,
                        serviceRunning = true,
                        recordedPointsCount = 3,
                        lastLocationTimestampMs = 1_700_000_900_000L,
                        currentDistanceMiles = 14.32,
                        localStorageStatus = "OK (42.5 GB FREE)",
                        lastError = null,
                        recoveredJourneyCount = 1
                    ),
                    journeys = listOf(sampleJourney),
                    journeySummaries = summaries,
                    selectedJourneyId = 101L,
                    selectedJourneyPoints = samplePoints,
                    videos = emptyList(),
                    watchState = SystemWatchState(freeStorageGb = 42.5),
                    unit = SpeedUnit.MPH,
                    autoTripDetectionEnabled = false,
                    onSelectJourney = {},
                    onToggleJourneyRecording = {},
                    onToggleAutoTripDetection = { autoTripToggled = true },
                    onExportJourneyCsv = { csvExported = true },
                    onExportJourneyGpx = { gpxExported = true },
                    onOpenVisionForVideo = {},
                    onShareVideo = {},
                    onDeleteVideo = {},
                    onDeleteJourney = { deletedId = it },
                    onOpenMenu = {}
                )
            }
        }

        // 1. Portrait scroll list top: summaries, live banner, auto-trip toggle, delete dialog
        composeRule.onNodeWithTag("memory_summaries_row").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_active_journey_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_auto_trip_toggle").performClick()
        assertTrue(autoTripToggled)

        // Delete button must open confirmation dialog first (not delete immediately)
        composeRule.onNodeWithTag("delete_journey_101").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("delete_journey_confirmation_dialog").assertExists()
        composeRule.onNodeWithTag("delete_journey_confirmation_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("DELETE RECORDED JOURNEY?").assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_delete_journey_button").performClick()
        assertEquals(null, deletedId)

        // Confirm delete executes callback
        composeRule.onNodeWithTag("delete_journey_101").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_journey_button").performClick()
        assertEquals(101L, deletedId)

        // 2. Route Maps toggle: map, attribution, exports
        composeRule.onNodeWithTag("memory_tab_route_map").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("journey_route_map_view").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("map_attribution_text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("map_speed_color_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("trip_replay").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("trip_timeline").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("export_csv_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("export_gpx_button").performScrollTo().performClick()
        assertTrue(csvExported)
        assertTrue(gpxExported)

        // 3. Videos toggle, then back to Journeys for diagnostics at the bottom
        composeRule.onNodeWithTag("memory_tab_videos").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("SEGMENTED RAW VIDEO CLIPS (0)").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_tab_journeys").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("memory_diagnostics_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("GPS PERMISSION").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("GRANTED").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("FOREGROUND ACTIVE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("LOCAL STORAGE STATUS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("OK (42.5 GB FREE)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("LAST RECORDING ERROR").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun driveScreen_displaysTripRecordingIndicatorAndLiveTripDistance() {
        composeRule.setContent {
            KittHudTheme {
                DriveScreen(
                    driveDisplay = DriveDisplayState(
                        speedDisplayValue = 55,
                        speedSource = SpeedSource.OBD_II,
                        rpm = 2150,
                        tripDistanceMiles = 14.3,
                        tripDurationSec = 900L
                    ),
                    telemetry = VehicleTelemetry(obdSpeedKmh = 88.5, rpm = 2150),
                    obdDiagnostics = ObdDiagnostics(connectionState = ObdConnectionState.CONNECTED),
                    gpsState = GpsState(hasFix = true, permissionGranted = true, providerEnabled = true),
                    compassState = CompassState(),
                    voiceState = VoiceState(),
                    navState = NavState(),
                    activeJourney = ActiveJourneyState(
                        isRecordingJourney = true,
                        distanceMiles = 14.3,
                        elapsedSec = 900L
                    ),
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

        composeRule.onNodeWithTag("drive_recording_indicator").assertIsDisplayed()
        composeRule.onNodeWithText("TRIP REC").assertIsDisplayed()
        composeRule.onNodeWithTag("drive_retro_kitt_cluster").assertIsDisplayed()
    }
}
