package com.omniformat.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.OcrTextExportHelper
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.data.update.AppUpdateManager
import com.omniformat.app.domain.model.AppUpdateState
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.OmniShortcutManager
import com.omniformat.app.system.PerAppLocaleSync
import com.omniformat.app.ui.components.OmniAboutConfig
import com.omniformat.app.ui.home.HomePlatformActions
import com.omniformat.app.ui.home.HomeScreen
import com.omniformat.app.ui.home.HomeViewModel
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.theme.OmniFormatTheme
import com.omniformat.app.ui.theme.stringsForLanguage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var uriCacheRepository: UriCacheRepository

    @Inject
    lateinit var outputWriter: MediaStoreOutputWriter

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    @Inject
    lateinit var appUpdateManager: AppUpdateManager

    private enum class PickerTarget { HOME, TOOL, PIPELINE }
    private val viewModel: HomeViewModel by viewModels()
    private val pendingQuickImportTrigger = mutableIntStateOf(0)
    private var pendingPickerTarget: PickerTarget = PickerTarget.HOME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        syncLanguageFromSystemIfNeeded()
        savedInstanceState?.getString(KEY_PENDING_PICKER_TARGET)
            ?.let { runCatching { PickerTarget.valueOf(it) }.getOrNull() }
            ?.let { pendingPickerTarget = it }
        enableEdgeToEdge()
        requestHighRefreshRate()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val themeState by viewModel.themeState.collectAsStateWithLifecycle()

            val safPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris ->
                val target = pendingPickerTarget
                pendingPickerTarget = PickerTarget.HOME
                val state = viewModel.uiState.value
                val hasPipelineTarget = state.pipeline.activePipelineForRun != null ||
                    state.secondaryRoutes.any { it is OmniRoute.PipelineRunner }
                when {
                    target == PickerTarget.PIPELINE && hasPipelineTarget ->
                        viewModel.stagePipelineUris(uris)
                    target == PickerTarget.PIPELINE -> Unit
                    target == PickerTarget.TOOL && state.workspace.activeToolWorkspace != null ->
                        viewModel.appendToolUris(uris)
                    else -> viewModel.importUris(uris)
                }
            }

            val quickImportSignal = pendingQuickImportTrigger.value
            LaunchedEffect(quickImportSignal) {
                if (quickImportSignal > 0) {
                    pendingQuickImportTrigger.value = 0
                    pendingPickerTarget = PickerTarget.HOME
                    viewModel.setPendingPreferredTarget(null)
                    safPickerLauncher.launch(arrayOf("*/*"))
                }
            }

            val folderPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { treeUri ->
                if (treeUri != null) {
                    viewModel.appendToolFolder(treeUri)
                }
            }

            val signaturePhotoPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    viewModel.importSignaturePhoto(uri)
                }
            }

            val backupImportPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    viewModel.importOfflineBackupUri(uri)
                }
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                // Start conversion regardless of grant; WorkManager falls back gracefully if denied.
                viewModel.startActiveConversion()
            }

            val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    viewModel.startActiveConversion()
                } else {
                    val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
                    viewModel.showBannerMessage(s.bannerNeedStoragePerm)
                }
            }

            val launchConversionWithPermissions: () -> Unit = {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED &&
                    !userPreferencesRepository.hasRequestedNotificationPermission()
                ) {
                    userPreferencesRepository.markNotificationPermissionRequested()
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.startActiveConversion()
                }
            }

            OmniFormatTheme(
                themeMode = themeState.themeMode,
                dynamicColor = themeState.dynamicColorEnabled,
                accentPreset = themeState.accentPreset,
                colorStyle = themeState.colorStyle,
                customAccentEnabled = themeState.customAccentEnabled,
                customAccentArgb = themeState.customAccentArgb,
                duotonePreset = themeState.duotonePreset,
                duotoneSwapped = themeState.duotoneSwapped,
                liquidGlassLevel = themeState.liquidGlassLevel,
                cardCornerRadiusDp = themeState.cornerRadiusDp,
                tileStyle = themeState.tileStyle,
                sliderStyle = themeState.sliderStyle,
                appLanguage = themeState.appLanguage
            ) {
                OmniFormatHomeHost(
                    viewModel = viewModel,
                    platformActions = HomePlatformActions(
                        onImportClick = {
                            pendingPickerTarget = PickerTarget.HOME
                            viewModel.setPendingPreferredTarget(null)
                            safPickerLauncher.launch(arrayOf("*/*"))
                        },
                        onImportWithMimeTypes = { mimes, preferredTarget ->
                            pendingPickerTarget = PickerTarget.HOME
                            viewModel.setPendingPreferredTarget(preferredTarget)
                            safPickerLauncher.launch(mimes)
                        },
                        onStartConversion = launchConversionWithPermissions,
                        onShareTask = ::shareConvertedTask,
                        onOpenTask = ::openConvertedTask,
                        onBatchShareTasks = ::shareConvertedTasksBatch,
                        onBatchZipShareTasks = ::zipAndShareConvertedTasksBatch,
                        onShareOcrText = ::shareOcrText,
                        onPickToolFiles = { mimes ->
                            pendingPickerTarget = PickerTarget.TOOL
                            safPickerLauncher.launch(mimes)
                        },
                        onPickPipelineFiles = { mimes ->
                            pendingPickerTarget = PickerTarget.PIPELINE
                            safPickerLauncher.launch(mimes)
                        },
                        onPickToolFolder = {
                            val initialDocumentsUri = android.provider.DocumentsContract.buildDocumentUri(
                                "com.android.externalstorage.documents",
                                "primary:Documents"
                            )
                            folderPickerLauncher.launch(initialDocumentsUri)
                        },
                        onPickToolSignaturePhoto = {
                            signaturePhotoPickerLauncher.launch(arrayOf("image/*"))
                        },
                        onPickBackupImport = {
                            backupImportPickerLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                        onInstallUpdateApk = ::installVerifiedUpdateApk,
                        onGrantUpdateInstallPermission = ::openUnknownSourcesSettings,
                        onOpenUpdateReleaseInBrowser = ::openUpdateReleaseInBrowser
                    )
                )
            }
        }
    }

    @Composable
    private fun OmniFormatHomeHost(
        viewModel: HomeViewModel,
        platformActions: HomePlatformActions
    ) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val onAction = remember(viewModel) { viewModel::dispatch }
        HomeScreen(
            uiState = uiState,
            activeTasksFlow = viewModel.activeTasks,
            onAction = onAction,
            platformActions = platformActions
        )
    }

    override fun onResume() {
        super.onResume()
        syncLanguageFromSystemIfNeeded()
        viewModel.refreshInstallPermissionState { apkFile ->
            runCatching {
                startActivity(appUpdateManager.buildInstallApkIntent(apkFile))
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncLanguageFromSystemIfNeeded()
    }

    private fun syncLanguageFromSystemIfNeeded() {
        PerAppLocaleSync.resolveSystemOverride(this)?.let { systemLang ->
            if (systemLang != userPreferencesRepository.getAppLanguage()) {
                viewModel.syncLanguageFromSystem(systemLang)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_PICKER_TARGET, pendingPickerTarget.name)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return

        when (intent.action) {
            OmniShortcutManager.ACTION_QUICK_IMPORT -> {
                intent.action = Intent.ACTION_MAIN
                setIntent(Intent(Intent.ACTION_MAIN))
                viewModel.dismissConfigSheet()
                viewModel.closeToolWorkspace()
                pendingQuickImportTrigger.value += 1
                return
            }
            OmniShortcutManager.ACTION_OPEN_WORKSPACE -> {
                val wsName = intent.getStringExtra(OmniShortcutManager.EXTRA_WORKSPACE_ID)
                intent.action = Intent.ACTION_MAIN
                setIntent(Intent(Intent.ACTION_MAIN))
                viewModel.dismissConfigSheet()
                wsName?.let { raw ->
                    runCatching { ToolWorkspaceId.valueOf(raw) }.getOrNull()?.let { wsId ->
                        viewModel.openToolWorkspace(wsId)
                    }
                }
                return
            }
            OmniShortcutManager.ACTION_OPEN_RECIPE -> {
                val recipeId = intent.getStringExtra(OmniShortcutManager.EXTRA_RECIPE_ID)
                intent.action = Intent.ACTION_MAIN
                setIntent(Intent(Intent.ACTION_MAIN))
                viewModel.dismissConfigSheet()
                if (!recipeId.isNullOrBlank()) {
                    viewModel.openRecipeById(recipeId)
                }
                return
            }
        }

        val sharedUris = uriCacheRepository.extractSharedUris(intent)
        if (sharedUris.isNotEmpty()) {
            // Clear consumed share intent so Activity recreation / Recents relaunch never replays expired URIs.
            intent.action = Intent.ACTION_MAIN
            intent.removeExtra(Intent.EXTRA_STREAM)
            intent.clipData = null
            setIntent(Intent(Intent.ACTION_MAIN))
            viewModel.importUris(sharedUris, fromExternalShare = true, useQuickShareOverlay = true)
        }
    }

    private fun requestHighRefreshRate() {
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                this.display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val currentMode = display.mode
            val bestMode = display.supportedModes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?: display.supportedModes.maxByOrNull { it.refreshRate }
            if (bestMode != null) {
                val params = window.attributes
                params.preferredDisplayModeId = bestMode.modeId
                params.preferredRefreshRate = bestMode.refreshRate
                window.attributes = params
            }
        }
    }

    private fun shareConvertedTask(task: ConversionTask) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        val uriString = task.outputUriString
        if (uriString.isNullOrBlank()) {
            viewModel.showBannerMessage(s.bannerNoOutputUri)
            return
        }
        val shareIntent = outputWriter.buildShareIntent(uriString, task.targetFormat, task.outputDisplayPath)
        runCatching {
            startActivity(Intent.createChooser(shareIntent, s.bannerShareChooserTitle))
        }.onFailure {
            viewModel.showBannerMessage(s.bannerCannotShare)
        }
    }

    private fun shareConvertedTasksBatch(tasks: List<ConversionTask>) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        val intent = outputWriter.buildMultiShareIntent(tasks)
        if (intent == null) {
            viewModel.showBannerMessage(s.bannerNoOutputUri)
            return
        }
        runCatching {
            startActivity(Intent.createChooser(intent, s.bannerShareChooserTitle))
        }.onFailure {
            viewModel.showBannerMessage(s.bannerCannotShare)
        }
    }

    private fun zipAndShareConvertedTasksBatch(tasks: List<ConversionTask>, onDone: () -> Unit) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        lifecycleScope.launch {
            try {
                val intent = outputWriter.buildBatchZipShareIntent(tasks)
                if (intent == null) {
                    viewModel.showBannerMessage(s.mediaExtras.historyBatchZipFailed)
                    return@launch
                }
                runCatching {
                    startActivity(Intent.createChooser(intent, s.bannerShareChooserTitle))
                }.onFailure {
                    viewModel.showBannerMessage(s.bannerCannotShare)
                }
            } catch (_: Throwable) {
                viewModel.showBannerMessage(s.mediaExtras.historyBatchZipFailed)
            } finally {
                onDone()
            }
        }
    }

    private fun shareOcrText(baseName: String, text: String) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        lifecycleScope.launch {
            val shareIntent = runCatching {
                withContext(Dispatchers.IO) {
                    OcrTextExportHelper.buildShareIntent(this@MainActivity, text, baseName)
                }
            }.getOrElse {
                viewModel.showBannerMessage(s.bannerCannotShare)
                return@launch
            }
            runCatching {
                startActivity(Intent.createChooser(shareIntent, s.bannerShareChooserTitle))
            }.onFailure {
                viewModel.showBannerMessage(s.bannerCannotShare)
            }
        }
    }

    private fun installVerifiedUpdateApk(ready: AppUpdateState.ReadyToInstall) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        val apkFile = java.io.File(ready.apkFilePath)
        if (!apkFile.exists()) {
            viewModel.showBannerMessage(s.appUpdate.errorStorageOrIo)
            return
        }
        if (!appUpdateManager.canInstallPackages()) {
            openUnknownSourcesSettings()
            return
        }
        runCatching {
            startActivity(appUpdateManager.buildInstallApkIntent(apkFile))
        }.onFailure {
            viewModel.showBannerMessage(s.appUpdate.errorInvalidPackage)
        }
    }

    private fun openUnknownSourcesSettings() {
        runCatching {
            startActivity(appUpdateManager.buildUnknownSourcesSettingsIntent())
        }
    }

    private fun openUpdateReleaseInBrowser(url: String?) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        val targetUrl = url?.takeIf { OmniAboutConfig.isSafeExternalHttpsUrl(it) }
            ?: OmniAboutConfig.GITHUB_RELEASES_URL
        if (!OmniAboutConfig.openExternalUrl(this, targetUrl)) {
            viewModel.showBannerMessage(s.mediaExtras.aboutNoBrowserBanner)
        }
    }

    private fun openConvertedTask(task: ConversionTask) {
        val s = stringsForLanguage(viewModel.uiState.value.appearance.appLanguage)
        val folderIntent = outputWriter.buildOpenFolderIntent(
            uriString = task.outputUriString,
            targetFormat = task.targetFormat,
            displayPath = task.outputDisplayPath
        )
        runCatching {
            startActivity(folderIntent)
        }.recoverCatching {
            startActivity(outputWriter.buildDownloadsFallbackIntent())
        }.onFailure {
            viewModel.showBannerMessage(s.bannerNoOpenApp(task.outputDisplayPath))
        }
    }

    companion object {
        private const val KEY_PENDING_PICKER_TARGET = "pending_picker_target"
    }
}
