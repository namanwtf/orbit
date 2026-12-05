package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainTest {
    private val region = TerrainSource("delhi", "pmtiles://file:///d/terrain.pmtiles", "pmtiles://file:///d/contours.pmtiles", "k")

    private fun style(): JSONObject = JSONObject()
        .put("sources", JSONObject())
        .put(
            "layers",
            JSONArray().apply {
                for (id in listOf("background", "landcover", "building", "road-minor-case", "peak", OrbitStyle.FIRST_LABEL_LAYER, "place-city")) {
                    put(JSONObject().put("id", id).put("type", "line").put("layout", JSONObject().put("text-field", "x")))
                }
            },
        )

    private fun ids(s: JSONObject) = (0 until s.getJSONArray("layers").length()).map { s.getJSONArray("layers").getJSONObject(it).getString("id") }

    @Test
    fun heightsAreInMetresOrFeet() {
        assertEquals("320 m", Terrain.heightText(320.0, false))
        assertEquals("1,050 ft", Terrain.heightText(320.0, true))
        assertEquals("0 m", Terrain.heightText(0.4, false))
    }

    @Test
    fun theAttributionIsTheLicencesWording() {
        assertEquals("Contains modified Copernicus DEM data", Terrain.ATTRIBUTION)
    }

    @Test
    fun noTerrainLeavesTheStyleAlone() {
        val s = style()
        val before = ids(s)
        Terrain.insert(s, MapTheme.DAY, ReliefStyle.NONE)
        assertEquals(before, ids(s))
        assertEquals(0, s.getJSONObject("sources").length())
    }

    @Test
    fun terrainSitsUnderBuildingsAndItsLabelsUnderTheNames() {
        val s = style()
        Terrain.insert(s, MapTheme.DAY, ReliefStyle(listOf(region), false))
        val all = ids(s)
        val hill = all.indexOf(Terrain.hillshadeId("delhi"))
        assertTrue(hill in 0 until all.indexOf("building"))
        assertEquals(hill + 1, all.indexOf(Terrain.minorId("delhi")))
        assertTrue(all.indexOf(Terrain.labelId("delhi")) < all.indexOf(OrbitStyle.FIRST_LABEL_LAYER))
        assertTrue(all.indexOf(Terrain.labelId("delhi")) > all.indexOf("road-minor-case"))
        val sources = s.getJSONObject("sources")
        assertEquals("raster-dem", sources.getJSONObject(Terrain.demSourceId("delhi")).getString("type"))
        assertEquals("terrarium", sources.getJSONObject(Terrain.demSourceId("delhi")).getString("encoding"))
        assertEquals("vector", sources.getJSONObject(Terrain.contourSourceId("delhi")).getString("type"))
        assertEquals(Terrain.ATTRIBUTION, sources.getJSONObject(Terrain.demSourceId("delhi")).getString("attribution"))
    }

    @Test
    fun theUnitReachesTheContourAndPeakLabels() {
        val m = style().also { Terrain.insert(it, MapTheme.NIGHT, ReliefStyle(listOf(region), false)) }
        val f = style().also { Terrain.insert(it, MapTheme.NIGHT, ReliefStyle(listOf(region), true)) }
        fun label(s: JSONObject) = (0 until s.getJSONArray("layers").length()).map { s.getJSONArray("layers").getJSONObject(it) }
            .first { it.getString("id") == Terrain.labelId("delhi") }.getJSONObject("layout").getJSONArray("text-field").toString()
        assertTrue(label(m).contains("\" m\""))
        assertTrue(label(f).contains("\" ft\""))
        fun peak(s: JSONObject) = (0 until s.getJSONArray("layers").length()).map { s.getJSONArray("layers").getJSONObject(it) }
            .first { it.getString("id") == Terrain.PEAK }.getJSONObject("layout").get("text-field").toString()
        assertEquals("x", peak(m))
        assertTrue(peak(f).contains("ft"))
    }

    @Test
    fun feetAloneStillConvertsPeaksWithoutAddingLayers() {
        val s = style()
        val before = ids(s).size
        Terrain.insert(s, MapTheme.DAY, ReliefStyle(emptyList(), true))
        assertEquals(before, ids(s).size)
        assertFalse(s.getJSONObject("sources").length() > 0)
    }

    @Test
    fun twoRegionsGetTheirOwnLayers() {
        val s = style()
        Terrain.insert(s, MapTheme.DAY, ReliefStyle(listOf(region, region.copy(regionId = "goa")), false))
        val all = ids(s)
        for (r in listOf("delhi", "goa")) for (id in Terrain.layerIds(r)) assertTrue(id, id in all)
        assertEquals(all.size, all.toSet().size)
    }
}
