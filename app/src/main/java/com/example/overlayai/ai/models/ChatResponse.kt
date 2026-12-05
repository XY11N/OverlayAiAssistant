package com.example.overlayai.ai.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatCompletionResponse(
    val id: String = "",
    val choices: List<Choice> = emptyList(),
    val error: ApiErrorBody? = null
)

@Serializable
data class Choice(
    val index: Int = 0,
    val message: ChatMessage? = null,
    @SerialName("finish_reason")
    val finishReason: String? = null
)

@Serializable
data class ChatCompletionChunk(
    val id: String = "",
    val choices: List<StreamChoice> = emptyList()
)

@Serializable
data class StreamChoice(
    val index: Int = 0,
    val delta: DeltaMessage = DeltaMessage(),
    @SerialName("finish_reason")
    val finishReason: String? = null
)

@Serializable
data class DeltaMessage(
    val role: String? = null,
    val content: String? = null,
    @SerialName("tool_calls")
    val toolCalls: List<DeltaToolCall>? = null
)

@Serializable
data class DeltaToolCall(
    val index: Int = 0,
    val id: String? = null,
    val type: String? = null,
    val function: DeltaFunctionCall? = null
)

@Serializable
data class DeltaFunctionCall(
    val name: String? = null,
    val arguments: String? = null
)

@Serializable
data class ModelsListResponse(
    val data: List<ModelInfo> = emptyList()
)

@Serializable
data class ModelInfo(
    val id: String = "",
    @SerialName("owned_by")
    val ownedBy: String? = null,
    val active: Boolean? = null
)

@Serializable
data class ApiErrorResponse(
    val error: ApiErrorBody? = null
)

@Serializable
data class ApiErrorBody(
    val message: String = "Unknown API error",
    val type: String? = null,
    val code: String? = null
)
