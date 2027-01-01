package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Pt
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CoversTextTest {
    private val text = IntRect(100, 100, 300, 140)

    @Test fun aShapeHoldingTheTextCoversIt() {
        val oval = listOf(Pt(80f, 90f), Pt(320f, 90f), Pt(320f, 150f), Pt(80f, 150f))
        assertTrue(coversText(oval, text))
    }

    @Test fun aLensNarrowerThanTheLineDoesNot() {
        // Pointed ends: the corners of the text box fall outside, as in the hexagon traced on plain paper.
        val lens = listOf(Pt(110f, 120f), Pt(150f, 95f), Pt(250f, 95f), Pt(290f, 120f), Pt(250f, 145f), Pt(150f, 145f))
        assertFalse(coversText(lens, text))
    }

    @Test fun aBubbleWithoutADetectedBoxHasNothingToCheck() {
        assertTrue(coversText(listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f)), null))
    }
}
