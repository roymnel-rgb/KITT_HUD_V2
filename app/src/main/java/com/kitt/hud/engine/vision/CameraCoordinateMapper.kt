package com.kitt.hud.engine.vision

import kotlin.math.roundToInt

/**
 * Shared immutable camera zoom & asymmetric mount-obstruction crop configuration.
 * Default zoomRatio = 2.1f matches the verified Samsung Galaxy S23 dash-mount view.
 */
data class CameraCropConfig(
    val cropLeft: Float = 0.0f,
    val cropRight: Float = 0.08f,
    val cropTop: Float = 0.0f,
    val cropBottom: Float = 0.0f,
    val zoomRatio: Float = 2.1f
) {
    val safeLeft: Float get() = cropLeft.coerceIn(0f, 0.42f)
    val safeRight: Float get() = cropRight.coerceIn(0f, 0.42f)
    val safeTop: Float get() = cropTop.coerceIn(0f, 0.42f)
    val safeBottom: Float get() = cropBottom.coerceIn(0f, 0.42f)

    val croppedWidthFraction: Float get() = (1f - safeLeft - safeRight).coerceAtLeast(0.25f)
    val croppedHeightFraction: Float get() = (1f - safeTop - safeBottom).coerceAtLeast(0.25f)
}

data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

data class PreviewTransform(
    val scaleX: Float,
    val scaleY: Float,
    val translationX: Float,
    val translationY: Float
)

/**
 * Single authoritative coordinate transformation layer shared by:
 * 1. CameraX ImageAnalysis ROI extraction ([LaneDetectionEngine])
 * 2. CameraX PreviewView graphicsLayer transform ([ArNavigationScreen])
 * 3. AR Neon-Green Lane Overlay rendering
 *
 * Guarantees exact 1:1 geometric alignment even under asymmetric mount cropping
 * (e.g., cropping the right-hand smartphone mount while zooming at 2.1x).
 */
object CameraCoordinateMapper {

    const val DEFAULT_AR_ZOOM_RATIO = 2.1f

    /**
     * Clamps a requested camera zoom ratio to the hardware's actual supported CameraX zoom bounds.
     */
    fun clampZoomRatio(requestedZoom: Float, minSupportedZoom: Float, maxSupportedZoom: Float): Float {
        val lo = minSupportedZoom.coerceAtLeast(0.5f)
        val hi = maxSupportedZoom.coerceAtLeast(lo)
        return requestedZoom.coerceIn(lo, hi)
    }

    /**
     * Computes the exact pixel Region-Of-Interest inside a full camera analysis frame.
     */
    fun computeAnalysisRoi(frameWidth: Int, frameHeight: Int, config: CameraCropConfig): PixelRect {
        val safeW = frameWidth.coerceAtLeast(32)
        val safeH = frameHeight.coerceAtLeast(32)
        val left = (safeW * config.safeLeft).roundToInt().coerceIn(0, safeW - 16)
        val right = (safeW * (1f - config.safeRight)).roundToInt().coerceIn(left + 16, safeW)
        val top = (safeH * config.safeTop).roundToInt().coerceIn(0, safeH - 16)
        val bottom = (safeH * (1f - config.safeBottom)).roundToInt().coerceIn(top + 16, safeH)
        return PixelRect(left = left, top = top, right = right, bottom = bottom)
    }

    /**
     * Computes the Compose graphicsLayer (center-pivoted) scale & translation required so that
     * the cropped region [safeLeft..1-safeRight] x [safeTop..1-safeBottom] fills 100% of the viewport.
     */
    fun computePreviewTransform(
        viewportWidth: Float,
        viewportHeight: Float,
        config: CameraCropConfig
    ): PreviewTransform {
        val sx = 1f / config.croppedWidthFraction
        val sy = 1f / config.croppedHeightFraction
        val tx = ((config.safeRight - config.safeLeft) * 0.5f) * viewportWidth * sx
        val ty = ((config.safeBottom - config.safeTop) * 0.5f) * viewportHeight * sy
        return PreviewTransform(scaleX = sx, scaleY = sy, translationX = tx, translationY = ty)
    }

    /**
     * Maps a full-frame normalized coordinate (0..1, 0..1) into cropped-viewport normalized space.
     * Points inside the visible cropped ROI map strictly into [0..1] x [0..1].
     */
    fun fullFrameToCroppedNormalized(
        frameNormX: Float,
        frameNormY: Float,
        config: CameraCropConfig
    ): Pair<Float, Float> {
        val nx = (frameNormX - config.safeLeft) / config.croppedWidthFraction
        val ny = (frameNormY - config.safeTop) / config.croppedHeightFraction
        return nx to ny
    }

    /**
     * Maps a cropped-viewport normalized coordinate into rendered screen pixels, matching
     * [computePreviewTransform] exactly.
     */
    fun croppedNormalizedToViewport(
        cropNormX: Float,
        cropNormY: Float,
        viewportWidth: Float,
        viewportHeight: Float
    ): Pair<Float, Float> {
        return (cropNormX * viewportWidth) to (cropNormY * viewportHeight)
    }

    /**
     * Direct full-frame pixel/normalized projection through [computePreviewTransform] for verification.
     */
    fun applyPreviewTransformToFullFrameNormalized(
        frameNormX: Float,
        frameNormY: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        transform: PreviewTransform
    ): Pair<Float, Float> {
        val rawX = frameNormX * viewportWidth
        val rawY = frameNormY * viewportHeight
        val outX = viewportWidth * 0.5f + (rawX - viewportWidth * 0.5f) * transform.scaleX + transform.translationX
        val outY = viewportHeight * 0.5f + (rawY - viewportHeight * 0.5f) * transform.scaleY + transform.translationY
        return outX to outY
    }
}
