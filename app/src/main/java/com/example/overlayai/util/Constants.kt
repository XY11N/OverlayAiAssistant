package com.example.overlayai.util

object Constants {
    const val DEFAULT_BASE_URL = "https://api.openai.com/v1/"
    const val DEFAULT_MODEL = "gpt-4o-mini"

    const val MAX_SCREEN_CONTENT_LENGTH = 4000
    const val MAX_USER_INPUT_LENGTH = 2000
    const val MAX_TOOL_STEPS = 5

    // Notification
    const val NOTIFICATION_CHANNEL_ID = "overlay_ai_service_channel"
    const val NOTIFICATION_CHANNEL_NAME = "Overlay AI Assistant"
    const val NOTIFICATION_ID = 1001

    // Service Actions
    const val ACTION_START_OVERLAY = "com.example.overlayai.ACTION_START_OVERLAY"
    const val ACTION_STOP_OVERLAY = "com.example.overlayai.ACTION_STOP_OVERLAY"

    // Encrypted SharedPreferences Keys
    const val PREFS_FILE_NAME = "overlay_ai_secure_prefs"
    const val KEY_API_KEY = "api_key"
    const val KEY_BASE_URL = "base_url"
    const val KEY_MODEL_NAME = "model_name"
    const val KEY_OVERLAY_ENABLED = "overlay_enabled"

    // Kata kunci pemicu klasifikasi DANGEROUS
    val DANGEROUS_KEYWORDS = listOf(
        "kirim", "send", "hapus", "delete", "remove",
        "bayar", "pay", "transfer", "checkout", "beli",
        "buy", "konfirmasi", "confirm", "submit", "post",
        "unggah", "upload", "blokir", "block", "keluar", "logout"
    )
}
