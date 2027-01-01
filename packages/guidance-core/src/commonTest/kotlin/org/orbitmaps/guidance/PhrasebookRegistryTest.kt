package org.orbitmaps.guidance

import org.orbitmaps.guidance.phrasing.ArabicPhrasebook
import org.orbitmaps.guidance.phrasing.ChinesePhrasebook
import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.InstructionBuilder
import org.orbitmaps.guidance.phrasing.Maneuver
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.phrasing.Phrasebook
import org.orbitmaps.guidance.phrasing.PhraseKey
import org.orbitmaps.guidance.phrasing.Phrasebooks
import org.orbitmaps.guidance.phrasing.PortuguesePhrasebook
import org.orbitmaps.guidance.phrasing.SpanishPhrasebook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The phrasebook registry and every shipped language. Building logic is covered
 * by PhrasingTest (English); this focuses on multi-language coverage: every
 * phrasebook has a full, placeholder-free template set and the registry resolves
 * tags to the right book with an English fallback.
 */
class PhrasebookRegistryTest {
    @Test
    fun registryResolvesLanguagesAndRegionVariants() {
        assertSame(SpanishPhrasebook, Phrasebooks.of("es"))
        assertSame(PortuguesePhrasebook, Phrasebooks.of("pt-BR"))
        assertSame(PortuguesePhrasebook, Phrasebooks.of("pt_PT"))
        assertSame(ChinesePhrasebook, Phrasebooks.of("zh-Hans"))
        assertSame(ArabicPhrasebook, Phrasebooks.of("AR"))
    }

    @Test
    fun registryFallsBackToEnglish() {
        assertSame(EnglishPhrasebook, Phrasebooks.of(null))
        assertSame(EnglishPhrasebook, Phrasebooks.of(""))
        assertSame(EnglishPhrasebook, Phrasebooks.of("   "))
        assertSame(EnglishPhrasebook, Phrasebooks.of("xx"))
        assertSame(EnglishPhrasebook, Phrasebooks.of("en-GB"))
        assertEquals(EnglishPhrasebook, Phrasebooks.default)
    }

    @Test
    fun supportSetMatchesTheTenAddedLanguagesPlusEnglish() {
        assertEquals(
            setOf("en", "hi", "es", "fr", "de", "pt", "ar", "zh", "ja", "ru", "id"),
            Phrasebooks.languages,
        )
        assertTrue(Phrasebooks.isSupported("hi"))
        assertTrue(Phrasebooks.isSupported("ja-JP"))
        assertFalse(Phrasebooks.isSupported("ko"))
        assertFalse(Phrasebooks.isSupported(null))
    }

    @Test
    fun everyPhrasebookHasEveryTemplateNonEmpty() {
        for (pb in Phrasebooks.all) {
            for (key in PhraseKey.entries) {
                val t = pb.template(key)
                assertTrue(t.isNotBlank(), "${pb.language} template $key is blank")
            }
        }
    }

    @Test
    fun sideWordsDifferPerLanguage() {
        for (pb in Phrasebooks.all) {
            val left = pb.side(TurnDirection.LEFT)
            val right = pb.side(TurnDirection.RIGHT)
            assertTrue(left.isNotBlank() && right.isNotBlank(), "${pb.language} side word blank")
            assertTrue(left != right, "${pb.language} left and right are the same word")
        }
    }

    @Test
    fun ordinalsAndCountsAreNonEmpty() {
        for (pb in Phrasebooks.all) {
            for (n in 1..11) {
                assertTrue(pb.ordinal(n).isNotBlank(), "${pb.language} ordinal $n blank")
                assertTrue(pb.count(n).isNotBlank(), "${pb.language} count $n blank")
            }
        }
    }

    /**
     * The acid test for all ten languages at once: real maneuvers must build a
     * banner and a spoken prompt with no leftover "{placeholder}" and nothing
     * empty. Catches a template that forgot a slot or used the wrong name.
     */
    @Test
    fun everyLanguageBuildsRealManeuversWithoutLeftoverPlaceholders() {
        val samples = listOf(
            Maneuver(ManeuverKind.TURN, TurnDirection.RIGHT, roadName = "Main Street"),
            Maneuver(ManeuverKind.TURN, TurnDirection.LEFT, towards = "City Centre"),
            Maneuver(ManeuverKind.ROUNDABOUT, roundaboutExit = 2, roadName = "Ring Road"),
            Maneuver(ManeuverKind.OFF_RAMP, TurnDirection.RIGHT, exitNumber = "12", towards = "Airport"),
            Maneuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_LEFT, roadName = "A10"),
            Maneuver(ManeuverKind.MERGE, TurnDirection.RIGHT),
            Maneuver(ManeuverKind.UTURN),
            Maneuver(ManeuverKind.ARRIVE, arrivalSide = 1),
            Maneuver(ManeuverKind.DEPART, roadName = "Market Road"),
        )
        for (pb in Phrasebooks.all) {
            val builder = InstructionBuilder(UnitSystem.METRIC, pb)
            for (m in samples) {
                val atManeuver = builder.build(m)
                assertClean(pb, "banner", atManeuver.banner)
                assertClean(pb, "spoken@0m", atManeuver.spoken)
                val approaching = builder.build(m, distanceMeters = 350.0)
                assertClean(pb, "spoken@350m", approaching.spoken)
            }
        }
    }

    private fun assertClean(pb: Phrasebook, what: String, text: String) {
        assertTrue(text.isNotBlank(), "${pb.language} $what is blank")
        assertFalse(text.contains('{') || text.contains('}'), "${pb.language} $what has a leftover placeholder: \"$text\"")
    }
}
