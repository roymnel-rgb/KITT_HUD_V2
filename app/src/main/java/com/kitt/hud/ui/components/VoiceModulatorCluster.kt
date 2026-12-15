package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Center K.I.T.T. Voice Modulator + Digital Compass cluster.
 * Renders exactly three vertical columns of red rectangular LED segments with the
 * center column taller than the outer columns (9 / 13 / 9 segments), illuminating
 * symmetrically from vertical center outward in sync with real speech or voice input.
 */
@Composable
fun VoiceModulatorCluster(
    voiceState: VoiceState,
    compassState: CompassState,
    isMuted: Boolean,
    onVoiceTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(12.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("drive_voice_compass_cluster"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top status label
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "VOICE",
                style = MaterialTheme.typography.labelLarge,
                color = colors.labelAmber
            )
            val statusText = when {
                voiceState.isListening -> "LISTENING"
                voiceState.isSpeaking -> "ACTIVE"
                isMuted -> "MUTED"
                else -> "TAP MIC"
            }
            val statusColor = when {
                voiceState.isListening -> colors.ledGreen
                voiceState.isSpeaking -> colors.ledRed
                isMuted -> colors.textMuted
                else -> colors.labelAmber
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = statusColor
            )
        }

        // Three-column K.I.T.T. Red LED Voice Modulator (tappable for hands-free voice command)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 6.dp)
                .background(colors.background, RoundedCornerShape(8.dp))
                .border(
                    width = 1.dp,
                    color = if (voiceState.isListening) colors.ledGreen else colors.panelBorder,
                    shape = RoundedCornerShape(8.dp)
                )
                .minimumInteractiveComponentSize()
                .clickable(onClick = onVoiceTap)
                .semantics { contentDescription = "Activate hands-free voice recognition" }
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("kitt_voice_modulator"),
            contentAlignment = Alignment.Center
        ) {
            KittVoiceModulatorCanvas(
                amplitude = if (voiceState.isSpeaking || voiceState.isListening) voiceState.amplitude else 0f,
                isActive = voiceState.isSpeaking || voiceState.isListening,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Optional compact status/transcript line
        val caption = when {
            voiceState.isListening && voiceState.lastCommandTranscript.isNotBlank() -> voiceState.lastCommandTranscript
            voiceState.isSpeaking && voiceState.lastAnnouncement.isNotBlank() -> voiceState.lastAnnouncement
            else -> "K.I.T.T. VOCAL INTERFACE"
        }
        Text(
            text = caption.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Digital Compass directly beneath the voice modulator
        DigitalCompassModule(
            compassState = compassState,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("drive_digital_compass")
        )
    }
}

@Composable
private fun KittVoiceModulatorCanvas(
    amplitude: Float,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    // Outer columns: 9 segments, Center column: 13 segments (taller than outer columns)
    val columnCounts = intArrayOf(9, 13, 9)
    val maxRows = 13

    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        val colGap = (size.width * 0.11f).coerceAtLeast(6.dp.toPx())
        val colWidth = ((size.width - colGap * 2f) / 3f).coerceAtLeast(8f)
        val rowGap = (size.height * 0.025f).coerceAtLeast(2.dp.toPx())
        val segHeight = ((size.height - rowGap * (maxRows - 1)) / maxRows).coerceAtLeast(3f)
        val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())

        val amp = amplitude.coerceIn(0f, 1f)
        // Symmetrical level for center vs slightly narrower outer columns
        val centerHalfLit = if (isActive) (amp * 6.5f).roundToInt().coerceIn(1, 6) else 0
        val outerHalfLit = if (isActive) (amp * 4.2f).roundToInt().coerceIn(0, 4) else 0

        for (col in 0 until 3) {
            val rowsInCol = columnCounts[col]
            val startRowOffset = (maxRows - rowsInCol) / 2
            val centerIdx = rowsInCol / 2
            val halfLit = if (col == 1) centerHalfLit else outerHalfLit
            val left = col * (colWidth + colGap)

            for (r in 0 until rowsInCol) {
                val globalRow = startRowOffset + r
                val top = globalRow * (segHeight + rowGap)
                val distFromCenter = abs(r - centerIdx)
                val isLit = if (isActive) {
                    distFromCenter <= halfLit
                } else {
                    // Authentic subtle standby center pilot bar on middle column only
                    col == 1 && distFromCenter == 0
                }

                if (isLit) {
                    drawRoundRect(
                        color = colors.ledRedGlow,
                        topLeft = Offset(left - 1.5f, top - 1f),
                        size = Size(colWidth + 3f, segHeight + 2f),
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = colors.ledRed,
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

@Composable
private fun DigitalCompassModule(
    compassState: CompassState,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val headingFormatted = compassState.headingDeg?.let {
        String.format(Locale.US, "%03d°", it.roundToInt() % 360)
    } ?: "---°"

    Column(
        modifier = modifier
            .background(colors.background, RoundedCornerShape(8.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "COMPASS",
                style = MaterialTheme.typography.labelSmall,
                color = colors.labelAmber
            )
            Text(
                text = compassState.source,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = compassState.cardinal,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.ledRed
            )
            Spacer(modifier = Modifier.padding(horizontal = 6.dp))
            Text(
                text = headingFormatted,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.textPrimary
            )
        }

        // Crisp mini compass heading bar
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .padding(top = 3.dp)
        ) {
            val midX = size.width * 0.5f
            drawLine(
                color = colors.panelBorderBright,
                start = Offset(0f, size.height * 0.5f),
                end = Offset(size.width, size.height * 0.5f),
                strokeWidth = 1.5f
            )
            val tickCount = 13
            val spacing = size.width / (tickCount - 1)
            val headingShift = ((compassState.headingDeg ?: 0f) % 30f) / 30f * spacing
            for (i in 0 until tickCount) {
                val x = (i * spacing - headingShift + size.width) % size.width
                drawLine(
                    color = colors.labelAmber.copy(alpha = 0.65f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.5f
                )
            }
            // Center index marker
            drawLine(
                color = colors.ledRed,
                start = Offset(midX, 0f),
                end = Offset(midX, size.height),
                strokeWidth = 3f
            )
        }
    }
}
