package com.smnexstudio.panelglass.feature.browser

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.R as UiR
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Placed(val patch: StoredPatch, val x: Int, val y: Int, val w: Int, val h: Int)

/** The patches within a screen of the viewport, in view pixels. */
private fun place(run: PageRun, scroll: Pair<Int, Int>, zoom: Float, width: Int, height: Int): List<Placed> {
    val out = ArrayList<Placed>()
    for ((key, image) in run.images) {
        val box = run.boxes[key] ?: continue
        val document = key == WHOLE_DOCUMENT
        if (!document) {
            // A lazy image not loaded yet is a short placeholder: nothing to draw on until it has its real shape.
            if (box.w <= 0f || (image.aspect > 0f && kotlin.math.abs(box.h / box.w - image.aspect) > image.aspect * 0.1f)) continue
            if ((box.y + box.h) * zoom - scroll.second < -height || box.y * zoom - scroll.second > 2 * height) continue
        }
        for (p in image.patches) {
            val left = if (document) p.fx else box.x + p.fx * box.w
            val top = if (document) p.fy else box.y + p.fy * box.h
            val w = ((if (document) p.fw else p.fw * box.w) * zoom).toInt().coerceAtLeast(1)
            val h = ((if (document) p.fh else p.fh * box.h) * zoom).toInt().coerceAtLeast(1)
            val x = (left * zoom).toInt() - scroll.first
            val y = (top * zoom).toInt() - scroll.second
            if (x + w < 0 || x > width || y + h < -height || y > 2 * height) continue
            out += Placed(p, x, y, w, h)
        }
    }
    return out
}

/** The translations of a whole-page run over the page, and its status disc. Takes no touches. */
@Composable
fun PageOverlayLayer(run: PageRun, scroll: Pair<Int, Int>, zoom: Float, bitmaps: PatchBitmaps, modifier: Modifier = Modifier) {
    if (!run.active || run.message == RunMessage.CHANGED) return
    var size by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
    var decoded by remember { mutableIntStateOf(0) }
    val placed = place(run, scroll, zoom, size.width, size.height)
    val missing = placed.filter { bitmaps[it.patch.id] == null }
    LaunchedEffect(missing.map { it.patch.id }) {
        if (missing.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.Default) { missing.forEach { bitmaps.decode(it.patch) } }
        decoded++
    }
    Box(modifier.fillMaxSize().onSizeChanged { size = it }) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            decoded // redraws when a decode lands
            for (p in placed) {
                val bitmap = bitmaps[p.patch.id] ?: continue
                drawImage(bitmap, dstOffset = IntOffset(p.x, p.y), dstSize = IntSize(p.w, p.h), filterQuality = FilterQuality.Medium)
            }
        }
        // The same disc as the screen translation: spinner, check or warning. The numbers are in the bottom bar.
        val trouble = !run.running && (run.failed > 0 || run.failure != null || (run.message != null && run.message != RunMessage.CHANGED))
        StatusDiscContent(
            ScreenSession(active = true, working = run.running, error = if (trouble) stringResource(UiR.string.error_translation_failed) else null),
            Modifier.align(Alignment.TopEnd).padding(top = StatusDiscSpec.PAD_DP.dp, end = StatusDiscSpec.PAD_DP.dp),
        )
    }
}
