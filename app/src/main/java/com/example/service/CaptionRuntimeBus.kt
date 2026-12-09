package com.example.service

import android.content.Context
import com.example.data.AudioSourceMode
import com.example.data.CaptionAppearanceSettings
import com.example.data.CaptionDatabase
import com.example.data.CaptionEngineMode
import com.example.data.CaptionHistoryRepository
import com.example.data.CaptureStatus
import com.example.data.LiveCaptionLine
import com.example.data.SettingsRepository
import com.example.speech.VoskModelManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object CaptionRuntimeBus {

    @Volatile
    private var initialized = false

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var historyRepository: CaptionHistoryRepository
        private set
    lateinit var voskModelManager: VoskModelManager
        private set

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            settingsRepository = SettingsRepository(appCtx)
            historyRepository = CaptionHistoryRepository(
                CaptionDatabase.getInstance(appCtx).captionDao()
            )
            voskModelManager = VoskModelManager(appCtx)
            initialized = true
        }
    }

    private val _captureStatus = MutableStateFlow<CaptureStatus>(CaptureStatus.Idle)
    val captureStatus: StateFlow<CaptureStatus> = _captureStatus.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _activeCaption = MutableStateFlow<LiveCaptionLine?>(null)
    val activeCaption: StateFlow<LiveCaptionLine?> = _activeCaption.asStateFlow()

    private val _recentLines = MutableStateFlow<List<LiveCaptionLine>>(emptyList())
    val recentLines: StateFlow<List<LiveCaptionLine>> = _recentLines.asStateFlow()

    private val _latestSettings = MutableStateFlow(CaptionAppearanceSettings())
    val latestSettings: StateFlow<CaptionAppearanceSettings> = _latestSettings.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(true)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private val _audioDiagnosticWarning = MutableStateFlow<String?>(null)
    val audioDiagnosticWarning: StateFlow<String?> = _audioDiagnosticWarning.asStateFlow()

    private val _isMediaVolumeZero = MutableStateFlow(false)
    val isMediaVolumeZero: StateFlow<Boolean> = _isMediaVolumeZero.asStateFlow()

    private val _aiNotice = MutableStateFlow<String?>(null)
    val aiNotice: StateFlow<String?> = _aiNotice.asStateFlow()

    private val _isAiProcessing = MutableStateFlow(false)
    val isAiProcessing: StateFlow<Boolean> = _isAiProcessing.asStateFlow()

    fun updateStatus(status: CaptureStatus) {
        _captureStatus.value = status
        if (status is CaptureStatus.Idle || status is CaptureStatus.Error) {
            _audioLevel.value = 0f
            _isAiProcessing.value = false
            _audioDiagnosticWarning.value = null
            _isMediaVolumeZero.value = false
            if (status is CaptureStatus.Idle) {
                _aiNotice.value = null
            }
        }
    }

    fun updateAudioLevel(level: Float) {
        _audioLevel.value = level.coerceIn(0f, 1f)
    }

    fun updateSettingsSnapshot(settings: CaptionAppearanceSettings) {
        _latestSettings.value = settings
    }

    fun updateAppForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun updateAudioDiagnostic(warning: String?, isVolumeZero: Boolean = false) {
        _audioDiagnosticWarning.value = warning
        _isMediaVolumeZero.value = isVolumeZero
    }

    fun updateAiNotice(notice: String?) {
        _aiNotice.value = notice
    }

    fun updateAiProcessing(processing: Boolean) {
        _isAiProcessing.value = processing
    }

    fun postPartialCaption(
        detectedLanguage: String,
        originalText: String,
        vietnameseText: String,
        engineTag: String
    ) {
        _activeCaption.value = LiveCaptionLine(
            id = System.currentTimeMillis(),
            timestampMs = System.currentTimeMillis(),
            detectedLanguage = detectedLanguage,
            originalText = originalText,
            vietnameseText = vietnameseText,
            isPartial = true,
            engineTag = engineTag
        )
    }

    fun postFinalCaption(line: LiveCaptionLine) {
        _activeCaption.value = line
        _recentLines.value = (_recentLines.value + line).takeLast(40)
    }

    fun clearLiveCaptions() {
        _activeCaption.value = null
        _recentLines.value = emptyList()
    }

    fun isRunning(): Boolean {
        val st = _captureStatus.value
        return st is CaptureStatus.Listening ||
            st is CaptureStatus.Paused ||
            st is CaptureStatus.Starting
    }

    fun currentEngineOrDefault(): CaptionEngineMode = _latestSettings.value.engineMode

    fun currentSourceOrDefault(): AudioSourceMode = _latestSettings.value.audioSourceMode
}
