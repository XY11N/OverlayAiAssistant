package com.example.overlayai.ai.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class ToolCall(
    val id: String = "",
    val type: String = "function",
    val function: FunctionCall
)

@Serializable
data class FunctionCall(
    val name: String = "",
    val arguments: String = ""
)

enum class ActionRiskLevel(val label: String) {
    SAFE("AMAN"),
    NEEDS_CONFIRM("PERLU KONFIRMASI"),
    DANGEROUS("AKSI BERBAHAYA")
}

data class PendingToolAction(
    val toolCall: ToolCall,
    val actionName: String,
    val title: String,
    val description: String,
    val riskLevel: ActionRiskLevel,
    val argumentsJson: JsonObject
)

sealed class AiStreamEvent {
    data class Token(val text: String) : AiStreamEvent()
    data class ToolCallRequest(val pendingAction: PendingToolAction) : AiStreamEvent()
    data class Completed(val fullText: String) : AiStreamEvent()
    data class Error(val message: String) : AiStreamEvent()
}
