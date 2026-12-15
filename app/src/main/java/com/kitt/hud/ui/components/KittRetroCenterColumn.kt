package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.ui.theme.LocalKittColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Center column of the retro K.I.T.T. DRIVE screen (matching KITT HUD.png):
 * - Top: Three-column red rectangular LED voice modulator (16 center / 8 outer segments).
 *        Animates strictly in sync with actual TTS speech or active voice recognition;
 *        remains subtly dim without continuous animation when silent.
 * - Bottom: Three iconic colored K.I.T.T. navigation shortcut buttons:
 *        Orange AUTO CRUISE -> K.I.T.T. NAV / resume active Google Maps route
 *        Yellow NORMAL CRUISE -> standard DRIVE screen
 *        Blue PURSUIT -> K.I.T.T. LINK advanced OBD-II telemetry
 */
@Composable
fun KittRetroCenterColumn(
    voiceState: VoiceState,
    onVoiceTap: () -> Unit,
    onAutoCruiseTap: () -> Unit,
    onNormalCruiseTap: () -> Unit,
    onPursuitTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val isModulatorActive = voiceState.isSpeaking || voiceState.isListening

    Column(
        modifier = modifier
            .background(colors.background)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .testTag("drive_center_column"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Upper: Authentic 3-column red rectangular LED voice modulator
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.22f)
                .clickable(onClick = onVoiceTap)
                .semantics { contentDescription = "KITT voice modulator. Tap for hands-free voice command" }
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .testTag("kitt_voice_modulator"),
            contentAlignment = Alignment.Center
        ) {
            RetroVoiceModulatorCanvas(
                amplitude = if (isModulatorActive) voiceState.amplitude else 0f,
                isActive = isModulatorActive,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Lower: Three iconic colored buttons (navigation shortcuts only)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.95f)
                .padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)
        ) {
            KittColoredPushButton(
                label = "AUTO\nCRUISE",
                backgroundColor = colors.buttonOrange,
                onClick = onAutoCruiseTap,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("kitt_btn_auto_cruise")
            )
            KittColoredPushButton(
                label = "NORMAL\nCRUISE",
                backgroundColor = colors.buttonYellow,
                onClick = onNormalCruiseTap,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("kitt_btn_normal_cruise")
            )
            KittColoredPushButton(
                label = "PURSUIT",
                backgroundColor = colors.buttonBlue,
                onClick = onPursuitTap,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("kitt_btn_pursuit")
            )
        }
    }
}

@Composable
private fun RetroVoiceModulatorCanvas(
    amplitude: Float,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    // Tall center column (16 segments) flanked by symmetrical shorter outer columns (8 segments)
    val columnCounts = intArrayOf(8, 16, 8)
    val maxRows = 16

    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        val colGap = (size.width * 0.10f).coerceAtLeast(5.dp.toPx())
        val colWidth = ((size.width - colGap * 2f) / 3f).coerceAtLeast(8f)
        val rowGap = (size.height * 0.018f).coerceAtLeast(2.dp.toPx())
        val segHeight = ((size.height - rowGap * (maxRows - 1)) / maxRows).coerceAtLeast(3f)
        val corner = CornerRadius(segHeight * 0.32f, segHeight * 0.32f)

        val amp = amplitude.coerceIn(0f, 1f)
        val centerHalfLit = if (isActive) (amp * 8f).roundToInt().coerceIn(1, 8) else 0
        val outerHalfLit = if (isActive) (amp * 4f).roundToInt().coerceIn(0, 4) else 0

        for (col in 0 until 3) {
            val rowsInCol = columnCounts[col]
            val startRowOffset = (maxRows - rowsInCol) / 2
            val midIdx = (rowsInCol - 1) / 2f
            val halfLit = if (col == 1) centerHalfLit else outerHalfLit
            val left = col * (colWidth + colGap)

            for (r in 0 until rowsInCol) {
                val globalRow = startRowOffset + r
                val top = globalRow * (segHeight + rowGap)
                val distFromCenter = abs(r - midIdx)

                val isLit = if (isActive) {
                    distFromCenter <= halfLit
                } else {
                    // Calm subtle inactive pilot bars on center only — zero continuous animation
                    col == 1 && distFromCenter <= 0.6f
                }

                if (isLit) {
                    val alpha = if (isActive) 1f else 0.55f
                    if (isActive) {
                        drawRoundRect(
                            color = colors.ledRedGlow,
                            topLeft = Offset(left - 1.5f, top - 1f),
                            size = Size(colWidth + 3f, segHeight + 2f),
                            cornerRadius = corner
                        )
                    }
                    drawRoundRect(
                        color = colors.ledRed.copy(alpha = alpha),
                        topLeft = Offset(left, top),
                        size = Size(colWidth, segHeight),
                        cornerRadius = corner
                    )
                } else {
                    drawRoundRect(
                        color = colors.ledRedDim,
                        topLeft = Offset(left, top),
                        size = Size(colWidth, segHeight),
                        cornerRadius = corner
                    )
                }
            }
        }
    }
}
