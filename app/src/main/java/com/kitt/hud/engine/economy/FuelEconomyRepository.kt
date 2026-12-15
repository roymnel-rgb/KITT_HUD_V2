package com.kitt.hud.engine.economy

import com.kitt.hud.data.local.FuelDao
import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.data.local.FuelPriceRecordEntity
import kotlinx.coroutines.flow.Flow
import java.util.Calendar

data class FuelEconomySummary(
    val monthlyGrossSpend: Double = 0.0,
    val monthlyNetSpend: Double = 0.0,
    val annualGrossSpend: Double = 0.0,
    val annualNetSpend: Double = 0.0,
    val totalExpectedCashback: Double = 0.0,
    val totalConfirmedCashback: Double = 0.0,
    val averageMpg: Double? = null,
    val latestKnownPricePerGallon: Double? = null,
    val totalGallonsYear: Double = 0.0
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
            var annualGross = 0.0
            var annualConfirmedCb = 0.0
            var totalExpectedCb = 0.0
            var totalConfirmedCb = 0.0
            var totalGallonsYear = 0.0

            val mpgSamples = mutableListOf<Double>()

            for (e in entries) {
                val cal = Calendar.getInstance().apply { timeInMillis = e.timestampMs }
                val expectedTotal = e.gallons * e.expectedCashbackPerGallon
                totalExpectedCb += expectedTotal
                val confirmed = if (e.cashbackConfirmed) e.confirmedCashbackTotal else 0.0
                totalConfirmedCb += confirmed

                if (cal.get(Calendar.YEAR) == currentYear) {
                    annualGross += e.grossCost
                    annualConfirmedCb += confirmed
                    totalGallonsYear += e.gallons
                    if (cal.get(Calendar.MONTH) == currentMonth) {
                        monthlyGross += e.grossCost
                        monthlyConfirmedCb += confirmed
                    }
                }
                val miles = e.tripMilesSinceLastFill
                if (miles != null && miles > 10.0 && e.gallons > 0.5) {
                    mpgSamples.add(miles / e.gallons)
                }
            }

            val latestPrice = prices.firstOrNull()?.pricePerGallon ?: entries.firstOrNull()?.pricePerGallon
            val avgMpg = mpgSamples.takeIf { it.isNotEmpty() }?.average()

            return FuelEconomySummary(
                monthlyGrossSpend = monthlyGross,
                monthlyNetSpend = (monthlyGross - monthlyConfirmedCb).coerceAtLeast(0.0),
                annualGrossSpend = annualGross,
                annualNetSpend = (annualGross - annualConfirmedCb).coerceAtLeast(0.0),
                totalExpectedCashback = totalExpectedCb,
                totalConfirmedCashback = totalConfirmedCb,
                averageMpg = avgMpg,
                latestKnownPricePerGallon = latestPrice,
                totalGallonsYear = totalGallonsYear
            )
        }

        fun estimateRefillGallons(fuelLevelPct: Double?, tankCapacityGallons: Double): Double? {
            val pct = fuelLevelPct ?: return null
            return ((100.0 - pct.coerceIn(0.0, 100.0)) / 100.0) * tankCapacityGallons
        }
    }
}
