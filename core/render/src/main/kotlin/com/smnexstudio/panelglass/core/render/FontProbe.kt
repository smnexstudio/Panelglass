package com.smnexstudio.panelglass.core.render

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.text.TextRunShaper
import java.io.File

/**
 * Checks a font file the user added: that the platform loads it and draws with it, and which scripts it covers (issue
 * #39). A script counts only when the file itself draws every letter of its sample line ([StudioFonts.SAMPLES]): each
 * letter is shaped and the font behind every glyph is compared with this file. `Paint.hasGlyph` cannot tell: the
 * platform appends its own fonts to every typeface, custom fallback ones too, so it said yes for every script and a
 * Latin-only font was offered for Arabic, then lettered in the phone's sans (which read as "my font was reset").
 */
object FontProbe {
    /** The scripts [file] draws (catalogue ids), or null when the platform cannot load it or it draws no script. */
    fun probe(file: File): Set<String>? = runCatching {
        val font = Font.Builder(file).build()
        val paint = Paint().apply { typeface = Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).build() }
        val path = file.canonicalPath
        // It must draw something: a font with no glyph for any script is refused.
        StudioFonts.SAMPLES.filter { (_, line) -> line.letters().all { draws(it, paint, font, path) } }
            .keys.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** Whether every glyph of [letter] comes from [font] (not the system fallback) and is a real glyph, not .notdef. */
    private fun draws(letter: String, paint: Paint, font: Font, path: String): Boolean {
        val glyphs = TextRunShaper.shapeTextRun(letter, 0, letter.length, 0, letter.length, 0f, 0f, false, paint)
        if (glyphs.glyphCount() == 0) return false
        return (0 until glyphs.glyphCount()).all { i ->
            val g = glyphs.getFont(i)
            glyphs.getGlyphId(i) != 0 && (g == font || g.file?.canonicalPath == path)
        }
    }

    /** The letters of [line], one string per code point (punctuation, marks and spaces are not asked for). */
    private fun String.letters(): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < length) {
            val cp = codePointAt(i)
            if (Character.isLetter(cp)) out += String(Character.toChars(cp))
            i += Character.charCount(cp)
        }
        return out
    }
}
