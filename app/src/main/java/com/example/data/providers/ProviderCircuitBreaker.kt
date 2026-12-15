package com.example.data.providers

import com.example.domain.models.CircuitStatus
import com.example.domain.models.ProviderCircuitState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-provider circuit breaker protecting execution waves from cascading failures.
 * CLOSED -> OPEN after [failureThreshold] consecutive errors (or immediately on 401/403 auth errors),
 * transitioning automatically to HALF_OPEN once the cooldown expires.
 */
class ProviderCircuitBreaker(
    private val failureThreshold: Int = 3,
    private val transientCooldownMs: Long = 30_000L,
    private val authCooldownMs: Long = 120_000L,
    private val timeProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val states = ConcurrentHashMap<String, ProviderCircuitState>()
    private val _statesFlow = MutableStateFlow<Map<String, ProviderCircuitState>>(emptyMap())

    fun observeStates(): Flow<Map<String, ProviderCircuitState>> = _statesFlow.asStateFlow()

    fun getState(providerId: String): ProviderCircuitState {
        val current = states[providerId] ?: ProviderCircuitState(providerId = providerId)
        val now = timeProvider()
        if (current.status == CircuitStatus.OPEN && now >= current.cooldownUntilMs) {
            val halfOpen = current.copy(status = CircuitStatus.HALF_OPEN, updatedAt = now)
            states[providerId] = halfOpen
            publishSnapshot()
            return halfOpen
        }
        return current
    }

    fun canAttempt(providerId: String): Boolean {
        val state = getState(providerId)
        return state.status != CircuitStatus.OPEN
    }

    fun remainingCooldownMs(providerId: String): Long {
        val state = getState(providerId)
        if (state.status != CircuitStatus.OPEN) return 0L
        return (state.cooldownUntilMs - timeProvider()).coerceAtLeast(0L)
    }

    fun recordSuccess(providerId: String) {
        val now = timeProvider()
        states[providerId] = ProviderCircuitState(
            providerId = providerId,
            status = CircuitStatus.CLOSED,
            consecutiveFailures = 0,
            cooldownUntilMs = 0L,
            lastError = null,
            lastStatusCode = null,
            updatedAt = now
        )
        publishSnapshot()
    }

    fun recordFailure(providerId: String, statusCode: Int? = null, errorMessage: String? = null) {
        val now = timeProvider()
        val prev = getState(providerId)
        val failures = prev.consecutiveFailures + 1
        val isAuthError = statusCode == 401 || statusCode == 403 ||
            errorMessage?.lowercase()?.let { msg ->
                msg.contains("unauthorized") || msg.contains("invalid api key") || msg.contains("401") || msg.contains("403")
            } == true

        // Per-request client payload errors (e.g. context_length_exceeded 400/413/422) should trigger
        // task self-healing (failover/split) without tripping the provider circuit for unrelated smaller tasks.
        val isClientError = statusCode in setOf(400, 404, 413, 422) ||
            errorMessage?.lowercase()?.let { msg ->
                msg.contains("400") || msg.contains("413") || msg.contains("422") ||
                    msg.contains("context length") || msg.contains("context_length") ||
                    msg.contains("bad request")
            } == true
        if (!isAuthError && isClientError) {
            return
        }

        val shouldOpen = prev.status == CircuitStatus.HALF_OPEN || isAuthError || failures >= failureThreshold
        val cooldown = if (isAuthError) authCooldownMs else transientCooldownMs

        val next = ProviderCircuitState(
            providerId = providerId,
            status = if (shouldOpen) CircuitStatus.OPEN else CircuitStatus.CLOSED,
            consecutiveFailures = failures,
            cooldownUntilMs = if (shouldOpen) now + cooldown else 0L,
            lastError = errorMessage?.take(220),
            lastStatusCode = statusCode,
            updatedAt = now
        )
        states[providerId] = next
        publishSnapshot()
    }

    fun reset(providerId: String) {
        states.remove(providerId)
        publishSnapshot()
    }

    fun resetAll() {
        states.clear()
        publishSnapshot()
    }

    private fun publishSnapshot() {
        _statesFlow.update { states.toMap() }
    }
}
