package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.BoostMode
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale

/**
 * Five compact bottom telemetry instruments for the DRIVE screen:
 * 1. Fuel level (%)
 * 2. Coolant temperature (°F / °C)
 * 3. Turbo boost (PSI) or manifold pressure (MAP kPa), accurately labeled
 * 4. Battery (BATT V) or control-module voltage (CTRL V), accurately labeled
 * 5. Estimated remaining driving range (MI / KM)
 *
 * Unavailable readings strictly display dashes (---), never fabricated values.
 */
@Composable
fun BottomTelemetryStrip(
    telemetry: VehicleTelemetry,
    estimatedRangeMiles: Double?,
    settings: CockpitSettings,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    // 1. Fuel Level
    val fuelText = telemetry.fuelLevelPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---"
    val fuelFrac = telemetry.fuelLevelPct?.let { (it / 100.0).toFloat() }
    val fuelWarn = telemetry.fuelLevelPct != null && telemetry.fuelLevelPct <= settings.lowFuelWarningPct

    // 2. Coolant Temp
    val coolantText = telemetry.coolantTempC?.let { tempC ->
        if (settings.speedUnit == SpeedUnit.MPH) {
            val f = tempC * 9.0 / 5.0 + 32.0
            String.format(Locale.US, "%.0f°F", f)
        } else {
            String.format(Locale.US, "%.0f°C", tempC)
        }
    } ?: "---"
    val coolantFrac = telemetry.coolantTempC?.let { ((it - 40.0) / 85.0).toFloat().coerceIn(0f, 1f) }
    val coolantWarn = telemetry.coolantTempC != null && telemetry.coolantTempC >= settings.coolantWarningC

    // 3. Boost / MAP (accurately labeled)
    val boostLabel = telemetry.boostMode.label
    val boostText = when (telemetry.boostMode) {
        BoostMode.TURBO_BOOST_PSI -> telemetry.boostPsi?.let { String.format(Locale.US, "%+.1f PSI", it) } ?: "---"
        BoostMode.MANIFOLD_KPA -> telemetry.intakeManifoldKpa?.let { String.format(Locale.US, "%.0f kPa", it) } ?: "---"
        BoostMode.NONE -> "---"
    }
    val boostFrac = when (telemetry.boostMode) {
        BoostMode.TURBO_BOOST_PSI -> telemetry.boostPsi?.let { ((it + 10.0) / 32.0).toFloat().coerceIn(0f, 1f) }
        BoostMode.MANIFOLD_KPA -> telemetry.intakeManifoldKpa?.let { ((it - 20.0) / 210.0).toFloat().coerceIn(0f, 1f) }
        BoostMode.NONE -> null
    }

    // 4. Control Module or Battery Voltage (accurately labeled)
    val voltageLabel = telemetry.voltageSource.label
    val voltageText = telemetry.voltageValue?.let { String.format(Locale.US, "%.1fV", it) } ?: "---"
    val voltageFrac = telemetry.voltageValue?.let { ((it - 10.5) / 5.0).toFloat().coerceIn(0f, 1f) }
    val voltageWarn = telemetry.voltageValue != null &&
        (telemetry.voltageValue!! <= settings.lowVoltageWarning || telemetry.voltageValue!! >= settings.highVoltageWarning)

    // 5. Estimated Range
    val rangeText = estimatedRangeMiles?.let { mi ->
        if (settings.speedUnit == SpeedUnit.MPH) {
            String.format(Locale.US, "%.0f MI", mi)
        } else {
            String.format(Locale.US, "%.0f KM", mi * 1.60934)
        }
    } ?: "---"
    val maxRangeMiles = settings.fuelTankCapacityGallons * settings.baselineMpg
    val rangeFrac = estimatedRangeMiles?.let { (it / maxRangeMiles).toFloat().coerceIn(0f, 1f) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("drive_bottom_telemetry_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TelemetryMiniGauge(
            label = "FUEL LEVEL",
            valueText = fuelText,
            fraction = fuelFrac,
            invertLowZone = true,
            isWarning = fuelWarn,
            modifier = Modifier
                .weight(1f)
                .testTag("telemetry_fuel")
        )
        TelemetryMiniGauge(
            label = "COOLANT",
            valueText = coolantText,
            fraction = coolantFrac,
            invertLowZone = false,
            isWarning = coolantWarn,
            modifier = Modifier
                .weight(1f)
                .testTag("telemetry_coolant")
        )
        TelemetryMiniGauge(
            label = boostLabel,
            valueText = boostText,
            fraction = boostFrac,
            invertLowZone = false,
            isWarning = false,
            modifier = Modifier
                .weight(1f)
                .testTag("telemetry_boost_map")
        )
        TelemetryMiniGauge(
            label = voltageLabel,
            valueText = voltageText,
            fraction = voltageFrac,
            invertLowZone = true,
            isWarning = voltageWarn,
            modifier = Modifier
                .weight(1f)
                .testTag("telemetry_voltage")
        )
        TelemetryMiniGauge(
            label = "EST RANGE",
            valueText = rangeText,
            fraction = rangeFrac,
            invertLowZone = true,
            isWarning = fuelWarn,
            modifier = Modifier
                .weight(1f)
                .testTag("telemetry_range")
        )
    }
}

@Composable
private fun TelemetryMiniGauge(
    label: String,
    valueText: String,
    fraction: Float?,
    invertLowZone: Boolean,
    isWarning: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val borderColor = if (isWarning) colors.ledRed else colors.panelBorder
    val valueColor = when {
        valueText == "---" -> colors.textMuted
        isWarning -> colors.ledRed
        else -> colors.textPrimary
    }

    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(8.dp))
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.labelAmber,
                maxLines = 1
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = valueColor,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        MiniSegmentedLedBar(
            fraction = fraction,
            invertLowZone = invertLowZone,
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        )
    }
}

@Composable
private fun MiniSegmentedLedBar(
    fraction: Float?,
    invertLowZone: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val count = 10
    Canvas(modifier = modifier) {
        val gap = 2.dp.toPx()
        val segW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val lit = fraction?.let { (it.coerceIn(0f, 1f) * count).toInt() } ?: 0

        for (i in 0 until count) {
            val isLit = fraction != null && i < lit
            val pos = (i + 1).toFloat() / count.toFloat()
            val color: Color = if (invertLowZone) {
                when {
                    pos <= 0.20f -> if (isLit) colors.ledRed else colors.ledRedDim
                    pos <= 0.40f -> if (isLit) colors.ledAmber else colors.ledAmberDim
                    else -> if (isLit) colors.ledGreen else colors.ledGreenDim
                }
            } else {
                when {
                    pos > 0.80f -> if (isLit) colors.ledRed else colors.ledRedDim
                    pos > 0.60f -> if (isLit) colors.ledAmber else colors.ledAmberDim
                    else -> if (isLit) colors.ledGreen else colors.ledGreenDim
                }
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (segW + gap), 0f),
                size = Size(segW, size.height),
                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
            )
        }
    }
}
