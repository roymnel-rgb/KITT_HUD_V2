package com.kitt.hud.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsBluetooth
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.PairedObdDevice
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.theme.LocalKittColors
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun ObdLinkScreen(
    diagnostics: ObdDiagnostics,
    telemetry: VehicleTelemetry,
    gpsState: GpsState,
    driveDisplay: DriveDisplayState,
    pairedDevices: List<PairedObdDevice>,
    hasBtPermission: Boolean,
    savedDeviceName: String = "",
    savedDeviceAddress: String = "",
    unit: SpeedUnit,
    speedCalibrationFactor: Double = 1.0,
    onRefreshDevices: () -> Unit,
    onQuickConnect: () -> Unit,
    onConnectDevice: (PairedObdDevice) -> Unit,
    onDisconnect: () -> Unit,
    onOpenMenu: () -> Unit,
    onReconnect: () -> Unit = onQuickConnect,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val context = LocalContext.current

    // Live 500ms ticker so sample ages & last-response age stay real-time
    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500L)
            nowEpochMs = System.currentTimeMillis()
        }
    }

    val btPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshDevices()
    }

    LaunchedEffect(hasBtPermission) {
        if (hasBtPermission) onRefreshDevices()
    }

    val isLinkActive = diagnostics.connectionState in setOf(
        ObdConnectionState.SCANNING,
        ObdConnectionState.CONNECTED,
        ObdConnectionState.CONNECTING,
        ObdConnectionState.INITIALIZING,
        ObdConnectionState.ECU_PROBING,
        ObdConnectionState.RECONNECTING
    )

    val quickConnectTargetLabel = when {
        savedDeviceName.isNotBlank() -> savedDeviceName
        savedDeviceAddress.isNotBlank() -> savedDeviceAddress
        else -> pairedDevices.firstOrNull { it.isLikelyObd }?.name
    }

    val selectedScannerText = when {
        !diagnostics.deviceName.isNullOrBlank() -> "${diagnostics.deviceName} (${diagnostics.deviceAddress ?: "--"})"
        savedDeviceAddress.isNotBlank() -> "${savedDeviceName.ifBlank { "Saved OBD" }} ($savedDeviceAddress)"
        else -> "NONE SELECTED"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(12.dp)
            .testTag("obd_link_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "K.I.T.T. LINK — OBD-II INTELLIGENCE 2.0",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.labelAmber
                )
                Text(
                    text = "BLUETOOTH CLASSIC SPP (00001101) • VEEPEAK OBDCHECK VP11 • STRICTLY READ-ONLY",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasBtPermission && !isLinkActive && quickConnectTargetLabel != null) {
                    Button(
                        onClick = onQuickConnect,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.ledGreenDim),
                        modifier = Modifier.testTag("obd_quick_connect_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FlashOn,
                            contentDescription = "Quick Connect OBD scanner",
                            tint = colors.ledGreen
                        )
                        Spacer(modifier = Modifier.padding(horizontal = 2.dp))
                        Text("QUICK CONNECT", color = colors.ledGreen, fontWeight = FontWeight.Bold)
                    }
                }
                if (hasBtPermission && quickConnectTargetLabel != null &&
                    (diagnostics.connectionState == ObdConnectionState.RECONNECTING ||
                        diagnostics.connectionState == ObdConnectionState.CONNECTED ||
                        diagnostics.connectionState == ObdConnectionState.ERROR)
                ) {
                    OutlinedButton(
                        onClick = onReconnect,
                        modifier = Modifier.testTag("obd_reconnect_button")
                    ) {
                        Text(
                            text = "RECONNECT",
                            color = colors.ledGreen,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (isLinkActive) {
                    Button(
                        onClick = onDisconnect,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                        modifier = Modifier.testTag("obd_disconnect_button")
                    ) {
                        Text("DISCONNECT", color = colors.textPrimary)
                    }
                }
                OutlinedButton(
                    onClick = {
                        if (!hasBtPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            btPermissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.BLUETOOTH_CONNECT,
                                    Manifest.permission.BLUETOOTH_SCAN
                                )
                            )
                        } else {
                            onRefreshDevices()
                        }
                    },
                    modifier = Modifier.testTag("obd_refresh_devices_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Scan paired Bluetooth OBD devices",
                        tint = colors.labelAmber
                    )
                    Spacer(modifier = Modifier.padding(horizontal = 3.dp))
                    Text(
                        text = if (hasBtPermission) "REFRESH" else "GRANT BT",
                        color = colors.labelAmber
                    )
                }
            }
        }

        // Main two-pane landscape split
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left pane: Paired Bluetooth Classic devices + Pair in System Settings helper
            Column(
                modifier = Modifier
                    .weight(0.90f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "PAIRED BT CLASSIC",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.labelAmber
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                            }
                        },
                        modifier = Modifier.testTag("obd_system_bt_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SettingsBluetooth,
                            contentDescription = "Open Android Bluetooth Settings to pair scanner",
                            tint = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.padding(horizontal = 2.dp))
                        Text("PAIR NEW", style = MaterialTheme.typography.labelSmall, color = colors.textPrimary)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))

                if (!hasBtPermission) {
                    Text(
                        text = "Bluetooth Connect permission is required to list paired Bluetooth Classic adapters. Tap GRANT BT above, and pair Veepeak OBDCheck VP11 in Android Bluetooth Settings if not already paired.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                } else if (pairedDevices.isEmpty()) {
                    Text(
                        text = "No paired Bluetooth Classic devices found. Tap PAIR NEW to pair your Veepeak OBDCheck VP11, then tap REFRESH.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(pairedDevices, key = { it.address }) { device ->
                            val isActive = diagnostics.deviceAddress == device.address &&
                                diagnostics.connectionState == ObdConnectionState.CONNECTED
                            val isSaved = savedDeviceAddress.equals(device.address, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (isActive) colors.ledGreenDim else colors.background,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .border(
                                        1.dp,
                                        if (isActive) colors.ledGreen else if (device.isLikelyObd || isSaved) colors.labelAmber else colors.panelBorder,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onConnectDevice(device) }
                                    .padding(10.dp)
                                    .testTag("obd_paired_device_${device.address}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary
                                    )
                                    val badge = buildString {
                                        append(device.address)
                                        if (device.isLikelyObd) append(" • OBD")
                                        if (isSaved) append(" • SAVED")
                                    }
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (device.isLikelyObd || isSaved) colors.labelAmber else colors.textMuted
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Filled.BluetoothConnected,
                                    contentDescription = "Connect to ${device.name}",
                                    tint = if (isActive) colors.ledGreen else colors.labelAmber
                                )
                            }
                        }
                    }
                }
            }

            // Right pane: Comprehensive Connection Diagnostics (all 15 required indicators)
            Column(
                modifier = Modifier
                    .weight(1.38f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("obd_diagnostics_panel"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "CONNECTION DIAGNOSTICS",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.labelAmber
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = "Read-only enforced",
                            tint = colors.ledGreen
                        )
                        Text(
                            text = "READ-ONLY LOCKED",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.ledGreen
                        )
                    }
                }

                // Selected scanner line
                Text(
                    text = "SELECTED SCANNER: $selectedScannerText",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                    modifier = Modifier.testTag("diag_selected_scanner")
                )

                // 4-Layer Connection Pipeline Status (Permission -> BT Classic -> ELM327 -> ECU)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val btPermGranted = hasBtPermission || diagnostics.bluetoothPermissionGranted
                    StageTile(
                        label = "BT PERM",
                        value = if (btPermGranted) "GRANTED" else "REQUIRED",
                        accent = if (btPermGranted) colors.ledGreen else colors.ledRed,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("diag_bt_permission")
                    )
                    StageTile(
                        label = "BT CLASSIC",
                        value = if (diagnostics.bluetoothConnected) "CONNECTED" else "OFFLINE",
                        accent = if (diagnostics.bluetoothConnected) colors.ledGreen else colors.textMuted,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("diag_bt_status")
                    )
                    StageTile(
                        label = "ELM327 INIT",
                        value = if (diagnostics.elmInitialized) "READY" else if (diagnostics.connectionState == ObdConnectionState.INITIALIZING) "INIT..." else "OFFLINE",
                        accent = if (diagnostics.elmInitialized) colors.ledGreen else if (diagnostics.connectionState == ObdConnectionState.INITIALIZING) colors.ledAmber else colors.textMuted,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("diag_elm_status")
                    )
                    StageTile(
                        label = "VEHICLE ECU",
                        value = if (diagnostics.ecuResponding) "ACTIVE" else if (diagnostics.elmInitialized) "WAITING" else "OFFLINE",
                        accent = if (diagnostics.ecuResponding) colors.ledGreen else if (diagnostics.elmInitialized) colors.ledAmber else colors.ledRed,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("diag_ecu_status")
                    )
                }

                // Live Telemetry & Centralized Speed-Source Verification
                val ecuSpd = telemetry.obdSpeedKmh?.let {
                    String.format(Locale.US, "%.1f %s", SpeedAndTelemetrySelector.convertSpeed(it, unit), unit.label)
                } ?: "---"
                val gpsSpd = gpsState.speedKmh?.let {
                    String.format(Locale.US, "%.1f %s", SpeedAndTelemetrySelector.convertSpeed(it, unit), unit.label)
                } ?: "---"
                val rpmStr = telemetry.rpm?.let { String.format(Locale.US, "%d RPM", it) } ?: "---"
                val deltaStr = driveDisplay.ecuGpsDeltaKmh?.let {
                    String.format(Locale.US, "%+.1f %s", SpeedAndTelemetrySelector.convertSpeed(it, unit), unit.label)
                } ?: "---"

                val speedAgeText = if (telemetry.lastSpeedUpdateMs > 0L) {
                    String.format(Locale.US, "%.1fs", ((nowEpochMs - telemetry.lastSpeedUpdateMs).coerceAtLeast(0L)) / 1000.0)
                } else {
                    "---"
                }
                val rpmAgeText = if (telemetry.lastRpmUpdateMs > 0L) {
                    String.format(Locale.US, "%.1fs", ((nowEpochMs - telemetry.lastRpmUpdateMs).coerceAtLeast(0L)) / 1000.0)
                } else {
                    "---"
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background, RoundedCornerShape(8.dp))
                        .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "LIVE TELEMETRY & ACTIVE SPEED SOURCE",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.labelAmber
                        )
                        Text(
                            text = "SOURCE: ${driveDisplay.speedSource.label}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (driveDisplay.speedSource == SpeedSource.OBD_II) colors.ledGreen else colors.ledAmber,
                            modifier = Modifier.testTag("diag_active_speed_source")
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "RPM 010C: $rpmStr",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (telemetry.rpm != null) colors.ledGreen else colors.textMuted,
                            modifier = Modifier.testTag("diag_live_rpm")
                        )
                        Text(
                            text = "OBD 010D: $ecuSpd",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (telemetry.obdSpeedKmh != null) colors.ledGreen else colors.textMuted,
                            modifier = Modifier.testTag("diag_obd_speed")
                        )
                        Text(
                            text = "GPS: $gpsSpd",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.labelAmber,
                            modifier = Modifier.testTag("diag_gps_speed")
                        )
                        Text(
                            text = "TRIM: " + String.format(Locale.US, "%+.1f%%", (speedCalibrationFactor - 1.0) * 100.0),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.testTag("diag_speed_trim")
                        )
                        Text(
                            text = "Δ: $deltaStr",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SAMPLE AGE  SPD: $speedAgeText  •  RPM: $rpmAgeText",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("diag_sample_age")
                        )
                        Text(
                            text = "CMD: ${diagnostics.speedCommandActive} / ${diagnostics.rpmCommandActive}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.turquoiseOn,
                            maxLines = 1,
                            modifier = Modifier.testTag("diag_pid_cmd_mode")
                        )
                    }
                }

                // Performance & Reliability Metrics
                val lastRespAgeText = if (diagnostics.lastResponseEpochMs > 0L) {
                    val ageSec = ((nowEpochMs - diagnostics.lastResponseEpochMs).coerceAtLeast(0L)) / 1000.0
                    String.format(Locale.US, "%.1fs ago", ageSec)
                } else {
                    "NEVER"
                }
                val latencyDisplay = when {
                    diagnostics.lastLatencyMs > 0L && diagnostics.avgLatencyMs > 0L ->
                        "${diagnostics.lastLatencyMs} / ${diagnostics.avgLatencyMs} ms"
                    diagnostics.avgLatencyMs > 0L -> "${diagnostics.avgLatencyMs} ms"
                    diagnostics.lastLatencyMs > 0L -> "${diagnostics.lastLatencyMs} ms"
                    else -> "---"
                }
                val pollingHzDisplay = if (diagnostics.pollingHz > 0.0) {
                    String.format(Locale.US, "%.1f Hz", diagnostics.pollingHz)
                } else {
                    "---"
                }
                val autoReconnectDisplay = when {
                    !diagnostics.autoReconnectEnabled -> "MANUAL OFF"
                    diagnostics.connectionState == ObdConnectionState.RECONNECTING && diagnostics.nextReconnectDelayMs > 0L ->
                        "RETRY ${diagnostics.nextReconnectDelayMs / 1000L}s"
                    else -> "ARMED"
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DiagTile(
                        label = "LAST RESP",
                        value = lastRespAgeText,
                        modifier = Modifier.weight(1f).testTag("diag_last_response")
                    )
                    DiagTile(
                        label = "LATENCY (NOW/AVG)",
                        value = latencyDisplay,
                        modifier = Modifier.weight(1.15f).testTag("diag_latency")
                    )
                    DiagTile(
                        label = "POLL RATE",
                        value = pollingHzDisplay,
                        modifier = Modifier.weight(0.9f).testTag("diag_polling_hz")
                    )
                    DiagTile(
                        label = "OK / FAIL",
                        value = "${diagnostics.pollSuccessCount} / ${diagnostics.pollErrorCount}",
                        modifier = Modifier.weight(0.95f).testTag("diag_failed_count")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DiagTile(
                        label = "RECONNECTS",
                        value = diagnostics.reconnectAttempts.toString(),
                        modifier = Modifier.weight(1f).testTag("diag_reconnect_count")
                    )
                    DiagTile(
                        label = "AUTO-LINK",
                        value = autoReconnectDisplay,
                        modifier = Modifier.weight(1.2f).testTag("diag_auto_reconnect")
                    )
                    DiagTile(
                        label = "OIL / IAT",
                        value = when {
                            telemetry.engineOilTempC != null -> String.format(Locale.US, "OIL %.0f°C", telemetry.engineOilTempC)
                            telemetry.intakeAirTempC != null -> String.format(Locale.US, "IAT %.0f°C", telemetry.intakeAirTempC)
                            else -> "N/A"
                        },
                        modifier = Modifier.weight(1.1f).testTag("diag_oil_or_iat")
                    )
                }

                // Supported PID Discovery & Protocol Info
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background, RoundedCornerShape(8.dp))
                        .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "SUPPORTED PIDS: ${diagnostics.supportedPids.size}  •  ELM: ${diagnostics.elmVersion ?: "---"}  •  BUS: ${diagnostics.protocolName ?: "---"}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.labelAmber,
                        modifier = Modifier.testTag("diag_supported_pids")
                    )
                    Text(
                        text = if (diagnostics.supportedPids.isEmpty()) {
                            "Waiting for Mode 01 PID bitmap (0100/0120/0140). Expected on 2020 Ford Explorer: 010C RPM, 010D Speed, 0105 Coolant, 010F IAT, 015C Oil Temp (if supported), 010B MAP, 0133 Baro, 012F Fuel, 0142 Voltage, 0104 Load."
                        } else {
                            diagnostics.supportedPids.sorted().joinToString(" • ")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "LAST ERROR: ${diagnostics.lastError ?: "NONE"}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (diagnostics.lastError != null) colors.ledRed else colors.ledGreen,
                        modifier = Modifier.testTag("diag_last_error")
                    )
                }
            }
        }

        // Bottom universal menu anchor
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HamburgerMenuButton(onClick = onOpenMenu)
            val autoText = if (diagnostics.autoReconnectEnabled) "AUTO-RECONNECT ACTIVE" else "MANUAL DISCONNECT"
            Text(
                text = "STATE: ${diagnostics.connectionState.label}  •  RELIABILITY: ${if (diagnostics.pollSuccessCount > 0) "${diagnostics.reliabilityPct}%" else "---"}  •  $autoText",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textMuted
            )
        }
    }
}

@Composable
private fun StageTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Column(
        modifier = modifier
            .background(colors.background, RoundedCornerShape(8.dp))
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 1)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = accent,
            maxLines = 1
        )
    }
}

@Composable
private fun DiagTile(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = LocalKittColors.current
    Column(
        modifier = modifier
            .background(colors.background, RoundedCornerShape(8.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = colors.labelAmber, maxLines = 1)
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
            maxLines = 1
        )
    }
}
