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
    fun voskModelLookup_fallsBackToEnglish() {
        assertEquals(VoskLanguageModel.VIETNAMESE_SMALL, VoskLanguageModel.fromId("vn-small"))
        assertEquals(VoskLanguageModel.ENGLISH_SMALL, VoskLanguageModel.fromId("unknown-id"))
    }

    @Test
    fun wavEncoder_downmixesStereo48kToMono16kAndDetectsPeak() {
        // 3 stereo frames at 48kHz -> 1 mono frame at 16kHz (2 bytes)
        // Each frame has L = 2000, R = 4000 -> mono avg = 3000
        val frames = 3
        val stereoPcm = ByteArray(frames * 4)
        for (i in 0 until frames) {
            val base = i * 4
            // 2000 = 0x07D0 (LE: D0, 07)
            stereoPcm[base] = 0xD0.toByte()
            stereoPcm[base + 1] = 0x07.toByte()
            // 4000 = 0x0FA0 (LE: A0, 0F)
            stereoPcm[base + 2] = 0xA0.toByte()
            stereoPcm[base + 3] = 0x0F.toByte()
        }

        val mono16k = WavEncoder.downmixAndResampleTo16kMono(
            inputPcm16 = stereoPcm,
            inputLength = stereoPcm.size,
            inputSampleRate = 48000,
            inputChannels = 2
        )

        assertEquals(2, mono16k.size)
        val peak = WavEncoder.calculatePeakAmplitude(mono16k, mono16k.size)
        assertEquals(3000, peak)
    }

    @Test
    fun wavEncoder_adaptiveGainBoostsQuietSpeechAndIgnoresDigitalSilence() {
        // Digital silence (peak = 2 <= 3) stays untouched
        val silentPcm = byteArrayOf(0x02, 0x00, 0xFE.toByte(), 0xFF.toByte())
        val silentOut = WavEncoder.applyAdaptiveGainIfQuiet(silentPcm, silentPcm.size)
        assertEquals(2, WavEncoder.calculatePeakAmplitude(silentOut, silentOut.size))

        // Quiet speech (sample = 500) is boosted toward ~12000 (24x)
        val quietPcm = byteArrayOf(0xF4.toByte(), 0x01, 0x0C, 0xFE.toByte()) // +500, -500
        val boostedOut = WavEncoder.applyAdaptiveGainIfQuiet(quietPcm, quietPcm.size)
        val boostedPeak = WavEncoder.calculatePeakAmplitude(boostedOut, boostedOut.size)
        assertTrue(boostedPeak >= 11000)
    }
}
