package com.example.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.data.CaptionAppearanceSettings
import com.example.data.CaptureStatus
import com.example.data.LiveCaptionLine
import com.example.service.CaptionRuntimeBus
import com.example.ui.theme.AmberGold
import com.example.ui.theme.BeVietnamProFamily
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldLive
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IvoryText
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PhuDeAiTheme
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateMuted
import kotlin.math.roundToInt

private const val TAG = "BottomSubtitleOverlay"

class BottomSubtitleOverlayManager(
    private val context: Context,
    private val onTogglePause: () -> Unit,
    private val onClearCaptions: () -> Unit,
    private val onHideOverlay: () -> Unit,
    private val onDragOffsetChanged: (Int) -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun show(initialBottomMarginDp: Int) {
        if (!canDrawOverlays()) {
            Log.w(TAG, "Cannot draw overlay: SYSTEM_ALERT_WINDOW not granted.")
            return
        }
        if (composeView != null) {
            updateBottomMargin(initialBottomMarginDp)
            return
        }

        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val params = createLayoutParams(initialBottomMarginDp)
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                PhuDeAiTheme {
                    val settings by CaptionRuntimeBus.latestSettings.collectAsStateWithLifecycle()
                    val caption by CaptionRuntimeBus.activeCaption.collectAsStateWithLifecycle()
                    val status by CaptionRuntimeBus.captureStatus.collectAsStateWithLifecycle()
                    val audioLevel by CaptionRuntimeBus.audioLevel.collectAsStateWithLifecycle()
                    val diagnosticWarning by CaptionRuntimeBus.audioDiagnosticWarning.collectAsStateWithLifecycle()
                    val aiNotice by CaptionRuntimeBus.aiNotice.collectAsStateWithLifecycle()
                    val isAiProcessing by CaptionRuntimeBus.isAiProcessing.collectAsStateWithLifecycle()

                    val activeBadge = when (val st = status) {
                        is CaptureStatus.Listening -> st.engineMode.badge
                        is CaptureStatus.Paused -> st.engineMode.badge
                        else -> settings.engineMode.badge
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        CinemaSubtitleOverlayBox(
                            settings = settings,
                            caption = caption,
                            isPaused = status is CaptureStatus.Paused,
                            audioLevel = audioLevel,
                            diagnosticWarning = diagnosticWarning,
                            aiNotice = aiNotice,
                            isAiProcessing = isAiProcessing,
                            activeEngineBadge = activeBadge,
                            onTogglePause = onTogglePause,
                            onClearCaptions = onClearCaptions,
                            onOpenApp = {
                                val launchIntent = Intent(context, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                }
                                context.startActivity(launchIntent)
                            },
                            onCloseOverlay = onHideOverlay,
                            onVerticalDrag = { deltaPx ->
                                val currentParams = this@BottomSubtitleOverlayManager.layoutParams
                                    ?: return@CinemaSubtitleOverlayBox
                                val density = context.resources.displayMetrics.density
                                val minPx = (12 * density).roundToInt()
                                val maxPx = (240 * density).roundToInt()
                                val nextY = (currentParams.y - deltaPx.roundToInt()).coerceIn(minPx, maxPx)
                                if (nextY != currentParams.y) {
                                    currentParams.y = nextY
                                    runCatching { windowManager.updateViewLayout(this@apply, currentParams) }
                                    onDragOffsetChanged((nextY / density).roundToInt())
                                }
                            }
                        )
                    }
                }
            }
        }

        runCatching {
            windowManager.addView(view, params)
            composeView = view
            lifecycleOwner = owner
            layoutParams = params
        }.onFailure { e ->
            Log.e(TAG, "Failed to attach overlay view", e)
            owner.onDestroy()
        }
    }

    fun updateBottomMargin(bottomMarginDp: Int) {
        val view = composeView ?: return
        val params = layoutParams ?: return
        val targetPx = dpToPx(bottomMarginDp)
        if (params.y != targetPx) {
            params.y = targetPx
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    fun hide() {
        val view = composeView ?: return
        runCatching { windowManager.removeView(view) }
        lifecycleOwner?.onDestroy()
        composeView = null
        lifecycleOwner = null
        layoutParams = null
    }

    private fun createLayoutParams(bottomMarginDp: Int): WindowManager.LayoutParams {
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dpToPx(bottomMarginDp)
        }
    }

    private fun dpToPx(dp: Int): Int {
        val density = context.resources.displayMetrics.density
        return (dp * density).roundToInt()
    }
}

@Composable
fun CinemaSubtitleOverlayBox(
    settings: CaptionAppearanceSettings,
    caption: LiveCaptionLine?,
    isPaused: Boolean,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    diagnosticWarning: String? = null,
    aiNotice: String? = null,
    isAiProcessing: Boolean = false,
    activeEngineBadge: String? = null,
    isPreview: Boolean = false,
    onTogglePause: () -> Unit = {},
    onClearCaptions: () -> Unit = {},
    onOpenApp: () -> Unit = {},
    onCloseOverlay: () -> Unit = {},
    onVerticalDrag: (Float) -> Unit = {}
) {
    var controlsExpanded by remember { mutableStateOf(false) }

    val primaryText = when {
        isPaused -> "Phụ đề đang tạm dừng — chạm để điều khiển"
        caption != null && caption.vietnameseText.isNotBlank() -> caption.vietnameseText
        !diagnosticWarning.isNullOrBlank() -> diagnosticWarning
        isAiProcessing -> "Đã thu giọng nói — đang dịch sang Tiếng Việt..."
        !aiNotice.isNullOrBlank() -> aiNotice
        else -> "Đang lắng nghe âm thanh hệ thống..."
    }
    val secondaryText = if (
        settings.showOriginalText &&
        !isPaused &&
        caption != null &&
        caption.originalText.isNotBlank() &&
        !caption.originalText.equals(caption.vietnameseText, ignoreCase = true)
    ) {
        caption.originalText
    } else {
        null
    }

    val isShowingDiagnosticOnly = caption == null && !isPaused && !diagnosticWarning.isNullOrBlank()
    val signalPercent = (audioLevel * 100).roundToInt()

    Surface(
        modifier = modifier
            .fillMaxWidth(settings.overlayWidthFraction)
            .pointerInput(isPreview) {
                if (!isPreview) {
                    detectVerticalDragGestures { _, dragAmount ->
                        onVerticalDrag(dragAmount)
                    }
                }
            }
            .clickable { if (!isPreview) controlsExpanded = !controlsExpanded }
            .semantics { contentDescription = "Khung phụ đề trực tiếp" },
        shape = RoundedCornerShape(16.dp),
        color = ObsidianBlack.copy(alpha = settings.backgroundOpacity),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isShowingDiagnosticOnly -> CoralError.copy(alpha = 0.7f)
                isPaused -> AmberGold.copy(alpha = 0.65f)
                else -> SlateBorder.copy(alpha = 0.8f)
            }
        ),
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isShowingDiagnosticOnly -> CoralError
                                    isPaused -> AmberGold
                                    audioLevel > 0.04f -> EmeraldLive
                                    else -> IceCyan.copy(alpha = 0.7f)
                                }
                            )
                    )
                    Text(
                        text = buildString {
                            append(caption?.detectedLanguage?.ifBlank { "AUTO" } ?: "AUTO")
                            append(" • ")
                            append(caption?.engineTag ?: activeEngineBadge ?: settings.engineMode.badge)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = IceCyan
                    )
                }

                Box(
                    modifier = Modifier
                        .width(32.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(SlateMuted.copy(alpha = 0.45f))
                )

                Text(
                    text = when {
                        isPaused -> "TẠM DỪNG"
                        isShowingDiagnosticOnly -> "CẢNH BÁO • 0%"
                        isAiProcessing -> "ĐANG DỊCH..."
                        caption?.isPartial == true -> "ĐANG GHI"
                        caption == null -> "TRỰC TIẾP • $signalPercent%"
                        else -> "TRỰC TIẾP"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        isShowingDiagnosticOnly -> CoralError
                        isPaused -> AmberGold
                        isAiProcessing -> IceCyan
                        else -> SlateMuted
                    }
                )
            }

            if (secondaryText != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = secondaryText,
                    fontFamily = BeVietnamProFamily,
                    fontSize = (settings.fontSizeSp * 0.78f).coerceAtLeast(12f).sp,
                    lineHeight = (settings.fontSizeSp * 1.05f).sp,
                    color = Color(0xFFB7C4D8),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontStyle = if (caption?.isPartial == true) FontStyle.Italic else FontStyle.Normal
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = primaryText,
                fontFamily = BeVietnamProFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (isShowingDiagnosticOnly) 13.sp else settings.fontSizeSp.sp,
                lineHeight = if (isShowingDiagnosticOnly) 18.sp else (settings.fontSizeSp * 1.32f).sp,
                color = when {
                    isShowingDiagnosticOnly -> AmberGold
                    caption == null && !isPaused -> SlateMuted
                    else -> IvoryText
                },
                textAlign = TextAlign.Center,
                maxLines = settings.maxLines,
                overflow = TextOverflow.Ellipsis
            )

            AnimatedVisibility(
                visible = controlsExpanded && !isPreview,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onTogglePause,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) "Tiếp tục phụ đề" else "Tạm dừng phụ đề",
                            tint = AmberGold
                        )
                    }
                    IconButton(
                        onClick = onClearCaptions,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ClearAll,
                            contentDescription = "Xóa phụ đề hiện tại",
                            tint = IvoryText
                        )
                    }
                    IconButton(
                        onClick = onOpenApp,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = "Mở ứng dụng Phụ Đề AI",
                            tint = IceCyan
                        )
                    }
                    IconButton(
                        onClick = onCloseOverlay,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Ẩn khung phụ đề nổi",
                            tint = SlateMuted
                        )
                    }
                }
            }
        }
    }
}
