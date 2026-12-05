package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class PlacesExchangeTest {
    private val dam = LngLat(4.8922, 52.3731)
    private val gate = LngLat(77.2295, 28.6129)
    private var n = 0
    private fun id() = "n${n++}"

    private fun sample(): PlacesData {
        var d = Places.save(PlacesData(), "Flat <&> \"home\"", null, dam, PlaceRole.HOME, 1000, ::id)
        d = Places.createList(d, "Want to go", "teal", ::id)
        d = Places.createList(d, "Cafés", "purple", ::id)
        d = Places.setListOnMap(d, d.listNamed("Cafés")!!.id, false)
        d = Places.saveToList(d, "India Gate", "monument", gate, d.listNamed("Want to go")!!.id, 2000, ::id)
        val g = d.savedAt(gate)!!.id
        d = Places.addToList(d, g, d.listNamed("Cafés")!!.id)
        return Places.setNote(d, g, "line one\nline two & \"more\"")
    }

    @Test
    fun geoJsonBackupRestoresEverything() {
        val d = sample()
        val text = PlacesExchange.geoJson(d)
        val parsed = PlacesExchange.parse(text.toByteArray())!!
        assertEquals(2, parsed.items.size)
        val restored = PlacesMerge.apply(PlacesData(), parsed.items, parsed.lists, 7) { "r${n++}" }.data
        assertEquals(2, restored.saved.size)
        val home = restored.home!!
        assertEquals("Flat <&> \"home\"", home.name)
        val g = restored.savedAt(gate)!!
        assertEquals("line one\nline two & \"more\"", g.note)
        assertEquals(setOf("Want to go", "Cafés"), g.lists.map { restored.list(it)!!.name }.toSet())
        assertEquals("teal", restored.listNamed("Want to go")!!.color)
        assertEquals("purple", restored.listNamed("Cafés")!!.color)
        assertEquals(false, restored.listNamed("Cafés")!!.onMap)
        assertEquals("monument", g.kind)
    }

    @Test
    fun geoJsonIsAValidFeatureCollectionWithLonLatOrder() {
        val o = org.json.JSONObject(PlacesExchange.geoJson(sample()))
        assertEquals("FeatureCollection", o.getString("type"))
        val c = o.getJSONArray("features").getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(4.8922, c.getDouble(0), 1e-9)
        assertEquals(52.3731, c.getDouble(1), 1e-9)
    }

    @Test
    fun importingTheSameFileTwiceChangesNothing() {
        val parsed = PlacesExchange.parse(PlacesExchange.geoJson(sample()).toByteArray())!!
        val once = PlacesMerge.apply(PlacesData(), parsed.items, parsed.lists, 1) { "x${n++}" }
        val twice = PlacesMerge.apply(once.data, parsed.items, parsed.lists, 2) { "y${n++}" }
        assertEquals(once.data, twice.data)
        assertEquals(0, twice.added)
        assertEquals(2, twice.merged)
    }

    @Test
    fun gpxHasOneWaypointPerPlaceAndListAndReadsBack() {
        val d = sample()
        val gpx = PlacesExchange.gpx(d)
        assertTrue(gpx.contains("<name>Flat &lt;&amp;&gt; &quot;home&quot;</name>"))
        assertEquals(3, Regex("<wpt ").findAll(gpx).count())
        val parsed = PlacesExchange.parse(gpx.toByteArray())!!
        val restored = PlacesMerge.apply(PlacesData(), parsed.items, parsed.lists, 1) { "g${n++}" }.data
        assertEquals(2, restored.saved.size)
        val g = restored.savedAt(gate)!!
        assertEquals(2, g.lists.size)
        assertEquals("line one\nline two & \"more\"", g.note)
        assertEquals("Flat <&> \"home\"", restored.savedAt(dam)!!.name)
    }

    @Test
    fun plainGeoJsonFromOtherToolsAndBadInput() {
        val text = """{"type":"FeatureCollection","features":[
          {"type":"Feature","properties":{"Title":"Cafe","description":"nice"},"geometry":{"type":"Point","coordinates":[4.9,52.3]}},
          {"type":"Feature","properties":{"name":"line"},"geometry":{"type":"LineString","coordinates":[[1,2],[3,4]]}},
          {"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[400,2]}}]}"""
        val p = PlacesExchange.parse(text.toByteArray())!!
        assertEquals(1, p.items.size)
        assertEquals("Cafe", p.items[0].name)
        assertEquals("nice", p.items[0].note)
        assertEquals(2, p.skipped)
        assertNull(PlacesExchange.parse("hello".toByteArray()))
        assertNull(PlacesExchange.parse(ByteArray(0)))
        assertNull(PlacesExchange.parse("""{"type":"Other"}""".toByteArray()))
        assertNull(PlacesExchange.parse("<html><body/></html>".toByteArray()))
        // A DOCTYPE is refused (no external entities).
        assertNull(PlacesExchange.parse("""<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx><wpt lat="1" lon="2"><name>&x;</name></wpt></gpx>""".toByteArray()))
    }

    @Test
    fun mergeKeepsExistingNoteAndHomeAndAddsLists() {
        var d = Places.save(PlacesData(), "Flat", null, dam, PlaceRole.HOME, 1, ::id)
        d = Places.setNote(d, d.home!!.id, "mine")
        val items = listOf(
            ImportItem("Flat again", dam.lat + 0.00005, dam.lon, note = "theirs", lists = listOf("Trips")),
            ImportItem("Second home", 10.0, 10.0, role = PlaceRole.HOME),
        )
        val r = PlacesMerge.apply(d, items, emptyList(), 5) { "m${n++}" }
        assertEquals(1, r.added)
        assertEquals(1, r.merged)
        assertEquals("mine", r.data.home!!.note)
        assertEquals("Flat", r.data.home!!.name)
        assertEquals(listOf("Trips"), r.data.home!!.lists.map { r.data.list(it)!!.name })
        // The imported second Home is an ordinary saved place.
        assertEquals(PlaceRole.STARRED, r.data.saved.first { it.name == "Second home" }.role)
        assertNotNull(r.data.home)
    }

    @Test
    fun mergeOfAThousandPlacesIsQuick() {
        val items = (0 until 3000).map { ImportItem("P$it", 40.0 + it * 0.001, 10.0 + (it % 50) * 0.01, lists = listOf("Big")) }
        val t = System.nanoTime()
        val r = PlacesMerge.apply(PlacesData(), items, emptyList(), 1) { "b${n++}" }
        assertEquals(3000, r.added)
        assertEquals(1, r.data.lists.size)
        assertTrue("took ${(System.nanoTime() - t) / 1_000_000} ms", (System.nanoTime() - t) / 1_000_000 < 5000)
    }
}
