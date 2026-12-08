package org.orbitmaps.app.ui.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

class AboutModelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun parsesTheGeneratedFormat() {
        val list = DependencyList.parse(
            """
            {"v": 1, "variant": "release", "commit": "abc1234", "dependencies": [
              {"group":"org.orbitmaps","name":"search-core","version":null,"title":"Orbit search-core","url":"https://github.com/namanwtf/orbit","spdx":"Apache-2.0","use":["Apache-2.0"],"recognised":true,"orbit":true,"pom":[]},
              {"group":"a.b","name":"zeta","version":"1.0","title":null,"url":null,"spdx":"MIT","use":["MIT"],"recognised":true,"pom":[]},
              {"group":"a.b","name":"alpha","version":"2.0","title":"Alpha","url":"https://example.org","spdx":"MIT","use":["MIT"],"recognised":true,"pom":[]},
              {"group":"c.d","name":"jna","version":"5","title":"JNA","url":null,"spdx":"LGPL-2.1-or-later OR Apache-2.0","use":["Apache-2.0"],"recognised":true,"pom":[]},
              {"group":"x.y","name":"odd","version":"0.1","title":"Odd","url":null,"spdx":null,"use":[],"recognised":false,"pom":[{"name":"Some licence","url":null}]}
            ]}
            """.trimIndent(),
        )
        assertEquals("abc1234", list.commit)
        assertEquals(5, list.dependencies.size)
        val search = list.dependencies[0]
        assertTrue(search.orbit)
        assertNull(search.version)
        assertEquals("org.orbitmaps:search-core", search.coordinates)
        assertEquals("zeta", list.dependencies[1].displayName)
        assertEquals(listOf("x.y:odd:0.1"), list.unrecognised.map { it.coordinates })

        val groups = list.byLicense()
        // Most used licence first, unrecognised always last; Orbit's own first in its group, then by name.
        assertEquals(listOf("Apache-2.0", "MIT", DependencyList.UNRECOGNISED), groups.map { it.first })
        assertEquals(listOf("search-core", "jna"), groups[0].second.map { it.name })
        assertEquals(listOf("alpha", "zeta"), groups[1].second.map { it.name })
    }

    @Test
    fun parsesCopyrightNoticesAndListsThemPerLicence() {
        val list = DependencyList.parse(
            """
            {"v": 1, "variant": "debug", "commit": "", "dependencies": [
              {"group":"org.orbitmaps","name":"search-core","version":null,"title":"Orbit search-core","url":null,"spdx":"Apache-2.0","use":["Apache-2.0"],"recognised":true,"orbit":true,"copyright":["Copyright (c) Orbit contributors"],"copyrightFrom":"project","pom":[]},
              {"group":"a.b","name":"zeta","version":"1.0","title":"Zeta","url":null,"spdx":"MIT","use":["MIT"],"recognised":true,"copyright":["Copyright (c) 2016, Zeta authors.", ""],"copyrightFrom":"artifact","pom":[]},
              {"group":"a.b","name":"alpha","version":"2.0","title":"Alpha","url":null,"spdx":"MIT","use":["MIT"],"recognised":true,"copyright":["Copyright (c) Alpha Org"],"copyrightFrom":"pom","pom":[]},
              {"group":"c.d","name":"old","version":"1","title":"Old","url":null,"spdx":"BSD-3-Clause","use":["BSD-3-Clause"],"recognised":true,"pom":[]}
            ]}
            """.trimIndent(),
        )
        val zeta = list.dependencies.first { it.name == "zeta" }
        assertEquals(listOf("Copyright (c) 2016, Zeta authors."), zeta.copyright)
        assertEquals("artifact", zeta.copyrightFrom)
        // A list written before notices existed still parses.
        val old = list.dependencies.first { it.name == "old" }
        assertEquals(emptyList<String>(), old.copyright)
        assertNull(old.copyrightFrom)
        // The licence page lists its components by name.
        assertEquals(listOf("alpha", "zeta"), list.underLicense("MIT").map { it.name })
        assertEquals(listOf("search-core"), list.underLicense("Apache-2.0").map { it.name })
        assertEquals(emptyList<Dependency>(), list.underLicense("ISC"))
        assertTrue(LicenseTexts["MIT"]!!.listsNotices)
        assertTrue(LicenseTexts["GPL-2.0-with-classpath-exception"]!!.listsNotices)
        assertTrue(!LicenseTexts["ODbL-1.0"]!!.listsNotices)
    }

    @Test
    fun licenceLabels() {
        assertEquals("MIT License", LicenseTexts.label("MIT"))
        assertEquals("LGPL-2.1-or-later or Apache License 2.0", LicenseTexts.label("LGPL-2.1-or-later OR Apache-2.0"))
        assertEquals("Licence not recognised", LicenseTexts.label(null))
        assertEquals("0.1.0 (abc1234)", versionLine("0.1.0", "abc1234"))
        assertEquals("0.1.0-debug", versionLine("0.1.0-debug", ""))
    }

    @Test
    fun dataCreditsAreCompleteAndPointToBundledTexts() {
        val titles = DataCredits.map.map { it.title }
        for (t in listOf("OpenStreetMap", "OpenMapTiles schema", "Natural Earth", "Water polygons", "timezone-boundary-builder", "Noto Sans")) {
            assertTrue("$t is missing from the data credits", t in titles)
        }
        val osm = DataCredits.map.first { it.title == "OpenStreetMap" }
        assertEquals("© OpenStreetMap contributors", osm.notice)
        assertEquals("ODbL-1.0", osm.licenseId)
        assertEquals("https://www.openstreetmap.org/copyright", osm.url)
        assertEquals("OFL-1.1", DataCredits.map.first { it.title == "Noto Sans" }.licenseId)
        assertEquals("CC BY 4.0", DataCredits.map.first { it.title == "OpenMapTiles schema" }.license)
        // Overture places in the search packs: its citation, and Foursquare's notice under Apache-2.0
        val overture = DataCredits.map.first { it.title == "Overture Maps places" }
        assertEquals("Overture Maps Foundation, overturemaps.org", overture.notice)
        assertEquals("https://cdla.dev/permissive-2-0/", overture.licenseUrl)
        assertEquals("Apache-2.0", DataCredits.map.first { it.title == "Foursquare OS Places" }.licenseId)
        // Overture buildings in the map of Delhi NCR (open_buildings.py): ODbL, every source the packs use named.
        val buildings = DataCredits.map.first { it.title == "Overture Maps buildings" }
        assertEquals("ODbL-1.0", buildings.licenseId)
        for (source in listOf("Overture Maps Foundation", "Microsoft ML Buildings", "Google Open Buildings")) {
            assertTrue(source, source in buildings.notice)
        }
        for (licence in listOf("ODbL", "CC BY 4.0")) assertTrue(licence, licence in buildings.license)
        assertEquals("https://docs.overturemaps.org/attribution/", buildings.url)
        assertTrue("ODbL" in DataCredits.ODBL_PACKS && "building footprints from Overture Maps" in DataCredits.ODBL_PACKS)
        for (id in DataCredits.licenseIds) assertTrue("no bundled text for $id", LicenseTexts[id] != null)
        // Every credit can be checked: either a bundled licence text or a licence address.
        for (c in DataCredits.map + DataCredits.rules) {
            assertTrue(c.title, c.licenseId != null || c.licenseUrl != null || c.license.startsWith("Public"))
            assertTrue(c.title, c.url.startsWith("https://"))
        }
        assertTrue(DataCredits.rules.any { "Default_speed_limits" in it.url })
    }

    @Test
    fun readsFeedCreditsFromARealTransitPack() {
        // Built by infra/packs/transit from its gtfs-mini fixture:
        // python -m orbit_transit build -o fixture-transit.bin --region fixture --name "Fixture City" \
        //     --built-at 2026-01-01T00:00:00Z fixtures/gtfs-mini
        val url = javaClass.getResource("/about/fixture-transit.bin")!!
        val meta = TransitMeta.read(File(url.toURI()))
        assertEquals("orbit-transit", meta["format"])
        val credits = TransitMeta.credits("fallback", meta)
        assertEquals("Fixture City", credits.regionName)
        assertEquals("2026-01-01", credits.validFrom)
        assertEquals("2026-12-31", credits.validUntil)
        assertEquals(listOf(FeedCredit("Fixture Transit Open Data", "Fixture Transit Open Data", "", "")), credits.feeds)
    }

    @Test
    fun readsStoredAndCompressedMetaSections() {
        val meta = linkedMapOf(
            "format" to "orbit-transit", "name" to "Amsterdam", "feeds" to "2",
            "feed.0.id" to "nl-OpenOV", "feed.0.publisher" to "OpenOV", "feed.0.license" to "CC0-1.0",
            "feed.0.attribution" to "OpenOV (Dutch national GTFS)", "feed.0.url" to "https://gtfs.ovapi.nl/nl/gtfs-nl.zip",
            "feed.1.id" to "xx", "feed.1.publisher" to "", "feed.1.license" to "", "feed.1.attribution" to "",
        )
        for (compress in listOf(false, true)) {
            val f = tmp.newFile("pack-$compress.bin")
            f.writeBytes(ortp(meta, compress))
            val feeds = TransitMeta.feeds(TransitMeta.read(f))
            assertEquals(2, feeds.size)
            assertEquals(FeedCredit("OpenOV (Dutch national GTFS)", "OpenOV", "CC0-1.0", "https://gtfs.ovapi.nl/nl/gtfs-nl.zip"), feeds[0])
            assertEquals("xx", feeds[1].attribution)
        }
    }

    @Test
    fun rejectsFilesThatAreNotTransitPacks() {
        val f = tmp.newFile("junk.bin")
        f.writeBytes(ByteArray(64) { it.toByte() })
        assertThrows { TransitMeta.read(f) }
        val short = tmp.newFile("short.bin")
        short.writeBytes(byteArrayOf(1, 2, 3))
        assertThrows { TransitMeta.read(short) }
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            return
        }
        throw AssertionError("expected an IOException")
    }

    /** A minimal ORTP v1 file with only a META section (packages/transit-core/README.md). */
    private fun ortp(meta: Map<String, String>, compress: Boolean): ByteArray {
        val raw = ByteArrayOutputStream()
        fun u(v: Int) {
            var x = v
            while (x >= 0x80) { raw.write((x and 0x7F) or 0x80); x = x ushr 7 }
            raw.write(x)
        }
        fun s(v: String) { val b = v.toByteArray(); u(b.size); raw.write(b) }
        u(meta.size)
        for ((k, v) in meta) { s(k); s(v) }
        val rawBytes = raw.toByteArray()
        val stored = if (compress) {
            val d = Deflater(9)
            d.setInput(rawBytes); d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            d.end()
            out.toByteArray()
        } else rawBytes
        val crc = CRC32().apply { update(rawBytes) }.value
        val header = ByteBuffer.allocate(12 + 24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x5054524F).putShort(1).putShort(1).putInt(1)
        header.put("META".toByteArray()).putInt(36).putInt(stored.size).putInt(rawBytes.size).putInt(crc.toInt())
        header.put(if (compress) 1 else 0).put(0).put(0).put(0)
        return header.array() + stored
    }
}
