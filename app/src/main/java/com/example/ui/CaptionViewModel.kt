package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AudioSourceMode
import com.example.data.CaptionAppearanceSettings
import com.example.data.CaptionEngineMode
import com.example.data.CaptureStatus
import com.example.data.LiveCaptionLine
import com.example.data.SessionWithSegments
import com.example.data.VoskLanguageModel
import com.example.data.VoskModelStatus
import com.example.service.CaptionCaptureService
import com.example.service.CaptionRuntimeBus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

class CaptionViewModel(application: Application) : AndroidViewModel(application) {

    init {
        CaptionRuntimeBus.ensureInitialized(application)
        viewModelScope.launch {
            CaptionRuntimeBus.voskModelManager.refreshStatusesAsync()
        }
    }

    val settings: StateFlow<CaptionAppearanceSettings> =
        CaptionRuntimeBus.settingsRepository.settingsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = CaptionAppearanceSettings()
        )

    val captureStatus: StateFlow<CaptureStatus> = CaptionRuntimeBus.captureStatus
    val audioLevel: StateFlow<Float> = CaptionRuntimeBus.audioLevel
    val activeCaption: StateFlow<LiveCaptionLine?> = CaptionRuntimeBus.activeCaption
    val recentLines: StateFlow<List<LiveCaptionLine>> = CaptionRuntimeBus.recentLines
    val audioDiagnosticWarning: StateFlow<String?> = CaptionRuntimeBus.audioDiagnosticWarning
    val isMediaVolumeZero: StateFlow<Boolean> = CaptionRuntimeBus.isMediaVolumeZero
    val aiNotice: StateFlow<String?> = CaptionRuntimeBus.aiNotice
    val isAiProcessing: StateFlow<Boolean> = CaptionRuntimeBus.isAiProcessing
    val voskStatuses: StateFlow<Map<String, VoskModelStatus>> =
        CaptionRuntimeBus.voskModelManager.modelStatuses

    val sessions: StateFlow<List<SessionWithSegments>> =
        CaptionRuntimeBus.historyRepository.sessions.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun startSystemAudioCapture(resultCode: Int, resultData: Intent) {
        val ctx = getApplication<Application>()
        val intent = CaptionCaptureService.createStartIntent(
            context = ctx,
            audioSource = AudioSourceMode.SYSTEM_AUDIO,
            resultCode = resultCode,
            resultData = resultData
        )
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun startMicrophoneCapture() {
        val ctx = getApplication<Application>()
        val intent = CaptionCaptureService.createStartIntent(
            context = ctx,
            audioSource = AudioSourceMode.MICROPHONE
        )
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun togglePause() {
        val ctx = getApplication<Application>()
        ctx.startService(CaptionCaptureService.createTogglePauseIntent(ctx))
    }

    fun stopCapture() {
        val ctx = getApplication<Application>()
        ctx.startService(CaptionCaptureService.createStopIntent(ctx))
    }

    fun clearLiveCaptions() {
        CaptionRuntimeBus.clearLiveCaptions()
    }

    fun setMinimumMediaVolume() {
        val ctx = getApplication<Application>()
        val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        runCatching {
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val minSupported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                audioManager.getStreamMinVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(0)
            } else {
                0
            }
            val target = (minSupported + 1).coerceAtLeast(1)
            if (current < target) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
            CaptionRuntimeBus.updateMediaVolumeZero(false)
            CaptionRuntimeBus.updateAudioDiagnosticWarning(null)
        }
    }

    fun updateFontSize(value: Float) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateFontSize(value) }
    }

    fun updateOverlayWidth(value: Float) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateOverlayWidth(value) }
    }

    fun updateMaxLines(value: Int) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateMaxLines(value) }
    }

    fun updateBottomMargin(value: Int) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateBottomMargin(value) }
    }

    fun updateBackgroundOpacity(value: Float) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateBackgroundOpacity(value) }
    }

    fun updateShowOriginalText(show: Boolean) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateShowOriginalText(show) }
    }

    fun updateShowOverlay(show: Boolean) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateShowOverlay(show) }
    }

    fun updateEngineMode(mode: CaptionEngineMode) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateEngineMode(mode) }
    }

    fun updateAudioSourceMode(mode: AudioSourceMode) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateAudioSourceMode(mode) }
    }

    fun selectVoskModel(model: VoskLanguageModel) {
        viewModelScope.launch { CaptionRuntimeBus.settingsRepository.updateVoskModelId(model.id) }
    }

    fun downloadVoskModel(model: VoskLanguageModel) {
        viewModelScope.launch {
            CaptionRuntimeBus.voskModelManager.downloadAndInstall(model)
        }
    }

    fun deleteVoskModel(model: VoskLanguageModel) {
        viewModelScope.launch {
            CaptionRuntimeBus.voskModelManager.deleteModel(model)
        }
    }

    fun resetAppearanceDefaults() {
        viewModelScope.launch {
            CaptionRuntimeBus.settingsRepository.resetAppearanceDefaults()
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            CaptionRuntimeBus.historyRepository.deleteSession(sessionId)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            CaptionRuntimeBus.historyRepository.clearAll()
        }
    }

    fun formatSessionAsSrt(session: SessionWithSegments): String {
        val segments = session.segments.sortedBy { it.timestampMs }
        if (segments.isEmpty()) return ""
        val baseTime = segments.first().timestampMs
        return buildString {
            segments.forEachIndexed { idx, seg ->
                val startOffset = (seg.timestampMs - baseTime).coerceAtLeast(0L)
                val nextOffset = if (idx + 1 < segments.size) {
                    (segments[idx + 1].timestampMs - baseTime).coerceAtLeast(startOffset + 1500L)
                } else {
                    startOffset + 3000L
                }
                appendLine(idx + 1)
                appendLine("${formatSrtTime(startOffset)} --> ${formatSrtTime(nextOffset)}")
                appendLine(seg.vietnameseText)
                if (seg.originalText.isNotBlank() && !seg.originalText.equals(seg.vietnameseText, true)) {
                    appendLine("(${seg.originalText})")
                }
                appendLine()
            }
        }
    }

    fun formatSessionAsPlainText(session: SessionWithSegments): String {
        return session.segments
            .sortedBy { it.timestampMs }
            .joinToString("\n") { seg ->
                if (seg.originalText.isNotBlank() && !seg.originalText.equals(seg.vietnameseText, true)) {
                    "${seg.vietnameseText}\n[${seg.detectedLanguage}] ${seg.originalText}"
                } else {
                    seg.vietnameseText
                }
            }
    }

    private fun formatSrtTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val millis = ms % 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }
}
