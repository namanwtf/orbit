package org.orbitmaps.app.routing

import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.ValhallaException
import java.io.File

/**
 * Valhalla compiled for Android (valhalla-mobile, MIT): the same engine as the
 * server, as a native library, reading the pack's routing tiles (its tile tar, or
 * the folder of gzip-compressed tiles split out of it) through the config written
 * by [ValhallaConfigWriter].
 *
 * Network: valhalla-mobile can fetch tiles over HTTP, but only when the config
 * has `mjolnir.tile_url`, which [ValhallaConfigWriter] always removes. Routing
 * here never touches the network.
 */
class ValhallaMobileEngine private constructor(private val valhalla: Valhalla) : RouteEngine {

    override fun route(requestJson: String): String =
        try {
            valhalla.routeRaw(requestJson)
        } catch (e: ValhallaException) {
            throw OfflineRoutingException.fromEngine(e.message, e)
        }

    override fun traceAttributes(requestJson: String): String? =
        try {
            valhalla.traceAttributesRaw(requestJson)
        } catch (e: ValhallaException) {
            null
        }

    override fun close() = valhalla.close()

    companion object : RouteEngineFactory {
        override fun open(config: File): RouteEngine = ValhallaMobileEngine(Valhalla(config.absolutePath))
    }
}
