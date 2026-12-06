package org.orbitmaps.app.places

import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class MapNotesTest {
    private val draft = NoteDraft(ProblemType.WRONG_NAME, "  It is called\nCafe  Nova now ", 28.613901, 77.209, "Cafe Old")

    private class MemoryStore : NoteStore {
        var json: String? = null
        override fun read() = json
        override fun write(json: String) {
            this.json = json
        }
    }

    private class Server(var respond: (NoteRequest) -> NoteResponse) : NoteTransport {
        val requests = ArrayList<NoteRequest>()
        override fun post(request: NoteRequest): NoteResponse {
            requests += request
            return respond(request)
        }
    }

    private val ok = NoteResponse(200, "<osm><note lon=\"77.2\" lat=\"28.6\"><id>4711</id></note></osm>")

    @Test
    fun theRequestIsOneAnonymousFormPostWithThreeFieldsAndAGenericUserAgent() {
        val r = MapNotes.request(draft)
        assertEquals("https://api.openstreetmap.org/api/0.6/notes", r.url)
        assertEquals("Orbit (+https://github.com/namanwtf/orbit)", r.userAgent)
        assertEquals(listOf("lat", "lon", "text"), r.form.map { it.first })
        assertEquals("28.613901", r.form[0].second)
        assertEquals("77.209000", r.form[1].second)
        assertEquals("Wrong name: It is called Cafe Nova now\nPlace on the map: Cafe Old", r.form[2].second)

        val ok = r.toOkHttp()
        assertEquals("POST", ok.method)
        assertEquals("api.openstreetmap.org", ok.url.host)
        assertEquals("https", ok.url.scheme)
        assertEquals("/api/0.6/notes", ok.url.encodedPath)
        assertNull(ok.url.query)
        // Only the User-Agent is set by us: no authorization, cookie or identifier.
        assertEquals(listOf("User-Agent"), ok.headers.names().toList())
        assertEquals("Orbit (+https://github.com/namanwtf/orbit)", ok.header("User-Agent"))
        val sent = Buffer().also { ok.body!!.writeTo(it) }.readUtf8()
        assertEquals("lat=28.613901&lon=77.209000&text=Wrong+name%3A+It+is+called+Cafe+Nova+now%0APlace+on+the+map%3A+Cafe+Old", sent)
    }

    @Test
    fun theSheetShowsExactlyWhatIsSent() {
        val shown = MapNotes.preview(draft).toMap()
        val form = MapNotes.request(draft).form.toMap()
        assertEquals(form["lat"], shown["Latitude"])
        assertEquals(form["lon"], shown["Longitude"])
        assertEquals(form["text"], shown["Text"])
        assertTrue(shown.getValue("Goes to").contains("api.openstreetmap.org"))
        assertTrue(MapNotes.PUBLIC_NOTICE.contains("public"))
        assertTrue(MapNotes.PUBLIC_NOTICE.contains("anonymous"))
    }

    @Test
    fun textForEachTypeAndForADroppedPin() {
        val pin = NoteDraft(ProblemType.MISSING_PLACE, "Pharmacy opposite the school", 1.0, 2.0)
        assertEquals("Missing place: Pharmacy opposite the school", MapNotes.text(pin))
        assertEquals("Road closed or missing: Bridge shut since May", MapNotes.text(NoteDraft(ProblemType.ROAD_PROBLEM, "Bridge shut since May", 1.0, 2.0, "  ")))
        assertEquals("Other", MapNotes.text(NoteDraft(ProblemType.OTHER, "   ", 1.0, 2.0)))
        assertEquals(MapNotes.MAX_DETAILS, MapNotes.cleanDetails("x".repeat(5000)).length)
    }

    @Test
    fun validation() {
        assertNull(MapNotes.problem(draft))
        assertTrue(MapNotes.problem(draft.copy(details = "")) != null)
        assertTrue(MapNotes.problem(draft.copy(lat = Double.NaN)) != null)
        assertTrue(MapNotes.problem(draft.copy(lat = 91.0)) != null)
        assertTrue(MapNotes.problem(draft.copy(lon = -181.0)) != null)
        assertTrue(MapNotes.problem(draft.copy(type = ProblemType.MISSING_PLACE, details = "ab")) != null)
    }

    @Test
    fun aSentReportMakesOneRequestAndIsNotKept() {
        val server = Server { ok }
        val store = MemoryStore()
        val out = NoteSender(server, store).send(draft)
        assertEquals(SendOutcome.Sent(4711), out)
        assertEquals(1, server.requests.size)
        assertNull(store.json)
        assertEquals("https://www.openstreetmap.org/note/4711", MapNotes.noteUrl(4711))
    }

    @Test
    fun offlineKeepsTheReportAndNothingIsRetriedByItself() {
        val server = Server { throw IOException("Unable to resolve host") }
        val store = MemoryStore()
        var now = 1_000L
        val sender = NoteSender(server, store) { now }
        assertEquals(SendOutcome.Saved, sender.send(draft))
        assertEquals(1, server.requests.size) // one attempt, no retry loop
        val queued = sender.queued()
        assertEquals(1, queued.size)
        assertEquals(draft, queued[0].draft)
        // Kept across a restart (a new sender over the same store).
        assertEquals(draft, NoteSender(server, store).queued().single().draft)
        // Still only the one request: sending waits for the user's tap.
        assertEquals(1, server.requests.size)

        // Back online, the user taps "Send now".
        server.respond = { ok }
        now = 5_000
        val result = sender.sendQueued()
        assertEquals(QueueResult(1, 0, null), result)
        assertEquals(2, server.requests.size)
        assertTrue(sender.queued().isEmpty())
    }

    @Test
    fun sendNowStopsWhileStillOfflineAndKeepsEverything() {
        val server = Server { throw IOException("offline") }
        val sender = NoteSender(server, MemoryStore())
        sender.send(draft)
        sender.send(draft.copy(details = "second"))
        server.requests.clear()
        val r = sender.sendQueued()
        assertEquals(0, r.sent)
        assertEquals(2, r.remaining)
        assertEquals(1, server.requests.size) // stopped at the first one that could not be reached
        assertTrue(r.message!!.contains("No connection"))
    }

    @Test
    fun serverErrorsAreKeptButARefusalIsNot() {
        val busy = Server { NoteResponse(503, "") }
        val s1 = NoteSender(busy, MemoryStore())
        assertEquals(SendOutcome.Saved, s1.send(draft))
        assertEquals(1, s1.queued().size)
        val refused = Server { NoteResponse(400, "bad") }
        val s2 = NoteSender(refused, MemoryStore())
        val out = s2.send(draft)
        assertTrue(out is SendOutcome.Rejected)
        assertTrue((out as SendOutcome.Rejected).message.contains("400"))
        assertTrue(s2.queued().isEmpty())
    }

    @Test
    fun privateModeSendsNothingAndKeepsTheWaitingReports() {
        val offline = Server { throw IOException("offline") }
        var private = false
        val store = MemoryStore()
        val sender = NoteSender(offline, store, privateMode = { private })
        sender.send(draft)
        assertEquals(1, sender.queued().size)

        val server = Server { ok }
        val locked = NoteSender(server, store, privateMode = { private })
        private = true
        val out = locked.send(draft.copy(details = "another one"))
        assertEquals(SendOutcome.Rejected(MapNotes.PRIVATE_MODE_NOTICE), out)
        val r = locked.sendQueued()
        assertEquals(QueueResult(0, 1, MapNotes.PRIVATE_MODE_WAITING), r)
        assertTrue("no request in Private mode", server.requests.isEmpty())
        assertEquals(1, locked.queued().size)

        // Private mode off again: Send now goes out as before.
        private = false
        assertEquals(QueueResult(1, 0, null), locked.sendQueued())
        assertEquals(1, server.requests.size)
    }

    @Test
    fun waitingReportsCanBeDeletedWithoutSending() {
        val server = Server { throw IOException("offline") }
        val store = MemoryStore()
        val sender = NoteSender(server, store)
        sender.send(draft)
        sender.send(draft.copy(details = "second"))
        assertEquals(2, sender.queued().size)
        server.requests.clear()
        sender.discardAll()
        assertTrue(sender.queued().isEmpty())
        assertFalse("28.613901" in store.json.orEmpty())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun invalidReportsAreNeverSent() {
        val server = Server { ok }
        assertTrue(NoteSender(server, MemoryStore()).send(draft.copy(details = "")) is SendOutcome.Rejected)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun queueJsonRoundTripsAndToleratesDamage() {
        val items = listOf(
            MapNotes.Queued(1, draft, 10),
            MapNotes.Queued(2, NoteDraft(ProblemType.OTHER, "x y z", -33.5, -70.6), 20),
        )
        assertEquals(items, MapNotes.queueFromJson(MapNotes.queueToJson(items)))
        assertTrue(MapNotes.queueFromJson("not json").isEmpty())
        assertTrue(MapNotes.queueFromJson(null).isEmpty())
        // The queue is capped.
        var q = emptyList<MapNotes.Queued>()
        for (i in 1L..30L) q = MapNotes.withQueued(q, MapNotes.Queued(i, draft, i))
        assertEquals(20, q.size)
        assertEquals(30L, q.last().id)
    }

    @Test
    fun noteIdFromTheAnswer() {
        assertEquals(4711L, MapNotes.noteId("<osm><note><id>4711</id></note></osm>"))
        assertNull(MapNotes.noteId("<osm/>"))
    }
}
