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
import com.example.ai.configureAppCheck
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
private const val FRAME_100MS_BYTES = 3200 // 100ms at 16kHz mono 16-bit
private const val PRE_ROLL_BYTES = 6400 // 200ms pre-roll
private const val VAD_RMS_THRESHOLD = 0.0045f
private const val VAD_HANGOVER_MS = 450L
private const val VAD_MIN_SPEECH_MS = 500L
private const val VAD_MAX_SEGMENT_MS = 2800L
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
    private var overlayObserverJob: Job? = null

    private var overlayManager: BottomSubtitleOverlayManager? = null

    @Volatile
    private var isPaused = false

    @Volatile
    private var activeSessionId: Long? = null

    @Volatile
    private var cloudFatalDisabledInHybrid = false

    private val recentContext = ArrayDeque<String>(4)
    private val speechSegmentChannel = Channel<PendingInference>(capacity = 3)

    private sealed interface PendingInference {
        data class AudioWav(val wavBytes: ByteArray) : PendingInference
        data class RawText(val text: String, val langHint: String) : PendingInference
    }

    private data class AudioRecordSession(
        val record: AudioRecord,
        val sampleRateHz: Int,
        val channelCount: Int
    )

    override fun onCreate() {
        super.onCreate()
        CaptionRuntimeBus.ensureInitialized(applicationContext)
        configureAppCheck(applicationContext, null)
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
            onSetMinMediaVolume = {
                setMinimumMediaVolume()
            },
            onSwitchToMic = {
                switchToMicrophoneCapture()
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
            ACTION_SET_MIN_VOLUME -> {
                setMinimumMediaVolume()
                return START_STICKY
            }
            ACTION_SWITCH_TO_MIC -> {
                switchToMicrophoneCapture()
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

    private fun setMinimumMediaVolume() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (current <= 0) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 1, AudioManager.FLAG_SHOW_UI)
        }
        CaptionRuntimeBus.updateAudioDiagnostic(null, false)
    }

    private fun switchToMicrophoneCapture() {
        serviceScope.launch {
            CaptionRuntimeBus.settingsRepository.updateAudioSourceMode(AudioSourceMode.MICROPHONE)
            startForegroundWithType(AudioSourceMode.MICROPHONE, paused = false)
            startCapturePipeline(
                audioSource = AudioSourceMode.MICROPHONE,
                resultCode = Activity.RESULT_CANCELED,
                resultData = null
            )
        }
    }

    private fun observeOverlayVisibility() {
        overlayObserverJob?.cancel()
        overlayObserverJob = serviceScope.launch {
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
                    // Show the WindowManager floating overlay ONLY when another app is active
                    if (running && settings.showOverlay && !inForeground && manager.canDrawOverlays()) {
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
        cloudFatalDisabledInHybrid = false
        CaptionRuntimeBus.updateAudioDiagnostic(null, false)
        CaptionRuntimeBus.updateAiNotice(null)
        CaptionRuntimeBus.updateStatus(CaptureStatus.Starting)

        val settings = CaptionRuntimeBus.settingsRepository.settingsFlow.first()
        CaptionRuntimeBus.updateSettingsSnapshot(settings)

        val requestedEngine = settings.engineMode
        val voskModelEnum = VoskLanguageModel.fromId(settings.voskModelId)
        val voskModelDir = CaptionRuntimeBus.voskModelManager.resolveModelDir(voskModelEnum)
        val firebaseReady = configureAppCheck(applicationContext, null)

        val effectiveEngine: CaptionEngineMode = when (requestedEngine) {
            CaptionEngineMode.OFFLINE_VOSK -> {
                if (voskModelDir == null) {
                    CaptionRuntimeBus.updateStatus(
                        CaptureStatus.Error(
                            "Chưa tải mô hình ${voskModelEnum.displayName} (${voskModelEnum.sizeLabel}). " +
                                "Vui lòng bấm 'Tải mô hình' ngay bên dưới."
                        )
                    )
                    stopSelfCleanlyOnError()
                    return
                }
                CaptionEngineMode.OFFLINE_VOSK
            }

            CaptionEngineMode.CLOUD_GEMINI -> {
                if (!firebaseReady) {
                    CaptionRuntimeBus.updateStatus(
                        CaptureStatus.Error(
                            "Cloud AI chưa sẵn sàng (bản APK thiếu cấu hình google-services.json). " +
                                "Hãy chuyển sang Kết hợp / Offline và tải mô hình (~40 MB) để tạo phụ đề ngay trên máy, " +
                                "hoặc thêm google-services.json khi build APK."
                        )
                    )
                    stopSelfCleanlyOnError()
                    return
                }
                CaptionEngineMode.CLOUD_GEMINI
            }

            CaptionEngineMode.HYBRID_VOSK_GEMINI -> {
                when {
                    voskModelDir != null && firebaseReady -> CaptionEngineMode.HYBRID_VOSK_GEMINI
                    voskModelDir != null && !firebaseReady -> {
                        CaptionRuntimeBus.updateAiNotice(
                            "Bản APK chưa có cấu hình Cloud AI — đang tự động chạy trực tiếp bằng Offline Vosk trên máy."
                        )
                        CaptionEngineMode.OFFLINE_VOSK
                    }
                    voskModelDir == null && firebaseReady -> {
                        CaptionRuntimeBus.updateAiNotice(
                            "Chưa tải gói Offline — đang tự động tạo phụ đề bằng Cloud AI."
                        )
                        CaptionEngineMode.CLOUD_GEMINI
                    }
                    else -> {
                        CaptionRuntimeBus.updateStatus(
                            CaptureStatus.Error(
                                "Bấm 'Tải mô hình' (${voskModelEnum.sizeLabel}) ngay bên dưới để tạo phụ đề Offline trên máy " +
                                    "(bản APK này chưa cấu hình Cloud AI từ google-services.json)."
                            )
                        )
                        stopSelfCleanlyOnError()
                        return
                    }
                }
            }
        }

        try {
            if (effectiveEngine == CaptionEngineMode.OFFLINE_VOSK ||
                effectiveEngine == CaptionEngineMode.HYBRID_VOSK_GEMINI
            ) {
                val resolvedDir = voskModelDir
                    ?: throw IllegalStateException("Chưa tải mô hình ${voskModelEnum.displayName}.")
                voskEngine = withContext(Dispatchers.IO) {
                    VoskEngine(resolvedDir.absolutePath)
                }
            }

            val session = buildAudioRecordSession(audioSource, resultCode, resultData)
            audioRecord = session.record

            val timeLabel = SimpleDateFormat("HH:mm • dd/MM", Locale.getDefault()).format(Date())
            activeSessionId = CaptionRuntimeBus.historyRepository.createSession(
                title = "Phiên phụ đề $timeLabel",
                engineMode = effectiveEngine,
                sourceMode = audioSource
            )

            withContext(Dispatchers.Main) {
                val latest = CaptionRuntimeBus.latestSettings.value
                val inForeground = CaptionRuntimeBus.isAppInForeground.value
                if (latest.showOverlay && !inForeground && overlayManager?.canDrawOverlays() == true) {
                    overlayManager?.show(latest.bottomMarginDp)
                }
            }

            session.record.startRecording()
            CaptionRuntimeBus.updateStatus(CaptureStatus.Listening(effectiveEngine, audioSource))

            if (effectiveEngine != CaptionEngineMode.OFFLINE_VOSK) {
                startInferenceWorker(effectiveEngine)
            }
            startAudioReadLoop(
                session = session,
                engineMode = effectiveEngine,
                audioSource = audioSource,
                initialSettings = settings
            )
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
            val nativeRate = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
                ?.toIntOrNull()
                ?.takeIf { it in 16000..96000 }
                ?: 48000

            val candidateConfigs = listOf(
                nativeRate to AudioFormat.CHANNEL_IN_STEREO,
                48000 to AudioFormat.CHANNEL_IN_STEREO,
                44100 to AudioFormat.CHANNEL_IN_STEREO,
                nativeRate to AudioFormat.CHANNEL_IN_MONO,
                48000 to AudioFormat.CHANNEL_IN_MONO,
                44100 to AudioFormat.CHANNEL_IN_MONO,
                TARGET_SAMPLE_RATE_HZ to AudioFormat.CHANNEL_IN_MONO
            ).distinct()

            for ((rate, channelMask) in candidateConfigs) {
                val channels = if (channelMask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) continue

                val bufferSize = minBuf.coerceAtLeast((rate / 5) * 2 * channels) * 2
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(channelMask)
                    .build()

                val record = runCatching {
                    AudioRecord.Builder()
                        .setAudioPlaybackCaptureConfig(playbackConfig)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(bufferSize)
                        .build()
                }.getOrNull()

                if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                    Log.i(TAG, "Initialized SYSTEM_AUDIO capture at ${rate}Hz, ${channels}ch")
                    return AudioRecordSession(record, rate, channels)
                }
                record?.release()
            }
            throw IllegalStateException("Thiết bị không hỗ trợ cấu hình thu âm thanh hệ thống chuẩn.")
        } else {
            val micRate = TARGET_SAMPLE_RATE_HZ
            val minBuf = AudioRecord.getMinBufferSize(
                micRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(6400)

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(micRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val sources = listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
            for (source in sources) {
                val record = runCatching {
                    AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(minBuf * 2)
                        .build()
                }.getOrNull()
                if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                    return AudioRecordSession(record, micRate, 1)
                }
                record?.release()
            }
            throw IllegalStateException("Không thể mở Micro để thu âm thanh.")
        }
    }

    private fun startAudioReadLoop(
        session: AudioRecordSession,
        engineMode: CaptionEngineMode,
        audioSource: AudioSourceMode,
        initialSettings: CaptionAppearanceSettings
    ) {
        captureJob?.cancel()
        captureJob = serviceScope.launch(Dispatchers.IO) {
            val framesPer100Ms = (session.sampleRateHz / 10).coerceAtLeast(800)
            val rawReadBuffer = ByteArray(framesPer100Ms * 2 * session.channelCount)
            val chunkAccumulator = ByteArrayOutputStream()
            val vadBuffer = ByteArrayOutputStream()
            val preRoll = ByteArrayOutputStream()
            val gainState = WavEncoder.AdaptiveGainState()

            var isSpeaking = false
            var speechStartMs = 0L
            var lastVoiceMs = 0L

            var lastNonEmptyReadMs = System.currentTimeMillis()
            var silentWindowStartMs = System.currentTimeMillis()
            var hasReportedSilentDiagnostic = false

            val selectedVoskModel = VoskLanguageModel.fromId(initialSettings.voskModelId)

            while (isActive) {
                val read = session.record.read(
                    rawReadBuffer,
                    0,
                    rawReadBuffer.size,
                    AudioRecord.READ_NON_BLOCKING
                )

                val now = System.currentTimeMillis()

                if (read < 0) {
                    Log.w(TAG, "AudioRecord.read returned error code $read")
                    delay(50)
                    continue
                }

                if (isPaused) {
                    CaptionRuntimeBus.updateAudioLevel(0f)
                    chunkAccumulator.reset()
                    vadBuffer.reset()
                    isSpeaking = false
                    silentWindowStartMs = now
                    lastNonEmptyReadMs = now
                    if (read == 0) delay(50)
                    continue
                }

                if (read == 0) {
                    // Do not flash audioLevel to 0 on alternating non-blocking polls
                    if ((now - lastNonEmptyReadMs) >= 350L) {
                        CaptionRuntimeBus.updateAudioLevel(0f)
                        if (!hasReportedSilentDiagnostic &&
                            (now - silentWindowStartMs) >= SILENT_WATCHDOG_MS
                        ) {
                            hasReportedSilentDiagnostic = true
                            if (audioSource == AudioSourceMode.SYSTEM_AUDIO) {
                                val (warning, isVolZero) = diagnoseSilentSystemAudio()
                                CaptionRuntimeBus.updateAudioDiagnostic(warning, isVolZero)
                            }
                        }
                    }
                    delay(20)
                    continue
                }

                lastNonEmptyReadMs = now

                val resampledChunk = WavEncoder.downmixAndResampleTo16kMono(
                    srcBytes = rawReadBuffer,
                    byteCount = read,
                    sampleRateHz = session.sampleRateHz,
                    channelCount = session.channelCount
                )
                if (resampledChunk.isEmpty()) continue

                chunkAccumulator.write(resampledChunk)

                // Wait until we have a clean 100ms frame (3200 bytes) before smoothed gain & VAD/Vosk
                while (chunkAccumulator.size() >= FRAME_100MS_BYTES) {
                    val allBytes = chunkAccumulator.toByteArray()
                    val frame100ms = allBytes.copyOfRange(0, FRAME_100MS_BYTES)
                    chunkAccumulator.reset()
                    if (allBytes.size > FRAME_100MS_BYTES) {
                        chunkAccumulator.write(allBytes, FRAME_100MS_BYTES, allBytes.size - FRAME_100MS_BYTES)
                    }

                    val rawPeak = WavEncoder.calculatePeakAmplitude(frame100ms, frame100ms.size)
                    val boostedPcm = WavEncoder.applyAdaptiveGainIfQuiet(frame100ms, frame100ms.size, gainState)
                    val rms = WavEncoder.calculateNormalizedRms(boostedPcm, boostedPcm.size)
                    CaptionRuntimeBus.updateAudioLevel(rms)

                    if (rawPeak <= 6 || rms < 0.0035f) {
                        if (!hasReportedSilentDiagnostic &&
                            (now - silentWindowStartMs) >= SILENT_WATCHDOG_MS
                        ) {
                            hasReportedSilentDiagnostic = true
                            if (audioSource == AudioSourceMode.SYSTEM_AUDIO) {
                                val (warning, isVolZero) = diagnoseSilentSystemAudio()
                                CaptionRuntimeBus.updateAudioDiagnostic(warning, isVolZero)
                            }
                        }
                    } else {
                        silentWindowStartMs = now
                        if (hasReportedSilentDiagnostic || rms >= 0.008f) {
                            hasReportedSilentDiagnostic = false
                            CaptionRuntimeBus.updateAudioDiagnostic(null, false)
                        }
                    }

                    when (engineMode) {
                        CaptionEngineMode.OFFLINE_VOSK,
                        CaptionEngineMode.HYBRID_VOSK_GEMINI -> {
                            val event = voskEngine?.processAudio(boostedPcm, boostedPcm.size)
                            if (event != null) {
                                if (event.isFinal) {
                                    if (engineMode == CaptionEngineMode.OFFLINE_VOSK || cloudFatalDisabledInHybrid) {
                                        emitFinalLine(
                                            detectedLanguage = selectedVoskModel.languageCode,
                                            originalText = event.text,
                                            vietnameseText = event.text,
                                            engineTag = "VOSK"
                                        )
                                    } else {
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
                                        engineTag = if (engineMode == CaptionEngineMode.OFFLINE_VOSK || cloudFatalDisabledInHybrid) {
                                            "VOSK"
                                        } else {
                                            "VOSK LIVE"
                                        }
                                    )
                                }
                            }
                        }

                        CaptionEngineMode.CLOUD_GEMINI -> {
                            val frameTime = System.currentTimeMillis()
                            if (rms >= VAD_RMS_THRESHOLD) {
                                if (!isSpeaking) {
                                    isSpeaking = true
                                    speechStartMs = frameTime
                                    vadBuffer.reset()
                                    val pre = preRoll.toByteArray()
                                    if (pre.isNotEmpty()) vadBuffer.write(pre)
                                }
                                lastVoiceMs = frameTime
                                vadBuffer.write(boostedPcm, 0, boostedPcm.size)
                            } else if (isSpeaking) {
                                vadBuffer.write(boostedPcm, 0, boostedPcm.size)
                                val silenceDuration = frameTime - lastVoiceMs
                                val speechDuration = frameTime - speechStartMs
                                if (silenceDuration >= VAD_HANGOVER_MS || speechDuration >= VAD_MAX_SEGMENT_MS) {
                                    isSpeaking = false
                                    if (speechDuration >= VAD_MIN_SPEECH_MS && vadBuffer.size() >= 12800) {
                                        val wav = WavEncoder.wrapPcm16MonoAsWav(vadBuffer.toByteArray())
                                        enqueueInference(PendingInference.AudioWav(wav))
                                    }
                                    vadBuffer.reset()
                                }
                            } else {
                                if (preRoll.size() > PRE_ROLL_BYTES) {
                                    preRoll.reset()
                                }
                                preRoll.write(boostedPcm, 0, boostedPcm.size)
                            }

                            if (isSpeaking && (frameTime - speechStartMs) >= VAD_MAX_SEGMENT_MS) {
                                isSpeaking = false
                                val wav = WavEncoder.wrapPcm16MonoAsWav(vadBuffer.toByteArray())
                                enqueueInference(PendingInference.AudioWav(wav))
                                vadBuffer.reset()
                                speechStartMs = frameTime
                            }
                        }
                    }
                }
            }
        }
    }

    private fun diagnoseSilentSystemAudio(): Pair<String, Boolean> {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val volume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (volume <= 0) {
            return "Âm lượng Media đang bằng 0 nên Android ngắt luồng âm thanh nội bộ. Bấm 'Bật mức 1' hoặc cắm tai nghe để giữ im lặng cho phòng." to true
        }

        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasExternalAudio = outputs.any { dev ->
            when {
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> true
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    dev.type == AudioDeviceInfo.TYPE_USB_HEADSET -> true
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    dev.type == AudioDeviceInfo.TYPE_HEARING_AID -> true
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> true
                else -> false
            }
        }

        return if (hasExternalAudio) {
            "Đang phát qua tai nghe / Bluetooth — một số máy chặn thu nội bộ khi xuất Bluetooth. Hãy bấm 'Dùng Micro' hoặc phát loa ngoài mức 1." to false
        } else {
            "Chưa nhận được âm thanh (video đang tắt tiếng trong trình phát hoặc ứng dụng chặn ghi âm DRM). Hãy bật tiếng video hoặc dùng Micro." to false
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
                    CaptionRuntimeBus.updateAiProcessing(true)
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
                        CaptionRuntimeBus.updateAiNotice(null)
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
                    val rawMsg = e.localizedMessage.orEmpty()
                    val isFirebaseMissing = rawMsg.contains("FirebaseApp", ignoreCase = true) ||
                        rawMsg.contains("initializeApp", ignoreCase = true)
                    val isAppCheckError = rawMsg.contains("App Check", ignoreCase = true) ||
                        rawMsg.contains("403", ignoreCase = true)

                    if (isFirebaseMissing || isAppCheckError) {
                        if (engineMode == CaptionEngineMode.HYBRID_VOSK_GEMINI && voskEngine != null) {
                            cloudFatalDisabledInHybrid = true
                            CaptionRuntimeBus.updateAiNotice(
                                "Cloud AI chưa sẵn sàng — tiếp tục hiển thị phụ đề gốc từ Offline Vosk."
                            )
                        } else {
                            // Keep CaptureStatus.Listening alive if audio is active so overlay stays visible to display the clear notice
                            val notice = if (isFirebaseMissing) {
                                "Bản APK thiếu google-services.json cho Cloud AI. Hãy tải gói Offline (~40 MB) để dịch trực tiếp trên máy."
                            } else {
                                "Lỗi xác thực Cloud AI (App Check/403). Hãy tải gói Offline (~40 MB) để dùng ổn định không cần mạng."
                            }
                            CaptionRuntimeBus.updateAiNotice(notice)
                        }
                    } else if (engineMode == CaptionEngineMode.CLOUD_GEMINI) {
                        // Surface notice in overlay without hiding the floating overlay window
                        CaptionRuntimeBus.updateAiNotice(
                            "Cloud AI đang phản hồi chậm hoặc mất mạng — đang tự thử lại cho câu tiếp theo..."
                        )
                    } else {
                        CaptionRuntimeBus.updateAiNotice(
                            "Cloud AI tạm gián đoạn — đang dùng tạm phụ đề gốc từ Vosk."
                        )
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
        val engine = (current as? CaptureStatus.Listening)?.engineMode
            ?: (current as? CaptureStatus.Paused)?.engineMode
            ?: CaptionRuntimeBus.currentEngineOrDefault()
        val source = (current as? CaptureStatus.Listening)?.audioSource
            ?: (current as? CaptureStatus.Paused)?.audioSource
            ?: CaptionRuntimeBus.currentSourceOrDefault()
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
        CaptionRuntimeBus.updateAiProcessing(false)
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
        overlayObserverJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.action.START_CAPTION"
        const val ACTION_STOP = "com.example.action.STOP_CAPTION"
        const val ACTION_TOGGLE_PAUSE = "com.example.action.TOGGLE_PAUSE"
        const val ACTION_SET_MIN_VOLUME = "com.example.action.SET_MIN_VOLUME"
        const val ACTION_SWITCH_TO_MIC = "com.example.action.SWITCH_TO_MIC"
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
