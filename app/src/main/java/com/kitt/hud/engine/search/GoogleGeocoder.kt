package com.kitt.hud.engine.search

import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.MiniJson
import com.kitt.hud.engine.route.asList
import com.kitt.hud.engine.route.asObj
import com.kitt.hud.engine.route.num
import com.kitt.hud.engine.route.str
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar

/**
 * Counts Google requests per calendar month and refuses to go past [cap]. The count is stored before
 * the request is sent, so a failed or slow request still counts (the safe direction). The cap can be
 * lowered but never raised above [HARD_CAP], the 990 the owner chose to stay under Google's free 1,000.
 */
class GoogleUsageGuard(
    private val store: KeyValueStore,
    private val now: () -> Long = System::currentTimeMillis,
    prefix: String = "g"
) {
    companion object {
        const val HARD_CAP = 990
    }

    private val KEY_MONTH = "${prefix}_month"
    private val KEY_COUNT = "${prefix}_count"
    private val KEY_CAP = "${prefix}_cap"

    var cap: Int
        get() = (store.get(KEY_CAP)?.toIntOrNull() ?: HARD_CAP).coerceIn(1, HARD_CAP)
        set(v) = store.put(KEY_CAP, v.coerceIn(1, HARD_CAP).toString())

    internal fun monthKey(): String {
        val c = Calendar.getInstance().apply { timeInMillis = now() }
        return "%04d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)
    }

    fun used(): Int = if (store.get(KEY_MONTH) == monthKey()) store.get(KEY_COUNT)?.toIntOrNull() ?: 0 else 0

    fun remaining(): Int = (cap - used()).coerceAtLeast(0)

    /** Gives back one reservation after a failure that Google documents as not billable. */
    @Synchronized
    fun refund() {
        val month = monthKey()
        if (store.get(KEY_MONTH) != month) return
        val current = store.get(KEY_COUNT)?.toIntOrNull() ?: 0
        store.put(KEY_COUNT, (current - 1).coerceAtLeast(0).toString())
    }

    /** Reserves one request. Returns false (and counts nothing) once the monthly cap is reached. */
    @Synchronized
    fun tryConsume(): Boolean {
        val month = monthKey()
        val current = if (store.get(KEY_MONTH) == month) store.get(KEY_COUNT)?.toIntOrNull() ?: 0 else 0
        if (current >= cap) return false
        store.put(KEY_MONTH, month)
        store.put(KEY_COUNT, (current + 1).toString())
        return true
    }
}

sealed interface GoogleResult {
    data class Found(val places: List<Place>, val remaining: Int) : GoogleResult
    data object NotConfigured : GoogleResult
    data class CapReached(val used: Int) : GoogleResult
    data class Error(val message: String, val remaining: Int) : GoogleResult
}

/**
 * Optional Google address search using the Geocoding API (Essentials SKU, 10,000 free requests a month
 * at the time of writing, far above the 990 guard). One request per explicit tap, never per keystroke.
 * The API key is typed in by the owner and kept only on the phone; it is never part of the source code.
 * Use a key restricted to this app (package name + SHA-1) and to the Geocoding API.
 */
class GoogleGeocoder(
    private val store: KeyValueStore,
    private val packageName: String,
    private val certSha1: () -> String?,
    val guard: GoogleUsageGuard = GoogleUsageGuard(store),
    private val fetch: (url: String, headers: Map<String, String>) -> String = ::httpGetWithHeaders
) {
    var apiKey: String
        get() = store.get("g_key").orEmpty()
        set(v) = store.put("g_key", v.trim())

    var enabled: Boolean
        get() = store.get("g_enabled") == "1"
        set(v) = store.put("g_enabled", if (v) "1" else "0")

    val isReady: Boolean get() = enabled && apiKey.isNotBlank()

    fun lookup(query: String, near: LatLng?): GoogleResult {
        val q = query.trim()
        if (!isReady || q.length < 3) return GoogleResult.NotConfigured
        if (!guard.tryConsume()) return GoogleResult.CapReached(guard.used())
        val url = buildString {
            append("https://maps.googleapis.com/maps/api/geocode/json?address=")
            append(URLEncoder.encode(q, "UTF-8"))
            append("&region=us&language=en")
            if (near != null) { // soft bias around the phone, about 50 km
                append("&bounds=").append("%.4f,%.4f|%.4f,%.4f".format(
                    near.lat - 0.45, near.lng - 0.55, near.lat + 0.45, near.lng + 0.55))
            }
            append("&key=").append(URLEncoder.encode(apiKey, "UTF-8"))
        }
        val headers = buildMap {
            put("X-Android-Package", packageName)
            certSha1()?.let { put("X-Android-Cert", it.replace(":", "").uppercase()) }
        }
        return try {
            parse(fetch(url, headers))
        } catch (e: Exception) {
            GoogleResult.Error(e.message ?: "Google search unavailable", guard.remaining())
        }
    }

    internal fun parse(json: String): GoogleResult {
        val root = MiniJson.parse(json).asObj() ?: return GoogleResult.Error("Bad response", guard.remaining())
        val status = root.str("status") ?: "UNKNOWN"
        return when (status) {
            "OK" -> {
                val places = (root["results"].asList() ?: emptyList()).mapNotNull { r ->
                    val o = r.asObj() ?: return@mapNotNull null
                    val addr = o.str("formatted_address") ?: return@mapNotNull null
                    val loc = o["geometry"].asObj()?.get("location").asObj() ?: return@mapNotNull null
                    val lat = loc.num("lat") ?: return@mapNotNull null
                    val lng = loc.num("lng") ?: return@mapNotNull null
                    Place(
                        name = addr.substringBefore(",").trim(),
                        subtitle = addr.substringAfter(",", "").trim(),
                        lat = lat, lng = lng, kind = PlaceKind.ADDRESS
                    )
                }
                GoogleResult.Found(places, guard.remaining())
            }
            "ZERO_RESULTS" -> GoogleResult.Found(emptyList(), guard.remaining())
            else -> {
                val detail = root.str("error_message")?.take(120)
                GoogleResult.Error(
                    when (status) {
                        "REQUEST_DENIED" -> "Google denied the key" + (detail?.let { ": $it" } ?: "")
                        "OVER_QUERY_LIMIT", "OVER_DAILY_LIMIT" -> "Google quota reached"
                        else -> "Google: $status"
                    },
                    guard.remaining()
                )
            }
        }
    }

    companion object {
        fun httpGetWithHeaders(url: String, headers: Map<String, String>): String {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 7000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            try {
                // Geocoding reports problems in the JSON body, so read the error stream too.
                val stream = if (c.responseCode in 200..299) c.inputStream else (c.errorStream ?: throw java.io.IOException("HTTP ${c.responseCode}"))
                return stream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        }
    }
}
