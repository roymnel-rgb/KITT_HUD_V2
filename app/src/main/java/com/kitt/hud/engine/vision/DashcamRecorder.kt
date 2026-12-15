package com.kitt.hud.engine.vision

import android.content.Context
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Dashcam: records the camera view with audio to plain MP4 files through CameraX. Footage is the
 * raw camera image (no AR overlay burned in), so clips are shareable to Google Drive as-is.
 */
class DashcamRecorder(private val context: Context) {

    private var recording: Recording? = null
    val isRecording: Boolean get() = recording != null

    fun createVideoCapture(qualityName: String): VideoCapture<Recorder> {
        val quality = when (qualityName) {
            "FHD" -> Quality.FHD
            "SD" -> Quality.SD
            else -> Quality.HD
        }
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
        return VideoCapture.withOutput(recorder)
    }

    /**
     * Starts a clip. [onFinished] is called on the main thread with an error code (0 = clean).
     * Audio is recorded only when [withAudio] is true; the caller checks RECORD_AUDIO first.
     */
    fun start(capture: VideoCapture<Recorder>, file: File, withAudio: Boolean, onFinished: (errorCode: Int) -> Unit): Boolean {
        if (recording != null) return false
        return try {
            var pending = capture.output.prepareRecording(context, FileOutputOptions.Builder(file).build())
            if (withAudio) pending = pending.withAudioEnabled()
            recording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    recording = null
                    onFinished(if (event.hasError()) event.error else 0)
                }
            }
            true
        } catch (e: Exception) {
            recording = null
            false
        }
    }

    fun stop() {
        recording?.stop()
    }
}
