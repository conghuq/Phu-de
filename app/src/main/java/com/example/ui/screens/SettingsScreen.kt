package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.AsyncResourceImage
import com.example.R
import com.example.data.CaptionAppearanceSettings
import com.example.data.CaptureStatus
import com.example.data.LiveCaptionLine
import com.example.data.VoskLanguageModel
import com.example.data.VoskModelStatus
import com.example.overlay.CinemaSubtitleOverlayBox
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CinemaSurface
import com.example.ui.theme.CinemaSurfaceHigh
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldLive
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IvoryText
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateMuted
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: CaptionAppearanceSettings,
    voskStatuses: Map<String, VoskModelStatus>,
    onFontSizeChange: (Float) -> Unit,
    onOverlayWidthChange: (Float) -> Unit,
    onMaxLinesChange: (Int) -> Unit,
    onBottomMarginChange: (Int) -> Unit,
    onBackgroundOpacityChange: (Float) -> Unit,
    onShowOriginalChange: (Boolean) -> Unit,
    onShowOverlayChange: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
    onSelectVoskModel: (VoskLanguageModel) -> Unit,
    onDownloadVoskModel: (VoskLanguageModel) -> Unit,
    onDeleteVoskModel: (VoskLanguageModel) -> Unit,
    modifier: Modifier = Modifier
) {
    val sampleCaption = remember(settings.engineMode) {
        LiveCaptionLine(
            id = 1L,
            timestampMs = 0L,
            detectedLanguage = "EN",
            originalText = "This system audio caption engine translates speech in real time.",
            vietnameseText = "Bộ tạo phụ đề âm thanh hệ thống đang dịch lời nói theo thời gian thực.",
            isPartial = false,
            engineTag = settings.engineMode.badge
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cài đặt phụ đề",
                        style = MaterialTheme.typography.headlineMedium,
                        color = IvoryText
                    )
                    OutlinedButton(
                        onClick = onResetDefaults,
                        border = BorderStroke(1.dp, SlateBorder),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("reset_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = IceCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Mặc định", color = IceCyan)
                    }
                }
            }

            // 1. Live Cinema Preview Box
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = CinemaSurface),
                    border = BorderStroke(1.dp, SlateBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Xem trước khung phụ đề dưới màn hình",
                            style = MaterialTheme.typography.labelLarge,
                            color = IceCyan
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            AsyncResourceImage(
                                resId = R.drawable.img_cinema_wave_hero_1796785432572,
                                contentDescription = "Nền xem trước phụ đề",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.matchParentSize()
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                ObsidianBlack.copy(alpha = 0.25f),
                                                ObsidianBlack.copy(alpha = 0.72f)
                                            )
                                        )
                                    )
                            )
                            CinemaSubtitleOverlayBox(
                                settings = settings,
                                caption = sampleCaption,
                                status = CaptureStatus.Listening(settings.engineMode, settings.audioSourceMode),
                                audioLevel = 0.65f,
                                isPreview = true,
                                modifier = Modifier.padding(
                                    bottom = (settings.bottomMarginDp / 4f).coerceIn(6f, 36f).dp
                                )
                            )
                        }
                    }
                }
            }

            // 2. Size & Position Sliders
            item {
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
                        Text(
                            text = "Kích thước & Vị trí khung phụ đề",
                            style = MaterialTheme.typography.titleMedium,
                            color = IvoryText
                        )

                        SettingSliderItem(
                            label = "Cỡ chữ phụ đề",
                            valueText = "${settings.fontSizeSp.roundToInt()} sp",
                            value = settings.fontSizeSp,
                            valueRange = 14f..30f,
                            testTag = "slider_font_size",
                            onValueChange = onFontSizeChange
                        )

                        SettingSliderItem(
                            label = "Chiều rộng khung",
                            valueText = "${(settings.overlayWidthFraction * 100).roundToInt()}%",
                            value = settings.overlayWidthFraction,
                            valueRange = 0.70f..0.98f,
                            testTag = "slider_overlay_width",
                            onValueChange = onOverlayWidthChange
                        )

                        SettingSliderItem(
                            label = "Số dòng tối đa",
                            valueText = "${settings.maxLines} dòng",
                            value = settings.maxLines.toFloat(),
                            valueRange = 2f..5f,
                            steps = 2,
                            testTag = "slider_max_lines",
                            onValueChange = { onMaxLinesChange(it.roundToInt()) }
                        )

                        SettingSliderItem(
                            label = "Khoảng cách cạnh dưới",
                            valueText = "${settings.bottomMarginDp} dp",
                            value = settings.bottomMarginDp.toFloat(),
                            valueRange = 12f..180f,
                            testTag = "slider_bottom_margin",
                            onValueChange = { onBottomMarginChange(it.roundToInt()) }
                        )

                        SettingSliderItem(
                            label = "Độ mờ nền tối",
                            valueText = "${(settings.backgroundOpacity * 100).roundToInt()}%",
                            value = settings.backgroundOpacity,
                            valueRange = 0.35f..0.95f,
                            testTag = "slider_background_opacity",
                            onValueChange = onBackgroundOpacityChange
                        )
                    }
                }
            }

            // 3. Display Toggles
            item {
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
                        Text(
                            text = "Tùy chọn hiển thị",
                            style = MaterialTheme.typography.titleMedium,
                            color = IvoryText
                        )

                        SettingSwitchRow(
                            title = "Hiện phụ đề nổi trên mọi ứng dụng",
                            subtitle = "Hiển thị thanh phụ đề ở dưới màn hình khi mở YouTube, trình duyệt...",
                            checked = settings.showOverlay,
                            testTag = "switch_show_overlay",
                            onCheckedChange = onShowOverlayChange
                        )

                        SettingSwitchRow(
                            title = "Hiển thị song ngữ (Gốc + Tiếng Việt)",
                            subtitle = "Hiển thị thêm câu gốc phía trên bản dịch Tiếng Việt",
                            checked = settings.showOriginalText,
                            testTag = "switch_show_original",
                            onCheckedChange = onShowOriginalChange
                        )
                    }
                }
            }

            // 4. Offline Vosk Model Manager
            item {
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
                        Text(
                            text = "Mô hình AI ngoại tuyến (Vosk)",
                            style = MaterialTheme.typography.titleMedium,
                            color = IvoryText
                        )
                        Text(
                            text = "Tải mô hình về bộ nhớ máy để dùng chế độ Offline AI hoặc Kết hợp với độ trễ gần như bằng 0.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateMuted
                        )

                        VoskLanguageModel.entries.forEach { model ->
                            val status = voskStatuses[model.id] ?: VoskModelStatus.NotDownloaded
                            val selected = settings.voskModelId == model.id
                            VoskModelCardRow(
                                model = model,
                                status = status,
                                selected = selected,
                                onSelect = { onSelectVoskModel(model) },
                                onDownload = { onDownloadVoskModel(model) },
                                onDelete = { onDeleteVoskModel(model) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSliderItem(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    testTag: String,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = IvoryText)
            Text(text = valueText, style = MaterialTheme.typography.labelSmall, color = AmberGold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = AmberGold,
                activeTrackColor = AmberGold,
                inactiveTrackColor = SlateBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = IvoryText)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = SlateMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianBlack,
                checkedTrackColor = AmberGold
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun VoskModelCardRow(
    model: VoskLanguageModel,
    status: VoskModelStatus,
    selected: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurfaceHigh),
        border = BorderStroke(
            1.dp,
            if (selected) AmberGold.copy(alpha = 0.65f) else SlateBorder.copy(alpha = 0.7f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RadioButton(
                    selected = selected,
                    onClick = onSelect,
                    colors = RadioButtonDefaults.colors(selectedColor = AmberGold)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = IvoryText
                    )
                    Text(
                        text = "Dung lượng ${model.sizeLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                }

                when (status) {
                    is VoskModelStatus.Ready -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Đã tải sẵn",
                            tint = EmeraldLive
                        )
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Xóa mô hình ${model.displayName}",
                                tint = CoralError
                            )
                        }
                    }
                    is VoskModelStatus.Downloading, is VoskModelStatus.Extracting -> Unit
                    else -> {
                        Button(
                            onClick = onDownload,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = IceCyan,
                                contentColor = ObsidianBlack
                            ),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Tải")
                        }
                    }
                }
            }

            if (status is VoskModelStatus.Downloading) {
                LinearProgressIndicator(
                    progress = { status.progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = IceCyan
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "Đang tải %.1f / %.1f MB...",
                        status.downloadedMb,
                        status.totalMb
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = IceCyan
                )
            } else if (status is VoskModelStatus.Extracting) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = AmberGold
                )
                Text(
                    text = "Đang giải nén...",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberGold
                )
            } else if (status is VoskModelStatus.Error) {
                Text(
                    text = status.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = CoralError
                )
            }
        }
    }
}
