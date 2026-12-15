package com.kitt.hud.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.model.CockpitDestination
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.ui.theme.LocalKittColors

@Composable
fun HamburgerMenuButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Box(
        modifier = modifier
            .size(48.dp)
            .background(colors.panelSurface, RoundedCornerShape(10.dp))
            .border(1.dp, colors.panelBorderBright, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("universal_hamburger_button"),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.Menu,
            contentDescription = "Open KITT universal navigation menu",
            tint = colors.labelAmber,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
fun KittUniversalMenuOverlay(
    currentDestination: CockpitDestination,
    settings: CockpitSettings,
    onSelectDestination: (CockpitDestination) -> Unit,
    onToggleGaugeMode: () -> Unit,
    onToggleSpeedUnit: () -> Unit,
    onToggleMute: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalKittColors.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("universal_menu_overlay")
    ) {
        // Dismiss backdrop kept as sibling so drawer & LazyColumn semantics stay unmerged
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background.copy(alpha = 0.78f))
                .clickable(onClick = onDismiss)
        )
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(300.dp)
                .background(colors.panelSurface)
                .border(1.dp, colors.panelBorderBright)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "K.I.T.T. HUD V6",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.ledRed
                    )
                    Text(
                        text = "2020 FORD EXPLORER XLT",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.labelAmber
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_menu_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close navigation menu",
                        tint = colors.textPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Quick driving toggles row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QuickMenuChip(
                    label = if (settings.gaugeMode == GaugeMode.DIGITAL) "DIGITAL" else "ANALOG",
                    active = true,
                    onClick = onToggleGaugeMode,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("menu_toggle_gauge_mode")
                )
                QuickMenuChip(
                    label = settings.speedUnit.label,
                    active = true,
                    onClick = onToggleSpeedUnit,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("menu_toggle_unit")
                )
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .width(48.dp)
                        .background(
                            if (settings.voiceMuted) colors.ledRedDim else colors.panelElevated,
                            RoundedCornerShape(8.dp)
                        )
                        .border(
                            1.dp,
                            if (settings.voiceMuted) colors.ledRed else colors.panelBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable(onClick = onToggleMute)
                        .testTag("menu_toggle_mute"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (settings.voiceMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Toggle KITT voice audio",
                        tint = if (settings.voiceMuted) colors.ledRed else colors.ledGreen
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Destination items
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .testTag("universal_menu_list"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(CockpitDestination.entries) { dest ->
                    val selected = dest == currentDestination
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .background(
                                if (selected) colors.ledRedDim else colors.background,
                                RoundedCornerShape(8.dp)
                            )
                            .border(
                                1.dp,
                                if (selected) colors.ledRed else colors.panelBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                onSelectDestination(dest)
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("menu_item_${dest.route}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = destinationIcon(dest),
                            contentDescription = dest.label,
                            tint = if (selected) colors.ledRed else colors.labelAmber,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (selected) colors.textPrimary else colors.textMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickMenuChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Box(
        modifier = modifier
            .height(48.dp)
            .background(if (active) colors.panelElevated else colors.background, RoundedCornerShape(8.dp))
            .border(1.dp, colors.labelAmber.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = colors.labelAmber
        )
    }
}

private fun destinationIcon(dest: CockpitDestination): ImageVector = when (dest) {
    CockpitDestination.DRIVE -> Icons.Filled.DirectionsCar
    CockpitDestination.AR_NAVIGATION -> Icons.Filled.Navigation
    CockpitDestination.LINK -> Icons.Filled.BluetoothConnected
    CockpitDestination.ECONOMY -> Icons.Filled.LocalGasStation
    CockpitDestination.MEMORY -> Icons.Filled.History
    CockpitDestination.WATCH -> Icons.Filled.MonitorHeart
    CockpitDestination.SETTINGS -> Icons.Filled.Settings
}
