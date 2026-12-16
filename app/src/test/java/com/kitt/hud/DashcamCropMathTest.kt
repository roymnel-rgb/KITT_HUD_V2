package com.kitt.hud

import com.kitt.hud.engine.vision.CameraCropConfig
import com.kitt.hud.engine.vision.DashcamCropMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashcamCropMathTest {
    @Test fun wideScreenTrimsTopAndBottomThenCropsRight() {
        // 16:9 video shown on a 20:9 screen: full width, centred band of the height; then 8% off the right.
        val r = DashcamCropMath.visibleRegion(1920, 1080, 20f / 9f, CameraCropConfig(0f, 0.08f, 0f, 0f))
        assertEquals(0f, r.left, 1e-4f)
        assertEquals(0.92f, r.right, 1e-4f)
        assertEquals((1f - 0.8f) / 2f, r.top, 1e-3f)
        assertEquals(1f - (1f - 0.8f) / 2f, r.bottom, 1e-3f)
    }

    @Test fun sameAspectOnlyAppliesCropFractions() {
        val r = DashcamCropMath.visibleRegion(1600, 900, 16f / 9f, CameraCropConfig(0.1f, 0.2f, 0.05f, 0.05f))
        assertEquals(0.1f, r.left, 1e-4f); assertEquals(0.8f, r.right, 1e-4f)
        assertEquals(0.05f, r.top, 1e-4f); assertEquals(0.95f, r.bottom, 1e-4f)
    }

    @Test fun noCropFullFrame() {
        assertTrue(DashcamCropMath.visibleRegion(1280, 720, 16f / 9f, CameraCropConfig(0f, 0f, 0f, 0f)).isFullFrame)
    }
}
