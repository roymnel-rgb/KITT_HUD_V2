package com.kitt.hud.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

internal enum class CartoStyle(val title: String, val path: String) {
    DARK("Dark Matter", "dark_all"),
    VOYAGER("Voyager", "rastertiles/voyager"),
    LIGHT("Positron", "light_all")
}

// Keep the secret out of generated toString(), saved UI state and journey exports.
internal class CartoConfig(val key: String, val style: CartoStyle) {
    val valid get() = key.isNotBlank() && key.none { it.isWhitespace() } && !key.contains("://")

    fun tileUrl(z: Int, x: Int, y: Int): URL {
        require(valid)
        val encoded = URLEncoder.encode(key, "UTF-8")
        return URL("https://basemaps.cartocdn.com/${style.path}/$z/$x/$y.png?key=$encoded")
    }

    fun save(context: Context) {
        require(key.isEmpty() || valid)
        preferences(context).edit().putString("style", style.name).apply {
            if (key.isEmpty()) remove("key") else putString("key", key)
        }.apply()
    }

    companion object {
        private fun preferences(context: Context) =
            context.getSharedPreferences("carto_private", Context.MODE_PRIVATE)

        fun read(context: Context): CartoConfig {
            val prefs = preferences(context)
            val style = CartoStyle.entries.firstOrNull { it.name == prefs.getString("style", null) }
            return CartoConfig(prefs.getString("key", null).orEmpty(), style ?: CartoStyle.DARK)
        }
    }
}

internal class CartoTile(val bitmap: Bitmap? = null, val error: String? = null)

internal object CartoTiles {
    private val permits = Semaphore(4)
    @Volatile private var certificate: String? = null

    @Suppress("DEPRECATION")
    private fun fingerprint(context: Context): String? {
        certificate?.let { return it }
        val signature = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            .signatures?.firstOrNull() ?: return null
        return MessageDigest.getInstance("SHA-1").digest(signature.toByteArray())
            .joinToString("") { "%02X".format(it) }.also { certificate = it }
    }

    suspend fun load(context: Context, config: CartoConfig, z: Int, x: Int, y: Int): CartoTile {
        if (!config.valid) return CartoTile(error = "Add a CARTO key in Settings → Map settings")
        return permits.withPermit {
            withContext(Dispatchers.IO) {
                var connection: HttpURLConnection? = null
                try {
                    val http = config.tileUrl(z, x, y).openConnection() as HttpURLConnection
                    connection = http
                    http.instanceFollowRedirects = false
                    http.useCaches = false
                    http.connectTimeout = 5000
                    http.readTimeout = 6000
                    http.setRequestProperty("Accept", "image/png")
                    http.setRequestProperty("X-Android-Package", context.packageName)
                    fingerprint(context)?.let { http.setRequestProperty("X-Android-Cert", it) }
                    when (val code = http.responseCode) {
                        200 -> {
                            val image = http.inputStream.use { BitmapFactory.decodeStream(it) }
                            if (image == null) CartoTile(error = "Unreadable map tile")
                            else CartoTile(bitmap = image)
                        }
                        401, 403 -> CartoTile(error = "Check CARTO key and app restrictions")
                        429 -> CartoTile(error = "CARTO request limit reached")
                        else -> CartoTile(error = "CARTO unavailable (HTTP $code)")
                    }
                } catch (_: IOException) {
                    CartoTile(error = "Map unavailable • Check connection")
                } catch (_: SecurityException) {
                    CartoTile(error = "Map access blocked")
                } finally {
                    connection?.disconnect()
                }
            }
        }
    }
}
