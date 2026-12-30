package com.kitt.hud.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.data.local.FuelPriceRecordEntity
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.RefuelDetectionPrompt
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.economy.FillUpMath
import com.kitt.hud.engine.economy.FuelEconomyRepository
import com.kitt.hud.engine.economy.FuelEconomySummary
import com.kitt.hud.engine.economy.GasPriceTracker
import com.kitt.hud.engine.economy.PricePoint
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.theme.LocalKittColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ECONOMY, simplified around one job: knowing what gas really costs Roy.
 *
 * Main view is glance-only — last fill-up net after Upside, MPG, cost per mile,
 * last-30-days spend and total Upside earned — plus one big RECORD FILL-UP
 * button. Tapping it opens a short sheet prefilled from OBD (detected refuel /
 * fuel level) and the last fill-up (price, Upside rate at his BP); any two of
 * gallons / price / total paid derives the third. The ledger and price tracker
 * live collapsed under HISTORY so they never clutter the glance view.
 */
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
    var showRecord by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    if (showRecord) {
        RecordFillUpSheet(
            settings = settings,
            telemetry = telemetry,
            summary = summary,
            refuelPrompt = refuelPrompt,
            onCancel = { showRecord = false },
            onSave = { gallons, price, upside, miles ->
                onLogFillUp(gallons, price, upside, miles, refuelPrompt != null)
                if (refuelPrompt != null) onDismissRefuelPrompt()
                showRecord = false
            },
            modifier = modifier
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(16.dp)
            .testTag("economy_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "K.I.T.T. ECONOMY",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelAmber
                )
                Text(
                    text = "${settings.defaultStationName} • ${settings.defaultFuelGrade} • FUEL " +
                        (telemetry.fuelLevelPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---"),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textMuted
                )
            }
            summary.latestKnownPricePerGallon?.let { price ->
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale.US, "$%.3f/gal", price),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary
                    )
                    if (summary.lastUpsidePerGallon > 0.0) {
                        Text(
                            text = String.format(
                                Locale.US, "NET AFTER UPSIDE $%.3f",
                                (price - summary.lastUpsidePerGallon).coerceAtLeast(0.0)
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.ledGreen
                        )
                    }
                }
            }
        }

        // Auto-detected refueling banner — one tap goes straight to the prefilled sheet.
        if (refuelPrompt != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.ledAmberDim, RoundedCornerShape(8.dp))
                    .border(1.dp, colors.labelAmber, RoundedCornerShape(8.dp))
                    .clickable { showRecord = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "REFUEL DETECTED: %.0f%% -> %.0f%% (~%.1f gal). Tap to record it.",
                        refuelPrompt.previousFuelPct,
                        refuelPrompt.newFuelPct,
                        refuelPrompt.estimatedGallonsAdded
                    ),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelAmber,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onDismissRefuelPrompt) {
                    Text("DISMISS", color = colors.textPrimary)
                }
            }
        }

        // Glance cards: what gas costs, at dash distance.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlanceCard(
                label = "LAST FILL-UP (NET)",
                primary = summary.lastFillNetCost?.let { String.format(Locale.US, "$%.2f", it) } ?: "---",
                secondary = if (summary.lastFillGrossCost != null) {
                    String.format(
                        Locale.US, "$%.2f - $%.2f UPSIDE",
                        summary.lastFillGrossCost, summary.lastFillCashback ?: 0.0
                    )
                } else "NO FILL-UPS YET",
                modifier = Modifier.weight(1.2f)
            )
            GlanceCard(
                label = "MPG",
                primary = (summary.lastMpg ?: summary.averageMpg)
                    ?.let { String.format(Locale.US, "%.1f", it) } ?: "---",
                secondary = when {
                    summary.lastMpg != null -> "SINCE LAST FILL"
                    summary.averageMpg != null -> "AVERAGE"
                    summary.fillUpCount < 2 -> "AFTER 2ND FILL-UP"
                    else -> "ADD MILES TO SEE"
                },
                modifier = Modifier.weight(1f)
            )
            GlanceCard(
                label = "COST / MILE",
                primary = (summary.lastNetCostPerMile ?: summary.averageNetCostPerMile)
                    ?.let { String.format(Locale.US, "%.1f¢", it * 100.0) } ?: "---",
                secondary = "NET AFTER UPSIDE",
                modifier = Modifier.weight(1f)
            )
            GlanceCard(
                label = "LAST 30 DAYS",
                primary = String.format(Locale.US, "$%.2f", summary.last30NetSpend),
                secondary = String.format(
                    Locale.US, "THIS MONTH $%.2f NET", summary.monthlyNetAfterUpside
                ),
                modifier = Modifier.weight(1.1f)
            )
            GlanceCard(
                label = "UPSIDE EARNED",
                primary = String.format(Locale.US, "$%.2f", summary.totalUpsideEarned),
                secondary = if (summary.totalUpsidePending > 0.005) {
                    String.format(Locale.US, "$%.2f PENDING", summary.totalUpsidePending)
                } else "ALL CONFIRMED",
                accentGreen = true,
                modifier = Modifier.weight(1.1f)
            )
        }

        // The one big tap.
        Button(
            onClick = { showRecord = true },
            colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(76.dp)
                .testTag("economy_log_fillup_button")
        ) {
            Icon(
                imageVector = Icons.Filled.LocalGasStation,
                contentDescription = "Record fill-up",
                tint = colors.textPrimary
            )
            Spacer(modifier = Modifier.padding(horizontal = 6.dp))
            Text(
                text = if (refuelPrompt != null) {
                    String.format(Locale.US, "RECORD FILL-UP  (~%.1f GAL DETECTED)", refuelPrompt.estimatedGallonsAdded)
                } else "RECORD FILL-UP",
                color = colors.textPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        if (entries.isEmpty()) {
            Text(
                text = "Tap RECORD FILL-UP at the pump. Gallons, price and your Upside rate are remembered for next time.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )
        }

        // Ledger + price tracker: secondary, collapsed by default.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showHistory = !showHistory }
                .padding(vertical = 4.dp)
                .testTag("economy_history_toggle"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "HISTORY (${entries.size} FILL-UPS)",
                style = MaterialTheme.typography.labelLarge,
                color = colors.labelAmber
            )
            Text(
                text = if (showHistory) "HIDE ▲" else "SHOW ▼",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textMuted
            )
        }

        if (showHistory) {
            HistorySection(
                settings = settings,
                summary = summary,
                entries = entries,
                priceHistory = priceHistory,
                onConfirmCashback = onConfirmCashback,
                onDeleteEntry = onDeleteEntry,
                onLogObservedPrice = onLogObservedPrice,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HamburgerMenuButton(onClick = onOpenMenu)
            Text(
                text = "${settings.defaultStationName} • ${settings.defaultStationAddress}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textMuted
            )
        }
    }
}

@Composable
private fun RecordFillUpSheet(
    settings: CockpitSettings,
    telemetry: VehicleTelemetry,
    summary: FuelEconomySummary,
    refuelPrompt: RefuelDetectionPrompt?,
    onCancel: () -> Unit,
    onSave: (gallons: Double, pricePerGal: Double, upsidePerGal: Double, tripMiles: Double?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    // Prefills: OBD first (detected refuel, else gallons-to-full from fuel level),
    // then last fill-up's gallons. Price and Upside rate are remembered.
    val prefillGallons = remember(refuelPrompt, telemetry.fuelLevelPct, summary.lastFillGallons) {
        refuelPrompt?.estimatedGallonsAdded
            ?: telemetry.fuelLevelPct?.takeIf { it <= 90.0 }?.let {
                FuelEconomyRepository.estimateRefillGallons(it, settings.fuelTankCapacityGallons)
            }
            ?: summary.lastFillGallons
    }
    var gallonsText by remember(prefillGallons) {
        mutableStateOf(prefillGallons?.let { String.format(Locale.US, "%.2f", it) } ?: "")
    }
    var priceText by remember(summary.latestKnownPricePerGallon) {
        mutableStateOf(summary.latestKnownPricePerGallon?.let { String.format(Locale.US, "%.3f", it) } ?: "")
    }
    var totalText by remember { mutableStateOf("") }
    var upsideCentsText by remember(summary.lastUpsidePerGallon) {
        mutableStateOf(
            if (summary.lastUpsidePerGallon > 0.0) {
                String.format(Locale.US, "%.0f", summary.lastUpsidePerGallon * 100.0)
            } else ""
        )
    }
    var tripMilesText by remember { mutableStateOf("") }

    val upsidePerGal = (upsideCentsText.toDoubleOrNull() ?: 0.0) / 100.0
    val resolved = FillUpMath.resolve(
        gallons = gallonsText.toDoubleOrNull(),
        pricePerGallon = priceText.toDoubleOrNull(),
        totalPaid = totalText.toDoubleOrNull(),
        upsidePerGallon = upsidePerGal
    )
    val tripMiles = tripMilesText.toDoubleOrNull()
    val previewMpg = resolved?.mpg(tripMiles, hasPreviousFillUp = summary.fillUpCount >= 1)
    val previewCpm = resolved?.netCostPerMile(tripMiles, hasPreviousFillUp = summary.fillUpCount >= 1)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(16.dp)
            .testTag("economy_record_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "RECORD FILL-UP — ${settings.defaultStationName.uppercase(Locale.US)}",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.labelAmber
        )
        Text(
            text = "Check the numbers from the pump — any two of gallons, price and total fills in the third.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FuelInput(
                label = "Gallons",
                value = gallonsText,
                onValueChange = { gallonsText = it },
                modifier = Modifier.weight(1f).testTag("economy_gallons_input")
            )
            FuelInput(
                label = "Total paid $",
                value = totalText,
                onValueChange = { totalText = it },
                modifier = Modifier.weight(1f).testTag("economy_total_input")
            )
            FuelInput(
                label = "Price $/gal",
                value = priceText,
                onValueChange = { priceText = it },
                modifier = Modifier.weight(1f).testTag("economy_price_input")
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FuelInput(
                label = "Upside ¢/gal",
                value = upsideCentsText,
                onValueChange = { upsideCentsText = it },
                modifier = Modifier.weight(1f).testTag("economy_upside_input")
            )
            FuelInput(
                label = "Miles since last fill (opt)",
                value = tripMilesText,
                onValueChange = { tripMilesText = it },
                modifier = Modifier.weight(1f).testTag("economy_trip_miles_input")
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.panelSurface, RoundedCornerShape(8.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text("YOU REALLY PAY", style = MaterialTheme.typography.labelMedium, color = colors.labelAmber)
                Text(
                    text = resolved?.let { String.format(Locale.US, "$%.2f NET", it.netCost) } ?: "---",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = colors.ledGreen,
                    modifier = Modifier.testTag("economy_net_preview")
                )
                Text(
                    text = resolved?.let {
                        String.format(
                            Locale.US, "$%.2f - $%.2f UPSIDE",
                            it.totalPaid, it.cashbackTotal
                        ) + (previewMpg?.let { mpg -> String.format(Locale.US, " • %.1f MPG", mpg) } ?: "") +
                            (previewCpm?.let { cpm -> String.format(Locale.US, " • %.1f¢/MI", cpm * 100.0) } ?: "")
                    } ?: "ENTER ANY TWO NUMBERS",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textMuted
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
                    .testTag("economy_record_cancel")
            ) {
                Text("CANCEL", color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = {
                    resolved?.let {
                        onSave(it.gallons, it.pricePerGallon, it.upsidePerGallon, tripMiles)
                    }
                },
                enabled = resolved != null,
                colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(2f)
                    .height(64.dp)
                    .testTag("economy_save_fillup_button")
            ) {
                Text(
                    text = resolved?.let { String.format(Locale.US, "SAVE — $%.2f NET", it.netCost) }
                        ?: "SAVE FILL-UP",
                    color = colors.textPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

@Composable
private fun HistorySection(
    settings: CockpitSettings,
    summary: FuelEconomySummary,
    entries: List<FuelEntryEntity>,
    priceHistory: List<FuelPriceRecordEntity>,
    onConfirmCashback: (FuelEntryEntity, Double) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onLogObservedPrice: (Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }
    var observedText by remember { mutableStateOf("") }

    val trackedPrices = remember(priceHistory, settings.defaultStationName, settings.defaultFuelGrade) {
        priceHistory
            .filter { it.stationName == settings.defaultStationName && it.fuelGrade == settings.defaultFuelGrade }
            .map { PricePoint(it.timestampMs, it.pricePerGallon) }
    }
    val trend = remember(trackedPrices, settings.gasPriceAlertPerGal, summary.lastUpsidePerGallon) {
        GasPriceTracker.analyze(
            trackedPrices, System.currentTimeMillis(),
            settings.gasPriceAlertPerGal, summary.lastUpsidePerGallon
        )
    }

    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(10.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Compact price tracker (manual observations only — never fabricated).
        Row(
            modifier = Modifier.fillMaxWidth().testTag("economy_price_tracker"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1.4f)) {
                Text(
                    "${settings.defaultStationName.uppercase(Locale.US)} ${settings.defaultFuelGrade.uppercase(Locale.US)} PRICE",
                    style = MaterialTheme.typography.labelLarge, color = colors.labelAmber
                )
                val latest = trend.latest
                if (latest == null) {
                    Text(
                        "No price logged yet.",
                        style = MaterialTheme.typography.labelMedium, color = colors.textMuted
                    )
                } else {
                    Text(
                        String.format(Locale.US, "$%.3f", latest.pricePerGal) +
                            (trend.netAfterUpside?.let { String.format(Locale.US, "  NET $%.3f AFTER UPSIDE", it) } ?: "") +
                            (trend.low30d?.let { lo ->
                                trend.high30d?.let { hi -> String.format(Locale.US, "  • 30D $%.2f–$%.2f", lo, hi) }
                            } ?: ""),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                        modifier = Modifier.testTag("economy_price_latest")
                    )
                    if (trend.belowAlertThreshold) {
                        Text(
                            "BELOW YOUR ALERT LEVEL — GOOD TIME TO FILL UP",
                            style = MaterialTheme.typography.labelMedium, color = colors.ledGreen,
                            modifier = Modifier.testTag("economy_price_alert")
                        )
                    }
                }
            }
            FuelInput(
                label = "Price seen $/gal",
                value = observedText,
                onValueChange = { observedText = it },
                modifier = Modifier.weight(1f).testTag("economy_observed_price_input")
            )
            Button(
                onClick = {
                    observedText.toDoubleOrNull()?.takeIf { it in 0.5..15.0 }
                        ?.let { onLogObservedPrice(it); observedText = "" }
                },
                colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                modifier = Modifier.testTag("economy_log_price_button")
            ) { Text("LOG", color = colors.textPrimary) }
        }

        if (entries.isEmpty()) {
            Text(
                text = "No fill-ups recorded yet.",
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
                    val netCost = FillUpMath.netCost(item)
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
                                        if (m > 10.0 && item.gallons > 0.5) {
                                            String.format(Locale.US, " • %.1f MPG", m / item.gallons)
                                        } else ""
                                    } ?: ""
                                ),
                                style = MaterialTheme.typography.labelMedium,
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

@Composable
private fun GlanceCard(
    label: String,
    primary: String,
    secondary: String,
    modifier: Modifier = Modifier,
    accentGreen: Boolean = false
) {
    val colors = LocalKittColors.current
    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(10.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.labelAmber, maxLines = 1)
        Text(
            text = primary,
            fontSize = 30.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (accentGreen) colors.ledGreen else colors.textPrimary,
            maxLines = 1
        )
        Text(text = secondary, style = MaterialTheme.typography.labelMedium, color = colors.textMuted, maxLines = 1)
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
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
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
