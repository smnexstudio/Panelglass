package com.smnexstudio.panelglass.core.model

/** Why a picked font file was not added. */
enum class FontRefusal { TOO_LARGE, NOT_A_FONT, UNUSABLE, ALREADY_ADDED, NO_SPACE }

/** What one pick of font files did: the fonts added or extended, and each refused file with its reason. */
data class FontImportResult(val added: List<UserFont>, val refused: List<Pair<String, FontRefusal>>)
