package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class OutputTagTest {
    private val gemini = Settings(engineId = EngineId.GEMINI).resolve(null)

    @Test fun everythingThatChangesTheOutputChangesTheTag() {
        listOf(
            gemini.copy(models = gemini.models + (EngineId.GEMINI to "another-model")),
            gemini.copy(sfxMode = SfxMode.SKIP),
            gemini.copy(freeTextMode = FreeTextMode.entries.first { it != gemini.freeTextMode }),
            gemini.copy(contextMode = ContextMode.entries.first { it != gemini.contextMode }),
            gemini.copy(patchQuality = 80),
        ).forEach { assertNotEquals(gemini.outputTag(), it.outputTag(), it.toString()) }
    }

    @Test fun anotherEnginesModelAndAnUnusedAddressDoNotCount() {
        assertEquals(gemini.outputTag(), gemini.copy(models = gemini.models + (EngineId.CUSTOM to "x")).outputTag())
        assertEquals(gemini.outputTag(), gemini.copy(customBaseUrl = "https://a.example/v1").outputTag())
    }

    @Test fun theCustomAddressCountsForCustom() {
        val custom = gemini.copy(engineId = EngineId.CUSTOM, customBaseUrl = "https://a.example/v1")
        assertNotEquals(custom.outputTag(), custom.copy(customBaseUrl = "https://b.example/v1").outputTag())
    }
}
