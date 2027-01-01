package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Exporting waiting answers as a standard osmChange 0.6 review draft, and the (empty) upload seam. */
class OsmChangeTest {
    private val cafe = QuestionPlace("Cafe Nova", "food", 28.613901, 77.209)
    private val shop = QuestionPlace("Corner Store", "shop", 52.3731, 4.8922)

    private fun queued(place: QuestionPlace, answer: MapAnswer, id: Long = 1L) = QueuedAnswer(id, place, answer, id)

    private fun parse(xml: String) = DocumentBuilderFactory.newInstance().also { it.isNamespaceAware = false }
        .newDocumentBuilder().parse(InputSource(StringReader(xml)))

    private fun tagValues(node: Element): Map<String, String> {
        val tags = node.getElementsByTagName("tag")
        return (0 until tags.length).associate {
            val e = tags.item(it) as Element
            e.getAttribute("k") to e.getAttribute("v")
        }
    }

    @Test
    fun wellFormedOsmChangeWithACreatedNode() {
        val xml = OsmChange.document(listOf(queued(cafe, MapAnswer.Hours(setOf(0, 1, 2, 3, 4), 9 * 60, 18 * 60))))
        val doc = parse(xml)
        assertEquals("osmChange", doc.documentElement.nodeName)
        assertEquals("0.6", doc.documentElement.getAttribute("version"))
        assertEquals("Orbit", doc.documentElement.getAttribute("generator"))
        assertEquals(1, doc.getElementsByTagName("create").length)
        val nodes = doc.getElementsByTagName("node")
        assertEquals(1, nodes.length)
        val node = nodes.item(0) as Element
        assertEquals("-1", node.getAttribute("id"))
        assertEquals("0", node.getAttribute("version"))
        assertEquals(28.613901, node.getAttribute("lat").toDouble(), 1e-6)
        assertEquals(77.209, node.getAttribute("lon").toDouble(), 1e-6)
        val tags = tagValues(node)
        assertEquals("Mo-Fr 09:00-18:00", tags["opening_hours"])
        // Every created node carries a fixme so a mapper never uploads it blindly.
        assertTrue(tags.containsKey("fixme"))
        assertTrue(tags.getValue("fixme").contains("Cafe Nova"))
        assertTrue(tags.getValue("fixme").contains("merge"))
    }

    @Test
    fun addressProducesHouseNumberAndStreetTags() {
        val xml = OsmChange.document(listOf(queued(cafe, MapAnswer.Address("34", "Baker Street"))))
        val node = parse(xml).getElementsByTagName("node").item(0) as Element
        val tags = tagValues(node)
        assertEquals("34", tags["addr:housenumber"])
        assertEquals("Baker Street", tags["addr:street"])
    }

    @Test
    fun wheelchairProducesWheelchairTag() {
        val xml = OsmChange.document(listOf(queued(cafe, MapAnswer.Wheelchair(WheelchairAccess.LIMITED))))
        val tags = tagValues(parse(xml).getElementsByTagName("node").item(0) as Element)
        assertEquals("limited", tags["wheelchair"])
    }

    @Test
    fun onlyAnswersThatCarryAMachineTagAreExported() {
        val items = listOf(
            queued(cafe, MapAnswer.Hours(setOf(0, 1, 2, 3, 4), 9 * 60, 18 * 60), id = 1L),
            queued(cafe, MapAnswer.HoursText("weekday mornings, ask inside"), id = 2L), // free text: no tag
            queued(cafe, MapAnswer.Cuisine("tacos, sushi, curry, pasta"), id = 3L), // more than three: no cuisine tag
            queued(shop, MapAnswer.Address("12", "High Road"), id = 4L),
        )
        assertEquals(2, OsmChange.exportableCount(items))
        assertEquals(listOf(1L, 4L), OsmChange.exportable(items).map { it.id })
        val nodes = parse(OsmChange.document(items)).getElementsByTagName("node")
        assertEquals(2, nodes.length)
    }

    @Test
    fun negativeIdsAreUniqueAndSequential() {
        val items = listOf(
            queued(cafe, MapAnswer.Wheelchair(WheelchairAccess.YES), id = 1L),
            queued(shop, MapAnswer.Address("12", "High Road"), id = 2L),
        )
        val nodes = parse(OsmChange.document(items)).getElementsByTagName("node")
        assertEquals("-1", (nodes.item(0) as Element).getAttribute("id"))
        assertEquals("-2", (nodes.item(1) as Element).getAttribute("id"))
    }

    @Test
    fun emptyAndNoTagAnswersGiveAWellFormedEmptyChangeset() {
        for (items in listOf<List<QueuedAnswer>>(emptyList(), listOf(queued(cafe, MapAnswer.HoursText("ask inside"))))) {
            val xml = OsmChange.document(items)
            val doc = parse(xml)
            assertEquals("osmChange", doc.documentElement.nodeName)
            assertEquals(0, doc.getElementsByTagName("create").length)
            assertEquals(0, doc.getElementsByTagName("node").length)
        }
    }

    @Test
    fun oddPlaceNamesAndValuesStayWellFormed() {
        val tricky = QuestionPlace("Ben & \"Jerry's\" <Ice> 'Cream'", "food", 12.0, 77.0)
        val xml = OsmChange.document(listOf(queued(tricky, MapAnswer.Cuisine("Ice cream"))))
        // Parses despite &, <, >, " and ' in the place name woven into the fixme attribute.
        val node = parse(xml).getElementsByTagName("node").item(0) as Element
        val tags = tagValues(node)
        assertEquals("ice_cream", tags["cuisine"])
        assertTrue(tags.getValue("fixme").contains("Ben & \"Jerry's\" <Ice> 'Cream'"))
        assertFalse(xml.contains("Jerry's\" <Ice>")) // the raw, unescaped form must not appear
    }

    @Test
    fun fileNameIsDatedWithOscSuffix() {
        assertEquals("orbit-osm-changes-2027-01-01.osc", OsmChange.fileName("2027-01-01"))
    }

    @Test
    fun theUploadSeamUploadsNothingAndSaysSo() {
        val result = NoUploadConfigured.upload(OsmChange.document(listOf(queued(cafe, MapAnswer.Wheelchair(WheelchairAccess.NO)))))
        assertSame(OsmUploadResult.NotConfigured, result)
        assertTrue(NoUploadConfigured.MESSAGE.contains("not set up"))
    }

    @Test
    fun exportableIsEmptyForNoAnswers() {
        assertTrue(OsmChange.exportable(emptyList()).isEmpty())
        assertNull(OsmChange.exportable(emptyList()).firstOrNull())
    }
}
