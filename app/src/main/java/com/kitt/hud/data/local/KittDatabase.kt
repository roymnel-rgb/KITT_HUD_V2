package com.kitt.hud.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        JourneyEntity::class,
        JourneyPointEntity::class,
        FuelEntryEntity::class,
        FuelPriceRecordEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class KittDatabase : RoomDatabase() {
    abstract fun journeyDao(): JourneyDao
    abstract fun fuelDao(): FuelDao

    companion object {
        @Volatile
        private var instance: KittDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE journeys ADD COLUMN movingTimeSec INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE journeys ADD COLUMN stationaryTimeSec INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE journeys ADD COLUMN estimatedFuelUsedGallons REAL")
                db.execSQL("ALTER TABLE journeys ADD COLUMN isCompleted INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE journeys ADD COLUMN autoDetected INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE journey_points ADD COLUMN accuracyMeters REAL")
                db.execSQL("ALTER TABLE journey_points ADD COLUMN altitudeMeters REAL")
                db.execSQL("ALTER TABLE journey_points ADD COLUMN bearingDeg REAL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE journey_points ADD COLUMN obdSpeedTimestampMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE journey_points ADD COLUMN obdRpmTimestampMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE journey_points ADD COLUMN speedSource TEXT NOT NULL DEFAULT ''")
            }
        }

        fun getInstance(context: Context): KittDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    KittDatabase::class.java,
                    "kitt_hud_v6.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
