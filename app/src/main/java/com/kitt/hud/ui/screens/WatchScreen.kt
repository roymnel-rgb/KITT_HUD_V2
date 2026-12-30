package com.kitt.hud.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.model.AdvisorySeverity
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale

@Composable
fun WatchScreen(
    watchState: SystemWatchState,
    telemetry: VehicleTelemetry,
    obdDiagnostics: ObdDiagnostics,
    gpsState: GpsState,
    settings: CockpitSettings,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(16.dp)
            .testTag("watch_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "K.I.T.T. WATCH — VEHICLE & SYSTEM HEALTH",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.labelAmber
                )
                Text(
                    text = "ADVISORY THRESHOLDS ARE DISTINCT FROM VERIFIED ECU DIAGNOSTIC FAULTS",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }
            Text(
                text = if (watchState.advisories.isEmpty()) "ALL SYSTEMS NOMINAL"
                else "${watchState.advisories.size} ACTIVE NOTICES",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = if (watchState.advisories.isEmpty()) colors.ledGreen else colors.labelAmber
            )
        }

        // Top Subsystem Health Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HealthCard(
                title = "OBD-II LINK",
                status = obdDiagnostics.connectionState.label,
                detail = if (obdDiagnostics.connectionState == ObdConnectionState.CONNECTED) {
                    "${obdDiagnostics.avgLatencyMs}ms • ${obdDiagnostics.reliabilityPct}% OK"
                } else "STANDBY",
                healthy = obdDiagnostics.connectionState == ObdConnectionState.CONNECTED,
                modifier = Modifier.weight(1f)
            )
            HealthCard(
                title = "GPS SENSOR",
                status = if (gpsState.hasFix) "LOCKED" else if (gpsState.permissionGranted) "SEARCHING" else "NO PERM",
                detail = gpsState.accuracyMeters?.let { String.format(Locale.US, "±%.0fm", it) } ?: "---",
                healthy = gpsState.hasFix,
                modifier = Modifier.weight(1f)
            )
            HealthCard(
                title = "CAMERA",
                status = if (watchState.cameraHealthy) "READY" else "STANDBY",
                detail = "CAMERAX LOCAL",
                healthy = watchState.cameraHealthy,
                modifier = Modifier.weight(1f)
            )
            HealthCard(
                title = "STORAGE",
                status = watchState.freeStorageGb?.let { String.format(Locale.US, "%.1f GB", it) } ?: "---",
                detail = watchState.totalStorageGb?.let { String.format(Locale.US, "OF %.0f GB", it) } ?: "---",
                healthy = (watchState.freeStorageGb ?: 0.0) >= 1.0,
                modifier = Modifier.weight(1f)
            )
            HealthCard(
                title = "THERMAL / BATT",
                status = watchState.thermalStatusLabel,
                detail = "${watchState.batteryPct?.let { "$it%" } ?: "---"} • ${watchState.batteryTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "---"}",
                healthy = !watchState.thermalSevere,
                modifier = Modifier.weight(1f)
            )
        }

        // Two-pane body: Active Advisories vs Live Vehicle Telemetry Snapshot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left: Advisories
            Column(
                modifier = Modifier
                    .weight(1.25f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = "ACTIVE ADVISORIES & DIAGNOSTICS",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.labelAmber
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (watchState.advisories.isEmpty()) {
                    Text(
                        text = "No advisories or warnings detected across connected vehicle or handset subsystems.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ledGreen
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(watchState.advisories, key = { it.id }) { adv ->
                            val badgeColor = when (adv.severity) {
                                AdvisorySeverity.VERIFIED_FAULT -> colors.ledRed
                                AdvisorySeverity.WARNING -> colors.ledRed
                                AdvisorySeverity.ADVISORY -> colors.labelAmber
                                AdvisorySeverity.INFO -> colors.cyanAccent
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.background, RoundedCornerShape(8.dp))
                                    .border(1.dp, badgeColor.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = adv.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "${adv.subsystem} • ${adv.severity.name}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = badgeColor
                                    )
                                }
                                Text(
                                    text = adv.detail,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }
                }
            }

            // Right: Live Vehicle Telemetry & Advisory Thresholds
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "TELEMETRY SNAPSHOT & THRESHOLDS",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.labelAmber
                )
                TelemetryRow(
                    "COOLANT TEMP",
                    telemetry.coolantTempC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "---",
                    "WARN >= ${settings.coolantWarningC.toInt()}°C"
                )
                TelemetryRow(
                    telemetry.voltageSource.label,
                    telemetry.voltageValue?.let { String.format(Locale.US, "%.2f V", it) } ?: "---",
                    "${String.format(Locale.US, "%.1f", settings.lowVoltageWarning)}–${String.format(Locale.US, "%.1f", settings.highVoltageWarning)}V"
                )
                TelemetryRow(
                    "FUEL LEVEL",
                    telemetry.fuelLevelPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "---",
                    "LOW <= ${settings.lowFuelWarningPct.toInt()}%"
                )
                TelemetryRow(
                    "ENGINE LOAD",
                    telemetry.engineLoadPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---",
                    "PID 0104"
                )
                TelemetryRow(
                    "THROTTLE",
                    telemetry.throttlePct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---",
                    "PID 0111"
                )
                TelemetryRow(
                    "INTAKE AIR",
                    telemetry.intakeAirTempC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "---",
                    "PID 010F"
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HamburgerMenuButton(onClick = onOpenMenu)
            Text(
                text = "READ-ONLY TELEMETRY MONITORING • NO ECU FAULT CLEARING OR WRITE COMMANDS",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
        }
    }
}

@Composable
private fun HealthCard(
    title: String,
    status: String,
    detail: String,
    healthy: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(8.dp))
            .border(1.dp, if (healthy) colors.ledGreen.copy(alpha = 0.65f) else colors.panelBorder, RoundedCornerShape(8.dp))
            .padding(8.dp)
    ) {
        Text(text = title, style = MaterialTheme.typography.labelSmall, color = colors.labelAmber, maxLines = 1)
        Text(
            text = status,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = if (healthy) colors.ledGreen else colors.textPrimary,
            maxLines = 1
        )
        Text(text = detail, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 1)
    }
}

@Composable
private fun TelemetryRow(label: String, value: String, note: String) {
    val colors = LocalKittColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background, RoundedCornerShape(6.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.labelAmber)
        Text(text = value, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = colors.textPrimary)
        Text(text = note, style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
    }
}
