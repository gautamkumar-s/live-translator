package com.livetranslator.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Captures internal playback audio from other Android apps (YouTube, Reels, browsers, etc.)
 * using Android 10+ AudioPlaybackCaptureConfiguration and AudioRecord.
 *
 * Audio is buffered strictly in memory as short chunks (1.4s - 3.2s) for low-latency
 * speech recognition and is never written to disk or captured from the microphone.
 */
class AudioCaptureEngine(
    private val context: Context,
    private val mediaProjection: MediaProjection
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNELS = 1
        private const val BYTES_PER_SAMPLE = 2
        private const val BYTES_PER_SECOND = SAMPLE_RATE * CHANNELS * BYTES_PER_SAMPLE // 32,000 B/s

        // Chunking tuned for low-latency subtitle updates while preserving complete phrases
        private const val MIN_SPEECH_CHUNK_BYTES = (BYTES_PER_SECOND * 1.4).toInt()
        private const val MAX_SPEECH_CHUNK_BYTES = (BYTES_PER_SECOND * 3.2).toInt()
        private const val SILENCE_THRESHOLD_DB = -46.0
        private const val TRAILING_SILENCE_MS = 450L
        private const val BLOCKED_SILENCE_ALERT_MS = 8_000L
    }

    /**
     * Runs the capture loop on Dispatchers.IO until cancelled or the MediaProjection stops.
     *
     * @param onAudioChunkReady Invoked with a complete WAV byte array containing detected speech.
     * @param onPlaybackSilenceAlert Invoked if playback capture yields only digital silence
     *   for an extended period (indicating either muted playback or a DRM/capture-blocked app).
     */
    @SuppressLint("MissingPermission")
    suspend fun captureLoop(
        onAudioChunkReady: suspend (ByteArray) -> Unit,
        onPlaybackSilenceAlert: (String?) -> Unit
    ) = withContext(Dispatchers.IO) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            throw SecurityException("RECORD_AUDIO permission is required to capture playback audio.")
        }

        // Configure playback capture for media, games, and generic app audio—never microphone input
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(BYTES_PER_SECOND / 5)

        val audioRecord = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBufferSize * 2)
            .setAudioPlaybackCaptureConfig(captureConfig)
            .build()

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            throw IllegalStateException("AudioRecord failed to initialize for playback capture.")
        }

        val readBuffer = ByteArray(minBufferSize)
        val chunkStream = ByteArrayOutputStream(MAX_SPEECH_CHUNK_BYTES)

        var speechDetectedInChunk = false
        var silenceAccumulatedMs = 0L
        var consecutiveDigitalSilenceMs = 0L
        var silenceWarningShown = false

        try {
            audioRecord.startRecording()

            while (currentCoroutineContext().isActive) {
                val bytesRead = audioRecord.read(readBuffer, 0, readBuffer.size)
                if (bytesRead <= 0) continue

                val bufferDurationMs = (bytesRead.toLong() * 1000L) / BYTES_PER_SECOND
                val isDigitalZero = WavEncoder.isAllDigitalSilence(readBuffer, bytesRead)
                val rmsDb = if (isDigitalZero) Double.NEGATIVE_INFINITY else WavEncoder.calculateRmsDb(readBuffer, bytesRead)
                val isSpeechFrame = rmsDb > SILENCE_THRESHOLD_DB

                if (isDigitalZero) {
                    consecutiveDigitalSilenceMs += bufferDurationMs
                    if (consecutiveDigitalSilenceMs >= BLOCKED_SILENCE_ALERT_MS && !silenceWarningShown) {
                        silenceWarningShown = true
                        onPlaybackSilenceAlert(
                            "No capturable audio detected. Make sure a video is playing with volume up. " +
                                "Some apps (such as DRM-protected streaming apps) block Android playback audio capture."
                        )
                    }
                } else {
                    consecutiveDigitalSilenceMs = 0L
                    if (silenceWarningShown) {
                        silenceWarningShown = false
                        onPlaybackSilenceAlert(null)
                    }
                }

                if (isSpeechFrame) {
                    speechDetectedInChunk = true
                    silenceAccumulatedMs = 0L
                    chunkStream.write(readBuffer, 0, bytesRead)
                } else if (speechDetectedInChunk) {
                    // Keep short pauses inside a sentence, then flush once a pause settles
                    chunkStream.write(readBuffer, 0, bytesRead)
                    silenceAccumulatedMs += bufferDurationMs
                }

                val currentSize = chunkStream.size()
                val shouldFlushOnPause = speechDetectedInChunk &&
                    currentSize >= MIN_SPEECH_CHUNK_BYTES &&
                    silenceAccumulatedMs >= TRAILING_SILENCE_MS
                val shouldFlushOnMaxLength = speechDetectedInChunk &&
                    currentSize >= MAX_SPEECH_CHUNK_BYTES

                if (shouldFlushOnPause || shouldFlushOnMaxLength) {
                    val wavBytes = WavEncoder.encodePcm16ToWav(
                        pcmBytes = chunkStream.toByteArray(),
                        sampleRate = SAMPLE_RATE,
                        channels = CHANNELS
                    )
                    chunkStream.reset()
                    speechDetectedInChunk = false
                    silenceAccumulatedMs = 0L

                    onAudioChunkReady(wavBytes)
                }
            }
        } finally {
            try {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            } catch (_: IllegalStateException) {
                // AudioRecord already stopped
            }
            audioRecord.release()
        }
    }
}
