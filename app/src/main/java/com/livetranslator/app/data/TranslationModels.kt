package com.livetranslator.app.data

import com.livetranslator.app.BuildConfig

/**
 * Explicit runtime status of the LiveTranslator pipeline.
 */
enum class TranslationStatus(val label: String) {
    READY("Ready"),
    LISTENING("Listening"),
    TRANSLATING("Translating"),
    STOPPED("Stopped")
}

/**
 * Supported language selection option for source or target language pickers.
 */
data class LanguageOption(
    val code: String,
    val displayName: String,
    val nativeName: String
)

object SupportedLanguages {
    val autoDetect = LanguageOption(
        code = "auto",
        displayName = "Auto Detect",
        nativeName = "Detect spoken language"
    )

    val targets: List<LanguageOption> = listOf(
        LanguageOption("hi", "Hindi", "हिन्दी"),
        LanguageOption("en", "English", "English"),
        LanguageOption("es", "Spanish", "Español"),
        LanguageOption("fr", "French", "Français"),
        LanguageOption("de", "German", "Deutsch"),
        LanguageOption("ja", "Japanese", "日本語"),
        LanguageOption("ko", "Korean", "한국어"),
        LanguageOption("pt", "Portuguese", "Português"),
        LanguageOption("ar", "Arabic", "العربية"),
        LanguageOption("zh", "Chinese (Simplified)", "简体中文"),
        LanguageOption("it", "Italian", "Italiano"),
        LanguageOption("ru", "Russian", "Русский"),
        LanguageOption("ta", "Tamil", "தமிழ்"),
        LanguageOption("te", "Telugu", "తెలుగు"),
        LanguageOption("bn", "Bengali", "বাংলা"),
        LanguageOption("mr", "Marathi", "मराठी")
    )

    val sources: List<LanguageOption> = listOf(autoDetect) + targets

    fun findSourceByCode(code: String): LanguageOption =
        sources.firstOrNull { it.code == code } ?: autoDetect

    fun findTargetByCode(code: String): LanguageOption =
        targets.firstOrNull { it.code == code } ?: targets.first()
}

/**
 * Visual customization settings applied to both the in-app preview and the floating overlay.
 */
data class SubtitleSettings(
    val fontSizeSp: Float = 18f,
    val backgroundOpacity: Float = 0.80f,
    val textColorHex: Long = 0xFFFFFFFFL
)

/**
 * A single real speech recognition and translation result returned by the backend.
 */
data class SubtitleEntry(
    val id: Long,
    val originalText: String,
    val translatedText: String,
    val detectedLanguage: String,
    val timestampMs: Long,
    val latencyMs: Long
)

/**
 * Full UI state synchronized across MainActivity, AudioCaptureService, and OverlaySubtitleService.
 */
data class TranslatorUiState(
    val status: TranslationStatus = TranslationStatus.READY,
    val isCapturing: Boolean = false,
    val sourceLanguage: LanguageOption = SupportedLanguages.autoDetect,
    val targetLanguage: LanguageOption = SupportedLanguages.targets.first(), // Hindi default
    val subtitleSettings: SubtitleSettings = SubtitleSettings(),
    val currentSubtitle: SubtitleEntry? = null,
    val debugHistory: List<SubtitleEntry> = emptyList(),
    val backendUrl: String = BuildConfig.TRANSLATION_API_BASE_URL,
    val hasVerifiedBackendResponse: Boolean = false,
    val errorMessage: String? = null,
    val captureBlockedWarning: String? = null,
    val hasRecordAudioPermission: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true
)
