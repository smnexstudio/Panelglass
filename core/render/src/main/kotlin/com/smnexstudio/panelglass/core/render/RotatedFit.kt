package com.smnexstudio.panelglass.core.render

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The largest text rectangle that, turned by an angle about its centre, still lies inside a [w] × [h] box: the
 * Studio's rotated lettering (issue #35) is fitted into it. Two shapes are tried, the box's own and the box turned on
 * its side, and the larger kept: text in a tall box turned 90° reads better as a wide line than as a narrower column.
 */
object RotatedFit {
    /** Within this many degrees of 0 the text is not turned: a slider let go at 0.4° would only blur the lettering. */
    const val STRAIGHT = 0.5f

    /** How near a multiple of 45° an angle dragged or slid must be to land on it. */
    const val SNAP = 3f

    /**
     * An angle from the editor's slider or handle: whole degrees, −180…180, and within [SNAP] of 0, ±45, ±90, ±135 or
     * 180 it lands there (a finger cannot hit 0° exactly).
     */
    fun snap(deg: Float): Float {
        val a = normalize(deg)
        val nearest = Math.round(a / 45f) * 45f
        val out = if (abs(a - nearest) <= SNAP) nearest else Math.round(a).toFloat()
        return if (out >= 180f) -180f else out
    }

    /** Normalizes any angle to −180…180. */
    fun normalize(deg: Float): Float = ((deg % 360f) + 540f) % 360f - 180f

    /** Width and height of the text rectangle for [deg] degrees; the box itself when the text is not turned. */
    fun inner(w: Float, h: Float, deg: Float): Pair<Float, Float> {
        if (w <= 0f || h <= 0f) return 0f to 0f
        val a = normalize(deg)
        if (abs(a) < STRAIGHT) return w to h
        val rad = Math.toRadians(a.toDouble())
        val c = abs(cos(rad)).toFloat()
        val s = abs(sin(rad)).toFloat()
        // A rectangle of a × b turned by the angle covers (a·c + b·s) × (a·s + b·c); keep the aspect, scale by k.
        fun scaleFor(a0: Float, b0: Float) = minOf(w / (a0 * c + b0 * s), h / (a0 * s + b0 * c))
        val own = scaleFor(w, h)
        val sideways = scaleFor(h, w)
        return if (sideways * sideways > own * own * 1.05f) (h * sideways) to (w * sideways) else (w * own) to (h * own)
    }
}
