package com.kitt.hud.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface JourneyDao {
    @Query("SELECT * FROM journeys ORDER BY startTimeMs DESC")
    fun observeAllJourneys(): Flow<List<JourneyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJourney(journey: JourneyEntity): Long

    @Update
    suspend fun updateJourney(journey: JourneyEntity)

    @Query("DELETE FROM journeys WHERE id = :id")
    suspend fun deleteJourneyById(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPoint(point: JourneyPointEntity)

    @Query("SELECT * FROM journeys WHERE id = :id LIMIT 1")
    suspend fun getJourneyById(id: Long): JourneyEntity?

    @Query("SELECT * FROM journeys WHERE isCompleted = 0 ORDER BY startTimeMs DESC")
    suspend fun getUnfinishedJourneys(): List<JourneyEntity>

    @Query("SELECT * FROM journey_points WHERE journeyId = :journeyId ORDER BY timestampMs ASC")
    suspend fun getPointsForJourney(journeyId: Long): List<JourneyPointEntity>

    @Query("SELECT * FROM journey_points WHERE journeyId = :journeyId ORDER BY timestampMs ASC")
    fun observePointsForJourney(journeyId: Long): Flow<List<JourneyPointEntity>>
}

@Dao
interface FuelDao {
    @Query("SELECT * FROM fuel_entries ORDER BY timestampMs DESC")
    fun observeFuelEntries(): Flow<List<FuelEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFuelEntry(entry: FuelEntryEntity): Long

    @Update
    suspend fun updateFuelEntry(entry: FuelEntryEntity)

    @Query("DELETE FROM fuel_entries WHERE id = :id")
    suspend fun deleteFuelEntryById(id: Long)

    @Query("SELECT * FROM fuel_price_history ORDER BY timestampMs DESC LIMIT 50")
    fun observePriceHistory(): Flow<List<FuelPriceRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPriceRecord(record: FuelPriceRecordEntity): Long
}
