package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AudioSourceMode
import com.example.data.CaptionAppearanceSettings
import com.example.data.CaptionEngineMode
import com.example.data.CaptureStatus
import com.example.data.LiveCaptionLine
import com.example.data.VoskLanguageModel
import com.example.data.VoskModelStatus
import com.example.overlay.CinemaSubtitleOverlayBox
import com.example.ui.components.AsyncResourceImage
import com.example.ui.theme.AmberGold
import com.example.ui.theme.AmberGoldSoft
import com.example.ui.theme.CinemaSurface
import com.example.ui.theme.CinemaSurfaceHigh
import com.example.ui.theme.CoralError
import com.example.ui.theme.CoralErrorSoft
import com.example.ui.theme.EmeraldLive
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IvoryText
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sin

data class PermissionStateSnapshot(
    val hasRecordAudio: Boolean,
    val hasOverlayPermission: Boolean,
    val hasNotificationPermission: Boolean
)

@Composable
fun LiveScreen(
    settings: CaptionAppearanceSettings,
    captureStatus: CaptureStatus,
    audioLevel: Float,
    activeCaption: LiveCaptionLine?,
    recentLines: List<LiveCaptionLine>,
    audioDiagnosticWarning: String?,
    isMediaVolumeZero: Boolean,
    aiNotice: String?,
    isAiProcessing: Boolean,
    voskStatuses: Map<String, VoskModelStatus>,
    permissions: PermissionStateSnapshot,
    onRequestRecordAudio: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onStartCapture: () -> Unit,
    onTogglePause: () -> Unit,
    onStopCapture: () -> Unit,
    onClearLiveCaptions: () -> Unit,
    onSelectEngineMode: (CaptionEngineMode) -> Unit,
    onSelectAudioSource: (AudioSourceMode) -> Unit,
    onSwitchToMicNow: () -> Unit,
    onSetMinMediaVolume: () -> Unit,
    onToggleBilingual: (Boolean) -> Unit,
    onDownloadVoskModel: (VoskLanguageModel) -> Unit,
    onOpenSettingsTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val isRunning = captureStatus is CaptureStatus.Listening ||
        captureStatus is CaptureStatus.Paused ||
        captureStatus is CaptureStatus.Starting
    val isPaused = captureStatus is CaptureStatus.Paused

    val selectedVoskModel = VoskLanguageModel.fromId(settings.voskModelId)
    val voskStatus = voskStatuses[selectedVoskModel.id] ?: VoskModelStatus.NotDownloaded
    val needsVoskModel = settings.engineMode == CaptionEngineMode.OFFLINE_VOSK &&
        voskStatus !is VoskModelStatus.Ready

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Cinema Hero Control Card
            item {
                CinemaHeroCard(
                    captureStatus = captureStatus,
                    audioLevel = audioLevel,
                    isRunning = isRunning,
                    isPaused = isPaused,
                    settings = settings,
                    needsVoskModel = needsVoskModel,
                    onStartCapture = onStartCapture,
                    onTogglePause = onTogglePause,
                    onStopCapture = onStopCapture
                )
            }

            // 2. Audio Silent / Bluetooth / Volume-0 Diagnostic Card
            if (!audioDiagnosticWarning.isNullOrBlank()) {
                item {
                    AudioDiagnosticWarningCard(
                        warning = audioDiagnosticWarning,
                        isMediaVolumeZero = isMediaVolumeZero,
                        onSetMinMediaVolume = onSetMinMediaVolume,
                        onSwitchToMicNow = onSwitchToMicNow
                    )
                }
            }

            // 3. Non-fatal AI / Fallback Notice Card (hidden when CaptureStatus.Error is already shown)
            if (!aiNotice.isNullOrBlank() && captureStatus !is CaptureStatus.Error) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CinemaSurfaceHigh),
                        border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Thông báo động cơ",
                                tint = IceCyan
                            )
                            Text(
                                text = aiNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = IvoryText.copy(alpha = 0.9f)
                            )
                        }
                    }
                }
            }

            // 4. Error Banner if any
            if (captureStatus is CaptureStatus.Error) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CoralErrorSoft),
                        border = BorderStroke(1.dp, CoralError.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = "Lỗi",
                                tint = CoralError
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Cần kiểm tra lại",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = IvoryText
                                )
                                Text(
                                    text = captureStatus.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = IvoryText.copy(alpha = 0.9f)
                                )
                            }
                        }
                    }
                }
            }

            // 5. Permission Checklist Card
            if (!permissions.hasRecordAudio || !permissions.hasOverlayPermission || !permissions.hasNotificationPermission) {
                item {
                    PermissionReadinessCard(
                        permissions = permissions,
                        onRequestRecordAudio = onRequestRecordAudio,
                        onRequestOverlayPermission = onRequestOverlayPermission,
                        onRequestNotificationPermission = onRequestNotificationPermission
                    )
                }
            }

            // 6. Engine & Audio Source Quick Selector
            item {
                EngineAndSourceCard(
                    settings = settings,
                    isRunning = isRunning,
                    selectedVoskModel = selectedVoskModel,
                    voskStatus = voskStatus,
                    onSelectEngineMode = onSelectEngineMode,
                    onSelectAudioSource = onSelectAudioSource,
                    onToggleBilingual = onToggleBilingual,
                    onDownloadVoskModel = onDownloadVoskModel,
                    onOpenSettingsTab = onOpenSettingsTab
                )
            }

            // 7. Recent Recognized Lines
            if (recentLines.isNotEmpty()) {
                item {
                    Text(
                        text = "Dòng phụ đề gần đây (${recentLines.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = IvoryText,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(recentLines.reversed(), key = { it.id }) { line ->
                    LiveTranscriptRow(
                        line = line,
                        showOriginal = settings.showOriginalText,
                        onCopy = {
                            clipboard.setText(AnnotatedString(line.vietnameseText))
                        }
                    )
                }
            }
        }

        // Pinned In-App Live Subtitle Stage — always visible without scrolling
        Surface(
            color = ObsidianBlack,
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                HorizontalDivider(color = SlateBorder.copy(alpha = 0.55f))
                if (recentLines.isNotEmpty() || activeCaption != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Khung phụ đề trực tiếp",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateMuted
                        )
                        IconButton(
                            onClick = onClearLiveCaptions,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("clear_live_captions_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ClearAll,
                                contentDescription = "Xóa phụ đề tạm thời",
                                tint = SlateMuted
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CinemaSubtitleOverlayBox(
                        settings = settings,
                        caption = activeCaption,
                        status = captureStatus,
                        audioLevel = audioLevel,
                        diagnosticWarning = audioDiagnosticWarning,
                        aiNotice = if (captureStatus is CaptureStatus.Error) null else aiNotice,
                        isAiProcessing = isAiProcessing,
                        isPreview = true
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioDiagnosticWarningCard(
    warning: String,
    isMediaVolumeZero: Boolean,
    onSetMinMediaVolume: () -> Unit,
    onSwitchToMicNow: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = AmberGoldSoft),
        border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = "Cảnh báo âm thanh",
                    tint = AmberGold
                )
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = IvoryText
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isMediaVolumeZero) {
                    Button(
                        onClick = onSetMinMediaVolume,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberGold,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("set_min_volume_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Bật mức 1", maxLines = 1, softWrap = false)
                    }
                }

                OutlinedButton(
                    onClick = onSwitchToMicNow,
                    border = BorderStroke(1.dp, IceCyan),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("switch_to_mic_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = IceCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Dùng Micro", color = IceCyan, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun CinemaHeroCard(
    captureStatus: CaptureStatus,
    audioLevel: Float,
    isRunning: Boolean,
    isPaused: Boolean,
    settings: CaptionAppearanceSettings,
    needsVoskModel: Boolean,
    onStartCapture: () -> Unit,
    onTogglePause: () -> Unit,
    onStopCapture: () -> Unit
) {
    val animatedLevel by animateFloatAsState(
        targetValue = if (isRunning && !isPaused) audioLevel else 0f,
        animationSpec = spring(),
        label = "audioLevel"
    )
    val levelPercent = (animatedLevel * 100f).roundToInt().coerceIn(0, 100)

    val displayBadge = when (captureStatus) {
        is CaptureStatus.Listening -> captureStatus.engineMode.badge
        is CaptureStatus.Paused -> captureStatus.engineMode.badge
        else -> settings.engineMode.badge
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurface),
        border = BorderStroke(
            1.dp,
            if (isRunning && !isPaused) AmberGold.copy(alpha = 0.55f) else SlateBorder
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            AsyncResourceImage(
                resId = R.drawable.img_cinema_wave_hero_1796785432572,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = if (isRunning) 0.34f else 0.20f,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ObsidianBlack.copy(alpha = 0.45f),
                                CinemaSurface.copy(alpha = 0.94f)
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isPaused -> AmberGold
                                        isRunning -> EmeraldLive
                                        else -> SlateMuted
                                    }
                                )
                        )
                        Text(
                            text = when (captureStatus) {
                                is CaptureStatus.Listening -> "ĐANG TẠO • ${captureStatus.audioSource.title.uppercase()}"
                                is CaptureStatus.Paused -> "ĐANG TẠM DỪNG"
                                is CaptureStatus.Starting -> "ĐANG KHỞI ĐỘNG..."
                                is CaptureStatus.Error -> "CHƯA CHẠY"
                                CaptureStatus.Idle -> "SẴN SÀNG THU ÂM HỆ THỐNG"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isRunning && !isPaused) EmeraldLive else IceCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = AmberGoldSoft,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = displayBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberGold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Phụ Đề Hệ Thống Trực Tiếp",
                        style = MaterialTheme.typography.headlineMedium,
                        color = IvoryText
                    )
                    Text(
                        text = "Hiển thị phụ đề Tiếng Việt ở đáy màn hình khi chuyển sang ứng dụng khác.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AudioWaveformBar(
                        level = animatedLevel,
                        active = isRunning && !isPaused,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                    )
                    Text(
                        text = if (isRunning && !isPaused) "Tín hiệu: $levelPercent%" else "0%",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (levelPercent > 4 && isRunning && !isPaused) EmeraldLive else SlateMuted,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                if (!isRunning) {
                    Button(
                        onClick = onStartCapture,
                        enabled = !needsVoskModel,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberGold,
                            contentColor = ObsidianBlack
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("start_caption_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (needsVoskModel) {
                                "Tải mô hình Offline bên dưới để bắt đầu"
                            } else {
                                "Bắt đầu tạo phụ đề"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onTogglePause,
                            border = BorderStroke(1.dp, AmberGold),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("pause_caption_button")
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = null,
                                tint = AmberGold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isPaused) "Tiếp tục" else "Tạm dừng",
                                color = AmberGold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Button(
                            onClick = onStopCapture,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CoralError,
                                contentColor = IvoryText
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("stop_caption_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "Dừng", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioWaveformBar(
    level: Float,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barCount = 28
        val gap = 4.dp.toPx()
        val totalGap = gap * (barCount - 1)
        val barWidth = ((size.width - totalGap) / barCount).coerceAtLeast(2f)
        val centerY = size.height / 2f

        for (i in 0 until barCount) {
            val waveShape = 0.45f + 0.55f * kotlin.math.abs(sin((i * 0.55f).toDouble())).toFloat()
            val normalizedHeight = if (active) {
                (0.14f + level * waveShape * 0.86f).coerceIn(0.12f, 1f)
            } else {
                0.12f
            }
            val barHeight = size.height * normalizedHeight
            val x = i * (barWidth + gap)
            val top = centerY - barHeight / 2f
            val color = if (active) {
                if (i % 2 == 0) AmberGold else IceCyan
            } else {
                SlateBorder
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun PermissionReadinessCard(
    permissions: PermissionStateSnapshot,
    onRequestRecordAudio: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurface),
        border = BorderStroke(1.dp, SlateBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Thiết lập quyền cần thiết",
                style = MaterialTheme.typography.titleMedium,
                color = IvoryText
            )

            PermissionItemRow(
                icon = Icons.Default.Mic,
                title = "Quyền thu âm thanh",
                subtitle = "Bắt buộc bởi Android khi đọc luồng âm thanh nội bộ",
                granted = permissions.hasRecordAudio,
                testTag = "grant_audio_permission_button",
                onGrant = onRequestRecordAudio
            )

            PermissionItemRow(
                icon = Icons.Default.Layers,
                title = "Hiển thị trên ứng dụng khác",
                subtitle = "Hiện thanh phụ đề nổi ở cạnh dưới màn hình",
                granted = permissions.hasOverlayPermission,
                testTag = "grant_overlay_permission_button",
                onGrant = onRequestOverlayPermission
            )

            if (!permissions.hasNotificationPermission) {
                PermissionItemRow(
                    icon = Icons.Default.NotificationsActive,
                    title = "Thông báo dịch vụ nền",
                    subtitle = "Giữ dịch vụ tạo phụ đề hoạt động ổn định trên Android 13+",
                    granted = false,
                    testTag = "grant_notification_permission_button",
                    onGrant = onRequestNotificationPermission
                )
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    testTag: String,
    onGrant: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (granted) EmeraldLive else AmberGold
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = IvoryText)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = SlateMuted)
        }
        if (granted) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Đã cấp",
                tint = EmeraldLive
            )
        } else {
            OutlinedButton(
                onClick = onGrant,
                border = BorderStroke(1.dp, AmberGold),
                modifier = Modifier
                    .height(48.dp)
                    .testTag(testTag)
            ) {
                Text("Cấp quyền", color = AmberGold, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun EngineAndSourceCard(
    settings: CaptionAppearanceSettings,
    isRunning: Boolean,
    selectedVoskModel: VoskLanguageModel,
    voskStatus: VoskModelStatus,
    onSelectEngineMode: (CaptionEngineMode) -> Unit,
    onSelectAudioSource: (AudioSourceMode) -> Unit,
    onToggleBilingual: (Boolean) -> Unit,
    onDownloadVoskModel: (VoskLanguageModel) -> Unit,
    onOpenSettingsTab: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurface),
        border = BorderStroke(1.dp, SlateBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Động cơ AI & Nguồn thu",
                    style = MaterialTheme.typography.titleMedium,
                    color = IvoryText,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                OutlinedButton(
                    onClick = onOpenSettingsTab,
                    border = BorderStroke(1.dp, SlateBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("open_size_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Subtitles,
                        contentDescription = null,
                        tint = IceCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Cỡ chữ", color = IceCyan, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CaptionEngineMode.entries.forEach { mode ->
                    val selected = settings.engineMode == mode
                    FilterChip(
                        selected = selected,
                        enabled = !isRunning,
                        onClick = { onSelectEngineMode(mode) },
                        label = {
                            Text(
                                text = when (mode) {
                                    CaptionEngineMode.CLOUD_GEMINI -> "Cloud"
                                    CaptionEngineMode.HYBRID_VOSK_GEMINI -> "Kết hợp"
                                    CaptionEngineMode.OFFLINE_VOSK -> "Offline"
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = when (mode) {
                                    CaptionEngineMode.CLOUD_GEMINI -> Icons.Default.AutoAwesome
                                    CaptionEngineMode.HYBRID_VOSK_GEMINI -> Icons.Default.GraphicEq
                                    CaptionEngineMode.OFFLINE_VOSK -> Icons.Default.OfflineBolt
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AmberGoldSoft,
                            selectedLabelColor = AmberGold,
                            selectedLeadingIconColor = AmberGold
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("engine_chip_${mode.name.lowercase()}")
                    )
                }
            }

            Text(
                text = settings.engineMode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = SlateMuted
            )

            AnimatedVisibility(visible = settings.engineMode != CaptionEngineMode.CLOUD_GEMINI && voskStatus !is VoskModelStatus.Ready) {
                Surface(
                    color = CinemaSurfaceHigh,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (settings.engineMode == CaptionEngineMode.HYBRID_VOSK_GEMINI) {
                                "Tải gói Offline: ${selectedVoskModel.displayName} (${selectedVoskModel.sizeLabel}) để tạo phụ đề trực tiếp trên máy"
                            } else {
                                "Cần mô hình Offline: ${selectedVoskModel.displayName} (${selectedVoskModel.sizeLabel})"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = IvoryText
                        )
                        when (voskStatus) {
                            is VoskModelStatus.Downloading -> {
                                LinearProgressIndicator(
                                    progress = { voskStatus.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = IceCyan
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Đang tải %.1f / %.1f MB...",
                                        voskStatus.downloadedMb,
                                        voskStatus.totalMb
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = IceCyan
                                )
                            }
                            is VoskModelStatus.Extracting -> {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = AmberGold
                                )
                                Text(
                                    text = "Đang giải nén mô hình vào bộ nhớ máy...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberGold
                                )
                            }
                            is VoskModelStatus.Error -> {
                                Text(
                                    text = voskStatus.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CoralError
                                )
                                OutlinedButton(
                                    onClick = { onDownloadVoskModel(selectedVoskModel) },
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, tint = IceCyan)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Thử tải lại", color = IceCyan)
                                }
                            }
                            else -> {
                                Button(
                                    onClick = { onDownloadVoskModel(selectedVoskModel) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = IceCyan,
                                        contentColor = ObsidianBlack
                                    ),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("download_vosk_inline_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Tải mô hình (${selectedVoskModel.sizeLabel})")
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AudioSourceMode.entries.forEach { src ->
                    FilterChip(
                        selected = settings.audioSourceMode == src,
                        enabled = !isRunning,
                        onClick = { onSelectAudioSource(src) },
                        label = {
                            Text(
                                text = when (src) {
                                    AudioSourceMode.SYSTEM_AUDIO -> "Hệ thống"
                                    AudioSourceMode.MICROPHONE -> "Micro"
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (src == AudioSourceMode.SYSTEM_AUDIO) {
                                    Icons.Default.VolumeUp
                                } else {
                                    Icons.Default.Mic
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("source_chip_${src.name.lowercase()}")
                    )
                }
            }

            FilterChip(
                selected = settings.showOriginalText,
                onClick = { onToggleBilingual(!settings.showOriginalText) },
                label = {
                    Text(
                        if (settings.showOriginalText) {
                            "Song ngữ: Hiện cả câu gốc + Tiếng Việt"
                        } else {
                            "Chỉ hiện bản dịch Tiếng Việt"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Translate,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("toggle_bilingual_chip")
            )
        }
    }
}

@Composable
private fun LiveTranscriptRow(
    line: LiveCaptionLine,
    showOriginal: Boolean,
    onCopy: () -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurfaceHigh),
        border = BorderStroke(1.dp, SlateBorder.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = timeFormat.format(Date(line.timestampMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateMuted
                    )
                    Text(
                        text = "${line.detectedLanguage} • ${line.engineTag}",
                        style = MaterialTheme.typography.labelSmall,
                        color = IceCyan
                    )
                }
                if (showOriginal && line.originalText.isNotBlank() &&
                    !line.originalText.equals(line.vietnameseText, ignoreCase = true)
                ) {
                    Text(
                        text = line.originalText,
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                }
                Text(
                    text = line.vietnameseText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = IvoryText
                )
            }
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Sao chép phụ đề",
                    tint = SlateMuted
                )
            }
        }
    }
}
