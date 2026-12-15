package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.kitt.hud.ui.theme.LocalKittColors

/**
 * Pure native Canvas geometric seven-segment automotive LED numeral renderer.
 * Draws beveled hexagonal segments (a..g) with subtle automotive italic slant,
 * active glow halo, and dimly illuminated inactive LED segments.
 * Never substitutes system or web fonts for digital numerals.
 */
@Composable
fun SevenSegmentDisplay(
    text: String,
    digitCount: Int,
    modifier: Modifier = Modifier,
    activeColor: Color = LocalKittColors.current.ledRed,
    glowColor: Color = LocalKittColors.current.ledRedGlow,
    inactiveColor: Color = LocalKittColors.current.ledRedDim,
    /** K.I.T.T. dashboard glyphs: 9 drops D and E, 6 drops A and B. */
    kittStyle: Boolean = false
) {
    val padded = text.takeLast(digitCount).padStart(digitCount, ' ')

    Canvas(modifier = modifier) {
        if (digitCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas

        val spacingRatio = 0.16f
        val cellSlotWidth = size.width / (digitCount + (digitCount - 1) * spacingRatio)
        val cellGap = cellSlotWidth * spacingRatio
        val cellHeight = size.height

        for (i in 0 until digitCount) {
            val ch = padded[i]
            val mask = if (kittStyle) charToKittSegmentMask(ch) else charToSegmentMask(ch)
            val left = i * (cellSlotWidth + cellGap)
            drawSevenSegmentDigit(
                origin = Offset(left, 0f),
                cellWidth = cellSlotWidth,
                cellHeight = cellHeight,
                mask = mask,
                activeColor = activeColor,
                glowColor = glowColor,
                inactiveColor = inactiveColor
            )
        }
    }
}

/**
 * Bit positions:
 * bit 0 = A (top)
 * bit 1 = B (upper right)
 * bit 2 = C (lower right)
 * bit 3 = D (bottom)
 * bit 4 = E (lower left)
 * bit 5 = F (upper left)
 * bit 6 = G (middle)
 */
internal fun charToSegmentMask(ch: Char): Int = when (ch) {
    '0' -> 0b0111111
    '1' -> 0b0000110
    '2' -> 0b1011011
    '3' -> 0b1001111
    '4' -> 0b1100110
    '5' -> 0b1101101
    '6' -> 0b1111101
    '7' -> 0b0000111
    '8' -> 0b1111111
    '9' -> 0b1101111
    '-' -> 0b1000000
    else -> 0b0000000
}

/**
 * K.I.T.T. dashboard numerals. Same as [charToSegmentMask] except:
 * 9 never lights segments D and E (A, B, C, F, G only);
 * 6 never lights segments A and B (C, D, E, F, G only).
 */
internal fun charToKittSegmentMask(ch: Char): Int {
    val base = charToSegmentMask(ch)
    return when (ch) {
        '9' -> base and 0b0001000.inv() and 0b0010000.inv() // clear D (bit 3), E (bit 4)
        '6' -> base and 0b0000001.inv() and 0b0000010.inv() // clear A (bit 0), B (bit 1)
        else -> base
    }
}

private fun DrawScope.drawSevenSegmentDigit(
    origin: Offset,
    cellWidth: Float,
    cellHeight: Float,
    mask: Int,
    activeColor: Color,
    glowColor: Color,
    inactiveColor: Color
) {
    // Classic automotive slight forward italic slant (~6 degrees)
    val slantPx = cellWidth * 0.085f
    val drawW = cellWidth - slantPx
    val t = (minOf(drawW * 0.21f, cellHeight * 0.115f)).coerceAtLeast(2.5f)
    val halfT = t * 0.5f
    val gap = (t * 0.16f).coerceAtLeast(1.2f)
    val midY = cellHeight * 0.5f

    fun sx(x: Float, y: Float): Float {
        val normFromBottom = 1f - (y / cellHeight)
        return origin.x + x + slantPx * normFromBottom
    }

    fun sy(y: Float): Float = origin.y + y

    fun horizontalSeg(yCenter: Float): Path {
        val xLeft = halfT + gap
        val xRight = drawW - halfT - gap
        val bevel = halfT
        return Path().apply {
            moveTo(sx(xLeft, yCenter), sy(yCenter))
            lineTo(sx(xLeft + bevel, yCenter - halfT), sy(yCenter - halfT))
            lineTo(sx(xRight - bevel, yCenter - halfT), sy(yCenter - halfT))
            lineTo(sx(xRight, yCenter), sy(yCenter))
            lineTo(sx(xRight - bevel, yCenter + halfT), sy(yCenter + halfT))
            lineTo(sx(xLeft + bevel, yCenter + halfT), sy(yCenter + halfT))
            close()
        }
    }

    fun verticalSeg(xCenter: Float, yTop: Float, yBottom: Float): Path {
        val top = yTop + gap
        val bot = yBottom - gap
        val bevel = halfT
        return Path().apply {
            moveTo(sx(xCenter, top), sy(top))
            lineTo(sx(xCenter + halfT, top + bevel), sy(top + bevel))
            lineTo(sx(xCenter + halfT, bot - bevel), sy(bot - bevel))
            lineTo(sx(xCenter, bot), sy(bot))
            lineTo(sx(xCenter - halfT, bot - bevel), sy(bot - bevel))
            lineTo(sx(xCenter - halfT, top + bevel), sy(top + bevel))
            close()
        }
    }

    val segments = arrayOf(
        horizontalSeg(halfT),                              // A - top
        verticalSeg(drawW - halfT, halfT, midY),           // B - top right
        verticalSeg(drawW - halfT, midY, cellHeight - halfT), // C - bottom right
        horizontalSeg(cellHeight - halfT),                 // D - bottom
        verticalSeg(halfT, midY, cellHeight - halfT),      // E - bottom left
        verticalSeg(halfT, halfT, midY),                   // F - top left
        horizontalSeg(midY)                                // G - center
    )

    for (bit in 0 until 7) {
        val isOn = ((mask shr bit) and 1) == 1
        val path = segments[bit]
        if (isOn) {
            // Subtle LED glow halo
            drawPath(path = path, color = glowColor)
            drawPath(path = path, color = activeColor)
        } else {
            drawPath(path = path, color = inactiveColor)
        }
    }
}
