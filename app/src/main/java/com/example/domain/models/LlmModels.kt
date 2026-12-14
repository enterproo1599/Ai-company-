package com.example.domain.models

import kotlinx.serialization.Serializable

@Serializable
data class ProviderCapabilities(
    val streaming: Boolean = true,
    val toolCalling: Boolean = true,
    val vision: Boolean = false,
    val nativeWebSearch: Boolean = false,
    val nativeCodeExecution: Boolean = false,
    val jsonMode: Boolean = true,
    val videoGeneration: Boolean = false,
    val contextWindow: Int = 128_000
)

@Serializable
data class ModelInfo(
    val id: String,
    val displayName: String? = null,
    val capabilities: ProviderCapabilities = ProviderCapabilities(),
    val inputPricePer1M: Double = 0.0,
    val outputPricePer1M: Double = 0.0
) {
    fun estimateCostUsd(inTokens: Int, outTokens: Int): Double {
        val inCost = (inTokens.coerceAtLeast(0) / 1_000_000.0) * inputPricePer1M
        val outCost = (outTokens.coerceAtLeast(0) / 1_000_000.0) * outputPricePer1M
        return inCost + outCost
    }
}

enum class MessageRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL
}

sealed interface Part {
    data class Text(val text: String) : Part
    data class Image(val mimeType: String, val base64Data: String, val uri: String? = null) : Part
    data class File(val name: String, val mimeType: String, val contentOrUri: String) : Part
    data class ToolCall(val id: String, val name: String, val argumentsJson: String) : Part
    data class ToolResult(
        val toolCallId: String,
        val name: String,
        val content: String,
        val isError: Boolean = false
    ) : Part
}

data class ChatMessage(
    val role: MessageRole,
    val parts: List<Part>
)

data class ToolSpec(
    val name: String,
    val description: String,
    val jsonSchema: String
)

data class LlmRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val tools: List<ToolSpec> = emptyList(),
    val temperature: Double = 0.4,
    val maxTokens: Int? = null,
    val jsonMode: Boolean = false
)

sealed interface StreamEvent {
    data class TextDelta(val text: String) : StreamEvent
    data class ToolCall(val id: String, val name: String, val argumentsJson: String) : StreamEvent
    data class Usage(
        val inTokens: Int,
        val outTokens: Int,
        val costUsd: Double,
        val estimated: Boolean
    ) : StreamEvent
    data class Done(val finishReason: String? = null) : StreamEvent
    data class Error(
        val message: String,
        val code: Int? = null,
        val retryable: Boolean = false
    ) : StreamEvent
}
