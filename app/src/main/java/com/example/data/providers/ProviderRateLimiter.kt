package com.example.data.providers

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates global concurrency, per-provider concurrency semaphores,
 * and minimum inter-request spacing per provider.
 */
class ProviderRateLimiter(
    globalMaxConcurrent: Int = 6,
    private val defaultProviderMaxConcurrent: Int = 3,
    private val defaultMinIntervalMs: Long = 120L,
    private val timeProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val globalSemaphore = Semaphore(globalMaxConcurrent)
    private val providerSemaphores = ConcurrentHashMap<String, Semaphore>()
    private val providerMutexes = ConcurrentHashMap<String, Mutex>()
    private val lastRequestTimestamps = ConcurrentHashMap<String, Long>()
    private val providerLimits = ConcurrentHashMap<String, Pair<Int, Long>>()

    fun configureProvider(providerId: String, maxConcurrent: Int, minIntervalMs: Long) {
        val safeConcurrent = maxConcurrent.coerceIn(1, 16)
        val safeInterval = minIntervalMs.coerceAtLeast(0L)
        providerLimits[providerId] = safeConcurrent to safeInterval
        providerSemaphores[providerId] = Semaphore(safeConcurrent)
    }

    suspend fun <T> withPermit(providerId: String, block: suspend () -> T): T {
        val limits = providerLimits[providerId]
        val maxConc = limits?.first ?: defaultProviderMaxConcurrent
        val minInterval = limits?.second ?: defaultMinIntervalMs

        val providerSem = providerSemaphores.getOrPut(providerId) { Semaphore(maxConc) }
        val mutex = providerMutexes.getOrPut(providerId) { Mutex() }

        globalSemaphore.acquire()
        try {
            providerSem.acquire()
            try {
                mutex.withLock {
                    val now = timeProvider()
                    val last = lastRequestTimestamps[providerId] ?: 0L
                    val waitMs = (last + minInterval) - now
                    if (waitMs > 0L) {
                        delay(waitMs)
                    }
                    lastRequestTimestamps[providerId] = timeProvider()
                }
                return block()
            } finally {
                providerSem.release()
            }
        } finally {
            globalSemaphore.release()
        }
    }
}
