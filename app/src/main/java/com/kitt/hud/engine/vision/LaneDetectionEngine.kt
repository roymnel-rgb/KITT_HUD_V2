package com.kitt.hud.engine.vision

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.kitt.hud.data.model.LaneBoundary
import com.kitt.hud.data.model.LaneVisionState
import kotlin.math.abs

/**
 * Pluggable on-device lane detection backend contract.
 * Currently executes [LaneDetectionEngine]'s on-device hybrid gradient + chromaticity + quadratic
 * perspective pipeline; structured so a verified on-device TFLite lane segmentation model can be
 * dropped in cleanly in the future without altering camera coordination or UI rendering.
 */
interface LaneDetectorBackend {
    val backendName: String
    fun reset()
    fun analyzeYuv(
        roiWidth: Int,
        roiHeight: Int,
        sampleYuv: (Int, Int) -> Triple<Int, Int, Int>,
        nowMs: Long,
        isOffline: Boolean,
        offlineName: String?
    ): LaneVisionState
}

/**
 * K.I.T.T. AR NAVIGATION — On-Device Hybrid Road Lane Vision Pipeline.
 *
 * Designed for genuine real-time execution on Samsung Galaxy S23 with $0 recurring cost:
 * - Uses [CameraCoordinateMapper] so ROI analysis matches asymmetric mount cropping 1:1.
 * - Adaptive road asphalt luminance estimation (Daylight / Overcast / Dusk / Night).
 * - Perspective-scaled 1D top-hat edge gradient + white/yellow YUV chromaticity scoring
 *   (cleanly rejects wide glare, car hoods, and uniform asphalt).
 * - 12 perspective scan bands with robust quadratic curve fitting (straight & curved roads).
 * - Solid vs. broken/dashed marking classification from longitudinal continuity.
 * - Outer adjacent-lane marking probing for realistic camera-observed lane count (1..3)
 *   without ever fabricating route-specific lane-change arrows.
 * - Multi-frame EMA temporal tracking with brief 2-frame coasting across dashed gaps and
 *   strict confidence + staleness gating (suppresses unreliable overlays completely).
 */
class LaneDetectionEngine : LaneDetectorBackend {

    override val backendName: String = "ON-DEVICE HYBRID CV"

    private var smoothedLeftX: FloatArray? = null
    private var smoothedRightX: FloatArray? = null
    private var lastLeftBoundary: LaneBoundary? = null
    private var lastRightBoundary: LaneBoundary? = null
    private var leftMissedFrames: Int = 0
    private var rightMissedFrames: Int = 0
    private var lastFrameEpochMs: Long = 0L
    private var frameCounter: Long = 0L

    companion object {
        const val BAND_COUNT = 12
        const val MIN_CONFIDENCE_THRESHOLD = 0.45f
        const val MAX_STALE_AGE_MS = 1_200L
        private const val EMA_ALPHA = 0.36f
        private const val MAX_COAST_FRAMES = 2
        private const val ROAD_TOP_RATIO = 0.47f
        private const val ROAD_BOTTOM_RATIO = 0.94f

        /**
         * Evaluates whether a lane state is stale or below confidence threshold and should be suppressed.
         */
        fun isLaneOverlayReliable(state: LaneVisionState, nowMs: Long): Boolean {
            if (state.isStale) return false
            if (state.leftLane == null && state.rightLane == null) return false
            if (state.overallConfidence < MIN_CONFIDENCE_THRESHOLD) return false
            if (state.lastValidFrameMs > 0L && (nowMs - state.lastValidFrameMs) > MAX_STALE_AGE_MS) {
                return false
            }
            return true
        }
    }

    override fun reset() = resetTracker()

    fun resetTracker() {
        smoothedLeftX = null
        smoothedRightX = null
        lastLeftBoundary = null
        lastRightBoundary = null
        leftMissedFrames = 0
        rightMissedFrames = 0
        frameCounter = 0L
    }

    fun analyzeCameraFrame(
        image: ImageProxy,
        cropLeft: Float,
        cropRight: Float,
        cropTop: Float,
        cropBottom: Float
    ): LaneVisionState {
        val start = SystemClock.elapsedRealtime()
        val config = CameraCropConfig(cropLeft, cropRight, cropTop, cropBottom)
        val roi = CameraCoordinateMapper.computeAnalysisRoi(image.width, image.height, config)

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixelStride = uPlane.pixelStride

        return analyzeYuv(
            roiWidth = roi.width,
            roiHeight = roi.height,
            sampleYuv = { rx, ry ->
                val x = (roi.left + rx).coerceIn(0, image.width - 1)
                val y = (roi.top + ry).coerceIn(0, image.height - 1)
                val yVal = yBuf.get(y * yRowStride + x * yPixelStride).toInt() and 0xFF
                val uvIdx = (y / 2) * uvRowStride + (x / 2) * uvPixelStride
                val uVal = if (uvIdx < uBuf.limit()) uBuf.get(uvIdx).toInt() and 0xFF else 128
                val vVal = if (uvIdx < vBuf.limit()) vBuf.get(uvIdx).toInt() and 0xFF else 128
                Triple(yVal, uVal, vVal)
            },
            nowMs = start,
            isOffline = false,
            offlineName = null
        )
    }

    fun analyzeBitmapFrame(
        bitmap: Bitmap,
        cropLeft: Float,
        cropRight: Float,
        cropTop: Float,
        cropBottom: Float,
        sourceName: String,
        clockMs: Long = SystemClock.elapsedRealtime()
    ): LaneVisionState {
        val config = CameraCropConfig(cropLeft, cropRight, cropTop, cropBottom)
        val roi = CameraCoordinateMapper.computeAnalysisRoi(bitmap.width, bitmap.height, config)

        return analyzeYuv(
            roiWidth = roi.width,
            roiHeight = roi.height,
            sampleYuv = { rx, ry ->
                val px = bitmap.getPixel(
                    (roi.left + rx).coerceIn(0, bitmap.width - 1),
                    (roi.top + ry).coerceIn(0, bitmap.height - 1)
                )
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val yVal = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                val uVal = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val vVal = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                Triple(yVal.coerceIn(0, 255), uVal.coerceIn(0, 255), vVal.coerceIn(0, 255))
            },
            nowMs = clockMs,
            isOffline = true,
            offlineName = sourceName
        )
    }

    override fun analyzeYuv(
        roiWidth: Int,
        roiHeight: Int,
        sampleYuv: (Int, Int) -> Triple<Int, Int, Int>,
        nowMs: Long,
        isOffline: Boolean,
        offlineName: String?
    ): LaneVisionState {
        // 1. Adaptive road-surface lighting estimation
        var lumaSum = 0L
        var lumaCount = 0
        val stepX = (roiWidth / 44).coerceAtLeast(1)
        val stepY = (roiHeight / 22).coerceAtLeast(1)
        val roadTopY = (roiHeight * ROAD_TOP_RATIO).toInt()
        val roadBottomY = (roiHeight * ROAD_BOTTOM_RATIO).toInt().coerceAtLeast(roadTopY + 8)

        var sy = roadTopY
        while (sy < roadBottomY) {
            var sx = roiWidth / 6
            while (sx < (roiWidth * 5) / 6) {
                val (yVal, _, _) = sampleYuv(sx, sy)
                lumaSum += yVal
                lumaCount++
                sx += stepX
            }
            sy += stepY
        }
        val meanRoadLuma = if (lumaCount > 0) (lumaSum / lumaCount).toInt() else 85
        val lighting = when {
            meanRoadLuma >= 135 -> "DAYLIGHT"
            meanRoadLuma >= 85 -> "OVERCAST"
            meanRoadLuma >= 42 -> "DUSK"
            else -> "NIGHT"
        }

        // Lighting-adaptive thresholds for white & yellow road markings
        val whiteLumaMin = (meanRoadLuma + if (meanRoadLuma < 50) 36 else 48).coerceIn(85, 222)
        val yellowLumaMin = (meanRoadLuma + if (meanRoadLuma < 50) 26 else 32).coerceIn(72, 200)
        val minEdgeContrast = if (meanRoadLuma < 50) 24 else 32

        // 2. Perspective scan-band detection with top-hat ridge gradient (rejects wide glare/cars)
        val leftDetections = arrayOfNulls<BandDetection>(BAND_COUNT)
        val rightDetections = arrayOfNulls<BandDetection>(BAND_COUNT)
        val bandNormY = FloatArray(BAND_COUNT)

        val colStep = (roiWidth / 112).coerceAtLeast(1)
        val centerX = roiWidth / 2
        var outerLeftHits = 0
        var outerRightHits = 0

        for (b in 0 until BAND_COUNT) {
            val t = b.toFloat() / (BAND_COUNT - 1).toFloat() // 0 = bottom/near, 1 = top/horizon
            val normY = ROAD_BOTTOM_RATIO - t * (ROAD_BOTTOM_RATIO - ROAD_TOP_RATIO)
            bandNormY[b] = normY
            val rowY = (normY * roiHeight).toInt().coerceIn(0, roiHeight - 1)

            // Perspective flank offset scales down with distance toward horizon
            val flankDx = ((roiWidth * (0.042f - 0.022f * t)).toInt()).coerceIn(3, 28)

            // Search window widens slightly at bottom for curved roads and narrows near horizon
            val halfSpan = (roiWidth * (0.47f - 0.21f * t)).toInt().coerceAtLeast(18)
            val minX = (centerX - halfSpan).coerceAtLeast(flankDx)
            val maxX = (centerX + halfSpan).coerceAtMost(roiWidth - 1 - flankDx)

            // Inner ego corridor bounds (search outward from road center first so ego lane wins over outer shoulder)
            val egoInnerMargin = (roiWidth * (0.04f - 0.015f * t)).toInt().coerceAtLeast(4)

            var bestLeftScore = 0f
            var bestLeftX = -1
            var bestLeftYellow = false

            var bestRightScore = 0f
            var bestRightX = -1
            var bestRightYellow = false

            var x = minX
            while (x <= maxX) {
                val (yVal, uVal, vVal) = sampleYuv(x, rowY)
                val isWhite = yVal >= whiteLumaMin && abs(uVal - 128) <= 24 && abs(vVal - 128) <= 24
                val isYellow = yVal >= yellowLumaMin && uVal <= 112 && vVal >= 136

                if (isWhite || isYellow) {
                    val (leftFlankY, _, _) = sampleYuv((x - flankDx).coerceAtLeast(0), rowY)
                    val (rightFlankY, _, _) = sampleYuv((x + flankDx).coerceAtMost(roiWidth - 1), rowY)
                    val ridgeContrast = yVal - ((leftFlankY + rightFlankY) / 2)

                    if (ridgeContrast >= minEdgeContrast) {
                        val lumaContrast = (yVal - meanRoadLuma).coerceAtLeast(0) / 120f
                        val ridgeBonus = (ridgeContrast / 95f).coerceIn(0f, 1.0f)
                        val colorBonus = if (isYellow) 0.24f else 0.14f
                        val score = (lumaContrast * 0.45f + ridgeBonus * 0.45f + colorBonus).coerceAtMost(1.5f)

                        if (x < centerX - egoInnerMargin) {
                            // Prefer strong marking closest to ego lane unless an inner candidate is much weaker
                            val distBias = 1f - ((centerX - x).toFloat() / halfSpan.toFloat()) * 0.18f
                            val weighted = score * distBias
                            if (weighted > bestLeftScore) {
                                bestLeftScore = weighted
                                bestLeftX = x
                                bestLeftYellow = isYellow
                            }
                        } else if (x > centerX + egoInnerMargin) {
                            val distBias = 1f - ((x - centerX).toFloat() / halfSpan.toFloat()) * 0.18f
                            val weighted = score * distBias
                            if (weighted > bestRightScore) {
                                bestRightScore = weighted
                                bestRightX = x
                                bestRightYellow = isYellow
                            }
                        }
                    }
                }
                x += colStep
            }

            if (bestLeftX >= 0) {
                leftDetections[b] = BandDetection(bestLeftX.toFloat() / roiWidth, bestLeftYellow, bestLeftScore)
                // Probe outside left ego boundary for an adjacent lane marking
                val probeEnd = (bestLeftX - flankDx * 3).coerceAtLeast(flankDx)
                var ox = minX
                while (ox < probeEnd) {
                    val (oy, ou, ov) = sampleYuv(ox, rowY)
                    if (oy >= whiteLumaMin && abs(ou - 128) <= 24 && abs(ov - 128) <= 24) {
                        val (lf, _, _) = sampleYuv((ox - flankDx).coerceAtLeast(0), rowY)
                        val (rf, _, _) = sampleYuv((ox + flankDx).coerceAtMost(roiWidth - 1), rowY)
                        if (oy - (lf + rf) / 2 >= minEdgeContrast) {
                            outerLeftHits++
                            break
                        }
                    }
                    ox += colStep * 2
                }
            }
            if (bestRightX >= 0) {
                rightDetections[b] = BandDetection(bestRightX.toFloat() / roiWidth, bestRightYellow, bestRightScore)
                val probeStart = (bestRightX + flankDx * 3).coerceAtMost(maxX)
                var ox = probeStart
                while (ox <= maxX) {
                    val (oy, ou, ov) = sampleYuv(ox, rowY)
                    if (oy >= whiteLumaMin && abs(ou - 128) <= 24 && abs(ov - 128) <= 24) {
                        val (lf, _, _) = sampleYuv((ox - flankDx).coerceAtLeast(0), rowY)
                        val (rf, _, _) = sampleYuv((ox + flankDx).coerceAtMost(roiWidth - 1), rowY)
                        if (oy - (lf + rf) / 2 >= minEdgeContrast) {
                            outerRightHits++
                            break
                        }
                    }
                    ox += colStep * 2
                }
            }
        }

        // 3. Quadratic curve fitting + geometric parallelism validation
        val leftCandidate = buildValidatedLane(leftDetections, bandNormY, isLeftSide = true)
        val rightCandidate = buildValidatedLane(rightDetections, bandNormY, isLeftSide = false)

        var finalLeft = leftCandidate
        var finalRight = rightCandidate
        if (finalLeft != null && finalRight != null) {
            val bottomWidth = finalRight.points.first().first - finalLeft.points.first().first
            val topWidth = finalRight.points.last().first - finalLeft.points.last().first
            val anyCrossing = finalLeft.points.indices.any { i ->
                finalLeft.points[i].first >= finalRight.points[i].first - 0.04f
            }
            if (anyCrossing || bottomWidth < 0.16f || topWidth < 0.04f || topWidth > bottomWidth * 1.15f) {
                if (finalLeft.confidence >= finalRight.confidence) finalRight = null else finalLeft = null
            }
        }

        // 4. Temporal EMA tracking + brief 2-frame coasting with confidence decay
        val trackedLeft = applyTemporalTracking(finalLeft, isLeft = true)
        val trackedRight = applyTemporalTracking(finalRight, isLeft = false)

        val endMs = SystemClock.elapsedRealtime().coerceAtLeast(nowMs)
        val elapsed = (endMs - nowMs).coerceAtLeast(1L)
        val fps = if (lastFrameEpochMs > 0L) {
            val dt = (endMs - lastFrameEpochMs).coerceAtLeast(1L)
            (1000f / dt).coerceIn(0f, 60f)
        } else 0f
        lastFrameEpochMs = endMs
        frameCounter++

        val confidence = listOfNotNull(trackedLeft?.confidence, trackedRight?.confidence)
            .takeIf { it.isNotEmpty() }
            ?.average()?.toFloat() ?: 0f

        val hasReliable = (trackedLeft != null || trackedRight != null) && confidence >= MIN_CONFIDENCE_THRESHOLD
        val effectiveLeft = if (hasReliable) trackedLeft else null
        val effectiveRight = if (hasReliable) trackedRight else null

        // Camera-observed lane count (strictly geometry; never implies route lane choice!)
        val hasOuterLeft = effectiveLeft != null && effectiveLeft.isDashed && outerLeftHits >= 3
        val hasOuterRight = effectiveRight != null && effectiveRight.isDashed && outerRightHits >= 3
        val detectedLaneCount = when {
            effectiveLeft == null && effectiveRight == null -> 0
            else -> 1 + (if (hasOuterLeft) 1 else 0) + (if (hasOuterRight) 1 else 0)
        }
        val egoLaneIndex = if (hasOuterLeft) 1 else 0

        val status = when {
            effectiveLeft != null && effectiveRight != null -> "DUAL LANE LOCK"
            effectiveLeft != null || effectiveRight != null -> "SINGLE LANE LOCK"
            else -> "LANE DETECTION UNAVAILABLE"
        }

        return LaneVisionState(
            isAnalyzing = true,
            leftLane = effectiveLeft,
            rightLane = effectiveRight,
            overallConfidence = if (hasReliable) confidence else 0f,
            lightingCondition = lighting,
            processingTimeMs = elapsed,
            fps = fps,
            frameCount = frameCounter,
            detectedLaneCount = detectedLaneCount,
            egoLaneIndex = egoLaneIndex,
            detectorBackend = backendName,
            leftMarkingType = formatMarkingType(effectiveLeft),
            rightMarkingType = formatMarkingType(effectiveRight),
            lastValidFrameMs = if (hasReliable) endMs else 0L,
            isStale = false,
            isOfflineTesting = isOffline,
            offlineSourceName = offlineName,
            statusNote = status
        )
    }

    private fun formatMarkingType(boundary: LaneBoundary?): String {
        if (boundary == null) return ""
        val color = if (boundary.isYellow) "YELLOW" else "WHITE"
        val style = if (boundary.isDashed) "DASHED" else "SOLID"
        return "$color $style"
    }

    private fun buildValidatedLane(
        detections: Array<BandDetection?>,
        bandY: FloatArray,
        isLeftSide: Boolean
    ): LaneBoundary? {
        val validIndices = detections.indices.filter { detections[it] != null }
        if (validIndices.size < 4) return null

        val firstIdx = validIndices.first()
        val lastIdx = validIndices.last()
        val y0 = bandY[firstIdx]
        val y1 = bandY[lastIdx]
        if (abs(y1 - y0) < 0.14f) return null

        val x0 = detections[firstIdx]!!.normX
        val x1 = detections[lastIdx]!!.normX

        // Perspective convergence check: left marking converges rightward as y decreases; right converges leftward
        val slope = (x1 - x0) / (y1 - y0) // y1 < y0
        if (isLeftSide && (slope > 0.32f || slope < -2.4f)) return null
        if (!isLeftSide && (slope < -0.32f || slope > 2.4f)) return null

        // Estimate quadratic curvature from median interior residuals (supports curved highways cleanly)
        val midOffsets = mutableListOf<Float>()
        for (idx in validIndices) {
            val frac = ((bandY[idx] - y0) / (y1 - y0)).coerceIn(0f, 1f)
            if (frac in 0.22f..0.78f) {
                val linearX = x0 + (x1 - x0) * frac
                val weight = 4f * frac * (1f - frac)
                if (weight > 0.2f) {
                    midOffsets.add((detections[idx]!!.normX - linearX) / weight)
                }
            }
        }
        val curveOffset = if (midOffsets.isNotEmpty()) {
            val sorted = midOffsets.sorted()
            sorted[sorted.size / 2].coerceIn(-0.11f, 0.11f)
        } else 0f

        // Coherent residual inlier scoring
        var inliers = 0
        var yellowCount = 0
        var scoreSum = 0f
        var gapCount = 0
        var prevInlier = false
        for (b in 0 until BAND_COUNT) {
            val det = detections[b]
            if (det != null) {
                val frac = ((bandY[b] - y0) / (y1 - y0)).coerceIn(0f, 1f)
                val predicted = x0 + (x1 - x0) * frac + 4f * frac * (1f - frac) * curveOffset
                if (abs(det.normX - predicted) <= 0.058f) {
                    inliers++
                    scoreSum += det.score
                    if (det.isYellow) yellowCount++
                    prevInlier = true
                    continue
                }
            }
            if (prevInlier && b in firstIdx..lastIdx) {
                gapCount++
            }
            prevInlier = false
        }
        if (inliers < 4) return null

        val coverage = inliers.toFloat() / BAND_COUNT.toFloat()
        val avgScore = (scoreSum / inliers).coerceIn(0f, 1f)
        val confidence = (coverage * 0.62f + avgScore * 0.38f).coerceIn(0f, 1f)
        if (confidence < MIN_CONFIDENCE_THRESHOLD) return null

        val isDashed = (inliers < (BAND_COUNT * 0.68f)) || gapCount >= 2
        val points = (0 until BAND_COUNT).map { b ->
            val frac = b.toFloat() / (BAND_COUNT - 1).toFloat()
            val y = bandY[b]
            val x = (x0 + (x1 - x0) * frac + 4f * frac * (1f - frac) * curveOffset).coerceIn(0.02f, 0.98f)
            x to y
        }

        return LaneBoundary(
            points = points,
            isYellow = yellowCount >= (inliers / 2),
            isDashed = isDashed,
            confidence = confidence
        )
    }

    private fun applyTemporalTracking(candidate: LaneBoundary?, isLeft: Boolean): LaneBoundary? {
        if (candidate == null) {
            // Brief 2-frame coasting for dashed gaps with confidence decay, then hard suppress
            val missed = if (isLeft) ++leftMissedFrames else ++rightMissedFrames
            val prevBoundary = if (isLeft) lastLeftBoundary else lastRightBoundary
            if (missed <= MAX_COAST_FRAMES && prevBoundary != null) {
                val decayedConf = prevBoundary.confidence * 0.80f
                if (decayedConf >= MIN_CONFIDENCE_THRESHOLD) {
                    val coasted = prevBoundary.copy(confidence = decayedConf)
                    if (isLeft) lastLeftBoundary = coasted else lastRightBoundary = coasted
                    return coasted
                }
            }
            if (isLeft) {
                smoothedLeftX = null
                lastLeftBoundary = null
            } else {
                smoothedRightX = null
                lastRightBoundary = null
            }
            return null
        }

        if (isLeft) leftMissedFrames = 0 else rightMissedFrames = 0
        val prev = if (isLeft) smoothedLeftX else smoothedRightX
        val next = FloatArray(candidate.points.size) { i ->
            val x = candidate.points[i].first
            if (prev != null && i < prev.size) {
                prev[i] * (1f - EMA_ALPHA) + x * EMA_ALPHA
            } else {
                x
            }
        }
        if (isLeft) smoothedLeftX = next else smoothedRightX = next
        val smoothed = candidate.copy(
            points = candidate.points.mapIndexed { i, pair -> next[i] to pair.second }
        )
        if (isLeft) lastLeftBoundary = smoothed else lastRightBoundary = smoothed
        return smoothed
    }

    private data class BandDetection(
        val normX: Float,
        val isYellow: Boolean,
        val score: Float
    )
}
