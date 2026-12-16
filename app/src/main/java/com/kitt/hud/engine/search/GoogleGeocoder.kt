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
    prefix: String = "g",
    private val hardCap: Int = HARD_CAP
) {
    companion object {
        const val HARD_CAP = 990
        /** Places Text Search (basic fields) is free for the first 5,000 a month; stay under it. */
        const val PLACES_HARD_CAP = 4900
    }

    private val KEY_MONTH = "${prefix}_month"
    private val KEY_COUNT = "${prefix}_count"
    private val KEY_CAP = "${prefix}_cap"

    var cap: Int
        get() = (store.get(KEY_CAP)?.toIntOrNull() ?: hardCap).coerceIn(1, hardCap)
        set(v) = store.put(KEY_CAP, v.coerceIn(1, hardCap).toString())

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
    /** Separate counter for Places Text Search (businesses and addresses), capped at [GoogleUsageGuard.PLACES_HARD_CAP]. */
    val placesGuard: GoogleUsageGuard = GoogleUsageGuard(store, prefix = "gplaces", hardCap = GoogleUsageGuard.PLACES_HARD_CAP),
    private val fetch: (url: String, headers: Map<String, String>) -> String = ::httpGetWithHeaders,
    private val post: (url: String, headers: Map<String, String>, body: String) -> String = ::httpPostJson
) {
    var apiKey: String
        get() = store.get("g_key").orEmpty()
        set(v) = store.put("g_key", v.trim())

    var enabled: Boolean
        get() = store.get("g_enabled") == "1"
        set(v) = store.put("g_enabled", if (v) "1" else "0")

    val isReady: Boolean get() = enabled && apiKey.isNotBlank()

    /**
     * Businesses and addresses: Places Text Search first (finds shops, restaurants and street addresses the way
     * Google Maps does), and the older Geocoding API as a fallback when Places is not enabled for the key or its
     * own monthly cap is reached.
     */
    fun lookup(query: String, near: LatLng?): GoogleResult {
        val q = query.trim()
        if (!isReady || q.length < 3) return GoogleResult.NotConfigured
        val places = placesLookup(q, near)
        if (places is GoogleResult.Found && places.places.isNotEmpty()) return places
        return geocodeLookup(q, near, placesNote = (places as? GoogleResult.Error)?.message)
    }

    private fun androidHeaders() = buildMap {
        put("X-Android-Package", packageName)
        certSha1()?.let { put("X-Android-Cert", it.replace(":", "").uppercase()) }
    }

    private fun placesLookup(q: String, near: LatLng?): GoogleResult {
        if (!placesGuard.tryConsume()) return GoogleResult.CapReached(placesGuard.used())
        val body = buildString {
            append("{\"textQuery\":").append(jsonString(q))
            append(",\"maxResultCount\":10,\"regionCode\":\"US\"")
            if (near != null) {
                append(",\"locationBias\":{\"circle\":{\"center\":{\"latitude\":").append(near.lat)
                append(",\"longitude\":").append(near.lng).append("},\"radius\":50000.0}}")
            }
            append("}")
        }
        // Only these basic fields: asking for ratings, hours or phone numbers would move the request to a pricier SKU.
        val headers = androidHeaders() + mapOf(
            "X-Goog-Api-Key" to apiKey,
            "X-Goog-FieldMask" to "places.id,places.displayName,places.formattedAddress,places.location"
        )
        return try {
            parsePlaces(post("https://places.googleapis.com/v1/places:searchText", headers, body))
        } catch (e: Exception) {
            GoogleResult.Error(e.message ?: "Google Places unavailable", placesGuard.remaining())
        }
    }

    internal fun parsePlaces(json: String): GoogleResult {
        val root = MiniJson.parse(json).asObj() ?: return GoogleResult.Error("Bad response", placesGuard.remaining())
        root["error"].asObj()?.let { e ->
            val msg = e.str("message")?.take(140) ?: e.str("status") ?: "error"
            return GoogleResult.Error("Google Places: $msg", placesGuard.remaining())
        }
        val list = (root["places"].asList() ?: emptyList()).mapNotNull { r ->
            val o = r.asObj() ?: return@mapNotNull null
            val name = o["displayName"].asObj()?.str("text") ?: return@mapNotNull null
            val addr = o.str("formattedAddress").orEmpty()
            val loc = o["location"].asObj() ?: return@mapNotNull null
            val lat = loc.num("latitude") ?: return@mapNotNull null
            val lng = loc.num("longitude") ?: return@mapNotNull null
            Place(name = name, subtitle = addr, lat = lat, lng = lng, kind = PlaceKind.POI)
        }
        return GoogleResult.Found(list, placesGuard.remaining())
    }

    private fun jsonString(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
        append('"')
    }

    private fun geocodeLookup(q: String, near: LatLng?, placesNote: String? = null): GoogleResult {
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
        val headers = androidHeaders()
        val result = try {
            parse(fetch(url, headers))
        } catch (e: Exception) {
            GoogleResult.Error(e.message ?: "Google search unavailable", guard.remaining())
        }
        // If Places failed for a reason the user can fix and Geocoding found nothing, say what Places said.
        return if (result is GoogleResult.Found && result.places.isEmpty() && placesNote != null)
            GoogleResult.Error(placesNote, guard.remaining()) else result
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
        fun httpPostJson(url: String, headers: Map<String, String>, body: String): String {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 8000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            try {
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val stream = if (c.responseCode in 200..299) c.inputStream else (c.errorStream ?: throw java.io.IOException("HTTP ${c.responseCode}"))
                return stream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        }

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
