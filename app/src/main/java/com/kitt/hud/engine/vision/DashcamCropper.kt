package com.kitt.hud.engine.vision

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

/** A rectangle in fractions (0..1) of the upright video frame, origin top-left. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val isFullFrame get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f
}

/**
 * The preview shows the camera image centre-cropped to the screen's shape (FILL_CENTER) and then trimmed by the
 * mount-obstruction crop. Recorded video is the whole camera image, so each clip is cropped afterwards to exactly
 * the region the screen showed.
 */
object DashcamCropMath {
    fun visibleRegion(videoW: Int, videoH: Int, screenAspect: Float, c: CameraCropConfig): NormRect {
        val videoAspect = videoW.toFloat() / videoH.toFloat()
        // Region of the frame that FILL_CENTER displays.
        var vl = 0f; var vt = 0f; var vr = 1f; var vb = 1f
        if (screenAspect > videoAspect) {
            val h = videoAspect / screenAspect
            vt = (1f - h) / 2f; vb = vt + h
        } else if (screenAspect < videoAspect) {
            val w = screenAspect / videoAspect
            vl = (1f - w) / 2f; vr = vl + w
        }
        val w = vr - vl
        val h = vb - vt
        return NormRect(
            left = vl + w * c.safeLeft,
            top = vt + h * c.safeTop,
            right = vr - w * c.safeRight,
            bottom = vb - h * c.safeBottom
        )
    }
}

class DashcamCropper(private val context: Context) {

    /** Crops [file] in place. [onDone] gets true on success (or when no crop was needed); on failure the raw clip stays. */
    @OptIn(UnstableApi::class)
    fun cropInPlace(file: File, config: CameraCropConfig, screenAspect: Float, onDone: (Boolean) -> Unit) {
        val rect = try {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                var w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                var h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                if (w <= 0 || h <= 0) null else DashcamCropMath.visibleRegion(w, h, screenAspect, config)
            } finally { mmr.release() }
        } catch (e: Exception) { null }
        if (rect == null || rect.isFullFrame || !file.exists()) return onDone(rect != null)

        val out = File(context.cacheDir, "crop_${System.nanoTime()}.mp4")
        // Crop uses normalised device coordinates: -1..1, y up.
        val crop = Crop(
            -1f + 2f * rect.left, -1f + 2f * rect.right,
            1f - 2f * rect.bottom, 1f - 2f * rect.top
        )
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file)))
            .setEffects(Effects(emptyList(), listOf<Effect>(crop)))
            .build()
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    val ok = out.exists() && out.length() > 0 && runCatching {
                        out.copyTo(file, overwrite = true); true
                    }.getOrDefault(false)
                    out.delete()
                    onDone(ok)
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    out.delete()
                    onDone(false)
                }
            })
            .build()
        transformer.start(item, out.absolutePath)
    }
}
