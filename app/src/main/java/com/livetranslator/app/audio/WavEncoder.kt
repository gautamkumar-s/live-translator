package com.livetranslator.app.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Utility for encoding raw 16-bit mono PCM audio frames into a standard RIFF/WAVE payload
 * and measuring RMS loudness for silence and DRM/protected-audio detection.
 */
object WavEncoder {

    /**
     * Wraps raw 16-bit little-endian PCM bytes in a 44-byte WAV header.
     */
    fun encodePcm16ToWav(
        pcmBytes: ByteArray,
        sampleRate: Int = 16_000,
        channels: Int = 1
    ): ByteArray {
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = pcmBytes.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            // RIFF chunk descriptor
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))

            // fmt sub-chunk
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM sub-chunk size
            putShort(1) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())

            // data sub-chunk
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        return ByteArrayOutputStream(44 + dataSize).use { out ->
            out.write(header)
            out.write(pcmBytes)
            out.toByteArray()
        }
    }

    /**
     * Computes RMS loudness in decibels relative to full scale (dBFS) for a 16-bit PCM buffer.
     * Pure digital silence (all zero samples) returns Double.NEGATIVE_INFINITY.
     */
    fun calculateRmsDb(pcmBytes: ByteArray, length: Int = pcmBytes.size): Double {
        if (length < 2) return Double.NEGATIVE_INFINITY
        var sumSquares = 0.0
        val sampleCount = length / 2
        var i = 0
        while (i + 1 < length) {
            val low = pcmBytes[i].toInt() and 0xFF
            val high = pcmBytes[i + 1].toInt()
            val sample = (high shl 8) or low
            val normalized = sample / 32768.0
            sumSquares += normalized * normalized
            i += 2
        }
        val rms = sqrt(sumSquares / sampleCount)
        return if (rms <= 1e-7) Double.NEGATIVE_INFINITY else 20.0 * log10(rms)
    }

    /**
     * Returns true when every PCM byte in the buffer is zero, which occurs either during
     * complete silence or when the source app blocks AudioPlaybackCapture (e.g., DRM streams).
     */
    fun isAllDigitalSilence(pcmBytes: ByteArray, length: Int = pcmBytes.size): Boolean {
        for (i in 0 until length) {
            if (pcmBytes[i] != 0.toByte()) return false
        }
        return true
    }
}
