package com.example.audio

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

object WavEncoder {
    private const val SAMPLE_RATE = 16000
    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16

    class AdaptiveGainState(
        var currentGain: Float = 1f
    )

    fun wrapPcm16MonoAsWav(pcmBytes: ByteArray): ByteArray {
        val totalAudioLen = pcmBytes.size
        val totalDataLen = totalAudioLen + 36
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8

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
        writeIntLE(header, 16, 16) // PCM chunk size
        writeShortLE(header, 20, 1) // PCM format
        writeShortLE(header, 22, CHANNELS)
        writeIntLE(header, 24, SAMPLE_RATE)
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
     * Converts incoming 16-bit PCM (mono or stereo, any sample rate such as 48000 / 44100 / 16000)
     * into 16kHz 16-bit mono PCM expected by Vosk and Gemini WAV inference.
     */
    fun downmixAndResampleTo16kMono(
        srcBytes: ByteArray,
        byteCount: Int,
        sampleRateHz: Int,
        channelCount: Int
    ): ByteArray {
        val safeChannels = channelCount.coerceIn(1, 2)
        val frameBytes = 2 * safeChannels
        val frameCount = (byteCount.coerceAtMost(srcBytes.size)) / frameBytes
        if (frameCount <= 0) return ByteArray(0)

        val mono = FloatArray(frameCount)
        for (f in 0 until frameCount) {
            val base = f * frameBytes
            val left = readSampleLE(srcBytes, base).toFloat()
            mono[f] = if (safeChannels == 2) {
                val right = readSampleLE(srcBytes, base + 2).toFloat()
                (left + right) * 0.5f
            } else {
                left
            }
        }

        val safeRate = sampleRateHz.coerceAtLeast(8000)
        if (safeRate == SAMPLE_RATE) {
            val out = ByteArray(frameCount * 2)
            for (i in 0 until frameCount) {
                writeSampleLE(out, i * 2, mono[i].roundToInt().coerceIn(-32768, 32767))
            }
            return out
        }

        val outFrames = ((frameCount.toLong() * SAMPLE_RATE) / safeRate).toInt().coerceAtLeast(1)
        val out = ByteArray(outFrames * 2)
        val ratio = safeRate.toDouble() / SAMPLE_RATE.toDouble()

        for (i in 0 until outFrames) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, frameCount - 1)
            val idx1 = (idx0 + 1).coerceAtMost(frameCount - 1)
            val frac = (srcPos - idx0).toFloat()
            val interpolated = mono[idx0] + (mono[idx1] - mono[idx0]) * frac
            writeSampleLE(out, i * 2, interpolated.roundToInt().coerceIn(-32768, 32767))
        }
        return out
    }

    fun calculatePeakAmplitude(pcmBytes: ByteArray, length: Int): Int {
        val safeLen = length.coerceAtMost(pcmBytes.size)
        var peak = 0
        var i = 0
        while (i + 1 < safeLen) {
            val sample = abs(readSampleLE(pcmBytes, i).toInt())
            if (sample > peak) peak = sample
            i += 2
        }
        return peak
    }

    /**
     * Smoothly amplifies ultra-quiet speech signals up to 80x while leaving digital zero
     * and tiny dither noise (peak <= 6) untouched, preventing chunk-by-chunk gain pumping.
     */
    fun applyAdaptiveGainIfQuiet(
        pcmBytes: ByteArray,
        length: Int,
        state: AdaptiveGainState = AdaptiveGainState()
    ): ByteArray {
        val safeLen = length.coerceAtMost(pcmBytes.size)
        val peak = calculatePeakAmplitude(pcmBytes, safeLen)
        if (peak <= 6) {
            state.currentGain = (state.currentGain * 0.85f).coerceAtLeast(1f)
            return if (safeLen == pcmBytes.size) pcmBytes else pcmBytes.copyOf(safeLen)
        }

        val targetGain = if (peak >= 12000) {
            1f
        } else {
            (16000f / peak.toFloat()).coerceIn(1f, 80f)
        }

        // Fast attack to avoid clipping, gentle release to keep word envelopes smooth
        val smoothedGain = if (targetGain < state.currentGain) {
            state.currentGain * 0.35f + targetGain * 0.65f
        } else {
            state.currentGain * 0.65f + targetGain * 0.35f
        }.coerceIn(1f, 80f)
        state.currentGain = smoothedGain

        if (smoothedGain <= 1.05f) {
            return if (safeLen == pcmBytes.size) pcmBytes else pcmBytes.copyOf(safeLen)
        }

        val out = ByteArray(safeLen)
        var i = 0
        while (i + 1 < safeLen) {
            val amplified = (readSampleLE(pcmBytes, i).toFloat() * smoothedGain)
                .roundToInt()
                .coerceIn(-32768, 32767)
            writeSampleLE(out, i, amplified)
            i += 2
        }
        return out
    }

    fun calculateNormalizedRms(pcmBytes: ByteArray, length: Int): Float {
        val safeLen = length.coerceAtMost(pcmBytes.size)
        if (safeLen < 2) return 0f
        var sumSquares = 0.0
        var sampleCount = 0
        var i = 0
        while (i + 1 < safeLen) {
            val sample = readSampleLE(pcmBytes, i).toDouble()
            sumSquares += sample * sample
            sampleCount++
            i += 2
        }
        if (sampleCount == 0) return 0f
        val rms = sqrt(sumSquares / sampleCount) / 32768.0
        return (rms * 6.5).toFloat().coerceIn(0f, 1f)
    }

    private fun readSampleLE(buf: ByteArray, offset: Int): Short {
        val low = buf[offset].toInt() and 0xFF
        val high = buf[offset + 1].toInt()
        return ((high shl 8) or low).toShort()
    }

    private fun writeSampleLE(buf: ByteArray, offset: Int, sample: Int) {
        buf[offset] = (sample and 0xFF).toByte()
        buf[offset + 1] = ((sample shr 8) and 0xFF).toByte()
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
