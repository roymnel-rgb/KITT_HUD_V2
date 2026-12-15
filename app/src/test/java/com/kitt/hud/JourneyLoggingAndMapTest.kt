package com.kitt.hud

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.data.local.KittDatabase
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.memory.JourneyAnalyticsAndExport
import com.kitt.hud.engine.memory.JourneyRecordingController
import com.kitt.hud.engine.memory.JourneyRepository
import com.kitt.hud.ui.components.JourneyMapMath
import com.kitt.hud.ui.components.RouteMapPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JourneyLoggingAndMapTest {

    private lateinit var context: Context
    private lateinit var db: KittDatabase
    private lateinit var repo: JourneyRepository
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, KittDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = JourneyRepository(context, db.journeyDao())
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
    }

    @Test
    fun startRecordStop_persistsPointsDistanceSpeedsAndSurvivesReload() = runBlocking {
        var fakeClock = 1_700_000_000_000L
        var serviceStarted = false
        var serviceStopped = false

        val controller = JourneyRecordingController(
            context = context,
            journeyRepo = repo,
            scope = testScope,
            startForegroundServiceAction = { serviceStarted = true },
            stopForegroundServiceAction = { serviceStopped = true },
            clockMs = { fakeClock }
        )

        val journeyId = controller.startRecording(autoDetected = false)
        assertNotNull(journeyId)
        assertTrue(serviceStarted)
        assertTrue(controller.activeJourney.value.isRecordingJourney)

        // Simulate 10 seconds of driving north along US-27 in Carrollton, GA (~45 mph / ~72.4 km/h)
        // Each step is ~0.00018 deg latitude (~20 meters/sec = 44.7 mph)
        var lat = 33.58000
        val lng = -85.07660
        for (i in 0..10) {
            fakeClock += 1_000L
            // First 5 seconds with OBD-II connected, last 5 seconds with OBD-II disconnected (GPS fallback)
            if (i <= 5) {
                controller.updateTelemetryContext(
                    telemetry = VehicleTelemetry(
                        obdSpeedKmh = 72.0,
                        rpm = 2100,
                        fuelLevelPct = 70.0 - (i * 0.1),
                        lastSpeedUpdateMs = fakeClock,
                        lastRpmUpdateMs = fakeClock
                    ),
                    tankCapacityGal = 17.9,
                    measuredOrBaselineMpg = 23.0
                )
            } else {
                controller.updateTelemetryContext(
                    telemetry = VehicleTelemetry(),
                    tankCapacityGal = 17.9,
                    measuredOrBaselineMpg = 23.0
                )
            }

            controller.recordLocationSample(
                latitude = lat,
                longitude = lng,
                gpsSpeedKmh = 71.0,
                accuracyMeters = 6.0f,
                altitudeMeters = 335.0,
                bearingDeg = 0f,
                timestampMs = fakeClock
            )
            lat += 0.00018
        }

        // Add 5 stationary seconds at traffic light
        for (i in 1..5) {
            fakeClock += 1_000L
            controller.recordLocationSample(
                latitude = lat,
                longitude = lng,
                gpsSpeedKmh = 0.0,
                accuracyMeters = 5.0f,
                timestampMs = fakeClock
            )
        }

        val completed = controller.stopRecording()
        assertNotNull(completed)
        assertTrue(serviceStopped)
        assertFalse(controller.activeJourney.value.isRecordingJourney)

        // Verify persisted Room state
        val reloaded = repo.getJourneyById(journeyId!!)
        val persistedPoints = repo.getPointsForJourney(journeyId)
        assertNotNull(reloaded)
        assertTrue(reloaded!!.isCompleted)
        assertEquals(16, persistedPoints.size)
        assertTrue("Expected genuine distance > 0.10 mi, got ${reloaded.distanceMiles}", reloaded.distanceMiles > 0.10)
        assertTrue("Expected moving time >= 8s, got ${reloaded.movingTimeSec}", reloaded.movingTimeSec >= 8L)
        assertTrue("Expected stationary time >= 4s, got ${reloaded.stationaryTimeSec}", reloaded.stationaryTimeSec >= 4L)
        assertTrue("Expected max speed near 44-45 mph, got ${reloaded.maxSpeedMph}", reloaded.maxSpeedMph in 42.0..48.0)
        assertTrue("Expected synced OBD samples from first half", reloaded.syncedObdSamples >= 5)
    }

    @Test
    fun gpsFiltering_rejectsPoorAccuracyAndStationaryDrift() {
        // Reject poor GPS accuracy > 35m and null island (0, 0)
        assertFalse(JourneyAnalyticsAndExport.isValidGpsSample(33.58, -85.07, 45.0f))
        assertFalse(JourneyAnalyticsAndExport.isValidGpsSample(0.0, 0.0, 5.0f))
        assertTrue(JourneyAnalyticsAndExport.isValidGpsSample(33.58, -85.07, 12.0f))

        // Stationary wander of ~6 meters while speed is 0.0 km/h must be suppressed
        val drifted = JourneyAnalyticsAndExport.evaluateSegmentDistanceMiles(
            prevLat = 33.58000,
            prevLng = -85.07660,
            prevTimestampMs = 1_000L,
            lat = 33.58005, // ~5.5 meters
            lng = -85.07660,
            timestampMs = 2_000L,
            accuracyMeters = 10.0f,
            effectiveSpeedKmh = 0.0
        )
        assertEquals(0.0, drifted, 1e-6)

        // Teleport jump of 2 km in 1 second must be rejected
        val teleport = JourneyAnalyticsAndExport.evaluateSegmentDistanceMiles(
            prevLat = 33.58000,
            prevLng = -85.07660,
            prevTimestampMs = 1_000L,
            lat = 33.59800,
            lng = -85.07660,
            timestampMs = 2_000L,
            accuracyMeters = 6.0f,
            effectiveSpeedKmh = 60.0
        )
        assertEquals(0.0, teleport, 1e-6)

        // Genuine 25 meter step at 50 km/h (~31 mph) is accepted
        val genuine = JourneyAnalyticsAndExport.evaluateSegmentDistanceMiles(
            prevLat = 33.58000,
            prevLng = -85.07660,
            prevTimestampMs = 1_000L,
            lat = 33.58022,
            lng = -85.07660,
            timestampMs = 3_000L,
            accuracyMeters = 6.0f,
            effectiveSpeedKmh = 50.0
        )
        assertTrue(genuine > 0.01)
    }

    @Test
    fun crashRecovery_recoversUnfinishedJourneyFromPersistedPoints() = runBlocking {
        // Simulate a journey interrupted by unexpected process kill (`isCompleted = false`)
        val startMs = 1_700_000_000_000L
        val id = repo.startJourney(startTimeMs = startMs, autoDetected = false)

        var lat = 33.5800
        for (i in 0..8) {
            repo.logTelemetryPoint(
                JourneyPointEntity(
                    journeyId = id,
                    timestampMs = startMs + (i * 2_000L),
                    latitude = lat,
                    longitude = -85.0766,
                    gpsSpeedKmh = 64.0,
                    obdSpeedKmh = null, // GPS-only trip
                    rpm = null,
                    fuelLevelPct = null,
                    accuracyMeters = 8.0f
                )
            )
            lat += 0.00032 // ~35m per 2s
        }

        // Constructing a new controller simulates app relaunch after crash
        val recoveredController = JourneyRecordingController(
            context = context,
            journeyRepo = repo,
            scope = testScope,
            startForegroundServiceAction = {},
            stopForegroundServiceAction = {}
        )
        // Explicit synchronous recovery call for deterministic assertion
        val recoveredCount = recoveredController.recoverUnfinishedJourneys()

        val recovered = repo.getJourneyById(id)
        assertNotNull(recovered)
        assertTrue("Recovered journey must be marked completed", recovered!!.isCompleted)
        assertTrue("Recovered distance must be > 0.15 mi, got ${recovered.distanceMiles}", recovered.distanceMiles > 0.15)
        assertTrue("Recovered duration must be >= 16s", recovered.durationSec >= 16L)
        assertTrue(recoveredCount >= 0)
        assertTrue(recoveredController.diagnostics.value.recoveredJourneyCount >= 1)
    }

    @Test
    fun autoTripDetection_autoStartsAndAutoStopsOnlyAutoDetectedTrips() = runBlocking {
        var fakeClock = 1_700_100_000_000L
        val controller = JourneyRecordingController(
            context = context,
            journeyRepo = repo,
            scope = testScope,
            startForegroundServiceAction = {},
            stopForegroundServiceAction = {},
            clockMs = { fakeClock }
        )

        // 9 seconds at 25 km/h (~15.5 mph) should NOT start yet
        repeat(9) {
            fakeClock += 1_000L
            controller.evaluateAutoTripTick(effectiveSpeedKmh = 25.0, autoDetectionEnabled = true)
        }
        assertFalse(controller.activeJourney.value.isRecordingJourney)

        // 10th consecutive second triggers auto-start
        fakeClock += 1_000L
        controller.evaluateAutoTripTick(effectiveSpeedKmh = 25.0, autoDetectionEnabled = true)
        assertTrue(controller.activeJourney.value.isRecordingJourney)
        assertTrue(controller.activeJourney.value.autoDetected)

        // 180 seconds stationary (< 2 mph) triggers auto-stop
        repeat(180) {
            fakeClock += 1_000L
            controller.evaluateAutoTripTick(effectiveSpeedKmh = 0.0, autoDetectionEnabled = true)
        }
        assertFalse(controller.activeJourney.value.isRecordingJourney)
    }

    @Test
    fun csvAndGpxExports_produceValidStandardFiles() = runBlocking {
        val journey = JourneyEntity(
            id = 42L,
            startTimeMs = 1_700_000_000_000L,
            endTimeMs = 1_700_000_600_000L,
            distanceMiles = 6.45,
            avgSpeedMph = 38.7,
            maxSpeedMph = 58.2,
            durationSec = 600L,
            movingTimeSec = 540L,
            stationaryTimeSec = 60L,
            estimatedFuelUsedGallons = 0.28,
            routePointsCount = 2,
            syncedObdSamples = 2,
            isCompleted = true
        )
        val pts = listOf(
            JourneyPointEntity(
                journeyId = 42L,
                timestampMs = 1_700_000_000_000L,
                latitude = 33.5801000,
                longitude = -85.0766000,
                gpsSpeedKmh = 55.0,
                obdSpeedKmh = 56.0,
                rpm = 1950,
                fuelLevelPct = 74.0,
                accuracyMeters = 5.0f,
                altitudeMeters = 330.0
            ),
            JourneyPointEntity(
                journeyId = 42L,
                timestampMs = 1_700_000_600_000L,
                latitude = 33.6401000,
                longitude = -85.0512000,
                gpsSpeedKmh = 88.0,
                obdSpeedKmh = 90.0,
                rpm = 2400,
                fuelLevelPct = 72.5,
                accuracyMeters = 6.0f,
                altitudeMeters = 342.0
            )
        )

        val csvFile = repo.exportJourneyToCsvFile(journey, pts)
        val gpxFile = repo.exportJourneyToGpxFile(journey, pts)

        assertTrue(csvFile.exists())
        assertTrue(gpxFile.exists())

        val csv = csvFile.readText()
        assertTrue(csv.contains("timestamp_utc,epoch_ms,latitude,longitude"))
        assertTrue(csv.contains("33.5801000,-85.0766000"))
        assertTrue(csv.contains("1950"))

        val gpx = gpxFile.readText()
        assertTrue(gpx.contains("""<gpx version="1.1""""))
        assertTrue(gpx.contains("""<trkpt lat="33.5801000" lon="-85.0766000">"""))
        assertTrue(gpx.contains("<ele>330.0</ele>"))
        assertTrue(gpx.contains("</trkseg>"))
    }

    @Test
    fun summariesAndMapMath_computeAccuratePeriodsAndAutoFitBounds() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.JUNE, 18, 15, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val todayTrip = JourneyEntity(
            id = 1, startTimeMs = now - 3_600_000L, endTimeMs = now - 1_800_000L,
            distanceMiles = 12.5, avgSpeedMph = 25.0, maxSpeedMph = 45.0, durationSec = 1800L
        )
        val thisMonthTrip = JourneyEntity(
            id = 2, startTimeMs = now - (10L * 86_400_000L), endTimeMs = now - (10L * 86_400_000L) + 1200_000L,
            distanceMiles = 20.0, avgSpeedMph = 60.0, maxSpeedMph = 70.0, durationSec = 1200L
        )
        val lastYearTrip = JourneyEntity(
            id = 3, startTimeMs = now - (400L * 86_400_000L), endTimeMs = now - (400L * 86_400_000L) + 3600_000L,
            distanceMiles = 50.0, avgSpeedMph = 50.0, maxSpeedMph = 65.0, durationSec = 3600L
        )

        val summaries = JourneyAnalyticsAndExport.computeJourneySummaries(
            listOf(todayTrip, thisMonthTrip, lastYearTrip),
            nowMs = now
        )
        assertEquals(82.5, summaries.cumulative.totalMiles, 0.01)
        assertEquals(3, summaries.cumulative.tripCount)
        assertEquals(12.5, summaries.daily.totalMiles, 0.01)
        assertEquals(32.5, summaries.monthly.totalMiles, 0.01)
        assertEquals(32.5, summaries.annual.totalMiles, 0.01)

        // Verify Web Mercator auto-fit keeps both start & finish strictly inside canvas bounds
        val mapPts = listOf(
            RouteMapPoint(33.5801, -85.0766, JourneyMapMath.lonToWorldX(-85.0766), JourneyMapMath.latToWorldY(33.5801), 35.0),
            RouteMapPoint(33.6500, -85.0100, JourneyMapMath.lonToWorldX(-85.0100), JourneyMapMath.latToWorldY(33.6500), 62.0)
        )
        val viewport = JourneyMapMath.computeFitViewport(mapPts, widthPx = 800f, heightPx = 450f)
        val pStart = JourneyMapMath.worldToScreen(mapPts[0].worldX, mapPts[0].worldY, viewport, 800f, 450f)
        val pEnd = JourneyMapMath.worldToScreen(mapPts[1].worldX, mapPts[1].worldY, viewport, 800f, 450f)

        assertTrue("Start X must be within map width: ${pStart.x}", pStart.x in 50f..750f)
        assertTrue("Start Y must be within map height: ${pStart.y}", pStart.y in 40f..410f)
        assertTrue("End X must be within map width: ${pEnd.x}", pEnd.x in 50f..750f)
        assertTrue("End Y must be within map height: ${pEnd.y}", pEnd.y in 40f..410f)

        // Verify insufficient telemetry yields null fuel estimate
        val tinyStats = JourneyAnalyticsAndExport.recomputeJourneyStats(
            startTimeMs = 1_000L,
            endTimeMs = 5_000L,
            points = emptyList(),
            fallbackMpg = null
        )
        assertNull(tinyStats.estimatedFuelUsedGallons)
    }

    @Test
    fun tripResumesAfterSignalLossWithoutDrawingAStraightShortcut() = runBlocking {
        val start = 1_790_000_000_000L
        var now = start
        val recorder = JourneyRecordingController(context, repo, testScope, {}, {}, { now })
        val id = requireNotNull(recorder.startRecording())
        suspend fun fix(offset: Long, lat: Double, accuracy: Float = 5f) {
            now = start + offset
            recorder.recordLocationSample(lat, -85.08, 72.0, accuracy, timestampMs = now)
        }
        fix(-1000, 33.0)
        fix(1000, 33.58)
        fix(1000, 33.58)
        fix(2000, 33.58018, 120f)
        fix(2000, 33.58018)
        fix(1100, 33.4)
        fix(62000, 33.59)
        fix(63000, 33.59018)
        val saved = requireNotNull(recorder.stopRecording())
        val points = JourneyRepository(context, db.journeyDao()).getPointsForJourney(id)
        assertEquals(4, points.size)
        assertEquals(4, saved.routePointsCount)
        assertTrue(saved.distanceMiles in 0.023..0.027)
        val route = points.map {
            RouteMapPoint(it.latitude!!, it.longitude!!, 0.0, 0.0, null, it.timestampMs)
        }
        assertTrue(JourneyMapMath.connects(route[0], route[1]))
        assertFalse(JourneyMapMath.connects(route[1], route[2]))
        assertTrue(JourneyMapMath.connects(route[2], route[3]))
    }
}
