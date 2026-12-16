package com.smnexstudio.panelglass.core.data.repo

import android.net.Uri
import com.smnexstudio.panelglass.core.model.FontImportResult

/**
 * Adds the user's own font files (the font picker's "Add your own font", in Settings and in the Studio alike, and My
 * fonts). Implemented by the Studio's font store (`feature:studio` `UserFontStore`), bound by Hilt, so a screen outside
 * the Studio adds fonts through the same code without depending on the Studio module. When [import] returns, the fonts
 * it added are already known to the renderer and the picker.
 */
interface FontImporter {
    suspend fun import(uris: List<Uri>): FontImportResult
}
