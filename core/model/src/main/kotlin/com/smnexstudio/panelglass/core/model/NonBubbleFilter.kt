package com.smnexstudio.panelglass.core.model

/** What is translated outside speech bubbles (Settings). Text in a detected bubble is always translated. */
enum class NonBubbleText { ALL, SKIP_EFFECTS, NARRATION_ONLY }

/** Decides which text outside the speech bubbles is left as drawn. Heuristic: a word list and the text's length. */
object NonBubbleFilter {

    /** English effect words, with letter runs collapsed ("WHOOOSH" and "whoosh" are both "whosh"). */
    private val EFFECTS = listOf(
        "bam", "bang", "bash", "beep", "biff", "blam", "bonk", "boom", "bump", "buzz", "bzz", "chomp", "clang", "clank",
        "clap", "clatter", "click", "clink", "clunk", "crack", "crackle", "crash", "creak", "crunch", "dash", "ding",
        "drip", "drop", "dun", "fwip", "fwoosh", "gasp", "glare", "grab", "grin", "grip", "growl", "grr", "gulp",
        "gush", "hmph", "honk", "huff", "jolt", "kaboom", "kick", "knock", "lick", "munch", "nod", "pant", "pat",
        "ping", "plop", "poke", "pop", "pow", "pull", "punch", "push", "ring", "rip", "roar", "rub", "rumble", "rustle",
        "screech", "shake", "shh", "shiver", "shove", "sigh", "slam", "slap", "slash", "slide", "slurp", "smack",
        "smash", "snap", "sniff", "splash", "splat", "squeak", "squeeze", "squish", "stab", "stare", "step", "swish",
        "swoosh", "tap", "thud", "thump", "thwack", "thwip", "tick", "tock", "tremble", "tug", "twhip", "twitch",
        "vroom", "wham", "whack", "whip", "whir", "whoosh", "woosh", "wobble", "yank", "zap", "zip", "zoom",
    ).map(::collapse).toSet()

    private val WORDS = Regex("[\\p{L}\\p{M}\\p{N}']+")
    private val SENTENCE = charArrayOf('.', ',', '?', '…', ':', ';', '。', '、', '？')

    private fun collapse(word: String): String = buildString {
        word.lowercase().forEach { if (isEmpty() || last() != it) append(it) }
    }

    /** Whether [text], outside every bubble unless [inBubble], is left as drawn under [mode]. */
    fun skip(text: String, inBubble: Boolean, mode: NonBubbleText): Boolean {
        if (mode == NonBubbleText.ALL || inBubble) return false
        val words = WORDS.findAll(text).map { it.value }.toList()
        val letters = words.sumOf { w -> w.count(Char::isLetter) }
        if (letters == 0) return true
        if (text.any(TextNorm::isCjk)) return letters <= if (mode == NonBubbleText.SKIP_EFFECTS) 4 else 5
        if (words.all { collapse(it) in EFFECTS }) return true
        return when (mode) {
            NonBubbleText.NARRATION_ONLY -> words.size < 3
            // One or two short words with nothing that makes a sentence of them.
            else -> words.size <= 2 && words.all { it.length <= 8 } && text.none { it in SENTENCE }
        }
    }
}
