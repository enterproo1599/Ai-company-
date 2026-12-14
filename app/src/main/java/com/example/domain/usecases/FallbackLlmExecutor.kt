package com.example.domain.usecases

import com.example.domain.models.LlmRequest
import com.example.domain.models.ModelRoute
import com.example.domain.models.ResolvedEmployeeRoutes
import com.example.domain.models.StreamEvent
import com.example.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Executes an LLM turn using the primary [ModelRoute] and transparently fails over
 * to the configured fallback [ModelRoute] when the primary route fails before
 * emitting any text or tool call output.
 */
class FallbackLlmExecutor(
    private val providerRepository: ProviderRepository
) {
    fun execute(
        routes: ResolvedEmployeeRoutes,
        requestFactory: (ModelRoute) -> LlmRequest,
        onRouteActivated: (route: ModelRoute, usedFallback: Boolean) -> Unit = { _, _ -> },
        onFallbackTriggered: (failedRoute: ModelRoute, fallbackRoute: ModelRoute, reason: String) -> Unit = { _, _, _ -> }
    ): Flow<StreamEvent> = flow {
        val primary = routes.primary
        val fallback = routes.fallback

        if (primary == null && fallback == null) {
            emit(StreamEvent.Error("No enabled provider and model configured for this employee or company default"))
            return@flow
        }

        if (primary == null && fallback != null) {
            runRoute(fallback, usedFallback = true, requestFactory, onRouteActivated) { emit(it) }
            return@flow
        }

        val primaryRoute = primary!!
        var emittedOutput = false
        var primaryFailureReason: String? = null
        var primaryFailureEvent: StreamEvent.Error? = null

        val primaryAdapter = providerRepository.getProviderAdapter(primaryRoute.providerId, primaryRoute.modelId)
        if (primaryAdapter == null) {
            primaryFailureReason = "Primary adapter unavailable for ${primaryRoute.providerId}"
            primaryFailureEvent = StreamEvent.Error(primaryFailureReason)
        } else {
            onRouteActivated(primaryRoute, false)
            primaryAdapter.chat(requestFactory(primaryRoute)).collect { event ->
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
                        if (!emittedOutput && fallback != null) {
                            primaryFailureReason = event.message
                            primaryFailureEvent = event
                        } else {
                            emit(event)
                        }
                    }
                    is StreamEvent.Usage,
                    is StreamEvent.Done -> {
                        if (primaryFailureEvent == null) {
                            emit(event)
                        }
                    }
                }
            }
        }

        if (primaryFailureEvent != null && !emittedOutput) {
            if (fallback != null) {
                onFallbackTriggered(primaryRoute, fallback, primaryFailureReason ?: "Primary route failed")
                runRoute(fallback, usedFallback = true, requestFactory, onRouteActivated) { emit(it) }
            } else {
                emit(primaryFailureEvent!!)
            }
        }
    }

    private suspend fun runRoute(
        route: ModelRoute,
        usedFallback: Boolean,
        requestFactory: (ModelRoute) -> LlmRequest,
        onRouteActivated: (route: ModelRoute, usedFallback: Boolean) -> Unit,
        emitEvent: suspend (StreamEvent) -> Unit
    ) {
        val adapter = providerRepository.getProviderAdapter(route.providerId, route.modelId)
        if (adapter == null) {
            emitEvent(StreamEvent.Error("Fallback adapter unavailable for ${route.providerId}"))
            return
        }
        onRouteActivated(route, usedFallback)
        adapter.chat(requestFactory(route)).collect { event ->
            emitEvent(event)
        }
    }
}
