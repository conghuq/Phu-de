package com.example.service

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.GeminiCaptionEngine
import com.example.audio.WavEncoder
import com.example.data.AudioSourceMode
import com.example.data.CaptionAppearanceSettings
import com.example.data.CaptionEngineMode
import com.example.data.CaptureStatus
import com.example.data.LiveCaptionLine
import com.example.data.VoskLanguageModel
import com.example.overlay.BottomSubtitleOverlayManager
import com.example.speech.VoskEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "CaptionCaptureService"
private const val NOTIFICATION_CHANNEL_ID = "caption_capture_channel"
private const val NOTIFICATION_ID = 4201
private const val SAMPLE_RATE_HZ = 16000
private const val READ_BUFFER_BYTES = 3200 // 100ms at 16kHz 16-bit mono
private const val VAD_RMS_THRESHOLD = 0.032f
private const val VAD_HANGOVER_MS = 420L
private const val VAD_MIN_SPEECH_MS = 750L
private const val VAD_MAX_SEGMENT_MS = 4000L

class CaptionCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val geminiEngine = GeminiCaptionEngine()

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var audioRecord: AudioRecord? = null
    private var voskEngine: VoskEngine? = null
    private var captureJob: Job? = null
    private var inferenceJob: Job? = null
    private var settingsJob: Job? = null

    private var overlayManager: BottomSubtitleOverlayManager? = null

    @Volatile
    private var isPaused = false

    @Volatile
    private var activeSessionId: Long? = null

    private val recentContext = ArrayDeque<String>(4)
    private val speechSegmentChannel = Channel<PendingInference>(capacity = 3)

    private sealed interface PendingInference {
        data class AudioWav(val wavBytes: ByteArray) : PendingInference
        data class RawText(val text: String, val langHint: String) : PendingInference
    }

    override fun onCreate() {
        super.onCreate()
        CaptionRuntimeBus.ensureInitialized(applicationContext)
        createNotificationChannel()
        overlayManager = BottomSubtitleOverlayManager(
            context = this,
            onTogglePause = { togglePause() },
            onClearCaptions = { CaptionRuntimeBus.clearLiveCaptions() },
            onHideOverlay = {
                serviceScope.launch {
                    CaptionRuntimeBus.settingsRepository.updateShowOverlay(false)
                }
            },
            onDragOffsetChanged = { newMarginDp ->
                serviceScope.launch {
                    CaptionRuntimeBus.settingsRepository.updateBottomMargin(newMarginDp)
                }
            }
        )
        observeSettings()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCaptureAndSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                togglePause()
                return START_STICKY
            }
            ACTION_START -> {
                val sourceName = intent.getStringExtra(EXTRA_AUDIO_SOURCE)
                val audioSource = sourceName?.let {
                    runCatching { AudioSourceMode.valueOf(it) }.getOrNull()
                } ?: CaptionRuntimeBus.currentSourceOrDefault()

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)

                startForegroundWithType(audioSource, paused = false)
                serviceScope.launch {
                    startCapturePipeline(audioSource, resultCode, resultData)
                }
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun observeSettings() {
        settingsJob?.cancel()
        settingsJob = serviceScope.launch {
            CaptionRuntimeBus.settingsRepository.settingsFlow.collectLatest { settings ->
                CaptionRuntimeBus.updateSettingsSnapshot(settings)
                withContext(Dispatchers.Main) {
                    val manager = overlayManager ?: return@withContext
                    if (CaptionRuntimeBus.isRunning() && settings.showOverlay && manager.canDrawOverlays()) {
                        manager.show(settings.bottomMarginDp)
                    } else {
                        manager.hide()
                    }
                }
            }
        }
    }

    private fun startForegroundWithType(audioSource: AudioSourceMode, paused: Boolean) {
        val notification = buildNotification(paused)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fgsType = if (audioSource == AudioSourceMode.SYSTEM_AUDIO) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private suspend fun startCapturePipeline(
        audioSource: AudioSourceMode,
        resultCode: Int,
        resultData: Intent?
    ) {
        stopCaptureResourcesOnly()
        isPaused = false
        CaptionRuntimeBus.updateStatus(CaptureStatus.Starting)

        val settings = CaptionRuntimeBus.latestSettings.value
        val engineMode = settings.engineMode

        try {
            // Prepare Vosk if Offline or Hybrid mode is selected
            if (engineMode == CaptionEngineMode.OFFLINE_VOSK || engineMode == CaptionEngineMode.HYBRID_VOSK_GEMINI) {
                val modelEnum = VoskLanguageModel.fromId(settings.voskModelId)
                val modelDir = CaptionRuntimeBus.voskModelManager.resolveModelDir(modelEnum)
                    ?: throw IllegalStateException(
                        "Chưa tải mô hình ${modelEnum.displayName}. Vui lòng tải trong Cài đặt hoặc chọn Cloud AI (Gemini)."
                    )
                voskEngine = withContext(Dispatchers.IO) {
                    VoskEngine(modelDir.absolutePath)
                }
            }

            // Initialize AudioRecord
            val record = buildAudioRecord(audioSource, resultCode, resultData)
            audioRecord = record

            val timeLabel = SimpleDateFormat("HH:mm • dd/MM", Locale.getDefault()).format(Date())
            activeSessionId = CaptionRuntimeBus.historyRepository.createSession(
                title = "Phiên phụ đề $timeLabel",
                engineMode = engineMode,
                sourceMode = audioSource
            )

            withContext(Dispatchers.Main) {
                val latest = CaptionRuntimeBus.latestSettings.value
                if (latest.showOverlay && overlayManager?.canDrawOverlays() == true) {
                    overlayManager?.show(latest.bottomMarginDp)
                }
            }

            record.startRecording()
            CaptionRuntimeBus.updateStatus(CaptureStatus.Listening(engineMode, audioSource))

            startInferenceWorker(engineMode)
            startAudioReadLoop(record, engineMode, settings)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission error starting capture", e)
            CaptionRuntimeBus.updateStatus(
                CaptureStatus.Error("Thiếu quyền thu âm hoặc quyền MediaProjection của hệ thống.")
            )
            stopSelfCleanlyOnError()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start capture pipeline", e)
            CaptionRuntimeBus.updateStatus(
                CaptureStatus.Error(e.localizedMessage ?: "Không thể khởi động bộ thu âm thanh.")
            )
            stopSelfCleanlyOnError()
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecord(
        audioSource: AudioSourceMode,
        resultCode: Int,
        resultData: Intent?
    ): AudioRecord {
        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(READ_BUFFER_BYTES * 2)

        return if (audioSource == AudioSourceMode.SYSTEM_AUDIO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                throw UnsupportedOperationException("Thu âm thanh hệ thống yêu cầu Android 10 trở lên.")
            }
            if (resultCode != Activity.RESULT_OK || resultData == null) {
                throw IllegalStateException("Chưa có quyền ghi âm thanh hệ thống (MediaProjection).")
            }
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = projectionManager.getMediaProjection(resultCode, resultData)
                ?: throw IllegalStateException("Không thể khởi tạo MediaProjection.")

            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.i(TAG, "MediaProjection stopped by system")
                    stopCaptureAndSelf()
                }
            }
            projection.registerCallback(cb, Handler(Looper.getMainLooper()))
            mediaProjection = projection
            projectionCallback = cb

            val playbackConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(playbackConfig)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBuf * 2)
                .build()
        } else {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBuf * 2)
                .build()
        }.also { record ->
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                throw IllegalStateException("AudioRecord không thể khởi tạo trên thiết bị này.")
            }
        }
    }

    private fun startAudioReadLoop(
        record: AudioRecord,
        engineMode: CaptionEngineMode,
        initialSettings: CaptionAppearanceSettings
    ) {
        captureJob?.cancel()
        captureJob = serviceScope.launch(Dispatchers.IO) {
            val buffer = ByteArray(READ_BUFFER_BYTES)
            val vadBuffer = ByteArrayOutputStream()
            val preRoll = ByteArrayOutputStream()
            var isSpeaking = false
            var speechStartMs = 0L
            var lastVoiceMs = 0L

            val selectedVoskModel = VoskLanguageModel.fromId(initialSettings.voskModelId)

            while (isActive) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue

                if (isPaused) {
                    CaptionRuntimeBus.updateAudioLevel(0f)
                    vadBuffer.reset()
                    isSpeaking = false
                    continue
                }

                val rms = WavEncoder.calculateNormalizedRms(buffer, read)
                CaptionRuntimeBus.updateAudioLevel(rms)

                when (engineMode) {
                    CaptionEngineMode.OFFLINE_VOSK,
                    CaptionEngineMode.HYBRID_VOSK_GEMINI -> {
                        val event = voskEngine?.processAudio(buffer, read)
                        if (event != null) {
                            if (event.isFinal) {
                                if (engineMode == CaptionEngineMode.OFFLINE_VOSK) {
                                    emitFinalLine(
                                        detectedLanguage = selectedVoskModel.languageCode,
                                        originalText = event.text,
                                        vietnameseText = event.text,
                                        engineTag = "VOSK"
                                    )
                                } else {
                                    // Show instant raw Vosk line, then refine & translate with Gemini
                                    CaptionRuntimeBus.postPartialCaption(
                                        detectedLanguage = selectedVoskModel.languageCode,
                                        originalText = event.text,
                                        vietnameseText = event.text,
                                        engineTag = "VOSK → AI"
                                    )
                                    enqueueInference(
                                        PendingInference.RawText(
                                            text = event.text,
                                            langHint = selectedVoskModel.languageCode
                                        )
                                    )
                                }
                            } else {
                                CaptionRuntimeBus.postPartialCaption(
                                    detectedLanguage = selectedVoskModel.languageCode,
                                    originalText = event.text,
                                    vietnameseText = event.text,
                                    engineTag = if (engineMode == CaptionEngineMode.OFFLINE_VOSK) "VOSK" else "VOSK LIVE"
                                )
                            }
                        }
                    }

                    CaptionEngineMode.CLOUD_GEMINI -> {
                        val now = System.currentTimeMillis()
                        if (rms >= VAD_RMS_THRESHOLD) {
                            if (!isSpeaking) {
                                isSpeaking = true
                                speechStartMs = now
                                vadBuffer.reset()
                                val pre = preRoll.toByteArray()
                                if (pre.isNotEmpty()) vadBuffer.write(pre)
                            }
                            lastVoiceMs = now
                            vadBuffer.write(buffer, 0, read)
                        } else if (isSpeaking) {
                            vadBuffer.write(buffer, 0, read)
                            val silenceDuration = now - lastVoiceMs
                            val speechDuration = now - speechStartMs
                            if (silenceDuration >= VAD_HANGOVER_MS || speechDuration >= VAD_MAX_SEGMENT_MS) {
                                isSpeaking = false
                                if (speechDuration >= VAD_MIN_SPEECH_MS && vadBuffer.size() > 8000) {
                                    val wav = WavEncoder.wrapPcm16MonoAsWav(vadBuffer.toByteArray())
                                    enqueueInference(PendingInference.AudioWav(wav))
                                }
                                vadBuffer.reset()
                            }
                        } else {
                            // Keep ~200ms pre-roll for crisp word starts
                            if (preRoll.size() > READ_BUFFER_BYTES * 2) {
                                preRoll.reset()
                            }
                            preRoll.write(buffer, 0, read)
                        }

                        if (isSpeaking && (now - speechStartMs) >= VAD_MAX_SEGMENT_MS) {
                            isSpeaking = false
                            val wav = WavEncoder.wrapPcm16MonoAsWav(vadBuffer.toByteArray())
                            enqueueInference(PendingInference.AudioWav(wav))
                            vadBuffer.reset()
                            speechStartMs = now
                        }
                    }
                }
            }
        }
    }

    private fun enqueueInference(item: PendingInference) {
        if (speechSegmentChannel.trySend(item).isFailure) {
            speechSegmentChannel.tryReceive()
            speechSegmentChannel.trySend(item)
        }
    }

    private fun startInferenceWorker(engineMode: CaptionEngineMode) {
        inferenceJob?.cancel()
        inferenceJob = serviceScope.launch(Dispatchers.IO) {
            for (item in speechSegmentChannel) {
                if (!isActive || isPaused) continue
                try {
                    val contextList = synchronized(recentContext) { recentContext.toList() }
                    val result = when (item) {
                        is PendingInference.AudioWav -> {
                            geminiEngine.transcribeAndTranslateWav(item.wavBytes, contextList)
                        }
                        is PendingInference.RawText -> {
                            geminiEngine.refineAndTranslateText(
                                rawTranscript = item.text,
                                sourceLangHint = item.langHint,
                                recentContext = contextList
                            )
                        }
                    }
                    if (result.isSpeech) {
                        val tag = if (engineMode == CaptionEngineMode.HYBRID_VOSK_GEMINI) "HYBRID" else "GEMINI"
                        emitFinalLine(
                            detectedLanguage = result.detectedLanguage,
                            originalText = result.originalText,
                            vietnameseText = result.vietnameseText,
                            engineTag = tag
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Cloud AI caption inference failed", e)
                    val msg = e.localizedMessage ?: "Lỗi kết nối Cloud AI."
                    CaptionRuntimeBus.updateStatus(CaptureStatus.Error(msg))
                }
            }
        }
    }

    private suspend fun emitFinalLine(
        detectedLanguage: String,
        originalText: String,
        vietnameseText: String,
        engineTag: String
    ) {
        synchronized(recentContext) {
            if (recentContext.size >= 3) recentContext.removeFirst()
            recentContext.addLast(vietnameseText)
        }

        val line = LiveCaptionLine(
            id = System.currentTimeMillis(),
            timestampMs = System.currentTimeMillis(),
            detectedLanguage = detectedLanguage,
            originalText = originalText,
            vietnameseText = vietnameseText,
            isPartial = false,
            engineTag = engineTag
        )
        CaptionRuntimeBus.postFinalCaption(line)

        val sessionId = activeSessionId
        if (sessionId != null) {
            CaptionRuntimeBus.historyRepository.addSegment(
                sessionId = sessionId,
                detectedLanguage = detectedLanguage,
                originalText = originalText,
                vietnameseText = vietnameseText,
                timestampMs = line.timestampMs
            )
        }
    }

    private fun togglePause() {
        val current = CaptionRuntimeBus.captureStatus.value
        val engine = CaptionRuntimeBus.currentEngineOrDefault()
        val source = CaptionRuntimeBus.currentSourceOrDefault()
        isPaused = !isPaused
        if (isPaused) {
            CaptionRuntimeBus.updateStatus(CaptureStatus.Paused(engine, source))
        } else if (current is CaptureStatus.Paused) {
            CaptionRuntimeBus.updateStatus(CaptureStatus.Listening(current.engineMode, current.audioSource))
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(isPaused))
    }

    private fun stopSelfCleanlyOnError() {
        stopCaptureResourcesOnly()
        serviceScope.launch(Dispatchers.Main) {
            overlayManager?.hide()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopCaptureAndSelf() {
        stopCaptureResourcesOnly()
        CaptionRuntimeBus.updateStatus(CaptureStatus.Idle)
        serviceScope.launch(Dispatchers.Main) {
            overlayManager?.hide()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopCaptureResourcesOnly() {
        captureJob?.cancel()
        captureJob = null
        inferenceJob?.cancel()
        inferenceJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        runCatching { voskEngine?.close() }
        voskEngine = null
        runCatching {
            projectionCallback?.let { mediaProjection?.unregisterCallback(it) }
            mediaProjection?.stop()
        }
        projectionCallback = null
        mediaProjection = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(paused: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, CaptionCaptureService::class.java).apply {
            action = ACTION_TOGGLE_PAUSE
        }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, CaptionCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (paused) {
            getString(R.string.notification_title_paused)
        } else {
            getString(R.string.notification_title_active)
        }
        val pauseActionLabel = if (paused) {
            getString(R.string.action_resume)
        } else {
            getString(R.string.action_pause)
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText("Phụ Đề AI đang chạy nền với độ chính xác cao")
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, pauseActionLabel, pausePending)
            .addAction(0, getString(R.string.action_stop), stopPending)
            .build()
    }

    override fun onDestroy() {
        stopCaptureResourcesOnly()
        overlayManager?.hide()
        settingsJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.action.START_CAPTION"
        const val ACTION_STOP = "com.example.action.STOP_CAPTION"
        const val ACTION_TOGGLE_PAUSE = "com.example.action.TOGGLE_PAUSE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_AUDIO_SOURCE = "extra_audio_source"

        fun createStartIntent(
            context: Context,
            audioSource: AudioSourceMode,
            resultCode: Int = Activity.RESULT_CANCELED,
            resultData: Intent? = null
        ): Intent = Intent(context, CaptionCaptureService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_AUDIO_SOURCE, audioSource.name)
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_RESULT_DATA, resultData)
        }

        fun createStopIntent(context: Context): Intent =
            Intent(context, CaptionCaptureService::class.java).apply {
                action = ACTION_STOP
            }

        fun createTogglePauseIntent(context: Context): Intent =
            Intent(context, CaptionCaptureService::class.java).apply {
                action = ACTION_TOGGLE_PAUSE
            }
    }
}
