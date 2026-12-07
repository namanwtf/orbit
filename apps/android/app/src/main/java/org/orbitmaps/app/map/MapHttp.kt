package org.orbitmaps.app.map

import android.content.Context
import android.content.res.AssetManager
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.module.http.HttpRequestUtil
import org.orbitmaps.app.privacy.OnlineSource
import org.orbitmaps.app.privacy.WentOnlineRecorder
import org.orbitmaps.app.settings.OnlineAccess
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Glyph ranges the APK carries (assets/glyphs/<font stack>/<range>.pbf),
 * matched against requests for an online glyph server's template (pure,
 * unit-tested). On the online map the style names OpenFreeMap's glyph server,
 * so labels in any script can be drawn; the ranges bundled here (Latin,
 * Greek, Cyrillic, punctuation) are answered from the APK instead, so the
 * common labels cost no request and still draw when the connection drops.
 */
object BundledGlyphs {
    /** Online glyph templates whose requests may be answered from the APK. */
    val TEMPLATES = listOf(OrbitStyle.OPENFREEMAP_GLYPHS)

    /**
     * The asset path for [url] when it asks one of [templates] for a range in
     * [bundled] ("Noto Sans Regular/0-255" entries), else null (fetched online).
     */
    fun assetFor(url: String, bundled: Set<String>, templates: List<String> = TEMPLATES): String? =
        rangeOf(url, templates)?.takeIf { it in bundled }?.let { "glyphs/$it.pbf" }

    /** "Noto Sans Regular/0-255" when [url] asks one of [templates] for a glyph range, else null. */
    fun rangeOf(url: String, templates: List<String> = TEMPLATES): String? {
        for (t in templates) {
            val i = t.indexOf("{fontstack}/{range}")
            if (i < 0) continue
            val prefix = t.substring(0, i)
            val suffix = t.substring(i + "{fontstack}/{range}".length)
            if (!url.startsWith(prefix) || !url.endsWith(suffix) || url.length <= prefix.length + suffix.length) continue
            val middle = url.substring(prefix.length, url.length - suffix.length)
            val slash = middle.lastIndexOf('/')
            if (slash <= 0) continue
            val stack = runCatching { URLDecoder.decode(middle.substring(0, slash).replace("+", "%2B"), "UTF-8") }.getOrNull() ?: continue
            return "$stack/${middle.substring(slash + 1)}"
        }
        return null
    }

    /** What to do with a request: answer it from the APK, answer it "not found" without the network, or let it through. */
    sealed interface Route {
        data class Asset(val path: String) : Route
        data object Withheld : Route
        data object Network : Route
    }

    /**
     * [Route] for [url]: a bundled range from the APK; another range of an
     * online glyph template only while [online] tiles are in the map's
     * stack ([MapHttp.onlineGlyphs]), else "not found" (MapLibre then draws
     * the label without those characters, as with the bundled glyphs);
     * anything else (tiles, a glyph server the user set) unchanged.
     */
    fun route(url: String, bundled: Set<String>, online: Boolean, templates: List<String> = TEMPLATES): Route {
        val range = rangeOf(url, templates) ?: return Route.Network
        return when {
            range in bundled -> Route.Asset("glyphs/$range.pbf")
            online -> Route.Network
            else -> Route.Withheld
        }
    }

    /** "Noto Sans Regular/0-255" for every bundled range file. */
    fun list(assets: AssetManager): Set<String> = buildSet {
        for (stack in assets.list("glyphs").orEmpty()) {
            for (file in assets.list("glyphs/$stack").orEmpty()) {
                if (file.endsWith(".pbf")) add("$stack/${file.removeSuffix(".pbf")}")
            }
        }
    }
}

/**
 * Answers bundled glyph ranges from the APK and withholds online glyph
 * ranges while no online source is drawn ([BundledGlyphs.route]); every
 * other request goes on unchanged.
 */
class BundledGlyphInterceptor(
    private val assets: AssetManager,
    private val bundled: Set<String>,
    private val online: () -> Boolean = { true },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val allowed = online()
        val asset = when (val route = BundledGlyphs.route(request.url.toString(), bundled, allowed)) {
            BundledGlyphs.Route.Network -> return chain.proceed(request)
            BundledGlyphs.Route.Withheld -> return notFound(request)
            is BundledGlyphs.Route.Asset -> route.path
        }
        val bytes = runCatching { assets.open(asset).use { it.readBytes() } }.getOrNull()
            ?: return if (allowed) chain.proceed(request) else notFound(request)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Cache-Control", "max-age=31536000")
            .body(bytes.toResponseBody("application/x-protobuf".toMediaType()))
            .build()
    }

    /** MapLibre takes a 404 for a glyph range as "no glyphs here" (not an error to retry). Not cached: online later, it is asked again. */
    private fun notFound(request: okhttp3.Request): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(404)
        .message("Not Found")
        .header("Cache-Control", "no-cache, no-store, max-age=0")
        .header("Expires", "Thu, 01 Jan 1970 00:00:00 GMT")
        .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
        .build()
}

/**
 * Replaces the User-Agent MapLibre puts on every request with Orbit's neutral
 * one ([OnlineAccess.NEUTRAL_USER_AGENT], the same as the update check). MapLibre's
 * own reads "<application id>/<version> (<build number>) MapLibre Android/<version>
 * (<commit>) Android/<API level> (<processor>)", which would tell the tile server
 * the phone's Android version and processor type with every tile.
 */
class NeutralUserAgentInterceptor(private val userAgent: String = OnlineAccess.NEUTRAL_USER_AGENT) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
}

/**
 * MapLibre's HTTP client (it fetches only what the style names: online tiles,
 * TileJSON and glyphs while the online map is in the view's stack; nothing
 * for a downloaded region, which is read from a local file). Installed once, before the first style:
 * MapLibre's own settings (20 requests per host) plus [NeutralUserAgentInterceptor] and
 * [BundledGlyphInterceptor]. No cookies, no other hosts.
 */
object MapHttp {
    private val installed = AtomicBoolean(false)

    /** Which maps (the phone's, the car screen's) have an online source in their stack; each [MapController] sets its own. */
    val onlineMaps = OnlineMaps()

    /**
     * True while some map's stack has an online source ([onlineMaps]). False:
     * online glyph ranges are answered "not found", so views inside downloaded
     * regions send nothing, not even for a label in a script the APK does not
     * bundle.
     */
    val onlineGlyphs: Boolean get() = onlineMaps.any()

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val assets = context.applicationContext.assets
        val bundled = runCatching { BundledGlyphs.list(assets) }.getOrDefault(emptySet())
        val client = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 })
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(NeutralUserAgentInterceptor())
            .addInterceptor(BundledGlyphInterceptor(assets, bundled) { onlineGlyphs })
            // Went online (Settings › Privacy): every tile, TileJSON and glyph request that reaches the network.
            .eventListenerFactory(WentOnlineRecorder.factory(OnlineSource.MAP))
            .build()
        HttpRequestUtil.setOkHttpClient(client)
    }
}

/**
 * One flag per map: whether its applied stack has an online source. MapLibre's
 * HTTP client is one per process and cannot tell which map asks for a glyph
 * range, so online glyphs are let through while any map has an online source
 * and withheld once none has. A map that leaves the screen for good clears its
 * flag ([MapController]); maps are held weakly, so a map that is gone cannot
 * keep the flag on.
 */
class OnlineMaps {
    private val online = java.util.WeakHashMap<Any, Unit>()

    @Synchronized
    fun set(map: Any, on: Boolean) {
        if (on) online[map] = Unit else online.remove(map)
    }

    @Synchronized
    fun any(): Boolean = online.isNotEmpty()
}
