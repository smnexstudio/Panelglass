package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageQueueTest {
    @Test fun runsAllInOrderWithNoMoreThanTheWorkers() = runTest {
        var active = 0
        var peak = 0
        val started = ArrayList<Int>()
        runQueue((1..9).toList(), 3) { started += it; active++; peak = maxOf(peak, active); delay(10); active--; true }
        assertEquals((1..9).toList(), started)
        assertEquals(3, peak)
    }

    @Test fun aFatalItemEndsTheRunAndCancelsTheOthers() = runTest {
        val finished = ArrayList<Int>()
        runQueue((1..9).toList(), 2) { if (it == 1) false else { delay(10); finished += it; true } }
        assertTrue(finished.isEmpty())
    }

    @Test fun aLoweredLimitLeavesOneWorker() = runTest {
        var limit = 3
        var active = 0
        var peakAfter = 0
        var seen = 0
        runQueue((1..9).toList(), 3, { limit }) {
            limit = 1; active++
            if (it > 3) peakAfter = maxOf(peakAfter, active)
            delay(10); active--; seen++; true
        }
        assertEquals(9, seen)
        assertEquals(1, peakAfter)
    }

    @Test fun nothingToDoEnds() = runTest { runQueue(emptyList<Int>(), 4) { true } }
}
