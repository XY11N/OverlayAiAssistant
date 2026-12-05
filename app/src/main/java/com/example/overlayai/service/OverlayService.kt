package com.example.overlayai.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.overlayai.MainActivity
import com.example.overlayai.R
import com.example.overlayai.ai.AiRepository
import com.example.overlayai.ai.ToolExecutor
import com.example.overlayai.ai.models.ActionRiskLevel
import com.example.overlayai.ai.models.AiStreamEvent
import com.example.overlayai.ai.models.ChatMessage
import com.example.overlayai.ai.models.PendingToolAction
import com.example.overlayai.data.SettingsRepository
import com.example.overlayai.ui.overlay.BubbleView
import com.example.overlayai.ui.overlay.ChatPanelView
import com.example.overlayai.ui.overlay.ConfirmDialogView
import com.example.overlayai.util.Constants
import com.example.overlayai.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var toolExecutor: ToolExecutor
    private lateinit var aiRepository: AiRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeChatJob: Job? = null

    private var bubbleView: BubbleView? = null
    private var chatPanelView: ChatPanelView? = null
    private var confirmDialogView: ConfirmDialogView? = null

    private val conversationHistory = mutableListOf<ChatMessage>()
    private val json = Json { encodeDefaults = true }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        settingsRepository = SettingsRepository.getInstance(this)
        toolExecutor = ToolExecutor(this)
        aiRepository = AiRepository(settingsRepository, toolExecutor)

        createNotificationChannel()
        startForeground(Constants.NOTIFICATION_ID, buildPersistentNotification())

        if (PermissionHelper.canDrawOverlays(this)) {
            showBubble()
            settingsRepository.setOverlayEnabled(true)
        } else {
            settingsRepository.setOverlayEnabled(false)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            Constants.ACTION_STOP_OVERLAY -> {
                settingsRepository.setOverlayEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }

            Constants.ACTION_START_OVERLAY, null -> {
                if (!PermissionHelper.canDrawOverlays(this)) {
                    settingsRepository.setOverlayEnabled(false)
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (bubbleView == null && chatPanelView == null) {
                    showBubble()
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        activeChatJob?.cancel()
        removeConfirmDialog()
        removeChatPanel()
        removeBubble()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun showBubble() {
        if (bubbleView != null) return
        val bubble = BubbleView(
            context = this,
            windowManager = windowManager,
            onBubbleClick = {
                removeBubble()
                showChatPanel()
            }
        )
        try {
            windowManager.addView(bubble, bubble.layoutParams)
            bubbleView = bubble
        } catch (_: Exception) {
        }
    }

    private fun removeBubble() {
        bubbleView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
    }

    private fun showChatPanel() {
        if (chatPanelView != null) return
        val panel = ChatPanelView(
            context = this,
            onSendMessage = { text, includeScreen ->
                handleUserPrompt(text, includeScreen)
            },
            onReadScreenClick = {
                handleReadScreenAction()
            },
            onCloseClick = {
                activeChatJob?.cancel()
                removeConfirmDialog()
                removeChatPanel()
                showBubble()
            }
        )
        try {
            windowManager.addView(panel, panel.layoutParams)
            chatPanelView = panel
        } catch (_: Exception) {
        }
    }

    private fun removeChatPanel() {
        chatPanelView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        chatPanelView = null
    }

    private fun showConfirmDialog(action: PendingToolAction, onResult: (Boolean) -> Unit) {
        removeConfirmDialog()
        val dialog = ConfirmDialogView(
            context = this,
            action = action,
            onDecision = { approved ->
                removeConfirmDialog()
                onResult(approved)
            }
        )
        try {
            windowManager.addView(dialog, dialog.layoutParams)
            confirmDialogView = dialog
        } catch (_: Exception) {
            onResult(false)
        }
    }

    private fun removeConfirmDialog() {
        confirmDialogView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        confirmDialogView = null
    }

    private fun handleReadScreenAction() {
        val panel = chatPanelView ?: return
        val reader = ScreenReaderService.instance
        if (reader == null) {
            panel.appendErrorMessage("Accessibility Service belum aktif. Aktifkan di aplikasi Overlay AI Assistant.")
            return
        }

        val screenText = reader.getScreenContent()
        if (screenText.isBlank()) {
            panel.appendSystemMessage("Tidak ada teks yang terbaca di layar saat ini.")
            return
        }

        val preview = screenText.lineSequence().take(3).joinToString(" | ")
        panel.appendUserMessage("📄 Baca Layar:\n$preview...")

        val promptWithContext = """
            Berikut adalah konten layar aktif saat ini:
            ---
            $screenText
            ---
            Ringkas isi layar ini secara singkat dan tanyakan bantuan apa yang diperlukan.
        """.trimIndent()

        startAiConversationTurn(promptWithContext, stepCount = 0)
    }

    private fun handleUserPrompt(rawInput: String, includeScreen: Boolean) {
        val panel = chatPanelView ?: return
        val sanitizedUserText = PermissionHelper.sanitizeInput(
            rawInput,
            Constants.MAX_USER_INPUT_LENGTH
        )
        if (sanitizedUserText.isBlank()) return

        panel.appendUserMessage(sanitizedUserText)

        val finalPrompt = if (includeScreen) {
            val screenText = ScreenReaderService.instance?.getScreenContent().orEmpty()
            if (screenText.isNotBlank()) {
                "Konteks layar saat ini:\n$screenText\n\nPerintah pengguna: $sanitizedUserText"
            } else {
                sanitizedUserText
            }
        } else {
            sanitizedUserText
        }

        startAiConversationTurn(finalPrompt, stepCount = 0)
    }

    private fun startAiConversationTurn(userMessageText: String?, stepCount: Int) {
        val panel = chatPanelView ?: return

        if (stepCount >= Constants.MAX_TOOL_STEPS) {
            panel.setLoadingState(false)
            panel.appendSystemMessage("Batas langkah otomatis tercapai.")
            return
        }

        if (userMessageText != null) {
            conversationHistory.add(ChatMessage(role = "user", content = userMessageText))
            trimConversationHistory()
        }

        activeChatJob?.cancel()
        activeChatJob = serviceScope.launch {
            panel.setLoadingState(true, "AI sedang berpikir...")
            panel.startAiStreamingMessage()

            var pendingToolAction: PendingToolAction? = null

            aiRepository.streamChat(conversationHistory.toList()).collect { event ->
                when (event) {
                    is AiStreamEvent.Token -> {
                        panel.appendAiToken(event.text)
                    }

                    is AiStreamEvent.Completed -> {
                        panel.finishAiStreamingMessage()
                        panel.setLoadingState(false)
                        if (event.fullText.isNotBlank()) {
                            conversationHistory.add(
                                ChatMessage(role = "assistant", content = event.fullText)
                            )
                            trimConversationHistory()
                        }
                    }

                    is AiStreamEvent.ToolCallRequest -> {
                        panel.finishAiStreamingMessage()
                        pendingToolAction = event.pendingAction
                    }

                    is AiStreamEvent.Error -> {
                        panel.finishAiStreamingMessage()
                        panel.setLoadingState(false)
                        panel.appendErrorMessage(event.message)
                    }
                }
            }

            val action = pendingToolAction ?: return@launch

            // Simpan pesan assistant yang memanggil tool ke riwayat percakapan
            conversationHistory.add(
                ChatMessage(
                    role = "assistant",
                    content = null,
                    toolCalls = listOf(action.toolCall)
                )
            )

            if (action.riskLevel == ActionRiskLevel.SAFE) {
                panel.setLoadingState(true, "Menjalankan: ${action.title}...")
                panel.appendSystemMessage("⚙ ${action.title}")
                val toolOutput = toolExecutor.execute(action)
                appendToolResultAndContinue(action, toolOutput, stepCount + 1)
            } else {
                panel.setLoadingState(true, "Menunggu konfirmasi pengguna...")
                showConfirmDialog(action) { approved ->
                    serviceScope.launch {
                        if (approved) {
                            panel.setLoadingState(true, "Mengeksekusi: ${action.title}...")
                            panel.appendSystemMessage("✅ Disetujui: ${action.title}")
                            val toolOutput = toolExecutor.execute(action)
                            appendToolResultAndContinue(action, toolOutput, stepCount + 1)
                        } else {
                            panel.appendSystemMessage("❌ Dibatalkan pengguna: ${action.title}")
                            appendToolResultAndContinue(
                                action,
                                "Pengguna menolak atau membatalkan eksekusi aksi ini.",
                                stepCount + 1
                            )
                        }
                    }
                }
            }
        }
    }

    private fun appendToolResultAndContinue(
        action: PendingToolAction,
        resultContent: String,
        nextStep: Int
    ) {
        conversationHistory.add(
            ChatMessage(
                role = "tool",
                toolCallId = action.toolCall.id,
                name = action.actionName,
                content = resultContent
            )
        )
        trimConversationHistory()
        startAiConversationTurn(userMessageText = null, stepCount = nextStep)
    }

    private fun trimConversationHistory() {
        while (conversationHistory.size > 20) {
            conversationHistory.removeAt(0)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                Constants.NOTIFICATION_CHANNEL_ID,
                Constants.NOTIFICATION_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga floating bubble AI tetap aktif di atas layar"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildPersistentNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, OverlayService::class.java).apply {
            action = Constants.ACTION_STOP_OVERLAY
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, Constants.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Floating bubble aktif. Ketuk untuk pengaturan.")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Matikan Overlay",
                stopPendingIntent
            )
            .build()
    }
}
