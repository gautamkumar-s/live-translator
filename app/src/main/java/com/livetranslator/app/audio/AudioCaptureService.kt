package com.livetranslator.app.audio

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.livetranslator.app.MainActivity
import com.livetranslator.app.R
import com.livetranslator.app.data.SubtitleEntry
import com.livetranslator.app.data.TranslationStatus
import com.livetranslator.app.data.TranslatorStateHolder
import com.livetranslator.app.overlay.OverlaySubtitleService
import com.livetranslator.app.translation.SubtitleDeduplicator
import com.livetranslator.app.translation.TranslationApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the active MediaProjection session, captures app playback audio
 * via AudioPlaybackCaptureConfiguration, sends audio chunks to the secure translation backend,
 * and coordinates the floating subtitle overlay lifecycle.
 *
 * Strictly enforces Android 14+ MediaProjection rules:
 * 1. Calls startForeground() with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION before getMediaProjection().
 * 2. Registers a MediaProjection.Callback before starting AudioRecord capture.
 * 3. Never stores or reuses an expired/consumed MediaProjection token across sessions.
 */
class AudioCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.livetranslator.app.action.START_CAPTURE"
        const val ACTION_STOP = "com.livetranslator.app.action.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        private const val NOTIFICATION_CHANNEL_ID = "live_translator_capture_channel"
        private const val NOTIFICATION_ID = 1001

        fun createStartIntent(
            context: Context,
            resultCode: Int,
            projectionData: Intent
        ): Intent = Intent(context, AudioCaptureService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_PROJECTION_DATA, projectionData)
        }

        fun createStopIntent(context: Context): Intent =
            Intent(context, AudioCaptureService::class.java).apply {
                action = ACTION_STOP
            }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val apiClient = TranslationApiClient()
    private val deduplicator = SubtitleDeduplicator()

    private var mediaProjection: MediaProjection? = null
    private var captureJob: Job? = null
    private var translationWorkerJob: Job? = null
    private var audioChunkChannel: Channel<ByteArray>? = null
    private var lastTranscriptContext: String = ""

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // System or user revoked screen/audio capture; stop everything cleanly
            mainHandler.post {
                stopSessionAndSelf(clearError = false)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData = IntentCompat.getParcelableExtra(
                    intent,
                    EXTRA_PROJECTION_DATA,
                    Intent::class.java
                )

                if (resultCode != Activity.RESULT_OK || projectionData == null) {
                    TranslatorStateHolder.setError("MediaProjection permission was not granted.")
                    stopSessionAndSelf(clearError = false)
                    return START_NOT_STICKY
                }

                startCaptureSession(resultCode, projectionData)
            }

            ACTION_STOP -> {
                stopSessionAndSelf(clearError = true)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCaptureSession(resultCode: Int, projectionData: Intent) {
        // Stop any previous job cleanly before initializing a fresh MediaProjection session
        cleanupActiveResources()
        deduplicator.reset()
        lastTranscriptContext = ""
        TranslatorStateHolder.setError(null)
        TranslatorStateHolder.clearSessionSubtitle()

        // Step 1 (Required on Android 14+): Promote to foreground service with mediaProjection type
        // BEFORE calling MediaProjectionManager.getMediaProjection().
        val notification = buildForegroundNotification(
            contentText = getString(R.string.notification_text)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Step 2: Obtain the single-use MediaProjection instance from the fresh Intent
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, projectionData)
        } catch (e: SecurityException) {
            TranslatorStateHolder.setError(
                "MediaProjection session expired or denied. Press Start Translation to grant permission again."
            )
            stopSessionAndSelf(clearError = false)
            return
        }

        if (projection == null) {
            TranslatorStateHolder.setError("Could not initialize MediaProjection session.")
            stopSessionAndSelf(clearError = false)
            return
        }

        // Step 3 (Required on Android 14+): Register callback before starting capture
        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection

        TranslatorStateHolder.setStatus(TranslationStatus.LISTENING, isCapturing = true)

        // Start floating subtitle overlay if user granted SYSTEM_ALERT_WINDOW permission
        startService(OverlaySubtitleService.createShowIntent(this))

        // Bounded conflated-style channel keeps latency low if the network momentarily slows down
        val chunkChannel = Channel<ByteArray>(capacity = 2)
        audioChunkChannel = chunkChannel

        // Worker coroutine that sends audio chunks to the real translation backend
        translationWorkerJob = serviceScope.launch(Dispatchers.IO) {
            for (wavBytes in chunkChannel) {
                val snapshot = TranslatorStateHolder.uiState.value
                TranslatorStateHolder.setStatus(TranslationStatus.TRANSLATING, isCapturing = true)

                val result = apiClient.translateAudioChunk(
                    backendBaseUrl = snapshot.backendUrl,
                    wavAudioBytes = wavBytes,
                    sourceLanguageCode = snapshot.sourceLanguage.code,
                    targetLanguageCode = snapshot.targetLanguage.code,
                    previousTranscript = lastTranscriptContext
                )

                result.onSuccess { response ->
                    if (response.hasSpeech && response.translatedText.isNotBlank()) {
                        val isNew = deduplicator.shouldDisplay(
                            originalText = response.originalText,
                            translatedText = response.translatedText
                        )
                        if (isNew) {
                            lastTranscriptContext = response.originalText.takeLast(140)
                            TranslatorStateHolder.onSubtitleReceived(
                                SubtitleEntry(
                                    id = System.currentTimeMillis(),
                                    originalText = response.originalText,
                                    translatedText = response.translatedText,
                                    detectedLanguage = response.detectedLanguage,
                                    timestampMs = System.currentTimeMillis(),
                                    latencyMs = response.latencyMs
                                )
                            )
                            updateNotificationText(response.translatedText)
                        }
                    }
                }.onFailure { error ->
                    TranslatorStateHolder.setError(
                        error.message ?: "Translation request failed. Check network and backend settings."
                    )
                }

                if (TranslatorStateHolder.uiState.value.isCapturing) {
                    TranslatorStateHolder.setStatus(TranslationStatus.LISTENING, isCapturing = true)
                }
            }
        }

        // Capture coroutine reading playback PCM chunks via AudioPlaybackCaptureConfiguration
        val captureEngine = AudioCaptureEngine(applicationContext, projection)
        captureJob = serviceScope.launch {
            try {
                captureEngine.captureLoop(
                    onAudioChunkReady = { wavBytes ->
                        // Drop oldest queued chunk if backend is busy so subtitles stay real-time
                        if (chunkChannel.trySend(wavBytes).isFailure) {
                            chunkChannel.tryReceive()
                            chunkChannel.trySend(wavBytes)
                        }
                    },
                    onPlaybackSilenceAlert = { warning ->
                        TranslatorStateHolder.setCaptureBlockedWarning(warning)
                    }
                )
            } catch (_: CancellationException) {
                // Normal shutdown
            } catch (e: Exception) {
                TranslatorStateHolder.setError(
                    e.message ?: "Audio capture stopped unexpectedly."
                )
                stopSessionAndSelf(clearError = false)
            }
        }
    }

    private fun stopSessionAndSelf(clearError: Boolean) {
        cleanupActiveResources()
        stopService(OverlaySubtitleService.createHideIntent(this))

        if (clearError) {
            TranslatorStateHolder.setError(null)
        }
        TranslatorStateHolder.setCaptureBlockedWarning(null)
        TranslatorStateHolder.setStatus(TranslationStatus.STOPPED, isCapturing = false)

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupActiveResources() {
        captureJob?.cancel()
        captureJob = null

        audioChunkChannel?.close()
        audioChunkChannel = null

        translationWorkerJob?.cancel()
        translationWorkerJob = null

        mediaProjection?.let { projection ->
            try {
                projection.unregisterCallback(projectionCallback)
                projection.stop()
            } catch (_: Exception) {
                // Ignore if already stopped by system
            }
        }
        mediaProjection = null
    }

    override fun onDestroy() {
        cleanupActiveResources()
        stopService(OverlaySubtitleService.createHideIntent(this))
        TranslatorStateHolder.setStatus(TranslationStatus.STOPPED, isCapturing = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildForegroundNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            createStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_subtitles_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                0,
                getString(R.string.notification_action_stop),
                stopPendingIntent
            )
            .build()
    }

    private fun updateNotificationText(subtitle: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildForegroundNotification(subtitle.take(120)))
    }
}
