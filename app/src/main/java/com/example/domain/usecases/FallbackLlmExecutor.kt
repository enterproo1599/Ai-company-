package com.example.domain.usecases

import com.example.data.providers.ProviderCircuitBreaker
import com.example.data.providers.ProviderRateLimiter
import com.example.domain.models.LlmRequest
import com.example.domain.models.ModelRoute
import com.example.domain.models.ResolvedEmployeeRoutes
import com.example.domain.models.StreamEvent
import com.example.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Executes an LLM turn across ordered [ResolvedEmployeeRoutes] candidates:
 * - Respects [ProviderCircuitBreaker] states before dispatching
 * - Records successes, failures, and 429 hits onto circuit breaker & rate limiter
 * - Automatically fails over to subsequent healthy routes whenever an earlier route
 *   errors before emitting text or tool calls.
 */
class FallbackLlmExecutor(
    private val providerRepository: ProviderRepository,
    private val circuitBreaker: ProviderCircuitBreaker? = null,
    private val rateLimiter: ProviderRateLimiter? = null
) {
    fun execute(
        routes: ResolvedEmployeeRoutes,
        requestFactory: (ModelRoute) -> LlmRequest,
        onRouteActivated: (route: ModelRoute, usedFallback: Boolean) -> Unit = { _, _ -> },
        onFallbackTriggered: (failedRoute: ModelRoute, fallbackRoute: ModelRoute, reason: String) -> Unit = { _, _, _ -> }
    ): Flow<StreamEvent> = flow {
        val candidateList = routes.candidates.ifEmpty {
            listOfNotNull(routes.primary, routes.fallback).distinct()
        }

        if (candidateList.isEmpty()) {
            val msg = routes.routeReason.ifBlank {
                "No enabled provider and model configured for this employee or company default"
            }
            emit(StreamEvent.Error(msg))
            return@flow
        }

        val attemptable = candidateList.filter { route ->
            circuitBreaker?.canAttempt(route.providerId) ?: true
        }
        if (attemptable.isEmpty()) {
            val openSummary = candidateList.distinctBy { it.providerId }.joinToString(", ") { route ->
                val sec = ((circuitBreaker?.remainingCooldownMs(route.providerId) ?: 0L) / 1000L).coerceAtLeast(1L)
                "${route.providerId} (cooldown ${sec}s)"
            }
            emit(StreamEvent.Error("All candidate provider circuits are OPEN: $openSummary"))
            return@flow
        }

        var lastFailedRoute: ModelRoute? = null
        var lastError: StreamEvent.Error? = null

        for (index in attemptable.indices) {
            val route = attemptable[index]
            val usedFallback = index > 0 || (routes.primary != null && route != routes.primary)
            if (index > 0 && lastFailedRoute != null) {
                onFallbackTriggered(
                    lastFailedRoute,
                    route,
                    lastError?.message ?: "Previous route failed"
                )
            }

            val adapter = providerRepository.getProviderAdapter(route.providerId, route.modelId)
            if (adapter == null) {
                val reason = "Adapter unavailable for ${route.providerId}"
                circuitBreaker?.recordFailure(route.providerId, null, reason)
                lastFailedRoute = route
                lastError = StreamEvent.Error(reason)
                continue
            }

            onRouteActivated(route, usedFallback)

            var emittedOutput = false
            var routeError: StreamEvent.Error? = null
            val pendingTrailingEvents = mutableListOf<StreamEvent>()

            adapter.chat(requestFactory(route)).collect { event ->
                when (event) {
                    is StreamEvent.TextDelta -> {
                        emittedOutput = true
                        emit(event)
                    }
                    is StreamEvent.ToolCall -> {
                        emittedOutput = true
                        emit(event)
                    }
                    is StreamEvent.Error -> {
                        routeError = event
                        if (event.code == 429) {
                            rateLimiter?.recordRateLimitHit(route.providerId)
                        }
                        if (!emittedOutput && index < attemptable.lastIndex) {
                            // Hold failure until loop fails over cleanly
                        } else {
                            emit(event)
                        }
                    }
                    is StreamEvent.Usage,
                    is StreamEvent.Done -> {
                        if (routeError == null) {
                            pendingTrailingEvents.add(event)
                        }
                    }
                }
            }

            if (routeError == null) {
                pendingTrailingEvents.forEach { emit(it) }
                circuitBreaker?.recordSuccess(route.providerId)
                return@flow
            } else {
                circuitBreaker?.recordFailure(route.providerId, routeError?.code, routeError?.message)
                lastFailedRoute = route
                lastError = routeError
                if (emittedOutput || index == attemptable.lastIndex) {
                    return@flow
                }
            }
        }

        if (lastError != null) {
            emit(lastError!!)
        }
    }
}
