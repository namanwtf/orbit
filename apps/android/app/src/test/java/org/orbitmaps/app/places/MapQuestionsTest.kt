package org.orbitmaps.app.places

import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.privacy.OnlinePurpose
import org.orbitmaps.app.search.IndexedPlace
import org.orbitmaps.app.search.LocatedPlace
import org.orbitmaps.app.search.PlaceExtra
import org.orbitmaps.app.search.PlaceIndex
import java.io.IOException

/** Help improve the map: which questions a place has, how an answer reads as a note, the queue and its sending. */
class MapQuestionsTest {
    private val cafe = QuestionPlace("Cafe Nova", "food", 28.613901, 77.209)

    private class MemoryStore : AnswerStore {
        var queue: String? = null
        var asked: String? = null
        override fun readQueue() = queue
        override fun writeQueue(json: String) {
            queue = json
        }
        override fun readAsked() = asked
        override fun writeAsked(json: String) {
            asked = json
        }
    }

    private class Server(var respond: (NoteRequest) -> NoteResponse) : NoteTransport {
        val requests = ArrayList<NoteRequest>()
        override fun post(request: NoteRequest): NoteResponse {
            requests += request
            return respond(request)
        }
    }

    private val ok = NoteResponse(200, "<osm><note><id>4711</id></note></osm>")

    // ---- Which questions ---------------------------------------------------------------------------

    @Test
    fun aRestaurantWithNoDetailsGetsEveryQuestionInOrder() {
        assertEquals(
            listOf(QuestionType.OPENING_HOURS, QuestionType.WHEELCHAIR, QuestionType.CUISINE, QuestionType.ADDRESS),
            MapQuestions.missing("food", null),
        )
    }

    @Test
    fun onlyTheDetailsTheIndexLacksAreAsked() {
        val full = PlaceExtra(hours = "Mo-Su 10:00-22:00", wheelchair = "y", cuisine = "indian", address = "H-34, Sector 29")
        assertTrue(MapQuestions.missing("food", full).isEmpty())
        assertEquals(listOf(QuestionType.WHEELCHAIR, QuestionType.CUISINE), MapQuestions.missing("food", PlaceExtra(hours = "24/7", address = "1 Road")))
        // A phone or website alone says nothing about the other details.
        assertEquals(4, MapQuestions.missing("food", PlaceExtra(phone = "+91 1")).size)
        // "Not wheelchair accessible" is an answer, not a gap.
        assertFalse(QuestionType.WHEELCHAIR in MapQuestions.missing("shop", PlaceExtra(wheelchair = "n")))
    }

    @Test
    fun eachKindGetsOnlyTheQuestionsThatFitIt() {
        assertEquals(listOf(QuestionType.OPENING_HOURS, QuestionType.WHEELCHAIR, QuestionType.ADDRESS), MapQuestions.missing("shop", null))
        assertEquals(listOf(QuestionType.WHEELCHAIR, QuestionType.ADDRESS), MapQuestions.missing("hotel", null))
        assertEquals(listOf(QuestionType.WHEELCHAIR), MapQuestions.missing("hospital", null))
        assertEquals(listOf(QuestionType.OPENING_HOURS), MapQuestions.missing("fuel", null))
        for (kind in listOf("landmark", "road", "address", "area", "city", "park", "stop", "residential", "amenity", "building")) {
            assertTrue(kind, MapQuestions.missing(kind, null).isEmpty())
            assertFalse(kind, kind in MapQuestions.KINDS)
        }
    }

    @Test
    fun aPlaceOpenStreetMapDoesNotHaveIsNeverAsked() {
        assertTrue(MapQuestions.missing("food", PlaceExtra(phone = "+91 1", overture = true)).isEmpty())
    }

    private fun indexed(name: String, kind: String, extra: PlaceExtra?, d: Double = 10.0, lon: Double = 77.2, lat: Double = 28.6) =
        IndexedPlace(LocatedPlace(name, kind, lon, lat, d), extra)

    @Test
    fun aFileWithoutDetailsAsksNothing() {
        val p = indexed("Cafe Nova", "food", null)
        assertNull(MapQuestions.of(p, carriesDetails = false, asked = emptySet()))
        assertEquals(4, MapQuestions.of(p, carriesDetails = true, asked = emptySet())!!.types.size)
    }

    @Test
    fun anAnsweredOrDismissedQuestionIsNotAskedAgain() {
        val p = indexed("Cafe Nova", "food", PlaceExtra(cuisine = "indian", wheelchair = "y", address = "1 Road"))
        val place = MapQuestions.placeOf(p)
        val asked = setOf(MapQuestions.askedKey(place, QuestionType.OPENING_HOURS))
        assertNull(MapQuestions.of(p, true, asked))
        // The same name elsewhere is another place.
        val other = indexed("Cafe Nova", "food", PlaceExtra(cuisine = "indian", wheelchair = "y", address = "1 Road"), lat = 28.7)
        assertNotNull(MapQuestions.of(other, true, asked))
    }

    @Test
    fun thePlaceKeyIsStableToAMetreAndIgnoresCase() {
        assertEquals(QuestionPlace("Cafe Nova", "food", 28.613901, 77.209).key, QuestionPlace(" cafe nova", "food", 28.6139012, 77.2090004).key)
        assertFalse(QuestionPlace("Cafe Nova", "food", 28.6139, 77.209).key == QuestionPlace("Cafe Nova", "shop", 28.6139, 77.209).key)
    }

    @Test
    fun aroundListsEachPlaceOnceNearestFirst() {
        val a = listOf(indexed("Far", "food", null, d = 900.0), indexed("Near", "shop", null, d = 50.0, lon = 77.3))
        // The same place in a second region (on the border), and one there with nothing open.
        val b = listOf(indexed("Near", "shop", null, d = 50.0, lon = 77.3), indexed("Done", "hospital", PlaceExtra(wheelchair = "l"), d = 5.0))
        val out = MapQuestions.around(listOf(a to true, b to true), emptySet())
        assertEquals(listOf("Near", "Far"), out.map { it.place.name })
        assertEquals(1, MapQuestions.around(listOf(a to true), emptySet(), limit = 1).size)
        assertTrue(MapQuestions.around(listOf(a to false), emptySet()).isEmpty())
    }

    // ---- From a region's index ---------------------------------------------------------------------

    private val v3 = """
        {"v":3,"region":"test","items":[
          ["Gurgaon","city",77.03,28.46,100],
          ["Spice Garden","food",77.062,28.442,30,{"h":"Mo-Su 11:00-23:00","c":"north_indian","wc":"l","a":"H-36, Sector 29","l":0}],
          ["Corner Kirana","shop",77.0625,28.4425,25,{"p":"+91 11 2222 3333"}],
          ["Kirana Variant","shop",77.0625,28.4425,25],
          ["Max Hospital","hospital",77.0612,28.4412,60],
          ["Listed Elsewhere","food",77.0615,28.4415,29,{"p":"+91 1","s":"o"}],
          ["Old Fort","landmark",77.0611,28.4411,75],
          ["Far Dhaba","food",77.2,28.6,30]
        ]}
    """.trimIndent()

    @Test
    fun aPlaceCardsPlaceIsFoundInItsIndex() {
        val idx = PlaceIndex.parse(v3)
        assertTrue(idx.carriesDetails)
        val kirana = MapQuestions.forPlace(listOf(idx), "Corner Kirana", "shop", 77.0625, 28.4425, emptySet())!!
        assertEquals(listOf(QuestionType.OPENING_HOURS, QuestionType.WHEELCHAIR, QuestionType.ADDRESS), kirana.types)
        // A search hit's position (micro-degrees in the search engine) still finds it.
        assertNotNull(MapQuestions.forPlace(listOf(idx), "Corner Kirana", "shop", 77.0625004, 28.4424996, emptySet()))
        // Every detail known: nothing to ask.
        assertNull(MapQuestions.forPlace(listOf(idx), "Spice Garden", "food", 77.062, 28.442, emptySet()))
        // A name variant, a dropped pin, another kind, an unknown spot: not a place of the index.
        assertNull(MapQuestions.forPlace(listOf(idx), "Kirana Variant", "shop", 77.0625, 28.4425, emptySet()))
        assertNull(MapQuestions.forPlace(listOf(idx), "Dropped pin", null, 77.0625, 28.4425, emptySet()))
        assertNull(MapQuestions.forPlace(listOf(idx), "Old Fort", "landmark", 77.0611, 28.4411, emptySet()))
        assertNull(MapQuestions.forPlace(listOf(idx), "Corner Kirana", "shop", 77.07, 28.45, emptySet()))
        assertNull(MapQuestions.forPlace(listOf(idx), "Listed Elsewhere", "food", 77.0615, 28.4415, emptySet()))
    }

    @Test
    fun anOlderRegionFileAsksNothing() {
        val v2 = PlaceIndex.parse("""{"v":2,"items":[["Corner Kirana","shop",77.0625,28.4425,25]]}""")
        assertFalse(v2.carriesDetails)
        assertNull(MapQuestions.forPlace(listOf(v2), "Corner Kirana", "shop", 77.0625, 28.4425, emptySet()))
        assertTrue(MapQuestions.nearby(listOf(v2), LngLat(77.0625, 28.4425), emptySet()).isEmpty())
    }

    @Test
    fun nearbyListsThePlacesWithinAKilometreNearestFirst() {
        val idx = PlaceIndex.parse(v3)
        val here = LngLat(77.0612, 28.4412)
        val out = MapQuestions.nearby(listOf(idx), here, emptySet())
        assertEquals(listOf("Max Hospital", "Corner Kirana"), out.map { it.place.name })
        assertEquals(0.0, out[0].distanceM, 0.5)
        val asked = setOf(MapQuestions.askedKey(out[0].place, QuestionType.WHEELCHAIR))
        assertEquals(listOf("Corner Kirana"), MapQuestions.nearby(listOf(idx), here, asked).map { it.place.name })
    }

    // ---- Opening hours ----------------------------------------------------------------------------

    @Test
    fun weekdaysInOpenStreetMapSyntax() {
        assertEquals("Mo-Fr", MapQuestions.osmDays((0..4).toSet()))
        assertEquals("Mo-Su", MapQuestions.osmDays((0..6).toSet()))
        assertEquals("Mo-Fr,Su", MapQuestions.osmDays(setOf(0, 1, 2, 3, 4, 6)))
        assertEquals("Mo,We", MapQuestions.osmDays(setOf(2, 0)))
        assertEquals("Sa,Su", MapQuestions.osmDays(setOf(5, 6)))
        assertEquals("Mo,Tu,Th-Sa", MapQuestions.osmDays(setOf(0, 1, 3, 4, 5)))
        assertEquals("", MapQuestions.osmDays(setOf(9)))
    }

    @Test
    fun weekdaysInWords() {
        assertEquals("Every day", MapQuestions.humanDays((0..6).toSet()))
        assertEquals("Monday to Friday", MapQuestions.humanDays((0..4).toSet()))
        assertEquals("Monday to Friday and Sunday", MapQuestions.humanDays(setOf(0, 1, 2, 3, 4, 6)))
        assertEquals("Saturday and Sunday", MapQuestions.humanDays(setOf(5, 6)))
        assertEquals("Monday, Wednesday and Friday", MapQuestions.humanDays(setOf(0, 2, 4)))
        assertEquals("Tuesday", MapQuestions.humanDays(setOf(1)))
    }

    @Test
    fun openingHoursValues() {
        assertEquals("Mo-Fr 09:00-18:00", MapQuestions.osmHours(MapAnswer.Hours((0..4).toSet(), 540, 1080)))
        assertEquals("24/7", MapQuestions.osmHours(MapAnswer.Hours((0..6).toSet(), 0, 0, allDay = true)))
        assertEquals("Sa,Su 00:00-24:00", MapQuestions.osmHours(MapAnswer.Hours(setOf(5, 6), 0, 0, allDay = true)))
        // Closing after midnight, and closing at midnight.
        assertEquals("Fr,Sa 18:00-02:00", MapQuestions.osmHours(MapAnswer.Hours(setOf(4, 5), 1080, 120)))
        assertEquals("Mo-Su 10:00-24:00", MapQuestions.osmHours(MapAnswer.Hours((0..6).toSet(), 600, 0)))
        assertEquals("09:30", MapQuestions.hhmm(570))
        assertEquals("24:00", MapQuestions.hhmm(1440))
        // What the app writes, it can read back: the place card's open-now line understands it.
        val written = MapQuestions.osmHours(MapAnswer.Hours((0..4).toSet(), 540, 1080))
        val monNoon = java.time.ZonedDateTime.of(2026, 12, 7, 12, 0, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        assertTrue(OpeningHours.statusAt(written, monNoon, java.time.ZoneOffset.UTC) is OpeningHours.Status.Open)
    }

    // ---- Answers as text ---------------------------------------------------------------------------

    @Test
    fun foodAnswersBecomeACuisineValueOnlyWhenTheyArePlainWords() {
        assertEquals("north_indian;chinese", MapQuestions.cuisineTag("North Indian, Chinese"))
        assertEquals("ice_cream", MapQuestions.cuisineTag("  Ice   cream "))
        assertEquals("pizza;burger", MapQuestions.cuisineTag("Pizza and Burger"))
        assertEquals("coffee_shop", MapQuestions.cuisineTag("coffee-shop"))
        assertEquals("indian", MapQuestions.cuisineTag("Indian; indian"))
        assertNull(MapQuestions.cuisineTag("momos!!"))
        assertNull(MapQuestions.cuisineTag("a, b, c, d"))
        assertNull(MapQuestions.cuisineTag("डोसा"))
        assertNull(MapQuestions.cuisineTag("   "))
    }

    @Test
    fun theNoteSaysWhichPlaceWhatWasAnsweredTheTagAndWhereItIs() {
        val text = MapQuestions.noteText(cafe, MapAnswer.Hours((0..4).toSet(), 540, 1080))
        assertEquals(
            "Opening hours of Cafe Nova (Food): Monday to Friday, 09:00 to 18:00\n" +
                "Suggested tag: opening_hours=Mo-Fr 09:00-18:00\n" +
                "The map has no opening hours for this place. Answered in the Orbit app; please check before you change the map.\n" +
                "https://www.openstreetmap.org/?mlat=28.613901&mlon=77.209000#map=19/28.613901/77.209000",
            text,
        )
    }

    @Test
    fun noteTextsOfTheOtherAnswers() {
        val wc = MapQuestions.noteText(cafe, MapAnswer.Wheelchair(WheelchairAccess.LIMITED))
        assertTrue(wc, wc.startsWith("Wheelchair access at Cafe Nova (Food): Partly (a step or two, a narrow door, or only part of it)\nSuggested tag: wheelchair=limited\n"))
        val addr = MapQuestions.noteText(QuestionPlace("Kirana", "shop", 1.0, 2.0), MapAnswer.Address(" 12 ", "MG  Road"))
        assertTrue(addr, addr.startsWith("Address of Kirana (Shop): 12, MG Road\nSuggested tags: addr:housenumber=12, addr:street=MG Road\nThe map has no address"))
        assertEquals(listOf("addr:street" to "MG Road"), MapQuestions.tags(MapAnswer.Address("", "MG Road")))
        // Words that are not a tag value are passed on as words, with no suggested tag.
        val own = MapQuestions.noteText(cafe, MapAnswer.HoursText("Mon-Sat 10 to 8,\nclosed Sunday"))
        assertTrue(own, own.startsWith("Opening hours of Cafe Nova (Food): Mon-Sat 10 to 8, closed Sunday\nThe map has no opening hours"))
        val food = MapQuestions.noteText(cafe, MapAnswer.Cuisine("Momos!!"))
        assertFalse(food, food.contains("Suggested"))
        // An unknown kind is left out rather than shown raw.
        assertTrue(MapQuestions.noteText(QuestionPlace("X", "zzz", 0.0, 0.0), MapAnswer.Cuisine("Pizza")).startsWith("Food served at X: Pizza\n"))
    }

    @Test
    fun answersThatCannotBeSavedYet() {
        assertNull(MapQuestions.problem(MapAnswer.Hours((0..4).toSet(), 540, 1080)))
        assertNotNull(MapQuestions.problem(MapAnswer.Hours(emptySet(), 540, 1080)))
        assertNotNull(MapQuestions.problem(MapAnswer.Hours(setOf(1), 540, 540)))
        assertNotNull(MapQuestions.problem(MapAnswer.Hours(setOf(1), 0, 1440)))
        assertNull(MapQuestions.problem(MapAnswer.Hours(setOf(1), 0, 0, allDay = true)))
        assertNotNull(MapQuestions.problem(MapAnswer.Hours(setOf(1), -5, 600)))
        assertNotNull(MapQuestions.problem(MapAnswer.HoursText(" 9 ")))
        assertNull(MapQuestions.problem(MapAnswer.HoursText("9 to 5")))
        assertNotNull(MapQuestions.problem(MapAnswer.Cuisine(" ")))
        assertNotNull(MapQuestions.problem(MapAnswer.Address(" ", "")))
        assertNull(MapQuestions.problem(MapAnswer.Address("12", "")))
        assertNull(MapQuestions.problem(MapAnswer.Wheelchair(WheelchairAccess.NO)))
        assertEquals(MapQuestions.MAX_TEXT, MapQuestions.clean("x".repeat(999)).length)
    }

    @Test
    fun theRequestIsTheSameAnonymousNoteAsAReport() {
        val q = QueuedAnswer(1, cafe, MapAnswer.Wheelchair(WheelchairAccess.YES), 0)
        val r = MapQuestions.request(q)
        assertEquals(MapNotes.ENDPOINT, r.url)
        assertEquals(MapNotes.USER_AGENT, r.userAgent)
        assertEquals(listOf("lat" to "28.613901", "lon" to "77.209000", "text" to MapQuestions.noteText(cafe, q.answer)), r.form)
        val ok = r.toOkHttp()
        assertEquals("POST", ok.method)
        assertEquals("api.openstreetmap.org", ok.url.host)
        assertEquals(listOf("User-Agent"), ok.headers.names().toList())
        // Listed in Went online as a map report.
        assertEquals(OnlinePurpose.MAP_REPORT, ok.tag(OnlinePurpose::class.java))
        val sent = Buffer().also { ok.body!!.writeTo(it) }.readUtf8()
        assertTrue(sent.startsWith("lat=28.613901&lon=77.209000&text=Wheelchair+access+at+Cafe+Nova"))
        // The sheet shows exactly those fields.
        val shown = MapQuestions.preview(cafe, q.answer).toMap()
        assertEquals(r.form.toMap()["text"], shown["Text"])
        assertEquals(r.form.toMap()["lat"], shown["Latitude"])
        assertEquals(r.form.toMap()["lon"], shown["Longitude"])
    }

    // ---- Storage -----------------------------------------------------------------------------------

    @Test
    fun everyAnswerSurvivesARestart() {
        val items = listOf(
            QueuedAnswer(1, cafe, MapAnswer.Hours(setOf(0, 6), 600, 1320, allDay = false), 10),
            QueuedAnswer(2, cafe, MapAnswer.HoursText("Always open in season"), 11),
            QueuedAnswer(3, cafe, MapAnswer.Wheelchair(WheelchairAccess.NO), 12),
            QueuedAnswer(4, cafe, MapAnswer.Cuisine("Indian"), 13),
            QueuedAnswer(5, QuestionPlace("Kirana \"Best\"", "shop", -33.9, 151.2), MapAnswer.Address("12", "MG Road"), 14),
            QueuedAnswer(6, cafe, MapAnswer.Hours((0..6).toSet(), 0, 0, allDay = true), 15),
        )
        assertEquals(items, MapQuestions.queueFromJson(MapQuestions.queueToJson(items)))
    }

    @Test
    fun aDamagedQueueReadsAsEmptyAndABadEntryIsSkipped() {
        assertTrue(MapQuestions.queueFromJson(null).isEmpty())
        assertTrue(MapQuestions.queueFromJson("not json").isEmpty())
        val one = MapQuestions.queueToJson(listOf(QueuedAnswer(1, cafe, MapAnswer.Cuisine("Indian"), 1)))
        val mixed = "[" + """{"id":9,"form":"wheelchair","access":"sometimes","name":"x","kind":"food","lat":1,"lon":2},{"form":"hours"},""" + one.removePrefix("[")
        assertEquals(listOf(1L), MapQuestions.queueFromJson(mixed).map { it.id })
    }

    @Test
    fun theAskedListRemembersEachOnceAndForgetsTheOldest() {
        var keys = emptyList<String>()
        keys = MapQuestions.withAsked(keys, "a")
        keys = MapQuestions.withAsked(keys, "b")
        keys = MapQuestions.withAsked(keys, "a")
        assertEquals(listOf("b", "a"), keys)
        assertEquals(keys, MapQuestions.askedFromJson(MapQuestions.askedToJson(keys)))
        assertTrue(MapQuestions.askedFromJson("{").isEmpty())
        var many = emptyList<String>()
        for (i in 0..MapQuestions.MAX_ASKED) many = MapQuestions.withAsked(many, "k$i")
        assertEquals(MapQuestions.MAX_ASKED, many.size)
        assertFalse("k0" in many)
    }

    // ---- Saving and sending ------------------------------------------------------------------------

    @Test
    fun savingKeepsTheAnswerOnThePhoneAndSendsNothing() {
        val server = Server { ok }
        val store = MemoryStore()
        val sender = MapAnswerSender(server, store) { 1_000L }
        val types = listOf(QuestionType.OPENING_HOURS, QuestionType.CUISINE)
        assertNull(sender.save(cafe, MapAnswer.Cuisine("Indian")))
        assertEquals(0, server.requests.size)
        assertEquals(1, sender.queued().size)
        assertEquals(listOf(QuestionType.OPENING_HOURS), sender.open(cafe, types))
        // Kept across a restart.
        val again = MapAnswerSender(server, store)
        assertEquals(MapAnswer.Cuisine("Indian"), again.queued().single().answer)
        assertEquals(listOf(QuestionType.OPENING_HOURS), again.open(cafe, types))
        assertEquals(0, server.requests.size)
    }

    @Test
    fun anInvalidAnswerIsNotSavedAndTheQuestionStaysOpen() {
        val sender = MapAnswerSender(Server { ok }, MemoryStore())
        assertNotNull(sender.save(cafe, MapAnswer.Cuisine("")))
        assertTrue(sender.queued().isEmpty())
        assertEquals(listOf(QuestionType.CUISINE), sender.open(cafe, listOf(QuestionType.CUISINE)))
    }

    @Test
    fun dismissingDropsTheQuestionWithoutSavingAnything() {
        val store = MemoryStore()
        val sender = MapAnswerSender(Server { ok }, store)
        sender.dismiss(cafe, QuestionType.WHEELCHAIR)
        assertTrue(sender.queued().isEmpty())
        assertTrue(sender.open(cafe, listOf(QuestionType.WHEELCHAIR)).isEmpty())
        assertTrue(MapQuestions.askedKey(cafe, QuestionType.WHEELCHAIR) in sender.asked())
    }

    @Test
    fun theQueueHasALimit() {
        var now = 0L
        val sender = MapAnswerSender(Server { ok }, MemoryStore()) { now++ }
        repeat(MapQuestions.MAX_QUEUE) { assertNull(sender.save(cafe.copy(name = "P$it"), MapAnswer.Cuisine("Indian"))) }
        assertNotNull(sender.save(cafe.copy(name = "One more"), MapAnswer.Cuisine("Indian")))
        assertEquals(MapQuestions.MAX_QUEUE, sender.queued().size)
        assertEquals(MapQuestions.MAX_QUEUE, sender.queued().map { it.id }.toSet().size)
    }

    @Test
    fun sendSendsOneNotePerAnswerAndEmptiesTheQueue() {
        val server = Server { ok }
        val sender = MapAnswerSender(server, MemoryStore())
        sender.save(cafe, MapAnswer.Cuisine("Indian"))
        sender.save(cafe, MapAnswer.Wheelchair(WheelchairAccess.YES))
        assertEquals(QueueResult(2, 0, null), sender.sendAll())
        assertEquals(2, server.requests.size)
        assertTrue(server.requests[0].form.toMap().getValue("text").startsWith("Food served at Cafe Nova"))
        assertTrue(server.requests[1].form.toMap().getValue("text").startsWith("Wheelchair access at Cafe Nova"))
        assertTrue(sender.queued().isEmpty())
        // Sent answers are still not asked again.
        assertTrue(sender.open(cafe, listOf(QuestionType.CUISINE, QuestionType.WHEELCHAIR)).isEmpty())
    }

    @Test
    fun privateModeSendsNothing() {
        val server = Server { ok }
        var private = true
        val sender = MapAnswerSender(server, MemoryStore(), privateMode = { private })
        assertNull(sender.save(cafe, MapAnswer.Cuisine("Indian")))
        val r = sender.sendAll()
        assertEquals(QueueResult(0, 1, MapQuestions.PRIVATE_MODE_WAITING), r)
        assertEquals(0, server.requests.size)
        private = false
        assertEquals(1, sender.sendAll().sent)
    }

    @Test
    fun offlineOrBusyStopsAndKeepsEverything() {
        val server = Server { throw IOException("offline") }
        val sender = MapAnswerSender(server, MemoryStore())
        sender.save(cafe, MapAnswer.Cuisine("Indian"))
        sender.save(cafe, MapAnswer.Wheelchair(WheelchairAccess.YES))
        val r = sender.sendAll()
        assertEquals(0, r.sent)
        assertEquals(2, r.remaining)
        assertEquals(1, server.requests.size)
        assertTrue(r.message!!.contains("No connection"))
        server.respond = { NoteResponse(503, "") }
        assertEquals(2, sender.sendAll().remaining)
        server.respond = { NoteResponse(429, "") }
        assertEquals(2, sender.sendAll().remaining)
    }

    @Test
    fun aRefusedAnswerIsDroppedAndTheRestAreSent() {
        var n = 0
        val server = Server { if (n++ == 0) NoteResponse(400, "bad") else ok }
        val sender = MapAnswerSender(server, MemoryStore())
        sender.save(cafe, MapAnswer.Cuisine("Indian"))
        sender.save(cafe, MapAnswer.Wheelchair(WheelchairAccess.YES))
        val r = sender.sendAll()
        assertEquals(1, r.sent)
        assertEquals(0, r.remaining)
        assertTrue(r.message!!.contains("HTTP 400"))
    }

    @Test
    fun waitingAnswersCanBeDeletedUnsent() {
        val server = Server { ok }
        val sender = MapAnswerSender(server, MemoryStore())
        sender.save(cafe, MapAnswer.Cuisine("Indian"))
        sender.save(cafe.copy(name = "Other"), MapAnswer.Cuisine("Pizza"))
        sender.discard(sender.queued().first().id)
        assertEquals(listOf("Other"), sender.queued().map { it.place.name })
        sender.discardAll()
        assertTrue(sender.queued().isEmpty())
        assertEquals(QueueResult(0, 0, null), sender.sendAll())
        assertEquals(0, server.requests.size)
    }
}
