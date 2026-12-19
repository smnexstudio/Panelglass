package com.smnexstudio.panelglass.feature.studio.glossary

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Pronoun
import com.smnexstudio.panelglass.core.model.TermSuggestion
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.label
import com.smnexstudio.panelglass.feature.studio.failureText
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The manga's glossary on its screen: how many terms, Edit (the reader's Glossary & pronouns sheet) and Suggest
 * from chapters. Suggest needs Gemini or Custom AI; with another engine it is shown off, saying so.
 */
@Composable
fun GlossaryCard(terms: Int, canSuggest: Boolean, state: SuggestState, onEdit: () -> Unit, onSuggest: () -> Unit) {
    val working = state == SuggestState.Working
    Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        TokenCard {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(UiR.string.memory_title), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp,
                        color = Tokens.InkSoft, modifier = Modifier.weight(1f),
                    )
                    Text(stringResource(UiR.string.studio_glossary_count, terms), fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft)
                }
                Text(
                    stringResource(UiR.string.studio_glossary_note), style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val line = when {
                    working -> stringResource(UiR.string.studio_glossary_working)
                    state == SuggestState.NothingTranslated -> stringResource(UiR.string.studio_glossary_nothing_translated)
                    state is SuggestState.Failed -> failureText(state.failure)
                    !canSuggest -> stringResource(UiR.string.studio_glossary_needs_engine)
                    else -> null
                }
                line?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall,
                        color = if (state is SuggestState.Failed) Tokens.Error else Tokens.InkSoft, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val enabled = canSuggest && !working
                Row(
                    Modifier.clip(RoundedCornerShape(50)).clickable(enabled = enabled, onClick = onSuggest).padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (working) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Tokens.Ink)
                    else Icon(Icons.Outlined.AutoAwesome, null, tint = if (enabled) Tokens.SkyDeep else Tokens.InkFaint, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(UiR.string.studio_glossary_suggest), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp,
                        color = if (enabled) Tokens.SkyDeep else Tokens.InkFaint,
                    )
                }
                Spacer(Modifier.weight(1f))
                TextAction(stringResource(UiR.string.studio_glossary_edit), onClick = onEdit)
            }
        }
    }
}

/**
 * The suggestions to review. A term starts ticked unless the glossary already has it; its rendering can be changed
 * before it is added; a pronoun is never chosen for the user, only shown as what the text says. Nothing is saved
 * until Add.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestSheet(ready: SuggestState.Ready, onAdd: (List<GlossaryEntry>) -> Unit, onDismiss: () -> Unit) {
    val ticked = remember(ready) { mutableStateListOf<Boolean>().apply { addAll(ready.terms.map { it.existing == null }) } }
    val targets = remember(ready) { mutableStateMapOf<Int, String>() }
    val pronouns = remember(ready) { mutableStateMapOf<Int, Pronoun>() }
    val count = ticked.count { it }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
            Text(stringResource(UiR.string.studio_suggest_title), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
            Text(stringResource(UiR.string.studio_suggest_from, ready.chapters), fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft)
            if (ready.terms.isEmpty()) {
                Text(
                    stringResource(UiR.string.studio_suggest_none), style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PrimaryPill(stringResource(UiR.string.action_close), onClick = onDismiss)
                }
                return@Column
            }
            Text(
                stringResource(UiR.string.studio_suggest_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
            )
            TokenCard {
                ready.terms.forEachIndexed { i, t ->
                    if (i > 0) CardDivider()
                    SuggestionRow(
                        t, ticked[i], targets[i] ?: t.target, pronouns[i],
                        onTick = { ticked[i] = it },
                        onTarget = { targets[i] = it.take(GlossaryEntry.MAX_CHARS) },
                        onPronoun = { p -> if (p == null) pronouns.remove(i) else pronouns[i] = p },
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextAction(stringResource(UiR.string.action_cancel), color = Tokens.InkSoft, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                PrimaryPill(stringResource(UiR.string.studio_suggest_add, count), enabled = count > 0, onClick = {
                    onAdd(ready.terms.indices.filter { ticked[it] }.map { i ->
                        val t = ready.terms[i]
                        GlossaryEntry(seriesKey = "", source = t.source, target = (targets[i] ?: t.target).trim(), pronoun = pronouns[i])
                    })
                })
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    t: TermSuggestion, ticked: Boolean, target: String, pronoun: Pronoun?,
    onTick: (Boolean) -> Unit, onTarget: (String) -> Unit, onPronoun: (Pronoun?) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Checkbox(
            ticked, onCheckedChange = onTick,
            colors = CheckboxDefaults.colors(checkedColor = Tokens.Ink, uncheckedColor = Tokens.InkSoft, checkmarkColor = Tokens.Card),
        )
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "← " + t.source, fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(stringResource(UiR.string.studio_suggest_seen, t.seen), fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkFaint)
            }
            OutlinedTextField(
                value = target, onValueChange = onTarget, singleLine = true, enabled = ticked,
                label = { Text(stringResource(UiR.string.memory_term_target)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, focusedTextColor = Tokens.Ink,
                    unfocusedTextColor = Tokens.Ink, cursorColor = Tokens.Ink, focusedLabelColor = Tokens.InkSoft, unfocusedLabelColor = Tokens.InkFaint,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
            t.existing?.let {
                Text(
                    stringResource(UiR.string.studio_suggest_existing, it), style = MaterialTheme.typography.bodySmall,
                    color = Tokens.InkSoft, modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (ticked) {
                Row(Modifier.padding(top = 6.dp)) {
                    (listOf<Pronoun?>(null) + Pronoun.entries).forEach { p ->
                        PronounChip(p.label(), pronoun == p) { onPronoun(p) }
                    }
                }
                t.pronounHint?.let { hint ->
                    Text(
                        stringResource(UiR.string.studio_suggest_hint, hint.label()), style = MaterialTheme.typography.bodySmall,
                        color = Tokens.SkyDeep, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PronounChip(text: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        text, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = if (on) Tokens.Card else Tokens.Ink, maxLines = 1,
        modifier = Modifier.padding(end = 6.dp).clip(shape)
            .background(if (on) Tokens.Ink else Tokens.Card)
            .then(if (on) Modifier else Modifier.border(1.dp, Tokens.Border, shape))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
