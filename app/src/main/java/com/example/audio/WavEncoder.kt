package com.example.audio

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.sqrt

object WavEncoder {
    private const val TARGET_SAMPLE_RATE = 16000
    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16

    fun wrapPcm16MonoAsWav(pcmBytes: ByteArray): ByteArray {
        val totalAudioLen = pcmBytes.size
        val totalDataLen = totalAudioLen + 36
        val byteRate = TARGET_SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8

        val out = ByteArrayOutputStream(44 + totalAudioLen)
        val header = ByteArray(44)

        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalDataLen)
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16)
        writeShortLE(header, 20, 1)
        writeShortLE(header, 22, CHANNELS)
        writeIntLE(header, 24, TARGET_SAMPLE_RATE)
        writeIntLE(header, 28, byteRate)
        writeShortLE(header, 32, CHANNELS * BITS_PER_SAMPLE / 8)
        writeShortLE(header, 34, BITS_PER_SAMPLE)
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, totalAudioLen)

        out.write(header)
        out.write(pcmBytes)
        return out.toByteArray()
    }

    /**
     * Downmixes stereo/mono 16-bit PCM to mono and resamples cleanly to 16kHz PCM16 little-endian.
     */
    fun downmixAndResampleTo16kMono(
        inputPcm16: ByteArray,
        inputLength: Int,
        inputSampleRate: Int,
        inputChannels: Int
    ): ByteArray {
        val safeChannels = inputChannels.coerceIn(1, 2)
        val bytesPerFrame = safeChannels * 2
        val frameCount = inputLength / bytesPerFrame
        if (frameCount <= 0) return ByteArray(0)

        if (safeChannels == 1 && inputSampleRate == TARGET_SAMPLE_RATE) {
            return inputPcm16.copyOf(frameCount * 2)
        }

        val monoSamples = ShortArray(frameCount)
        if (safeChannels == 1) {
            for (i in 0 until frameCount) {
                monoSamples[i] = readShortLE(inputPcm16, i * 2)
            }
        } else {
            for (i in 0 until frameCount) {
                val base = i * 4
                val left = readShortLE(inputPcm16, base).toInt()
                val right = readShortLE(inputPcm16, base + 2).toInt()
                monoSamples[i] = ((left + right) / 2).toShort()
            }
        }

        val resampled: ShortArray = when (inputSampleRate) {
            TARGET_SAMPLE_RATE -> monoSamples
            48000 -> {
                val outCount = frameCount / 3
                ShortArray(outCount) { idx ->
                    val base = idx * 3
                    val avg = (monoSamples[base].toInt() +
                        monoSamples[base + 1].toInt() +
                        monoSamples[base + 2].toInt()) / 3
                    avg.toShort()
                }
            }
            else -> {
                val ratio = inputSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                val outCount = (frameCount / ratio).toInt().coerceAtLeast(1)
                ShortArray(outCount) { outIdx ->
                    val srcPos = outIdx * ratio
                    val idx0 = srcPos.toInt().coerceIn(0, frameCount - 1)
                    val idx1 = (idx0 + 1).coerceIn(0, frameCount - 1)
                    val frac = srcPos - idx0
                    val interpolated = monoSamples[idx0] * (1.0 - frac) + monoSamples[idx1] * frac
                    interpolated.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }

        val outBytes = ByteArray(resampled.size * 2)
        for (i in resampled.indices) {
            val s = resampled[i].toInt()
            outBytes[i * 2] = (s and 0xFF).toByte()
            outBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return outBytes
    }

    fun calculateNormalizedRms(pcmBytes: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSquares = 0.0
        var sampleCount = 0
        var i = 0
        while (i + 1 < length) {
            val sample = readShortLE(pcmBytes, i).toDouble()
            sumSquares += sample * sample
            sampleCount++
            i += 2
        }
        if (sampleCount == 0) return 0f
        val rms = sqrt(sumSquares / sampleCount) / 32768.0
        return (rms * 6.5).toFloat().coerceIn(0f, 1f)
    }

    fun calculatePeakAmplitude(pcmBytes: ByteArray, length: Int): Int {
        var peak = 0
        var i = 0
        while (i + 1 < length) {
            val v = abs(readShortLE(pcmBytes, i).toInt())
            if (v > peak) peak = v
            i += 2
        }
        return peak
    }

    /**
     * Boosts ultra-quiet non-zero audio (e.g. low media volume) up to 24x while leaving
     * digital silence (peak <= 3) untouched so OS-muted noise is not amplified.
     */
    fun applyAdaptiveGainIfQuiet(pcmBytes: ByteArray, length: Int = pcmBytes.size): ByteArray {
        val validBytes = (length / 2) * 2
        if (validBytes <= 0) return ByteArray(0)
        val peak = calculatePeakAmplitude(pcmBytes, validBytes)
        if (peak < 4 || peak >= 9000) {
            return pcmBytes.copyOf(validBytes)
        }
        val gain = (12000f / peak.toFloat()).coerceIn(1f, 24f)
        val out = ByteArray(validBytes)
        var i = 0
        while (i + 1 < validBytes) {
            val sample = readShortLE(pcmBytes, i).toInt()
            val amplified = (sample * gain).toInt().coerceIn(-32767, 32767)
            out[i] = (amplified and 0xFF).toByte()
            out[i + 1] = ((amplified shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun readShortLE(buf: ByteArray, offset: Int): Short {
        val low = buf[offset].toInt() and 0xFF
        val high = buf[offset + 1].toInt()
        return ((high shl 8) or low).toShort()
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
