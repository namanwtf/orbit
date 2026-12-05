package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchOnlineTextTest {
    @Test
    fun namesTheServerTheWordsGoTo() {
        assertEquals("photon.komoot.io", SearchOnlineText.host("https://photon.komoot.io/api"))
        assertEquals("example.org", SearchOnlineText.host(" https://www.example.org:8443/search "))
        assertEquals("Sends what you typed to photon.komoot.io", SearchOnlineText.disclosure("photon.komoot.io"))
    }

    @Test
    fun withoutAHostItStillSaysTheWordsLeaveThePhone() {
        assertNull(SearchOnlineText.host(null))
        assertNull(SearchOnlineText.host("not a url"))
        assertEquals("Sends what you typed to the online search server", SearchOnlineText.disclosure(null))
    }
}
