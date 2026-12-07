package org.orbitmaps.app.places

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Takeout parsing and placing, on fixture files written for these tests (no network anywhere). */
class TakeoutImportTest {
    /** "Saved Places.json" in both spellings Takeout has used, a [0,0] position and a link-only item. */
    private val savedPlacesJson = """
    {"type":"FeatureCollection","features":[
      {"geometry":{"coordinates":[77.2295097,28.6129121],"type":"Point"},
       "properties":{"date":"2023-04-01T10:00:00Z","google_maps_url":"http://maps.google.com/?cid=1","location":{"address":"Rajpath, New Delhi","country_code":"IN","name":"India Gate"}}},
      {"geometry":{"coordinates":[0,0],"type":"Point"},
       "properties":{"Title":"Lodhi Garden","Google Maps URL":"https://www.google.com/maps/place/Lodhi+Garden/@28.5931,77.2197,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d28.5931!4d77.2197","Comment":"morning walk"}},
      {"geometry":{"coordinates":[0,0],"type":"Point"},
       "properties":{"Title":"Old Fort","Location":{"Address":"Mathura Rd","Business Name":"Purana Qila","Geo Coordinates":{"Latitude":"28.6094","Longitude":"77.2437"}}}},
      {"geometry":{"coordinates":[0,0],"type":"Point"},
       "properties":{"Title":"Mystery Cafe","google_maps_url":"http://maps.google.com/?cid=999","location":{"address":"Somewhere 1","name":"Mystery Cafe"}}},
      {"geometry":{"type":"Point"},"properties":{"location":{"name":"No coords at all"}}}
    ]}
    """.trimIndent()

    private val wantToGoCsv = "﻿Title,Note,URL,Tags,Comment\r\n" +
        "Rijksmuseum,\"Closed Mondays,\nbook ahead\",https://www.google.com/maps/place/Rijksmuseum/data=!4m2!3m1!1s0x47c609c1:0x1,,\r\n" +
        "\"Cafe \"\"Central\"\"\",,\"https://www.google.com/maps/place/52.37,4.89/@52.37,4.89,17z\",,Nice\r\n" +
        "Blue Door,,https://maps.google.com/?cid=555,,\r\n" +
        ",,,,\r\n" +
        "Just A Title,,,,\r\n"

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, body) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun noSearch(): suspend (String) -> List<NamedPoint> = { emptyList() }

    // ---- Saved Places.json ----------------------------------------------------------------

    @Test
    fun savedPlacesJson() {
        val items = TakeoutParser.parseJson(savedPlacesJson, "Saved Places")!!
        assertEquals(5, items.size)
        val gate = items[0]
        assertEquals("India Gate", gate.title)
        assertEquals("Rajpath, New Delhi", gate.address)
        assertEquals(28.6129121, gate.lat!!, 1e-9)
        assertEquals(77.2295097, gate.lon!!, 1e-9)
        assertEquals("Saved Places", gate.list)
        // [0,0] is "unknown": the position comes from the link or from Geo Coordinates.
        assertNull(items[1].lat)
        assertEquals("morning walk", items[1].note)
        assertTrue(items[1].url!!.contains("Lodhi+Garden"))
        assertEquals(28.6094, items[2].lat!!, 1e-9)
        assertEquals(77.2437, items[2].lon!!, 1e-9)
        assertEquals("Old Fort", items[2].title)
        assertEquals("No coords at all", items[4].title)
        assertNull(TakeoutParser.parseJson("""{"type":"Other"}""", "x"))
        assertNull(TakeoutParser.parseJson("not json", "x"))
    }

    // ---- CSV -----------------------------------------------------------------------------

    @Test
    fun csvWithQuotesNewlinesAndBom() {
        val items = TakeoutParser.parseCsv(wantToGoCsv.trimStart('﻿'), "Want to go")!!
        assertEquals(listOf("Rijksmuseum", "Cafe \"Central\"", "Blue Door", "Just A Title"), items.map { it.title })
        assertEquals("Closed Mondays,\nbook ahead", items[0].note)
        assertEquals("Nice", items[1].note)
        assertTrue(items.all { it.list == "Want to go" })
        assertNull(items[3].url)
    }

    @Test
    fun csvParserEdgeCases() {
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), Csv.parse("a,b\n1,2"))
        assertEquals(listOf(listOf("a", "b"), listOf("1", "")), Csv.parse("a,b\r\n1,\r\n"))
        assertEquals(listOf(listOf("x\"y", "z")), Csv.parse("\"x\"\"y\",z"))
        assertEquals(emptyList<List<String>>(), Csv.parse(""))
        assertNull(TakeoutParser.parseCsv("Name,Phone\nA,1", "x"))
    }

    @Test
    fun listNameIsTheFileName() {
        assertEquals("Want to go", TakeoutParser.baseName("Takeout/Saved/Want to go.csv"))
        assertEquals("Favourite places", TakeoutParser.baseName("Favourite places.csv"))
        assertEquals("Saved Places", TakeoutParser.baseName("Takeout/Maps (your places)/Saved Places.json"))
        assertEquals("Imported places", TakeoutParser.baseName("Takeout/Saved/.csv"))
    }

    // ---- The Takeout zip -------------------------------------------------------------------

    @Test
    fun zipIsReadDirectlyAndOtherFilesAreSkipped() {
        val bytes = zip(
            "Takeout/Maps (your places)/Saved Places.json" to savedPlacesJson,
            "Takeout/Saved/Want to go.csv" to wantToGoCsv,
            "Takeout/Saved/Favourite places.csv" to "Title,Note,URL,Tags,Comment\nHome,,\"https://www.google.com/maps/@28.6,77.2,15z\",,\n",
            "Takeout/Maps (your places)/Reviews.json" to """{"type":"FeatureCollection","features":[]}""",
            "Takeout/archive_browser.html" to "<html></html>",
            "Takeout/Maps/readme.txt" to "hi",
        )
        val files = TakeoutParser.load("takeout-2024.zip", ByteArrayInputStream(bytes))
        assertEquals(6, files.size)
        val parsed = TakeoutParser.parse(files)
        // 5 + 4 + 1 places; the html and the txt were not read, the empty Reviews has no places.
        assertEquals(10, parsed.items.size)
        assertEquals(setOf("Saved Places", "Want to go", "Favourite places"), parsed.items.map { it.list }.toSet())
        assertTrue(parsed.skippedFiles.contains("Takeout/archive_browser.html"))
        assertFalse(parsed.skippedFiles.contains("Takeout/Saved/Want to go.csv"))
    }

    @Test
    fun aPlainFileIsOneFile() {
        val files = TakeoutParser.load("Want to go.csv", ByteArrayInputStream(wantToGoCsv.toByteArray()))
        assertEquals(1, files.size)
        assertEquals(4, TakeoutParser.parse(files).items.size)
    }

    @Test
    fun aZipWithTooManyEntriesIsRefused() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            repeat(TakeoutParser.MAX_ZIP_ENTRIES + 1) { z.putNextEntry(ZipEntry("f$it.csv")); z.closeEntry() }
        }
        val r = runCatching { TakeoutParser.load("x.zip", ByteArrayInputStream(out.toByteArray())) }
        assertTrue(r.isFailure)
    }

    @Test
    fun aBigFileThatIsNotPlacesIsSkippedAndTheRestStillRead() {
        // A whole-account export: a large location history beside the saved places (report: it stopped the import).
        val history = "{\"locations\":[" + "{\"latitudeE7\":523731000,\"longitudeE7\":48922000},".repeat(TakeoutParser.MAX_OTHER_BYTES / 40) + "{}]}"
        val bytes = zip(
            "Takeout/Location History/Records.json" to history,
            "Takeout/Saved/Want to go.csv" to wantToGoCsv,
            "Takeout/Chrome/Settings.json" to "{}",
        )
        val files = TakeoutParser.load("takeout-full.zip", ByteArrayInputStream(bytes))
        assertEquals(3, files.size)
        assertEquals(0, files.first { it.name.endsWith("Records.json") }.bytes.size)
        val parsed = TakeoutParser.parse(files)
        assertEquals(4, parsed.items.size)
        assertTrue(parsed.skippedFiles.contains("Takeout/Location History/Records.json"))
        assertTrue(parsed.skippedFiles.contains("Takeout/Chrome/Settings.json"))
    }

    @Test
    fun placesFoldersAreKnown() {
        assertTrue(TakeoutParser.placesPath("Takeout/Saved/Want to go.csv"))
        assertTrue(TakeoutParser.placesPath("Takeout/Maps (your places)/Saved Places.json"))
        assertTrue(TakeoutParser.placesPath("Takeout\\Maps\\My labeled places\\Labeled places.json"))
        assertTrue(TakeoutParser.placesPath("Saved Places.json"))
        assertFalse(TakeoutParser.placesPath("Takeout/Location History/Records.json"))
        assertFalse(TakeoutParser.placesPath("Takeout/Maps/Commute routes/routes.json"))
    }

    // ---- Placing ------------------------------------------------------------------------------

    @Test
    fun positionComesFromTheFileThenTheLinkThenAnOfflineNameSearch() = runBlocking {
        val items = TakeoutParser.parseJson(savedPlacesJson, "Saved Places")!! + TakeoutParser.parseCsv(wantToGoCsv.trimStart('﻿'), "Want to go")!!
        val asked = ArrayList<String>()
        val search: suspend (String) -> List<NamedPoint> = { q ->
            asked += q
            when {
                q.contains("Rijksmuseum") -> listOf(NamedPoint("Rijksmuseum", 52.36, 4.8852))
                q.contains("Blue Door") -> listOf(NamedPoint("Door Repair Shop", 1.0, 1.0)) // not the same name: refused
                else -> emptyList()
            }
        }
        val r = TakeoutParser.resolve(items, search)
        val byName = r.items.associateBy { it.name }
        // File position.
        assertEquals(28.6129121, byName["India Gate"]!!.lat, 1e-9)
        // [0,0] with a link that has the position.
        assertEquals(28.5931, byName["Lodhi Garden"]!!.lat, 1e-9)
        // Geo Coordinates property.
        assertEquals(77.2437, byName["Old Fort"]!!.lon, 1e-9)
        // A link with a position in the path.
        assertEquals(52.37, byName["Cafe \"Central\""]!!.lat, 1e-9)
        // Only a place name in the link: found offline by name.
        assertEquals(52.36, byName["Rijksmuseum"]!!.lat, 1e-9)
        assertEquals(listOf("Want to go"), byName["Rijksmuseum"]!!.lists)
        assertEquals("Closed Mondays,\nbook ahead", byName["Rijksmuseum"]!!.note)
        // Nothing found: reported, never dropped silently.
        assertEquals(setOf("Mystery Cafe", "No coords at all", "Blue Door", "Just A Title"), r.unresolved.map { it.title }.toSet())
        assertEquals(items.size, r.items.size + r.unresolved.size)
        assertEquals(1, r.counts[TakeoutSource.NAME_SEARCH])
        assertEquals(2, r.counts[TakeoutSource.FILE_POSITION]) // India Gate, Old Fort
        assertEquals(2, r.counts[TakeoutSource.LINK]) // Lodhi Garden, Cafe Central
    }

    @Test
    fun searchFailureLeavesTheItemUnresolved() = runBlocking {
        val items = listOf(TakeoutItem("Somewhere", "Street 1", "", null, null, null, "L"))
        val r = TakeoutParser.resolve(items, { throw IllegalStateException("no index") })
        assertEquals(1, r.unresolved.size)
        assertTrue(r.items.isEmpty())
    }

    @Test
    fun nameMatching() {
        assertTrue(TakeoutParser.sameName("Café Central", "Cafe Central"))
        assertTrue(TakeoutParser.sameName("Rijksmuseum", "Rijksmuseum Amsterdam"))
        assertTrue(TakeoutParser.sameName("The Red Fort, Delhi", "Red Fort"))
        assertFalse(TakeoutParser.sameName("Blue Door", "Door Repair Shop"))
        assertFalse(TakeoutParser.sameName("", "x"))
    }

    @Test
    fun importMergesIntoListsAndIsRepeatable() = runBlocking {
        val items = TakeoutParser.parseCsv("Title,Note,URL\nA,n1,\"https://www.google.com/maps/@10.0,20.0,15z\"\nB,,\"https://www.google.com/maps/@11.0,21.0,15z\"\n", "Want to go")!! +
            TakeoutParser.parseCsv("Title,Note,URL\nA again,,\"https://www.google.com/maps/@10.0,20.0,15z\"\n", "Favourites")!!
        val r = TakeoutParser.resolve(items, noSearch())
        var n = 0
        val m = PlacesMerge.apply(PlacesData(), r.items, emptyList(), 1) { "t${n++}" }
        // The place in two files is one place in two lists.
        assertEquals(2, m.data.saved.size)
        assertEquals(1, m.merged)
        assertEquals(setOf("Want to go", "Favourites"), m.data.lists.map { it.name }.toSet())
        val a = m.data.savedAt(org.orbitmaps.app.geo.LngLat(20.0, 10.0))!!
        assertEquals("A", a.name)
        assertEquals("n1", a.note)
        assertEquals(2, a.lists.size)
        assertEquals(setOf("B", "A"), m.data.inList(m.data.listNamed("Want to go")!!.id).map { it.name }.toSet())
        // Again: nothing new.
        val again = PlacesMerge.apply(m.data, r.items, emptyList(), 2) { "u${n++}" }
        assertEquals(m.data, again.data)
        assertNotNull(again)
    }
}
