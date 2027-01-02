package com.omniformat.app.ui.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.OcrTextExportHelper
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.data.update.AppUpdateManager
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.system.OmniShortcutManager
import com.omniformat.app.ui.components.resolveQuickShareTargets
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.OmniThemeState
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.WorkspaceThumbnailCache
import com.omniformat.app.work.ConversionNotifier
import com.omniformat.app.work.ConversionWorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val savedStateHandle: SavedStateHandle,
    private val uriCacheRepository: UriCacheRepository,
    private val taskRepository: TaskRepository,
    private val recipeRepository: RecipeRepository,
    private val pipelineRepository: PipelineRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val mediaStoreOutputWriter: MediaStoreOutputWriter,
    private val pdfToolbox: PdfToolbox,
    private val videoToolbox: VideoToolbox,
    private val documentSuiteEngine: DocumentSuiteEngine,
    private val privacySecurityEngine: PrivacySecurityEngine,
    private val archiveConverter: ArchiveConverter,
    private val savedSignatureRepository: SavedSignatureRepository,
    private val offlineBackupEngine: OfflineBackupEngine,
    private val mediaFileInspector: MediaFileInspector,
    private val conversionNotifier: ConversionNotifier,
    private val appUpdateManager: AppUpdateManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HomeSavedStateBridge.restore(
            savedStateHandle,
            HomeUiState(
                recentToolIds = userPreferencesRepository.getRecentToolIds(),
                appearance = SettingsAppearanceController.loadInitialAppearance(userPreferencesRepository),
                update = UpdateUiState(
                    autoCheckUpdates = userPreferencesRepository.isAutoCheckUpdatesEnabled()
                )
            )
        )
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _activeTasks = MutableStateFlow<List<ConversionTask>>(emptyList())
    val activeTasks: StateFlow<List<ConversionTask>> = _activeTasks.asStateFlow()

    val themeState: StateFlow<OmniThemeState> = _uiState
        .map { it.toThemeState() }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = _uiState.value.toThemeState()
        )

    private var seenActiveTaskIds = emptySet<String>()
    private var pendingPreferredTarget: FileFormat? = null
    private val bannerCounter = AtomicLong(0L)
    private val homeImportToken = AtomicLong(0L)
    private var homeImportJob: Job? = null
    private val pipelineSessionId = AtomicLong(0L)

    private val settingsAppearanceController = SettingsAppearanceController(
        appContext = appContext,
        uiState = _uiState,
        userPreferencesRepository = userPreferencesRepository,
        newBanner = ::newBanner,
        strings = ::strings,
        onLanguageChanged = { language, recipes ->
            val s = stringsForLanguage(language)
            viewModelScope.launch(Dispatchers.IO) {
                OmniShortcutManager.syncDynamicShortcuts(appContext, s, recipes)
                OmniQuickWidgetProvider.requestRefresh(appContext)
            }
        }
    )

    private val pipelineFlowController = PipelineFlowController(
        uiState = _uiState,
        scope = viewModelScope,
        pipelineRepository = pipelineRepository,
        taskRepository = taskRepository,
        uriCacheRepository = uriCacheRepository,
        userPreferencesRepository = userPreferencesRepository,
        workScheduler = workScheduler,
        pipelineSessionId = pipelineSessionId,
        cancelHomeImport = ::cancelHomeImport,
        deleteUnreferencedStaged = ::deleteUnreferencedStaged,
        showBannerMessage = ::showBannerMessage,
        newBanner = ::newBanner,
        strings = ::strings,
        currentLanguage = userPreferencesRepository::getAppLanguage,
        onSavedStateChanged = ::syncSavedState
    )

    private val toolWorkspaceController = ToolWorkspaceController(
        appContext = appContext,
        uiState = _uiState,
        scope = viewModelScope,
        uriCacheRepository = uriCacheRepository,
        taskRepository = taskRepository,
        recipeRepository = recipeRepository,
        workScheduler = workScheduler,
        userPreferencesRepository = userPreferencesRepository,
        pdfToolbox = pdfToolbox,
        videoToolbox = videoToolbox,
        documentSuiteEngine = documentSuiteEngine,
        privacySecurityEngine = privacySecurityEngine,
        archiveConverter = archiveConverter,
        savedSignatureRepository = savedSignatureRepository,
        cancelHomeImport = ::cancelHomeImport,
        deleteUnreferencedStaged = ::deleteUnreferencedStaged,
        saveSavedState = { state -> HomeSavedStateBridge.save(savedStateHandle, state) },
        newBanner = ::newBanner,
        strings = ::strings
    )

    private val backupAndUpdateController = BackupAndUpdateController(
        appContext = appContext,
        uiState = _uiState,
        scope = viewModelScope,
        offlineBackupEngine = offlineBackupEngine,
        mediaStoreOutputWriter = mediaStoreOutputWriter,
        userPreferencesRepository = userPreferencesRepository,
        appUpdateManager = appUpdateManager,
        reloadAppearancePreferencesIntoState = settingsAppearanceController::reloadAppearancePreferencesIntoState,
        newBanner = ::newBanner,
        strings = ::strings,
        currentLanguage = userPreferencesRepository::getAppLanguage
    )

    private val historyTaskController = HistoryTaskController(
        appContext = appContext,
        uiState = _uiState,
        scope = viewModelScope,
        taskRepository = taskRepository,
        uriCacheRepository = uriCacheRepository,
        workScheduler = workScheduler,
        notifier = conversionNotifier,
        mediaStoreOutputWriter = mediaStoreOutputWriter,
        mediaFileInspector = mediaFileInspector,
        pipelineSessionId = pipelineSessionId,
        cancelHomeImport = ::cancelHomeImport,
        deleteUnreferencedStaged = ::deleteUnreferencedStaged,
        importUris = { uris, fromExternalShare, allowInternal ->
            importUris(
                uris = uris,
                fromExternalShare = fromExternalShare,
                allowInternalFileProvider = allowInternal
            )
        },
        openToolWorkspace = toolWorkspaceController::openToolWorkspace,
        appendToolUris = { uris, allowInternal ->
            toolWorkspaceController.appendToolUris(uris = uris, allowInternalFileProvider = allowInternal)
        },
        showBannerMessage = ::showBannerMessage,
        newBanner = ::newBanner,
        strings = ::strings
    )

    init {
        observeTasks()
        observeRecipes()
        observePipelines()
        observeSavedSignatures()
        viewModelScope.launch {
            workScheduler.reconcileOrphanedTasks()
            uriCacheRepository.sweepOrphanedCache(
                keepPaths = retainedTaskSourcePaths(),
                hasActiveTasks = taskRepository.tasks.value.any { it.status.isActive }
            )
            refreshCacheSize()
            withContext(Dispatchers.IO) {
                appUpdateManager.cleanupStaleUpdateApks()
            }
            if (AppDistribution.hasInAppUpdater && userPreferencesRepository.isAutoCheckUpdatesEnabled()) {
                val now = System.currentTimeMillis()
                val lastCheck = userPreferencesRepository.getLastAutoUpdateCheckMs()
                if (now - lastCheck >= AUTO_UPDATE_INTERVAL_MS) {
                    backupAndUpdateController.checkForAppUpdates(userInitiated = false)
                }
            }
        }
    }

    // ---- Unified UI action dispatch ----

    fun dispatch(action: OmniUiAction) {
        when (action) {
            is HomeAction -> dispatchHome(action)
            is WorkspaceAction -> toolWorkspaceController.handle(action)
            is PipelineAction -> pipelineFlowController.handle(action)
            is SettingsAction -> settingsAppearanceController.handle(
                action = action,
                clearCache = ::clearCache,
                clearHistory = ::clearHistoryRecords,
                onBackupAction = ::dispatchBackupAction,
                onOpenAppearance = ::openAppearance
            )
            is UpdateAction -> backupAndUpdateController.handleUpdate(
                action = action,
                setAutoCheckUpdates = settingsAppearanceController::setAutoCheckUpdates
            )
        }
    }

    private fun dispatchHome(action: HomeAction) {
        when (action) {
            is HomeAction.SelectTab -> selectTab(action.tab)
            HomeAction.OpenAbout -> openAbout()
            HomeAction.OpenLicenses -> openLicenses()
            HomeAction.PopSecondaryRoute -> popSecondaryRoute()
            is HomeAction.SelectTargetFormat -> _uiState.update {
                it.copy(quickImport = it.quickImport.copy(selectedTargetFormat = action.format, extractArchiveSelected = false))
            }
            is HomeAction.SelectExtractArchive -> _uiState.update {
                it.copy(quickImport = it.quickImport.copy(extractArchiveSelected = action.selected))
            }
            is HomeAction.UpdateCustomOutputName -> _uiState.update {
                it.copy(quickImport = it.quickImport.copy(customOutputName = action.name))
            }
            is HomeAction.UpdateArchivePassword -> _uiState.update {
                it.copy(quickImport = it.quickImport.copy(homeArchivePassword = action.password))
            }
            is HomeAction.UpdateImageEditOptions -> updateHomeImageEditOptions(action.transform)
            is HomeAction.ToggleScannedPdfOcr -> _uiState.update {
                it.copy(quickImport = it.quickImport.copy(homeEnableScannedPdfOcr = action.enabled))
            }
            is HomeAction.SelectOcrScript -> _uiState.update {
                it.copy(quickImport = it.quickImport.copy(homeOcrScript = action.script))
            }
            is HomeAction.SelectQuality -> updateAndSyncSavedState {
                it.copy(quickImport = it.quickImport.copy(selectedQuality = action.quality))
            }
            HomeAction.StartConversion -> toolWorkspaceController.startConversion()
            HomeAction.StartActiveConversion -> startActiveConversion()
            HomeAction.DismissConfigSheet -> dismissConfigSheet()
            HomeAction.ExpandQuickShareToFullConfig -> expandQuickShareToFullConfig()
            is HomeAction.ApplyQuickShareRecipe -> toolWorkspaceController.openPendingQuickShareInRecipe(action.recipe)
            is HomeAction.ApplyQuickSharePipeline -> pipelineFlowController.applyQuickSharePipeline(action.pipeline)
            is HomeAction.DeleteTask -> historyTaskController.deleteHistoryTask(action.taskId)
            is HomeAction.UndoDeleteTask -> undoDeleteHistoryTask(action.taskId)
            is HomeAction.FinalizePendingDelete -> finalizePendingDelete(action.taskId)
            is HomeAction.BatchDeleteTasks -> deleteHistoryTasks(action.ids)
            is HomeAction.CancelTask -> historyTaskController.cancelActiveTask(action.task)
            HomeAction.CancelAllActiveTasks -> historyTaskController.cancelAllActiveTasks()
            is HomeAction.RenameTask -> historyTaskController.renameCompletedTask(action.task, action.newBaseName)
            is HomeAction.RetryTask -> historyTaskController.retryFailedTask(action.task)
            HomeAction.RetryAllFailedTasks -> historyTaskController.retryAllFailedTasks()
            is HomeAction.ContinueTaskGeneral -> historyTaskController.continueTaskToGeneralConvert(action.task)
            is HomeAction.ContinueTaskWorkspace -> historyTaskController.continueTaskToWorkspace(action.task, action.toolId)
            is HomeAction.ContinueTaskPipeline -> historyTaskController.continueTaskToPipeline(action.task, action.pipeline)
            is HomeAction.InspectTaskFile -> inspectTaskFile(action.task)
            is HomeAction.InspectStagedFile -> historyTaskController.inspectStagedFile(action.item)
            HomeAction.DismissFileInspection -> dismissFileInspection()
            is HomeAction.ExportOcrTextCopy -> exportOcrPreviewCopy(action.baseName, action.text, action.asMarkdown)
            HomeAction.ClearBanner -> clearBannerMessage()
            is HomeAction.DismissBanner -> _uiState.update { BannerQueue.dismiss(it, action.bannerId) }
            is HomeAction.ShowBanner -> showBannerMessage(action.message, action.severity)
        }
    }

    private fun dispatchBackupAction(action: SettingsAction) {
        when (action) {
            SettingsAction.OpenBackupExport -> backupAndUpdateController.openBackupExportSheet()
            SettingsAction.DismissBackupExport -> backupAndUpdateController.dismissBackupExportSheet()
            is SettingsAction.ConfirmBackupExport -> backupAndUpdateController.exportOfflineBackup(action.password, action.includeSignatures)
            is SettingsAction.ConfirmBackupPassword -> backupAndUpdateController.confirmEncryptedBackupRestore(action.password)
            SettingsAction.DismissBackupPassword -> backupAndUpdateController.dismissBackupPasswordDialog()
            else -> Unit
        }
    }

    // ---- Observers ----

    private fun observeRecipes() {
        viewModelScope.launch {
            recipeRepository.recipes.collect { list ->
                _uiState.update { it.copy(recipes = list) }
                val s = strings()
                withContext(Dispatchers.IO) {
                    OmniShortcutManager.syncDynamicShortcuts(appContext, s, list)
                }
            }
        }
    }

    private fun observePipelines() {
        viewModelScope.launch {
            pipelineRepository.awaitLoaded()
            pipelineRepository.pipelines.collect { list ->
                pipelineFlowController.onPipelinesUpdated(list)
            }
        }
    }

    private fun observeSavedSignatures() {
        viewModelScope.launch {
            savedSignatureRepository.signatures.collect { list ->
                _uiState.update { state ->
                    val currentPath = state.workspace.toolPdfSignImagePath
                    val nextPath = if (currentPath.isBlank() &&
                        state.workspace.activeToolWorkspace == ToolWorkspaceId.WORKFLOW_PDF_SIGN &&
                        list.isNotEmpty()
                    ) {
                        list.first().path
                    } else {
                        currentPath
                    }
                    state.copy(
                        savedSignatures = list,
                        workspace = state.workspace.copy(toolPdfSignImagePath = nextPath)
                    )
                }
            }
        }
    }

    private fun observeTasks() {
        viewModelScope.launch {
            taskRepository.tasks
                .map { allTasks ->
                    val active = ArrayList<ConversionTask>()
                    val recent = ArrayList<ConversionTask>()
                    allTasks.forEach { task ->
                        if (task.status.isActive) active.add(task) else recent.add(task)
                    }
                    active to recent
                }
                .flowOn(Dispatchers.Default)
                .collect { (active, recent) ->
                    _activeTasks.value = active

                    val justFinished = recent.filter { it.id in seenActiveTaskIds && it.status == TaskStatus.COMPLETED }
                    val justFailed = recent.filter { it.id in seenActiveTaskIds && it.status == TaskStatus.FAILED }
                    seenActiveTaskIds = active.mapTo(HashSet(active.size)) { it.id }

                    val banners: List<BannerEvent> = if (justFinished.isNotEmpty() || justFailed.isNotEmpty()) {
                        val subfolder = userPreferencesRepository.getOutputSubfolder()
                        val s = strings()
                        justFinished.mapNotNull { newBanner(s.bannerSavedTo(it.sourceName, subfolder), BannerSeverity.SUCCESS, null) } +
                            justFailed.mapNotNull { newBanner(it.errorMessage ?: s.bannerFailedDefault(it.sourceName), BannerSeverity.ERROR, null) }
                    } else {
                        emptyList()
                    }

                    if (banners.isNotEmpty() || recent != _uiState.value.recentTasks) {
                        val completedRecent = recent.filter { it.status == TaskStatus.COMPLETED }
                        val historyCount = completedRecent.size.toLong()
                        val historySaved = completedRecent.sumOf { t ->
                            if (t.sourceSizeBytes > 0L && t.outputSizeBytes > 0L && t.sourceSizeBytes > t.outputSizeBytes) {
                                t.sourceSizeBytes - t.outputSizeBytes
                            } else {
                                0L
                            }
                        }
                        val prefCount = userPreferencesRepository.getTotalConvertedCount()
                        val prefSaved = userPreferencesRepository.getTotalSavedBytes()
                        _uiState.update { state ->
                            val stableRecent = if (recent == state.recentTasks) state.recentTasks else recent
                            BannerQueue.enqueueAll(
                                state.copy(
                                    recentTasks = stableRecent,
                                    appearance = state.appearance.copy(
                                        lifetimeConvertedCount = maxOf(prefCount, historyCount, state.appearance.lifetimeConvertedCount),
                                        lifetimeSavedBytes = maxOf(prefSaved, historySaved, state.appearance.lifetimeSavedBytes)
                                    )
                                ),
                                banners
                            )
                        }
                    }

                    if (banners.isNotEmpty()) {
                        refreshCacheSize()
                    }
                }
        }
    }

    // ---- Quick import & navigation ----

    fun setPendingPreferredTarget(target: FileFormat?) {
        pendingPreferredTarget = target
    }

    fun importUris(
        uris: List<Uri>,
        fromExternalShare: Boolean = false,
        useQuickShareOverlay: Boolean = false,
        allowInternalFileProvider: Boolean = false
    ) {
        if (uris.isEmpty()) {
            pendingPreferredTarget = null
            return
        }
        if (fromExternalShare && _uiState.value.workspace.activeToolWorkspace != null) {
            closeToolWorkspace()
        }
        val preferredTarget = pendingPreferredTarget
        pendingPreferredTarget = null
        val token = homeImportToken.incrementAndGet()
        homeImportJob?.cancel()

        homeImportJob = viewModelScope.launch {
            try {
                val stalePendingPaths = _uiState.value.quickImport.pendingImportFiles.mapNotNull { it.cachedPath }
                if (stalePendingPaths.isNotEmpty()) {
                    val protectedPaths = activeTaskSourcePaths() + historyTaskController.pendingProtectedPaths()
                    uriCacheRepository.deleteStaged(stalePendingPaths.filterNot { it in protectedPaths })
                }

                _uiState.update { it.copy(quickImport = it.quickImport.copy(isImporting = true)) }
                val result = uriCacheRepository.stageUris(
                    uris,
                    allowInternalFileProvider = allowInternalFileProvider
                )

                if (homeImportToken.get() != token) {
                    deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                    return@launch
                }

                if (result.imported.isEmpty()) {
                    val s = strings()
                    val bannerText = when {
                        result.storageIssue != null -> s.v150.storageInsufficientShort(
                            uriCacheRepository.formatBytesPublic(result.storageIssue.availableBytes)
                        )
                        result.folderTreeError == com.omniformat.app.data.io.FolderTreeError.INVALID_TREE_URI ->
                            s.v150.uriInvalidTreeNotice
                        result.folderTreeError == com.omniformat.app.data.io.FolderTreeError.FORBIDDEN_SYSTEM_TREE ->
                            s.v150.uriForbiddenTreeNotice
                        else -> s.bannerUnsupported(result.unsupportedNames.joinToString(", "))
                    }
                    val cacheText = uriCacheRepository.getCacheSizeText()
                    if (homeImportToken.get() != token) return@launch
                    _uiState.update {
                        BannerQueue.enqueue(
                            it.copy(
                                quickImport = it.quickImport.copy(isImporting = false, pendingImportFiles = emptyList()),
                                appearance = it.appearance.copy(cacheSizeText = cacheText)
                            ),
                            newBanner(bannerText, BannerSeverity.ERROR, null)
                        )
                    }
                    return@launch
                }

                val formats = result.imported.map { it.format }
                val allArchives = formats.isNotEmpty() && formats.all { it.category == MediaCategory.ARCHIVE }
                val strictTargets = FormatRouter.commonTargetsFor(formats)
                val targets = when {
                    formats.size > 1 -> (strictTargets + listOf(FileFormat.ZIP, FileFormat.TGZ, FileFormat.TAR)).distinct()
                    else -> strictTargets.ifEmpty { FormatRouter.fallbackArchiveTargetsFor(formats) }
                }
                if (targets.isEmpty() && !allArchives) {
                    val activePaths = activeTaskSourcePaths()
                    val stagedToDrop = result.imported.mapNotNull { it.cachedPath }.filterNot { it in activePaths }
                    uriCacheRepository.deleteStaged(stagedToDrop)
                    val cacheText = uriCacheRepository.getCacheSizeText()
                    if (homeImportToken.get() != token) return@launch
                    _uiState.update {
                        BannerQueue.enqueue(
                            it.copy(quickImport = it.quickImport.copy(isImporting = false, pendingImportFiles = emptyList()), appearance = it.appearance.copy(cacheSizeText = cacheText)),
                            newBanner(strings().bannerIncompatibleBatch, BannerSeverity.ERROR, null)
                        )
                    }
                    return@launch
                }

                val defaultTarget = preferredTarget?.takeIf { it in targets }
                    ?: if (useQuickShareOverlay) {
                        resolveQuickShareTargets(
                            sourceFormats = formats,
                            availableTargets = targets,
                            maxCount = if (allArchives) 7 else 8
                        ).firstOrNull() ?: targets.firstOrNull()
                    } else {
                        targets.firstOrNull()
                    }
                val cacheText = uriCacheRepository.getCacheSizeText()
                val skippedNotice = if (result.unsupportedNames.isNotEmpty()) {
                    strings().bannerSkipped(result.unsupportedNames.size)
                } else {
                    null
                }

                if (homeImportToken.get() != token) {
                    deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                    return@launch
                }

                updateAndSyncSavedState {
                    BannerQueue.enqueue(
                        it.copy(
                            quickImport = it.quickImport.copy(
                                isImporting = false,
                                pendingImportFiles = result.imported,
                                availableTargetFormats = targets,
                                selectedTargetFormat = defaultTarget,
                                extractArchiveSelected = allArchives && preferredTarget == null,
                                homeImageEditOptions = ImageEditOptions(),
                                homeEnableScannedPdfOcr = false,
                                customOutputName = "",
                                homeArchivePassword = "",
                                selectedQuality = QualityPreset.RECOMMENDED,
                                showConfigSheet = !useQuickShareOverlay,
                                showQuickShareSheet = useQuickShareOverlay
                            ),
                            appearance = it.appearance.copy(cacheSizeText = cacheText)
                        ),
                        skippedNotice?.let { msg -> newBanner(msg, BannerSeverity.INFO, null) }
                    )
                }
            } catch (cancel: CancellationException) {
                if (homeImportToken.get() == token) {
                    _uiState.update { it.copy(quickImport = it.quickImport.copy(isImporting = false)) }
                }
                throw cancel
            }
        }
    }

    fun selectTab(tab: OmniTab) {
        val prevTab = _uiState.value.selectedTab
        if (tab != prevTab) {
            if (_uiState.value.secondaryRoutes.any { it is OmniRoute.PipelineEditor } || _uiState.value.pipeline.showPipelineBuilder) {
                pipelineFlowController.dismissPipelineBuilder()
            }
            if (_uiState.value.secondaryRoutes.any { it is OmniRoute.PipelineRunner } || _uiState.value.pipeline.activePipelineForRun != null) {
                pipelineFlowController.dismissPipelineRunner()
            }
        }
        if (tab != OmniTab.TOOLS && _uiState.value.workspace.activeToolWorkspace != null) {
            closeToolWorkspace()
        }
        updateAndSyncSavedState { state ->
            val cleanedRoutes = state.secondaryRoutes.filter { route ->
                when (route) {
                    OmniRoute.About, OmniRoute.Appearance, OmniRoute.Licenses -> tab == OmniTab.SETTINGS
                    is OmniRoute.ToolWorkspace -> tab == OmniTab.TOOLS && state.workspace.activeToolWorkspace == route.toolId
                    is OmniRoute.PipelineRunner, is OmniRoute.PipelineEditor -> tab == prevTab
                }
            }
            state.copy(
                selectedTab = tab,
                secondaryRoutes = cleanedRoutes
            )
        }
        if (tab == OmniTab.SETTINGS) {
            viewModelScope.launch { refreshCacheSize() }
        }
    }

    fun openAbout() {
        updateAndSyncSavedState { it.copy(secondaryRoutes = OmniBackStack.push(it.secondaryRoutes, OmniRoute.About)) }
    }

    fun openLicenses() {
        updateAndSyncSavedState { it.copy(secondaryRoutes = OmniBackStack.push(it.secondaryRoutes, OmniRoute.Licenses)) }
    }

    fun openAppearance() {
        updateAndSyncSavedState { it.copy(secondaryRoutes = OmniBackStack.push(it.secondaryRoutes, OmniRoute.Appearance)) }
    }

    fun syncLanguageFromSystem(language: AppLanguage) =
        settingsAppearanceController.syncLanguageFromSystem(language)

    fun popSecondaryRoute() {
        when (_uiState.value.secondaryRoutes.lastOrNull()) {
            is OmniRoute.PipelineEditor -> pipelineFlowController.dismissPipelineBuilder()
            is OmniRoute.PipelineRunner -> pipelineFlowController.dismissPipelineRunner()
            is OmniRoute.ToolWorkspace -> closeToolWorkspace()
            OmniRoute.About, OmniRoute.Appearance, OmniRoute.Licenses -> updateAndSyncSavedState {
                it.copy(secondaryRoutes = OmniBackStack.pop(it.secondaryRoutes))
            }
            null -> Unit
        }
    }

    fun expandQuickShareToFullConfig() {
        _uiState.update { state ->
            if (!state.quickImport.showQuickShareSheet) state
            else state.copy(
                quickImport = state.quickImport.copy(showQuickShareSheet = false, showConfigSheet = true)
            )
        }
    }

    fun updateHomeImageEditOptions(transform: (ImageEditOptions) -> ImageEditOptions) {
        _uiState.update { state ->
            val qi = state.quickImport
            val updated = transform(qi.homeImageEditOptions)
            val allImages = qi.pendingImportFiles.isNotEmpty() &&
                qi.pendingImportFiles.all { it.format.category == MediaCategory.IMAGE }
            if (!allImages) return@update state.copy(quickImport = qi.copy(homeImageEditOptions = updated))

            val baseTargets = FormatRouter.commonTargetsFor(
                sources = qi.pendingImportFiles.map { it.format },
                allowSameImageFormat = updated.hasAnyTransform
            )
            val targets = (baseTargets + FormatRouter.fallbackArchiveTargetsFor(qi.pendingImportFiles.map { it.format })).distinct()
            val justEnabledTransform = updated.hasAnyTransform && !qi.homeImageEditOptions.hasAnyTransform
            val nextSelected = if (justEnabledTransform) {
                qi.pendingImportFiles.firstOrNull()?.format?.takeIf { it in targets }
                    ?: qi.selectedTargetFormat?.takeIf { it in targets }
                    ?: targets.firstOrNull()
            } else {
                qi.selectedTargetFormat?.takeIf { it in targets } ?: targets.firstOrNull()
            }
            state.copy(
                quickImport = qi.copy(
                    homeImageEditOptions = updated,
                    availableTargetFormats = targets,
                    selectedTargetFormat = nextSelected
                )
            )
        }
    }

    fun dismissConfigSheet() {
        cancelHomeImport()
        val droppedPaths = _uiState.value.quickImport.pendingImportFiles.mapNotNull { it.cachedPath }
        _uiState.update {
            it.copy(
                quickImport = it.quickImport.copy(
                    isImporting = false,
                    showConfigSheet = false,
                    showQuickShareSheet = false,
                    pendingImportFiles = emptyList(),
                    extractArchiveSelected = false,
                    customOutputName = "",
                    homeArchivePassword = "",
                    homeImageEditOptions = ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = OcrScript.CHINESE
                )
            )
        }
        if (droppedPaths.isNotEmpty()) {
            viewModelScope.launch {
                val activePaths = activeTaskSourcePaths()
                uriCacheRepository.deleteStaged(droppedPaths.filterNot { it in activePaths })
                refreshCacheSize()
            }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            WorkspaceThumbnailCache.clear()
            val state = _uiState.value
            val pendingPaths = state.quickImport.pendingImportFiles.mapNotNull { it.cachedPath }
            val toolPaths = state.workspace.toolStagedFiles.mapNotNull { it.cachedPath }
            val pipelinePaths = state.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
            val activePaths = activeTaskSourcePaths()
            val pendingDeletedPaths = historyTaskController.pendingProtectedPaths()
            val keepPaths = (activePaths + pendingPaths + toolPaths + pipelinePaths + pendingDeletedPaths).toSet()
            val remainingText = uriCacheRepository.clearCache(keepPaths)
            backupAndUpdateController.syncReadyApkAfterCacheClear()
            val s = strings()
            _uiState.update {
                BannerQueue.enqueue(
                    it.copy(appearance = it.appearance.copy(cacheSizeText = remainingText)),
                    newBanner(if (keepPaths.isEmpty()) s.bannerCacheCleared else s.bannerCacheClearedActive, BannerSeverity.SUCCESS, null)
                )
            }
        }
    }

    fun clearBannerMessage() = _uiState.update { BannerQueue.dismiss(it, null) }
    fun showBannerMessage(message: String, severity: BannerSeverity = BannerSeverity.INFO) =
        _uiState.update { BannerQueue.enqueue(it, newBanner(message, severity, null)) }

    fun exportOcrPreviewCopy(baseName: String, text: String, asMarkdown: Boolean) {
        viewModelScope.launch {
            val s = strings()
            runCatching {
                OcrTextExportHelper.saveTextCopy(
                    context = appContext,
                    outputWriter = mediaStoreOutputWriter,
                    baseName = baseName,
                    text = text,
                    asMarkdown = asMarkdown
                )
            }.onSuccess { saved ->
                _uiState.update { BannerQueue.enqueue(it, newBanner(s.v131.ocrSavedBanner(saved.displayPath), BannerSeverity.SUCCESS, null)) }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update { BannerQueue.enqueue(it, newBanner(s.v131.ocrSaveFailedBanner, BannerSeverity.ERROR, null)) }
            }
        }
    }

    // ---- Activity / platform / public compatibility entry points ----

    fun stagePipelineUris(uris: List<Uri>) = pipelineFlowController.stagePipelineUris(uris)
    fun importOfflineBackupUri(uri: Uri) = backupAndUpdateController.importOfflineBackupUri(uri)
    fun refreshInstallPermissionState(onReadyToInstall: (File) -> Unit = {}) =
        backupAndUpdateController.refreshInstallPermissionState(onReadyToInstall)
    fun setWidgetHideFilename(hide: Boolean) = settingsAppearanceController.setWidgetHideFilename(hide)
    fun openToolWorkspace(toolId: ToolWorkspaceId) = toolWorkspaceController.openToolWorkspace(toolId)
    fun openRecipeById(recipeId: String) = toolWorkspaceController.openRecipeById(recipeId)
    fun closeToolWorkspace() = toolWorkspaceController.closeToolWorkspace()
    fun appendToolUris(uris: List<Uri>, allowInternalFileProvider: Boolean = false) =
        toolWorkspaceController.appendToolUris(uris, allowInternalFileProvider)
    fun appendToolFolder(treeUri: Uri) = toolWorkspaceController.appendToolFolder(treeUri)
    fun importSignaturePhoto(uri: Uri) = toolWorkspaceController.importSignaturePhoto(uri)
    fun startActiveConversion() = toolWorkspaceController.startActiveConversion()
    fun undoDeleteHistoryTask(taskId: String) = historyTaskController.undoDeleteHistoryTask(taskId)
    fun finalizePendingDelete(taskId: String) = historyTaskController.finalizePendingDelete(taskId)
    fun clearHistoryRecords() = historyTaskController.clearHistoryRecords()
    fun deleteHistoryTasks(ids: Set<String>) = historyTaskController.deleteHistoryTasks(ids)
    fun inspectTaskFile(task: ConversionTask) = historyTaskController.inspectTaskFile(task)
    fun dismissFileInspection() = historyTaskController.dismissFileInspection()

    // ---- Shared internal helpers ----

    private fun strings(): OmniStrings =
        stringsForLanguage(userPreferencesRepository.getAppLanguage())

    private fun newBanner(
        message: String?,
        severity: BannerSeverity = BannerSeverity.INFO,
        action: BannerAction? = null
    ): BannerEvent? = message?.let {
        BannerEvent(
            id = bannerCounter.incrementAndGet(),
            message = it,
            severity = severity,
            action = action
        )
    }

    private fun cancelHomeImport() {
        homeImportToken.incrementAndGet()
        homeImportJob?.cancel()
    }

    private fun syncSavedState() {
        HomeSavedStateBridge.save(savedStateHandle, _uiState.value)
    }

    private inline fun updateAndSyncSavedState(transform: (HomeUiState) -> HomeUiState) {
        val next = _uiState.updateAndGet(transform)
        HomeSavedStateBridge.save(savedStateHandle, next)
    }

    private fun activeTaskSourcePaths(): Set<String> = taskSourcePaths { it.status.isActive }
    private fun retainedTaskSourcePaths(): Set<String> =
        taskSourcePaths { it.status.isActive || it.status == TaskStatus.FAILED }

    private fun taskSourcePaths(predicate: (ConversionTask) -> Boolean): Set<String> =
        taskRepository.tasks.value.asSequence()
            .filter(predicate)
            .flatMap { t -> t.sourcePaths.asSequence() + sequenceOf(t.pdfSignImagePath).filter { it.isNotBlank() } }
            .toHashSet()

    private fun deleteUnreferencedStaged(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val state = _uiState.value
            val protectedPaths = (
                retainedTaskSourcePaths() +
                    state.quickImport.pendingImportFiles.mapNotNull { it.cachedPath } +
                    state.workspace.toolStagedFiles.mapNotNull { it.cachedPath } +
                    state.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath } +
                    historyTaskController.pendingProtectedPaths() +
                    listOfNotNull(state.workspace.toolPdfSignImagePath.takeIf { it.isNotBlank() })
                ).toSet()
            uriCacheRepository.deleteStaged(paths.filterNot { it in protectedPaths })
            refreshCacheSize()
        }
    }

    private suspend fun refreshCacheSize() {
        val text = uriCacheRepository.getCacheSizeText()
        _uiState.update { it.copy(appearance = it.appearance.copy(cacheSizeText = text)) }
    }

    companion object {
        private const val AUTO_UPDATE_INTERVAL_MS = 12L * 60L * 60L * 1000L
    }
}
