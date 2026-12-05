package com.example.overlayai.ai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.overlayai.ai.models.ActionRiskLevel
import com.example.overlayai.ai.models.PendingToolAction
import com.example.overlayai.ai.models.ToolCall
import com.example.overlayai.service.ScreenReaderService
import com.example.overlayai.util.Constants
import com.example.overlayai.util.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class ToolExecutor(private val context: Context) {

    private val appContext = context.applicationContext
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun preparePendingAction(toolCall: ToolCall): PendingToolAction {
        val argsObj: JsonObject = try {
            if (toolCall.function.arguments.isBlank()) {
                buildJsonObject {}
            } else {
                json.parseToJsonElement(toolCall.function.arguments) as? JsonObject
                    ?: buildJsonObject {}
            }
        } catch (_: Exception) {
            buildJsonObject {}
        }

        val name = toolCall.function.name
        return when (name) {
            "get_screen_content" -> PendingToolAction(
                toolCall = toolCall,
                actionName = name,
                title = "Baca Konten Layar",
                description = "Membaca teks dan elemen UI yang sedang tampil di layar.",
                riskLevel = ActionRiskLevel.SAFE,
                argumentsJson = argsObj
            )

            "scroll_screen" -> {
                val direction = argsObj["direction"]?.jsonPrimitive?.contentOrNull ?: "down"
                PendingToolAction(
                    toolCall = toolCall,
                    actionName = name,
                    title = "Gulir Layar ($direction)",
                    description = "Menggulir layar ke arah $direction.",
                    riskLevel = ActionRiskLevel.SAFE,
                    argumentsJson = argsObj
                )
            }

            "click_element" -> {
                val targetText = argsObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val risk = if (containsDangerousKeyword(targetText)) {
                    ActionRiskLevel.DANGEROUS
                } else {
                    ActionRiskLevel.NEEDS_CONFIRM
                }
                PendingToolAction(
                    toolCall = toolCall,
                    actionName = name,
                    title = "Klik Elemen Layar",
                    description = "AI ingin menekan tombol/teks: \"$targetText\"",
                    riskLevel = risk,
                    argumentsJson = argsObj
                )
            }

            "type_text" -> {
                val targetField = argsObj["field_hint"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val inputText = argsObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val combined = "$targetField $inputText"
                val risk = if (containsDangerousKeyword(combined)) {
                    ActionRiskLevel.DANGEROUS
                } else {
                    ActionRiskLevel.NEEDS_CONFIRM
                }
                val fieldLabel = if (targetField.isNotBlank()) " pada \"$targetField\"" else ""
                PendingToolAction(
                    toolCall = toolCall,
                    actionName = name,
                    title = "Ketik Teks ke Input",
                    description = "AI ingin mengetik \"$inputText\"$fieldLabel",
                    riskLevel = risk,
                    argumentsJson = argsObj
                )
            }

            "open_app" -> {
                val appName = argsObj["app_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                PendingToolAction(
                    toolCall = toolCall,
                    actionName = name,
                    title = "Buka Aplikasi",
                    description = "AI ingin membuka aplikasi: \"$appName\"",
                    riskLevel = ActionRiskLevel.NEEDS_CONFIRM,
                    argumentsJson = argsObj
                )
            }

            else -> PendingToolAction(
                toolCall = toolCall,
                actionName = name,
                title = "Aksi Tidak Dikenal ($name)",
                description = "AI meminta menjalankan tool: $name",
                riskLevel = ActionRiskLevel.DANGEROUS,
                argumentsJson = argsObj
            )
        }
    }

    suspend fun execute(action: PendingToolAction): String = withContext(Dispatchers.Main) {
        try {
            when (action.actionName) {
                "get_screen_content" -> {
                    val service = ScreenReaderService.instance
                        ?: return@withContext "Error: Accessibility Service belum aktif. Minta pengguna mengaktifkannya di Settings."
                    val content = service.getScreenContent()
                    if (content.isBlank()) {
                        "Layar kosong atau tidak ada teks yang terbaca."
                    } else {
                        PermissionHelper.sanitizeInput(content, Constants.MAX_SCREEN_CONTENT_LENGTH)
                    }
                }

                "scroll_screen" -> {
                    val service = ScreenReaderService.instance
                        ?: return@withContext "Error: Accessibility Service belum aktif."
                    val direction = action.argumentsJson["direction"]?.jsonPrimitive?.contentOrNull
                        ?: "down"
                    val ok = service.scrollScreen(direction)
                    if (ok) "Berhasil menggulir layar ke arah $direction."
                    else "Gagal menggulir layar (tidak ditemukan kontainer scrollable)."
                }

                "click_element" -> {
                    val service = ScreenReaderService.instance
                        ?: return@withContext "Error: Accessibility Service belum aktif."
                    val targetText = action.argumentsJson["text"]?.jsonPrimitive?.contentOrNull
                        ?.trim().orEmpty()
                    if (targetText.isBlank()) {
                        return@withContext "Error: Parameter 'text' kosong."
                    }
                    val ok = service.clickNodeByText(targetText)
                    if (ok) "Berhasil mengklik elemen \"$targetText\"."
                    else "Elemen dengan teks \"$targetText\" tidak ditemukan atau tidak bisa diklik."
                }

                "type_text" -> {
                    val service = ScreenReaderService.instance
                        ?: return@withContext "Error: Accessibility Service belum aktif."
                    val fieldHint = action.argumentsJson["field_hint"]?.jsonPrimitive?.contentOrNull
                    val textToType = action.argumentsJson["text"]?.jsonPrimitive?.contentOrNull
                        .orEmpty()
                    if (textToType.isBlank()) {
                        return@withContext "Error: Teks yang akan diketik kosong."
                    }
                    val sanitized = PermissionHelper.sanitizeInput(
                        textToType,
                        Constants.MAX_USER_INPUT_LENGTH
                    )
                    val ok = service.setTextToField(fieldHint, sanitized)
                    if (ok) "Berhasil mengetik \"$sanitized\" ke kolom input."
                    else "Kolom input yang sesuai tidak ditemukan di layar."
                }

                "open_app" -> {
                    val appName = action.argumentsJson["app_name"]?.jsonPrimitive?.contentOrNull
                        ?.trim().orEmpty()
                    if (appName.isBlank()) {
                        return@withContext "Error: Nama aplikasi kosong."
                    }
                    launchAppByName(appName)
                }

                else -> "Error: Tool '${action.actionName}' tidak didukung."
            }
        } catch (e: Exception) {
            "Error saat mengeksekusi ${action.actionName}: ${e.localizedMessage ?: "Kesalahan tidak diketahui"}"
        }
    }

    private fun launchAppByName(queryName: String): String {
        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val lowerQuery = queryName.lowercase()
        val matched = resolveInfos.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase()
            val pkg = info.activityInfo.packageName.lowercase()
            label == lowerQuery || label.contains(lowerQuery) || pkg.contains(lowerQuery)
        } ?: return "Aplikasi \"$queryName\" tidak ditemukan di perangkat."

        val launchIntent = pm.getLaunchIntentForPackage(matched.activityInfo.packageName)
            ?: return "Tidak dapat membuka aplikasi \"${matched.loadLabel(pm)}\"."

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(launchIntent)
        return "Berhasil membuka aplikasi ${matched.loadLabel(pm)}."
    }

    private fun containsDangerousKeyword(text: String): Boolean {
        val lower = text.lowercase()
        return Constants.DANGEROUS_KEYWORDS.any { keyword -> lower.contains(keyword) }
    }
}
