package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.TextRegion

/**
 * How one image's regions are split into engine calls, in reading order. Each group is one call with its own watchdog,
 * rendered as soon as it returns, and the previous group's lines are the next one's context.
 *
 * - **On-device models**: [LOCAL_GROUP] regions a call. The model's cache is shared by prompt and reply, and the first
 *   patches should appear early.
 * - **Cloud engines** (Gemini, Custom AI): up to [CLOUD_GROUP] regions and [CLOUD_CHARS] source characters a call. A
 *   comic screen is almost always one call, as before. A screen of long text (a comment section) used to be one call
 *   whose reply could not be written in time: the watchdog cancelled it, and a server at home logged a dropped
 *   connection (issue #37). Split, each call has a reply that fits, and the first lines show sooner.
 * - **Google Translate (ML Kit)**: one call. It is on the phone, fast, and translates line by line anyway.
 *
 * A single region longer than [CLOUD_CHARS] is a group of its own: text is never cut.
 */
object TranslateGroups {
    /** Bubbles per on-device generation on a viewport: small enough that the first patches come early. */
    const val LOCAL_GROUP = 4
    /** Regions per cloud call: above any comic screen seen, so comics keep their one call. */
    const val CLOUD_GROUP = 16
    /** Source characters per cloud call (~1,500 characters of Japanese is ~1,000 tokens in, ~2,000 out). */
    const val CLOUD_CHARS = 1_500
    /** What an unread region (the engine reads its crop) weighs against [CLOUD_CHARS]: about one bubble's text. */
    const val UNREAD_CHARS = 40

    fun plan(engineId: EngineId, regions: List<TextRegion>): List<List<Int>> {
        if (regions.isEmpty()) return emptyList()
        if (engineId.isLocalLlm) return regions.indices.chunked(LOCAL_GROUP)
        if (engineId == EngineId.GOOGLE) return listOf(regions.indices.toList())
        val groups = ArrayList<List<Int>>()
        var current = ArrayList<Int>()
        var chars = 0
        for ((i, r) in regions.withIndex()) {
            val weight = if (r.unread) UNREAD_CHARS else r.text.trim().length
            if (current.isNotEmpty() && (current.size >= CLOUD_GROUP || chars + weight > CLOUD_CHARS)) {
                groups += current
                current = ArrayList()
                chars = 0
            }
            current += i
            chars += weight
        }
        if (current.isNotEmpty()) groups += current
        return groups
    }
}
