package com.kitt.hud

import android.app.Application
import com.kitt.hud.data.local.KittDatabase
import com.kitt.hud.data.local.SettingsRepository
import com.kitt.hud.engine.economy.FuelEconomyRepository
import com.kitt.hud.engine.memory.JourneyRecordingController
import com.kitt.hud.engine.memory.JourneyRepository
import com.kitt.hud.engine.nav.NavigationStateEngine
import com.kitt.hud.engine.obd.ObdLinkEngine
import com.kitt.hud.engine.sensors.GpsAndCompassEngine
import com.kitt.hud.engine.sensors.SystemWatchEngine
import com.kitt.hud.engine.vision.LaneDetectionEngine
import com.kitt.hud.engine.voice.KittVoiceEngine

class KittCockpitApplication : Application() {

    lateinit var database: KittDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var obdLinkEngine: ObdLinkEngine
        private set
    lateinit var gpsAndCompassEngine: GpsAndCompassEngine
        private set
    lateinit var systemWatchEngine: SystemWatchEngine
        private set
    lateinit var voiceEngine: KittVoiceEngine
        private set
    lateinit var laneDetectionEngine: LaneDetectionEngine
        private set
    lateinit var navigationEngine: NavigationStateEngine
        private set
    lateinit var journeyRepository: JourneyRepository
        private set
    lateinit var journeyRecordingController: JourneyRecordingController
        private set
    lateinit var fuelEconomyRepository: FuelEconomyRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = KittDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        obdLinkEngine = ObdLinkEngine(this)
        gpsAndCompassEngine = GpsAndCompassEngine(this)
        systemWatchEngine = SystemWatchEngine(this)
        voiceEngine = KittVoiceEngine(this)
        laneDetectionEngine = LaneDetectionEngine()
        navigationEngine = NavigationStateEngine()
        journeyRepository = JourneyRepository(this, database.journeyDao())
        journeyRecordingController = JourneyRecordingController(this, journeyRepository)
        gpsAndCompassEngine.onRawLocationListener = { location ->
            journeyRecordingController.onLocationUpdate(location)
        }
        fuelEconomyRepository = FuelEconomyRepository(database.fuelDao())
    }
}
