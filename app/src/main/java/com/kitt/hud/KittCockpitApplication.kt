package com.kitt.hud

import android.app.Application
import com.kitt.hud.data.local.KittDatabase
import com.kitt.hud.data.local.SettingsRepository
import com.kitt.hud.engine.economy.FuelEconomyRepository
import com.kitt.hud.engine.memory.JourneyRecordingController
import com.kitt.hud.engine.memory.JourneyRepository
import com.kitt.hud.engine.nav.NavigationStateEngine
import com.kitt.hud.engine.obd.ObdLinkEngine
import com.kitt.hud.engine.route.ValhallaEngine
import com.kitt.hud.engine.search.KeyValueStore
import com.kitt.hud.engine.search.PlaceHistory
import com.kitt.hud.engine.search.PlaceSearchRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    lateinit var valhallaEngine: ValhallaEngine
        private set
    lateinit var placeSearch: PlaceSearchRepository
        private set
    lateinit var placeHistory: PlaceHistory
        private set
    lateinit var googleNavigation: com.kitt.hud.engine.gnav.GoogleNavigationController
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

        valhallaEngine = ValhallaEngine(this)
        val googlePrefs = getSharedPreferences("google_search", MODE_PRIVATE)
        placeSearch = PlaceSearchRepository(
            google = com.kitt.hud.engine.search.GoogleGeocoder(
                store = object : KeyValueStore {
                    override fun get(key: String): String? = googlePrefs.getString(key, null)
                    override fun put(key: String, value: String) { googlePrefs.edit().putString(key, value).apply() }
                },
                packageName = packageName,
                certSha1 = { com.kitt.hud.engine.ar.SigningCheck.installedSha1(this) }
            )
        )
        val prefs = getSharedPreferences("nav_places", MODE_PRIVATE)
        placeHistory = PlaceHistory(object : KeyValueStore {
            override fun get(key: String): String? = prefs.getString(key, null)
            override fun put(key: String, value: String) { prefs.edit().putString(key, value).apply() }
        })
        val gstore = object : KeyValueStore {
            override fun get(key: String): String? = googlePrefs.getString(key, null)
            override fun put(key: String, value: String) { googlePrefs.edit().putString(key, value).apply() }
        }
        googleNavigation = com.kitt.hud.engine.gnav.GoogleNavigationController(
            app = this,
            store = gstore,
            guard = com.kitt.hud.engine.search.GoogleUsageGuard(gstore, prefix = "gnav"),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        )
    }
}
