package com.kitt.hud.engine.map

/**
 * Where trip-map tiles come from. CARTO now watermarks keyless requests ("API KEY REQUIRED"), so the
 * dark CARTO map is used only when the user has entered their own free CARTO key; otherwise OpenStreetMap.
 * The key lives on the phone only (never in the repo).
 */
object MapTileSources {
    data class Source(val id: String, val url: String)

    const val KEY_SIGNUP_URL = "https://carto.com/basemaps/apikey/"

    /** Accepts a bare key or a whole tile URL pasted from CARTO's email (".../{z}/{x}/{y}.png?key=ABC"). */
    fun cleanKey(raw: String): String {
        var s = raw.trim().trim('"', '\'', '`')
        val i = s.indexOf("key=")
        if (i >= 0) s = s.substring(i + 4)
        s = s.substringBefore('&').substringBefore('#').trim()
        return s.filter { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }
    }

    /** Cache folder name; differs per key so tiles fetched with a wrong key can never be reused. */
    fun cartoId(key: String): String = "carto_" + Integer.toHexString(key.hashCode())

    fun sources(z: Int, x: Int, y: Int, cartoKey: String): List<Source> {
        val out = ArrayList<Source>(2)
        val k = cleanKey(cartoKey)
        if (k.isNotEmpty()) {
            out.add(Source(cartoId(k), "https://basemaps.cartocdn.com/rastertiles/dark_all/$z/$x/$y.png?key=$k"))
        }
        out.add(Source("osm", "https://tile.openstreetmap.org/$z/$x/$y.png"))
        return out
    }
}
