package com.kitt.hud.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.ObdTelemetrySlot
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.TurquoiseDisplayMode
import com.kitt.hud.data.model.VoiceVerbosity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cockpitDataStore: DataStore<Preferences> by preferencesDataStore(name = "kitt_hud_v6_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SPEED_UNIT = stringPreferencesKey("speed_unit")
        val GAUGE_MODE = stringPreferencesKey("gauge_mode")
        val MAX_RPM = intPreferencesKey("max_rpm")
        val REDLINE_RPM = intPreferencesKey("redline_rpm")
        val TURQUOISE_MODE = stringPreferencesKey("turquoise_mode")
        val TELEMETRY_SLOTS = stringPreferencesKey("telemetry_slots")
        val VOICE_MUTED = booleanPreferencesKey("voice_muted")
        val VOICE_VOLUME = floatPreferencesKey("voice_volume")
        val VOICE_VERBOSITY = stringPreferencesKey("voice_verbosity")
        val VOICE_COOLDOWN = intPreferencesKey("voice_cooldown")
        val CROP_LEFT = floatPreferencesKey("crop_left")
        val CROP_RIGHT = floatPreferencesKey("crop_right")
        val CROP_TOP = floatPreferencesKey("crop_top")
        val CROP_BOTTOM = floatPreferencesKey("crop_bottom")
        val CAMERA_ZOOM = floatPreferencesKey("camera_zoom")
        val COOLANT_WARN_C = floatPreferencesKey("coolant_warn_c")
        val LOW_VOLT_WARN = floatPreferencesKey("low_volt_warn")
        val HIGH_VOLT_WARN = floatPreferencesKey("high_volt_warn")
        val LOW_FUEL_WARN = floatPreferencesKey("low_fuel_warn")
        val TANK_CAPACITY = doublePreferencesKey("tank_capacity")
        val BASELINE_MPG = doublePreferencesKey("baseline_mpg")
        val STATION_NAME = stringPreferencesKey("station_name")
        val STATION_ADDRESS = stringPreferencesKey("station_address")
        val FUEL_GRADE = stringPreferencesKey("fuel_grade")
        val DASHCAM_AUDIO = booleanPreferencesKey("dashcam_audio")
        val DASHCAM_QUALITY = stringPreferencesKey("dashcam_quality")
        val DASHCAM_SEGMENT_MIN = intPreferencesKey("dashcam_segment_min")
        val DASHCAM_WITH_TRIP = booleanPreferencesKey("dashcam_with_trip")
        val AR_ENGINE = stringPreferencesKey("ar_engine")
        val GAS_PRICE_ALERT = doublePreferencesKey("gas_price_alert")
        val SPEED_CALIBRATION = doublePreferencesKey("speed_calibration_factor")
        val LAST_OBD_ADDRESS = stringPreferencesKey("last_obd_address")
        val LAST_OBD_NAME = stringPreferencesKey("last_obd_name")
        val AUTO_TRIP_DETECTION = booleanPreferencesKey("auto_trip_detection")
        val PREFERRED_NAV_PROVIDER = stringPreferencesKey("preferred_nav_provider")
        val NAV_SDK_ENABLED = booleanPreferencesKey("nav_sdk_enabled")
        val NAV_SDK_MONTHLY_COUNT = intPreferencesKey("nav_sdk_monthly_count")
        val NAV_SDK_QUOTA_YEAR_MONTH = stringPreferencesKey("nav_sdk_quota_year_month")
    }

    private fun parseSlots(raw: String?): List<ObdTelemetrySlot> {
        if (raw.isNullOrBlank()) return ObdTelemetrySlot.DEFAULT_SIX
        val parsed = raw.split(",").mapNotNull { token ->
            runCatching { ObdTelemetrySlot.valueOf(token.trim()) }.getOrNull()
        }
        return if (parsed.size == 6) parsed else ObdTelemetrySlot.DEFAULT_SIX
    }

    private fun readSettings(prefs: Preferences): CockpitSettings {
        val defaults = CockpitSettings()
        return CockpitSettings(
            speedUnit = prefs[Keys.SPEED_UNIT]?.let { runCatching { SpeedUnit.valueOf(it) }.getOrNull() } ?: defaults.speedUnit,
            gaugeMode = prefs[Keys.GAUGE_MODE]?.let { runCatching { GaugeMode.valueOf(it) }.getOrNull() } ?: defaults.gaugeMode,
            maxRpm = prefs[Keys.MAX_RPM] ?: defaults.maxRpm,
            redlineRpm = prefs[Keys.REDLINE_RPM] ?: defaults.redlineRpm,
            turquoiseDisplayMode = prefs[Keys.TURQUOISE_MODE]?.let { runCatching { TurquoiseDisplayMode.valueOf(it) }.getOrNull() }
                ?: defaults.turquoiseDisplayMode,
            telemetrySlots = parseSlots(prefs[Keys.TELEMETRY_SLOTS]),
            voiceMuted = prefs[Keys.VOICE_MUTED] ?: defaults.voiceMuted,
            voiceVolume = prefs[Keys.VOICE_VOLUME] ?: defaults.voiceVolume,
            voiceVerbosity = prefs[Keys.VOICE_VERBOSITY]?.let { runCatching { VoiceVerbosity.valueOf(it) }.getOrNull() } ?: defaults.voiceVerbosity,
            announcementCooldownSec = prefs[Keys.VOICE_COOLDOWN] ?: defaults.announcementCooldownSec,
            cropLeft = prefs[Keys.CROP_LEFT] ?: defaults.cropLeft,
            cropRight = prefs[Keys.CROP_RIGHT] ?: defaults.cropRight,
            cropTop = prefs[Keys.CROP_TOP] ?: defaults.cropTop,
            cropBottom = prefs[Keys.CROP_BOTTOM] ?: defaults.cropBottom,
            cameraZoom = prefs[Keys.CAMERA_ZOOM] ?: defaults.cameraZoom,
            coolantWarningC = prefs[Keys.COOLANT_WARN_C] ?: defaults.coolantWarningC,
            lowVoltageWarning = prefs[Keys.LOW_VOLT_WARN] ?: defaults.lowVoltageWarning,
            highVoltageWarning = prefs[Keys.HIGH_VOLT_WARN] ?: defaults.highVoltageWarning,
            lowFuelWarningPct = prefs[Keys.LOW_FUEL_WARN] ?: defaults.lowFuelWarningPct,
            fuelTankCapacityGallons = prefs[Keys.TANK_CAPACITY] ?: defaults.fuelTankCapacityGallons,
            baselineMpg = prefs[Keys.BASELINE_MPG] ?: defaults.baselineMpg,
            defaultStationName = prefs[Keys.STATION_NAME] ?: defaults.defaultStationName,
            defaultStationAddress = prefs[Keys.STATION_ADDRESS] ?: defaults.defaultStationAddress,
            defaultFuelGrade = prefs[Keys.FUEL_GRADE] ?: defaults.defaultFuelGrade,
            dashcamAudioEnabled = prefs[Keys.DASHCAM_AUDIO] ?: defaults.dashcamAudioEnabled,
            dashcamQuality = prefs[Keys.DASHCAM_QUALITY] ?: defaults.dashcamQuality,
            dashcamSegmentMinutes = prefs[Keys.DASHCAM_SEGMENT_MIN] ?: defaults.dashcamSegmentMinutes,
            dashcamWithTrip = prefs[Keys.DASHCAM_WITH_TRIP] ?: defaults.dashcamWithTrip,
            arEngine = prefs[Keys.AR_ENGINE] ?: defaults.arEngine,
            gasPriceAlertPerGal = prefs[Keys.GAS_PRICE_ALERT] ?: defaults.gasPriceAlertPerGal,
            speedCalibrationFactor = (prefs[Keys.SPEED_CALIBRATION] ?: defaults.speedCalibrationFactor).coerceIn(0.90, 1.10),
            lastObdAddress = prefs[Keys.LAST_OBD_ADDRESS] ?: defaults.lastObdAddress,
            lastObdName = prefs[Keys.LAST_OBD_NAME] ?: defaults.lastObdName,
            autoTripDetectionEnabled = prefs[Keys.AUTO_TRIP_DETECTION] ?: defaults.autoTripDetectionEnabled,
            preferredNavProvider = prefs[Keys.PREFERRED_NAV_PROVIDER]?.let {
                runCatching { NavProvider.valueOf(it) }.getOrNull()
            } ?: defaults.preferredNavProvider,
            navSdkEnabled = prefs[Keys.NAV_SDK_ENABLED] ?: defaults.navSdkEnabled,
            navSdkMonthlyCount = (prefs[Keys.NAV_SDK_MONTHLY_COUNT] ?: defaults.navSdkMonthlyCount).coerceAtLeast(0),
            navSdkQuotaYearMonth = prefs[Keys.NAV_SDK_QUOTA_YEAR_MONTH] ?: defaults.navSdkQuotaYearMonth
        )
    }

    val settingsFlow: Flow<CockpitSettings> = context.cockpitDataStore.data.map(::readSettings)

    suspend fun updateSettings(transform: (CockpitSettings) -> CockpitSettings) {
        context.cockpitDataStore.edit { prefs ->
            val current = readSettings(prefs)
            val updated = transform(current)
            val slots = if (updated.telemetrySlots.size == 6) updated.telemetrySlots else ObdTelemetrySlot.DEFAULT_SIX
            prefs[Keys.SPEED_UNIT] = updated.speedUnit.name
            prefs[Keys.GAUGE_MODE] = updated.gaugeMode.name
            prefs[Keys.MAX_RPM] = updated.maxRpm.coerceIn(4000, 10000)
            prefs[Keys.REDLINE_RPM] = updated.redlineRpm.coerceIn(3000, updated.maxRpm)
            prefs[Keys.TURQUOISE_MODE] = updated.turquoiseDisplayMode.name
            prefs[Keys.TELEMETRY_SLOTS] = slots.joinToString(",") { it.name }
            prefs[Keys.VOICE_MUTED] = updated.voiceMuted
            prefs[Keys.VOICE_VOLUME] = updated.voiceVolume.coerceIn(0f, 1f)
            prefs[Keys.VOICE_VERBOSITY] = updated.voiceVerbosity.name
            prefs[Keys.VOICE_COOLDOWN] = updated.announcementCooldownSec.coerceIn(5, 300)
            prefs[Keys.CROP_LEFT] = updated.cropLeft.coerceIn(0f, 0.4f)
            prefs[Keys.CROP_RIGHT] = updated.cropRight.coerceIn(0f, 0.4f)
            prefs[Keys.CROP_TOP] = updated.cropTop.coerceIn(0f, 0.4f)
            prefs[Keys.CROP_BOTTOM] = updated.cropBottom.coerceIn(0f, 0.4f)
            prefs[Keys.CAMERA_ZOOM] = updated.cameraZoom.coerceIn(1f, 5f)
            prefs[Keys.COOLANT_WARN_C] = updated.coolantWarningC.coerceIn(85f, 125f)
            prefs[Keys.LOW_VOLT_WARN] = updated.lowVoltageWarning.coerceIn(10.5f, 13.0f)
            prefs[Keys.HIGH_VOLT_WARN] = updated.highVoltageWarning.coerceIn(14.2f, 16.0f)
            prefs[Keys.LOW_FUEL_WARN] = updated.lowFuelWarningPct.coerceIn(5f, 35f)
            prefs[Keys.TANK_CAPACITY] = updated.fuelTankCapacityGallons.coerceIn(5.0, 50.0)
            prefs[Keys.BASELINE_MPG] = updated.baselineMpg.coerceIn(5.0, 100.0)
            prefs[Keys.STATION_NAME] = updated.defaultStationName
            prefs[Keys.STATION_ADDRESS] = updated.defaultStationAddress
            prefs[Keys.FUEL_GRADE] = updated.defaultFuelGrade
            prefs[Keys.DASHCAM_AUDIO] = updated.dashcamAudioEnabled
            prefs[Keys.DASHCAM_QUALITY] = updated.dashcamQuality
            prefs[Keys.DASHCAM_SEGMENT_MIN] = updated.dashcamSegmentMinutes.coerceIn(1, 30)
            prefs[Keys.DASHCAM_WITH_TRIP] = updated.dashcamWithTrip
            prefs[Keys.AR_ENGINE] = updated.arEngine
            prefs[Keys.GAS_PRICE_ALERT] = updated.gasPriceAlertPerGal.coerceAtLeast(0.0)
            prefs[Keys.SPEED_CALIBRATION] = updated.speedCalibrationFactor.coerceIn(0.90, 1.10)
            prefs[Keys.LAST_OBD_ADDRESS] = updated.lastObdAddress
            prefs[Keys.LAST_OBD_NAME] = updated.lastObdName
            prefs[Keys.AUTO_TRIP_DETECTION] = updated.autoTripDetectionEnabled
            prefs[Keys.PREFERRED_NAV_PROVIDER] = updated.preferredNavProvider.name
            prefs[Keys.NAV_SDK_ENABLED] = updated.navSdkEnabled
            prefs[Keys.NAV_SDK_MONTHLY_COUNT] = updated.navSdkMonthlyCount.coerceAtLeast(0)
            prefs[Keys.NAV_SDK_QUOTA_YEAR_MONTH] = updated.navSdkQuotaYearMonth
        }
    }
}
