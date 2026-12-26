package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AutoFontTest {
    private val latin = setOf("latin")
    private val pool = listOf(
        FontEntry("cat:comic_neue", "Comic Neue", FontRole.DIALOGUE, listOf("comic", "handwritten", "rounded"), latin),
        FontEntry("cat:shantell_sans", "Shantell", FontRole.DIALOGUE, listOf("comic", "handwritten", "marker"), latin),
        FontEntry("cat:zen_antique", "Zen Antique", FontRole.DIALOGUE, listOf("manga", "antique", "print"), latin),
        FontEntry("cat:itim", "Itim", FontRole.DIALOGUE, listOf("handwritten", "comic"), latin),
        FontEntry("cat:bangers", "Bangers", FontRole.SFX, listOf("comic", "bold", "impact"), latin),
        FontEntry("cat:plus_jakarta_sans", "Jakarta", FontRole.CAPTION, listOf("clean", "sans"), latin),
    )
    private val poly = listOf(Pt(0f, 0f), Pt(10f, 0f), Pt(10f, 10f), Pt(0f, 10f))
    private fun bubble(text: String, kind: RegionKind = RegionKind.ENCLOSED) = Bubble(
        id = 1, pageId = 1, order = 0, kind = kind, polygon = poly, sourceText = text,
        region = TextRegion(bbox = IntRect(0, 0, 10, 10), kind = kind, text = text),
    )
    private fun pick(b: Bubble) = AutoFont.pick(b, Lang.PT, pool, "cat:comic_neue")

    @Test fun japanesePrintGetsAMangaFace() = assertEquals("cat:zen_antique", pick(bubble("これはテストです")))

    @Test fun aShoutGetsMarkerLettering() = assertEquals("cat:shantell_sans", pick(bubble("WATCH OUT!!")))

    @Test fun aSoundEffectIsLeftToItsOwnRenderer() = assertNull(pick(bubble("DON!", RegionKind.SFX)))

    @Test fun aCaptionOnlyConsidersCaptionFonts() =
        assertNull(AutoFont.pick(bubble("Later that day", RegionKind.CAPTION), Lang.PT, pool, "cat:plus_jakarta_sans"))

    @Test fun noClearSignalKeepsTheLanguageDefault() = assertNull(pick(bubble("ok")))

    @Test fun aFontThatDoesNotDrawTheScriptIsNeverPicked() {
        val ko = listOf(FontEntry("cat:gaegu", "Gaegu", FontRole.DIALOGUE, listOf("manga", "print"), setOf("ko")))
        assertNull(AutoFont.pick(bubble("これはテストです"), Lang.PT, ko, "cat:comic_neue"))
    }
}
