package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NonBubbleFilterTest {
    private fun skips(text: String, mode: NonBubbleText = NonBubbleText.SKIP_EFFECTS) = NonBubbleFilter.skip(text, false, mode)

    @Test fun effectsOutsideBubblesAreSkipped() {
        listOf("pow", "GRAB!", "twhip", "WHOOOOSH", "zoom", "Rumble...", "ba-dum", "THUD THUD THUD", "쾅", "두근두근", "ドドド")
            .forEach { assertTrue(skips(it), it) }
    }

    @Test fun nothingInABubbleIsEverSkipped() {
        for (mode in NonBubbleText.entries) listOf("Run!", "pow", "네").forEach { assertFalse(NonBubbleFilter.skip(it, true, mode), it) }
    }

    @Test fun sentencesOutsideBubblesStay() {
        listOf("Three days later.", "Meanwhile, at school", "I can't do this", "그날 밤 우리는 만났다")
            .forEach { assertFalse(skips(it), it); assertFalse(skips(it, NonBubbleText.NARRATION_ONLY), it) }
    }

    @Test fun narrationOnlySkipsAllShortText() {
        assertFalse(skips("Later."))
        assertTrue(skips("Later.", NonBubbleText.NARRATION_ONLY))
    }

    @Test fun translateEverythingSkipsNothing() {
        assertFalse(skips("pow", NonBubbleText.ALL))
    }
}
