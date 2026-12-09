package com.example.speech

import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

private const val TAG = "VoskEngine"

data class VoskRecognitionEvent(
    val text: String,
    val isFinal: Boolean
)

class VoskEngine(modelPath: String) {
    private val model: Model = Model(modelPath)
    private val recognizer: Recognizer = Recognizer(model, 16000.0f)

    @Volatile
    private var closed = false

    fun processAudio(pcmBytes: ByteArray, length: Int): VoskRecognitionEvent? {
        if (closed || length <= 0) return null
        return try {
            val isUtteranceFinal = recognizer.acceptWaveForm(pcmBytes, length)
            if (isUtteranceFinal) {
                val jsonText = recognizer.result
                val text = parseField(jsonText, "text")
                if (text.isNotBlank()) VoskRecognitionEvent(text = text, isFinal = true) else null
            } else {
                val partialJson = recognizer.partialResult
                val partial = parseField(partialJson, "partial")
                if (partial.isNotBlank()) VoskRecognitionEvent(text = partial, isFinal = false) else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Vosk processAudio error", e)
            null
        }
    }

    fun flushFinal(): String? {
        if (closed) return null
        return try {
            val text = parseField(recognizer.finalResult, "text")
            text.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            Log.e(TAG, "Vosk flushFinal error", e)
            null
        }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { recognizer.close() }
        runCatching { model.close() }
    }

    private fun parseField(jsonString: String, field: String): String {
        if (jsonString.isBlank()) return ""
        return runCatching {
            JSONObject(jsonString).optString(field, "").trim()
        }.getOrDefault("")
    }
}
