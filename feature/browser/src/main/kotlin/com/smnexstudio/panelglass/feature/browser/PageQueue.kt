package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs [process] over [items] in order with [workers] at once. [limit] is asked before each item, so the run can slow
 * down (a rate limit). [process] returning false ends the whole run.
 */
suspend fun <T> runQueue(items: List<T>, workers: Int, limit: () -> Int = { workers }, process: suspend (T) -> Boolean) {
    val next = AtomicInteger(0)
    coroutineScope {
        val jobs = ArrayList<Job>()
        repeat(workers.coerceIn(1, maxOf(1, items.size))) { worker ->
            jobs += launch {
                while (worker < limit().coerceAtLeast(1)) {
                    val item = items.getOrNull(next.getAndIncrement()) ?: break
                    if (!process(item)) {
                        jobs.forEach { it.cancel() }
                        break
                    }
                }
            }
        }
    }
}
