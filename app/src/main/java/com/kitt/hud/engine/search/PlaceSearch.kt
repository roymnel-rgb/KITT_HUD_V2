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

enum class PlaceKind { ADDRESS, STREET, POI, FUEL, FOOD, LODGING, PARKING, SHOP, CITY, OTHER }

data class Place(
    val name: String,
    val subtitle: String,
    val lat: Double,
    val lng: Double,
    val kind: PlaceKind = PlaceKind.OTHER
) {
    val latLng: LatLng get() = LatLng(lat, lng)
}

/** Parses the US Census Bureau one-line address geocoder (free, no key). */
object CensusParser {
    private val streetAddress = Regex("""^\s*\d+[A-Za-z]?\s+\S+""")
    private val stateToken = Regex("""(,\s*|\s)(A[LKZR]|C[AOT]|D[CE]|FL|GA|HI|I[ADLN]|K[SY]|LA|M[ADEINOST]|N[CDEHJMVY]|O[HKR]|PA|RI|S[CD]|T[NX]|UT|V[AT]|W[AIVY])(\s|,|$|\d)""", RegexOption.IGNORE_CASE)

    /** True for things like "123 Main St" (house number followed by a street name). */
    fun looksLikeStreetAddress(q: String): Boolean = streetAddress.containsMatchIn(q) && q.trim().length >= 6

    fun mentionsState(q: String): Boolean = stateToken.containsMatchIn(q) || q.contains("georgia", ignoreCase = true)

    fun parse(json: String): List<Place> {
        val matches = MiniJson.parse(json).asObj()?.get("result").asObj()?.get("addressMatches").asList() ?: return emptyList()
        return matches.mapNotNull { m ->
            val o = m.asObj() ?: return@mapNotNull null
            val full = o.str("matchedAddress") ?: return@mapNotNull null
            val c = o["coordinates"].asObj() ?: return@mapNotNull null
            val lng = c.num("x") ?: return@mapNotNull null
            val lat = c.num("y") ?: return@mapNotNull null
            val name = full.substringBefore(",").trim().lowercase().split(" ")
                .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            val sub = full.substringAfter(",", "").trim()
            Place(name = name, subtitle = sub, lat = lat, lng = lng, kind = PlaceKind.ADDRESS)
        }
    }
}

/** Parses Photon (OpenStreetMap geocoder) GeoJSON into [Place]s. */
object PhotonParser {
    fun parse(json: String): List<Place> {
        val root = MiniJson.parse(json).asObj() ?: return emptyList()
        val seen = HashSet<String>()
        return root["features"].asList().mapNotNull { f ->
            val feature = f.asObj() ?: return@mapNotNull null
            val coords = feature["geometry"].asObj()?.get("coordinates").asList()
            val lon = (coords.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
            val lat = (coords.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
            val p = feature["properties"].asObj() ?: return@mapNotNull null
            val street = p.str("street")
            val house = p.str("housenumber")
            val streetLine = listOfNotNull(house, street).joinToString(" ").ifBlank { null }
            val name = p.str("name") ?: streetLine ?: return@mapNotNull null
            val locality = p.str("city") ?: p.str("town") ?: p.str("village") ?: p.str("district") ?: p.str("county")
            val parts = listOfNotNull(
                streetLine.takeIf { it != name },
                locality.takeIf { it != name },
                p.str("state"),
                p.str("country")
            )
            val subtitle = parts.distinct().joinToString(", ")
            // Photon returns near-duplicates for the same object; keep the first.
            if (!seen.add("$name|$subtitle")) return@mapNotNull null
            Place(name, subtitle, lat, lon, kindOf(p.str("osm_key"), p.str("osm_value"), p.str("type")))
        }
    }

    fun kindOf(key: String?, value: String?, type: String?): PlaceKind = when {
        key == "amenity" && value in setOf("fuel", "charging_station") -> PlaceKind.FUEL
        key == "amenity" && value in setOf("restaurant", "cafe", "fast_food", "bar", "pub", "food_court") -> PlaceKind.FOOD
        key == "amenity" && value == "parking" -> PlaceKind.PARKING
        key == "tourism" && value in setOf("hotel", "motel", "hostel", "guest_house") -> PlaceKind.LODGING
        key == "shop" -> PlaceKind.SHOP
        key == "highway" -> PlaceKind.STREET
        key == "building" || key == "place" && value in setOf("house") -> PlaceKind.ADDRESS
        key == "place" -> PlaceKind.CITY
        type == "house" -> PlaceKind.ADDRESS
        type == "street" -> PlaceKind.STREET
        type == "city" || type == "district" || type == "locality" -> PlaceKind.CITY
        key != null -> PlaceKind.POI
        else -> PlaceKind.OTHER
    }
}

sealed interface SearchResult {
    data class Found(val places: List<Place>) : SearchResult
    data class Unavailable(val reason: String) : SearchResult
}

/**
 * Online place search (addresses, streets, POIs) via the public Photon geocoder, which is built
 * for search-as-you-type on OpenStreetMap data and needs no API key or billing. Callers must
 * debounce keystrokes. When offline the UI falls back to saved places and recents.
 */
class PlaceSearchRepository(
    private val fetch: (String) -> String = ::httpGet,
    private val baseUrl: String = "https://photon.komoot.io/api/",
    private val censusBaseUrl: String = "https://geocoding.geo.census.gov/geocoder/locations/onelineaddress",
    /** Optional Google address search (explicit tap, capped); null when not set up. */
    val google: GoogleGeocoder? = null
) {
    fun search(query: String, near: LatLng?, limit: Int = 8): SearchResult {
        val q = query.trim()
        if (q.length < 2) return SearchResult.Found(emptyList())

        // House-number addresses: the US Census geocoder (free, no key) interpolates along TIGER street
        // ranges, so it finds street numbers that OpenStreetMap has never been given.
        var censusPlaces = emptyList<Place>()
        var censusFailed = false
        if (CensusParser.looksLikeStreetAddress(q)) {
            try {
                censusPlaces = censusLookup(q)
                if (censusPlaces.isEmpty() && !CensusParser.mentionsState(q)) {
                    censusPlaces = censusLookup("$q, $DEFAULT_STATE")
                }
            } catch (e: Exception) {
                censusFailed = true
            }
        }

        val url = buildString {
            append(baseUrl).append("?q=").append(URLEncoder.encode(q, "UTF-8"))
            append("&limit=").append(limit).append("&lang=en")
            if (near != null) append("&lat=").append(near.lat).append("&lon=").append(near.lng)
        }
        return try {
            val photon = PhotonParser.parse(fetch(url))
            SearchResult.Found((censusPlaces + photon).distinctBy { "%.4f|%.4f".format(it.lat, it.lng) + it.name })
        } catch (e: Exception) {
            if (censusPlaces.isNotEmpty()) SearchResult.Found(censusPlaces)
            else SearchResult.Unavailable(e.message ?: "SEARCH OFFLINE")
        }
    }

    private fun censusLookup(address: String): List<Place> {
        val url = censusBaseUrl + "?address=" + URLEncoder.encode(address, "UTF-8") +
            "&benchmark=Public_AR_Current&format=json"
        return CensusParser.parse(fetch(url))
    }

    companion object {
        /** Offline maps are for Georgia, so a street address without a state is tried there second. */
        private const val DEFAULT_STATE = "GA"

        fun httpGet(url: String): String {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 6000
            c.setRequestProperty("User-Agent", "KITT-HUD-V2/1.0 (Android)")
            try {
                if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
                return c.inputStream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        }
    }
}

/** Minimal key/value seam so history logic is JVM-testable (SharedPreferences implements it via an adapter). */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

/** Recent destinations and saved places (home/work/favourites) that work with no connection. */
class PlaceHistory(private val store: KeyValueStore, private val maxRecents: Int = 12) {

    fun recents(): List<Place> = read(KEY_RECENTS)
    fun saved(): List<Place> = read(KEY_SAVED)

    fun addRecent(p: Place) {
        val list = (listOf(p) + recents().filterNot { sameSpot(it, p) }).take(maxRecents)
        write(KEY_RECENTS, list)
    }

    fun toggleSaved(p: Place) {
        val cur = saved()
        write(KEY_SAVED, if (cur.any { sameSpot(it, p) }) cur.filterNot { sameSpot(it, p) } else listOf(p) + cur)
    }

    fun isSaved(p: Place): Boolean = saved().any { sameSpot(it, p) }

    /** Case-insensitive match over saved + recent names, used offline. */
    fun filter(query: String): List<Place> {
        val q = query.trim().lowercase()
        val all = (saved() + recents()).distinctBy { "${it.name}|${it.lat}|${it.lng}" }
        return if (q.isEmpty()) all else all.filter { (it.name + " " + it.subtitle).lowercase().contains(q) }
    }

    private fun sameSpot(a: Place, b: Place) = a.name == b.name && Math.abs(a.lat - b.lat) < 1e-4 && Math.abs(a.lng - b.lng) < 1e-4

    private fun read(key: String): List<Place> {
        val raw = store.get(key) ?: return emptyList()
        return try {
            MiniJson.parse(raw).asList().mapNotNull { e ->
                val o = e.asObj() ?: return@mapNotNull null
                Place(
                    o.str("n") ?: return@mapNotNull null, o.str("s") ?: "",
                    o.num("la") ?: return@mapNotNull null, o.num("lo") ?: return@mapNotNull null,
                    runCatching { PlaceKind.valueOf(o.str("k") ?: "OTHER") }.getOrDefault(PlaceKind.OTHER)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(key: String, list: List<Place>) {
        store.put(key, MiniJson.write(list.map {
            linkedMapOf<String, Any?>("n" to it.name, "s" to it.subtitle, "la" to it.lat, "lo" to it.lng, "k" to it.kind.name)
        }))
    }

    private companion object {
        const val KEY_RECENTS = "recents"
        const val KEY_SAVED = "saved"
    }
}
