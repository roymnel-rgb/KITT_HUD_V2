package com.kitt.hud

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitDestination
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.LaneBoundary
import com.kitt.hud.data.model.LaneVisionState
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.NavigationDiagnostics
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.RouteLaneItem
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.data.model.FinancialGuardianState
import com.kitt.hud.data.model.NavigationBillingTier
import com.kitt.hud.engine.nav.GoogleMapsNavigationProvider
import com.kitt.hud.engine.nav.NavNotificationPayload
import com.kitt.hud.engine.nav.NavNotificationParsingUtils
import com.kitt.hud.engine.nav.NavigationFinancialGuardian
import com.kitt.hud.engine.nav.NavigationStateEngine
import com.kitt.hud.engine.nav.WazeNavigationProvider
import com.kitt.hud.engine.vision.CameraCoordinateMapper
import com.kitt.hud.engine.vision.CameraCropConfig
import com.kitt.hud.engine.vision.LaneDetectionEngine
import com.kitt.hud.engine.voice.VoiceCommandAction
import com.kitt.hud.engine.voice.VoiceCommandParser
import com.kitt.hud.ui.components.KittUniversalMenuOverlay
import com.kitt.hud.ui.components.RoadTextSegment
import com.kitt.hud.ui.components.parseHighwayShieldSegments
import com.kitt.hud.ui.components.shouldRender3dTurnArrow
import com.kitt.hud.ui.screens.ArNavigationScreen
import com.kitt.hud.ui.theme.KittHudTheme
import com.kitt.hud.viewmodel.CockpitViewModel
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
class V72ArNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    // =========================================================================
    // 1. Camera Coordinate Transformations & 2.1x Zoom Clamping
    // =========================================================================

    @Test
    fun cameraCoordinateMapper_enforcesZoomClampAsymmetricMountCropAndExact1To1Alignment() {
        // Default 2.1x zoom clamped to hardware min/max bounds
        assertEquals(2.1f, CameraCoordinateMapper.clampZoomRatio(2.1f, 0.6f, 10.0f), 0.001f)
        assertEquals(1.8f, CameraCoordinateMapper.clampZoomRatio(2.1f, 1.0f, 1.8f), 0.001f)
        assertEquals(1.0f, CameraCoordinateMapper.clampZoomRatio(0.4f, 1.0f, 8.0f), 0.001f)

        // Asymmetric right-hand mount obstruction crop (22% right crop, 4% top crop)
        val config = CameraCropConfig(
            cropLeft = 0.02f,
            cropRight = 0.22f,
            cropTop = 0.04f,
            cropBottom = 0.06f,
            zoomRatio = 2.1f
        )
        val roi = CameraCoordinateMapper.computeAnalysisRoi(1280, 720, config)
        assertEquals(26, roi.left)
        assertEquals(998, roi.right)
        assertEquals(29, roi.top)
        assertEquals(677, roi.bottom)

        // Verify mathematical 1:1 equivalence between overlay cropped-space projection and PreviewView graphicsLayer transform
        val vpW = 1920f
        val vpH = 1080f
        val previewTx = CameraCoordinateMapper.computePreviewTransform(vpW, vpH, config)
        val testPoints = listOf(
            0.02f to 0.04f, // top-left corner of visible ROI -> (0, 0)
            0.78f to 0.94f, // bottom-right corner of visible ROI -> (vpW, vpH)
            0.40f to 0.72f, // road lane point inside ROI
            0.61f to 0.85f  // right lane point inside ROI
        )
        testPoints.forEach { (fx, fy) ->
            val (cropX, cropY) = CameraCoordinateMapper.fullFrameToCroppedNormalized(fx, fy, config)
            val (overlayPxX, overlayPxY) = CameraCoordinateMapper.croppedNormalizedToViewport(cropX, cropY, vpW, vpH)
            val (previewPxX, previewPxY) = CameraCoordinateMapper.applyPreviewTransformToFullFrameNormalized(
                fx, fy, vpW, vpH, previewTx
            )
            assertEquals("X alignment mismatch at ($fx,$fy)", previewPxX, overlayPxX, 0.05f)
            assertEquals("Y alignment mismatch at ($fx,$fy)", previewPxY, overlayPxY, 0.05f)
        }
    }

    // =========================================================================
    // 2. Navigation Notification Parsing (Google Maps & Optional Waze) + Missing Fields
    // =========================================================================

    @Test
    fun googleMapsProvider_extractsDistinctDistancesFollowingManeuverAndRouteLanesWithoutFabrication() {
        val fullPayload = NavNotificationPayload(
            packageName = GoogleMapsNavigationProvider.packageName,
            title = "500 ft · Turn right onto Bankhead Hwy",
            text = "Then turn left onto Maple St",
            subText = "14 min • 8.6 mi • 4:42 PM ETA",
            textLines = listOf("Use right 2 lanes to turn right"),
            isOngoing = true
        )
        val parsed = GoogleMapsNavigationProvider.parseNotification(fullPayload)
        assertNotNull(parsed)
        assertEquals(ManeuverType.TURN_RIGHT, parsed!!.maneuver)
        assertEquals("500 FT", parsed.nextTurnDistanceText)
        assertEquals("8.6 MI", parsed.remainingDistanceText)
        assertEquals("14 min", parsed.remainingTimeText)
        assertEquals("4:42 PM", parsed.etaText)
        assertEquals(ManeuverType.TURN_LEFT, parsed.followingManeuver)
        assertTrue("Expected route lane recommendations from explicit right-2-lanes cue", parsed.routeLaneRecommendations.isNotEmpty())
        assertTrue(parsed.routeLaneRecommendations.any { it.isRecommended })

        // Missing following maneuver, ETA, and lane guidance MUST NOT be fabricated
        val minimalPayload = NavNotificationPayload(
            packageName = GoogleMapsNavigationProvider.PACKAGE_NAME,
            title = "0.4 mi · Fork left onto I-20 W",
            text = "I-20 West",
            subText = null,
            isOngoing = true
        )
        val minimal = GoogleMapsNavigationProvider.parseNotification(minimalPayload)
        assertNotNull(minimal)
        assertEquals(ManeuverType.FORK_LEFT, minimal!!.maneuver)
        assertEquals("0.4 MI", minimal.nextTurnDistanceText)
        assertNull("Following maneuver must stay null when absent", minimal.followingManeuver)
        assertEquals("", minimal.etaText)
        assertEquals("", minimal.remainingDistanceText)
        assertEquals("", minimal.remainingTimeText)
        assertTrue("Route lanes must stay empty when absent", minimal.routeLaneRecommendations.isEmpty())

        // Non-navigation Google Maps card must be ignored
        val nonNav = GoogleMapsNavigationProvider.parseNotification(
            NavNotificationPayload(
                packageName = GoogleMapsNavigationProvider.PACKAGE_NAME,
                title = "Rate your visit to BP Station",
                text = "Share photos and review",
                isOngoing = false
            )
        )
        assertNull(nonNav)
    }

    @Test
    fun wazeProvider_buildsOfficialDeepLinkAndParsesPartialNotificationConservatively() {
        val intent = WazeNavigationProvider.buildLaunchIntent("1979 US-27, Carrollton, GA")
        val uriStr = intent.data.toString()
        assertTrue(uriStr.startsWith("https://waze.com/ul?q="))
        assertTrue(uriStr.contains("navigate=yes"))

        val wazePayload = NavNotificationPayload(
            packageName = WazeNavigationProvider.PACKAGE_NAME,
            title = "300 ft · Exit right toward Carrollton",
            text = "US-27 South",
            subText = "11 min · 6.2 mi · 5:15 PM",
            isOngoing = true
        )
        val parsed = WazeNavigationProvider.parseNotification(wazePayload)
        assertNotNull(parsed)
        assertEquals(NavProvider.WAZE, parsed!!.provider)
        assertEquals("WAZE", parsed.sourceLabel)
        assertEquals(ManeuverType.EXIT_RIGHT, parsed.maneuver)
        assertEquals("300 FT", parsed.nextTurnDistanceText)
        assertEquals("6.2 MI", parsed.remainingDistanceText)
        assertEquals("11 min", parsed.remainingTimeText)
        assertEquals("5:15 PM", parsed.etaText)
        assertNull(parsed.followingManeuver)
        assertTrue(parsed.routeLaneRecommendations.isEmpty())

        // Engine routes live notification and clears state when notification is removed
        val engine = NavigationStateEngine()
        assertTrue(engine.onNotificationPayloadReceived(wazePayload))
        assertTrue(engine.navState.value.isActive)
        assertEquals("WAZE", engine.navState.value.sourceLabel)
        engine.onProviderNotificationRemoved(WazeNavigationProvider.PACKAGE_NAME)
        assertFalse(engine.navState.value.isActive)
        assertEquals("--:--", engine.navState.value.etaText)
        assertEquals("---", engine.navState.value.nextTurnDistanceText)
    }

    // =========================================================================
    // 3. Unreliable Lane Detection Suppression vs Genuine Synthetic Road Lock
    // =========================================================================

    @Test
    fun laneDetectionEngine_suppressesUnreliableFramesAndLocksCleanConvergingRoadMarkings() {
        val engine = LaneDetectionEngine()

        // Blank dark frame -> strictly unreliable, no fabricated lane coordinates
        val darkBmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        darkBmp.eraseColor(Color.rgb(22, 24, 28))
        val darkState = engine.analyzeBitmapFrame(
            bitmap = darkBmp,
            cropLeft = 0f,
            cropRight = 0f,
            cropTop = 0f,
            cropBottom = 0f,
            sourceName = "dark_test",
            clockMs = 10_000L
        )
        assertFalse(LaneDetectionEngine.isLaneOverlayReliable(darkState, nowMs = 10_050L))
        assertNull(darkState.leftLane)
        assertNull(darkState.rightLane)
        assertEquals("LANE DETECTION UNAVAILABLE", darkState.statusNote)

        // Synthetic straight highway road frame with converging yellow-left and white-right markings
        // Rasterized directly with setPixel so pixels exist deterministically under Robolectric LEGACY & NATIVE modes
        val roadBmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        roadBmp.eraseColor(Color.rgb(42, 46, 52)) // dark asphalt
        val yellowColor = Color.rgb(245, 205, 40)
        val whiteColor = Color.rgb(245, 245, 248)
        for (y in 82..178) {
            val frac = (y - 82f) / (178f - 82f) // 0 at horizon -> 1 at bottom
            val leftCenter = (134f + (68f - 134f) * frac).toInt()
            val rightCenter = (186f + (252f - 186f) * frac).toInt()
            for (dx in -2..2) {
                roadBmp.setPixel((leftCenter + dx).coerceIn(0, 319), y, yellowColor)
                roadBmp.setPixel((rightCenter + dx).coerceIn(0, 319), y, whiteColor)
            }
        }

        // Run 2 consecutive frames so temporal tracker builds confident lock
        engine.analyzeBitmapFrame(roadBmp, 0f, 0f, 0f, 0f, "road_test", clockMs = 20_000L)
        val locked = engine.analyzeBitmapFrame(roadBmp, 0f, 0f, 0f, 0f, "road_test", clockMs = 20_050L)
        assertTrue(
            "Expected reliable lock on clear converging road lines (conf=${locked.overallConfidence})",
            LaneDetectionEngine.isLaneOverlayReliable(locked, nowMs = 20_100L)
        )
        assertNotNull(locked.leftLane)
        assertNotNull(locked.rightLane)
        assertTrue(locked.overallConfidence >= LaneDetectionEngine.MIN_CONFIDENCE_THRESHOLD)
        assertFalse(locked.isStale)

        // Stale frame suppression (> 1200ms old)
        assertFalse(LaneDetectionEngine.isLaneOverlayReliable(locked, nowMs = 25_000L))
        assertTrue(LaneDetectionEngine.isLaneOverlayReliable(locked, nowMs = 20_400L))

        darkBmp.recycle()
        roadBmp.recycle()
    }

    // =========================================================================
    // 4. Unified AR NAVIGATION Menu, Layout, OBD-II Speed Priority & Suppression UI
    // =========================================================================

    @Test
    fun universalMenu_hasSingleArNavigationEntryAndRemovesLegacyVisionAndNavEntries() {
        val destinations = CockpitDestination.entries
        assertTrue(destinations.any { it == CockpitDestination.AR_NAVIGATION && it.label == "AR NAVIGATION" })
        assertFalse(destinations.any { it.label.contains("VISION", ignoreCase = true) })
        assertFalse(destinations.any { it.label.equals("K.I.T.T. NAV", ignoreCase = true) })
        assertEquals(VoiceCommandAction.Navigate(CockpitDestination.AR_NAVIGATION), VoiceCommandParser.parse("Open AR navigation"))
        assertEquals(VoiceCommandAction.Navigate(CockpitDestination.AR_NAVIGATION), VoiceCommandParser.parse("Open navigation"))

        composeRule.setContent {
            KittHudTheme {
                KittUniversalMenuOverlay(
                    currentDestination = CockpitDestination.AR_NAVIGATION,
                    settings = CockpitSettings(),
                    onSelectDestination = {},
                    onToggleGaugeMode = {},
                    onToggleSpeedUnit = {},
                    onToggleMute = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_item_ar_navigation").assertIsDisplayed()
        composeRule.onNodeWithText("AR NAVIGATION").assertIsDisplayed()
    }

    @Test
    fun arNavigationScreen_displaysUnifiedHudObdSpeedPriorityAndSuppressesUnavailableGuidance() {
        val now = System.currentTimeMillis()
        // Centralized V7.1 speed selector: OBD-II 64 MPH beats GPS 52 MPH
        val driveDisplay = CockpitViewModel.computeDriveDisplayState(
            telemetry = VehicleTelemetry(
                obdSpeedKmh = 103.0, // ~64 MPH
                lastSpeedUpdateMs = now,
                rpm = 2150,
                lastRpmUpdateMs = now
            ),
            gps = GpsState(hasFix = true, speedKmh = 83.7, lastFixEpochMs = now),
            settings = CockpitSettings(speedUnit = SpeedUnit.MPH),
            measuredAverageMpg = 22.0,
            nowMs = now
        )
        assertEquals(SpeedSource.OBD_II, driveDisplay.speedSource)
        assertEquals(64, driveDisplay.speedDisplayValue)

        // Active route WITH following maneuver and WITHOUT route lane recommendations; lane detection unavailable
        val navState = NavState(
            isActive = true,
            destinationName = "Atlanta Airport",
            maneuver = ManeuverType.EXIT_RIGHT,
            followingManeuver = ManeuverType.TURN_LEFT,
            followingInstruction = "Turn left onto Airport Blvd",
            currentStreet = "I-20 East Exit 51B",
            nextInstruction = "Exit right toward I-285 S",
            etaText = "6:18 PM",
            remainingTimeText = "34 min",
            remainingDistanceText = "28.4 MI",
            nextTurnDistanceText = "0.5 MI",
            provider = NavProvider.GOOGLE_MAPS,
            sourceLabel = "GOOGLE MAPS",
            routeLaneRecommendations = emptyList()
        )

        composeRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(cameraZoom = 2.1f, speedUnit = SpeedUnit.MPH),
                    driveDisplay = driveDisplay,
                    laneState = LaneVisionState(
                        overallConfidence = 0.10f,
                        statusNote = "LANE DETECTION UNAVAILABLE"
                    ),
                    navState = navState,
                    navDiagnostics = NavigationDiagnostics(
                        notificationAccessGranted = true,
                        listenerServiceConnected = true,
                        routeActive = true
                    ),
                    obdDiagnostics = ObdDiagnostics(connectionState = ObdConnectionState.CONNECTED),
                    gpsState = GpsState(hasFix = true, accuracyMeters = 4f),
                    compassState = CompassState(headingDeg = 90f, cardinal = "E"),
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
        composeRule.waitForIdle()

        // Top header elements
        composeRule.onNodeWithTag("ar_nav_top_header").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_voice_modulator").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_title").assertTextContains("AR NAVIGATION")
        composeRule.onNodeWithTag("ar_nav_gps_status").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_obd_status").assertIsDisplayed()

        // Upper-left maneuver & following maneuver
        composeRule.onNodeWithTag("vision_nav_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_next_turn_distance").assertTextContains("0.5 MI")
        composeRule.onNodeWithTag("ar_nav_following_maneuver").assertIsDisplayed()

        // Upper-right perspective lane card: unreliable lanes show unavailable label & empty route lanes stay hidden
        composeRule.onNodeWithTag("ar_nav_perspective_lane_card").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_lane_unavailable_label").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_route_lane_guidance").assertDoesNotExist()

        // Bottom instrument strip: centralized OBD-II speed priority, time, distance, ETA, compass
        composeRule.onNodeWithTag("ar_nav_bottom_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_speed_value").assertTextContains("64")
        composeRule.onNodeWithTag("speed_source_indicator").assertTextContains("OBD-II")
        composeRule.onNodeWithTag("ar_nav_unit_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_remaining_time", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_remaining_distance", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_eta", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_compass").assertTextContains("E")
    }

    @Test
    fun arNavigationScreen_showsRouteLaneGuidanceOnlyWhenGenuinelyProvided() {
        val navWithLanes = NavState(
            isActive = true,
            destinationName = "I-20 East",
            maneuver = ManeuverType.EXIT_RIGHT,
            currentStreet = "I-20 East",
            nextTurnDistanceText = "800 FT",
            routeLaneRecommendations = listOf(
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "↑"),
                RouteLaneItem(listOf(ManeuverType.EXIT_RIGHT), isRecommended = true, label = "↗")
            )
        )

        val validLeft = LaneBoundary(
            points = listOf(0.42f to 0.55f, 0.28f to 0.90f),
            isYellow = true,
            isDashed = false,
            confidence = 0.80f
        )
        val validRight = LaneBoundary(
            points = listOf(0.58f to 0.55f, 0.72f to 0.90f),
            isYellow = false,
            isDashed = true,
            confidence = 0.78f
        )

        composeRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(),
                    driveDisplay = DriveDisplayState(speedDisplayValue = 55, speedSource = SpeedSource.GPS),
                    laneState = LaneVisionState(
                        leftLane = validLeft,
                        rightLane = validRight,
                        overallConfidence = 0.78f,
                        detectedLaneCount = 2,
                        egoLaneIndex = 0,
                        lastValidFrameMs = android.os.SystemClock.elapsedRealtime()
                    ),
                    navState = navWithLanes,
                    navDiagnostics = NavigationDiagnostics(),
                    obdDiagnostics = ObdDiagnostics(),
                    gpsState = GpsState(hasFix = true),
                    compassState = CompassState(headingDeg = 0f, cardinal = "N"),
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
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("ar_lane_unavailable_label").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_route_lane_guidance").assertIsDisplayed()
        composeRule.onNodeWithTag("speed_source_indicator").assertTextContains("GPS")
    }

    // =========================================================================
    // 5. Financial Guardian (998-Destination Cap, Rollover & Free Fallback)
    // =========================================================================

    @Test
    fun financialGuardian_enforces998DestinationCapAutomaticFreeFallbackAndMonthlyReset() {
        val dec2026Ms = 1796083200000L // 2026-12-01T00:00:00Z
        val jan2027Ms = 1798761600000L // 2027-01-01T00:00:00Z
        assertEquals("2026-12", NavigationFinancialGuardian.currentYearMonthUtc(dec2026Ms))
        assertEquals("2027-01", NavigationFinancialGuardian.currentYearMonthUtc(jan2027Ms))

        // Default ($0 budget): SDK disabled -> immediately routes to free fallback without incrementing counter
        val freeDecision = NavigationFinancialGuardian.authorizeDestinationDispatch(
            storedYearMonth = "2026-12",
            storedMonthlyCount = 0,
            sdkRequestedEnabled = false,
            sdkApiKeyConfigured = false,
            preferredProvider = NavProvider.GOOGLE_MAPS,
            nowMs = dec2026Ms
        )
        assertFalse(freeDecision.useGoogleNavSdk)
        assertEquals(0, freeDecision.nextMonthlyCount)
        assertEquals(NavigationBillingTier.FREE_FALLBACK_INTENT_AND_LISTENER, freeDecision.guardianState.activeTier)
        assertFalse(freeDecision.guardianState.limitReached)

        // 998th destination when SDK enabled + key configured is still allowed (hard cap = 998)
        val allow998 = NavigationFinancialGuardian.authorizeDestinationDispatch(
            storedYearMonth = "2026-12",
            storedMonthlyCount = 997,
            sdkRequestedEnabled = true,
            sdkApiKeyConfigured = true,
            preferredProvider = NavProvider.GOOGLE_MAPS,
            nowMs = dec2026Ms
        )
        assertTrue(allow998.useGoogleNavSdk)
        assertEquals(998, allow998.nextMonthlyCount)
        assertEquals(0, allow998.guardianState.remainingQuota)
        assertTrue(allow998.guardianState.limitReached)

        // 999th destination MUST be strictly blocked and automatically downgraded to free fallback
        val block999 = NavigationFinancialGuardian.authorizeDestinationDispatch(
            storedYearMonth = "2026-12",
            storedMonthlyCount = 998,
            sdkRequestedEnabled = true,
            sdkApiKeyConfigured = true,
            preferredProvider = NavProvider.GOOGLE_MAPS,
            nowMs = dec2026Ms
        )
        assertFalse("999th destination must NEVER invoke billable Nav SDK", block999.useGoogleNavSdk)
        assertEquals(998, block999.nextMonthlyCount)
        assertTrue(block999.guardianState.limitReached)
        assertEquals(NavigationBillingTier.FREE_FALLBACK_INTENT_AND_LISTENER, block999.guardianState.activeTier)

        // Calendar month rollover automatically resets quota back to 0 and allows 1st destination of new month
        val rollover = NavigationFinancialGuardian.authorizeDestinationDispatch(
            storedYearMonth = "2026-12",
            storedMonthlyCount = 998,
            sdkRequestedEnabled = true,
            sdkApiKeyConfigured = true,
            preferredProvider = NavProvider.GOOGLE_MAPS,
            nowMs = jan2027Ms
        )
        assertTrue(rollover.useGoogleNavSdk)
        assertEquals(1, rollover.nextMonthlyCount)
        assertEquals("2027-01", rollover.nextYearMonth)
        assertFalse(rollover.guardianState.limitReached)
        assertEquals(NavigationBillingTier.GOOGLE_NAV_SDK_FREE_TIER, rollover.guardianState.activeTier)
    }

    // =========================================================================
    // 6. Dynamic Highway Route Shield Parser, 3D Turn Arrow & Reconciled AR HUD
    // =========================================================================

    @Test
    fun highwayShieldParserAnd3dTurnArrowClassifier_behaveDeterministically() {
        val seg166 = parseHighwayShieldSegments("toward 166 WEST")
        assertTrue(seg166.contains(RoadTextSegment.Shield("166")))
        assertTrue(seg166.any { it is RoadTextSegment.Plain && it.text.contains("toward") })
        assertTrue(seg166.any { it is RoadTextSegment.Plain && it.text.contains("WEST") })

        val segI20 = parseHighwayShieldSegments("Merge onto I-20 W")
        assertTrue(segI20.contains(RoadTextSegment.Shield("I-20")))

        // Distance numbers followed by units (e.g. "500 ft") must NOT be misclassified as highway shields
        val segDistance = parseHighwayShieldSegments("500 ft Turn right onto Maple St")
        assertFalse(segDistance.any { it is RoadTextSegment.Shield && it.routeCode == "500" })

        // Hours + minutes format matches Google Maps reference ("1 hr 37 min")
        assertEquals("1 hr 37 min", NavNotificationParsingUtils.extractRemainingTime("1 hr 37 min · 57 mi · 10:49 AM"))

        // 3D curved turn arrow activates on active directional turns, stays false on straight/inactive
        assertTrue(shouldRender3dTurnArrow(NavState(isActive = true, maneuver = ManeuverType.TURN_RIGHT)))
        assertTrue(shouldRender3dTurnArrow(NavState(isActive = true, maneuver = ManeuverType.EXIT_LEFT)))
        assertFalse(shouldRender3dTurnArrow(NavState(isActive = true, maneuver = ManeuverType.STRAIGHT)))
        assertFalse(shouldRender3dTurnArrow(NavState(isActive = false, maneuver = ManeuverType.TURN_RIGHT)))
    }

    @Test
    fun arNavigationScreen_rendersReconciledReferenceHudShieldsLaneShiftAndMountClearGuardian() {
        var appliedCropRight = 0f
        var appliedCropBottom = 0f
        var appliedZoom = 0f

        val navState = NavState(
            isActive = true,
            destinationName = "Carrollton, GA",
            maneuver = ManeuverType.STRAIGHT,
            followingManeuver = ManeuverType.TURN_RIGHT,
            followingInstruction = "Turn right",
            currentStreet = "toward 166 WEST",
            nextInstruction = "toward 166 WEST",
            etaText = "10:49 AM",
            remainingTimeText = "1 hr 37 min",
            remainingDistanceText = "57 MI",
            nextTurnDistanceText = "0.8 MI",
            routeLaneRecommendations = listOf(
                RouteLaneItem(listOf(ManeuverType.TURN_LEFT), isRecommended = true, label = "↰"),
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "↑"),
                RouteLaneItem(listOf(ManeuverType.STRAIGHT), isRecommended = false, label = "↑")
            )
        )
        val cappedGuardian = FinancialGuardianState(
            yearMonth = "2026-12",
            monthlyDestinationsUsed = 998,
            monthlyHardLimit = 998,
            remainingQuota = 0,
            limitReached = true,
            sdkEnabledByUser = true,
            sdkKeyConfigured = true,
            activeTier = NavigationBillingTier.FREE_FALLBACK_INTENT_AND_LISTENER,
            statusSummary = "Monthly limit reached (998/998) — Free Navigation Fallback active"
        )

        composeRule.setContent {
            KittHudTheme {
                ArNavigationScreen(
                    settings = CockpitSettings(cameraZoom = 2.1f, speedUnit = SpeedUnit.MPH),
                    driveDisplay = DriveDisplayState(speedDisplayValue = 60, speedSource = SpeedSource.OBD_II),
                    laneState = LaneVisionState(overallConfidence = 0.80f),
                    navState = navState,
                    navDiagnostics = NavigationDiagnostics(
                        notificationAccessGranted = true,
                        listenerServiceConnected = true,
                        routeActive = true,
                        guardianState = cappedGuardian
                    ),
                    obdDiagnostics = ObdDiagnostics(connectionState = ObdConnectionState.CONNECTED),
                    gpsState = GpsState(hasFix = true),
                    compassState = CompassState(headingDeg = 270f, cardinal = "W"),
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
                    onUpdateCropAndZoom = { _, r, _, b, z ->
                        appliedCropRight = r
                        appliedCropBottom = b
                        appliedZoom = z
                    },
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
        composeRule.waitForIdle()

        // Inline dynamic white-oval highway shield & flush "Then" sub-tab
        composeRule.onNodeWithTag("ar_nav_route_shield_166", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_following_maneuver").assertIsDisplayed()

        // Upper-right LANE GUIDANCE PiP card with "← Move left" recommendation pill
        composeRule.onNodeWithTag("ar_nav_perspective_lane_card").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_route_lane_guidance").assertIsDisplayed()
        composeRule.onNodeWithText("← Move left", useUnmergedTree = true).assertIsDisplayed()

        // Sculpted bottom console telemetry
        composeRule.onNodeWithText("1 hr 37 min", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("57 MI", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("10:49 AM", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("ar_nav_compass").assertTextContains("W")

        // Open stationary calibration drawer -> verify Financial Guardian status + Mount Clear preset
        composeRule.onNodeWithTag("vision_calibration_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_nav_financial_guardian_status").assertExists()
        composeRule.onNodeWithTag("ar_cal_preset_mount_clear").performClick()
        composeRule.waitForIdle()
        assertEquals(0.16f, appliedCropRight, 0.001f)
        assertEquals(0.12f, appliedCropBottom, 0.001f)
        assertEquals(2.1f, appliedZoom, 0.001f)
    }
}
