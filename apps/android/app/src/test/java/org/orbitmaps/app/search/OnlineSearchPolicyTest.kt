package org.orbitmaps.app.search

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.CONNAUGHT_PLACE
import org.orbitmaps.app.routing.RoutingFixtures.DELHI_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.region
import java.io.File
import java.nio.file.Files

class OnlineSearchPolicyTest {
    private lateinit var root: File
    private val shenzhen = LngLat(114.0579, 22.5431)

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-search-policy").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun insideADownloadedRegionTheQueryGoesOnlineOnlyWhenTapped() {
        val regions = listOf(region(root, "amsterdam", AMSTERDAM_BBOX), region(root, "delhi-ncr", DELHI_BBOX))
        // Typing "Vondelp" in Amsterdam with its pack installed: nothing is sent unasked.
        assertTrue(OnlineSearchPolicy.onTapOnly(CENTRAAL, regions))
        assertTrue(OnlineSearchPolicy.onTapOnly(CONNAUGHT_PLACE, regions))
        // The map in Shenzhen, no region there: search online as you type.
        assertFalse(OnlineSearchPolicy.onTapOnly(shenzhen, regions))
    }

    @Test
    fun nothingDownloadedSearchesOnlineAsYouType() {
        assertFalse(OnlineSearchPolicy.onTapOnly(shenzhen, emptyList()))
        assertFalse(OnlineSearchPolicy.onTapOnly(null, emptyList()))
    }

    @Test
    fun withoutAPositionOrMapCentreADownloadedRegionKeepsSearchOnThePhone() {
        assertTrue(OnlineSearchPolicy.onTapOnly(null, listOf(region(root, "amsterdam", AMSTERDAM_BBOX))))
    }
}
