package com.kitt.hud

import com.kitt.hud.ui.components.CartoConfig
import com.kitt.hud.ui.components.CartoStyle
import org.junit.Assert.*
import org.junit.Test

class CartoConfigTest {
    @Test fun stylesUseTheCorrectRasterPathAndEncodeTheKey() {
        val paths = listOf("dark_all", "rastertiles/voyager", "light_all")
        CartoStyle.entries.forEachIndexed { index, style ->
            val config = CartoConfig("dummy+&=", style)
            assertEquals("https://basemaps.cartocdn.com/${paths[index]}/12/1109/1608.png?key=dummy%2B%26%3D",
                config.tileUrl(12, 1109, 1608).toString())
            assertFalse(config.toString().contains("dummy"))
        }
    }

    @Test fun noAnonymousRequestsOrPastedUrls() {
        for (key in listOf("", " ", "https://example.org/?key=dummy")) {
            val config = CartoConfig(key, CartoStyle.DARK)
            assertFalse(config.valid)
            assertTrue(runCatching { config.tileUrl(1, 1, 1) }.isFailure)
        }
    }
}
