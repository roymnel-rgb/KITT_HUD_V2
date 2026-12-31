package com.kitt.hud.engine.search

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * Share-from-Google-Maps handoff (Roy, 2026-12-31): Roy searches for an address in
 * Google Maps itself, taps Share and chooses KITT HUD 7. Maps shares a short link
 * (maps.app.goo.gl/...) plus usually the place name/address as text. This parser turns
 * that shared text into a destination the Navigation SDK can route to: coordinates when
 * the link carries them, otherwise a name/address query for the existing place search.
 * Pure JVM logic so it is unit-testable; only [MapsShareResolver] touches the network.
 */
object MapsShareParser {

    data class Parsed(
        val name: String? = null,
        val lat: Double? = null,
        val lng: Double? = null,
        /** Name/address to look up when the link carries no coordinates. */
        val query: String? = null
    ) {
        val hasCoords: Boolean get() = lat != null && lng != null
    }

    private val urlRegex = Regex("""https?://[^\s]+""")
    private val dataCoords = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""")
    private val placeAt = Regex("""/maps/place/([^/@]+)/@(-?\d+\.\d+),(-?\d+\.\d+)""")
    private val placeName = Regex("""/maps/place/([^/@?]+)""")
    private val atCoords = Regex("""@(-?\d+\.\d+),(-?\d+\.\d+)""")
    private val geoCoords = Regex("""geo:(-?\d+\.\d+),(-?\d+\.\d+)""")
    private val plainCoords = Regex("""(-?\d{1,2}\.\d{4,})\s*,\s*(-?\d{1,3}\.\d{4,})""")

    fun extractUrl(text: String): String? = urlRegex.find(text)?.value?.trimEnd('.', ',', ')')

    fun isShortLink(url: String): Boolean {
        val host = runCatching { URL(url).host.lowercase() }.getOrNull() ?: return false
        return host == "maps.app.goo.gl" || host == "goo.gl" || host == "g.co"
    }

    /** Parses shared text or a (resolved) Maps URL. Null when nothing usable is found. */
    fun parse(text: String): Parsed? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val url = extractUrl(trimmed) ?: trimmed
        val decoded = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)

        var name: String? = placeAt.find(decoded)?.groupValues?.get(1)?.let { cleanName(it) }
            ?: placeName.find(decoded)?.groupValues?.get(1)?.let { cleanName(it) }

        val coords = dataCoords.find(decoded)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
            ?: placeAt.find(decoded)?.let { it.groupValues[2].toDouble() to it.groupValues[3].toDouble() }
            ?: geoCoords.find(decoded)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
                ?.takeIf { (lat, lng) -> lat != 0.0 || lng != 0.0 }
            ?: atCoords.find(decoded)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
            ?: paramCoords(decoded)
            ?: plainCoords.find(trimmed)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }

        if (coords != null) {
            val (lat, lng) = coords
            if (lat in -90.0..90.0 && lng in -180.0..180.0) {
                val label = paramValue(decoded, "q")?.let { cleanName(it) }
                    ?.takeIf { it.isNotBlank() && plainCoords.find(it) == null }
                return Parsed(name = name ?: label ?: sharedTextName(trimmed), lat = lat, lng = lng)
            }
        }

        // No coordinates: fall back to a query the existing search can resolve.
        val query = paramValue(decoded, "q") ?: paramValue(decoded, "daddr")
            ?: paramValue(decoded, "destination") ?: paramValue(decoded, "query")
            ?: name ?: sharedTextName(trimmed)
        val cleanQuery = query?.let { cleanName(it) }?.takeIf { it.isNotBlank() } ?: return null
        if (name == null) name = cleanQuery
        return Parsed(name = name, query = cleanQuery)
    }

    private fun paramValue(url: String, key: String): String? {
        val m = Regex("""[?&]${Regex.escape(key)}=([^&#]+)""").find(url) ?: return null
        return runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrDefault(m.groupValues[1])
    }

    private fun paramCoords(url: String): Pair<Double, Double>? {
        for (key in listOf("q", "daddr", "destination", "query", "ll", "center")) {
            val v = paramValue(url, key) ?: continue
            val m = plainCoords.find(v) ?: continue
            return m.groupValues[1].toDouble() to m.groupValues[2].toDouble()
        }
        return null
    }

    /** Maps share text is usually "Place Name\nAddress\n<link>"; the first line is the name. */
    private fun sharedTextName(text: String): String? {
        val lines = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("http") && !it.startsWith("geo:") }
        return lines.firstOrNull()?.takeIf { it.length in 2..90 }
    }

    private fun cleanName(raw: String): String =
        raw.replace('+', ' ').replace(Regex("""\s+"""), " ").trim()
}

/** Follows Maps short-link redirects to the full place URL, then parses it. */
object MapsShareResolver {

    fun resolve(sharedText: String): MapsShareParser.Parsed? {
        val url = MapsShareParser.extractUrl(sharedText)
        if (url != null && MapsShareParser.isShortLink(url)) {
            val resolved = followRedirects(url)
            if (resolved != null) {
                // Keep the shared place name if the resolved URL has none.
                val parsed = MapsShareParser.parse(resolved)
                if (parsed != null) {
                    val fallbackName = MapsShareParser.parse(sharedText)?.name
                    return if (parsed.name == null && fallbackName != null) {
                        parsed.copy(name = fallbackName)
                    } else parsed
                }
            }
        }
        return MapsShareParser.parse(sharedText)
    }

    private fun followRedirects(start: String): String? {
        var current = start
        repeat(5) {
            val conn = runCatching { URL(current).openConnection() as HttpURLConnection }.getOrNull()
                ?: return null
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 5000
            conn.readTimeout = 6000
            conn.setRequestProperty("User-Agent", "KITT-HUD-V2/1.0 (Android)")
            try {
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (code in 300..399 && !location.isNullOrBlank()) {
                    current = URL(URL(current), location).toString()
                } else {
                    return current
                }
            } catch (e: Exception) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return current
    }
}
