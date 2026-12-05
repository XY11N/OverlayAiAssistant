package com.example.overlayai.data.models

import com.example.overlayai.util.Constants

data class AppSettings(
    val apiKey: String = "",
    val baseUrl: String = Constants.DEFAULT_BASE_URL,
    val modelName: String = Constants.DEFAULT_MODEL,
    val isOverlayEnabled: Boolean = false
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && modelName.isNotBlank()
}
