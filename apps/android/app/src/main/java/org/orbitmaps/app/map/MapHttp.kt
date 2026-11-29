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
    fun assetFor(url: String, bundled: Set<String>, templates: List<String> = TEMPLATES): String? {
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
            val range = middle.substring(slash + 1)
            val key = "$stack/$range"
            return if (key in bundled) "glyphs/$key.pbf" else null
        }
        return null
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

/** Answers bundled glyph ranges from the APK ([BundledGlyphs]); every other request goes on unchanged. */
class BundledGlyphInterceptor(private val assets: AssetManager, private val bundled: Set<String>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val asset = BundledGlyphs.assetFor(request.url.toString(), bundled) ?: return chain.proceed(request)
        val bytes = runCatching { assets.open(asset).use { it.readBytes() } }.getOrNull() ?: return chain.proceed(request)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Cache-Control", "max-age=31536000")
            .body(bytes.toResponseBody("application/x-protobuf".toMediaType()))
            .build()
    }
}

/**
 * MapLibre's HTTP client (it fetches only what the style names: online tiles,
 * TileJSON and glyphs on the online map; nothing for a downloaded region,
 * which is read from a local file). Installed once, before the first style:
 * MapLibre's own settings (20 requests per host) plus [BundledGlyphInterceptor].
 * No extra headers, no cookies, no other hosts.
 */
object MapHttp {
    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val assets = context.applicationContext.assets
        val bundled = runCatching { BundledGlyphs.list(assets) }.getOrDefault(emptySet())
        val client = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 })
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(BundledGlyphInterceptor(assets, bundled))
            .build()
        HttpRequestUtil.setOkHttpClient(client)
    }
}
