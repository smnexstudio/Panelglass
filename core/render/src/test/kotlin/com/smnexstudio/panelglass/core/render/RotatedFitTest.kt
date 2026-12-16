package com.smnexstudio.panelglass.core.render

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The text rectangle for turned Studio lettering (issue #35). */
class RotatedFitTest {
    /** Whether an [a] × [b] rectangle turned by [deg] about the box's centre lies inside [w] × [h]. */
    private fun fits(a: Float, b: Float, deg: Float, w: Float, h: Float): Boolean {
        val r = Math.toRadians(deg.toDouble())
        val c = abs(cos(r)).toFloat(); val s = abs(sin(r)).toFloat()
        return a * c + b * s <= w + 0.01f && a * s + b * c <= h + 0.01f
    }

    @Test fun straightTextUsesTheWholeBox() {
        assertEquals(200f to 120f, RotatedFit.inner(200f, 120f, 0f))
        assertEquals(200f to 120f, RotatedFit.inner(200f, 120f, 0.3f))
        assertEquals(200f to 120f, RotatedFit.inner(200f, 120f, 360f))
    }

    @Test fun turnedTextAlwaysFitsInsideTheBox() {
        for (deg in listOf(-180f, -135f, -90f, -45f, -12f, 5f, 30f, 60f, 90f, 120f, 179f)) for ((w, h) in listOf(200f to 120f, 80f to 300f, 150f to 150f)) {
            val (a, b) = RotatedFit.inner(w, h, deg)
            assertTrue(a > 0f && b > 0f, "$deg° in $w×$h")
            assertTrue(fits(a, b, deg, w, h), "$deg° in $w×$h: $a×$b")
        }
    }

    @Test fun aQuarterTurnLaysTheTextAlongTheBoxsLongSide() {
        // A tall box turned 90°: the text runs along the box's height, as wide as the box is tall.
        val (a, b) = RotatedFit.inner(80f, 300f, 90f)
        assertEquals(300f, a, 0.5f)
        assertEquals(80f, b, 0.5f)
        // Upside down is the box itself.
        val (c, d) = RotatedFit.inner(200f, 120f, 180f)
        assertEquals(200f, c, 0.5f); assertEquals(120f, d, 0.5f)
    }

    @Test fun aDraggedAngleLandsOnWholeDegreesAndSnapsToEighths() {
        assertEquals(0f, RotatedFit.snap(2.4f))
        assertEquals(0f, RotatedFit.snap(-1.7f))
        assertEquals(-12f, RotatedFit.snap(-12.3f))
        assertEquals(90f, RotatedFit.snap(88f))
        assertEquals(-45f, RotatedFit.snap(-47.5f))
        assertEquals(-180f, RotatedFit.snap(178.5f))
        assertEquals(-180f, RotatedFit.snap(-179f))
        assertEquals(-90f, RotatedFit.snap(270f))
    }

    @Test fun anglesAreNormalized() {
        assertEquals(0f, RotatedFit.normalize(360f), 0.001f)
        assertEquals(-90f, RotatedFit.normalize(270f), 0.001f)
        assertEquals(170f, RotatedFit.normalize(-190f), 0.001f)
        assertEquals(-180f, RotatedFit.normalize(180f), 0.001f)
    }
}
