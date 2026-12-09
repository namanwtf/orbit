package org.orbitmaps.app.ev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.categories.CategoryPlaces

class ChargerInfoTest {
    @Test
    fun allFieldsAsTheIndexWritesThem() {
        val i = ChargerInfo.parse("Ionity Hub", "c=4;op=Ionity;s=type2_combo,chademo,type2")
        assertEquals(ChargerInfo("Ionity Hub", "Ionity", listOf("CCS2", "CHAdeMO", "Type 2"), 4), i)
        assertEquals("Ionity · CCS2, CHAdeMO, Type 2 · 4 charging points", i.detail())
    }

    @Test
    fun olderPacksHaveTheBareCapacity() {
        assertEquals(ChargerInfo(null, null, emptyList(), 4), ChargerInfo.parse("", "4"))
        assertEquals(ChargerInfo(null, null, emptyList(), null), ChargerInfo.parse("", ""))
        assertEquals(ChargerInfo(null, null, emptyList(), null), ChargerInfo.parse(" ", "many"))
        assertEquals("1 charging point", ChargerInfo.parse("", "1").detail())
    }

    @Test
    fun nothingIsMadeUp() {
        val i = ChargerInfo.parse("Depot", "")
        assertNull(i.detail())
        assertEquals("Depot", i.name)
        // Unknown keys and socket types are ignored, never shown raw.
        val odd = ChargerInfo.parse("", "c=0;power=50;s=type9,schuko;op=")
        assertEquals(ChargerInfo(null, null, listOf("Schuko"), null), odd)
    }

    @Test
    fun operatorNamedLikeTheStationIsNotRepeated() {
        val i = ChargerInfo.parse("Tesla", "op=Tesla;s=tesla_supercharger")
        assertEquals("Tesla", i.detail())
        assertEquals("CCS2", ChargerInfo.parse("Hub", "op=X;s=type2_combo").detail(includeOperator = false))
    }

    @Test
    fun categorySearchShowsTheSameFacts() {
        val f = RoadFeature("charging", LngLat(77.2, 28.6), "", "c=2;op=Tata Power;s=type2")
        assertEquals("Tata Power · Type 2 · 2 charging points", CategoryPlaces.featureDetail(f))
        assertEquals("4 charging points", CategoryPlaces.featureDetail(RoadFeature("charging", LngLat(0.0, 0.0), "", "4")))
    }
}
