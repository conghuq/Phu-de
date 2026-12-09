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
}
