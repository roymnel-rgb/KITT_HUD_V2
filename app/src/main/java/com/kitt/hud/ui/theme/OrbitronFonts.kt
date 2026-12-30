package com.kitt.hud.ui.theme

import android.content.Context
import android.os.Build
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.io.File

/**
 * Orbitron (SIL Open Font License 1.1 — see docs/ORBITRON-OFL.txt), bundled as
 * base64 assets and decoded once to cacheDir. (The GitHub connector used to
 * push this branch cannot transport binary files, so the .ttf files travel
 * encoded; at runtime they are ordinary font files, fully offline.)
 */
object OrbitronFonts {
    @Volatile private var cached: Loaded? = null

    class Loaded(
        val boldTypeface: Typeface,
        val mediumTypeface: Typeface,
        val family: FontFamily
    )

    fun load(context: Context): Loaded {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val loaded = try {
                // Robolectric's font shadows cannot load file fonts; use defaults there.
                if (Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true) {
                    throw IllegalStateException("Robolectric")
                }
                val medium = decode(context, "orbitron_medium")
                val bold = decode(context, "orbitron_bold")
                val black = decode(context, "orbitron_black")
                Loaded(
                    boldTypeface = Typeface.createFromFile(bold) ?: Typeface.DEFAULT_BOLD,
                    mediumTypeface = Typeface.createFromFile(medium) ?: Typeface.DEFAULT,
                    family = FontFamily(
                        Font(medium, FontWeight.Medium),
                        Font(bold, FontWeight.Bold),
                        Font(black, FontWeight.ExtraBold),
                        Font(black, FontWeight.Black)
                    )
                )
            } catch (e: Exception) {
                // Never let a font problem take the cluster down.
                Loaded(Typeface.DEFAULT_BOLD, Typeface.DEFAULT, FontFamily.Default)
            }
            cached = loaded
            return loaded
        }
    }

    private fun decode(context: Context, name: String): File {
        val out = File(context.cacheDir, "$name.ttf")
        if (!out.exists() || out.length() == 0L) {
            val encoded = context.assets.open("fonts/$name.ttf.b64")
                .bufferedReader().use { it.readText() }
            out.writeBytes(Base64.decode(encoded, Base64.DEFAULT))
        }
        return out
    }
}
