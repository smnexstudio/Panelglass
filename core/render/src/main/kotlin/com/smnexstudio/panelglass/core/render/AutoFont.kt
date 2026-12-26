package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.ocr.raster.Raster

/**
 * The Studio's automatic lettering font: what "Auto" means for a bubble that has no font of its own, on its page or in
 * its manga. Instead of one comic font for the whole language, each bubble gets the font of the stock whose tags best
 * match how the source was lettered, judged from what the detector recorded (kind, colours, source text), not from
 * pixels: Japanese, Korean or Chinese print asks for the manga/print faces, an all-caps Western balloon for comic
 * lettering, a shout for marker lettering, free text for handwriting. The stock is the bundled catalogue plus the
 * user's own fonts ([StudioFonts.entries]); only fonts that draw the target language's script and have the bubble's
 * role are candidates. The language default wins every tie, so a bubble with no clear signal is lettered as before.
 */
object AutoFont {
    /** The tags a bubble's source style asks for, strongest first (each weighs [PRIMARY] then less). */
    internal fun wantedTags(b: Bubble): List<String> {
        val r = b.region
        val text = b.sourceText.ifBlank { r?.text.orEmpty() }
        val out = ArrayList<String>()
        if (b.kind == RegionKind.CAPTION) return listOf("clean", "sans")
        val letters = text.filter { it.isLetter() }
        val han = letters.count { isEastAsian(it) }
        val latin = letters.count { it.code < 0x250 }
        val caps = letters.count { it.isUpperCase() }
        when {
            han > 0 && han >= latin -> { out += "manga"; out += "print" }
            latin >= 3 && caps >= latin * 0.7 -> { out += "comic" }
            latin >= 3 -> { out += "rounded" }
        }
        val shout = text.count { it == '!' || it == '！' } >= 2
        if (shout) { out.add(0, "marker"); out += "bold" }
        if (b.kind == RegionKind.FREE || b.kind == RegionKind.IN_SCENE) out += "handwritten"
        if (r != null && Raster.lum(r.fgColor) > Raster.lum(r.bgColor) + LIGHT_ON_DARK) out += "marker"
        return out
    }

    /**
     * The font id for [b] lettered in [tgt], or null to leave the language default. [pool] is the stock; [defaultId] is
     * the default font for the bubble's role (what null would draw).
     */
    fun pick(
        b: Bubble,
        tgt: Lang,
        pool: List<FontEntry> = StudioFonts.entries,
        defaultId: String = StudioFonts.defaultFor(tgt, roleOf(b)),
    ): String? {
        if (b.kind == RegionKind.SFX) return null
        val wanted = wantedTags(b)
        if (wanted.isEmpty()) return null
        val role = roleOf(b)
        val candidates = pool.filter { it.role == role && !it.isSystem && StudioFonts.fits(it, tgt) }
        fun score(f: FontEntry): Int = wanted.withIndex().sumOf { (i, tag) -> if (tag in f.tags) (PRIMARY - i).coerceAtLeast(1) else 0 }
        val best = candidates.maxWithOrNull(compareBy<FontEntry> { score(it) }.thenBy { it.isUser }) ?: return null
        val floor = candidates.firstOrNull { it.id == defaultId }?.let { score(it) } ?: 0
        // The language default keeps the bubble unless another font matches the source style better.
        return if (score(best) > floor) best.id else null
    }

    private fun roleOf(b: Bubble) = if (b.kind == RegionKind.CAPTION) FontRole.CAPTION else FontRole.DIALOGUE

    private fun isEastAsian(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
        else -> false
    }

    private const val PRIMARY = 4
    private const val LIGHT_ON_DARK = 60
}
