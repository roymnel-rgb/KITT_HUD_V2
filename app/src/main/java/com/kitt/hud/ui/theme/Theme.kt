package com.kitt.hud.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class KittInstrumentColors(
    val background: Color = KittPureBlack,
    val panelSurface: Color = KittPanelSurface,
    val panelElevated: Color = KittPanelElevated,
    val panelBorder: Color = KittPanelBorder,
    val panelBorderBright: Color = KittPanelBorderBright,
    val gridLineWhite: Color = KittGridLineWhite,
    val backlitRedWindow: Color = KittBacklitRedWindow,
    val backlitRedBorder: Color = KittBacklitRedWindowBorder,
    val backlitRedDigitOn: Color = KittBacklitRedSegmentOn,
    val backlitRedDigitOff: Color = KittBacklitRedSegmentOff,
    val ledRed: Color = KittLedRed,
    val ledRedGlow: Color = KittLedRedGlow,
    val ledRedDim: Color = KittLedRedDim,
    val yellowDotOn: Color = KittYellowIndicatorOn,
    val yellowDotOff: Color = KittYellowIndicatorOff,
    val turquoiseOn: Color = KittTurquoiseOn,
    val turquoiseDim: Color = KittTurquoiseDim,
    val turquoiseFrame: Color = KittTurquoiseFrame,
    val buttonOrange: Color = KittButtonOrange,
    val buttonYellow: Color = KittButtonYellow,
    val buttonBlue: Color = KittButtonBlue,
    val ledGreen: Color = KittLedGreen,
    val ledGreenDim: Color = KittLedGreenDim,
    val ledAmber: Color = KittLedAmber,
    val ledAmberDim: Color = KittLedAmberDim,
    val labelAmber: Color = KittLabelAmber,
    val textPrimary: Color = KittTextWhite,
    val textMuted: Color = KittTextMuted,
    val navGreenStrip: Color = KittNavGreenStrip,
    val visionLaneGreen: Color = KittVisionLaneGreen,
    val cyanAccent: Color = KittCyanAccent
)

val LocalKittColors = staticCompositionLocalOf { KittInstrumentColors() }

private val KittDarkColorScheme = darkColorScheme(
    primary = KittLedRed,
    onPrimary = KittTextWhite,
    primaryContainer = KittLedRedDim,
    onPrimaryContainer = KittTextWhite,
    secondary = KittLabelAmber,
    onSecondary = KittPureBlack,
    secondaryContainer = KittLedAmberDim,
    onSecondaryContainer = KittLabelAmber,
    tertiary = KittLedGreen,
    onTertiary = KittPureBlack,
    background = KittPureBlack,
    onBackground = KittTextWhite,
    surface = KittPanelSurface,
    onSurface = KittTextWhite,
    surfaceVariant = KittPanelElevated,
    onSurfaceVariant = KittTextMuted,
    outline = KittPanelBorder,
    outlineVariant = KittPanelBorderBright,
    error = KittLedRed,
    onError = KittTextWhite
)

@Composable
fun KittHudTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalKittColors provides KittInstrumentColors()) {
        MaterialTheme(
            colorScheme = KittDarkColorScheme,
            typography = KittTypography,
            content = content
        )
    }
}

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit
) {
    KittHudTheme(content = content)
}
