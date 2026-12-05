package org.orbitmaps.app.places

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat

/** A short link that arrived and waits for the user's yes, with what the phone alone made of it. */
data class PendingShortLink(
    val url: String,
    val uri: String?,
    val text: String?,
    val subject: String?,
    val offline: LinkTarget?,
    val reference: LngLat?,
)

/**
 * The question "This is a short link … Open?" and the request that follows a
 * yes ([ShortLinks]). Holds at most one pending link; a newer one replaces it.
 * The request runs on [io] (it blocks), never on the main thread.
 */
class ShortLinkFlow(
    private val transport: ShortLinks.Transport = HttpUrlTransport(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val state = MutableStateFlow<PendingShortLink?>(null)
    val pending: StateFlow<PendingShortLink?> = state.asStateFlow()

    fun ask(link: PendingShortLink) {
        state.value = link
    }

    /** Takes the pending link (the user answered); null when none waits. */
    fun take(): PendingShortLink? = state.getAndUpdate { null }

    fun cancel() {
        state.value = null
    }

    /** Asks where [link] points and reads the answer; what to show for it. */
    suspend fun lookup(link: PendingShortLink): LinkTarget? = withContext(io) {
        ShortLinks.finish(ShortLinks.resolve(link.url, transport), link.url, link.uri, link.text, link.subject, link.offline, link.reference)
    }
}
