package org.orbitmaps.app.places

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.PinDescription
import java.io.File

/** "Parked here" stays on a dropped pin after its title became "Near …" (report: suspected, confirmed in code). */
class ParkedHereTest {
    private val spot = LngLat(4.89, 52.37)

    @Test
    fun offeredOnPinsAndMyLocationOnly() {
        assertTrue(ParkedHere.offered(Place(PinDescription.DEFAULT_TITLE, null, spot), dropped = false))
        assertTrue(ParkedHere.offered(Place(ParkedHere.MY_LOCATION, null, spot), dropped = false))
        assertTrue(ParkedHere.offered(Place("Near Dam Square, Centrum", null, spot), dropped = true))
        // A named place, a place with a kind, or a shared label: no.
        assertFalse(ParkedHere.offered(Place("Near Dam Square, Centrum", null, spot), dropped = false))
        assertFalse(ParkedHere.offered(Place("Rijksmuseum", "museum", spot), dropped = false))
        assertFalse(ParkedHere.offered(Place(PinDescription.DEFAULT_TITLE, "museum", spot), dropped = false))
    }

    @Test
    fun theRetitledPinIsStillADroppedPin() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = File.createTempFile("parked-here", "").apply { delete(); mkdirs() }
        try {
            val book = PlacesBook(scope, dir, Dispatchers.IO, clock = { 1000 })
            book.show(Place(PinDescription.DEFAULT_TITLE, null, spot), fly = false, zoom = null)
            val serial = book.card.value!!.serial
            book.retitleDroppedPin(serial, "Near Dam Square, Centrum")
            val card = book.card.value!!
            assertEquals("Near Dam Square, Centrum", card.place.name)
            assertTrue(card.dropped)
            assertTrue(ParkedHere.offered(card.place, card.dropped))
            // Another place's card is not a dropped pin.
            book.show(Place("Rijksmuseum", "museum", spot), fly = false, zoom = null)
            assertFalse(book.card.value!!.dropped)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
