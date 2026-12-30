package org.orbitmaps.guidance

import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.InstructionBuilder
import org.orbitmaps.guidance.phrasing.Maneuver
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.phrasing.RoadKind
import org.orbitmaps.guidance.phrasing.roadKindTail
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A road with no name is named by its kind, on the turn card and in the voice alike. */
class RoadKindPhrasingTest {
    private val b = InstructionBuilder(UnitSystem.METRIC)

    private fun keepLeft(kind: RoadKind?, name: String? = null, towards: String? = null) =
        Maneuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_LEFT, roadName = name, towards = towards, roadKind = kind)

    @Test
    fun eachKindHasItsTail() {
        assertEquals("onto the service road", EnglishPhrasebook.roadKindTail(RoadKind.SERVICE_ROAD))
        assertEquals("onto the slip road", EnglishPhrasebook.roadKindTail(RoadKind.SLIP_ROAD))
        assertEquals("up the flyover", EnglishPhrasebook.roadKindTail(RoadKind.FLYOVER))
        assertEquals("into the underpass", EnglishPhrasebook.roadKindTail(RoadKind.UNDERPASS))
        assertEquals("to stay on the expressway", EnglishPhrasebook.roadKindTail(RoadKind.EXPRESSWAY))
        assertEquals("to stay on the main road", EnglishPhrasebook.roadKindTail(RoadKind.MAIN_ROAD))
        assertEquals("onto the slip road towards Sector 18", EnglishPhrasebook.roadKindTail(RoadKind.SLIP_ROAD, "Sector 18"))
        assertEquals("up the flyover", EnglishPhrasebook.roadKindTail(RoadKind.FLYOVER, " "))
    }

    @Test
    fun cardAndVoiceSayTheKind() {
        val i = b.build(keepLeft(RoadKind.SERVICE_ROAD), 300.0)
        assertEquals("Keep left", i.banner)
        assertEquals("onto the service road", i.detail)
        assertEquals("In 300 metres, keep left onto the service road", i.spoken)
        assertEquals("Keep left onto the service road", b.spoken(keepLeft(RoadKind.SERVICE_ROAD), 10.0))

        val bearRight = Maneuver(ManeuverKind.TURN, TurnDirection.SLIGHT_RIGHT, roadKind = RoadKind.FLYOVER)
        assertEquals("In 200 metres, bear right up the flyover", b.spoken(bearRight, 200.0))
        assertEquals("up the flyover", b.detail(bearRight))
        assertEquals("Keep left into the underpass", b.spoken(keepLeft(RoadKind.UNDERPASS)))
        assertEquals(
            "Keep right to stay on the expressway",
            b.spoken(Maneuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_RIGHT, roadKind = RoadKind.EXPRESSWAY)),
        )
        assertEquals("Turn left onto the slip road", b.spoken(Maneuver(ManeuverKind.TURN, TurnDirection.LEFT, roadKind = RoadKind.SLIP_ROAD)))
    }

    @Test
    fun aSignpostIsKept() {
        val m = keepLeft(RoadKind.SLIP_ROAD, towards = "Sector 18")
        assertEquals("onto the slip road towards Sector 18", b.detail(m))
        assertEquals("Keep left onto the slip road towards Sector 18", b.spoken(m))
        // No kind: today's sign alone.
        assertEquals("Keep left towards Sector 18", b.spoken(keepLeft(null, towards = "Sector 18")))
    }

    @Test
    fun aNamedRoadKeepsItsName() {
        val named = keepLeft(RoadKind.SERVICE_ROAD, name = "Noida-Greater Noida Expressway")
        assertEquals("onto Noida-Greater Noida Expressway", b.detail(named))
        assertEquals("Keep left onto Noida-Greater Noida Expressway", b.spoken(named))
        val ref = Maneuver(ManeuverKind.TURN, TurnDirection.SLIGHT_RIGHT, roadRef = "NH 9", roadKind = RoadKind.FLYOVER)
        assertEquals("Bear right onto NH 9", b.spoken(ref))
        // No kind and no name: as before, the bare verb.
        assertNull(b.detail(keepLeft(null)))
        assertEquals("Keep left", b.spoken(keepLeft(null)))
    }

    @Test
    fun notWhereThereIsNothingToTellApart() {
        for (kind in listOf(ManeuverKind.ARRIVE, ManeuverKind.UTURN, ManeuverKind.ROUNDABOUT, ManeuverKind.MERGE, ManeuverKind.CONTINUE)) {
            val m = Maneuver(kind, TurnDirection.LEFT, roadKind = RoadKind.SERVICE_ROAD)
            assertNull(b.detail(m), kind.name)
        }
        // "Then …" is the verb alone.
        val spoken = b.spoken(keepLeft(null), 300.0, then = keepLeft(RoadKind.FLYOVER))
        assertEquals("In 300 metres, keep left. Then keep left", spoken)
    }
}
