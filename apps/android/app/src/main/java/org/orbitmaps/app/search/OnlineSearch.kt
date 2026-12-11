package org.orbitmaps.app.search

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.packs.InstalledRegion
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.orbitmaps.app.privacy.OnlinePurpose

/**
 * The Photon geocoder API (github.com/komoot/photon: open source, built on
 * OpenStreetMap, self-hostable; photon.komoot.io is the public instance):
 * request building and response parsing, pure and unit-tested.
 *
 * What a request carries: the query text, the language of the results
 * (English for now), a result limit and, as a location bias, the map centre
 * rounded to 2 decimals (about 1 km), so results near what the user looks at
 * come first without sending a precise position. With the centre go Photon's
 * two documented bias settings (docs/api-v1.md, "Location Bias"): `zoom`, the
 * radius around the centre to focus on, and `location_bias_scale`, how much a
 * place's prominence still counts against its distance. Photon's defaults
 * (zoom 12, scale 0.4) let a famous place far away outrank a small one nearby;
 * Orbit asks for a metro-area focus and little weight on prominence instead.
 */
object Photon {
    const val LIMIT = 6
    const val LANG = "en"

    /** The focus radius as a map zoom: about a metro area (Photon's default is 12, a city centre). */
    const val BIAS_ZOOM = 10

    /** How much prominence still counts (0 almost none, 1 as much as distance); Photon's default is 0.4. */
    const val BIAS_SCALE = "0.1"

    /** The request URL, or null when [base] is not an http(s) URL. */
    fun url(base: String, query: String, near: LngLat?, limit: Int = LIMIT, lang: String = LANG): HttpUrl? {
        val b = base.trim().toHttpUrlOrNull() ?: return null
        return b.newBuilder().apply {
            addQueryParameter("q", query.trim())
            addQueryParameter("limit", limit.toString())
            addQueryParameter("lang", lang)
            if (near != null) {
                addQueryParameter("lat", round(near.lat))
                addQueryParameter("lon", round(near.lon))
                addQueryParameter("zoom", BIAS_ZOOM.toString())
                addQueryParameter("location_bias_scale", BIAS_SCALE)
            }
        }.build()
    }

    private fun round(v: Double) = String.format(Locale.ROOT, "%.2f", v)

    /** Photon's GeoJSON FeatureCollection as hits, distances from [from]. Unreadable features are skipped. */
    fun parse(json: String, from: LngLat?): List<PlaceHit> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<PlaceHit>(features.length())
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lon = coords.optDouble(0)
            val lat = coords.optDouble(1)
            if (!lon.isFinite() || !lat.isFinite()) continue
            val p = f.optJSONObject("properties") ?: JSONObject()
            val name = name(p) ?: continue
            out += PlaceHit(
                name = name,
                kind = kind(p),
                lon = lon,
                lat = lat,
                rank = i,
                distanceM = from?.let { haversine(it, LngLat(lon, lat)) } ?: Double.POSITIVE_INFINITY,
                online = true,
                detail = detail(p, name),
            )
        }
        return out
    }

    /** The place's name; an address without one is "street housenumber". */
    private fun name(p: JSONObject): String? {
        p.str("name")?.let { return it }
        val street = p.str("street") ?: return null
        return listOfNotNull(street, p.str("housenumber")).joinToString(" ")
    }

    /** OSM's tag value ("restaurant", "city"), or Photon's type ("street", "house"). */
    private fun kind(p: JSONObject): String {
        val value = p.str("osm_value")?.takeIf { it != "yes" }
        return value ?: p.str("type") ?: "place"
    }

    /** District, city, state, country: what tells two places of the same name apart. */
    private fun detail(p: JSONObject, name: String): String? = listOf("district", "city", "state", "country")
        .mapNotNull { p.str(it) }
        .filter { !it.equals(name, ignoreCase = true) }
        .distinct()
        .joinToString(", ")
        .takeIf { it.isNotEmpty() }

    private fun JSONObject.str(key: String): String? = optString(key, "").trim().takeIf { it.isNotEmpty() }

    /** A kind label for the list: "bus_stop" → "Bus stop". */
    fun label(kind: String): String = kind.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.ROOT) }
}

/**
 * When a search goes online by itself (pure, unit-tested). By default never:
 * the query is sent to the online server only when the user taps "Search
 * online" for it. With "Also search online as you type" on
 * (OnlineAccess.searchAsYouType, privacy/OnlinePolicy) it goes online as the
 * user types, but only outside every downloaded region ([onTapOnly] is false).
 */
object OnlineSearchPolicy {
    /**
     * True when the query must not go online unasked: a downloaded region's
     * box holds [at] (the map centre, else the position), or nothing tells
     * where the user is and a region is downloaded.
     */
    fun onTapOnly(at: LngLat?, regions: List<InstalledRegion>): Boolean =
        if (at == null) regions.isNotEmpty() else regions.any { inBbox(it.pack.bbox, at) }
}

/**
 * Online hits near the search's bias point, and the far ones said to be far
 * (pure, unit-tested). Where OpenStreetMap has no match near the map centre
 * Photon still answers, with the best matches anywhere (a coworking brand
 * searched from Noida comes back from Mumbai or London): those are kept
 * apart instead of listed as if they were around the corner. Hits farther
 * than [NEAR_M] from the bias point are marked [PlaceHit.far], put after the
 * near ones, at most [MAX_FAR] of them, and always carry a distance. The list
 * does not show them until asked ([visible]): "Show results farther away (3)".
 */
object OnlineNearness {
    /** Farther than this from the bias point (the map centre) is "far away". */
    const val NEAR_M = 150_000.0

    /** Far matches listed at most, under the near ones. */
    const val MAX_FAR = 3

    /**
     * [hits] in Photon's order with the near ones first. Without a bias point
     * nothing is known to be far, so they stay as they are. A far hit with no
     * distance (no position to measure from) gets its distance from [bias].
     */
    fun arrange(hits: List<PlaceHit>, bias: LngLat?): List<PlaceHit> {
        if (bias == null) return hits
        val (near, far) = hits.partition { haversine(bias, LngLat(it.lon, it.lat)) <= NEAR_M }
        val marked = far.take(MAX_FAR).map { h ->
            val d = if (h.distanceM.isFinite()) h.distanceM else haversine(bias, LngLat(h.lon, h.lat))
            h.copy(far = true, distanceM = d)
        }
        return near + marked
    }

    /**
     * The heading over the far hits of [results] once they are shown: "Far away" under hits
     * that are near, or, when there are none, "No matches nearby online", so the far ones are
     * not read as an answer for here. Null without far hits.
     */
    fun heading(results: List<PlaceHit>): String? = when {
        results.none { it.far } -> null
        results.all { it.far } -> NONE_NEAR
        else -> FAR
    }

    /**
     * What the result list shows of [results]: offline and near online hits always; the far
     * ones only once the user asked for them ([showFar]), and until then only counted, for the
     * "Show results farther away (n)" row.
     *
     * @property shown the rows to list, near ones first.
     * @property hiddenFar how many far hits wait behind the row (0: no row).
     * @property noneNear nothing near was found: the list says [NONE_NEAR] first.
     * @property farFrom the index in [shown] of the first far hit, with [FAR] over it when near hits come before; -1 when none is shown.
     */
    data class Visible(val shown: List<PlaceHit>, val hiddenFar: Int, val noneNear: Boolean, val farFrom: Int)

    fun visible(results: List<PlaceHit>, showFar: Boolean): Visible {
        val (far, near) = results.partition { it.far }
        if (far.isEmpty()) return Visible(results, 0, noneNear = false, farFrom = -1)
        return if (showFar) {
            Visible(near + far, 0, noneNear = near.isEmpty(), farFrom = near.size)
        } else {
            Visible(near, far.size, noneNear = near.isEmpty(), farFrom = -1)
        }
    }

    /** The row that shows the far hits. */
    fun revealLabel(count: Int): String = "Show results farther away ($count)"

    /** What a screen reader says for that row: how many, and how far. */
    fun revealDescription(count: Int): String =
        "Show $count ${if (count == 1) "result" else "results"} more than ${(NEAR_M / 1000).toInt()} km away"

    const val FAR = "Far away"
    const val NONE_NEAR = "No matches nearby online"
}

/** Offline hits first, then the online ones that are not the same place again. */
object SearchMerge {
    /** Same name within this distance: the same place, already listed from the offline index. */
    const val SAME_PLACE_M = 300.0

    fun merge(offline: List<PlaceHit>, online: List<PlaceHit>, maxOnline: Int = Photon.LIMIT): List<PlaceHit> {
        val extra = online.filter { o ->
            offline.none { it.name.equals(o.name, ignoreCase = true) && haversine(LngLat(it.lon, it.lat), LngLat(o.lon, o.lat)) < SAME_PLACE_M }
        }.take(maxOnline)
        return offline + extra
    }
}

/**
 * Online search requests, at most one in flight: the next one waits until
 * the previous is cancelled or answered. The view model debounces
 * ([DEBOUNCE_MS] after the last keystroke) and cancels the request of an
 * older query, which cancels its HTTP call.
 */
class OnlineSearch(http: OkHttpClient, private val userAgent: String, callTimeoutMs: Long = CALL_TIMEOUT_MS) {
    // The whole call has a time limit: on a slow network "Searching online…" turns into
    // "Online search could not be reached" (with Try again) instead of spinning for up to 45 s.
    private val http: OkHttpClient = http.newBuilder().callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS).build()
    private val inFlight = Mutex()

    /** Hits for [query] from the Photon server at [base]; throws IOException when it cannot be reached. */
    suspend fun search(base: String, query: String, near: LngLat?, from: LngLat?): List<PlaceHit> {
        val url = Photon.url(base, query, near) ?: throw IOException("Not a search server address: $base")
        val request = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").tag(OnlinePurpose::class.java, OnlinePurpose.SEARCH).get().build()
        val body = inFlight.withLock { http.newCall(request).await() }
        return Photon.parse(body, from)
    }

    companion object {
        /** Photon's fair-use policy asks for no request per keystroke. */
        const val DEBOUNCE_MS = 400L

        /** Shorter queries match too much to be worth a request. */
        const val MIN_QUERY = 3

        /** The longest one online search may take, connecting and reading included. */
        const val CALL_TIMEOUT_MS = 12_000L

        private suspend fun Call.await(): String = suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                            it.body.string()
                        }
                    }
                    result.onSuccess { if (cont.isActive) cont.resume(it) }
                        .onFailure { e -> if (cont.isActive) cont.resumeWithException(e as? IOException ?: IOException(e)) }
                }
            })
        }
    }
}
