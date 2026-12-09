package com.example.data

enum class CaptionEngineMode(
    val title: String,
    val subtitle: String,
    val badge: String
) {
    CLOUD_GEMINI(
        title = "Cloud AI (Gemini)",
        subtitle = "Tự nhận diện đa ngôn ngữ, chấm câu và dịch Tiếng Việt chuẩn xác",
        badge = "CLOUD AI"
    ),
    HYBRID_VOSK_GEMINI(
        title = "Kết hợp (Vosk + Gemini)",
        subtitle = "Hiện chữ tức thì bằng Vosk offline rồi dịch mượt bằng Cloud AI",
        badge = "HYBRID"
    ),
    OFFLINE_VOSK(
        title = "Offline AI (Vosk)",
        subtitle = "Nhận diện ngoại tuyến hoàn toàn trên máy với độ trễ cực thấp",
        badge = "OFFLINE"
    )
}

enum class AudioSourceMode(
    val title: String,
    val description: String
) {
    SYSTEM_AUDIO(
        title = "Âm thanh hệ thống",
        description = "Thu trực tiếp âm thanh từ YouTube, trình duyệt, video, game (Android 10+)"
    ),
    MICROPHONE(
        title = "Micro thiết bị",
        description = "Thu âm qua micro khi ứng dụng nguồn chặn ghi âm nội bộ (DRM)"
    )
}

enum class VoskLanguageModel(
    val id: String,
    val displayName: String,
    val languageCode: String,
    val downloadUrl: String,
    val sizeLabel: String,
    val folderName: String
) {
    ENGLISH_SMALL(
        id = "en-us-small",
        displayName = "Tiếng Anh (US - Nhẹ)",
        languageCode = "EN",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
        sizeLabel = "~40 MB",
        folderName = "vosk-model-small-en-us-0.15"
    ),
    VIETNAMESE_SMALL(
        id = "vn-small",
        displayName = "Tiếng Việt (Nhẹ)",
        languageCode = "VI",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-vn-0.4.zip",
        sizeLabel = "~32 MB",
        folderName = "vosk-model-small-vn-0.4"
    );

    companion object {
        fun fromId(id: String): VoskLanguageModel =
            entries.firstOrNull { it.id == id } ?: ENGLISH_SMALL
    }
}

data class CaptionAppearanceSettings(
    val fontSizeSp: Float = 18f,
    val overlayWidthFraction: Float = 0.92f,
    val maxLines: Int = 3,
    val bottomMarginDp: Int = 44,
    val backgroundOpacity: Float = 0.84f,
    val showOriginalText: Boolean = true,
    val showOverlay: Boolean = true,
    val engineMode: CaptionEngineMode = CaptionEngineMode.HYBRID_VOSK_GEMINI,
    val audioSourceMode: AudioSourceMode = AudioSourceMode.SYSTEM_AUDIO,
    val voskModelId: String = VoskLanguageModel.ENGLISH_SMALL.id
)

data class LiveCaptionLine(
    val id: Long,
    val timestampMs: Long,
    val detectedLanguage: String,
    val originalText: String,
    val vietnameseText: String,
    val isPartial: Boolean = false,
    val engineTag: String = "AI"
)

sealed interface CaptureStatus {
    data object Idle : CaptureStatus
    data object Starting : CaptureStatus
    data class Listening(
        val engineMode: CaptionEngineMode,
        val audioSource: AudioSourceMode
    ) : CaptureStatus
    data class Paused(
        val engineMode: CaptionEngineMode,
        val audioSource: AudioSourceMode
    ) : CaptureStatus
    data class Error(val message: String) : CaptureStatus
}

sealed interface VoskModelStatus {
    data object NotDownloaded : VoskModelStatus
    data class Downloading(val progress: Float, val downloadedMb: Float, val totalMb: Float) : VoskModelStatus
    data object Extracting : VoskModelStatus
    data class Ready(val modelPath: String) : VoskModelStatus
    data class Error(val message: String) : VoskModelStatus
}
