package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceActionsTest {
    @Test
    fun aPlainPlaceOffersTheThreePrimaryActionsAndNoContacts() {
        val a = PlaceActions.of(null)
        assertTrue(a.directions)
        assertTrue(a.save)
        assertTrue(a.share)
        assertFalse(a.hasContacts)
        assertEquals(emptyList<PlaceActions.Contact>(), a.contacts)
    }

    @Test
    fun eachContactActionAppearsOnlyWhenItsTagIsPresent() {
        val phone = PlaceActions.of(PlaceDetails(phone = "+91 11 2345 6789"))
        assertTrue(phone.call)
        assertFalse(phone.website)
        assertFalse(phone.hours)

        val site = PlaceActions.of(PlaceDetails(website = "example.org"))
        assertTrue(site.website)
        assertFalse(site.call)

        val hours = PlaceActions.of(PlaceDetails(openingHours = "Mo-Fr 09:00-17:00"))
        assertTrue(hours.hours)
        assertFalse(hours.call)
    }

    @Test
    fun allContactsListInDisplayOrder() {
        val a = PlaceActions.of(PlaceDetails(phone = "123", website = "x.com", openingHours = "24/7"))
        assertTrue(a.hasContacts)
        assertEquals(
            listOf(PlaceActions.Contact.CALL, PlaceActions.Contact.WEBSITE, PlaceActions.Contact.HOURS),
            a.contacts,
        )
    }

    @Test
    fun blankOrWhitespaceTagsCountAsAbsent() {
        val a = PlaceActions.of(PlaceDetails(phone = "  ", website = "", openingHours = "\t"))
        assertFalse(a.call)
        assertFalse(a.website)
        assertFalse(a.hours)
        assertFalse(a.hasContacts)
    }

    @Test
    fun normalizedTrimsAndDropsBlanksAndDeduplicatesChips() {
        val d = PlaceDetails(
            phone = "  +91 11 2345 6789  ",
            website = "  ",
            openingHours = null,
            tags = listOf("Italian", " Italian ", "", "Vegetarian"),
        ).normalized()
        assertEquals("+91 11 2345 6789", d.phone)
        assertEquals(null, d.website)
        assertEquals(listOf("Italian", "Vegetarian"), d.tags)
    }
}
