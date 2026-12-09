package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiCaptionEngine"
private const val PRIMARY_TIMEOUT_MS = 12_000L
private const val FALLBACK_TIMEOUT_MS = 20_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class CaptionInferenceResult(
    val isSpeech: Boolean,
    val detectedLanguage: String,
    val originalText: String,
    val vietnameseText: String
)

class GeminiCaptionEngine {

    private val captionSchema = Schema.obj(
        properties = mapOf(
            "isSpeech" to Schema.boolean(
                description = "true if clear human speech is present; false if silence, music-only, or unintelligible noise"
            ),
            "detectedLanguage" to Schema.string(
                description = "Short uppercase ISO language code of the spoken audio, e.g. EN, VI, JA, KO, ZH, FR"
            ),
            "originalText" to Schema.string(
                description = "Accurate verbatim transcription in the original spoken language with proper punctuation and capitalization"
            ),
            "vietnameseText" to Schema.string(
                description = "Natural, accurate Vietnamese translation with proper punctuation. If the audio is already Vietnamese, return the properly punctuated Vietnamese transcription"
            )
        )
    )

    private fun captionGenerationConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = captionSchema
        maxOutputTokens = 4096
        temperature = 0.2f
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            "You are a broadcast-grade real-time subtitle engine. " +
                "Transcribe spoken audio accurately with natural punctuation and capitalization, " +
                "auto-detect the spoken language, and translate smoothly into natural Vietnamese. " +
                "If the audio contains only background music, sound effects, or silence, set isSpeech=false and empty strings."
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = captionGenerationConfig(level),
            systemInstruction = systemPrompt
        )

    // Prioritize gemini-3.5-flash-lite with MINIMAL thinking for sub-2s live subtitle latency,
    // failing over to gemini-4-hydrogen with LOW thinking on transient errors or timeouts.
    private val primaryModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun transcribeAndTranslateWav(
        wavBytes: ByteArray,
        recentContext: List<String>
    ): CaptionInferenceResult {
        val contextHint = if (recentContext.isNotEmpty()) {
            "Previous subtitle context (for continuity only, do NOT repeat it):\n" +
                recentContext.takeLast(2).joinToString("\n")
        } else {
            "No previous context."
        }

        val prompt = content(role = "user") {
            inlineData(wavBytes, "audio/wav")
            text(
                "$contextHint\n\n" +
                    "Transcribe ONLY the new speech in this audio clip accurately with punctuation, " +
                    "detect its language code, and provide a natural Vietnamese translation."
            )
        }

        return executeStructuredInference(prompt)
    }

    suspend fun refineAndTranslateText(
        rawTranscript: String,
        sourceLangHint: String,
        recentContext: List<String>
    ): CaptionInferenceResult {
        val contextHint = if (recentContext.isNotEmpty()) {
            "Previous lines:\n${recentContext.takeLast(2).joinToString("\n")}\n\n"
        } else {
            ""
        }

        val prompt = content(role = "user") {
            text(
                "${contextHint}Raw offline speech recognition text ($sourceLangHint): \"$rawTranscript\"\n" +
                    "Add natural punctuation and capitalization to originalText, and translate smoothly into Vietnamese in vietnameseText."
            )
        }

        return executeStructuredInference(prompt)
    }

    private suspend fun executeStructuredInference(prompt: Content): CaptionInferenceResult {
        val jsonString = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val text = chunk.text
                if (!text.isNullOrEmpty()) {
                    buffer.append(text)
                }
            }
            buffer.toString()
        }.trim()

        if (jsonString.isBlank()) {
            throw IllegalStateException("Mô hình AI trả về phản hồi trống.")
        }

        val startIdx = jsonString.indexOf('{')
        val endIdx = jsonString.lastIndexOf('}')
        val normalizedJson = if (startIdx >= 0 && endIdx > startIdx) {
            jsonString.substring(startIdx, endIdx + 1)
        } else {
            jsonString
        }

        val json = JSONObject(normalizedJson)
        val isSpeech = json.optBoolean("isSpeech", true)
        val detectedLanguage = json.optString("detectedLanguage", "AUTO").trim().uppercase()
        val originalText = json.optString("originalText", "").trim()
        val vietnameseText = json.optString("vietnameseText", "").trim()

        return CaptionInferenceResult(
            isSpeech = isSpeech && (originalText.isNotBlank() || vietnameseText.isNotBlank()),
            detectedLanguage = detectedLanguage.ifBlank { "AUTO" },
            originalText = originalText,
            vietnameseText = vietnameseText.ifBlank { originalText }
        )
    }
}
