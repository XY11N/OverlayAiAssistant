package com.example.overlayai.ui.settings

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.overlayai.ai.AiRepository
import com.example.overlayai.ai.ToolExecutor
import com.example.overlayai.data.SettingsRepository
import com.example.overlayai.service.OverlayService
import com.example.overlayai.service.ScreenReaderService
import com.example.overlayai.util.Constants
import com.example.overlayai.util.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val apiKeyInput: String = "",
    val baseUrlInput: String = Constants.DEFAULT_BASE_URL,
    val modelNameInput: String = Constants.DEFAULT_MODEL,
    val isOverlayEnabled: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasAccessibilityPermission: Boolean = false,
    val isTestingConnection: Boolean = false,
    val isFetchingModels: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val statusBannerMessage: String? = null,
    val isStatusError: Boolean = false
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsRepository = SettingsRepository.getInstance(appContext)
    private val toolExecutor = ToolExecutor(appContext)
    private val aiRepository = AiRepository(settingsRepository, toolExecutor)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        val initial = settingsRepository.getSettings()
        _uiState.update {
            it.copy(
                apiKeyInput = initial.apiKey,
                baseUrlInput = initial.baseUrl,
                modelNameInput = initial.modelName,
                isOverlayEnabled = initial.isOverlayEnabled
            )
        }
        refreshPermissions()

        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { saved ->
                _uiState.update {
                    it.copy(isOverlayEnabled = saved.isOverlayEnabled)
                }
            }
        }
    }

    fun refreshPermissions() {
        val hasOverlay = PermissionHelper.canDrawOverlays(appContext)
        val hasAccessibility = PermissionHelper.isAccessibilityServiceEnabled(
            appContext,
            ScreenReaderService::class.java
        )
        _uiState.update {
            it.copy(
                hasOverlayPermission = hasOverlay,
                hasAccessibilityPermission = hasAccessibility
            )
        }
    }

    fun onApiKeyChanged(value: String) {
        _uiState.update { it.copy(apiKeyInput = value) }
    }

    fun onBaseUrlChanged(value: String) {
        _uiState.update { it.copy(baseUrlInput = value) }
    }

    fun onModelNameChanged(value: String) {
        _uiState.update { it.copy(modelNameInput = value) }
    }

    fun saveSettings() {
        val state = _uiState.value
        settingsRepository.saveApiConfig(
            apiKey = state.apiKeyInput,
            baseUrl = state.baseUrlInput,
            modelName = state.modelNameInput
        )
        val updated = settingsRepository.getSettings()
        _uiState.update {
            it.copy(
                apiKeyInput = updated.apiKey,
                baseUrlInput = updated.baseUrl,
                modelNameInput = updated.modelName,
                statusBannerMessage = "Konfigurasi tersimpan dengan enkripsi.",
                isStatusError = false
            )
        }
    }

    fun fetchActiveModels() {
        saveSettings()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isFetchingModels = true,
                    statusBannerMessage = "Mengambil daftar model aktif dari server API...",
                    isStatusError = false
                )
            }
            val result = aiRepository.fetchAvailableModels()
            result.fold(
                onSuccess = { models ->
                    val currentModel = _uiState.value.modelNameInput
                    val selectedModel = if (models.contains(currentModel)) {
                        currentModel
                    } else {
                        models.firstOrNull { it.contains("llama-3.1-8b", ignoreCase = true) }
                            ?: models.firstOrNull { it.contains("llama", ignoreCase = true) }
                            ?: models.first()
                    }
                    settingsRepository.saveApiConfig(
                        apiKey = _uiState.value.apiKeyInput,
                        baseUrl = _uiState.value.baseUrlInput,
                        modelName = selectedModel
                    )
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            availableModels = models,
                            modelNameInput = selectedModel,
                            statusBannerMessage = "Ditemukan ${models.size} model aktif. Ketuk chip model di bawah untuk memilih.",
                            isStatusError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            statusBannerMessage = err.message ?: "Gagal mengambil daftar model.",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    fun testApiConnection() {
        saveSettings()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingConnection = true,
                    statusBannerMessage = "Menguji koneksi ke API...",
                    isStatusError = false
                )
            }
            val result = aiRepository.testConnection()
            result.fold(
                onSuccess = { msg ->
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            statusBannerMessage = msg,
                            isStatusError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            statusBannerMessage = err.message ?: "Koneksi gagal.",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    fun toggleOverlay(enable: Boolean) {
        refreshPermissions()
        val state = _uiState.value

        if (enable) {
            if (!state.hasOverlayPermission) {
                _uiState.update {
                    it.copy(
                        statusBannerMessage = "Izin 'Display over other apps' wajib diaktifkan dulu.",
                        isStatusError = true
                    )
                }
                PermissionHelper.openOverlayPermissionSettings(appContext)
                return
            }

            saveSettings()
            settingsRepository.setOverlayEnabled(true)

            val startIntent = Intent(appContext, OverlayService::class.java).apply {
                action = Constants.ACTION_START_OVERLAY
            }
            ContextCompat.startForegroundService(appContext, startIntent)

            _uiState.update {
                it.copy(
                    isOverlayEnabled = true,
                    statusBannerMessage = "Floating bubble aktif di layar.",
                    isStatusError = false
                )
            }
        } else {
            settingsRepository.setOverlayEnabled(false)
            val stopIntent = Intent(appContext, OverlayService::class.java).apply {
                action = Constants.ACTION_STOP_OVERLAY
            }
            appContext.startService(stopIntent)

            _uiState.update {
                it.copy(
                    isOverlayEnabled = false,
                    statusBannerMessage = "Floating bubble dimatikan.",
                    isStatusError = false
                )
            }
        }
    }

    fun openOverlayPermission() {
        PermissionHelper.openOverlayPermissionSettings(appContext)
    }

    fun openAccessibilityPermission() {
        PermissionHelper.openAccessibilitySettings(appContext)
    }
}
