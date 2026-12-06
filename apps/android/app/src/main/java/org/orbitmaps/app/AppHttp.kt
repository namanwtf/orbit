package org.orbitmaps.app

import okhttp3.OkHttpClient
import org.orbitmaps.app.map.NeutralUserAgentInterceptor
import java.util.concurrent.TimeUnit

/**
 * The app's one HTTP client ([OrbitApp.http]): region list and pack downloads,
 * timetables, online search and routing, map reports and the update check all
 * use it or a copy of it (`newBuilder()`), so every one of their requests goes
 * out with the same neutral User-Agent ([NeutralUserAgentInterceptor]), whatever
 * the caller or a library (OkHttp's own `okhttp/<version>`, Ferrostar) put there.
 * No cookie jar, no cache. The map's own client is map/MapHttp.
 */
object AppHttp {
    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(NeutralUserAgentInterceptor())
        .build()
}
