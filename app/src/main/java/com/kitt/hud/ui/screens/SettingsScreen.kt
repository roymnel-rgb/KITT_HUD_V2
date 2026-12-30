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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.ObdTelemetrySlot
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.TurquoiseDisplayMode
import com.kitt.hud.data.model.VoiceVerbosity
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: CockpitSettings,
    isVehicleMoving: Boolean,
    onUpdateSettings: ((CockpitSettings) -> CockpitSettings) -> Unit,
    onUpdateTelemetrySlot: (Int, ObdTelemetrySlot) -> Unit,
    onResetTelemetrySlots: () -> Unit,
    onTestVoice: () -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(12.dp)
            .testTag("settings_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "COCKPIT CONFIGURATION",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.labelAmber
                )
                Text(
                    text = "2020 FORD EXPLORER XLT • STATIONARY CONFIGURATION",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }
            if (isVehicleMoving) {
                Text(
                    text = "VEHICLE IN MOTION — ADJUST WHEN STATIONARY",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.ledRed
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Left Column: Instrumentation & Tachometer
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("INSTRUMENT CLUSTER", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onUpdateSettings { it.copy(speedUnit = SpeedUnit.MPH) } },
                        enabled = !isVehicleMoving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "MPH",
                            color = if (settings.speedUnit == SpeedUnit.MPH) colors.ledGreen else colors.textMuted,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = { onUpdateSettings { it.copy(speedUnit = SpeedUnit.KMH) } },
                        enabled = !isVehicleMoving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "KM/H",
                            color = if (settings.speedUnit == SpeedUnit.KMH) colors.ledGreen else colors.textMuted,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onUpdateSettings { it.copy(gaugeMode = GaugeMode.DIGITAL) } },
                        enabled = !isVehicleMoving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "DIGITAL",
                            color = if (settings.gaugeMode == GaugeMode.DIGITAL) colors.ledGreen else colors.textMuted,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = { onUpdateSettings { it.copy(gaugeMode = GaugeMode.ANALOGUE) } },
                        enabled = !isVehicleMoving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "ANALOGUE",
                            color = if (settings.gaugeMode == GaugeMode.ANALOGUE) colors.ledGreen else colors.textMuted,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                SettingSlider(
                    label = "MAX TACHOMETER RPM",
                    valueText = "${settings.maxRpm} RPM",
                    value = settings.maxRpm.toFloat(),
                    range = 5000f..9000f,
                    enabled = !isVehicleMoving
                ) { v ->
                    val stepped = (v / 500f).roundToInt() * 500
                    onUpdateSettings {
                        it.copy(maxRpm = stepped, redlineRpm = it.redlineRpm.coerceAtMost(stepped))
                    }
                }

                SettingSlider(
                    label = "REDLINE RPM",
                    valueText = "${settings.redlineRpm} RPM",
                    value = settings.redlineRpm.toFloat(),
                    range = 4000f..settings.maxRpm.toFloat(),
                    enabled = !isVehicleMoving
                ) { v ->
                    val stepped = (v / 250f).roundToInt() * 250
                    onUpdateSettings { it.copy(redlineRpm = stepped) }
                }

                Text(
                    text = "LOWER-LEFT TURQUOISE DISPLAY",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.turquoiseOn
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TurquoiseDisplayMode.entries.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEach { mode ->
                                OutlinedButton(
                                    onClick = { onUpdateSettings { it.copy(turquoiseDisplayMode = mode) } },
                                    enabled = !isVehicleMoving,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_turquoise_${mode.name.lowercase(Locale.US)}")
                                ) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (settings.turquoiseDisplayMode == mode) colors.turquoiseOn else colors.textMuted,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "SIX OBD-II TELEMETRY SLOTS (TAP TO CYCLE)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.labelAmber
                )
                val activeSlots = if (settings.telemetrySlots.size == 6) settings.telemetrySlots else ObdTelemetrySlot.DEFAULT_SIX
                val allSlots = ObdTelemetrySlot.entries
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (row in 0 until 3) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (col in 0 until 2) {
                                val slotIdx = row * 2 + col
                                val currentSlot = activeSlots[slotIdx]
                                val nextSlot = allSlots[(currentSlot.ordinal + 1) % allSlots.size]
                                OutlinedButton(
                                    onClick = { onUpdateTelemetrySlot(slotIdx, nextSlot) },
                                    enabled = !isVehicleMoving,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_obd_slot_$slotIdx")
                                ) {
                                    Text(
                                        text = "${slotIdx + 1}: ${currentSlot.shortLabel} (${currentSlot.pidCode})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onResetTelemetrySlots,
                    enabled = !isVehicleMoving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_reset_slots")
                ) {
                    Text("RESET 6-SLOT DEFAULTS", color = colors.labelAmber)
                }
            }

            // Right Column: K.I.T.T. Voice & Watch Advisory Thresholds
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("K.I.T.T. VOICE & WATCH ADVISORIES", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("MUTE VOICE ANNOUNCEMENTS", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                    Switch(
                        checked = settings.voiceMuted,
                        onCheckedChange = { muted -> onUpdateSettings { it.copy(voiceMuted = muted) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = colors.ledRed, checkedTrackColor = colors.ledRedDim)
                    )
                }

                SettingSlider(
                    label = "VOICE VOLUME",
                    valueText = "${(settings.voiceVolume * 100).roundToInt()}%",
                    value = settings.voiceVolume,
                    range = 0f..1f,
                    enabled = true
                ) { v -> onUpdateSettings { it.copy(voiceVolume = v) } }

                SettingSlider(
                    label = "ANNOUNCEMENT COOLDOWN",
                    valueText = "${settings.announcementCooldownSec}s",
                    value = settings.announcementCooldownSec.toFloat(),
                    range = 10f..180f,
                    enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(announcementCooldownSec = v.roundToInt()) } }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VoiceVerbosity.entries.forEach { mode ->
                        OutlinedButton(
                            onClick = { onUpdateSettings { it.copy(voiceVerbosity = mode) } },
                            enabled = !isVehicleMoving,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (settings.voiceVerbosity == mode) colors.ledGreen else colors.textMuted
                            )
                        }
                    }
                }

                Button(
                    onClick = onTestVoice,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("TEST K.I.T.T. VOICE", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(4.dp))

                SettingSlider(
                    label = "COOLANT ADVISORY",
                    valueText = "${settings.coolantWarningC.toInt()}°C",
                    value = settings.coolantWarningC,
                    range = 90f..120f,
                    enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(coolantWarningC = v) } }

                SettingSlider(
                    label = "LOW VOLTAGE ADVISORY",
                    valueText = String.format(Locale.US, "%.1f V", settings.lowVoltageWarning),
                    value = settings.lowVoltageWarning,
                    range = 11.0f..12.8f,
                    enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(lowVoltageWarning = v) } }

                SettingSlider(
                    label = "LOW FUEL WARNING",
                    valueText = "${settings.lowFuelWarningPct.toInt()}%",
                    value = settings.lowFuelWarningPct,
                    range = 8f..30f,
                    enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(lowFuelWarningPct = v) } }
            }

            // Third column: Navigation, dashcam, camera calibration, fuel price alert
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("settings_nav_dashcam_panel"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("NAVIGATION & AR", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)
                ToggleRow("ARCORE GEOSPATIAL AR (OFF = SENSOR AR)", settings.arEngine != "SENSOR") { on ->
                    onUpdateSettings { it.copy(arEngine = if (on) "ARCORE" else "SENSOR") }
                }

                Text("DASHCAM", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)
                ToggleRow("RECORD AUDIO", settings.dashcamAudioEnabled) { on ->
                    onUpdateSettings { it.copy(dashcamAudioEnabled = on) }
                }
                ToggleRow("START WITH TRIP RECORDING", settings.dashcamWithTrip) { on ->
                    onUpdateSettings { it.copy(dashcamWithTrip = on) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("SD", "HD", "FHD").forEach { q ->
                        OutlinedButton(
                            onClick = { onUpdateSettings { it.copy(dashcamQuality = q) } },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(q, style = MaterialTheme.typography.labelSmall,
                                color = if (settings.dashcamQuality == q) colors.ledGreen else colors.textMuted)
                        }
                    }
                }
                SettingSlider(
                    label = "CLIP LENGTH",
                    valueText = "${settings.dashcamSegmentMinutes} min",
                    value = settings.dashcamSegmentMinutes.toFloat(),
                    range = 1f..30f,
                    enabled = true
                ) { v -> onUpdateSettings { it.copy(dashcamSegmentMinutes = v.roundToInt()) } }

                Text("CAMERA VIEW (MOUNT CALIBRATION)", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)
                SettingSlider(
                    label = "ZOOM",
                    valueText = String.format(Locale.US, "%.1fx", settings.cameraZoom),
                    value = settings.cameraZoom, range = 1f..5f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(cameraZoom = v) } }
                SettingSlider(
                    label = "HIDE LEFT EDGE",
                    valueText = "${(settings.cropLeft * 100).roundToInt()}%",
                    value = settings.cropLeft, range = 0f..0.4f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(cropLeft = v) } }
                SettingSlider(
                    label = "HIDE RIGHT EDGE (PHONE MOUNT)",
                    valueText = "${(settings.cropRight * 100).roundToInt()}%",
                    value = settings.cropRight, range = 0f..0.4f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(cropRight = v) } }
                SettingSlider(
                    label = "HIDE TOP EDGE",
                    valueText = "${(settings.cropTop * 100).roundToInt()}%",
                    value = settings.cropTop, range = 0f..0.4f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(cropTop = v) } }
                SettingSlider(
                    label = "HIDE BOTTOM EDGE",
                    valueText = "${(settings.cropBottom * 100).roundToInt()}%",
                    value = settings.cropBottom, range = 0f..0.4f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(cropBottom = v) } }

                Text("SPEEDOMETER CALIBRATION (OBD-II)", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)
                SettingSlider(
                    label = "SPEED TRIM VS CAR DASH",
                    valueText = String.format(Locale.US, "%+.1f%%", (settings.speedCalibrationFactor - 1.0) * 100.0),
                    value = ((settings.speedCalibrationFactor - 1.0) * 100.0).toFloat(),
                    range = -10f..10f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(speedCalibrationFactor = 1.0 + (Math.round(v * 2f) / 2.0) / 100.0) } }
                Text(
                    "0% = raw ECU speed. Dash speedometers often read 1-2 mph high by design; " +
                        "if K.I.T.T. reads low vs the dash at a steady speed, add +2% to +4%. GPS speed is never trimmed.",
                    style = MaterialTheme.typography.labelSmall, color = colors.textMuted
                )

                Text("FUEL", style = MaterialTheme.typography.labelLarge, color = colors.labelAmber)
                SettingSlider(
                    label = "GAS PRICE ALERT (BELOW)",
                    valueText = if (settings.gasPriceAlertPerGal <= 0.0) "OFF" else String.format(Locale.US, "$%.2f", settings.gasPriceAlertPerGal),
                    value = settings.gasPriceAlertPerGal.toFloat(), range = 0f..5f, enabled = true
                ) { v -> onUpdateSettings { it.copy(gasPriceAlertPerGal = (Math.round(v * 20f) / 20.0)) } }
                SettingSlider(
                    label = "BASELINE MPG",
                    valueText = String.format(Locale.US, "%.0f", settings.baselineMpg),
                    value = settings.baselineMpg.toFloat(), range = 10f..40f, enabled = !isVehicleMoving
                ) { v -> onUpdateSettings { it.copy(baselineMpg = v.toDouble()) } }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HamburgerMenuButton(onClick = onOpenMenu)
            Text(
                text = "ALL PREFERENCES PERSISTED LOCALLY VIA JETPACK DATASTORE (\$0 CLOUD COST)",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
        }
    }
}

@Composable
private fun SettingSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onChange: (Float) -> Unit
) {
    val colors = LocalKittColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = colors.textPrimary)
            Text(text = valueText, style = MaterialTheme.typography.labelSmall, color = colors.labelAmber)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = colors.ledRed,
                activeTrackColor = colors.labelAmber,
                inactiveTrackColor = colors.panelBorder
            )
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalKittColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = colors.ledRed, checkedTrackColor = colors.ledRedDim)
        )
    }
}
