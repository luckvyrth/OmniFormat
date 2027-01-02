package com.omniformat.app.ui.home

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.omniformat.app.BuildConfig
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.data.update.AppUpdateManager
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.AppUpdateReleaseInfo
import com.omniformat.app.domain.model.AppUpdateState
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import com.omniformat.app.ui.theme.OmniStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Domain controller owning encrypted offline backup export/restore and in-app update
 * checks, downloads, verification, and unknown-sources install permission refresh.
 */
internal class BackupAndUpdateController(
    private val appContext: Context,
    private val uiState: MutableStateFlow<HomeUiState>,
    private val scope: CoroutineScope,
    private val offlineBackupEngine: OfflineBackupEngine,
    private val mediaStoreOutputWriter: MediaStoreOutputWriter,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val appUpdateManager: AppUpdateManager,
    private val reloadAppearancePreferencesIntoState: () -> Unit,
    private val newBanner: (String?, BannerSeverity, BannerAction?) -> BannerEvent?,
    private val strings: () -> OmniStrings,
    private val currentLanguage: () -> AppLanguage
) {
    private var appUpdateJob: Job? = null
    private var updateCleanupJob: Job? = null
    private val updateGeneration = AtomicLong(0L)

    // ---- Offline backup ----

    fun openBackupExportSheet() {
        uiState.update { it.copy(backup = it.backup.copy(showBackupExportSheet = true)) }
    }

    fun dismissBackupExportSheet() {
        uiState.update { it.copy(backup = it.backup.copy(showBackupExportSheet = false)) }
    }

    fun exportOfflineBackup(password: String, includeSignatures: Boolean) {
        var acquired = false
        uiState.update {
            acquired = false
            if (it.backup.isBackupBusy) {
                it
            } else {
                acquired = true
                it.copy(backup = it.backup.copy(isBackupBusy = true))
            }
        }
        if (!acquired) return
        scope.launch {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            val tempZip = File(appContext.cacheDir, "omni_backup_tmp_${UUID.randomUUID()}.zip")
            try {
                offlineBackupEngine.exportBackup(
                    outputZip = tempZip,
                    password = password,
                    includeSignatures = includeSignatures
                )
                val saved = mediaStoreOutputWriter.saveToPublicDownloads(
                    sourceTempFile = tempZip,
                    baseName = "OmniFormat_Backup_$stamp",
                    targetFormat = FileFormat.ZIP,
                    extensionOverride = "zip",
                    mimeTypeOverride = "application/zip"
                )
                uiState.update {
                    BannerQueue.enqueue(
                        it.copy(
                            backup = it.backup.copy(
                                isBackupBusy = false,
                                showBackupExportSheet = false
                            )
                        ),
                        newBanner(
                            strings().v120.backupExportSuccess(saved.displayPath),
                            BannerSeverity.SUCCESS,
                            null
                        )
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                val localized = ConversionErrorFormatter.localizeException(t, currentLanguage())
                uiState.update {
                    BannerQueue.enqueue(
                        it.copy(backup = it.backup.copy(isBackupBusy = false)),
                        newBanner(localized, BannerSeverity.ERROR, null)
                    )
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { tempZip.delete() }
                }
            }
        }
    }

    fun importOfflineBackupUri(uri: Uri) {
        var acquired = false
        uiState.update {
            acquired = false
            if (it.backup.isBackupBusy) {
                it
            } else {
                acquired = true
                it.copy(
                    backup = it.backup.copy(
                        isBackupBusy = true,
                        backupPasswordError = null
                    )
                )
            }
        }
        if (!acquired) return
        scope.launch {
            val tempZip = File(appContext.cacheDir, "omni_restore_in_${UUID.randomUUID()}.zip")
            try {
                val copied = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { inp ->
                        var total = 0L
                        val buf = ByteArray(COPY_BUFFER_BYTES)
                        tempZip.outputStream().buffered().use { out ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = inp.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > MAX_BACKUP_BYTES) {
                                    throw ConversionException(ConversionError.FileSizeLimitExceeded("32 MB"))
                                }
                                out.write(buf, 0, read)
                            }
                            out.flush()
                        }
                        total > MIN_ZIP_BYTES
                    } ?: false
                }
                if (!copied) {
                    withContext(Dispatchers.IO) { runCatching { tempZip.delete() } }
                    val s = strings()
                    uiState.update {
                        BannerQueue.enqueue(
                            it.copy(backup = it.backup.copy(isBackupBusy = false)),
                            newBanner(
                                s.v120.backupImportFailed(s.v140.backupReadFailed),
                                BannerSeverity.ERROR,
                                null
                            )
                        )
                    }
                    return@launch
                }
                if (offlineBackupEngine.isBackupEncrypted(tempZip)) {
                    val prevPath = uiState.value.backup.pendingBackupRestorePath
                    if (!prevPath.isNullOrBlank()) {
                        withContext(Dispatchers.IO) { runCatching { File(prevPath).delete() } }
                    }
                    uiState.update {
                        it.copy(
                            backup = it.backup.copy(
                                isBackupBusy = false,
                                pendingBackupRestorePath = tempZip.absolutePath,
                                backupPasswordError = null
                            )
                        )
                    }
                    return@launch
                }
                executeRestoreFromStagedZip(tempZip, password = "", deleteAfter = true)
            } catch (cancel: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { tempZip.delete() } }
                throw cancel
            } catch (t: Throwable) {
                withContext(Dispatchers.IO) { runCatching { tempZip.delete() } }
                val s = strings()
                val localized = if (findConversionError(t) == null && t.message.isNullOrBlank()) {
                    s.v140.backupInvalidFile
                } else {
                    ConversionErrorFormatter.localizeException(t, currentLanguage())
                }
                uiState.update {
                    BannerQueue.enqueue(
                        it.copy(backup = it.backup.copy(isBackupBusy = false)),
                        newBanner(
                            s.v120.backupImportFailed(localized),
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
            }
        }
    }

    fun confirmEncryptedBackupRestore(password: String) {
        var path: String? = null
        uiState.update {
            path = null
            val pending = it.backup.pendingBackupRestorePath
            if (it.backup.isBackupBusy || pending.isNullOrBlank()) {
                it
            } else {
                path = pending
                it.copy(
                    backup = it.backup.copy(
                        isBackupBusy = true,
                        backupPasswordError = null
                    )
                )
            }
        }
        val targetPath = path ?: return
        val file = File(targetPath)
        scope.launch {
            val exists = withContext(Dispatchers.IO) { file.exists() }
            if (!exists) {
                clearBackupPasswordDialogState()
                val s = strings()
                uiState.update {
                    BannerQueue.enqueue(
                        it,
                        newBanner(
                            s.v120.backupImportFailed(s.v140.backupTempExpired),
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
                return@launch
            }
            executeRestoreFromStagedZip(file, password = password, deleteAfter = false)
        }
    }

    fun dismissBackupPasswordDialog() {
        // Never clear state or asynchronously delete the staged ZIP while restore is actively reading it.
        if (uiState.value.backup.isBackupBusy) return
        val oldPath = clearBackupPasswordDialogState()
        if (!oldPath.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                runCatching { File(oldPath).delete() }
            }
        }
    }

    private fun clearBackupPasswordDialogState(): String? {
        val oldPath = uiState.value.backup.pendingBackupRestorePath
        uiState.update {
            it.copy(
                backup = it.backup.copy(
                    pendingBackupRestorePath = null,
                    backupPasswordError = null,
                    isBackupBusy = false
                )
            )
        }
        return oldPath
    }

    private suspend fun executeRestoreFromStagedZip(
        backupFile: File,
        password: String,
        deleteAfter: Boolean
    ) {
        try {
            val summary = offlineBackupEngine.restoreBackup(backupFile, password)
            withContext(Dispatchers.IO) { runCatching { backupFile.delete() } }
            reloadAppearancePreferencesIntoState()
            val s = strings()
            val baseMsg = s.v120.backupImportSuccess(
                summary.restoredRecipes,
                summary.restoredPipelines,
                summary.restoredSignatures
            )
            val fullMsg = if (summary.truncatedRecipes > 0 || summary.truncatedPipelines > 0) {
                "$baseMsg · ${s.v150.backupTruncatedNotice(summary.truncatedRecipes, summary.truncatedPipelines)}"
            } else {
                baseMsg
            }
            uiState.update {
                BannerQueue.enqueue(
                    it.copy(
                        backup = it.backup.copy(
                            isBackupBusy = false,
                            pendingBackupRestorePath = null,
                            backupPasswordError = null
                        )
                    ),
                    newBanner(
                        fullMsg,
                        BannerSeverity.SUCCESS,
                        null
                    )
                )
            }
        } catch (cancel: CancellationException) {
            if (deleteAfter) {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { backupFile.delete() } }
            }
            throw cancel
        } catch (t: Throwable) {
            val s = strings()
            val conversionError = findConversionError(t)
            val isPasswordError = conversionError == ConversionError.WrongPassword ||
                conversionError == ConversionError.PasswordRequired
            val localized = if (conversionError == null && t.message.isNullOrBlank()) {
                s.v140.backupInvalidFile
            } else {
                ConversionErrorFormatter.localizeException(t, currentLanguage())
            }
            if (!deleteAfter && isPasswordError) {
                uiState.update {
                    it.copy(
                        backup = it.backup.copy(
                            isBackupBusy = false,
                            backupPasswordError = localized
                        )
                    )
                }
            } else {
                withContext(Dispatchers.IO) { runCatching { backupFile.delete() } }
                uiState.update {
                    BannerQueue.enqueue(
                        it.copy(
                            backup = it.backup.copy(
                                isBackupBusy = false,
                                pendingBackupRestorePath = null,
                                backupPasswordError = null
                            )
                        ),
                        newBanner(
                            s.v120.backupImportFailed(localized),
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
            }
        }
    }

    // ---- In-app updates ----

    fun handleUpdate(action: UpdateAction, setAutoCheckUpdates: (Boolean) -> Unit) {
        when (action) {
            is UpdateAction.SetAutoCheckUpdates -> setAutoCheckUpdates(action.enabled)
            is UpdateAction.CheckForUpdates -> checkForAppUpdates(action.userInitiated)
            is UpdateAction.StartDownload -> startAppUpdateDownload(action.release)
            UpdateAction.CancelDownload -> cancelAppUpdateDownload()
            UpdateAction.DismissSheet -> dismissAppUpdateSheet()
        }
    }

    fun checkForAppUpdates(userInitiated: Boolean = true) {
        if (!AppDistribution.hasInAppUpdater) return
        val currentState = uiState.value.update.appUpdateState
        if (userInitiated &&
            (currentState is AppUpdateState.Available || currentState is AppUpdateState.ReadyToInstall)
        ) {
            uiState.update { it.copy(update = it.update.copy(showAppUpdateSheet = true)) }
            return
        }
        if (appUpdateJob?.isActive == true) {
            if (userInitiated &&
                (currentState is AppUpdateState.Downloading || currentState is AppUpdateState.Verifying)
            ) {
                uiState.update { it.copy(update = it.update.copy(showAppUpdateSheet = true)) }
            }
            return
        }
        val currentVer = currentAppVersionName()
        val token = updateGeneration.incrementAndGet()
        val job = scope.launch {
            try {
                uiState.update {
                    if (updateGeneration.get() == token) {
                        it.copy(update = it.update.copy(appUpdateState = AppUpdateState.Checking))
                    } else {
                        it
                    }
                }
                userPreferencesRepository.setLastAutoUpdateCheckMs(System.currentTimeMillis())
                val res = appUpdateManager.checkLatestRelease(currentVer)
                if (updateGeneration.get() != token) return@launch
                when (res) {
                    is AppUpdateManager.CheckResult.UpdateAvailable -> {
                        uiState.update {
                            if (updateGeneration.get() != token) return@update it
                            it.copy(
                                update = it.update.copy(
                                    appUpdateState = AppUpdateState.Available(currentVer, res.release),
                                    showAppUpdateSheet = true
                                )
                            )
                        }
                    }
                    is AppUpdateManager.CheckResult.UpToDate -> {
                        uiState.update {
                            if (updateGeneration.get() != token) return@update it
                            BannerQueue.enqueue(
                                it.copy(
                                    update = it.update.copy(
                                        appUpdateState = if (userInitiated) {
                                            AppUpdateState.UpToDate(currentVer)
                                        } else {
                                            AppUpdateState.Idle
                                        }
                                    )
                                ),
                                if (userInitiated) {
                                    newBanner(
                                        strings().appUpdate.upToDateBanner(currentVer),
                                        BannerSeverity.INFO,
                                        null
                                    )
                                } else {
                                    null
                                }
                            )
                        }
                    }
                    is AppUpdateManager.CheckResult.Failure -> {
                        uiState.update {
                            if (updateGeneration.get() != token) return@update it
                            if (userInitiated) {
                                it.copy(
                                    update = it.update.copy(
                                        appUpdateState = AppUpdateState.Error(currentVer, res.reason),
                                        showAppUpdateSheet = true
                                    )
                                )
                            } else {
                                it.copy(update = it.update.copy(appUpdateState = AppUpdateState.Idle))
                            }
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } finally {
                if (updateGeneration.get() == token) {
                    appUpdateJob = null
                }
            }
        }
        if (updateGeneration.get() == token) {
            appUpdateJob = job
        }
    }

    fun startAppUpdateDownload(release: AppUpdateReleaseInfo) {
        if (!AppDistribution.hasInAppUpdater) return
        if (appUpdateJob?.isActive == true) return
        val currentVer = currentAppVersionName()
        val currentCode = currentAppVersionCode()
        val priorCleanup = updateCleanupJob
        updateCleanupJob = null
        val token = updateGeneration.incrementAndGet()
        val job = scope.launch {
            try {
                uiState.update {
                    if (updateGeneration.get() != token) return@update it
                    it.copy(
                        update = it.update.copy(
                            appUpdateState = AppUpdateState.Downloading(
                                currentVersion = currentVer,
                                release = release,
                                downloadedBytes = 0L,
                                totalBytes = release.apkSizeBytes
                            ),
                            showAppUpdateSheet = true
                        )
                    )
                }
                // Wait for any in-flight cancel cleanup before creating new files in the updates directory.
                priorCleanup?.cancelAndJoin()
                currentCoroutineContext().ensureActive()
                if (updateGeneration.get() != token) return@launch
                val res = appUpdateManager.downloadAndVerifyApk(
                    release = release,
                    currentVersionCode = currentCode,
                    onProgress = { downloaded, total ->
                        if (updateGeneration.get() != token) return@downloadAndVerifyApk
                        uiState.update { state ->
                            if (updateGeneration.get() == token &&
                                state.update.appUpdateState is AppUpdateState.Downloading
                            ) {
                                state.copy(
                                    update = state.update.copy(
                                        appUpdateState = AppUpdateState.Downloading(
                                            currentVersion = currentVer,
                                            release = release,
                                            downloadedBytes = downloaded,
                                            totalBytes = total
                                        )
                                    )
                                )
                            } else {
                                state
                            }
                        }
                    },
                    onVerifying = {
                        if (updateGeneration.get() != token) return@downloadAndVerifyApk
                        uiState.update {
                            if (updateGeneration.get() != token) return@update it
                            it.copy(
                                update = it.update.copy(
                                    appUpdateState = AppUpdateState.Verifying(currentVer, release)
                                )
                            )
                        }
                    }
                )
                if (updateGeneration.get() != token) return@launch
                when (res) {
                    is AppUpdateManager.DownloadResult.Success -> {
                        val needsPerm = !appUpdateManager.canInstallPackages()
                        uiState.update {
                            if (updateGeneration.get() != token) return@update it
                            it.copy(
                                update = it.update.copy(
                                    appUpdateState = AppUpdateState.ReadyToInstall(
                                        currentVersion = currentVer,
                                        release = release,
                                        apkFilePath = res.apkFile.absolutePath,
                                        verifiedSha256 = res.verifiedSha256,
                                        needsInstallPermission = needsPerm
                                    ),
                                    showAppUpdateSheet = true
                                )
                            )
                        }
                    }
                    is AppUpdateManager.DownloadResult.Failure -> {
                        uiState.update {
                            if (updateGeneration.get() != token) return@update it
                            it.copy(
                                update = it.update.copy(
                                    appUpdateState = AppUpdateState.Error(currentVer, res.reason, release),
                                    showAppUpdateSheet = true
                                )
                            )
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } finally {
                if (updateGeneration.get() == token) {
                    appUpdateJob = null
                }
            }
        }
        if (updateGeneration.get() == token) {
            appUpdateJob = job
        }
    }

    fun cancelAppUpdateDownload() {
        val current = uiState.value.update.appUpdateState
        val cancelToken = updateGeneration.incrementAndGet()
        val oldJob = appUpdateJob
        appUpdateJob = null
        oldJob?.cancel()
        val previousCleanup = updateCleanupJob
        updateCleanupJob = scope.launch(Dispatchers.IO) {
            previousCleanup?.join()
            oldJob?.join()
            if (updateGeneration.get() == cancelToken) {
                appUpdateManager.cleanupStaleUpdateApks()
            }
        }
        val release = when (current) {
            is AppUpdateState.Downloading -> current.release
            is AppUpdateState.Verifying -> current.release
            else -> null
        }
        uiState.update {
            it.copy(
                update = it.update.copy(
                    appUpdateState = if (release != null) {
                        AppUpdateState.Available(currentAppVersionName(), release)
                    } else {
                        AppUpdateState.Idle
                    }
                )
            )
        }
    }

    fun dismissAppUpdateSheet() {
        val current = uiState.value.update.appUpdateState
        if (current is AppUpdateState.Downloading || current is AppUpdateState.Verifying) {
            cancelAppUpdateDownload()
        }
        uiState.update { it.copy(update = it.update.copy(showAppUpdateSheet = false)) }
    }

    fun refreshInstallPermissionState(onReadyToInstall: (File) -> Unit = {}) {
        val state = uiState.value.update.appUpdateState as? AppUpdateState.ReadyToInstall ?: return
        if (!state.needsInstallPermission || !appUpdateManager.canInstallPackages()) return
        val apkPath = state.apkFilePath
        val apkFile = File(apkPath)
        scope.launch(Dispatchers.IO) {
            val valid = runCatching { apkFile.exists() && apkFile.isFile }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (valid) {
                    uiState.update { current ->
                        val ready = current.update.appUpdateState as? AppUpdateState.ReadyToInstall
                        if (ready != null && ready.apkFilePath == apkPath && ready.needsInstallPermission) {
                            current.copy(
                                update = current.update.copy(appUpdateState = ready.copy(needsInstallPermission = false))
                            )
                        } else {
                            current
                        }
                    }
                    onReadyToInstall(apkFile)
                } else {
                    uiState.update { current ->
                        val ready = current.update.appUpdateState as? AppUpdateState.ReadyToInstall
                        if (ready != null && ready.apkFilePath == apkPath) {
                            current.copy(
                                update = current.update.copy(
                                    appUpdateState = AppUpdateState.Available(ready.currentVersion, ready.release)
                                )
                            )
                        } else {
                            current
                        }
                    }
                }
            }
        }
    }

    fun syncReadyApkAfterCacheClear() {
        val currentState = uiState.value.update.appUpdateState
        if (currentState is AppUpdateState.ReadyToInstall && !File(currentState.apkFilePath).exists()) {
            uiState.update {
                it.copy(update = it.update.copy(appUpdateState = AppUpdateState.Idle))
            }
        }
    }

    private fun currentAppVersionName(): String = runCatching {
        val pm = appContext.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(appContext.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(appContext.packageName, 0)
        }
        info.versionName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: BuildConfig.VERSION_NAME

    private fun currentAppVersionCode(): Long = runCatching {
        val pm = appContext.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(appContext.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(appContext.packageName, 0)
        }
        PackageInfoCompat.getLongVersionCode(info)
    }.getOrDefault(BuildConfig.VERSION_CODE.toLong())

    companion object {
        private const val COPY_BUFFER_BYTES = 32 * 1024
        private const val MIN_ZIP_BYTES = 22L
        private const val MAX_BACKUP_BYTES = 32L * 1024L * 1024L
        private const val MAX_CAUSE_DEPTH = 16

        internal fun findConversionError(root: Throwable): ConversionError? {
            var current: Throwable? = root
            val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
            var depth = 0
            while (current != null && depth < MAX_CAUSE_DEPTH && visited.add(current)) {
                if (current is ConversionException) return current.error
                current = current.cause
                depth++
            }
            return null
        }
    }
}
