package org.orbitmaps.app.places

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.URI
import java.net.URLDecoder

/**
 * Short map links (`maps.app.goo.gl/…`, `goo.gl/maps/…`, `g.co/kgs/…`) hide the
 * place behind a redirect, so only the service that made them can say where
 * they point. This is the one place Orbit asks, and only after the user said
 * yes (or turned on "Always open short links") and never in Private mode.
 *
 * The asking is [resolve]: one HTTPS request per hop, redirects followed by
 * hand (at most [MAX_HOPS]) and only to Google's own hosts, nothing read from
 * the answer but its `Location` header, nothing stored. The request itself
 * goes through a [Transport] (real one: [HttpUrlTransport]), so the logic here
 * is plain, testable string work. The long link it ends at is then read
 * offline by [MapLinks] like any other link.
 */
object ShortLinks {
    const val MAX_HOPS = 5

    const val PROMPT = "This is a short link. Orbit asks the link service (maps.app.goo.gl) where it points: one online request, and only the link is sent. Open?"
    const val ASKING = "Asking the link service where the short link points…"
    const val PRIVATE_MODE = "This is a short link. Private mode is on, so Orbit does not ask the link service where it points. Turn Private mode off in Settings, or share the place's coordinates instead."
    const val PRIVATE_NAME_NOTE = "Private mode is on, so the short link was not opened. Orbit searched its offline index for the place name instead."
    const val UNREACHABLE = "Orbit could not reach the link service to read the short link."
    const val NO_REDIRECT = "The short link did not point anywhere Orbit can read."
    const val TOO_MANY = "The short link led through too many redirects."
    const val NO_PLACE = "The link points to a place known only by the map service's internal id, with no position in the link. Share the place's coordinates, or its name, instead."

    private val URL = Regex("(?i)https?://[^\\s<>\"]+")

    /**
     * A request for [url]: its status and `Location` header, never the body. [url] is the
     * parsed link that [isShort] checked, so what is requested is exactly what was checked.
     */
    fun interface Transport {
        @Throws(IOException::class)
        fun get(url: HttpUrl): Reply
    }

    data class Reply(val status: Int, val location: String?)

    sealed interface Resolution {
        /** The long link the short one stands for; [hops] requests were made. */
        data class Found(val url: String, val hops: Int) : Resolution
        data class Failed(val reason: String) : Resolution
    }

    // ---- Recognising ---------------------------------------------------------------

    /**
     * [url] as the HTTP client reads it, or null when it is not an http(s) URL or could be read
     * as two different hosts: a backslash (the client reads it as `/`, other parsers as part of a
     * user name) or a user name or password (`https://a@b/`). Short links have neither.
     */
    fun parse(url: String): HttpUrl? {
        if (url.any { it == '\\' || it.isWhitespace() || it.isISOControl() }) return null
        val u = url.toHttpUrlOrNull() ?: return null
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return null
        if ('@' in url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }) return null
        return u
    }

    private fun host(url: String): String? = parse(url)?.let(::host)

    private fun host(u: HttpUrl): String? = u.host.lowercase().trimEnd('.').ifEmpty { null }

    /** Whether [url] is a short map link. */
    fun isShort(url: String): Boolean = parse(url)?.let(::isShort) == true

    /** Whether the parsed [u] is a short map link (the one form ever requested). */
    fun isShort(u: HttpUrl): Boolean {
        val h = host(u) ?: return false
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return false
        val p = u.encodedPath
        return h == "maps.app.goo.gl" && p.length > 1 ||
            h == "goo.gl" && p.startsWith("/maps/") ||
            h == "g.co" && p.startsWith("/kgs/")
    }

    /** The first short map link in [text] (a link on its own or inside shared text), or null. */
    fun find(text: String?): String? {
        if (text.isNullOrEmpty()) return null
        for (m in URL.findAll(text)) {
            val u = trimTrailing(m.value)
            if (isShort(u)) return u
        }
        return null
    }

    private fun trimTrailing(u: String): String = u.trimEnd('.', ',', ';', '!', '?', ':', '\'', '”', '’', ')')

    /** Hosts a short link may lead to: Google's own. Nothing else is ever requested. */
    fun isGoogleHost(h: String): Boolean =
        h == "goo.gl" || h.endsWith(".goo.gl") || h == "g.co" || MapLinks.isGoogleHost(h)

    /**
     * Whether what the offline read gave for a link or text means the place
     * hides behind a short link: nothing found, or only a name search on the
     * text next to the link.
     */
    fun needsLookup(offline: LinkTarget?): Boolean =
        offline == null || offline is LinkTarget.Unresolved || offline is LinkTarget.Search && offline.note != null

    // ---- Resolving -------------------------------------------------------------------

    /** The `continue` link of Google's cookie-consent page (`consent.google.com/m?continue=…`). */
    fun consentTarget(url: String): String? {
        val h = host(url) ?: return null
        if (!h.startsWith("consent.") || !isGoogleHost(h)) return null
        val query = url.substringAfter('?', "").substringBefore('#')
        for (pair in query.split('&')) {
            if (pair.substringBefore('=') != "continue") continue
            val v = runCatching { URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8") }.getOrNull() ?: return null
            return v.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }
        return null
    }

    /** [location] as an absolute https URL relative to [base], or null when it cannot be. */
    fun absolute(base: String, location: String): String? {
        val loc = location.trim()
        val abs = when {
            loc.startsWith("https://", ignoreCase = true) -> loc
            loc.startsWith("http://", ignoreCase = true) -> "https://" + loc.substring(7)
            loc.startsWith("//") -> "https:$loc"
            loc.startsWith("/") -> "https://" + (host(base) ?: return null) + loc
            else -> return null
        }
        return abs.takeIf { runCatching { URI(abs.substringBefore('#').replace(" ", "%20")) }.isSuccess }
    }

    /** Follows [start] by hand, as described on [ShortLinks]. Never throws. */
    fun resolve(start: String, transport: Transport): Resolution {
        var url = start
        var hops = 0
        var consents = 0
        while (true) {
            val consent = consentTarget(url)
            if (consent != null) {
                // The page behind the consent wall is the long link: read, not requested.
                if (++consents > MAX_HOPS) return Resolution.Failed(TOO_MANY)
                url = consent
                continue
            }
            // Not a short link: a long link (or somewhere else); read offline, never requested.
            // The parsed form that was checked is the one requested (never the text re-read elsewhere).
            val checked = parse(url)?.takeIf(::isShort) ?: return Resolution.Found(url, hops)
            if (hops >= MAX_HOPS) return Resolution.Failed(TOO_MANY)
            val reply = try {
                hops++
                transport.get(checked)
            } catch (e: IOException) {
                return Resolution.Failed(UNREACHABLE)
            } catch (e: RuntimeException) {
                return Resolution.Failed(UNREACHABLE)
            }
            if (reply.status !in REDIRECTS) return Resolution.Failed(NO_REDIRECT)
            val next = reply.location?.let { absolute(checked.toString(), it) } ?: return Resolution.Failed(NO_REDIRECT)
            url = next
        }
    }

    private val REDIRECTS = setOf(301, 302, 303, 307, 308)

    // ---- After the answer ----------------------------------------------------------------

    /**
     * What to show for a short link's [resolution]: the long link read like any
     * other, or, when asking failed or the link has no usable position, the
     * [offline] reading (a name search from the text around the link) with the
     * reason said.
     *
     * [uri] is the link as opened (ACTION_VIEW); otherwise [text] is the shared
     * text with [shortUrl] in it, and the long link takes its place so the name
     * next to it still labels the place.
     */
    fun finish(
        resolution: Resolution,
        shortUrl: String,
        uri: String?,
        text: String?,
        subject: String?,
        offline: LinkTarget?,
        reference: org.orbitmaps.app.geo.LngLat?,
    ): LinkTarget? {
        fun fallback(reason: String): LinkTarget? = when (offline) {
            is LinkTarget.Search -> offline.copy(note = reason)
            else -> LinkTarget.Unresolved(reason)
        }
        return when (resolution) {
            is Resolution.Failed -> fallback(resolution.reason)
            is Resolution.Found -> {
                val read = if (uri != null) SharedText.open(resolution.url, null, subject, reference)
                else SharedText.resolve(text?.replace(shortUrl, resolution.url), subject, reference)
                when {
                    read is LinkTarget.Point -> read
                    read is LinkTarget.Search && read.note == null -> read
                    read is LinkTarget.Search -> read.copy(note = "The link has no position, so Orbit searched its offline index for “${read.query}”.")
                    else -> fallback(NO_PLACE)
                }
            }
        }
    }

    /** The reading to show when Private mode forbids asking. */
    fun privateModeTarget(offline: LinkTarget?): LinkTarget = when (offline) {
        is LinkTarget.Search -> offline.copy(note = PRIVATE_NAME_NOTE)
        else -> LinkTarget.Unresolved(PRIVATE_MODE)
    }
}
