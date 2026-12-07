package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.HttpUrl
import java.io.IOException

class ShortLinksTest {
    /** Answers from a table; records every URL asked, so a test can say what was and was not requested. */
    private class Fake(val replies: Map<String, ShortLinks.Reply>, val fail: Boolean = false) : ShortLinks.Transport {
        val asked = ArrayList<String>()
        override fun get(url: HttpUrl): ShortLinks.Reply {
            asked += url.toString()
            if (fail) throw IOException("offline")
            return replies[url.toString()] ?: ShortLinks.Reply(404, null)
        }
    }

    private fun redirect(to: String, status: Int = 302) = ShortLinks.Reply(status, to)

    private val short = "https://maps.app.goo.gl/AbC123xyz"
    private val indiaGate = "https://www.google.com/maps/place/India+Gate/@28.612912,77.2295097,17z/data=!3m1!4b1!4m6!3m5!1s0x390ce2daa9eb4d0b:0x717971125923e5d!8m2!3d28.6129121!4d77.2295097"

    // ---- Recognising short links ----------------------------------------------------

    @Test
    fun shortLinkShapes() {
        assertTrue(ShortLinks.isShort("https://maps.app.goo.gl/AbC123"))
        assertTrue(ShortLinks.isShort("https://goo.gl/maps/AbC123"))
        assertTrue(ShortLinks.isShort("https://g.co/kgs/AbC123"))
        assertTrue(ShortLinks.isShort("http://maps.app.goo.gl/AbC123"))
        assertFalse(ShortLinks.isShort("https://maps.app.goo.gl/"))
        assertFalse(ShortLinks.isShort("https://goo.gl/other"))
        assertFalse(ShortLinks.isShort("https://www.google.com/maps/place/X"))
        assertFalse(ShortLinks.isShort("https://evil.example/maps.app.goo.gl/x"))
        assertFalse(ShortLinks.isShort("https://maps.app.goo.gl.evil.example/x"))
        assertFalse(ShortLinks.isShort("geo:1,2"))
    }

    @Test
    fun aBackslashOrUserNameCannotHideTheRealHost() {
        // The HTTP client reads '\' as '/', so this would be a request to evil.example.
        assertFalse(ShortLinks.isShort("https://evil.example\\@maps.app.goo.gl/x"))
        assertNull(ShortLinks.find("Look https://evil.example\\@maps.app.goo.gl/x"))
        assertFalse(ShortLinks.isShort("https://evil.example@maps.app.goo.gl/x"))
        assertFalse(ShortLinks.isShort("https://user:pw@maps.app.goo.gl/x"))
        assertFalse(ShortLinks.isShort("https://maps.app.goo.gl\\@evil.example/x"))
        assertFalse(ShortLinks.isShort("https://maps.app.goo.gl/x y"))
        assertNull(ShortLinks.parse("https://maps.app.goo.gl\\AbC"))
        assertEquals("maps.app.goo.gl", ShortLinks.parse("https://maps.app.goo.gl/AbC?x=a@b")!!.host)
    }

    @Test
    fun whatIsRequestedIsTheCheckedUrl() {
        val t = Fake(emptyMap())
        ShortLinks.resolve("https://evil.example\\@maps.app.goo.gl/x", t)
        assertEquals(emptyList<String>(), t.asked)
        // A redirect may not smuggle another host in either.
        val t2 = Fake(mapOf(short to redirect("https://evil.example\\@maps.app.goo.gl/y")))
        ShortLinks.resolve(short, t2)
        assertEquals(listOf(short), t2.asked)
        // Requested in the canonical form of what was checked, on the checked host.
        val t3 = Fake(emptyMap())
        ShortLinks.resolve("https://MAPS.APP.GOO.GL/AbC", t3)
        assertEquals(listOf("https://maps.app.goo.gl/AbC"), t3.asked)
        for (u in t3.asked) assertEquals("maps.app.goo.gl", java.net.URL(u).host)
    }

    @Test
    fun findsTheLinkInSharedText() {
        assertEquals(short, ShortLinks.find("India Gate\n$short"))
        assertEquals(short, ShortLinks.find("See $short."))
        assertEquals(short, ShortLinks.find(short))
        assertNull(ShortLinks.find("https://www.google.com/maps/@1,2,3z and nothing short"))
        assertNull(ShortLinks.find(null))
        assertNull(ShortLinks.find(""))
    }

    @Test
    fun needsLookupOnlyWhenTheOfflineReadingCouldNotPlaceIt() {
        assertTrue(ShortLinks.needsLookup(null))
        assertTrue(ShortLinks.needsLookup(LinkTarget.Unresolved(MapLinks.SHORT_LINK)))
        assertTrue(ShortLinks.needsLookup(LinkTarget.Search("India Gate", note = "x")))
        assertFalse(ShortLinks.needsLookup(LinkTarget.Point(1.0, 2.0)))
        assertFalse(ShortLinks.needsLookup(LinkTarget.Search("India Gate")))
    }

    // ---- Following redirects by hand ------------------------------------------------

    @Test
    fun oneRedirectToTheLongLink() {
        val t = Fake(mapOf(short to redirect(indiaGate)))
        val r = ShortLinks.resolve(short, t) as ShortLinks.Resolution.Found
        assertEquals(indiaGate, r.url)
        assertEquals(1, r.hops)
        // The long link is read, not requested.
        assertEquals(listOf(short), t.asked)
        val p = MapLinks.parse(r.url) as LinkTarget.Point
        assertEquals(28.6129121, p.lat, 1e-7)
        assertEquals(77.2295097, p.lon, 1e-7)
    }

    @Test
    fun followsShortToShortToLong() {
        val mid = "https://goo.gl/maps/Zz9"
        val t = Fake(mapOf(short to redirect(mid, 301), mid to redirect(indiaGate, 308)))
        val r = ShortLinks.resolve(short, t) as ShortLinks.Resolution.Found
        assertEquals(indiaGate, r.url)
        assertEquals(listOf(short, mid), t.asked)
    }

    @Test
    fun relativeAndHttpLocationsStayOnHttps() {
        assertEquals("https://maps.app.goo.gl/next", ShortLinks.absolute(short, "/next"))
        assertEquals("https://www.google.com/maps?q=1,2", ShortLinks.absolute(short, "http://www.google.com/maps?q=1,2"))
        assertEquals("https://www.google.com/x", ShortLinks.absolute(short, "//www.google.com/x"))
        assertNull(ShortLinks.absolute(short, "javascript:alert(1)"))
        assertNull(ShortLinks.absolute(short, "relative/path"))
    }

    @Test
    fun aRedirectOutsideGoogleIsNeverRequested() {
        val t = Fake(mapOf(short to redirect("https://tracker.example/r?u=1")))
        val r = ShortLinks.resolve(short, t) as ShortLinks.Resolution.Found
        assertEquals("https://tracker.example/r?u=1", r.url)
        assertEquals(listOf(short), t.asked)
    }

    @Test
    fun stopsAfterFiveHops() {
        val replies = (1..10).associate { i -> "https://goo.gl/maps/h$i" to redirect("https://goo.gl/maps/h${i + 1}") }
        val t = Fake(replies + (short to redirect("https://goo.gl/maps/h1")))
        val r = ShortLinks.resolve(short, t)
        assertEquals(ShortLinks.Resolution.Failed(ShortLinks.TOO_MANY), r)
        assertEquals(ShortLinks.MAX_HOPS, t.asked.size)
    }

    @Test
    fun consentWallGivesItsContinueLinkWithoutRequestingIt() {
        val consent = "https://consent.google.com/m?continue=" + java.net.URLEncoder.encode(indiaGate, "UTF-8") + "&gl=DE&m=0&pc=m&uxe=eomtm&cm=2&hl=en"
        val t = Fake(mapOf(short to redirect(consent)))
        val r = ShortLinks.resolve(short, t) as ShortLinks.Resolution.Found
        assertEquals(indiaGate, r.url)
        assertEquals(listOf(short), t.asked)
        assertEquals(indiaGate, ShortLinks.consentTarget(consent))
        assertNull(ShortLinks.consentTarget("https://consent.evil.example/m?continue=https://x"))
        assertNull(ShortLinks.consentTarget("https://consent.google.com/m?continue=javascript:alert(1)"))
    }

    @Test
    fun failuresAreReportedNotThrown() {
        assertEquals(ShortLinks.Resolution.Failed(ShortLinks.UNREACHABLE), ShortLinks.resolve(short, Fake(emptyMap(), fail = true)))
        assertEquals(ShortLinks.Resolution.Failed(ShortLinks.NO_REDIRECT), ShortLinks.resolve(short, Fake(mapOf(short to ShortLinks.Reply(200, null)))))
        assertEquals(ShortLinks.Resolution.Failed(ShortLinks.NO_REDIRECT), ShortLinks.resolve(short, Fake(mapOf(short to ShortLinks.Reply(302, null)))))
        assertEquals(ShortLinks.Resolution.Failed(ShortLinks.NO_REDIRECT), ShortLinks.resolve(short, Fake(emptyMap())))
    }

    @Test
    fun exactlyOneRequestForTheCommonCase() {
        val t = Fake(mapOf(short to redirect(indiaGate)))
        ShortLinks.resolve(short, t)
        assertEquals(1, t.asked.size)
    }

    // ---- Reading what came back ---------------------------------------------------------

    private fun finish(final: String, text: String?, uri: String? = null, offline: LinkTarget? = null) =
        ShortLinks.finish(ShortLinks.Resolution.Found(final, 1), short, uri, text, null, offline, null)

    @Test
    fun longLinkWithAPositionBecomesThePointLabelledByTheSharedName() {
        val p = finish(indiaGate, "India Gate\n$short") as LinkTarget.Point
        assertEquals(28.6129121, p.lat, 1e-7)
        assertEquals(17.0, p.zoom!!, 0.0)
        assertEquals("India Gate", p.label)
    }

    @Test
    fun openedAsALink() {
        val p = finish(indiaGate, null, uri = short) as LinkTarget.Point
        assertEquals(77.2295097, p.lon, 1e-7)
    }

    @Test
    fun nameOnlyLinkSearchesTheNameOffline() {
        val s = finish("https://www.google.com/maps/place/Caf%C3%A9+Central/data=!4m2!3m1!1s0x0:0x1", null, uri = short) as LinkTarget.Search
        assertEquals("Café Central", s.query)
        assertNull(s.note)
        val q = finish("https://www.google.com/maps/search/?api=1&query=Rijksmuseum+Amsterdam", "x $short") as LinkTarget.Search
        assertEquals("Rijksmuseum Amsterdam", q.query)
    }

    @Test
    fun idOnlyLinkFallsBackToTheNameBesideTheLink() {
        val cid = "https://maps.google.com/?cid=12345678901234567890"
        val s = finish(cid, "Blue Bottle Coffee\n$short") as LinkTarget.Search
        assertEquals("Blue Bottle Coffee", s.query)
        assertTrue(s.note!!.contains("no position"))
        val ftid = "https://www.google.com/maps?ftid=0x3bae1:0x9f&hl=en"
        assertEquals("Blue Bottle Coffee", (finish(ftid, "Blue Bottle Coffee\n$short") as LinkTarget.Search).query)
        // Nothing to go on: say so.
        val none = finish(cid, null, uri = short) as LinkTarget.Unresolved
        assertEquals(ShortLinks.NO_PLACE, none.reason)
        val placeId = "https://www.google.com/maps/place/?q=place_id:ChIJLU7jZClu5kcR4PcOOO6p3I0"
        assertTrue(finish(placeId, null, uri = short) is LinkTarget.Unresolved)
    }

    @Test
    fun aFailedLookupKeepsTheOfflineNameSearch() {
        val offline = LinkTarget.Search("India Gate", note = "x")
        val r = ShortLinks.finish(ShortLinks.Resolution.Failed(ShortLinks.UNREACHABLE), short, null, "India Gate\n$short", null, offline, null)
        assertEquals(LinkTarget.Search("India Gate", note = ShortLinks.UNREACHABLE), r)
        val bare = ShortLinks.finish(ShortLinks.Resolution.Failed(ShortLinks.UNREACHABLE), short, short, null, null, null, null)
        assertEquals(LinkTarget.Unresolved(ShortLinks.UNREACHABLE), bare)
    }

    @Test
    fun privateModeExplainsInsteadOfAsking() {
        assertEquals(LinkTarget.Unresolved(ShortLinks.PRIVATE_MODE), ShortLinks.privateModeTarget(null))
        assertEquals(LinkTarget.Unresolved(ShortLinks.PRIVATE_MODE), ShortLinks.privateModeTarget(LinkTarget.Unresolved("x")))
        val s = ShortLinks.privateModeTarget(LinkTarget.Search("India Gate", note = "x")) as LinkTarget.Search
        assertEquals(ShortLinks.PRIVATE_NAME_NOTE, s.note)
    }

    @Test
    fun theQuestionSaysItGoesOnlineAndNamesTheHost() {
        assertTrue(ShortLinks.PROMPT.contains("maps.app.goo.gl"))
        assertTrue(ShortLinks.PROMPT.contains("one online request"))
        assertTrue(ShortLinks.PROMPT.contains("only the link is sent"))
    }

    @Test
    fun onScreenTextNamesNoBrand() {
        val texts = listOf(
            ShortLinks.PROMPT, ShortLinks.ASKING, ShortLinks.PRIVATE_MODE, ShortLinks.PRIVATE_NAME_NOTE,
            ShortLinks.UNREACHABLE, ShortLinks.NO_REDIRECT, ShortLinks.TOO_MANY, ShortLinks.NO_PLACE,
        )
        for (t in texts) assertFalse(t, t.contains("google", ignoreCase = true))
    }
}
