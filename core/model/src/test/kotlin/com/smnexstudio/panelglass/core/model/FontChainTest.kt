package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** Issue #39: a bubble's font is its own, else its page's, else its manga's, else the language's default (null). */
class FontChainTest {
    private fun bubble(id: Long, font: String? = null, kind: RegionKind = RegionKind.ENCLOSED) = Bubble(
        id = id, pageId = 1, order = id.toInt(), kind = kind, polygon = emptyList(), style = BubbleStyle(fontId = font),
    )

    @Test fun eachLevelOverridesTheOneAfterIt() {
        assertEquals("bubble", FontChain.resolve("bubble", "page", "manga"))
        assertEquals("page", FontChain.resolve(null, "page", "manga"))
        assertEquals("manga", FontChain.resolve(null, null, "manga"))
        assertNull(FontChain.resolve(null, null, null), "nothing set: the language's default")
    }

    @Test fun bubblesWithNoFontFollowThePageThenTheManga() {
        val list = listOf(bubble(1), bubble(2, font = "own"))
        assertEquals(listOf("page", "own"), FontChain.inherit(list, "page", "manga").map { it.style.fontId })
        assertEquals(listOf("manga", "own"), FontChain.inherit(list, null, "manga").map { it.style.fontId })
    }

    @Test fun nothingSetLeavesTheListAsItIs() {
        val list = listOf(bubble(1))
        assertSame(list, FontChain.inherit(list, null, null))
    }

    /** Sound effects are drawn in their own effect's font, never the dialogue font of the page. */
    @Test fun soundEffectsKeepTheirOwn() {
        val sfx = bubble(1, kind = RegionKind.SFX)
        assertNull(FontChain.inherit(listOf(sfx), "page", "manga").single().style.fontId)
    }
}
