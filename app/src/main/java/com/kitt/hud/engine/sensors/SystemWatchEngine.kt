package com.kitt.hud.engine.sensors

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import com.kitt.hud.data.model.AdvisorySeverity
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SystemAdvisory
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VehicleTelemetry
import java.util.Locale

/**
 * K.I.T.T. WATCH — Vehicle and Application Health Monitoring.
 * Explicitly separates configurable advisory conditions from verified vehicle faults.
 */
class SystemWatchEngine(private val context: Context) {

    fun evaluate(
        telemetry: VehicleTelemetry,
        obd: ObdDiagnostics,
        gps: GpsState,
        settings: CockpitSettings,
        cameraHealthy: Boolean
    ): SystemWatchState {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100 / scale) else null
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val batteryTempC = if (tempTenths != Int.MIN_VALUE) tempTenths / 10f else null
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val (thermalLabel, thermalSevere) = readThermalStatus()
        val (freeGb, totalGb) = readStorageGb()

        val advisories = mutableListOf<SystemAdvisory>()

        // Vehicle telemetry advisories (clearly marked ADVISORY, not verified DTC faults)
        telemetry.coolantTempC?.let { tempC ->
            if (tempC >= settings.coolantWarningC) {
                advisories.add(
                    SystemAdvisory(
                        id = "coolant_high",
                        title = "Coolant Temperature Advisory",
                        detail = String.format(
                            Locale.US,
                            "Coolant at %.0f°C (threshold %.0f°C). Monitor engine load.",
                            tempC,
                            settings.coolantWarningC
                        ),
                        severity = AdvisorySeverity.WARNING,
                        subsystem = "ENGINE"
                    )
                )
            }
        }

        telemetry.voltageValue?.let { v ->
            if (v <= settings.lowVoltageWarning) {
                advisories.add(
                    SystemAdvisory(
                        id = "voltage_low",
                        title = "${telemetry.voltageSource.label} Low Advisory",
                        detail = String.format(Locale.US, "Measured %.2fV (below %.1fV advisory).", v, settings.lowVoltageWarning),
                        severity = AdvisorySeverity.ADVISORY,
                        subsystem = "ELECTRICAL"
                    )
                )
            } else if (v >= settings.highVoltageWarning) {
                advisories.add(
                    SystemAdvisory(
                        id = "voltage_high",
                        title = "${telemetry.voltageSource.label} High Advisory",
                        detail = String.format(Locale.US, "Measured %.2fV (above %.1fV advisory).", v, settings.highVoltageWarning),
                        severity = AdvisorySeverity.WARNING,
                        subsystem = "ELECTRICAL"
                    )
                )
            }
        }

        telemetry.fuelLevelPct?.let { fuel ->
            if (fuel <= settings.lowFuelWarningPct) {
                val estGal = (fuel / 100.0) * settings.fuelTankCapacityGallons
                advisories.add(
                    SystemAdvisory(
                        id = "fuel_low",
                        title = "Low Fuel Advisory",
                        detail = String.format(Locale.US, "%.0f%% remaining (~%.1f US gal).", fuel, estGal),
                        severity = AdvisorySeverity.WARNING,
                        subsystem = "FUEL"
                    )
                )
            }
        }

        // Application & hardware health advisories
        if (obd.connectionState != ObdConnectionState.CONNECTED) {
            advisories.add(
                SystemAdvisory(
                    id = "obd_link",
                    title = "OBD-II Link ${obd.connectionState.label}",
                    detail = obd.lastError ?: "Connect Veepeak OBDCheck VP11 in K.I.T.T. LINK for ECU telemetry.",
                    severity = AdvisorySeverity.INFO,
                    subsystem = "OBD LINK"
                )
            )
        }

        if (!gps.permissionGranted || !gps.providerEnabled) {
            advisories.add(
                SystemAdvisory(
                    id = "gps_status",
                    title = "GPS Fallback Unavailable",
                    detail = if (!gps.permissionGranted) "Location permission not granted." else "Device GPS provider disabled.",
                    severity = AdvisorySeverity.ADVISORY,
                    subsystem = "GPS"
                )
            )
        }

        if (thermalSevere || (batteryTempC != null && batteryTempC >= 43f)) {
            advisories.add(
                SystemAdvisory(
                    id = "thermal_guard",
                    title = "Device Thermal Protection",
                    detail = "Thermal status $thermalLabel${batteryTempC?.let { " (${String.format(Locale.US, "%.1f°C", it)})" } ?: ""}. Video recording will pause to protect handset.",
                    severity = AdvisorySeverity.WARNING,
                    subsystem = "THERMAL"
                )
            )
        }

        if (freeGb != null && freeGb < 1.0) {
            advisories.add(
                SystemAdvisory(
                    id = "storage_low",
                    title = "Low Storage Capacity",
                    detail = String.format(Locale.US, "Only %.2f GB free. K.I.T.T. MEMORY recording restricted.", freeGb),
                    severity = AdvisorySeverity.WARNING,
                    subsystem = "STORAGE"
                )
            )
        }

        if (!cameraHealthy) {
            advisories.add(
                SystemAdvisory(
                    id = "camera_health",
                    title = "Camera Pipeline Standby",
                    detail = "Grant Camera permission or inspect CameraX binding in VISION AR.",
                    severity = AdvisorySeverity.ADVISORY,
                    subsystem = "VISION"
                )
            )
        }

        return SystemWatchState(
            batteryPct = batteryPct,
            batteryTempC = batteryTempC,
            isCharging = isCharging,
            thermalStatusLabel = thermalLabel,
            thermalSevere = thermalSevere,
            freeStorageGb = freeGb,
            totalStorageGb = totalGb,
            cameraHealthy = cameraHealthy,
            advisories = advisories
        )
    }

    private fun readThermalStatus(): Pair<String, Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "NOMINAL" to false
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "NOMINAL" to false
        return when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "NOMINAL" to false
            PowerManager.THERMAL_STATUS_LIGHT -> "WARM" to false
            PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE" to false
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE" to true
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "CRITICAL" to true
            else -> "NOMINAL" to false
        }
    }

    private fun readStorageGb(): Pair<Double?, Double?> {
        return runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val stat = StatFs(dir.absolutePath)
            val free = stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            val total = stat.totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            free to total
        }.getOrDefault(null to null)
    }
}
