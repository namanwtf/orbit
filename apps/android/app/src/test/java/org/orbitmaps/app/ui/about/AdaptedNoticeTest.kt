package org.orbitmaps.app.ui.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.transit.TransitPlanner
import java.io.File

class AdaptedNoticeTest {
    private fun feed(license: String) = FeedCredit("Feed", "Publisher", license, "")

    @Test
    fun ccByFeedsShowTheNotice() {
        for (id in listOf("CC-BY-4.0", "CC-BY-3.0", "CC-BY-2.0", "CC-BY-SA-4.0", "CC-BY-SA-2.5", "cc-by-4.0", " CC-BY-4.0 ", "DL-DE-BY-2.0")) {
            assertTrue(id, feed(id).adapted)
        }
        for (url in listOf(
            "https://creativecommons.org/licenses/by/4.0/",
            "http://creativecommons.org/licenses/by-sa/3.0/",
            "https://www.creativecommons.org/licenses/by/2.0",
            "https://www.govdata.de/dl-de/by-2-0",
        )) {
            assertTrue(url, feed(url).adapted)
        }
    }

    @Test
    fun publicDomainAndOtherFeedsShowNoNotice() {
        for (id in listOf(
            "CC0-1.0", "PDDL-1.0", "ODbL-1.0", "ODC-By-1.0", "MIT", "OGL-UK-3.0", "etalab-2.0", "NLOD-2.0", "DL-DE-ZERO-2.0",
            "https://www.govdata.de/dl-de/zero-2-0",
            "https://creativecommons.org/publicdomain/zero/1.0/", "https://creativecommons.org/licenses/bysomething",
            "", "  ",
        )) {
            assertFalse(id, feed(id).adapted)
        }
    }

    @Test
    fun packMetaShowsTheNoticeOnlyWhenSomeFeedIsCcBy() {
        val cc0 = mapOf("feeds" to "1", "feed.0.id" to "a", "feed.0.license" to "CC0-1.0")
        assertFalse(AdaptedNotice.anyFeed(cc0))
        assertFalse(TransitMeta.feeds(cc0).single().adapted)

        val mixed = cc0 + mapOf("feeds" to "2", "feed.1.id" to "b", "feed.1.license" to "CC-BY-4.0")
        assertTrue(AdaptedNotice.anyFeed(mixed))
        assertEquals(listOf(false, true), TransitMeta.feeds(mixed).map { it.adapted })
    }

    @Test
    fun oldPackWithoutLicenceKeysShowsNoNotice() {
        // Packs built before licences were recorded carry only id/publisher/attribution.
        val old = mapOf("format" to "orbit-transit", "feeds" to "1", "feed.0.id" to "old", "feed.0.publisher" to "Old Transit")
        val feeds = TransitMeta.feeds(old)
        assertEquals(FeedCredit("Old Transit", "Old Transit", "", ""), feeds.single())
        assertFalse(feeds.single().adapted)
        assertFalse(AdaptedNotice.anyFeed(old))
        assertFalse(AdaptedNotice.anyFeed(emptyMap()))
    }

    @Test
    fun realPackWithoutALicenceShowsNoNotice() {
        val about = File(javaClass.getResource("/about/fixture-transit.bin")!!.toURI())
        assertFalse(TransitMeta.credits("fixture", TransitMeta.read(about)).feeds.any { it.adapted })
        val core = File("../../../packages/transit-core/src/test/resources/fixture-transit.bin")
        assertTrue(core.absolutePath, core.isFile)
        assertFalse(TransitPlanner.open(core).adapted)
    }

    @Test
    fun noticeTextIsAStringResource() {
        val strings = listOf(File("src/main/res/values/strings.xml"), File("app/src/main/res/values/strings.xml")).first { it.isFile }.readText()
        assertTrue(strings.contains("""<string name="transit_feed_adapted">Adapted: trimmed to the region and dates</string>"""))
    }
}
