package com.example

import com.example.audio.WavEncoder
import com.example.data.VoskLanguageModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun wavEncoder_writesValidRiffHeader() {
        val pcm = ByteArray(320) { 0 }
        val wav = WavEncoder.wrapPcm16MonoAsWav(pcm)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals('R'.code.toByte(), wav[0])
        assertEquals('I'.code.toByte(), wav[1])
        assertEquals('F'.code.toByte(), wav[2])
        assertEquals('F'.code.toByte(), wav[3])
        assertEquals('W'.code.toByte(), wav[8])
        assertEquals('A'.code.toByte(), wav[9])
        assertEquals('V'.code.toByte(), wav[10])
        assertEquals('E'.code.toByte(), wav[11])
    }

    @Test
    fun wavEncoder_rmsDistinguishesSilenceFromSpeech() {
        val silence = ByteArray(320) { 0 }
        val loud = ByteArray(320) { index ->
            if (index % 2 == 0) 0x00 else 0x30
        }
        assertEquals(0f, WavEncoder.calculateNormalizedRms(silence, silence.size), 0.0001f)
        assertTrue(WavEncoder.calculateNormalizedRms(loud, loud.size) > 0.1f)
    }

    @Test
    fun wavEncoder_downmixAndResample_48kStereoTo16kMono() {
        val frames48k = 4800 // 100ms at 48kHz
        val stereo = ByteArray(frames48k * 4)
        for (f in 0 until frames48k) {
            val base = f * 4
            // Left = +1000, Right = +3000 -> Mono = +2000
            stereo[base] = (1000 and 0xFF).toByte()
            stereo[base + 1] = ((1000 shr 8) and 0xFF).toByte()
            stereo[base + 2] = (3000 and 0xFF).toByte()
            stereo[base + 3] = ((3000 shr 8) and 0xFF).toByte()
        }
        val mono16k = WavEncoder.downmixAndResampleTo16kMono(stereo, stereo.size, 48000, 2)
        // 100ms at 16kHz mono = 1600 frames = 3200 bytes
        assertEquals(3200, mono16k.size)
        val firstSample = ((mono16k[1].toInt() shl 8) or (mono16k[0].toInt() and 0xFF)).toShort().toInt()
        assertTrue(firstSample in 1995..2005)
    }

    @Test
    fun wavEncoder_adaptiveGainBoostsQuietSignalAndIgnoresDigitalZero() {
        val state = WavEncoder.AdaptiveGainState()
        val zero = ByteArray(320) { 0 }
        val boostedZero = WavEncoder.applyAdaptiveGainIfQuiet(zero, zero.size, state)
        assertEquals(0, WavEncoder.calculatePeakAmplitude(boostedZero, boostedZero.size))

        val quiet = ByteArray(320)
        for (i in quiet.indices step 2) {
            quiet[i] = 40
            quiet[i + 1] = 0
        }
        var latest = quiet
        repeat(4) {
            latest = WavEncoder.applyAdaptiveGainIfQuiet(quiet, quiet.size, state)
        }
        val newPeak = WavEncoder.calculatePeakAmplitude(latest, latest.size)
        assertTrue(newPeak >= 2000)
    }

    @Test
    fun voskModelLookup_fallsBackToEnglish() {
        assertEquals(VoskLanguageModel.VIETNAMESE_SMALL, VoskLanguageModel.fromId("vn-small"))
        assertEquals(VoskLanguageModel.ENGLISH_SMALL, VoskLanguageModel.fromId("unknown-id"))
    }
}
