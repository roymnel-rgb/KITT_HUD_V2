package com.kitt.hud.engine.route

import android.content.Context
import android.net.Uri
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.config.ValhallaConfigFactory
import java.io.File

/**
 * On-device Valhalla (via valhalla-mobile). Routing tiles are a single tile-extract tar built
 * on a PC with tools/valhalla/build_tiles.sh and copied or imported into the app's files folder.
 */
class ValhallaEngine(private val context: Context) : ValhallaGateway {

    private var engine: Valhalla? = null

    val tilesFile: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "valhalla/tiles.tar")

    override val isReady: Boolean get() = tilesFile.isFile && tilesFile.length() > 0L

    @Synchronized
    private fun engine(): Valhalla {
        engine?.let { return it }
        val created = Valhalla(context, ValhallaConfigFactory.usingTileExtract(tilesFile.absolutePath))
        engine = created
        return created
    }

    override fun route(requestJson: String): String = engine().routeRaw(requestJson)

    override fun traceAttributes(requestJson: String): String = engine().traceAttributesRaw(requestJson)

    /** Copies a user-picked tile extract into place and restarts the engine on next use. */
    @Synchronized
    fun importTiles(uri: Uri): Result<Long> = runCatching {
        close()
        val target = tilesFile
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "tiles.tar.part")
        val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        }
        require(bytes > 1024) { "File is too small to be a Valhalla tile extract" }
        if (target.exists()) target.delete()
        check(tmp.renameTo(target)) { "Could not install map data" }
        bytes
    }

    @Synchronized
    fun close() {
        runCatching { engine?.close() }
        engine = null
    }
}
