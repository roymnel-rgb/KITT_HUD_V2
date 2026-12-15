package com.kitt.hud.engine.memory

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.kitt.hud.data.local.JourneyDao
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RecordedVideoClip(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

class JourneyRepository(
    private val context: Context,
    private val journeyDao: JourneyDao
) {
    val allJourneys: Flow<List<JourneyEntity>> = journeyDao.observeAllJourneys()

    suspend fun startJourney(startTimeMs: Long, autoDetected: Boolean = false): Long {
        return journeyDao.insertJourney(
            JourneyEntity(
                startTimeMs = startTimeMs,
                endTimeMs = startTimeMs,
                distanceMiles = 0.0,
                avgSpeedMph = 0.0,
                maxSpeedMph = 0.0,
                durationSec = 0L,
                isCompleted = false,
                autoDetected = autoDetected
            )
        )
    }

    suspend fun getJourneyById(id: Long): JourneyEntity? = journeyDao.getJourneyById(id)

    suspend fun getUnfinishedJourneys(): List<JourneyEntity> = journeyDao.getUnfinishedJourneys()

    suspend fun getPointsForJourney(journeyId: Long): List<JourneyPointEntity> =
        journeyDao.getPointsForJourney(journeyId)

    fun observePointsForJourney(journeyId: Long): Flow<List<JourneyPointEntity>> =
        journeyDao.observePointsForJourney(journeyId)

    suspend fun updateJourney(journey: JourneyEntity) {
        journeyDao.updateJourney(journey)
    }

    suspend fun logTelemetryPoint(point: JourneyPointEntity) {
        journeyDao.insertPoint(point)
    }

    suspend fun deleteJourney(id: Long) {
        journeyDao.deleteJourneyById(id)
    }

    fun getExportDirectory(): File {
        val dir = File(context.filesDir, "journey_exports")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun exportJourneyToCsvFile(journey: JourneyEntity, points: List<JourneyPointEntity>): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(journey.startTimeMs))
        val file = File(getExportDirectory(), "KITT_Journey_${journey.id}_$stamp.csv")
        file.writeText(JourneyAnalyticsAndExport.buildJourneyCsv(journey, points))
        return file
    }

    fun exportJourneyToGpxFile(journey: JourneyEntity, points: List<JourneyPointEntity>): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(journey.startTimeMs))
        val file = File(getExportDirectory(), "KITT_Journey_${journey.id}_$stamp.gpx")
        file.writeText(JourneyAnalyticsAndExport.buildJourneyGpx(journey, points))
        return file
    }

    fun createShareExportIntent(file: File, mimeType: String, subject: String): Intent? {
        if (!file.exists()) return null
        val authority = "${context.packageName}.fileprovider"
        val uri = runCatching { FileProvider.getUriForFile(context, authority, file) }.getOrNull()
            ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun getVideoDirectory(): File {
        val base = context.getExternalFilesDir("Movies/KITT_MEMORY")
            ?: File(context.filesDir, "kitt_memory")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun createSegmentedVideoFile(segmentIndex: Int): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(getVideoDirectory(), String.format(Locale.US, "KITT_%s_SEG%02d.mp4", stamp, segmentIndex))
    }

    fun listRecordedVideos(): List<RecordedVideoClip> {
        val dir = getVideoDirectory()
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("mp4", ignoreCase = true) }
            ?: return emptyList()
        return files
            .sortedByDescending { it.lastModified() }
            .map { file ->
                RecordedVideoClip(
                    file = file,
                    name = file.name,
                    sizeBytes = file.length(),
                    lastModifiedMs = file.lastModified()
                )
            }
    }

    fun deleteVideoFile(file: File): Boolean = runCatching { file.delete() }.getOrDefault(false)

    fun createShareVideoIntent(file: File): Intent? {
        if (!file.exists()) return null
        val authority = "${context.packageName}.fileprovider"
        val uri = runCatching { FileProvider.getUriForFile(context, authority, file) }.getOrNull()
            ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "K.I.T.T. MEMORY Dashcam Clip: ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
