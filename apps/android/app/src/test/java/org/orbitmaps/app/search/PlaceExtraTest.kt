package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.places.PlaceActions

class PlaceExtraTest {
    private fun parse(obj: Map<String, Any?>, loc: List<String> = emptyList()) = PlaceExtra.parse(obj, loc, HashMap())

    @Test
    fun theRowsShortKeysBecomeCardDetails() {
        val e = parse(
            mapOf("p" to "+91 11 2222 3333", "h" to "Mo-Sa 09:00-18:00", "w" to "shop.example", "c" to "pizza;italian_pizza", "wc" to "y", "a" to "5, MG Road", "l" to 1.0),
            loc = listOf("x", "Sector 29, Gurgaon 122001"),
        )!!
        val d = e.toDetails()
        assertEquals("+91 11 2222 3333", d.phone)
        assertEquals("Mo-Sa 09:00-18:00", d.openingHours)
        assertEquals("shop.example", d.website)
        assertEquals(listOf("Pizza", "Italian Pizza", "Wheelchair accessible"), d.tags)
        assertEquals("5, MG Road, Sector 29, Gurgaon 122001", d.address)
        // the card's Call / Website / Hours rows now fill in
        val actions = PlaceActions.of(d)
        assertTrue(actions.call && actions.website && actions.hours)
    }

    @Test
    fun descriptionAndWikiLinksBecomeCardDetails() {
        val e = parse(mapOf("d" to "A 17th-century mausoleum on the Yamuna.", "wd" to "Q9141", "wk" to "en:Taj Mahal"))!!
        assertEquals("A 17th-century mausoleum on the Yamuna.", e.description)
        assertEquals("Q9141", e.wikidata)
        assertEquals("en:Taj Mahal", e.wikipedia)
        val d = e.toDetails()
        assertEquals("A 17th-century mausoleum on the Yamuna.", d.description)
        assertEquals("Q9141", d.wikidata)
        assertEquals("en:Taj Mahal", d.wikipedia)
    }

    @Test
    fun aLoneDescriptionIsStillDetails() {
        // A place that carries only a description (no phone/website/hours) is not treated as empty.
        val e = parse(mapOf("d" to "A quiet neighbourhood park."))!!
        assertEquals("A quiet neighbourhood park.", e.toDetails().description)
    }

    @Test
    fun nothingUsableIsNull() {
        assertNull(parse(emptyMap()))
        assertNull(parse(mapOf("p" to "  ", "wc" to "maybe", "l" to 4.0)))
    }

    @Test
    fun anOutOfRangeLocalityOnlyDropsTheLocality() {
        assertEquals("1 Road", parse(mapOf("a" to "1 Road", "l" to 7.0), listOf("A"))!!.toDetails().address)
    }

    @Test
    fun addressPartsAreNotRepeated() {
        assertEquals("H-34, Sector 29, Gurgaon", PlaceExtra(address = "H-34, Sector 29", locality = "Sector 29, Gurgaon").fullAddress())
        assertEquals("Gurgaon", PlaceExtra(locality = "Gurgaon").fullAddress())
        assertNull(PlaceExtra().fullAddress())
    }

    @Test
    fun wheelchairChips() {
        assertEquals("Partly wheelchair accessible", PlaceExtra.wheelchairChip("l"))
        assertEquals("Not wheelchair accessible", PlaceExtra.wheelchairChip("n"))
        assertNull(PlaceExtra.wheelchairChip(null))
        assertEquals(emptyList<String>(), PlaceExtra.cuisineChips(null))
        assertEquals(listOf("North Indian"), PlaceExtra.cuisineChips(" north_indian ;; "))
    }

    @Test
    fun sharedStringsAreOneObject() {
        val pool = HashMap<String, String>()
        val a = PlaceExtra.parse(mapOf("h" to String("Mo-Su 10:00-22:00".toCharArray())), emptyList(), pool)!!
        val b = PlaceExtra.parse(mapOf("h" to String("Mo-Su 10:00-22:00".toCharArray())), emptyList(), pool)!!
        assertTrue(a.hours === b.hours)
    }

    @Test
    fun keysTellPlacesApart() {
        val k = PlaceExtra.key("Cafe", "food", 77.21, 28.61)
        assertEquals(k, PlaceExtra.key("Cafe", "food", 77.21, 28.61))
        assertNotEquals(k, PlaceExtra.key("Cafe", "shop", 77.21, 28.61))
        assertNotEquals(k, PlaceExtra.key("Cafe 2", "food", 77.21, 28.61))
        assertNotEquals(k, PlaceExtra.key("Cafe", "food", 77.21001, 28.61))
        assertNotEquals(k, PlaceExtra.key("Cafe", "food", 77.21, 28.61001))
    }

    @Test
    fun aRowFromOvertureIsMarked() {
        val pool = HashMap<String, String>()
        assertTrue(PlaceExtra.parse(mapOf("p" to "+91 1", "s" to "o"), emptyList(), pool)!!.overture)
        assertTrue(!PlaceExtra.parse(mapOf("p" to "+91 1"), emptyList(), pool)!!.overture)
        // The card shows the same details either way.
        assertEquals(PlaceExtra(phone = "+91 1").toDetails(), PlaceExtra(phone = "+91 1", overture = true).toDetails())
    }
}
