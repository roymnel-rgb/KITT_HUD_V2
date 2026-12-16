package com.kitt.hud.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kitt.hud.ui.components.CartoConfig
import com.kitt.hud.ui.components.CartoStyle
import com.kitt.hud.ui.components.CartoTile
import com.kitt.hud.ui.components.CartoTiles
import kotlinx.coroutines.launch

@Composable
internal fun MapSettingsButton(enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("map_settings")) {
        Text("MAP SETTINGS")
    }
    if (!open || !enabled) return

    val context = LocalContext.current
    val saved = remember { CartoConfig.read(context) }
    var key by remember { mutableStateOf(saved.key) }
    var style by remember { mutableStateOf(saved.style) }
    val config = remember(key, style) { CartoConfig(key.trim(), style) }
    var preview by remember(config) { mutableStateOf<CartoTile?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("CARTO • Route map") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, enabled = !busy,
                    label = { Text("API key") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().testTag("carto_key")
                )
                Text("Paste only the key. Save an empty field to remove it.", style = MaterialTheme.typography.bodySmall)
                CartoStyle.entries.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = style == option, enabled = !busy, onClick = { style = option })
                        Text(option.title)
                    }
                }
                OutlinedButton(enabled = config.valid && !busy, onClick = {
                    busy = true
                    preview = null
                    scope.launch {
                        // Fixed urban sample, independent of the driver's GPS location.
                        preview = CartoTiles.load(context, config, 12, 1109, 1608)
                        busy = false
                    }
                }) { Text(if (busy) "Testing…" else "Test connection") }
                preview?.error?.let { Text(it) }
                preview?.bitmap?.let {
                    Text("Check for streets. A watermark means the key was not accepted.")
                    Image(it.asImageBitmap(), "Sample map", Modifier.size(154.dp))
                    Text("© OpenStreetMap contributors • © CARTO", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (key.isBlank() || config.valid), onClick = {
                config.save(context)
                open = false
            }) { Text(if (key.isBlank() && saved.key.isNotEmpty()) "Remove key" else "Save") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }
    )
}
