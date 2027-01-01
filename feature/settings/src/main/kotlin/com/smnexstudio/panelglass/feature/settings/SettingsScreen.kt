package com.smnexstudio.panelglass.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.saveable.rememberSaveable
import com.smnexstudio.panelglass.core.ui.WidthClass
import com.smnexstudio.panelglass.core.ui.widthClass
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import com.smnexstudio.panelglass.core.ui.fonts.FontBrowserSheet
import com.smnexstudio.panelglass.core.ui.fonts.FontField
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import com.smnexstudio.panelglass.core.ui.AppLocale
import com.smnexstudio.panelglass.core.ui.languageName
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.smnexstudio.panelglass.core.engine.local.DeviceMemory
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.core.ui.message
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.repo.MangaStorage
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.engine.mt.PackState
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.ModelState
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.TranslationNotes
import com.smnexstudio.panelglass.core.model.SfxMode
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.ui.ActionRow
import com.smnexstudio.panelglass.core.ui.ApiKeyDialog
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.CheckDisc
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.EnginePickerSheet
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.KeyedEngineState
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.SparkleIcon
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.ValueRow

import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.themeBackground
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.offset

/** Every sheet and dialog Settings opens, shared by the hub and its pages so each one is drawn once. */
internal class SettingsSheets {
    var keyFor by mutableStateOf<EngineId?>(null)
    var src by mutableStateOf(false)
    var tgt by mutableStateOf(false)
    var appLang by mutableStateOf(false)
    var packs by mutableStateOf(false)
    var font by mutableStateOf(false)
    var studioFont by mutableStateOf(false)
    var pageTarget by mutableStateOf(false)
    var deleting by mutableStateOf<MangaStorage?>(null)
}

/**
 * Settings: a hub (search, then one row per page) and the page it opens. On a phone the page replaces the hub and
 * Back returns to it; on a wide window the page sits beside the hub.
 *
 * @param openKeyFor an `EngineId` name whose key dialog opens on arrival (the reader hands off here); the Engine page
 *   opens with it.
 * @param onManageFonts the Studio's My fonts screen (Settings › Studio's fonts row); the font picker adds fonts in place.
 */
@Composable
fun SettingsScreen(openKeyFor: String? = null, onManageFonts: () -> Unit = {}, vm: SettingsViewModel = hiltViewModel()) {
    val needsKey by vm.needsKey.collectAsStateWithLifecycle()
    val sheets = remember { SettingsSheets() }
    var page by rememberSaveable { mutableStateOf(if (openKeyFor != null) SettingsPage.ENGINE else SettingsPage.HUB) }
    val wide = widthClass() == WidthClass.EXPANDED

    // Picking a keyed engine without a key routes here: open the dialog, and the selection completes on save.
    LaunchedEffect(needsKey) { needsKey?.let { sheets.keyFor = it } }
    LaunchedEffect(openKeyFor) {
        openKeyFor?.let { name -> runCatching { EngineId.valueOf(name) }.getOrNull()?.let { page = SettingsPage.ENGINE; vm.selectEngine(it) } }
    }
    LaunchedEffect(Unit) { vm.loadStorage() }
    BackHandler(enabled = page != SettingsPage.HUB && (!wide || page.parent != SettingsPage.HUB)) { page = page.parent }
    // A search in progress: Back clears it first, and stays in Settings (registered last, so it is asked first).
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    BackHandler(enabled = query.isNotEmpty() && (wide || page == SettingsPage.HUB)) { query = ""; focus.clearFocus() }

    Box(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        if (wide) {
            val shown = if (page == SettingsPage.HUB) SettingsPage.ENGINE else page
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(380.dp).fillMaxHeight()) { SettingsHub(vm, selected = shown.top, query = query, onQuery = { query = it }, onOpen = { page = it }) }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // Beside the hub only a page opened from another page (About's documents) has a Back arrow.
                    val back = if (shown.parent != SettingsPage.HUB) ({ page = shown.parent }) else null
                    SettingsPageContent(shown, vm, sheets, onBack = back, onOpen = { page = it }, onManageFonts = onManageFonts)
                }
            }
        } else if (page == SettingsPage.HUB) {
            SettingsHub(vm, selected = null, query = query, onQuery = { query = it }, onOpen = { page = it })
        } else {
            SettingsPageContent(page, vm, sheets, onBack = { page = page.parent }, onOpen = { page = it }, onManageFonts = onManageFonts)
        }
    }
    SettingsSheetsHost(vm, sheets)
}

/** The sheets and dialogs [SettingsSheets] asks for. */
@Composable
private fun SettingsSheetsHost(vm: SettingsViewModel, sheets: SettingsSheets) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val keys by vm.keys.collectAsStateWithLifecycle()
    val packs by vm.packState.collectAsStateWithLifecycle()
    val pageTarget by vm.pageTarget.collectAsStateWithLifecycle()
    val favourites by vm.fontFavourites.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appLang = remember { AppLocale.current(context) }

    if (sheets.studioFont) FontBrowserSheet(
        s.studioDefaultFontId, s.defaultTargetLang, FontRole.DIALOGUE,
        FontChoices(favourites = favourites, userFontsKey = null, onFavourite = vm::toggleFontFavourite, onAdd = vm::importFonts),
        onFont = vm::setStudioDefaultFont, onDismiss = { sheets.studioFont = false },
    )
    if (sheets.font) FontBrowserSheet(
        s.readerFontId, s.defaultTargetLang, FontRole.DIALOGUE,
        FontChoices(favourites = favourites, userFontsKey = null, onFavourite = vm::toggleFontFavourite, onAdd = vm::importFonts),
        onFont = vm::setReaderFont, onDismiss = { sheets.font = false },
    )
    sheets.deleting?.let { m ->
        DeleteMangaDialog(m, onDismiss = { sheets.deleting = null }) { vm.deleteStudioManga(m.manga); sheets.deleting = null }
    }
    if (sheets.packs) PacksSheet(packs, onDownload = { vm.downloadPack(it) }, onDelete = { vm.deletePack(it) }, onDismiss = { sheets.packs = false })
    if (sheets.src) ChoiceSheet(stringResource(UiR.string.lang_source), Lang.sourceChoices, s.defaultSourceLang, { it.uiName() }, onPick = { vm.setSrc(it) }, onDismiss = { sheets.src = false })
    if (sheets.tgt) ChoiceSheet(stringResource(UiR.string.lang_target), Lang.targetChoices, s.defaultTargetLang, { it.uiName() }, onPick = { vm.setTgt(it) }, onDismiss = { sheets.tgt = false })
    if (sheets.pageTarget) ChoiceSheet(
        stringResource(UiR.string.set_page_translate_into), LanguagePackStore.ALL_TAGS, pageTarget, { packName(it) },
        onPick = { vm.setPageTarget(it) }, onDismiss = { sheets.pageTarget = false },
    )
    // Each language in its own name (as the system's picker does), the UI language's name for it underneath.
    if (sheets.appLang) ChoiceSheet(
        stringResource(UiR.string.app_language), AppLocale.tags, appLang, { nativeName(it) },
        onPick = { tag -> setAppLanguage(context, tag, appLang) },
        onDismiss = { sheets.appLang = false },
        subtitle = { tag -> languageName(tag).takeIf { it != nativeName(tag) } },
    )
    sheets.keyFor?.let { engine ->
        // Only Gemini has a model listing; every other engine's sheet gets none, never a list loaded for Gemini.
        val listed by vm.modelChoices.collectAsStateWithLifecycle()
        val choices = if (engine == EngineId.GEMINI) listed else ModelChoices()
        ApiKeyDialog(
            engine = engine,
            hasKey = engine in keys,
            currentModel = s.modelFor(engine),
            onSave = { key, model, baseUrl, timeoutSec -> vm.saveEngineConfig(engine, key, model, baseUrl, timeoutSec) },
            onRemove = if (engine in keys) ({ vm.removeKey(engine) }) else null,
            onDismiss = { sheets.keyFor = null; vm.clearNeedsKey() },
            modelChoices = choices.models,
            modelsLoading = choices.loading,
            modelsError = choices.error,
            onLoadModels = if (engine == EngineId.GEMINI) ({ typed -> vm.loadModels(engine, typed) }) else null,
            currentBaseUrl = s.customBaseUrl,
            currentTimeoutSec = s.customTimeoutSec,
        )
    }
}

/** Switches the app's language; the activity recreates itself in it. */
internal fun setAppLanguage(context: Context, tag: String, current: String) {
    if (tag != current) context.findActivity()?.let { AppLocale.set(it, tag) }
}

internal fun nativeName(tag: String) = languageName(tag, Locale.forLanguageTag(tag))

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun blockListAge(updatedAt: Long): String {
    if (updatedAt <= 0) return stringResource(UiR.string.blocklist_none)
    val h = ((System.currentTimeMillis() - updatedAt) / 3_600_000).toInt()
    return if (h < 1) stringResource(UiR.string.blocklist_now) else pluralStringResource(UiR.plurals.blocklist_hours, h, h)
}

@Composable
internal fun mb(bytes: Long): String = stringResource(UiR.string.size_mb, Math.round(bytes / 1048576.0).toInt())

/** Joins a subtitle with an optional note, " · " between them. */
private fun withNote(text: String, note: String?) = if (note == null) text else "$text · $note"

/**
 * The download layer's status notes and failure reasons ([SystemDownloads], the model stores) are English
 * constants; this shows them in the UI's language. Anything unrecognised (an HTTP code) is shown as it is.
 */
@Composable
internal fun downloadText(text: String): String = when (text) {
    SystemDownloads.CHECKING -> stringResource(UiR.string.download_checking)
    SystemDownloads.CORRUPT -> stringResource(UiR.string.download_corrupt)
    "waiting for network" -> stringResource(UiR.string.download_waiting_network)
    "connection lost, retrying" -> stringResource(UiR.string.download_retrying)
    "waiting for Wi-Fi" -> stringResource(UiR.string.download_waiting_wifi)
    "paused" -> stringResource(UiR.string.download_paused)
    "Not enough storage" -> stringResource(UiR.string.download_no_space)
    "Storage unavailable" -> stringResource(UiR.string.download_no_storage)
    "Server refused the download" -> stringResource(UiR.string.download_refused)
    "Connection failed; tap Retry" -> stringResource(UiR.string.download_connection_failed)
    "Download incomplete; tap Retry" -> stringResource(UiR.string.download_incomplete)
    "Download failed" -> stringResource(UiR.string.download_failed)
    else -> text
}

// ---- model rows ------------------------------------------------------------------------------

/** Download / cancel / delete row for a downloadable model, with a progress bar while fetching. */
@Composable
internal fun ModelRow(
    title: String, name: String, sizeMb: Int, state: ModelState,
    readyNote: String? = null, missingNote: String? = null,
    onDownload: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit,
) {
    val subtitle = when (state) {
        ModelState.Missing -> withNote(stringResource(UiR.string.model_missing, name, stringResource(UiR.string.size_mb, sizeMb)), missingNote)
        is ModelState.Downloading -> stringResource(
            UiR.string.model_downloading, name,
            state.note?.let { downloadText(it) } ?: stringResource(UiR.string.download_downloading), mb(state.bytes), mb(state.total),
        )
        is ModelState.Ready -> withNote(stringResource(UiR.string.model_ready, name, mb(state.sizeBytes)), readyNote)
        is ModelState.Failed -> stringResource(UiR.string.model_failed, name, downloadText(state.reason))
    }
    val (action, color, handler) = when (state) {
        ModelState.Missing -> Triple(stringResource(UiR.string.action_download), Tokens.SkyDeep, onDownload)
        is ModelState.Failed -> Triple(stringResource(UiR.string.action_retry), Tokens.SkyDeep, onDownload)
        is ModelState.Downloading -> Triple(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onCancel)
        is ModelState.Ready -> Triple(stringResource(UiR.string.action_delete), Tokens.Error, onDelete)
    }
    ActionRow(title, subtitle, action, color, onAction = handler, below = if (state is ModelState.Downloading) ({
        val fraction = if (state.total > 0) (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(progress = { fraction }, color = Tokens.Yellow, trackColor = Tokens.Border, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp))
    }) else null)
}

/** Google Translate (ML Kit) language packs: how many are on the phone; [onManage] opens the per-language list. */
@Composable
internal fun PacksRow(p: PackState, onManage: () -> Unit) {
    val all = LanguagePackStore.ALL_TAGS
    val subtitle = p.current?.let { stringResource(UiR.string.packs_downloading_one, packName(it)) }
        ?: stringResource(UiR.string.packs_count, all.count { p.has(it) }, all.size)
    ActionRow(stringResource(UiR.string.packs_title), subtitle, stringResource(UiR.string.packs_manage), Tokens.SkyDeep, onAction = onManage,
        below = if (p.current != null) ({
            LinearProgressIndicator(color = Tokens.Yellow, trackColor = Tokens.Border, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp))
        }) else null)
}

/**
 * One row per language: English is built in; Japanese, Korean and Chinese download by themselves; every other
 * language is downloaded here when the user wants it, and any pack can be deleted to free its ~30 MB.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PacksSheet(p: PackState, onDownload: (String) -> Unit, onDelete: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card) {
        LazyColumn(Modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(stringResource(UiR.string.packs_title), style = MaterialTheme.typography.titleLarge, color = Tokens.Ink, modifier = Modifier.padding(start = 4.dp))
                Text(stringResource(UiR.string.packs_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp))
            }
            items(LanguagePackStore.ALL_TAGS) { tag ->
                val busy = tag == p.current || tag in p.pending
                val status = when {
                    tag == LanguagePackStore.BUILT_IN -> stringResource(UiR.string.pack_built_in)
                    p.has(tag) -> stringResource(UiR.string.pack_ready)
                    busy -> stringResource(UiR.string.pack_downloading)
                    p.failed == tag -> stringResource(UiR.string.pack_failed)
                    tag in LanguagePackStore.AUTOMATIC -> stringResource(UiR.string.pack_auto)
                    else -> stringResource(UiR.string.pack_missing)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(packName(tag), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                        Text(status, style = MaterialTheme.typography.bodySmall, color = if (p.failed == tag && !busy) Tokens.Error else Tokens.InkSoft)
                    }
                    when {
                        tag == LanguagePackStore.BUILT_IN -> Unit
                        busy -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Tokens.Ink)
                        p.has(tag) -> TextAction(stringResource(UiR.string.action_delete), Tokens.Error) { onDelete(tag) }
                        p.failed == tag -> TextAction(stringResource(UiR.string.action_retry), Tokens.SkyDeep) { onDownload(tag) }
                        else -> TextAction(stringResource(UiR.string.action_download), Tokens.SkyDeep) { onDownload(tag) }
                    }
                }
            }
        }
    }
}

// ---- try box ---------------------------------------------------------------------------------

@Composable
internal fun TryBox(
    t: TryState, onInput: (String) -> Unit, onRun: () -> Unit, onAddKey: (EngineId) -> Unit, onUseOnDevice: () -> Unit,
    onDownloadPacks: (List<String>) -> Unit, onCancel: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(14.dp)) {
        OutlinedTextField(
            value = t.input, onValueChange = onInput, minLines = 2, maxLines = 5,
            label = { Text(stringResource(UiR.string.try_source_text)) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink,
                cursorColor = Tokens.Ink, focusedLabelColor = Tokens.InkSoft, unfocusedLabelColor = Tokens.InkFaint,
            ),
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrimaryPill(stringResource(UiR.string.try_translate), onClick = onRun, enabled = !t.running && t.input.isNotBlank())
            if (t.running) {
                Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Tokens.Ink)
                // A try that hangs (a slow model, a stuck connection) can always be stopped, then run again.
                Spacer(Modifier.width(8.dp)); TextAction(stringResource(UiR.string.action_cancel), Tokens.SkyDeep, onCancel)
            }
        }
        t.output?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink, modifier = Modifier.fillMaxWidth().background(Tokens.Bg, RoundedCornerShape(14.dp)).padding(12.dp))
            t.via?.let { via -> Text(stringResource(UiR.string.try_via, via), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 4.dp)) }
        }
        t.failure?.let { f ->
            Spacer(Modifier.height(8.dp))
            val (msg, action) = failureText(f)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = Tokens.Error, modifier = Modifier.weight(1f))
                when (action) {
                    Action.ADD_KEY -> TextAction(stringResource(UiR.string.action_add_key), Tokens.SkyDeep) { onAddKey(f.engine) }
                    Action.USE_ON_DEVICE -> TextAction(stringResource(UiR.string.action_use_on_device), Tokens.SkyDeep, onUseOnDevice)
                    Action.DOWNLOAD_PACK -> (f as? EngineFailure.PackMissing)?.let { m ->
                        TextAction(stringResource(UiR.string.action_download), Tokens.SkyDeep) { onDownloadPacks(m.tags) }
                    }
                    Action.NONE -> Unit
                }
            }
        }
    }
}

private enum class Action { ADD_KEY, USE_ON_DEVICE, DOWNLOAD_PACK, NONE }

/** A Google Translate pack's language, named in the UI's language. */
internal fun packName(tag: String): String =
    Lang.entries.firstOrNull { GoogleTranslateEngine.tag(it) == tag }?.uiName() ?: LanguagePackStore.displayName(tag)

@Composable
private fun failureText(f: EngineFailure): Pair<String, Action> {
    val context = androidx.compose.ui.platform.LocalContext.current
    // One wording for every screen: core:ui's EngineFailure.message (specific about busy / too slow / model not offered).
    val text = f.message(context, { tags -> tags.joinToString(", ") { packName(it) } })
    val action = when (f) {
        is EngineFailure.MissingKey -> Action.ADD_KEY
        is EngineFailure.PackMissing -> Action.DOWNLOAD_PACK
        is EngineFailure.ModelMissing, is EngineFailure.RateLimited -> Action.NONE
        // A model the key cannot use is fixed by picking another one, not by leaving Gemini.
        is EngineFailure.Unavailable -> if (f.isModelNotFound) Action.NONE else Action.USE_ON_DEVICE
        else -> Action.USE_ON_DEVICE
    }
    return text to action
}

@Composable
internal fun ThemeGrid(
    selectedTheme: AppTheme,
    onSelect: (AppTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val rows = AppTheme.entries.chunked(2)
        for (row in rows) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (theme in row) {
                    ThemePreviewCard(
                        theme = theme,
                        selected = theme == selectedTheme,
                        onClick = { onSelect(theme) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewCard(
    theme: AppTheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentTheme = LocalAppTheme.current
    val palette = when (theme) {
        AppTheme.DEFAULT -> listOf(Color(0xFFFCC336), Color(0xFFF7F5EF), Color(0xFF0A1019), Color(0xFF5BA9C7))
        AppTheme.PANEL_POP -> listOf(Color(0xFFFFD23F), Color(0xFFFF3B30), Color(0xFF2F6FED), Color(0xFF111318))
        AppTheme.SOFT_BLOOM -> listOf(Color(0xFFB7A8F0), Color(0xFFA6E3C4), Color(0xFFFFC9B3), Color(0xFF2E2140))
        AppTheme.PAPER_INK -> listOf(Color(0xFF3A4562), Color(0xFFF7F5F0), Color(0xFF211E1A), Color(0xFF6B6459))
    }

    val cardShape = RoundedCornerShape(14.dp)
    val previewShape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .clip(cardShape)
            .background(Tokens.Card)
            .then(
                if (selected) {
                    Modifier.border(2.dp, Tokens.Yellow, cardShape)
                } else {
                    Modifier.border(1.dp, Tokens.Border, cardShape)
                },
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(138.dp)
                .clip(previewShape)
                .border(1.dp, if (theme == AppTheme.PANEL_POP) Color(0xFF111318) else Tokens.Border, previewShape),
        ) {
            MiniThemeScreen(theme = theme)

            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Tokens.Yellow)
                        .then(if (currentTheme == AppTheme.PANEL_POP) Modifier.border(1.5.dp, Color(0xFF111318), CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = stringResource(UiR.string.cd_selected),
                        tint = if (currentTheme == AppTheme.PANEL_POP) Color(0xFF111318) else if (currentTheme == AppTheme.SOFT_BLOOM || currentTheme == AppTheme.PAPER_INK) Color.White else Tokens.Ink,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = theme.uiName(),
                fontFamily = if (theme == AppTheme.PAPER_INK) FontFamily.Serif else Jakarta,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Tokens.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                palette.forEach { c ->
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(c)
                            .border(0.5.dp, Color(0x33000000), CircleShape),
                    )
                }
            }
        }

        Text(
            text = when (theme) {
                AppTheme.DEFAULT -> stringResource(UiR.string.theme_tag_default)
                AppTheme.PANEL_POP -> stringResource(UiR.string.theme_tag_panel_pop)
                AppTheme.SOFT_BLOOM -> stringResource(UiR.string.theme_tag_soft_bloom)
                AppTheme.PAPER_INK -> stringResource(UiR.string.theme_tag_paper_ink)
            },
            fontFamily = Jakarta,
            fontSize = 11.sp,
            fontWeight = FontWeight.W500,
            color = Tokens.InkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun MiniThemeScreen(theme: AppTheme) {
    when (theme) {
        AppTheme.PANEL_POP -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color(0xFFFFF6E9))
                        val dotRadiusPx = 1.dp.toPx()
                        val stepPx = 8.dp.toPx()
                        var y = stepPx / 2
                        var row = 0
                        while (y < size.height) {
                            val xOffset = if (row % 2 == 1) stepPx / 2 else 0f
                            var x = xOffset
                            while (x < size.width) {
                                drawCircle(color = Color(0x22111318), radius = dotRadiusPx, center = Offset(x, y))
                                x += stepPx
                            }
                            y += stepPx * 0.866f
                            row++
                        }
                    }
                    .padding(horizontal = 7.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(13.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFFFFD23F))
                            .border(1.2.dp, Color(0xFF111318), RoundedCornerShape(3.dp)),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Panelglass", fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 8.5.sp, color = Color(0xFF111318))
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(15.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White)
                        .border(1.2.dp, Color(0xFF111318), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.width(26.dp).height(2.5.dp).background(Color(0xFF8C909A), RoundedCornerShape(1.dp)))
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFFFF3B30))
                        .border(1.2.dp, Color(0xFF111318), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(stringResource(UiR.string.library_pinned).uppercase(), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 6.sp, color = Color.White)
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().padding(end = 2.dp, bottom = 2.dp)) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .offset(x = 2.dp, y = 2.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF111318)),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.White)
                            .border(1.2.dp, Color(0xFF111318), RoundedCornerShape(4.dp))
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(15.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFFFF3B30))
                                .border(1.dp, Color(0xFF111318), RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("R", fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 7.5.sp, color = Color.White)
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.width(34.dp).height(2.5.dp).background(Color(0xFF111318), RoundedCornerShape(1.dp)))
                            Spacer(Modifier.height(2.dp))
                            Box(Modifier.width(22.dp).height(2.dp).background(Color(0xFF4A4E58), RoundedCornerShape(1.dp)))
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .background(Color(0xFFFFF6E9))
                        .border(width = 1.2.dp, color = Color(0xFF111318)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 22.dp, height = 10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFFFFD23F))
                            .border(1.dp, Color(0xFF111318), RoundedCornerShape(3.dp)),
                    )
                }
            }
        }
        AppTheme.SOFT_BLOOM -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color(0xFFFBF6FF))
                        val glow = Brush.radialGradient(
                            colors = listOf(Color(0x35E2D4FB), Color(0x20FFD8C9), Color.Transparent),
                            center = Offset(size.width * 0.85f, 0f),
                            radius = size.width,
                        )
                        drawRect(glow)
                    }
                    .padding(horizontal = 7.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(11.dp).clip(CircleShape).background(Color(0xFFB7A8F0)))
                    Spacer(Modifier.width(4.dp))
                    Text("Panelglass", fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 8.5.sp, color = Color(0xFF2E2140))
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(15.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFEFE7FB), RoundedCornerShape(8.dp))
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.width(30.dp).height(2.5.dp).background(Color(0xFFD6CEE8), RoundedCornerShape(1.dp)))
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(4.dp).clip(CircleShape).background(Color(0xFFB7A8F0)))
                    Spacer(Modifier.width(3.dp))
                    Text(stringResource(UiR.string.library_pinned), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 6.5.sp, color = Color(0xFFB7A8F0))
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFEFE7FB), RoundedCornerShape(8.dp))
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(15.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color(0xFFA6E3C4)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("R", fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 7.5.sp, color = Color(0xFF2E2140))
                    }
                    Spacer(Modifier.width(4.dp))
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.width(34.dp).height(2.5.dp).background(Color(0xFF2E2140), RoundedCornerShape(1.dp)))
                        Spacer(Modifier.height(2.dp))
                        Box(Modifier.width(20.dp).height(2.dp).background(Color(0xFF7B6E93), RoundedCornerShape(1.dp)))
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .width(52.dp)
                            .height(15.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White)
                            .border(1.dp, Color(0xFFEFE7FB), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFB7A8F0)))
                    }
                }
            }
        }
        AppTheme.PAPER_INK -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFFF7F5F0))
                    .padding(horizontal = 7.dp, vertical = 6.dp),
            ) {
                Text("Panelglass", fontFamily = FontFamily.Serif, fontWeight = FontWeight.W800, fontSize = 9.5.sp, color = Color(0xFF211E1A))
                Text(stringResource(UiR.string.library_subtitle), fontFamily = Jakarta, fontSize = 5.5.sp, color = Color(0xFFA39C8E))
                Spacer(Modifier.height(4.dp))
                Column(Modifier.fillMaxWidth()) {
                    Box(Modifier.width(32.dp).height(2.5.dp).background(Color(0xFFA39C8E), RoundedCornerShape(1.dp)))
                    Spacer(Modifier.height(3.dp))
                    HorizontalDivider(thickness = 1.dp, color = Color(0xFFE4DFD3))
                }
                Spacer(Modifier.height(4.dp))
                Text(stringResource(UiR.string.library_pinned), fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontSize = 6.5.sp, color = Color(0xFF6B6459))
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.width(36.dp).height(2.5.dp).background(Color(0xFF211E1A), RoundedCornerShape(1.dp)))
                        Spacer(Modifier.height(2.dp))
                        Box(Modifier.width(24.dp).height(2.dp).background(Color(0xFF6B6459), RoundedCornerShape(1.dp)))
                    }
                    Box(Modifier.size(4.dp).clip(CircleShape).background(Color(0xFF3A4562)))
                }
                Spacer(Modifier.height(3.dp))
                HorizontalDivider(thickness = 1.dp, color = Color(0xFFE4DFD3))
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalDivider(thickness = 1.dp, color = Color(0xFFE4DFD3))
                    Spacer(Modifier.height(2.dp))
                    Text(stringResource(UiR.string.nav_sites), fontFamily = FontFamily.Serif, fontSize = 6.sp, fontWeight = FontWeight.W700, color = Color(0xFF211E1A))
                    Spacer(Modifier.height(1.dp))
                    Box(Modifier.width(13.dp).height(1.5.dp).background(Color(0xFF3A4562)))
                }
            }
        }
        AppTheme.DEFAULT -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFFF7F5EF))
                    .padding(horizontal = 7.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFFCC336)))
                    Spacer(Modifier.width(4.dp))
                    Text("Panelglass", fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 8.5.sp, color = Color(0xFF0A1019))
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(15.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFEAE6DA), RoundedCornerShape(8.dp))
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.width(30.dp).height(2.5.dp).background(Color(0xFF9AA2AD), RoundedCornerShape(1.dp)))
                }
                Spacer(Modifier.height(5.dp))
                Text(stringResource(UiR.string.library_pinned).uppercase(), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 6.sp, color = Color(0xFF9AA2AD))
                Spacer(Modifier.height(3.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFEAE6DA), RoundedCornerShape(6.dp))
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(15.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFFFE9B8)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("R", fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 7.5.sp, color = Color(0xFF0A1019))
                    }
                    Spacer(Modifier.width(4.dp))
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.width(34.dp).height(2.5.dp).background(Color(0xFF0A1019), RoundedCornerShape(1.dp)))
                        Spacer(Modifier.height(2.dp))
                        Box(Modifier.width(20.dp).height(2.dp).background(Color(0xFF5B6472), RoundedCornerShape(1.dp)))
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .background(Color.White)
                        .border(width = 1.dp, color = Color(0xFFEAE6DA)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(width = 18.dp, height = 8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFFCC336)))
                }
            }
        }
    }
}

/**
 * The Studio's own storage: every manga with what its pages take (originals, cleaned pages, edits), each with Delete.
 * Only the Studio is listed here; models have their own rows under Models.
 */
@Composable
internal fun StudioStorage(list: List<MangaStorage>?, onDelete: (MangaStorage) -> Unit) {
    val context = LocalContext.current
    SectionLabel(stringResource(UiR.string.settings_studio_storage))
    TokenCard(Modifier.padding(horizontal = 16.dp)) {
        when {
            list == null -> Unit
            list.isEmpty() -> Text(
                stringResource(UiR.string.settings_studio_empty), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                modifier = Modifier.padding(16.dp),
            )
            else -> {
                Text(
                    stringResource(UiR.string.settings_studio_total, android.text.format.Formatter.formatShortFileSize(context, list.sumOf { it.bytes })),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
                list.forEachIndexed { i, m ->
                    if (i > 0) CardDivider()
                    ActionRow(
                        m.manga.title,
                        pluralStringResource(UiR.plurals.studio_chapters, m.chapters, m.chapters) + " · " +
                            android.text.format.Formatter.formatShortFileSize(context, m.bytes),
                        stringResource(UiR.string.action_delete), Tokens.Error, onAction = { onDelete(m) },
                    )
                }
            }
        }
    }
}

/** Says exactly what a delete removes, and what it keeps, before anything is deleted. */
@Composable
internal fun DeleteMangaDialog(m: MangaStorage, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val context = LocalContext.current
    StickerDialog(onDismiss) {
        Text(stringResource(UiR.string.settings_studio_delete_title, m.manga.title), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(
                UiR.string.settings_studio_delete_message,
                pluralStringResource(UiR.plurals.studio_chapters, m.chapters, m.chapters),
                pluralStringResource(UiR.plurals.studio_pages, m.pages, m.pages),
                android.text.format.Formatter.formatShortFileSize(context, m.bytes),
            ),
            style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            Spacer(Modifier.width(8.dp))
            PrimaryPill(stringResource(UiR.string.action_delete).uppercase(), letterSpaced = true, onClick = onConfirm)
        }
    }
}
