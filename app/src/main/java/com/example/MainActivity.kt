package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.configureAppCheck
import com.example.data.AudioSourceMode
import com.example.service.CaptionRuntimeBus
import com.example.ui.CaptionViewModel
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.LiveScreen
import com.example.ui.screens.PermissionStateSnapshot
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AmberGold
import com.example.ui.theme.AmberGoldSoft
import com.example.ui.theme.CinemaSurface
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IvoryText
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PhuDeAiTheme
import com.example.ui.theme.SlateMuted

private const val ROUTE_LIVE = "live"
private const val ROUTE_HISTORY = "history"
private const val ROUTE_SETTINGS = "settings"

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val NAV_TABS = listOf(
    NavTab(
        route = ROUTE_LIVE,
        labelRes = R.string.nav_live,
        selectedIcon = Icons.Filled.Subtitles,
        unselectedIcon = Icons.Outlined.Subtitles,
        testTag = "nav_tab_live"
    ),
    NavTab(
        route = ROUTE_HISTORY,
        labelRes = R.string.nav_history,
        selectedIcon = Icons.Filled.History,
        unselectedIcon = Icons.Outlined.History,
        testTag = "nav_tab_history"
    ),
    NavTab(
        route = ROUTE_SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings"
    )
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before rendering UI or creating ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            PhuDeAiTheme {
                PhuDeAiApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }
}

@Composable
private fun PhuDeAiApp(viewModel: CaptionViewModel = viewModel()) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val captureStatus by viewModel.captureStatus.collectAsStateWithLifecycle()
    val audioLevel by viewModel.audioLevel.collectAsStateWithLifecycle()
    val activeCaption by viewModel.activeCaption.collectAsStateWithLifecycle()
    val recentLines by viewModel.recentLines.collectAsStateWithLifecycle()
    val audioDiagnosticWarning by viewModel.audioDiagnosticWarning.collectAsStateWithLifecycle()
    val isMediaVolumeZero by viewModel.isMediaVolumeZero.collectAsStateWithLifecycle()
    val aiNotice by viewModel.aiNotice.collectAsStateWithLifecycle()
    val isAiProcessing by viewModel.isAiProcessing.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val voskStatuses by viewModel.voskStatuses.collectAsStateWithLifecycle()

    var showMutedDialog by remember { mutableStateOf(false) }

    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> CaptionRuntimeBus.updateAppForeground(true)
                Lifecycle.Event.ON_RESUME -> {
                    CaptionRuntimeBus.updateAppForeground(true)
                    permissionRefreshTick++
                }
                Lifecycle.Event.ON_STOP -> CaptionRuntimeBus.updateAppForeground(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            CaptionRuntimeBus.updateAppForeground(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissions = remember(permissionRefreshTick) {
        readPermissionSnapshot(context)
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.startSystemAudioCapture(result.resultCode, data)
        }
    }

    val launchSystemOrMicCapture: (Boolean) -> Unit = { bypassMuteCheck ->
        if (settings.audioSourceMode == AudioSourceMode.SYSTEM_AUDIO) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val mediaVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (!bypassMuteCheck && mediaVol <= 0) {
                showMutedDialog = true
            } else {
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
            }
        } else {
            viewModel.startMicrophoneCapture()
        }
    }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionRefreshTick++
        if (granted) {
            launchSystemOrMicCapture(false)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        permissionRefreshTick++
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        permissionRefreshTick++
    }

    val requestOverlayPermission = {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        overlayPermissionLauncher.launch(intent)
    }

    val handleStartRequested = {
        val latestPerms = readPermissionSnapshot(context)
        if (!latestPerms.hasRecordAudio) {
            recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            if (!latestPerms.hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            launchSystemOrMicCapture(false)
        }
    }

    if (showMutedDialog) {
        AlertDialog(
            onDismissRequest = { showMutedDialog = false },
            containerColor = CinemaSurface,
            title = {
                Text(
                    text = "Âm lượng Media đang tắt (0%)",
                    color = IvoryText,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "Hệ điều hành Android tự động ngắt luồng âm thanh nội bộ về 0% khi âm lượng Media bằng 0. " +
                        "Để có phụ đề mà vẫn giữ yên tĩnh tối đa, hãy chọn:",
                    color = SlateMuted,
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            showMutedDialog = false
                            viewModel.setMinimumMediaVolume()
                            launchSystemOrMicCapture(true)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberGold,
                            contentColor = ObsidianBlack
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Bật mức 1 (Siêu nhỏ) & Bắt đầu")
                    }

                    OutlinedButton(
                        onClick = {
                            showMutedDialog = false
                            viewModel.updateAudioSourceMode(AudioSourceMode.MICROPHONE)
                            viewModel.startMicrophoneCapture()
                        },
                        border = BorderStroke(1.dp, IceCyan),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = IceCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Chuyển sang Micro", color = IceCyan)
                    }

                    TextButton(
                        onClick = {
                            showMutedDialog = false
                            launchSystemOrMicCapture(true)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Vẫn chạy ở mức 0%", color = SlateMuted)
                    }
                }
            }
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_LIVE

    val navigateToTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = ObsidianBlack,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = CinemaSurface
                    ) {
                        NAV_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AmberGold,
                                    selectedTextColor = AmberGold,
                                    indicatorColor = AmberGoldSoft,
                                    unselectedIconColor = SlateMuted,
                                    unselectedTextColor = SlateMuted
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = CinemaSurface) {
                        NAV_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = AmberGold,
                                    selectedTextColor = AmberGold,
                                    indicatorColor = AmberGoldSoft,
                                    unselectedIconColor = SlateMuted,
                                    unselectedTextColor = SlateMuted
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_LIVE,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_LIVE) {
                        LiveScreen(
                            settings = settings,
                            captureStatus = captureStatus,
                            audioLevel = audioLevel,
                            activeCaption = activeCaption,
                            recentLines = recentLines,
                            audioDiagnosticWarning = audioDiagnosticWarning,
                            isMediaVolumeZero = isMediaVolumeZero,
                            aiNotice = aiNotice,
                            isAiProcessing = isAiProcessing,
                            voskStatuses = voskStatuses,
                            permissions = permissions,
                            onRequestRecordAudio = {
                                recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onRequestOverlayPermission = requestOverlayPermission,
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onStartCapture = handleStartRequested,
                            onTogglePause = { viewModel.togglePause() },
                            onStopCapture = { viewModel.stopCapture() },
                            onClearLiveCaptions = { viewModel.clearLiveCaptions() },
                            onSelectEngineMode = { viewModel.updateEngineMode(it) },
                            onSelectAudioSource = { viewModel.updateAudioSourceMode(it) },
                            onSwitchToMicNow = {
                                viewModel.updateAudioSourceMode(AudioSourceMode.MICROPHONE)
                                val latestPerms = readPermissionSnapshot(context)
                                if (latestPerms.hasRecordAudio) {
                                    viewModel.startMicrophoneCapture()
                                } else {
                                    recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onSetMinMediaVolume = { viewModel.setMinimumMediaVolume() },
                            onToggleBilingual = { viewModel.updateShowOriginalText(it) },
                            onDownloadVoskModel = { viewModel.downloadVoskModel(it) },
                            onOpenSettingsTab = { navigateToTab(ROUTE_SETTINGS) }
                        )
                    }

                    composable(ROUTE_HISTORY) {
                        HistoryScreen(
                            sessions = sessions,
                            formatSrt = { viewModel.formatSessionAsSrt(it) },
                            formatPlainText = { viewModel.formatSessionAsPlainText(it) },
                            onDeleteSession = { viewModel.deleteSession(it) },
                            onClearAll = { viewModel.clearAllHistory() }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            settings = settings,
                            voskStatuses = voskStatuses,
                            onFontSizeChange = { viewModel.updateFontSize(it) },
                            onOverlayWidthChange = { viewModel.updateOverlayWidth(it) },
                            onMaxLinesChange = { viewModel.updateMaxLines(it) },
                            onBottomMarginChange = { viewModel.updateBottomMargin(it) },
                            onBackgroundOpacityChange = { viewModel.updateBackgroundOpacity(it) },
                            onShowOriginalChange = { viewModel.updateShowOriginalText(it) },
                            onShowOverlayChange = { viewModel.updateShowOverlay(it) },
                            onResetDefaults = { viewModel.resetAppearanceDefaults() },
                            onSelectVoskModel = { viewModel.selectVoskModel(it) },
                            onDownloadVoskModel = { viewModel.downloadVoskModel(it) },
                            onDeleteVoskModel = { viewModel.deleteVoskModel(it) }
                        )
                    }
                }
            }
        }
    }
}

private fun readPermissionSnapshot(context: Context): PermissionStateSnapshot {
    val hasRecord = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
    val hasOverlay = Settings.canDrawOverlays(context)
    val hasNotification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    return PermissionStateSnapshot(
        hasRecordAudio = hasRecord,
        hasOverlayPermission = hasOverlay,
        hasNotificationPermission = hasNotification
    )
}
