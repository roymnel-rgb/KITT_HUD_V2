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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.data.local.FuelPriceRecordEntity
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.RefuelDetectionPrompt
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.economy.FuelEconomyRepository
import com.kitt.hud.engine.economy.FuelEconomySummary
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.theme.LocalKittColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.kitt.hud.engine.economy.GasPriceTracker
import com.kitt.hud.engine.economy.PricePoint

@Composable
fun EconomyScreen(
    settings: CockpitSettings,
    telemetry: VehicleTelemetry,
    summary: FuelEconomySummary,
    entries: List<FuelEntryEntity>,
    priceHistory: List<FuelPriceRecordEntity>,
    refuelPrompt: RefuelDetectionPrompt?,
    onLogFillUp: (gallons: Double, pricePerGal: Double, upsidePerGal: Double, tripMiles: Double?, autoDetected: Boolean) -> Unit,
    onConfirmCashback: (FuelEntryEntity, Double) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onDismissRefuelPrompt: () -> Unit,
    onOpenMenu: () -> Unit,
    onLogObservedPrice: (Double) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }

    val estRefillGal = FuelEconomyRepository.estimateRefillGallons(
        telemetry.fuelLevelPct,
        settings.fuelTankCapacityGallons
    )
    val estRefillCost = if (estRefillGal != null && summary.latestKnownPricePerGallon != null) {
        estRefillGal * summary.latestKnownPricePerGallon
    } else null

    var gallonsText by remember(refuelPrompt) {
        mutableStateOf(
            refuelPrompt?.let { String.format(Locale.US, "%.2f", it.estimatedGallonsAdded) } ?: ""
        )
    }
    var priceText by remember(summary.latestKnownPricePerGallon) {
        mutableStateOf(
            summary.latestKnownPricePerGallon?.let { String.format(Locale.US, "%.3f", it) } ?: ""
        )
    }
    var upsideText by remember { mutableStateOf("") }
    var tripMilesText by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(16.dp)
            .testTag("economy_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "K.I.T.T. ECONOMY — FUEL & UPSIDE ACCOUNTING",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.labelAmber
                )
                Text(
                    text = "${settings.defaultStationName} • ${settings.defaultStationAddress} • ${settings.defaultFuelGrade} • ${settings.fuelTankCapacityGallons} US GAL TANK",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }
            Text(
                text = "AVG MPG: ${summary.averageMpg?.let { String.format(Locale.US, "%.1f", it) } ?: "---"}",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.ledGreen
            )
        }

        // Auto-detected refueling banner (only appears when real OBD fuel level jumps significantly)
        if (refuelPrompt != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.ledAmberDim, RoundedCornerShape(8.dp))
                    .border(1.dp, colors.labelAmber, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "POTENTIAL REFUELING DETECTED: %.0f%% -> %.0f%% (~%.1f gal). Enter actual price to log.",
                        refuelPrompt.previousFuelPct,
                        refuelPrompt.newFuelPct,
                        refuelPrompt.estimatedGallonsAdded
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.labelAmber,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onDismissRefuelPrompt) {
                    Text("DISMISS", color = colors.textPrimary)
                }
            }
        }

        // Top 5 KPI cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            EconomyKpi(
                label = "EST REFILL",
                primary = estRefillGal?.let { String.format(Locale.US, "%.1f GAL", it) } ?: "---",
                secondary = estRefillCost?.let { String.format(Locale.US, "EST $%.2f", it) } ?: "PRICE ---",
                modifier = Modifier.weight(1f)
            )
            EconomyKpi(
                label = "MONTH GROSS / NET",
                primary = String.format(Locale.US, "$%.2f", summary.monthlyGrossSpend),
                secondary = String.format(Locale.US, "NET $%.2f", summary.monthlyNetSpend),
                modifier = Modifier.weight(1f)
            )
            EconomyKpi(
                label = "YEAR GROSS / NET",
                primary = String.format(Locale.US, "$%.2f", summary.annualGrossSpend),
                secondary = String.format(Locale.US, "NET $%.2f", summary.annualNetSpend),
                modifier = Modifier.weight(1f)
            )
            EconomyKpi(
                label = "UPSIDE EXPECTED",
                primary = String.format(Locale.US, "$%.2f", summary.totalExpectedCashback),
                secondary = "PENDING + CONF",
                modifier = Modifier.weight(1f)
            )
            EconomyKpi(
                label = "UPSIDE CONFIRMED",
                primary = String.format(Locale.US, "$%.2f", summary.totalConfirmedCashback),
                secondary = String.format(Locale.US, "%.1f GAL YTD", summary.totalGallonsYear),
                accentGreen = true,
                modifier = Modifier.weight(1f)
            )
        }

        // Two-pane body: Manual Fill-Up Form (Left) + Ledger & Price History (Right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left: Manual Entry (never fabricates prices or Upside offers)
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(10.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "LOG FILL-UP (MANUAL VERIFIED ENTRY)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.labelAmber
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FuelInput(
                        label = "Gallons",
                        value = gallonsText,
                        onValueChange = { gallonsText = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("economy_gallons_input")
                    )
                    FuelInput(
                        label = "$/Gal (87)",
                        value = priceText,
                        onValueChange = { priceText = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("economy_price_input")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FuelInput(
                        label = "Upside $/Gal",
                        value = upsideText,
                        onValueChange = { upsideText = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("economy_upside_input")
                    )
                    FuelInput(
                        label = "Trip Miles (opt)",
                        value = tripMilesText,
                        onValueChange = { tripMilesText = it },
                        modifier = Modifier.weight(1f)
                    )
                }
                Button(
                    onClick = {
                        val gal = gallonsText.toDoubleOrNull()
                        val price = priceText.toDoubleOrNull()
                        val upside = upsideText.toDoubleOrNull() ?: 0.0
                        val miles = tripMilesText.toDoubleOrNull()
                        if (gal != null && gal > 0.0 && price != null && price > 0.0) {
                            onLogFillUp(gal, price, upside, miles, refuelPrompt != null)
                            gallonsText = ""
                            upsideText = ""
                            tripMilesText = ""
                            if (refuelPrompt != null) onDismissRefuelPrompt()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("economy_log_fillup_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.LocalGasStation,
                        contentDescription = "Save fill-up record",
                        tint = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    Text("RECORD FILL-UP", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                }
                // ---- Price tracker for the regular station (manual and fill-up observations only) ----
                val trackedPrices = remember(priceHistory, settings.defaultStationName, settings.defaultFuelGrade) {
                    priceHistory
                        .filter { it.stationName == settings.defaultStationName && it.fuelGrade == settings.defaultFuelGrade }
                        .map { PricePoint(it.timestampMs, it.pricePerGallon) }
                }
                val lastUpside = entries.firstOrNull { it.expectedCashbackPerGallon > 0.0 }?.expectedCashbackPerGallon ?: 0.0
                val trend = remember(trackedPrices, settings.gasPriceAlertPerGal, lastUpside) {
                    GasPriceTracker.analyze(trackedPrices, System.currentTimeMillis(), settings.gasPriceAlertPerGal, lastUpside)
                }
                var observedText by remember { mutableStateOf("") }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background, RoundedCornerShape(8.dp))
                        .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                        .testTag("economy_price_tracker"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "${settings.defaultStationName.uppercase(Locale.US)} ${settings.defaultFuelGrade.uppercase(Locale.US)} PRICE",
                        style = MaterialTheme.typography.labelLarge, color = colors.labelAmber
                    )
                    val latest = trend.latest
                    if (latest == null) {
                        Text("No price logged yet. Log what the pump shows when you pass.", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
                    } else {
                        val change = trend.changeFromPrevious
                        Text(
                            String.format(Locale.US, "$%.3f", latest.pricePerGal) +
                                (change?.let { String.format(Locale.US, "  %s$%.2f", if (it > 0) "▲" else if (it < 0) "▼" else "=", Math.abs(it)) } ?: ""),
                            style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary,
                            modifier = Modifier.testTag("economy_price_latest")
                        )
                        Text(
                            "LOGGED ${dateFmt.format(latest.timestampMs)}" +
                                (trend.low30d?.let { lo -> trend.high30d?.let { hi -> String.format(Locale.US, " • 30D $%.2f–$%.2f", lo, hi) } } ?: ""),
                            style = MaterialTheme.typography.labelSmall, color = colors.textMuted
                        )
                        trend.netAfterUpside?.let {
                            Text(String.format(Locale.US, "NET AFTER UPSIDE ≈ $%.3f/gal", it), style = MaterialTheme.typography.labelSmall, color = colors.ledGreen)
                        }
                        if (trend.belowAlertThreshold) {
                            Text("PRICE BELOW YOUR ALERT LEVEL — GOOD TIME TO FILL UP", style = MaterialTheme.typography.labelSmall, color = colors.ledGreen,
                                modifier = Modifier.testTag("economy_price_alert"))
                        }
                        if (trend.sparkline.size >= 2) {
                            val lo = trend.sparkline.min(); val hi = trend.sparkline.max()
                            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(34.dp)) {
                                val span = (hi - lo).coerceAtLeast(0.01)
                                val path = androidx.compose.ui.graphics.Path()
                                trend.sparkline.forEachIndexed { i, v ->
                                    val x = size.width * i / (trend.sparkline.size - 1)
                                    val y = size.height - ((v - lo) / span).toFloat() * size.height
                                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                }
                                drawPath(path, colors.labelAmber, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(
                            value = observedText,
                            onValueChange = { observedText = it },
                            label = { Text("Price seen $/gal") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("economy_observed_price_input")
                        )
                        Button(
                            onClick = {
                                observedText.toDoubleOrNull()?.takeIf { it in 0.5..15.0 }?.let { onLogObservedPrice(it); observedText = "" }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                            modifier = Modifier.testTag("economy_log_price_button")
                        ) { Text("LOG", color = colors.textPrimary) }
                    }
                }
                Text(
                    text = "Live station prices are never fabricated. Free regional averages (e.g. EIA weekly US/PADD 1C) cannot replace exact Carrollton BP pump receipts; manual entry keeps your ledger exact.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }

            // Right: Fuel Ledger + Cashback Confirmation
            Column(
                modifier = Modifier
                    .weight(1.25f)
                    .fillMaxHeight()
                    .background(colors.panelSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = "FUEL & UPSIDE LEDGER (${entries.size} ENTRIES • ${priceHistory.size} PRICE LOGS)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.labelAmber
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (entries.isEmpty()) {
                    Text(
                        text = "No fill-ups recorded yet. Log your next BP Carrollton fill-up to track gross vs net cost, Upside confirmation, and real Explorer MPG.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(entries, key = { it.id }) { item ->
                            val expectedCb = item.gallons * item.expectedCashbackPerGallon
                            val netCost = item.grossCost - if (item.cashbackConfirmed) item.confirmedCashbackTotal else 0.0
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.background, RoundedCornerShape(8.dp))
                                    .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%s • %.2f gal @ $%.3f = $%.2f",
                                            dateFmt.format(Date(item.timestampMs)),
                                            item.gallons,
                                            item.pricePerGallon,
                                            item.grossCost
                                        ),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "NET: $%.2f • UPSIDE EXP $%.2f / CONF $%.2f%s",
                                            netCost,
                                            expectedCb,
                                            item.confirmedCashbackTotal,
                                            item.tripMilesSinceLastFill?.let { m ->
                                                String.format(Locale.US, " • %.1f MPG", m / item.gallons)
                                            } ?: ""
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (item.cashbackConfirmed) colors.ledGreen else colors.labelAmber
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!item.cashbackConfirmed && expectedCb > 0.0) {
                                        IconButton(onClick = { onConfirmCashback(item, expectedCb) }) {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = "Confirm Upside cashback received",
                                                tint = colors.ledGreen
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onDeleteEntry(item.id) }) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Delete fuel entry",
                                            tint = colors.textMuted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HamburgerMenuButton(onClick = onOpenMenu)
            Text(
                text = "FUEL LEVEL: ${telemetry.fuelLevelPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---"} • TANK: ${settings.fuelTankCapacityGallons} US GAL",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textMuted
            )
        }
    }
}

@Composable
private fun EconomyKpi(
    label: String,
    primary: String,
    secondary: String,
    modifier: Modifier = Modifier,
    accentGreen: Boolean = false
) {
    val colors = LocalKittColors.current
    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(8.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
            .padding(8.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = colors.labelAmber, maxLines = 1)
        Text(
            text = primary,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = if (accentGreen) colors.ledGreen else colors.textPrimary,
            maxLines = 1
        )
        Text(text = secondary, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 1)
    }
}

@Composable
private fun FuelInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            focusedBorderColor = colors.labelAmber,
            unfocusedBorderColor = colors.panelBorderBright
        ),
        modifier = modifier
    )
}
