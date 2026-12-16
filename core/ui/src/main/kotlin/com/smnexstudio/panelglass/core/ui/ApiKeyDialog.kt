package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.background
import com.smnexstudio.panelglass.core.model.CustomProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.ModelSizeHint
import com.smnexstudio.panelglass.core.model.Settings

/**
 * White card with a 2.5 dp Ink border and 24 dp radius, sitting on an 8 dp-offset Yellow "sticker" shadow.
 * Content is the caller's; [ApiKeyDialog] is the one use today.
 */
@Composable
fun StickerDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Box(Modifier.padding(end = 8.dp, bottom = 8.dp)) {
            val shape = RoundedCornerShape(24.dp)
            Box(Modifier.matchParentSize().offset(x = 8.dp, y = 8.dp).clip(shape).background(Tokens.Yellow))
            Column(
                Modifier.fillMaxWidth().clip(shape).background(Tokens.Card).border(2.5.dp, Tokens.Ink, shape).padding(22.dp),
            ) { content() }
        }
    }
}

/**
 * "<Provider> Key": the key (masked), and for providers that take one, the model id (a deliberate addition to
 * the mock — OpenRouter is unusable without it). Save hands back `null` for the key when the saved one is kept.
 *
 * The "Custom AI" engine also needs its server's address, so its sheet carries a third field and the save callback
 * gains a base-URL argument; every other engine passes `null` for it.
 */
/** A model smaller than this is warned about: it is unlikely to follow the translation format. */
private const val SMALL_MODEL_BILLIONS = 2.0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeyDialog(
    engine: EngineId,
    hasKey: Boolean,
    currentModel: String,
    onSave: (key: String?, model: String?, baseUrl: String?, timeoutSec: Int?) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
    /** (id, display name) pairs for the model dropdown; empty leaves the field as plain text. */
    modelChoices: List<Pair<String, String>> = emptyList(),
    modelsLoading: Boolean = false,
    modelsError: String? = null,
    /** Asks for the provider's model list, with the key typed so far (null = the saved key). Null: no listing. */
    onLoadModels: ((typedKey: String?) -> Unit)? = null,
    /** The server's address, for the "Custom AI" engine; null for every other engine. */
    currentBaseUrl: String = "",
    /** Custom AI's "Wait for a reply", seconds ([Settings.customTimeoutSec]); handed back on save, null for other engines. */
    currentTimeoutSec: Int = Settings.DEFAULT_CUSTOM_TIMEOUT_SEC,
) {
    var key by remember(engine) { mutableStateOf("") }
    var model by remember(engine) { mutableStateOf(currentModel) }
    // Custom AI: the provider is read from the saved address; a sheet with none saved starts on the default preset.
    val startProvider = if (currentBaseUrl.isBlank()) CustomProvider.DEFAULT else CustomProvider.of(currentBaseUrl)
    var provider by remember(engine) { mutableStateOf(startProvider) }
    var baseUrl by remember(engine) { mutableStateOf(if (startProvider.isPreset) startProvider.baseUrl else currentBaseUrl) }
    var menuOpen by remember(engine) { mutableStateOf(false) }
    var timeoutSec by remember(engine) { mutableStateOf(Settings.customTimeoutOf(currentTimeoutSec)) }
    // (saved host, new host) while the sheet asks whether the saved key may go to the new server.
    var hostPrompt by remember(engine) { mutableStateOf<Pair<String, String>?>(null) }
    val keyFocus = remember { FocusRequester() }
    LaunchedEffect(engine) { if (hasKey) onLoadModels?.invoke(null) }
    val wantsBaseUrl = engine == EngineId.CUSTOM
    val canSave = apiKeyCanSave(engine, hasKey, key, model, baseUrl)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border,
        focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink, cursorColor = Tokens.Ink,
        focusedPlaceholderColor = Tokens.InkFaint, unfocusedPlaceholderColor = Tokens.InkFaint,
    )
    StickerDialog(onDismiss) {
        Text(
            stringResource(R.string.key_title, engine.uiName()), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        if (wantsBaseUrl) {
            ProviderRow(provider) { picked ->
                provider = picked
                hostPrompt = null
                // A preset brings its address; Custom brings back the user's own saved one, or an empty field.
                baseUrl = when {
                    picked.isPreset -> picked.baseUrl
                    !CustomProvider.of(currentBaseUrl).isPreset -> currentBaseUrl
                    else -> ""
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        OutlinedTextField(
            value = key, onValueChange = { key = it; hostPrompt = null },
            placeholder = { Text(stringResource(if (hasKey) R.string.key_hint_saved else R.string.key_hint)) },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            shape = RoundedCornerShape(14.dp), colors = fieldColors, modifier = Modifier.fillMaxWidth().focusRequester(keyFocus),
        )
        if (engine.hasModel) {
            Spacer(Modifier.height(10.dp))
            // Editable dropdown: pick from the key's own model list, or type any id. Typing filters the list.
            val shown = remember(modelChoices, model) {
                val q = model.trim().lowercase()
                if (q.isEmpty() || modelChoices.any { it.first == model.trim() }) modelChoices
                else modelChoices.filter { (id, name) -> q in id.lowercase() || q in name.lowercase() }
            }
            ExposedDropdownMenuBox(expanded = menuOpen && shown.isNotEmpty(), onExpandedChange = { menuOpen = it }) {
                OutlinedTextField(
                    // Typing is free text and never opens the list (it would cover SAVE); a tap on the field or its arrow does.
                    value = model, onValueChange = { model = it },
                    placeholder = {
                        Text(if (wantsBaseUrl) provider.modelHint else engine.defaultModel.orEmpty().ifEmpty { "provider/model-name" })
                    },
                    label = { Text(stringResource(R.string.key_model)) },
                    singleLine = true,
                    trailingIcon = if (modelChoices.isNotEmpty()) ({ ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    shape = RoundedCornerShape(14.dp), colors = fieldColors,
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryEditable),
                )
                ExposedDropdownMenu(
                    expanded = menuOpen && shown.isNotEmpty(), onDismissRequest = { menuOpen = false },
                    containerColor = Tokens.Card, modifier = Modifier.heightIn(max = 280.dp),
                ) {
                    for ((id, name) in shown) DropdownMenuItem(
                        text = {
                            Column {
                                Text(id, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink)
                                if (name != id) Text(name, fontFamily = Jakarta, fontSize = 11.5.sp, color = Tokens.InkFaint)
                            }
                        },
                        onClick = { model = id; menuOpen = false },
                    )
                }
            }
            // A very small model cannot follow the translation format. The user is told, but never stopped: some
            // small models manage, and the choice is theirs.
            if (engine == EngineId.CUSTOM) {
                val size = remember(model) { ModelSizeHint.parameterBillions(model) }
                if (size != null && size < SMALL_MODEL_BILLIONS) {
                    // Ink on the yellow tint, as the host warning below: yellow text on the white card was unreadable.
                    Text(
                        stringResource(R.string.key_small_model_warning),
                        fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.Ink,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp))
                            .background(Tokens.YellowTint).border(1.dp, Tokens.YellowDeep, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            if (onLoadModels != null) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            modelsLoading -> stringResource(R.string.key_models_loading)
                            modelsError != null -> modelsError
                            modelChoices.isNotEmpty() -> pluralStringResource(R.plurals.key_models_count, modelChoices.size, modelChoices.size)
                            else -> stringResource(R.string.key_models_hint)
                        },
                        fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp,
                        color = if (modelsError != null) Tokens.Error else Tokens.InkFaint, modifier = Modifier.weight(1f),
                    )
                    TextAction(stringResource(R.string.key_refresh), Tokens.SkyDeep) { onLoadModels(key.trim().ifEmpty { null }) }
                }
            }
        }
        if (wantsBaseUrl) {
            Spacer(Modifier.height(10.dp))
            // A preset's address is shown, locked; only Custom takes a typed one.
            OutlinedTextField(
                value = baseUrl, onValueChange = { baseUrl = it; hostPrompt = null },
                enabled = !provider.isPreset,
                placeholder = { Text(stringResource(R.string.key_base_url_hint)) },
                label = { Text(stringResource(R.string.key_base_url)) },
                leadingIcon = if (provider.isPreset) ({ Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, disabledBorderColor = Tokens.Border,
                    focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink, disabledTextColor = Tokens.Ink, cursorColor = Tokens.Ink,
                    focusedPlaceholderColor = Tokens.InkFaint, unfocusedPlaceholderColor = Tokens.InkFaint,
                    disabledLabelColor = Tokens.InkSoft, disabledLeadingIconColor = Tokens.InkSoft, disabledContainerColor = Tokens.Bg,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (provider.isPreset) stringResource(R.string.key_base_url_set_by, provider.displayName)
                else stringResource(R.string.key_base_url_note),
                fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.InkFaint,
            )
            Spacer(Modifier.height(12.dp))
            WaitForReplyRow(timeoutSec) { timeoutSec = it }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(R.string.key_note, if (wantsBaseUrl && provider.isPreset) provider.displayName else engine.uiName()),
            fontFamily = Jakarta, fontWeight = FontWeight.W500, fontSize = 11.5.sp, lineHeight = 16.sp, color = Tokens.InkFaint,
        )
        Spacer(Modifier.height(18.dp))
        val save = {
            onSave(
                key.trim().ifEmpty { null }, if (engine.hasModel) model.trim() else null,
                if (wantsBaseUrl) baseUrl.trim() else null, if (wantsBaseUrl) timeoutSec else null,
            ); onDismiss()
        }
        val prompt = hostPrompt
        if (prompt != null) {
            // The saved key was entered for another server. The user may only be fixing a typo in the host, so the key is
            // never dropped by itself: they choose to keep it for the new host or to type a new one.
            val (savedHost, newHost) = prompt
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tokens.YellowTint)
                    .border(1.dp, Tokens.YellowDeep, RoundedCornerShape(14.dp)).padding(14.dp),
            ) {
                Text(
                    stringResource(R.string.key_host_changed, newHost, savedHost),
                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.Ink,
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    TextAction(stringResource(R.string.key_host_new_key), Tokens.SkyDeep) { hostPrompt = null; keyFocus.requestFocus() }
                    Spacer(Modifier.width(8.dp))
                    PrimaryPill(stringResource(R.string.key_host_keep).uppercase(), enabled = canSave, letterSpaced = true, onClick = save)
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                if (hasKey && onRemove != null) { TextAction(stringResource(R.string.key_remove), Tokens.Error) { onRemove(); onDismiss() }; Spacer(Modifier.width(4.dp)) }
                TextAction(stringResource(R.string.action_cancel), Tokens.InkSoft, onDismiss)
                Spacer(Modifier.width(8.dp))
                PrimaryPill(stringResource(R.string.action_save).uppercase(), enabled = canSave, letterSpaced = true, onClick = {
                    val change = if (wantsBaseUrl) keyHostChange(engine, hasKey, key, currentBaseUrl, baseUrl) else null
                    if (change != null) hostPrompt = change else save()
                })
            }
        }
    }
}

/** "50 s", "2 min": a [Settings.CUSTOM_TIMEOUTS] choice as the user reads it. */
@Composable
fun waitLabel(seconds: Int): String =
    if (seconds < 60) stringResource(R.string.key_wait_seconds, seconds) else stringResource(R.string.key_wait_minutes, seconds / 60)

/**
 * Custom AI's "Wait for a reply" (issue #37): how long one call may run, from [Settings.CUSTOM_TIMEOUTS]. A slow model on
 * the user's own computer needs minutes for a long reply. The picked one is Ink, as the editor's option groups.
 */
@Composable
private fun WaitForReplyRow(selected: Int, onPick: (Int) -> Unit) {
    val box = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(box).background(Tokens.YellowTint).border(1.dp, Tokens.YellowDeep, box).padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.key_wait_reply), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp,
                color = Tokens.Ink, modifier = Modifier.weight(1f),
            )
            Text(waitLabel(selected), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.sp, color = Tokens.InkSoft)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (seconds in Settings.CUSTOM_TIMEOUTS) {
                val on = seconds == selected
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
                        .background(if (on) Tokens.Ink else Tokens.Card)
                        .border(1.dp, if (on) Tokens.Ink else Tokens.Border, shape)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(seconds) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        waitLabel(seconds), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp,
                        color = if (on) Tokens.Card else Tokens.Ink, maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.key_wait_reply_note), fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
        )
    }
}

/**
 * The Custom AI sheet's provider choice: the named presets, then Custom. The picked one is yellow with an Ink border,
 * as the Save pill; each is a radio button for TalkBack.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderRow(selected: CustomProvider, onPick: (CustomProvider) -> Unit) {
    Text(stringResource(R.string.key_provider), fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp, color = Tokens.InkSoft)
    Spacer(Modifier.height(6.dp))
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in CustomProvider.presets + CustomProvider.CUSTOM) {
            val on = p == selected
            val shape = RoundedCornerShape(50)
            Box(
                Modifier.heightIn(min = 40.dp).clip(shape)
                    .background(if (on) Tokens.Yellow else Tokens.Card)
                    .border(if (on) 2.dp else 1.dp, if (on) Tokens.Ink else Tokens.Border, shape)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(p) })
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (p.isPreset) p.displayName else stringResource(R.string.key_provider_custom),
                    fontFamily = Jakarta, fontWeight = if (on) FontWeight.W800 else FontWeight.W600, fontSize = 13.sp, color = Tokens.Ink,
                )
            }
        }
    }
}
