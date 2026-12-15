package com.kitt.hud.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "journeys")
data class JourneyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val distanceMiles: Double,
    val avgSpeedMph: Double,
    val maxSpeedMph: Double,
    val durationSec: Long,
    val videoFilePath: String? = null,
    val routePointsCount: Int = 0,
    val syncedObdSamples: Int = 0,
    val movingTimeSec: Long = 0L,
    val stationaryTimeSec: Long = 0L,
    val estimatedFuelUsedGallons: Double? = null,
    val isCompleted: Boolean = true,
    val autoDetected: Boolean = false
)

@Entity(
    tableName = "journey_points",
    foreignKeys = [
        ForeignKey(
            entity = JourneyEntity::class,
            parentColumns = ["id"],
            childColumns = ["journeyId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("journeyId")]
)
data class JourneyPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val journeyId: Long,
    val timestampMs: Long,
    val latitude: Double?,
    val longitude: Double?,
    val gpsSpeedKmh: Double?,
    val obdSpeedKmh: Double?,
    val rpm: Int?,
    val fuelLevelPct: Double?,
    val accuracyMeters: Float? = null,
    val altitudeMeters: Double? = null,
    val bearingDeg: Float? = null,
    val obdSpeedTimestampMs: Long = 0L,
    val obdRpmTimestampMs: Long = 0L,
    val speedSource: String = ""
)

@Entity(tableName = "fuel_entries")
data class FuelEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val stationName: String,
    val stationAddress: String,
    val fuelGrade: String,
    val gallons: Double,
    val pricePerGallon: Double,
    val grossCost: Double,
    val expectedCashbackPerGallon: Double = 0.0,
    val confirmedCashbackTotal: Double = 0.0,
    val cashbackConfirmed: Boolean = false,
    val tripMilesSinceLastFill: Double? = null,
    val autoDetected: Boolean = false
)

@Entity(tableName = "fuel_price_history")
data class FuelPriceRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val stationName: String,
    val fuelGrade: String,
    val pricePerGallon: Double,
    val source: String
)
