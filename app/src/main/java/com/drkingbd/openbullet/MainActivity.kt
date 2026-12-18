package com.drkingbd.openbullet

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.drkingbd.openbullet.model.ActiveDialog
import com.drkingbd.openbullet.model.AppThemeMode
import com.drkingbd.openbullet.model.MainTab
import com.drkingbd.openbullet.model.RunnerUiState
import com.drkingbd.openbullet.ui.components.ObBottomNavigationBar
import com.drkingbd.openbullet.ui.components.ObNavigationDrawerSheet
import com.drkingbd.openbullet.ui.components.ObNavigationRail
import com.drkingbd.openbullet.ui.components.ObWindowHeader
import com.drkingbd.openbullet.ui.dialogs.OpenBulletDialogHost
import com.drkingbd.openbullet.ui.screens.AboutScreen
import com.drkingbd.openbullet.ui.screens.ConfigEditorScreen
import com.drkingbd.openbullet.ui.screens.ConfigsScreen
import com.drkingbd.openbullet.ui.screens.HitsDbScreen
import com.drkingbd.openbullet.ui.screens.ProxiesScreen
import com.drkingbd.openbullet.ui.screens.RunnerScreen
import com.drkingbd.openbullet.ui.screens.SettingsScreen
import com.drkingbd.openbullet.ui.screens.ToolsScreen
import com.drkingbd.openbullet.ui.screens.WordlistsScreen
import com.drkingbd.openbullet.ui.theme.OpenBulletTheme
import com.drkingbd.openbullet.util.FileExportHelper
import com.drkingbd.openbullet.viewmodel.AppShellViewModel
import com.drkingbd.openbullet.viewmodel.AppViewModelFactory
import com.drkingbd.openbullet.viewmodel.ConfigsViewModel
import com.drkingbd.openbullet.viewmodel.HitsDbViewModel
import com.drkingbd.openbullet.viewmodel.ProxiesViewModel
import com.drkingbd.openbullet.viewmodel.RunnerViewModel
import com.drkingbd.openbullet.viewmodel.SettingsViewModel
import com.drkingbd.openbullet.viewmodel.ToolsViewModel
import com.drkingbd.openbullet.viewmodel.UiEvent
import com.drkingbd.openbullet.viewmodel.WordlistsViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            OpenBulletApp(activity = this)
        }
    }
}

@Composable
fun OpenBulletApp(
    activity: ComponentActivity? = null,
    viewModelFactory: AppViewModelFactory = remember { AppViewModelFactory() }
) {
    val shellVm: AppShellViewModel = viewModel(factory = viewModelFactory)
    val runnerVm: RunnerViewModel = viewModel(factory = viewModelFactory)
    val proxiesVm: ProxiesViewModel = viewModel(factory = viewModelFactory)
    val wordlistsVm: WordlistsViewModel = viewModel(factory = viewModelFactory)
    val configsVm: ConfigsViewModel = viewModel(factory = viewModelFactory)
    val hitsVm: HitsDbViewModel = viewModel(factory = viewModelFactory)
    val toolsVm: ToolsViewModel = viewModel(factory = viewModelFactory)
    val settingsVm: SettingsViewModel = viewModel(factory = viewModelFactory)

    val shellState by shellVm.uiState.collectAsStateWithLifecycle()
    val activeDialog by shellVm.activeDialog.collectAsStateWithLifecycle()
    val isEditorOpen by remember(configsVm) {
        configsVm.uiState.map { it.editor != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = configsVm.uiState.value.editor != null)

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingNotificationAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val resolvedDarkTheme = when (shellState.themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }

    DisposableEffect(activity, resolvedDarkTheme) {
        if (activity != null) {
            val barStyle = if (resolvedDarkTheme) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
            activity.enableEdgeToEdge(
                statusBarStyle = barStyle,
                navigationBarStyle = barStyle
            )
        }
        onDispose {}
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        pendingNotificationAction?.invoke()
        pendingNotificationAction = null
    }

    fun runWithNotificationPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingNotificationAction = action
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        action()
    }

    LaunchedEffect(Unit) {
        merge(
            shellVm.events,
            runnerVm.events,
            proxiesVm.events,
            wordlistsVm.events,
            configsVm.events,
            hitsVm.events,
            toolsVm.events,
            settingsVm.events
        ).collect { event ->
            when (event) {
                is UiEvent.ShowSnackbar -> {
                    snackbarHostState.showSnackbar(
                        message = event.message,
                        duration = SnackbarDuration.Short
                    )
                }
                is UiEvent.ShareFile -> {
                    val shared = FileExportHelper.shareTextFile(
                        context = context,
                        fileName = event.fileName,
                        content = event.content,
                        mimeType = event.mimeType,
                        alsoCopyToClipboard = event.alsoCopyToClipboard
                    )
                    if (!shared) {
                        snackbarHostState.showSnackbar(
                            message = "Copied ${event.fileName} (no share handler found)",
                            duration = SnackbarDuration.Short
                        )
                    }
                }
                is UiEvent.CopyText -> {
                    FileExportHelper.copyToClipboard(context, event.label, event.text)
                    snackbarHostState.showSnackbar(
                        message = event.feedbackMessage,
                        duration = SnackbarDuration.Short
                    )
                }
            }
        }
    }

    BackHandler(
        enabled = activeDialog != ActiveDialog.None ||
            isEditorOpen ||
            shellState.tabHistory.isNotEmpty() ||
            shellState.activeTab != MainTab.RUNNER
    ) {
        shellVm.navigateBack(
            hasOpenEditor = isEditorOpen,
            closeEditor = configsVm::closeEditor
        )
    }

    OpenBulletTheme(
        themeMode = shellState.themeMode,
        useDynamicColor = shellState.useDynamicColor,
        accentColorOverride = Color(shellState.accentHex)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
        ) {
            val isCompact = maxWidth < 600.dp
            val isExpanded = maxWidth >= 840.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (isCompact && !isEditorOpen) {
                        ObBottomNavigationBar(
                            shellState = shellState,
                            onSelectTab = { tab ->
                                shellVm.selectTab(tab)
                            }
                        )
                    }
                },
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    ObWindowHeader(
                        isCompact = isCompact,
                        isRunning = shellState.isRunnerActive,
                        activeTab = shellState.activeTab,
                        timestampsEnabled = shellState.showTimestampsInConsole,
                        onSelectTab = { tab ->
                            if (isEditorOpen) configsVm.closeEditor()
                            shellVm.selectTab(tab)
                        },
                        onToggleTimestamps = shellVm::toggleTimestamps,
                        onSnapshotClick = runnerVm::captureSnapshotSummary
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        when {
                            isExpanded -> {
                                ObNavigationDrawerSheet(
                                    shellState = shellState,
                                    onSelectTab = { tab ->
                                        if (isEditorOpen) configsVm.closeEditor()
                                        shellVm.selectTab(tab)
                                    }
                                )
                            }
                            !isCompact -> {
                                ObNavigationRail(
                                    shellState = shellState,
                                    onSelectTab = { tab ->
                                        if (isEditorOpen) configsVm.closeEditor()
                                        shellVm.selectTab(tab)
                                    }
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            if (isEditorOpen) {
                                ConfigEditorRoute(
                                    configsVm = configsVm,
                                    shellVm = shellVm
                                )
                            } else {
                                AnimatedContent(
                                    targetState = shellState.activeTab,
                                    transitionSpec = {
                                        fadeIn(animationSpec = tween(180)) togetherWith
                                            fadeOut(animationSpec = tween(140))
                                    },
                                    label = "tab_transition"
                                ) { tab ->
                                    when (tab) {
                                        MainTab.RUNNER -> RunnerRoute(
                                            runnerVm = runnerVm,
                                            shellVm = shellVm,
                                            runWithNotificationPermission = ::runWithNotificationPermission
                                        )

                                        MainTab.PROXIES -> ProxiesRoute(
                                            proxiesVm = proxiesVm,
                                            shellVm = shellVm,
                                            runWithNotificationPermission = ::runWithNotificationPermission
                                        )

                                        MainTab.WORDLISTS -> WordlistsRoute(
                                            wordlistsVm = wordlistsVm,
                                            shellVm = shellVm
                                        )

                                        MainTab.CONFIGS -> ConfigsRoute(
                                            configsVm = configsVm,
                                            shellVm = shellVm
                                        )

                                        MainTab.HITS_DB -> HitsDbRoute(
                                            hitsVm = hitsVm,
                                            shellVm = shellVm
                                        )

                                        MainTab.TOOLS -> ToolsRoute(toolsVm = toolsVm)

                                        MainTab.SETTINGS -> SettingsRoute(settingsVm = settingsVm)

                                        MainTab.ABOUT -> AboutScreen(
                                            shellState = shellState,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            ScopedOpenBulletDialogHost(
                activeDialog = activeDialog,
                shellVm = shellVm,
                runnerVm = runnerVm,
                configsVm = configsVm,
                wordlistsVm = wordlistsVm,
                proxiesVm = proxiesVm
            )
        }
    }
}

@Composable
private fun ConfigEditorRoute(
    configsVm: ConfigsViewModel,
    shellVm: AppShellViewModel
) {
    val configsState by configsVm.uiState.collectAsStateWithLifecycle()
    val openEditor = configsState.editor ?: return
    ConfigEditorScreen(
        editorState = openEditor,
        usableProxyCount = configsState.usableProxyCount,
        onBack = configsVm::closeEditor,
        onMetadataChange = configsVm::updateEditorMetadata,
        onExecutionSettingsChange = configsVm::updateEditorExecutionSettings,
        onApplyPreset = configsVm::applyPresetToEditor,
        onSelectSubTab = configsVm::selectEditorSubTab,
        onAddBlock = configsVm::addBlockToEditor,
        onUpdateBlock = configsVm::updateBlockInEditor,
        onMoveBlock = configsVm::moveBlockInEditor,
        onDeleteBlock = configsVm::deleteBlockFromEditor,
        onRawScriptChange = configsVm::updateEditorRawScript,
        onDebugInputChange = configsVm::updateEditorDebugInputs,
        onRunDebug = configsVm::runConfigDebug,
        onExportLoli = configsVm::exportActiveEditorLoli,
        onSave = { loadInRunner ->
            val loaded = configsVm.saveEditedConfig(loadInRunner)
            if (loaded) shellVm.selectTab(MainTab.RUNNER)
        },
        onCopyFeedback = shellVm::showMessage,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun RunnerRoute(
    runnerVm: RunnerViewModel,
    shellVm: AppShellViewModel,
    runWithNotificationPermission: (() -> Unit) -> Unit
) {
    val runnerState by runnerVm.uiState.collectAsStateWithLifecycle()
    RunnerScreen(
        state = runnerState,
        onStartLineDraft = runnerVm::updateStartLineDraft,
        onStartLineCommit = runnerVm::commitStartLine,
        onBotsDraft = runnerVm::updateBotsCountDraft,
        onBotsCommit = runnerVm::commitBotsCount,
        onEditStartClick = { shellVm.openDialog(ActiveDialog.EditStartLine) },
        onEditBotsClick = { shellVm.openDialog(ActiveDialog.EditBotsCount) },
        onProxyModeSelect = runnerVm::selectProxyMode,
        onStartStopClick = {
            if (runnerState.isRunning || runnerState.isPaused) {
                runnerVm.toggleStartStop()
            } else {
                runWithNotificationPermission { runnerVm.toggleStartStop() }
            }
        },
        onPauseResumeClick = {
            if (runnerState.isRunning) {
                runnerVm.pauseOrResumeRunner()
            } else {
                runWithNotificationPermission { runnerVm.pauseOrResumeRunner() }
            }
        },
        onResultTabSelect = runnerVm::selectResultTab,
        onInspectResultRow = { row -> shellVm.openDialog(ActiveDialog.InspectResult(row)) },
        onOpenConfigDialog = { shellVm.openDialog(ActiveDialog.SelectConfig) },
        onOpenWordlistDialog = { shellVm.openDialog(ActiveDialog.SelectWordlist) },
        onLoadStarterSample = runnerVm::loadStarterSample,
        onClearConsole = runnerVm::clearConsoleLogs,
        onCopyConsole = { shellVm.showMessage("Copied console output") },
        onBackClick = {
            shellVm.navigateBack(
                hasOpenEditor = false,
                closeEditor = {}
            )
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun ProxiesRoute(
    proxiesVm: ProxiesViewModel,
    shellVm: AppShellViewModel,
    runWithNotificationPermission: (() -> Unit) -> Unit
) {
    val proxiesState by proxiesVm.uiState.collectAsStateWithLifecycle()
    ProxiesScreen(
        state = proxiesState,
        onProtocolFilterChange = proxiesVm::setProtocolFilter,
        onStatusFilterChange = proxiesVm::setStatusFilter,
        onAddClick = { shellVm.openDialog(ActiveDialog.AddProxies) },
        onToggleCheckProxies = {
            if (proxiesState.isCheckingProxies) {
                proxiesVm.toggleCheckProxies()
            } else {
                runWithNotificationPermission { proxiesVm.toggleCheckProxies() }
            }
        },
        onRemoveBad = proxiesVm::removeBadAndBanned,
        onExportProxies = proxiesVm::exportProxies,
        onDeleteProxy = proxiesVm::deleteProxy,
        onClearAll = proxiesVm::clearAll,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun WordlistsRoute(
    wordlistsVm: WordlistsViewModel,
    shellVm: AppShellViewModel
) {
    val wordlistsState by wordlistsVm.uiState.collectAsStateWithLifecycle()
    WordlistsScreen(
        state = wordlistsState,
        onAddClick = { shellVm.openDialog(ActiveDialog.AddWordlist) },
        onSelectForRunner = { list ->
            wordlistsVm.selectForRunner(list)
            shellVm.selectTab(MainTab.RUNNER)
        },
        onDeleteWordlist = wordlistsVm::deleteWordlist,
        onClearAll = wordlistsVm::clearAll,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun ConfigsRoute(
    configsVm: ConfigsViewModel,
    shellVm: AppShellViewModel
) {
    val configsState by configsVm.uiState.collectAsStateWithLifecycle()
    ConfigsScreen(
        state = configsState,
        onSearchQueryChange = configsVm::updateSearchQuery,
        onCategoryFilterChange = configsVm::setCategoryFilter,
        onNewConfigClick = { configsVm.openEditor(null) },
        onImportConfigClick = { shellVm.openDialog(ActiveDialog.ImportConfig) },
        onDuplicateConfig = configsVm::duplicateConfig,
        onExportConfigLoli = { cfg ->
            configsVm.exportSingleConfig(cfg, com.drkingbd.openbullet.network.ConfigExportFormat.LOLI)
        },
        onExportConfigJson = { cfg ->
            configsVm.exportSingleConfig(cfg, com.drkingbd.openbullet.network.ConfigExportFormat.JSON)
        },
        onExportAllJson = configsVm::exportAllConfigsJson,
        onEditConfig = { configsVm.openEditor(it) },
        onSelectPreview = configsVm::selectPreview,
        onUseInRunner = { cfg ->
            configsVm.useInRunner(cfg)
            shellVm.selectTab(MainTab.RUNNER)
        },
        onDeleteConfig = configsVm::deleteConfig,
        onCopyScriptFeedback = { shellVm.showMessage("Copied LoliScript to clipboard") },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun HitsDbRoute(
    hitsVm: HitsDbViewModel,
    shellVm: AppShellViewModel
) {
    val hitsState by hitsVm.uiState.collectAsStateWithLifecycle()
    HitsDbScreen(
        state = hitsState,
        onSearchChange = hitsVm::updateSearchQuery,
        onTypeFilterChange = hitsVm::setTypeFilter,
        onExportHits = hitsVm::exportHits,
        onInspectHit = { hit -> shellVm.openDialog(ActiveDialog.InspectHit(hit)) },
        onCopyHit = hitsVm::copyHit,
        onDeleteHit = hitsVm::deleteHit,
        onClearAll = hitsVm::clearAll,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun ToolsRoute(toolsVm: ToolsViewModel) {
    val toolsState by toolsVm.uiState.collectAsStateWithLifecycle()
    ToolsScreen(
        tools = toolsState,
        onSelectSection = toolsVm::selectSection,
        onCleanerInputChange = toolsVm::updateCleanerInput,
        onToggleCleanerDuplicates = toolsVm::toggleCleanerDuplicates,
        onToggleCleanerTrim = toolsVm::toggleCleanerTrim,
        onToggleCleanerEmpty = toolsVm::toggleCleanerEmpty,
        onRunCleaner = toolsVm::runListCleaner,
        onSaveCleanedAsWordlist = toolsVm::saveCleanedAsWordlist,
        onFormatterInputChange = toolsVm::updateFormatterInput,
        onFormatterSeparatorChange = toolsVm::updateFormatterSeparator,
        onRunFormatter = toolsVm::runComboFormatter,
        onSaveFormattedAsWordlist = toolsVm::saveFormattedAsWordlist,
        onRegexInputsChange = toolsVm::updateRegexInputs,
        onHashInputChange = toolsVm::updateHashInput,
        onNativeFieldsChange = toolsVm::updateNativeDiagnosticFields,
        onRunNativeScannerTest = toolsVm::runNativeScannerTest,
        onProbeUrlChange = toolsVm::updateProbeUrl,
        onRunNetworkProbe = toolsVm::runNetworkProbe,
        onCopyText = toolsVm::copyText,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun SettingsRoute(settingsVm: SettingsViewModel) {
    val settingsState by settingsVm.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        settings = settingsState,
        onSelectSection = settingsVm::selectSection,
        onToggleKeepAwake = settingsVm::toggleKeepAwake,
        onToggleAutoSave = settingsVm::toggleAutoSave,
        onToggleIgnoreEmpty = settingsVm::toggleIgnoreEmpty,
        onToggleTimestamps = settingsVm::toggleTimestamps,
        onTimeoutDraft = settingsVm::updateTimeoutDraft,
        onTimeoutCommit = { settingsVm.commitTimeout() },
        onMaxRetriesDraft = settingsVm::updateMaxRetriesDraft,
        onMaxRetriesCommit = { settingsVm.commitMaxRetries() },
        onProxyJudgeUrlChange = settingsVm::updateProxyJudgeUrl,
        onToggleSoundOnHit = settingsVm::toggleSoundOnHit,
        onToggleSoundOnFinish = settingsVm::toggleSoundOnFinish,
        onTestHitSound = settingsVm::testHitSound,
        onTestFinishSound = settingsVm::testFinishSound,
        onSelectThemeMode = settingsVm::selectThemeMode,
        onToggleDynamicColor = settingsVm::toggleDynamicColor,
        onSelectAccentColor = settingsVm::selectAccentColor,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun ScopedOpenBulletDialogHost(
    activeDialog: ActiveDialog,
    shellVm: AppShellViewModel,
    runnerVm: RunnerViewModel,
    configsVm: ConfigsViewModel,
    wordlistsVm: WordlistsViewModel,
    proxiesVm: ProxiesViewModel
) {
    if (activeDialog == ActiveDialog.None) return

    val needsRunnerSlice = activeDialog == ActiveDialog.EditStartLine || activeDialog == ActiveDialog.EditBotsCount
    val currentStartLine = if (needsRunnerSlice) {
        remember(runnerVm) {
            runnerVm.uiState.map { it.startLine }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = runnerVm.uiState.value.startLine).value
    } else 1
    val maxStartLine = if (activeDialog == ActiveDialog.EditStartLine) {
        remember(runnerVm) {
            runnerVm.uiState
                .map { (it.selectedWordlist?.lineCount ?: RunnerViewModel.DEFAULT_MAX_START_LINE).coerceAtLeast(1) }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(
            initialValue = (runnerVm.uiState.value.selectedWordlist?.lineCount ?: RunnerViewModel.DEFAULT_MAX_START_LINE)
                .coerceAtLeast(1)
        ).value
    } else RunnerViewModel.DEFAULT_MAX_START_LINE
    val currentBotsCount = if (activeDialog == ActiveDialog.EditBotsCount) {
        remember(runnerVm) {
            runnerVm.uiState.map { it.botsCount }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = runnerVm.uiState.value.botsCount).value
    } else 1
    val configs = if (activeDialog == ActiveDialog.SelectConfig) {
        remember(configsVm) {
            configsVm.uiState.map { it.configs }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = configsVm.uiState.value.configs).value
    } else emptyList()
    val wordlists = if (activeDialog == ActiveDialog.SelectWordlist) {
        remember(wordlistsVm) {
            wordlistsVm.uiState.map { it.wordlists }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = wordlistsVm.uiState.value.wordlists).value
    } else emptyList()

    OpenBulletDialogHost(
        activeDialog = activeDialog,
        currentStartLine = currentStartLine,
        maxStartLine = maxStartLine,
        currentBotsCount = currentBotsCount,
        configs = configs,
        wordlists = wordlists,
        onDismiss = shellVm::dismissDialog,
        onSelectConfig = runnerVm::selectConfig,
        onSelectWordlist = runnerVm::selectWordlist,
        onUpdateStartLine = { runnerVm.commitStartLine(it) },
        onUpdateBotsCount = { runnerVm.commitBotsCount(it) },
        onOpenNewConfigDialog = {
            shellVm.dismissDialog()
            shellVm.selectTab(MainTab.CONFIGS)
            configsVm.openEditor(null)
        },
        onOpenAddWordlistDialog = { shellVm.openDialog(ActiveDialog.AddWordlist) },
        onCreateConfig = configsVm::addConfig,
        onImportConfigPayload = configsVm::importConfigPayload,
        onImportConfigFromUrl = configsVm::importConfigFromUrl,
        onCreateWordlist = wordlistsVm::addWordlist,
        onImportProxies = proxiesVm::addProxies,
        onImportProxiesFromUrl = proxiesVm::importProxiesFromUrl,
        onShowMessage = shellVm::showMessage
    )
}

@Preview(showBackground = true, widthDp = 960, heightDp = 640)
@Composable
private fun OpenBulletWidePreview() {
    OpenBulletTheme {
        RunnerScreen(
            state = RunnerUiState(),
            onStartLineDraft = {},
            onStartLineCommit = {},
            onBotsDraft = {},
            onBotsCommit = {},
            onEditStartClick = {},
            onEditBotsClick = {},
            onProxyModeSelect = {},
            onStartStopClick = {},
            onResultTabSelect = {},
            onOpenConfigDialog = {},
            onOpenWordlistDialog = {},
            onClearConsole = {},
            onBackClick = {}
        )
    }
}
