package com.smnexstudio.panelglass.core.model

/**
 * A glossary term an AI engine proposed from a manga's translated bubbles, before the user accepts it. Nothing is
 * saved from one until the user ticks it and taps Add.
 */
data class TermSuggestion(
    /** The term as written in the original text. */
    val source: String,
    /** Its rendering, as the translations used it. */
    val target: String,
    /** How many of the lines sent hold [source]. */
    val seen: Int,
    /**
     * A pronoun the engine says the text states outright. Only a hint: the review never selects it for the user, as a
     * wrong pronoun would go into every later prompt of the series.
     */
    val pronounHint: Pronoun? = null,
    /** The rendering already saved for [source]; such a suggestion starts unticked and never overwrites it. */
    val existing: String? = null,
)
