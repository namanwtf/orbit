package org.orbitmaps.guidance.phrasing

/**
 * The phrasebooks the app ships, and how a spoken language is chosen from a
 * language tag. English is the default and the fallback for any language with
 * no phrasebook, so spoken guidance never goes silent for a missing language.
 *
 * A language is matched on its primary subtag only ("pt-BR" and "pt-PT" both map
 * to [PortuguesePhrasebook], "zh-Hans"/"zh-CN" to [ChinesePhrasebook]); the app
 * does not yet split a language into regional variants.
 */
public object Phrasebooks {
    /** Every phrasebook, English first. */
    public val all: List<Phrasebook> = listOf(
        EnglishPhrasebook,
        HindiPhrasebook,
        SpanishPhrasebook,
        FrenchPhrasebook,
        GermanPhrasebook,
        PortuguesePhrasebook,
        ArabicPhrasebook,
        ChinesePhrasebook,
        JapanesePhrasebook,
        RussianPhrasebook,
        IndonesianPhrasebook,
    )

    /** The default, used when no language is set and as the fallback. */
    public val default: Phrasebook = EnglishPhrasebook

    private val byLanguage: Map<String, Phrasebook> = all.associateBy { it.language }

    /** The language primary subtags with a phrasebook, e.g. "en", "hi", "es". */
    public val languages: Set<String> = byLanguage.keys

    /**
     * The phrasebook for [tag] (a BCP 47 tag such as "es", "pt-BR", "zh-Hans",
     * or a bare language like "fr"), or [default] when [tag] is null, blank or
     * a language with no phrasebook. Case and region are ignored.
     */
    public fun of(tag: String?): Phrasebook {
        val primary = primarySubtag(tag) ?: return default
        return byLanguage[primary] ?: default
    }

    /** True when [tag]'s language has its own phrasebook (not just the English fallback). */
    public fun isSupported(tag: String?): Boolean {
        val primary = primarySubtag(tag) ?: return false
        return byLanguage.containsKey(primary)
    }

    /** The lower-cased primary language subtag of [tag] ("pt-BR" -> "pt"), or null when there is none. */
    private fun primarySubtag(tag: String?): String? =
        tag?.trim()?.takeIf { it.isNotEmpty() }
            ?.substringBefore('-')?.substringBefore('_')
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
}
