package com.smnexstudio.panelglass.core.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Which scripts a user's font draws (issue #39): only the letters the file itself has count, never the phone's fonts
 * the platform falls back to. Before, every font was said to draw every script, and a Latin font chosen for Arabic was
 * lettered in the system sans. The files are the bundled Comic Neue (Latin) and Lalezar (Arabic and Latin), both OFL
 * (NOTICE); they are read in place, never deleted (Windows keeps a loaded font file locked).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontProbeTest {
    /** A bundled font of this module (the tests run from the module's directory). */
    private fun asset(path: String) = File("src/main/assets/fonts/$path").absoluteFile.also { assertTrue("missing $it", it.isFile) }

    @Test fun aLatinFontDrawsLatinOnly() {
        val scripts = FontProbe.probe(asset("comic_neue/ComicNeue-Regular.ttf"))!!
        assertTrue("latin in $scripts", "latin" in scripts)
        for (other in listOf("arabic", "ja", "ko", "zh-hans", "thai", "devanagari", "cyrillic")) {
            assertFalse("$other is not in Comic Neue: $scripts", other in scripts)
        }
    }

    @Test fun anArabicFontDrawsArabic() {
        val scripts = FontProbe.probe(asset("lalezar/Lalezar-Regular.ttf"))!!
        assertTrue("arabic in $scripts", "arabic" in scripts)
        assertFalse("no Japanese in Lalezar: $scripts", "ja" in scripts)
    }

    @Test fun aFileThatIsNoFontIsRefused() {
        assertNull(FontProbe.probe(asset("comic_neue/OFL.txt")))
    }
}
