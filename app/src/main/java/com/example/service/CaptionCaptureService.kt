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
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
private const val TARGET_SAMPLE_RATE_HZ = 16000
private const val VAD_RMS_THRESHOLD = 0.006f
private const val VAD_HANGOVER_MS = 380L
private const val VAD_MIN_SPEECH_MS = 400L
private const val VAD_MAX_SEGMENT_MS = 3000L
private const val SILENT_WATCHDOG_MS = 2500L

class CaptionCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val geminiEngine = GeminiCaptionEngine()

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var audioRecord: AudioRecord? = null
    private var voskEngine: VoskEngine? = null
    private var captureJob: Job? = null
    private var inferenceJob: Job? = null
    private var overlaySyncJob: Job? = null

    private var overlayManager: BottomSubtitleOverlayManager? = null

    @Volatile
    private var isPaused = false

    @Volatile
    private var activeSessionId: Long? = null

    private val recentContext = ArrayDeque<String>(4)
    private val speechSegmentChannel = Channel<PendingInference>(capacity = 4)

    private data class AudioRecordSession(
        val record: AudioRecord,
        val sampleRateHz: Int,
        val channels: Int
    )

    private sealed interface PendingInference {
        data class AudioWav(val wavBytes: ByteArray) : PendingInference
        data class RawText(val text: String, val langHint: String, val lineId: Long) : PendingInference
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
        observeOverlayVisibility()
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

    private fun observeOverlayVisibility() {
        overlaySyncJob?.cancel()
        overlaySyncJob = serviceScope.launch {
            combine(
                CaptionRuntimeBus.settingsRepository.settingsFlow,
                CaptionRuntimeBus.isAppInForeground,
                CaptionRuntimeBus.captureStatus
            ) { settings, inForeground, status ->
                CaptionRuntimeBus.updateSettingsSnapshot(settings)
                val running = status is CaptureStatus.Listening ||
                    status is CaptureStatus.Paused ||
                    status is CaptureStatus.Starting
                Triple(settings, inForeground, running)
            }.collectLatest { (settings, inForeground, running) ->
                withContext(Dispatchers.Main) {
                    val manager = overlayManager ?: return@withContext
                    val shouldShowOverlay = running &&
                        settings.showOverlay &&
                        !inForeground &&
                        manager.canDrawOverlays()
                    if (shouldShowOverlay) {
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
        CaptionRuntimeBus.updateAiNotice(null)
        CaptionRuntimeBus.updateAudioDiagnosticWarning(null)
        CaptionRuntimeBus.updateStatus(CaptureStatus.Starting)

        // Read freshest settings directly from DataStore so cold start never uses stale defaults
        val settings = CaptionRuntimeBus.settingsRepository.settingsFlow.first()
        CaptionRuntimeBus.updateSettingsSnapshot(settings)
        val requestedEngine = settings.engineMode
        var effectiveEngine = requestedEngine

        try {
            if (requestedEngine == CaptionEngineMode.OFFLINE_VOSK ||
                requestedEngine == CaptionEngineMode.HYBRID_VOSK_GEMINI
            ) {
                val modelEnum = VoskLanguageModel.fromId(settings.voskModelId)
                val modelDir = CaptionRuntimeBus.voskModelManager.resolveModelDir(modelEnum)
                if (modelDir != null) {
                    val loadedEngine = withContext(Dispatchers.IO) {
                        runCatching { VoskEngine(modelDir.absolutePath) }
                    }
                    if (loadedEngine.isSuccess) {
                        voskEngine = loadedEngine.getOrNull()
                    } else if (requestedEngine == CaptionEngineMode.HYBRID_VOSK_GEMINI) {
                        Log.w(TAG, "Vosk init failed in hybrid mode; falling back to Cloud AI", loadedEngine.exceptionOrNull())
                        effectiveEngine = CaptionEngineMode.CLOUD_GEMINI
                        CaptionRuntimeBus.updateAiNotice(
                            "Không thể nạp mô hình Offline (${modelEnum.displayName}) — đang chạy bằng Cloud AI."
                        )
                    } else {
                        throw loadedEngine.exceptionOrNull()
                            ?: IllegalStateException("Không thể khởi tạo mô hình ${modelEnum.displayName}.")
                    }
                } else if (requestedEngine == CaptionEngineMode.HYBRID_VOSK_GEMINI) {
                    effectiveEngine = CaptionEngineMode.CLOUD_GEMINI
                    CaptionRuntimeBus.updateAiNotice(
                        "Chưa tải gói Offline (${modelEnum.displayName}) — đang chạy ngay bằng Cloud AI. Tải thêm gói Offline để bật nhận diện kép."
                    )
                } else {
                    CaptionRuntimeBus.updateStatus(
                        CaptureStatus.Error(
                            "Chưa tải mô hình ${modelEnum.displayName}. Vui lòng tải mô hình bên dưới hoặc chọn Kết hợp / Cloud AI."
                        )
                    )
                    stopSelfCleanlyOnError()
                    return
                }
            }

            val recordSession = buildAudioRecordSession(audioSource, resultCode, resultData)
            audioRecord = recordSession.record

            val timeLabel = SimpleDateFormat("HH:mm • dd/MM", Locale.getDefault()).format(Date())
            activeSessionId = CaptionRuntimeBus.historyRepository.createSession(
                title = "Phiên phụ đề $timeLabel",
                engineMode = effectiveEngine,
                sourceMode = audioSource
            )

            recordSession.record.startRecording()
            CaptionRuntimeBus.updateStatus(CaptureStatus.Listening(effectiveEngine, audioSource))

            startInferenceWorker(effectiveEngine)
            startAudioReadLoop(recordSession, audioSource, effectiveEngine, settings)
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
    private fun buildAudioRecordSession(
        audioSource: AudioSourceMode,
        resultCode: Int,
        resultData: Intent?
    ): AudioRecordSession {
        if (audioSource == AudioSourceMode.SYSTEM_AUDIO) {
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

            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val nativeRate = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
            val candidateRates = listOfNotNull(nativeRate, 48000, 44100).distinct()
            val candidateConfigs = buildList {
                candidateRates.forEach { rate -> add(rate to AudioFormat.CHANNEL_IN_STEREO) }
                candidateRates.forEach { rate -> add(rate to AudioFormat.CHANNEL_IN_MONO) }
                add(TARGET_SAMPLE_RATE_HZ to AudioFormat.CHANNEL_IN_MONO)
            }

            for ((rate, channelMask) in candidateConfigs) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) continue

                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(channelMask)
                    .build()

                val record = runCatching {
                    AudioRecord.Builder()
                        .setAudioPlaybackCaptureConfig(playbackConfig)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(minBuf * 2)
                        .build()
                }.getOrNull()

                if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                    val channels = if (channelMask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
                    Log.i(TAG, "Initialized System AudioRecord at ${rate}Hz, channels=$channels")
                    return AudioRecordSession(record, rate, channels)
                } else {
                    record?.release()
                }
            }
            throw IllegalStateException("Không thể khởi tạo AudioPlaybackCapture trên thiết bị này.")
        } else {
            val minBuf = AudioRecord.getMinBufferSize(
                TARGET_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200 * 2)

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(TARGET_SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                throw IllegalStateException("AudioRecord Micro không thể khởi tạo trên thiết bị này.")
            }
            return AudioRecordSession(record, TARGET_SAMPLE_RATE_HZ, 1)
        }
    }

    private fun startAudioReadLoop(
        session: AudioRecordSession,
        audioSource: AudioSourceMode,
        engineMode: CaptionEngineMode,
        initialSettings: CaptionAppearanceSettings
    ) {
        captureJob?.cancel()
        captureJob = serviceScope.launch(Dispatchers.IO) {
            val chunkBytes = ((session.sampleRateHz / 10) * session.channels * 2).coerceAtLeast(3200)
            val rawBuffer = ByteArray(chunkBytes)
            val vadBuffer = ByteArrayOutputStream()
            val preRoll = ByteArrayOutputStream()
            var isSpeaking = false
            var speechStartMs = 0L
            var lastVoiceMs = 0L
            var lastAudibleSignalAtMs = System.currentTimeMillis()
            var diagnosticShown = false

            val selectedVoskModel = VoskLanguageModel.fromId(initialSettings.voskModelId)

            while (isActive) {
                val read = session.record.read(
                    rawBuffer,
                    0,
                    rawBuffer.size,
                    AudioRecord.READ_NON_BLOCKING
                )

                if (read < 0) {
                    Log.e(TAG, "AudioRecord.read error code=$read")
                    CaptionRuntimeBus.updateStatus(
                        CaptureStatus.Error("Luồng thu âm bị gián đoạn (mã $read). Vui lòng bấm Bắt đầu lại.")
                    )
                    stopSelfCleanlyOnError()
                    return@launch
                }

                val now = System.currentTimeMillis()

                if (isPaused) {
                    CaptionRuntimeBus.updateAudioLevel(0f)
                    vadBuffer.reset()
                    isSpeaking = false
                    lastAudibleSignalAtMs = now
                    diagnosticShown = false
                    delay(40)
                    continue
                }

                if (read == 0) {
                    if (audioSource == AudioSourceMode.SYSTEM_AUDIO &&
                        !diagnosticShown &&
                        now - lastAudibleSignalAtMs >= SILENT_WATCHDOG_MS
                    ) {
                        diagnosticShown = true
                        CaptionRuntimeBus.updateAudioDiagnosticWarning(diagnoseSilentSystemAudio())
                    }
                    delay(25)
                    continue
                }

                val mono16k = WavEncoder.downmixAndResampleTo16kMono(
                    inputPcm16 = rawBuffer,
                    inputLength = read,
                    inputSampleRate = session.sampleRateHz,
                    inputChannels = session.channels
                )
                if (mono16k.isEmpty()) continue

                val rawPeak = WavEncoder.calculatePeakAmplitude(mono16k, mono16k.size)
                val processed16k = WavEncoder.applyAdaptiveGainIfQuiet(mono16k, mono16k.size)
                val rms = WavEncoder.calculateNormalizedRms(processed16k, processed16k.size)
                CaptionRuntimeBus.updateAudioLevel(rms)

                if (audioSource == AudioSourceMode.SYSTEM_AUDIO) {
                    if (rawPeak <= 12 || rms < 0.004f) {
                        if (!diagnosticShown && now - lastAudibleSignalAtMs >= SILENT_WATCHDOG_MS) {
                            diagnosticShown = true
                            CaptionRuntimeBus.updateAudioDiagnosticWarning(diagnoseSilentSystemAudio())
                        }
                    } else {
                        lastAudibleSignalAtMs = now
                        if (diagnosticShown) {
                            diagnosticShown = false
                            CaptionRuntimeBus.updateAudioDiagnosticWarning(null)
                            CaptionRuntimeBus.updateMediaVolumeZero(false)
                        }
                    }
                }

                when (engineMode) {
                    CaptionEngineMode.OFFLINE_VOSK,
                    CaptionEngineMode.HYBRID_VOSK_GEMINI -> {
                        val event = voskEngine?.processAudio(processed16k, processed16k.size)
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
                                    val lineId = System.currentTimeMillis()
                                    emitFinalLine(
                                        lineId = lineId,
                                        detectedLanguage = selectedVoskModel.languageCode,
                                        originalText = event.text,
                                        vietnameseText = event.text,
                                        engineTag = "VOSK"
                                    )
                                    enqueueInference(
                                        PendingInference.RawText(
                                            text = event.text,
                                            langHint = selectedVoskModel.languageCode,
                                            lineId = lineId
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
                        if (rms >= VAD_RMS_THRESHOLD) {
                            if (!isSpeaking) {
                                isSpeaking = true
                                speechStartMs = now
                                vadBuffer.reset()
                                val pre = preRoll.toByteArray()
                                if (pre.isNotEmpty()) vadBuffer.write(pre)
                            }
                            lastVoiceMs = now
                            vadBuffer.write(processed16k)
                        } else if (isSpeaking) {
                            vadBuffer.write(processed16k)
                            val silenceDuration = now - lastVoiceMs
                            val speechDuration = now - speechStartMs
                            if (silenceDuration >= VAD_HANGOVER_MS || speechDuration >= VAD_MAX_SEGMENT_MS) {
                                isSpeaking = false
                                if (speechDuration >= VAD_MIN_SPEECH_MS && vadBuffer.size() > 6400) {
                                    val wav = WavEncoder.wrapPcm16MonoAsWav(vadBuffer.toByteArray())
                                    enqueueInference(PendingInference.AudioWav(wav))
                                }
                                vadBuffer.reset()
                            }
                        } else {
                            if (preRoll.size() > 9600) {
                                val tail = preRoll.toByteArray()
                                preRoll.reset()
                                preRoll.write(tail, tail.size - 6400, 6400)
                            }
                            preRoll.write(processed16k)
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

    private fun diagnoseSilentSystemAudio(): String {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        CaptionRuntimeBus.updateMediaVolumeZero(mediaVolume == 0)

        val hasBluetoothOutput = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                dev.type == AudioDeviceInfo.TYPE_HEARING_AID
        }

        return when {
            mediaVolume == 0 ->
                "Âm lượng Media đang bằng 0% nên hệ điều hành Android chặn luồng âm thanh nội bộ. Hãy bấm 'Bật mức 1' (rất nhỏ) hoặc chuyển sang Micro."
            hasBluetoothOutput ->
                "Đang kết nối tai nghe/loa Bluetooth và luồng thu nội bộ đang bằng 0 (Bluetooth offload). Hãy thử phát qua loa máy hoặc chuyển sang Micro."
            else ->
                "Chưa nhận được âm thanh từ hệ thống (tín hiệu 0%). Có thể video đang tắt tiếng hoặc trình duyệt/ứng dụng chặn ghi âm nội bộ — hãy bật tiếng video hoặc chuyển sang Micro."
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
                CaptionRuntimeBus.updateAiProcessing(true)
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
                    CaptionRuntimeBus.updateAiNotice(null)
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
                    if (engineMode == CaptionEngineMode.HYBRID_VOSK_GEMINI) {
                        CaptionRuntimeBus.updateAiNotice(
                            "Cloud AI tạm gián đoạn ($msg) — đang giữ phụ đề Offline Vosk."
                        )
                    } else {
                        CaptionRuntimeBus.updateAiNotice("Lỗi Cloud AI: $msg")
                        CaptionRuntimeBus.updateStatus(CaptureStatus.Error(msg))
                    }
                } finally {
                    CaptionRuntimeBus.updateAiProcessing(false)
                }
            }
        }
    }

    private suspend fun emitFinalLine(
        detectedLanguage: String,
        originalText: String,
        vietnameseText: String,
        engineTag: String,
        lineId: Long = System.currentTimeMillis()
    ) {
        synchronized(recentContext) {
            if (recentContext.size >= 3) recentContext.removeFirst()
            recentContext.addLast(vietnameseText)
        }

        val line = LiveCaptionLine(
            id = lineId,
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
        val engine = when (current) {
            is CaptureStatus.Listening -> current.engineMode
            is CaptureStatus.Paused -> current.engineMode
            else -> CaptionRuntimeBus.currentEngineOrDefault()
        }
        val source = when (current) {
            is CaptureStatus.Listening -> current.audioSource
            is CaptureStatus.Paused -> current.audioSource
            else -> CaptionRuntimeBus.currentSourceOrDefault()
        }
        isPaused = !isPaused
        if (isPaused) {
            CaptionRuntimeBus.updateStatus(CaptureStatus.Paused(engine, source))
        } else if (current is CaptureStatus.Paused) {
            CaptionRuntimeBus.updateStatus(CaptureStatus.Listening(engine, source))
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
        overlaySyncJob?.cancel()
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
