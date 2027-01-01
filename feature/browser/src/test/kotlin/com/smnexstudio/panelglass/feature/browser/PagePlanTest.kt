package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PagePlanTest {
    private fun image(n: Int, y: Float = n * 100f, w: Float = 400f, h: Float = 100f, nw: Int = 0, nh: Int = 0, lazy: Boolean = true, g: String = "a") =
        PageImage(k = "k$n", u = "https://h.example/$n.jpg", y = y, w = w, h = h, nw = nw, nh = nh, lazy = lazy, g = g)

    @Test fun lazyPlaceholdersArePagesAndThumbnailsAndBannersAreNot() {
        val scan = PageScan(
            images = listOf(
                image(1), image(2), image(3, w = 0f, h = 0f),
                image(4, w = 140f, h = 200f, nw = 209, nh = 300, g = "side"),
                image(5, h = 90f, nw = 728, nh = 90, lazy = false),
                image(6).copy(u = "http://h.example/6.jpg"),
            ),
            vw = 400f,
        )
        assertEquals(listOf("k1", "k2", "k3"), PagePlan.pages(scan).map { it.k })
    }

    @Test fun visibleFirstThenBelowThenAboveNearestFirst() {
        val all = (0..5).map { image(it) }
        assertEquals(listOf("k2", "k3", "k4", "k5", "k1", "k0"), PagePlan.order(all, sy = 200f, vh = 150f).map { it.k })
    }

    @Test fun shortImagesAreOneSlice() {
        assertEquals(listOf(Segment(0, 1288, 0, 1288)), PagePlan.segments(900, 1288))
    }

    @Test fun tallStripCoresTileItExactlyAndSlicesStayBounded() {
        for ((w, h) in listOf(900 to 16000, 690 to 10141, 690 to 2013, 100 to 221, 900 to 2900)) {
            val s = PagePlan.segments(w, h)
            assertEquals(0, s.first().coreTop)
            assertEquals(h, s.last().coreBottom)
            s.zipWithNext().forEach { (a, b) -> assertEquals(a.coreBottom, b.coreTop) }
            s.forEach {
                assertTrue(it.top <= it.coreTop && it.bottom >= it.coreBottom && it.top >= 0 && it.bottom <= h)
                assertTrue(it.bottom - it.top <= w * 2.6f, "$w x $h: $it")
            }
        }
    }

    @Test fun zoomNeverGoesBelowSourceDetail() {
        assertEquals(690f / 1080f, PagePlan.zoomFactor(690, 360f, 3f), 0.001f)
        assertEquals(1f, PagePlan.zoomFactor(1080, 360f, 3f))
        assertEquals(1f, PagePlan.zoomFactor(0, 360f, 3f))
        assertEquals(0.5f, PagePlan.zoomFactor(100, 360f, 3f))
    }

    @Test fun parsesTheBridgeReply() {
        val scan = PagePlan.parse("""{"images":[{"k":"a#1","u":"https://a/x.jpg","x":1.5,"y":2,"w":3,"h":4,"nw":5,"nh":6,"lazy":true,"g":"g0"}],"sx":0,"sy":7,"vw":8,"vh":9,"dh":10}""")!!
        assertEquals("a#1", scan.images.single().k)
        assertEquals(10f, scan.dh)
    }

    @Test fun progressNeverGoesBackWhenPagesAreAdded() {
        val p = RunProgress()
        p.add("a"); p.add("b")
        p.set("a", 1f)
        assertEquals(50, p.percent())
        p.add("c"); p.add("d")
        assertEquals(50, p.percent())
        listOf("b", "c", "d").forEach { p.set(it, 1f) }
        assertEquals(100, p.percent())
    }

    @Test fun refusalsAreRetriedWithGrowingWaitsAndAGivingUpPoint() {
        val limited = EngineFailure.RateLimited(EngineId.GEMINI, 37_000)
        assertEquals(37_000L, PagePlan.retryDelay(limited, 0))
        assertEquals(60_000L, PagePlan.retryDelay(limited, 5))
        assertEquals(null, PagePlan.retryDelay(limited, PagePlan.MAX_STALE_ROUNDS))
        assertEquals(3_000L, PagePlan.retryDelay(EngineFailure.Overloaded(EngineId.GEMINI), 0))
        assertEquals(3_000L, PagePlan.retryDelay(EngineFailure.Unavailable(EngineId.GEMINI, "Watchdog: translate 50s"), 0))
        assertEquals(null, PagePlan.retryDelay(EngineFailure.Unavailable(EngineId.GEMINI, "HTTP 400"), 0))
        assertEquals(null, PagePlan.retryDelay(EngineFailure.Malformed(EngineId.GEMINI), 0))
        assertEquals(null, PagePlan.retryDelay(EngineFailure.QuotaExceeded(EngineId.GEMINI), 0))
        assertEquals(null, PagePlan.retryDelay(EngineFailure.MissingKey(EngineId.GEMINI), 0))
    }
}
