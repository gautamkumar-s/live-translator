package com.livetranslator.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.livetranslator.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.liveTranslatorDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "live_translator_preferences"
)

data class PersistedPreferences(
    val sourceLanguageCode: String,
    val targetLanguageCode: String,
    val subtitleSettings: SubtitleSettings,
    val backendUrl: String
)

/**
 * Persists subtitle visual preferences, selected languages, and backend URL using Jetpack DataStore.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val BG_OPACITY = floatPreferencesKey("bg_opacity")
        val TEXT_COLOR_HEX = longPreferencesKey("text_color_hex")
        val BACKEND_URL = stringPreferencesKey("backend_url")
    }

    val preferencesFlow: Flow<PersistedPreferences> =
        context.liveTranslatorDataStore.data.map { prefs ->
            PersistedPreferences(
                sourceLanguageCode = prefs[Keys.SOURCE_LANG] ?: SupportedLanguages.autoDetect.code,
                targetLanguageCode = prefs[Keys.TARGET_LANG] ?: "hi",
                subtitleSettings = SubtitleSettings(
                    fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 18f).coerceIn(14f, 32f),
                    backgroundOpacity = (prefs[Keys.BG_OPACITY] ?: 0.80f).coerceIn(0.20f, 1.0f),
                    textColorHex = prefs[Keys.TEXT_COLOR_HEX] ?: 0xFFFFFFFFL
                ),
                backendUrl = prefs[Keys.BACKEND_URL]?.takeIf { it.isNotBlank() }
                    ?: BuildConfig.TRANSLATION_API_BASE_URL
            )
        }

    suspend fun saveSourceLanguage(code: String) {
        context.liveTranslatorDataStore.edit { it[Keys.SOURCE_LANG] = code }
    }

    suspend fun saveTargetLanguage(code: String) {
        context.liveTranslatorDataStore.edit { it[Keys.TARGET_LANG] = code }
    }

    suspend fun saveFontSize(fontSizeSp: Float) {
        context.liveTranslatorDataStore.edit { it[Keys.FONT_SIZE_SP] = fontSizeSp.coerceIn(14f, 32f) }
    }

    suspend fun saveBackgroundOpacity(opacity: Float) {
        context.liveTranslatorDataStore.edit { it[Keys.BG_OPACITY] = opacity.coerceIn(0.20f, 1.0f) }
    }

    suspend fun saveTextColor(colorHex: Long) {
        context.liveTranslatorDataStore.edit { it[Keys.TEXT_COLOR_HEX] = colorHex }
    }

    suspend fun saveBackendUrl(url: String) {
        val cleaned = url.trim().trimEnd('/')
        context.liveTranslatorDataStore.edit {
            if (cleaned.isBlank()) {
                it.remove(Keys.BACKEND_URL)
            } else {
                it[Keys.BACKEND_URL] = cleaned
            }
        }
    }
}
