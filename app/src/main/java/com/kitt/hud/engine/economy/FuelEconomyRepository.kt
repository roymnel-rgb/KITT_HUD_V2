package com.kitt.hud.engine.economy

import com.kitt.hud.data.local.FuelDao
import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.data.local.FuelPriceRecordEntity
import kotlinx.coroutines.flow.Flow
import java.util.Calendar

data class FuelEconomySummary(
    val monthlyGrossSpend: Double = 0.0,
    /** Net of confirmed cashback only (legacy accounting). */
    val monthlyNetSpend: Double = 0.0,
    val annualGrossSpend: Double = 0.0,
    val annualNetSpend: Double = 0.0,
    val totalExpectedCashback: Double = 0.0,
    val totalConfirmedCashback: Double = 0.0,
    val averageMpg: Double? = null,
    val latestKnownPricePerGallon: Double? = null,
    val totalGallonsYear: Double = 0.0,
    // --- One-tap glance figures (net = gross minus Upside, expected until confirmed) ---
    /** This calendar month, net after Upside. */
    val monthlyNetAfterUpside: Double = 0.0,
    val last30GrossSpend: Double = 0.0,
    val last30NetSpend: Double = 0.0,
    /** All-time Upside earned: confirmed + still-pending expected. */
    val totalUpsideEarned: Double = 0.0,
    val totalUpsidePending: Double = 0.0,
    val lastFillGrossCost: Double? = null,
    val lastFillNetCost: Double? = null,
    val lastFillCashback: Double? = null,
    val lastFillGallons: Double? = null,
    /** MPG on the most recent fill-up; null for the first fill-up / no miles logged. */
    val lastMpg: Double? = null,
    val lastNetCostPerMile: Double? = null,
    val averageNetCostPerMile: Double? = null,
    /** Remembered Upside rate from the last fill-up that had one ($/gal). */
    val lastUpsidePerGallon: Double = 0.0,
    val fillUpCount: Int = 0
)

class FuelEconomyRepository(private val fuelDao: FuelDao) {

    val fuelEntries: Flow<List<FuelEntryEntity>> = fuelDao.observeFuelEntries()
    val priceHistory: Flow<List<FuelPriceRecordEntity>> = fuelDao.observePriceHistory()

    suspend fun logFillUp(
        stationName: String,
        stationAddress: String,
        fuelGrade: String,
        gallons: Double,
        pricePerGallon: Double,
        expectedCashbackPerGallon: Double,
        tripMiles: Double?,
        autoDetected: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val gross = gallons * pricePerGallon
        fuelDao.insertFuelEntry(
            FuelEntryEntity(
                timestampMs = now,
                stationName = stationName,
                stationAddress = stationAddress,
                fuelGrade = fuelGrade,
                gallons = gallons,
                pricePerGallon = pricePerGallon,
                grossCost = gross,
                expectedCashbackPerGallon = expectedCashbackPerGallon,
                confirmedCashbackTotal = 0.0,
                cashbackConfirmed = false,
                tripMilesSinceLastFill = tripMiles,
                autoDetected = autoDetected
            )
        )
        fuelDao.insertPriceRecord(
            FuelPriceRecordEntity(
                timestampMs = now,
                stationName = stationName,
                fuelGrade = fuelGrade,
                pricePerGallon = pricePerGallon,
                source = "MANUAL ENTRY"
            )
        )
    }

    suspend fun confirmCashback(entry: FuelEntryEntity, confirmedAmount: Double) {
        fuelDao.updateFuelEntry(
            entry.copy(
                confirmedCashbackTotal = confirmedAmount.coerceAtLeast(0.0),
                cashbackConfirmed = true
            )
        )
    }

    suspend fun recordObservedPrice(stationName: String, fuelGrade: String, pricePerGallon: Double) {
        fuelDao.insertPriceRecord(
            FuelPriceRecordEntity(
                timestampMs = System.currentTimeMillis(),
                stationName = stationName,
                fuelGrade = fuelGrade,
                pricePerGallon = pricePerGallon,
                source = "MANUAL OBSERVATION"
            )
        )
    }

    suspend fun deleteFuelEntry(id: Long) {
        fuelDao.deleteFuelEntryById(id)
    }

    companion object {
        fun computeSummary(
            entries: List<FuelEntryEntity>,
            prices: List<FuelPriceRecordEntity>,
            nowMs: Long = System.currentTimeMillis()
        ): FuelEconomySummary {
            val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
            val currentYear = calNow.get(Calendar.YEAR)
            val currentMonth = calNow.get(Calendar.MONTH)

            var monthlyGross = 0.0
            var monthlyConfirmedCb = 0.0
            var monthlyEffectiveCb = 0.0
            var annualGross = 0.0
            var annualConfirmedCb = 0.0
            var totalExpectedCb = 0.0
            var totalConfirmedCb = 0.0
            var totalGallonsYear = 0.0
            var last30Gross = 0.0
            var last30EffectiveCb = 0.0
            val last30CutoffMs = nowMs - 30L * 86_400_000L

            val mpgSamples = mutableListOf<Double>()
            var eligibleNetTotal = 0.0
            var eligibleMilesTotal = 0.0

            val sortedDesc = entries.sortedByDescending { it.timestampMs }
            for (e in entries) {
                val cal = Calendar.getInstance().apply { timeInMillis = e.timestampMs }
                val expectedTotal = e.gallons * e.expectedCashbackPerGallon
                totalExpectedCb += expectedTotal
                val confirmed = if (e.cashbackConfirmed) e.confirmedCashbackTotal else 0.0
                totalConfirmedCb += confirmed
                val effectiveCb = FillUpMath.effectiveCashback(e)

                if (e.timestampMs >= last30CutoffMs) {
                    last30Gross += e.grossCost
                    last30EffectiveCb += effectiveCb
                }
                if (cal.get(Calendar.YEAR) == currentYear) {
                    annualGross += e.grossCost
                    annualConfirmedCb += confirmed
                    totalGallonsYear += e.gallons
                    if (cal.get(Calendar.MONTH) == currentMonth) {
                        monthlyGross += e.grossCost
                        monthlyConfirmedCb += confirmed
                        monthlyEffectiveCb += effectiveCb
                    }
                }
                val miles = e.tripMilesSinceLastFill
                if (miles != null && miles > 10.0 && e.gallons > 0.5) {
                    mpgSamples.add(miles / e.gallons)
                    eligibleNetTotal += FillUpMath.netCost(e)
                    eligibleMilesTotal += miles
                }
            }

            val latestPrice = prices.firstOrNull()?.pricePerGallon ?: sortedDesc.firstOrNull()?.pricePerGallon
            val avgMpg = mpgSamples.takeIf { it.isNotEmpty() }?.average()

            // Most recent fill-up glance figures. MPG/cost-per-mile need a previous
            // fill-up to measure against, so a lone first entry reports neither.
            val last = sortedDesc.firstOrNull()
            val lastMiles = last?.tripMilesSinceLastFill
            val lastMpg = if (sortedDesc.size >= 2 && last != null &&
                lastMiles != null && lastMiles > 10.0 && last.gallons > 0.5
            ) lastMiles / last.gallons else null
            val pendingCb = sortedDesc.filter { !it.cashbackConfirmed }
                .sumOf { it.gallons * it.expectedCashbackPerGallon }

            return FuelEconomySummary(
                monthlyGrossSpend = monthlyGross,
                monthlyNetSpend = (monthlyGross - monthlyConfirmedCb).coerceAtLeast(0.0),
                annualGrossSpend = annualGross,
                annualNetSpend = (annualGross - annualConfirmedCb).coerceAtLeast(0.0),
                totalExpectedCashback = totalExpectedCb,
                totalConfirmedCashback = totalConfirmedCb,
                averageMpg = avgMpg,
                latestKnownPricePerGallon = latestPrice,
                totalGallonsYear = totalGallonsYear,
                monthlyNetAfterUpside = (monthlyGross - monthlyEffectiveCb).coerceAtLeast(0.0),
                last30GrossSpend = last30Gross,
                last30NetSpend = (last30Gross - last30EffectiveCb).coerceAtLeast(0.0),
                totalUpsideEarned = totalConfirmedCb + pendingCb,
                totalUpsidePending = pendingCb,
                lastFillGrossCost = last?.grossCost,
                lastFillNetCost = last?.let { FillUpMath.netCost(it) },
                lastFillCashback = last?.let { FillUpMath.effectiveCashback(it) },
                lastFillGallons = last?.gallons,
                lastMpg = lastMpg,
                lastNetCostPerMile = if (lastMpg != null && last != null && lastMiles != null && lastMiles > 0.0) {
                    FillUpMath.netCost(last) / lastMiles
                } else null,
                averageNetCostPerMile = if (eligibleMilesTotal > 0.0) {
                    eligibleNetTotal / eligibleMilesTotal
                } else null,
                lastUpsidePerGallon = FillUpMath.lastUpsidePerGallon(entries),
                fillUpCount = entries.size
            )
        }

        fun estimateRefillGallons(fuelLevelPct: Double?, tankCapacityGallons: Double): Double? {
            val pct = fuelLevelPct ?: return null
            return ((100.0 - pct.coerceIn(0.0, 100.0)) / 100.0) * tankCapacityGallons
        }
    }
}
