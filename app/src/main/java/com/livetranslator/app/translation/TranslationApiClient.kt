package com.livetranslator.app.translation

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class TranslateAudioRequest(
    val audioBase64: String,
    val mimeType: String = "audio/wav",
    val sourceLanguage: String,
    val targetLanguage: String,
    val previousTranscript: String = ""
)

@Serializable
data class TranslateAudioResponse(
    val hasSpeech: Boolean = false,
    val detectedLanguage: String = "",
    val originalText: String = "",
    val translatedText: String = "",
    val latencyMs: Long = 0L,
    val error: String? = null
)

@Serializable
data class HealthCheckResponse(
    val status: String = "",
    val models: List<String> = emptyList(),
    val geminiConfigured: Boolean = false
)

/**
 * HTTP client connecting LiveTranslator to the secure server-side Gemini translation API.
 *
 * Security model:
 * - No Gemini API key is ever stored in this Android APK.
 * - Audio chunks are sent over HTTPS to POST /api/translate-audio, where the server
 *   runs Gemini audio transcription and translation with server-managed credentials.
 * - See FIREBASE_AI_LOGIC_SETUP.md if you prefer Firebase AI Logic + App Check instead.
 */
class TranslationApiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun translateAudioChunk(
        backendBaseUrl: String,
        wavAudioBytes: ByteArray,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        previousTranscript: String
    ): Result<TranslateAudioResponse> = withContext(Dispatchers.IO) {
        val baseUrl = backendBaseUrl.trim().trimEnd('/')
        if (!baseUrl.startsWith("https://")) {
            return@withContext Result.failure(
                IllegalArgumentException("Backend URL must start with https:// for secure audio transport.")
            )
        }

        val startedAt = System.currentTimeMillis()
        val payload = TranslateAudioRequest(
            audioBase64 = Base64.encodeToString(wavAudioBytes, Base64.NO_WRAP),
            mimeType = "audio/wav",
            sourceLanguage = sourceLanguageCode,
            targetLanguage = targetLanguageCode,
            previousTranscript = previousTranscript
        )

        val request = Request.Builder()
            .url("$baseUrl/api/translate-audio")
            .addHeader("Accept", "application/json")
            .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverError = runCatching {
                        json.decodeFromString<TranslateAudioResponse>(rawBody).error
                    }.getOrNull()
                    return@withContext Result.failure(
                        IOException(
                            serverError ?: "Translation server returned HTTP ${response.code}."
                        )
                    )
                }

                val parsed = json.decodeFromString<TranslateAudioResponse>(rawBody)
                val elapsed = System.currentTimeMillis() - startedAt
                Result.success(
                    parsed.copy(
                        latencyMs = if (parsed.latencyMs > 0L) parsed.latencyMs else elapsed
                    )
                )
            }
        } catch (e: IOException) {
            Result.failure(
                IOException("Network error contacting translation backend: ${e.localizedMessage ?: "offline"}")
            )
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Unexpected error parsing translation response: ${e.localizedMessage}")
            )
        }
    }

    suspend fun checkHealth(backendBaseUrl: String): Result<HealthCheckResponse> =
        withContext(Dispatchers.IO) {
            val baseUrl = backendBaseUrl.trim().trimEnd('/')
            if (!baseUrl.startsWith("https://")) {
                return@withContext Result.failure(
                    IllegalArgumentException("Backend URL must start with https://")
                )
            }

            val request = Request.Builder()
                .url("$baseUrl/api/health")
                .get()
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IOException("Server responded with HTTP ${response.code}")
                        )
                    }
                    Result.success(json.decodeFromString<HealthCheckResponse>(body))
                }
            } catch (e: Exception) {
                Result.failure(IOException("Could not reach backend: ${e.localizedMessage}"))
            }
        }
}
