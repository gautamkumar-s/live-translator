package com.livetranslator.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.livetranslator.app.data.LanguageOption
import com.livetranslator.app.data.SettingsRepository
import com.livetranslator.app.data.TranslatorStateHolder
import com.livetranslator.app.data.TranslatorUiState
import com.livetranslator.app.translation.TranslationApiClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BackendCheckState(
    val isChecking: Boolean = false,
    val message: String? = null,
    val isSuccess: Boolean = false
)

/**
 * Coordinates user preferences (DataStore), live capture/translation state, and backend
 * health checks for HomeScreen and SettingsScreen.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application.applicationContext)
    private val apiClient = TranslationApiClient()

    val uiState: StateFlow<TranslatorUiState> = TranslatorStateHolder.uiState

    private val _backendCheckState = MutableStateFlow(BackendCheckState())
    val backendCheckState: StateFlow<BackendCheckState> = _backendCheckState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.preferencesFlow.collect { prefs ->
                TranslatorStateHolder.updatePreferences(prefs)
            }
        }
    }

    fun selectSourceLanguage(language: LanguageOption) {
        viewModelScope.launch {
            settingsRepository.saveSourceLanguage(language.code)
        }
    }

    fun selectTargetLanguage(language: LanguageOption) {
        viewModelScope.launch {
            settingsRepository.saveTargetLanguage(language.code)
        }
    }

    fun updateFontSize(fontSizeSp: Float) {
        viewModelScope.launch {
            settingsRepository.saveFontSize(fontSizeSp)
        }
    }

    fun updateBackgroundOpacity(opacity: Float) {
        viewModelScope.launch {
            settingsRepository.saveBackgroundOpacity(opacity)
        }
    }

    fun updateTextColor(colorHex: Long) {
        viewModelScope.launch {
            settingsRepository.saveTextColor(colorHex)
        }
    }

    fun updateBackendUrl(url: String) {
        viewModelScope.launch {
            settingsRepository.saveBackendUrl(url)
            _backendCheckState.value = BackendCheckState()
        }
    }

    fun testBackendConnection() {
        val currentUrl = uiState.value.backendUrl
        viewModelScope.launch {
            _backendCheckState.value = BackendCheckState(
                isChecking = true,
                message = "Contacting translation backend..."
            )
            val result = apiClient.checkHealth(currentUrl)
            result.onSuccess { health ->
                if (health.geminiConfigured) {
                    _backendCheckState.value = BackendCheckState(
                        isChecking = false,
                        isSuccess = true,
                        message = "Connected (${health.models.joinToString(" + ")})"
                    )
                } else {
                    _backendCheckState.value = BackendCheckState(
                        isChecking = false,
                        isSuccess = false,
                        message = "Backend reached, but GEMINI_API_KEY is not configured on the server."
                    )
                }
            }.onFailure { err ->
                _backendCheckState.value = BackendCheckState(
                    isChecking = false,
                    isSuccess = false,
                    message = err.message ?: "Unable to connect to backend."
                )
            }
        }
    }

    fun dismissError() {
        TranslatorStateHolder.setError(null)
    }

    fun clearHistory() {
        TranslatorStateHolder.clearDebugHistory()
    }
}
