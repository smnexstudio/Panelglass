package com.smnexstudio.panelglass.feature.studio.fonts

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.FontImportResult
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.UserFont
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.ui.fonts.FontBrowser
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The shared font picker (Settings › Sites › Font and the Studio's Text tool) lists only fonts that draw the target
 * language (issue #39), except the font now chosen, which stays listed and says it has no letters for it. Two invented
 * user fonts stand in: one Latin only, one Latin + Arabic. Compose on Robolectric (JUnit 4 via vintage).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontPickerTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val choices = FontChoices(emptyList(), userFontsKey = null, onFavourite = {}, onAdd = { FontImportResult(emptyList(), emptyList()) })
    private val latin = UserFont("user:aaa", "Latin Only Test", "Latin Only Test", mapOf("regular" to "aaa.ttf"), setOf("latin"))
    private val arabic = UserFont("user:bbb", "Arabic Too Test", "Arabic Too Test", mapOf("regular" to "bbb.ttf"), setOf("latin", "arabic"))

    @After fun clear() = StudioFonts.setUserFonts(emptyList())

    private fun show(fontId: String?, tgt: Lang) {
        StudioFonts.setUserFonts(listOf(latin, arabic))
        compose.setContent { FontBrowser(fontId, tgt, FontRole.DIALOGUE, choices, onFont = {}, onBack = {}) }
    }

    @Test fun aFontWithoutTheTargetsLettersIsNotListed() {
        show(fontId = null, tgt = Lang.AR)
        compose.onNodeWithText("Arabic Too Test").assertExists()
        assertEquals(0, compose.onAllNodesWithText("Latin Only Test").fetchSemanticsNodes().size)
    }

    @Test fun bothAreListedForALatinTarget() {
        show(fontId = null, tgt = Lang.EN)
        compose.onNodeWithText("Arabic Too Test").assertExists()
        compose.onNodeWithText("Latin Only Test").assertExists()
    }

    @Test fun theChosenFontStaysListedAndSaysWhy() {
        show(fontId = latin.id, tgt = Lang.AR)
        compose.onNodeWithText("Latin Only Test").assertExists()
        val script = context.getString(UiR.string.script_arabic)
        compose.onNodeWithText(context.getString(UiR.string.studio_font_no_script, script), substring = true).assertExists()
    }
}
