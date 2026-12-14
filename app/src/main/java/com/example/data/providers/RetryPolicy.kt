package com.example.data.providers

import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.random.Random

data class RetryConfig(
    val maxRetries: Int = 3,
    val baseDelayMs: Long = 600L,
    val maxDelayMs: Long = 15_000L
)

object RetryPolicy {

    fun isRetryableStatus(code: Int): Boolean = code == 429 || code in 500..599

    fun computeDelayMs(
        attempt: Int,
        retryAfterHeader: String?,
        config: RetryConfig = RetryConfig(),
        jitterFraction: Double = Random.nextDouble(0.0, 0.25)
    ): Long {
        val retryAfterSeconds = retryAfterHeader?.trim()?.toLongOrNull()
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            return min(retryAfterSeconds * 1000L, config.maxDelayMs)
        }
        val exp = config.baseDelayMs * (1L shl attempt.coerceIn(0, 6))
        val capped = min(exp, config.maxDelayMs)
        val jitter = (capped * jitterFraction).toLong()
        return min(capped + jitter, config.maxDelayMs)
    }

    suspend fun <T> executeWithRetry(
        config: RetryConfig = RetryConfig(),
        shouldRetry: (Result<T>) -> Boolean,
        retryAfterProvider: (Result<T>) -> String? = { null },
        action: suspend (attempt: Int) -> Result<T>
    ): Result<T> {
        var attempt = 0
        while (true) {
            val result = action(attempt)
            if (result.isSuccess || attempt >= config.maxRetries || !shouldRetry(result)) {
                return result
            }
            val delayMs = computeDelayMs(attempt, retryAfterProvider(result), config)
            delay(delayMs)
            attempt++
        }
    }
}
