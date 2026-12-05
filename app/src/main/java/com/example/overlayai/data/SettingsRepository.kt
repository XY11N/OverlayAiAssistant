package com.example.overlayai.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.overlayai.data.models.AppSettings
import com.example.overlayai.util.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            appContext,
            Constants.PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val _settingsFlow = MutableStateFlow(loadFromPrefs())
    val settingsFlow: StateFlow<AppSettings> = _settingsFlow.asStateFlow()

    fun getSettings(): AppSettings = _settingsFlow.value

    fun saveApiConfig(apiKey: String, baseUrl: String, modelName: String) {
        val normalizedUrl = normalizeBaseUrl(baseUrl)
        val cleanModel = modelName.trim().ifEmpty { Constants.DEFAULT_MODEL }
        val cleanKey = apiKey.trim()

        prefs.edit()
            .putString(Constants.KEY_API_KEY, cleanKey)
            .putString(Constants.KEY_BASE_URL, normalizedUrl)
            .putString(Constants.KEY_MODEL_NAME, cleanModel)
            .apply()

        _settingsFlow.value = _settingsFlow.value.copy(
            apiKey = cleanKey,
            baseUrl = normalizedUrl,
            modelName = cleanModel
        )
    }

    fun setOverlayEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(Constants.KEY_OVERLAY_ENABLED, enabled)
            .apply()

        _settingsFlow.value = _settingsFlow.value.copy(isOverlayEnabled = enabled)
    }

    private fun loadFromPrefs(): AppSettings {
        val apiKey = prefs.getString(Constants.KEY_API_KEY, "") ?: ""
        val baseUrl = prefs.getString(Constants.KEY_BASE_URL, Constants.DEFAULT_BASE_URL)
            ?: Constants.DEFAULT_BASE_URL
        val modelName = prefs.getString(Constants.KEY_MODEL_NAME, Constants.DEFAULT_MODEL)
            ?: Constants.DEFAULT_MODEL
        val isOverlayEnabled = prefs.getBoolean(Constants.KEY_OVERLAY_ENABLED, false)

        return AppSettings(
            apiKey = apiKey,
            baseUrl = normalizeBaseUrl(baseUrl),
            modelName = modelName,
            isOverlayEnabled = isOverlayEnabled
        )
    }

    private fun normalizeBaseUrl(url: String): String {
        val trimmed = url.trim().ifEmpty { Constants.DEFAULT_BASE_URL }
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    companion object {
        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SettingsRepository(context).also { instance = it }
            }
        }
    }
}
