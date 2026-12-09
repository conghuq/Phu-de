package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.captionSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "caption_appearance_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val OVERLAY_WIDTH_FRACTION = floatPreferencesKey("overlay_width_fraction")
        val MAX_LINES = intPreferencesKey("max_lines")
        val BOTTOM_MARGIN_DP = intPreferencesKey("bottom_margin_dp")
        val BACKGROUND_OPACITY = floatPreferencesKey("background_opacity")
        val SHOW_ORIGINAL_TEXT = booleanPreferencesKey("show_original_text")
        val SHOW_OVERLAY = booleanPreferencesKey("show_overlay")
        val ENGINE_MODE = stringPreferencesKey("engine_mode")
        val AUDIO_SOURCE_MODE = stringPreferencesKey("audio_source_mode")
        val VOSK_MODEL_ID = stringPreferencesKey("vosk_model_id")
    }

    val settingsFlow: Flow<CaptionAppearanceSettings> =
        context.captionSettingsDataStore.data.map { prefs ->
            CaptionAppearanceSettings(
                fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 18f).coerceIn(14f, 30f),
                overlayWidthFraction = (prefs[Keys.OVERLAY_WIDTH_FRACTION] ?: 0.92f).coerceIn(0.70f, 0.98f),
                maxLines = (prefs[Keys.MAX_LINES] ?: 3).coerceIn(2, 5),
                bottomMarginDp = (prefs[Keys.BOTTOM_MARGIN_DP] ?: 44).coerceIn(12, 180),
                backgroundOpacity = (prefs[Keys.BACKGROUND_OPACITY] ?: 0.84f).coerceIn(0.35f, 0.95f),
                showOriginalText = prefs[Keys.SHOW_ORIGINAL_TEXT] ?: true,
                showOverlay = prefs[Keys.SHOW_OVERLAY] ?: true,
                engineMode = prefs[Keys.ENGINE_MODE]?.let { raw ->
                    runCatching { CaptionEngineMode.valueOf(raw) }.getOrNull()
                } ?: CaptionEngineMode.HYBRID_VOSK_GEMINI,
                audioSourceMode = prefs[Keys.AUDIO_SOURCE_MODE]?.let { raw ->
                    runCatching { AudioSourceMode.valueOf(raw) }.getOrNull()
                } ?: AudioSourceMode.SYSTEM_AUDIO,
                voskModelId = prefs[Keys.VOSK_MODEL_ID] ?: VoskLanguageModel.ENGLISH_SMALL.id
            )
        }

    suspend fun updateFontSize(fontSizeSp: Float) {
        context.captionSettingsDataStore.edit { it[Keys.FONT_SIZE_SP] = fontSizeSp.coerceIn(14f, 30f) }
    }

    suspend fun updateOverlayWidth(fraction: Float) {
        context.captionSettingsDataStore.edit {
            it[Keys.OVERLAY_WIDTH_FRACTION] = fraction.coerceIn(0.70f, 0.98f)
        }
    }

    suspend fun updateMaxLines(maxLines: Int) {
        context.captionSettingsDataStore.edit { it[Keys.MAX_LINES] = maxLines.coerceIn(2, 5) }
    }

    suspend fun updateBottomMargin(marginDp: Int) {
        context.captionSettingsDataStore.edit { it[Keys.BOTTOM_MARGIN_DP] = marginDp.coerceIn(12, 180) }
    }

    suspend fun updateBackgroundOpacity(opacity: Float) {
        context.captionSettingsDataStore.edit {
            it[Keys.BACKGROUND_OPACITY] = opacity.coerceIn(0.35f, 0.95f)
        }
    }

    suspend fun updateShowOriginalText(show: Boolean) {
        context.captionSettingsDataStore.edit { it[Keys.SHOW_ORIGINAL_TEXT] = show }
    }

    suspend fun updateShowOverlay(show: Boolean) {
        context.captionSettingsDataStore.edit { it[Keys.SHOW_OVERLAY] = show }
    }

    suspend fun updateEngineMode(mode: CaptionEngineMode) {
        context.captionSettingsDataStore.edit { it[Keys.ENGINE_MODE] = mode.name }
    }

    suspend fun updateAudioSourceMode(mode: AudioSourceMode) {
        context.captionSettingsDataStore.edit { it[Keys.AUDIO_SOURCE_MODE] = mode.name }
    }

    suspend fun updateVoskModelId(modelId: String) {
        context.captionSettingsDataStore.edit { it[Keys.VOSK_MODEL_ID] = modelId }
    }

    suspend fun resetAppearanceDefaults() {
        context.captionSettingsDataStore.edit { prefs ->
            prefs[Keys.FONT_SIZE_SP] = 18f
            prefs[Keys.OVERLAY_WIDTH_FRACTION] = 0.92f
            prefs[Keys.MAX_LINES] = 3
            prefs[Keys.BOTTOM_MARGIN_DP] = 44
            prefs[Keys.BACKGROUND_OPACITY] = 0.84f
            prefs[Keys.SHOW_ORIGINAL_TEXT] = true
            prefs[Keys.SHOW_OVERLAY] = true
        }
    }
}
