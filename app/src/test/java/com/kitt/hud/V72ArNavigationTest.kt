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
    fun universalMenu_hasSingleNavigationEntryAndRemovesLegacyVisionAndNavEntries() {
        val destinations = CockpitDestination.entries
        assertTrue(destinations.any { it == CockpitDestination.NAVIGATION && it.label == "NAVIGATION" })
        assertFalse(destinations.any { it.label.contains("VISION", ignoreCase = true) })
        assertFalse(destinations.any { it.label.equals("K.I.T.T. NAV", ignoreCase = true) })
        assertEquals(VoiceCommandAction.Navigate(CockpitDestination.NAVIGATION), VoiceCommandParser.parse("Open AR navigation"))
        assertEquals(VoiceCommandAction.Navigate(CockpitDestination.NAVIGATION), VoiceCommandParser.parse("Open navigation"))

        composeRule.setContent {
            KittHudTheme {
                KittUniversalMenuOverlay(
                    currentDestination = CockpitDestination.NAVIGATION,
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
        composeRule.onNodeWithTag("menu_item_navigation").assertIsDisplayed()
        composeRule.onNodeWithText("NAVIGATION").assertIsDisplayed()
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
}
