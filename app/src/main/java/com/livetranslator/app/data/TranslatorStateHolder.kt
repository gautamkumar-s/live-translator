package com.livetranslator.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Thread-safe singleton state holder shared between MainActivity, AudioCaptureService,
 * and OverlaySubtitleService. Holds only immutable UI snapshots—never Android Contexts
 * or MediaProjection tokens.
 */
object TranslatorStateHolder {

    private const val MAX_DEBUG_HISTORY = 30

    private val _uiState = MutableStateFlow(TranslatorUiState())
    val uiState: StateFlow<TranslatorUiState> = _uiState.asStateFlow()

    fun updatePreferences(prefs: PersistedPreferences) {
        _uiState.update { current ->
            current.copy(
                sourceLanguage = SupportedLanguages.findSourceByCode(prefs.sourceLanguageCode),
                targetLanguage = SupportedLanguages.findTargetByCode(prefs.targetLanguageCode),
                subtitleSettings = prefs.subtitleSettings,
                backendUrl = prefs.backendUrl
            )
        }
    }

    fun updatePermissions(
        hasRecordAudio: Boolean,
        hasOverlay: Boolean,
        hasNotification: Boolean
    ) {
        _uiState.update {
            it.copy(
                hasRecordAudioPermission = hasRecordAudio,
                hasOverlayPermission = hasOverlay,
                hasNotificationPermission = hasNotification
            )
        }
    }

    fun setStatus(status: TranslationStatus, isCapturing: Boolean) {
        _uiState.update {
            it.copy(
                status = status,
                isCapturing = isCapturing,
                captureBlockedWarning = if (!isCapturing) null else it.captureBlockedWarning
            )
        }
    }

    fun onSubtitleReceived(entry: SubtitleEntry) {
        _uiState.update { current ->
            val updatedHistory = (listOf(entry) + current.debugHistory).take(MAX_DEBUG_HISTORY)
            current.copy(
                currentSubtitle = entry,
                debugHistory = updatedHistory,
                hasVerifiedBackendResponse = true,
                errorMessage = null,
                captureBlockedWarning = null
            )
        }
    }

    fun setError(message: String?) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun setCaptureBlockedWarning(warning: String?) {
        _uiState.update { it.copy(captureBlockedWarning = warning) }
    }

    fun clearSessionSubtitle() {
        _uiState.update {
            it.copy(
                currentSubtitle = null,
                captureBlockedWarning = null
            )
        }
    }

    fun clearDebugHistory() {
        _uiState.update {
            it.copy(
                currentSubtitle = null,
                debugHistory = emptyList()
            )
        }
    }
}
