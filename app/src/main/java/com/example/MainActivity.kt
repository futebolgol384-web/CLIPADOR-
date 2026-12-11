package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.ExportEntity
import com.example.ui.StudioEvent
import com.example.ui.VnixViewModel
import com.example.ui.components.ActiveJobBanner
import com.example.ui.components.VnixTopBar
import com.example.ui.navigation.AiLabRoute
import com.example.ui.navigation.AnalysisRoute
import com.example.ui.navigation.DashboardRoute
import com.example.ui.navigation.EditorRoute
import com.example.ui.navigation.ExportsRoute
import com.example.ui.navigation.ImportRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.navigation.studioTabs
import com.example.ui.screens.AiLabScreen
import com.example.ui.screens.AnalysisScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.ExportsAndSettingsScreen
import com.example.ui.screens.ImportScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixClipadorTheme
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixSurface

class MainActivity : ComponentActivity() {

    private val viewModel: VnixViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(VnixBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(VnixSurface.toArgb())
        )
        handleIncomingShareIntent(intent)

        setContent {
            VnixClipadorTheme {
                VnixStudioApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri != null) {
            viewModel.importVideoUri(uri, source = "share-intent", persistUriPermission = false)
        }
    }
}

@Composable
fun VnixStudioApp(viewModel: VnixViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    var lastToastIsError by remember { mutableStateOf(false) }
    var previewExport by remember { mutableStateOf<ExportEntity?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is StudioEvent.Toast -> {
                    lastToastIsError = ev.isError
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(ev.message)
                }
                is StudioEvent.NavigateToTab -> {
                    navController.navigate(ev.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    fun navigateToTab(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 720.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = VnixBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = if (lastToastIsError) VnixCoral else VnixSurface,
                        contentColor = Color.White
                    )
                }
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = VnixSurface,
                        tonalElevation = 0.dp
                    ) {
                        studioTabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        maxLines = 1,
                                        softWrap = false,
                                        fontSize = 9.sp,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = VnixCyan,
                                    selectedTextColor = VnixCyan,
                                    indicatorColor = VnixCyan.copy(alpha = 0.14f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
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
                if (useNavRail) {
                    NavigationRail(
                        containerColor = VnixSurface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets(0))
                    ) {
                        studioTabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = VnixCyan,
                                    selectedTextColor = VnixCyan,
                                    indicatorColor = VnixCyan.copy(alpha = 0.14f)
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    VnixTopBar(
                        activeJob = uiState.activeJob,
                        onStatusClick = { navigateToTab(ExportsRoute) }
                    )
                    ActiveJobBanner(
                        activeJob = uiState.activeJob,
                        onCancel = { jobId -> viewModel.cancelJob(jobId) }
                    )

                    Box(modifier = Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = DashboardRoute
                        ) {
                            composable<DashboardRoute> {
                                DashboardScreen(
                                    uiState = uiState,
                                    onGoToImport = { navigateToTab(ImportRoute) },
                                    onGoToEditor = { navigateToTab(EditorRoute) },
                                    onGoToExports = { navigateToTab(ExportsRoute) },
                                    onAnalyzeVideo = { vidId ->
                                        viewModel.selectVideo(vidId)
                                        navigateToTab(AnalysisRoute)
                                    },
                                    onEditVideo = { vidId ->
                                        viewModel.selectVideo(vidId)
                                        navigateToTab(EditorRoute)
                                    },
                                    onDeleteVideo = { vidId -> viewModel.deleteVideo(vidId) },
                                    onPreviewExport = { exp ->
                                        previewExport = exp
                                        navigateToTab(ExportsRoute)
                                    }
                                )
                            }

                            composable<ImportRoute> {
                                ImportScreen(
                                    onPickMediaUri = { uri, source, persist ->
                                        viewModel.importVideoUri(uri, source, persist)
                                        navigateToTab(DashboardRoute)
                                    }
                                )
                            }

                            composable<AnalysisRoute> {
                                AnalysisScreen(
                                    uiState = uiState,
                                    onSelectVideo = { vidId -> viewModel.selectVideo(vidId) },
                                    onRunAnalysis = { vidId, silenceDb, targetDur, maxClips, exactDur, focusMode ->
                                        viewModel.runSignalAnalysis(vidId, silenceDb, targetDur, maxClips, exactDur, focusMode)
                                    },
                                    onToggleClipSelected = { clipId, checked ->
                                        viewModel.toggleClipSelected(clipId, checked)
                                    },
                                    onSelectAllClips = { vidId, selected ->
                                        viewModel.selectAllClipsForVideo(vidId, selected)
                                    },
                                    onOpenClipInEditor = { clipId ->
                                        viewModel.selectClip(clipId)
                                        navigateToTab(EditorRoute)
                                    },
                                    onDeleteClip = { clipId -> viewModel.deleteClip(clipId) },
                                    onGoToExports = { navigateToTab(ExportsRoute) },
                                    onGoToImport = { navigateToTab(ImportRoute) }
                                )
                            }

                            composable<AiLabRoute> {
                                AiLabScreen(
                                    uiState = uiState,
                                    onSelectVideo = { vidId -> viewModel.selectVideo(vidId) },
                                    onSelectClip = { clipId -> viewModel.selectClip(clipId) },
                                    onTranscribeWithGroq = { clipId, maxWords, lang ->
                                        viewModel.transcribeClipInGroqLab(clipId, maxWords, lang)
                                    },
                                    onUpdateClipCaptions = { clipId, segments ->
                                        viewModel.updateClipCaptionsFromAiLab(clipId, segments)
                                    },
                                    onOpenClipInEditor = { clipId ->
                                        viewModel.selectClip(clipId)
                                        navigateToTab(EditorRoute)
                                    },
                                    onUpdateGeminiContext = { ctx ->
                                        viewModel.updateGeminiClipContext(ctx)
                                    },
                                    onSendGeminiMessage = { clipId, prompt ->
                                        viewModel.sendGeminiChatMessage(clipId, prompt)
                                    },
                                    onClearGeminiChat = { viewModel.clearGeminiChat() },
                                    onApplyTitleToClip = { clipId, title ->
                                        viewModel.applyAiTitleToClip(clipId, title)
                                    },
                                    onCopyFeedback = { msg -> viewModel.emitToast(msg) },
                                    onGoToAnalysis = { navigateToTab(AnalysisRoute) },
                                    onGoToImport = { navigateToTab(ImportRoute) },
                                    onOpenSettings = { navigateToTab(SettingsRoute) }
                                )
                            }

                            composable<EditorRoute> {
                                EditorScreen(
                                    uiState = uiState,
                                    onSelectVideo = { vidId -> viewModel.selectVideo(vidId) },
                                    onSelectClip = { clipId -> viewModel.selectClip(clipId) },
                                    onGoToImport = { navigateToTab(ImportRoute) },
                                    onDetectSpeechSlots = { vidId, s, e, cb ->
                                        viewModel.detectCaptionSpeechSlots(vidId, s, e, cb)
                                    },
                                    onTranscribeAudio = { vidId, s, e, maxW, lang, onProg, cb ->
                                        viewModel.transcribeClipCaptions(vidId, s, e, maxW, lang, onProg, cb)
                                    },
                                    onAutoSyncScript = { vidId, s, e, txt, maxW, cb ->
                                        viewModel.autoSyncCaptionScript(vidId, s, e, txt, maxW, cb)
                                    },
                                    onRealignCaptions = { vidId, s, e, caps, cb ->
                                        viewModel.realignCaptionsToAudio(vidId, s, e, caps, cb)
                                    },
                                    onSaveClip = { clipId, vidId, title, s, e, res, autoFollow, zoom, ox, oy, layoutMode, splitLayout, caps, capStyle ->
                                        viewModel.saveClipAndNotify(
                                            clipId, vidId, title, s, e, res, autoFollow, zoom, ox, oy, layoutMode, splitLayout, caps, capStyle
                                        )
                                    },
                                    onDeleteClip = { clipId -> viewModel.deleteClip(clipId) },
                                    onExportSingle = { clipId, vidId, title, s, e, res, autoFollow, zoom, ox, oy, layoutMode, splitLayout, caps, capStyle, preset ->
                                        viewModel.exportSingleFromEditor(
                                            clipId, vidId, title, s, e, res, autoFollow, zoom, ox, oy, layoutMode, splitLayout, caps, capStyle, preset
                                        )
                                    }
                                )
                            }

                            composable<ExportsRoute> {
                                ExportsAndSettingsScreen(
                                    uiState = uiState,
                                    onExportBatch = { preset, resOverride, saveToGallery ->
                                        viewModel.exportSelectedBatch(preset, resOverride, saveToGallery)
                                    },
                                    onToggleClipSelected = { clipId, checked ->
                                        viewModel.toggleClipSelected(clipId, checked)
                                    },
                                    onSetAllClipsSelected = { selected ->
                                        viewModel.setAllClipsSelected(selected)
                                    },
                                    onSaveToGallery = { exp -> viewModel.saveExportToGallery(exp) },
                                    onDeleteExport = { exp -> viewModel.deleteExport(exp) },
                                    onUpdateSettings = { s -> viewModel.updateSettings(s) },
                                    onCleanupCache = { viewModel.cleanupTempCache() },
                                    previewExportExternal = previewExport,
                                    onSetPreviewExport = { exp -> previewExport = exp }
                                )
                            }

                            composable<SettingsRoute> {
                                SettingsScreen(
                                    uiState = uiState,
                                    onSaveApiKey = { provider, key -> viewModel.saveApiKey(provider, key) },
                                    onRemoveApiKey = { provider -> viewModel.clearAiKey(provider) },
                                    onTestConnection = { provider, draft -> viewModel.testApiConnection(provider, draft) },
                                    onClearUsageHistory = { viewModel.clearAiUsageHistory() },
                                    onUpdateSettings = { s -> viewModel.updateSettings(s) },
                                    onCleanupCache = { viewModel.cleanupTempCache() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
