package com.omniformat.app

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.omniformat.app.data.engine.ConversionCoordinator
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.history.TaskPasswordVault
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.BarcodeTaskAction
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.VideoTaskAction
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.work.ConversionCancelReceiver
import com.omniformat.app.work.ConversionNotifier
import com.omniformat.app.work.ConversionWorkScheduler
import com.omniformat.app.work.ConversionWorker
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkAndPersistenceBehaviorTest {

    private lateinit var context: Context
    private lateinit var originalLocale: Locale

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        originalLocale = Locale.getDefault()
        clearAppState()
    }

    @After
    fun tearDown() {
        Locale.setDefault(originalLocale)
        clearAppState()
    }

    private fun clearAppState() {
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.getSharedPreferences("omniformat_user_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("omniformat_widget_state", Context.MODE_PRIVATE).edit().clear().commit()
        val notifMgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notifMgr.cancelAll()
    }

    private fun initializeWorkManagerIfNeeded() {
        runCatching { WorkManager.getInstance(context) }.onFailure {
            val config = Configuration.Builder()
                .setMinimumLoggingLevel(Log.DEBUG)
                .setExecutor(Executors.newSingleThreadExecutor())
                .setTaskExecutor(Executors.newSingleThreadExecutor())
                .setWorkerFactory(object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters
                    ): ListenableWorker? = null
                })
                .build()
            WorkManager.initialize(context, config)
        }
    }

    // ---- 1. TaskRepository ----

    @Test
    fun taskRepository_sanitizesNonFiniteFloatsOnPersistAndReload() = runBlocking {
        val repo = TaskRepository(context)
        val nonFiniteTask = sampleTask(
            id = "nan-task",
            status = TaskStatus.COMPLETED,
            progress = Float.NaN,
            imageEditOptions = ImageEditOptions(watermarkOpacity = Float.POSITIVE_INFINITY)
        ).copy(
            pdfWatermarkOpacity = Float.NaN,
            pdfWatermarkAngle = Float.NEGATIVE_INFINITY,
            pdfWatermarkFontSize = Float.NaN,
            mediaSpeed = Float.POSITIVE_INFINITY,
            audioFadeInSec = Float.NaN,
            audioFadeOutSec = Float.NEGATIVE_INFINITY,
            pdfPageNumberFontSize = Float.NaN,
            pdfPageNumberMarginPt = Float.POSITIVE_INFINITY,
            videoTargetSizeMb = Float.NaN,
            scanContrastBoost = Float.POSITIVE_INFINITY,
            pdfSignCenterXRatio = Float.NaN,
            pdfSignCenterYRatio = Float.NEGATIVE_INFINITY,
            pdfSignWidthRatio = Float.NaN,
            videoFrameIntervalSec = Float.POSITIVE_INFINITY
        )

        repo.insertAll(listOf(nonFiniteTask))
        val historyFile = File(context.filesDir, "conversion_history.json")
        assertTrue("History JSON must be persisted even with NaN/Infinity floats", historyFile.isFile)

        val reloaded = TaskRepository(context)
        val loaded = reloaded.find("nan-task")
        assertNotNull("Task with sanitized floats must reload", loaded)
        val task = requireNotNull(loaded)
        assertTrue(task.progress.isFinite())
        assertEquals(1f, task.progress, 0.001f)
        assertTrue(task.imageEditOptions.watermarkOpacity.isFinite())
        assertTrue(task.pdfWatermarkOpacity.isFinite())
        assertTrue(task.pdfWatermarkAngle.isFinite())
        assertTrue(task.pdfWatermarkFontSize.isFinite())
        assertTrue(task.mediaSpeed.isFinite())
        assertTrue(task.audioFadeInSec.isFinite())
        assertTrue(task.audioFadeOutSec.isFinite())
        assertTrue(task.pdfPageNumberFontSize.isFinite())
        assertTrue(task.pdfPageNumberMarginPt.isFinite())
        assertTrue(task.videoTargetSizeMb.isFinite())
        assertTrue(task.scanContrastBoost.isFinite())
        assertTrue(task.pdfSignCenterXRatio.isFinite())
        assertTrue(task.pdfSignCenterYRatio.isFinite())
        assertTrue(task.pdfSignWidthRatio.isFinite())
        assertTrue(task.videoFrameIntervalSec.isFinite())
    }

    @Test
    fun taskRepository_initCompletesLoadedEvenWhenFilesDirThrows() = runBlocking {
        val throwingContext = object : android.content.ContextWrapper(context) {
            override fun getFilesDir(): File {
                throw IllegalStateException("Simulated filesDir failure")
            }
        }
        val repo = TaskRepository(throwingContext)
        withTimeout(3_000L) {
            repo.awaitLoaded()
        }
        assertTrue(repo.tasks.value.isEmpty())
    }

    @Test
    fun taskRepository_isolatesCorruptRecordBacksUpCorruptBakAndMapsUnknownStatusToFailed() = runBlocking {
        // A. Mixed valid + malformed + unknown status records
        val arr = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("id", "unknown-status-task")
                    put("sourceName", "doc.pdf")
                    put("sourceFormat", "PDF")
                    put("targetFormat", "PNG")
                    put("status", "FUTURE_UNKNOWN_STATE")
                    put("progress", 0.5)
                }
            )
            put("not-a-json-object")
            put(
                JSONObject().apply {
                    put("id", "valid-task")
                    put("sourceName", "good.png")
                    put("sourceFormat", "PNG")
                    put("targetFormat", "JPG")
                    put("status", "COMPLETED")
                    put("progress", 1.0)
                }
            )
        }
        File(context.filesDir, "conversion_history.json").writeText(arr.toString(), Charsets.UTF_8)

        val repoA = TaskRepository(context)
        repoA.awaitLoaded()
        val unknownTask = repoA.find("unknown-status-task")
        assertNotNull(unknownTask)
        assertEquals("Unknown status must not silently become COMPLETED", TaskStatus.FAILED, unknownTask?.status)
        assertEquals(TaskStatus.COMPLETED, repoA.find("valid-task")?.status)

        // B. Only .bak exists and is corrupt -> must be quarantined to .corrupt
        File(context.filesDir, "conversion_history.json").delete()
        val bakFile = File(context.filesDir, "conversion_history.json.bak").apply {
            writeText("{corrupt-json", Charsets.UTF_8)
        }
        val corruptFile = File(context.filesDir, "conversion_history.json.corrupt")
        val repoB = TaskRepository(context)
        repoB.awaitLoaded()
        assertTrue(repoB.tasks.value.isEmpty())
        assertFalse("Corrupt .bak file should be moved away", bakFile.exists())
        assertTrue("Corrupt .bak file should be backed up to .corrupt", corruptFile.exists())
    }

    @Test
    fun taskRepository_mutatePersistsBeforeUpdatingStateAndPropagatesIoException() = runBlocking {
        val vault = TaskPasswordVault()
        val repo = TaskRepository(context, vault)
        val initial = sampleTask(
            id = "existing-task",
            status = TaskStatus.QUEUED,
            archivePassword = "initial-password"
        )
        repo.insertAll(listOf(initial))

        // Block AtomicFile's .new write target with a non-empty directory so startWrite() throws IOException.
        val historyFile = File(context.filesDir, "conversion_history.json")
        val newTargetDir = File(context.filesDir, "conversion_history.json.new")
        historyFile.delete()
        assertTrue(historyFile.mkdirs())
        File(historyFile, "block.txt").writeText("block")
        assertTrue(newTargetDir.mkdirs())
        File(newTargetDir, "block.txt").writeText("block")

        try {
            repo.insertAll(
                listOf(
                    sampleTask(
                        id = "ghost-task",
                        status = TaskStatus.QUEUED,
                        archivePassword = "ghost-password"
                    )
                )
            )
            fail("Expected IOException when persistence fails")
        } catch (_: IOException) {
            // Expected
        } finally {
            newTargetDir.deleteRecursively()
            historyFile.deleteRecursively()
        }

        assertEquals(listOf("existing-task"), repo.tasks.value.map { it.id })
        assertEquals("initial-password", vault.get("existing-task")?.archivePassword)
        assertNull(vault.get("ghost-task"))
    }

    // ---- 2. UserPreferencesRepository ----

    @Test
    fun userPreferencesRepository_sanitizesNonFiniteCornerRadius() {
        val prefs = UserPreferencesRepository(context)
        prefs.setCornerRadiusDp(Float.NaN)
        assertEquals(UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP, prefs.getCornerRadiusDp(), 0.001f)

        prefs.setCornerRadiusDp(Float.POSITIVE_INFINITY)
        assertEquals(UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP, prefs.getCornerRadiusDp(), 0.001f)

        context.getSharedPreferences("omniformat_user_prefs", Context.MODE_PRIVATE)
            .edit()
            .putFloat("corner_radius_dp", Float.NaN)
            .commit()
        assertEquals(UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP, prefs.getCornerRadiusDp(), 0.001f)
    }

    // ---- 3. PipelineRepository ----

    @Test
    fun pipelineRepository_rejectsBuiltInIdCollisionAndDeduplicatesOnLoad() = runBlocking {
        val builtInId = ConversionPipeline.BUILT_IN_PIPELINES.first().id
        val repo = PipelineRepository(context)
        repo.awaitLoaded()

        try {
            repo.saveCustomPipeline(customPipeline(id = builtInId, name = "Evil Collision"))
            fail("Expected IllegalArgumentException for colliding built-in pipeline ID")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        val dupArr = JSONArray().apply {
            put(ConversionPipeline.toJson(customPipeline(id = "dup-1", name = "First Name")))
            put(ConversionPipeline.toJson(customPipeline(id = "dup-1", name = "Duplicate Name")))
            put(ConversionPipeline.toJson(customPipeline(id = builtInId, name = "Sneaky BuiltIn")))
        }
        File(context.filesDir, "custom_pipelines.json").writeText(dupArr.toString(), Charsets.UTF_8)

        val reloaded = PipelineRepository(context)
        val custom = reloaded.customPipelinesSnapshot()
        assertEquals(listOf("dup-1"), custom.map { it.id })
        assertEquals("First Name", custom.first().name)
    }

    // ---- 4. SavedSignatureRepository ----

    @Test
    fun savedSignatureRepository_replaceAllIsAtomicAndCleansUpTempFiles() = runBlocking {
        val repo = SavedSignatureRepository(context)
        val srcDir = File(context.cacheDir, "sig_src_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val oldPng = File(srcDir, "old.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val savedOld = repo.saveSignatureFromFile(oldPng)
            assertNotNull(savedOld)

            val newA = File(srcDir, "newA.png").apply { writeBytes(byteArrayOf(10, 20, 30, 40)) }
            val newB = File(srcDir, "newB.png").apply { writeBytes(byteArrayOf(50, 60, 70, 80)) }

            val count = repo.replaceAllFromFiles(listOf("sig_a" to newA, "sig_b" to newB))
            assertEquals(2, count)
            val ids = repo.signaturesSnapshot().map { it.id }.toSet()
            assertEquals(setOf("sig_a", "sig_b"), ids)

            val sigDir = File(context.filesDir, "saved_signatures")
            val leftovers = sigDir.listFiles()?.filter { it.name.endsWith(".tmp") || it.name.startsWith(".rollback_") }.orEmpty()
            assertTrue("No .tmp or rollback dirs should remain: $leftovers", leftovers.isEmpty())
        } finally {
            srcDir.deleteRecursively()
        }
    }

    @Test
    fun savedSignatureRepository_rollsBackOnReplaceFailureAndCleansTempFiles() = runBlocking {
        val repo = SavedSignatureRepository(context)
        val srcDir = File(context.cacheDir, "sig_fail_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val oldFile = File(srcDir, "orig.png").apply { writeBytes(byteArrayOf(7, 8, 9, 10)) }
            val existing = requireNotNull(repo.saveSignatureFromFile(oldFile))
            val existingBytes = File(existing.path).readBytes()

            // Pass a valid file first, then a directory whose length may be 0 or unreadable target file:
            // Make a real unreadable collision by injecting failure via a pre-existing directory named new_b.png.
            val sigDir = File(context.filesDir, "saved_signatures")
            val blockingDir = File(sigDir, "sig_block.png").apply { mkdirs() }
            val blockerChild = File(blockingDir, "keep").apply { writeText("x") }
            assertTrue(blockerChild.exists())

            val validNew = File(srcDir, "new1.png").apply { writeBytes(byteArrayOf(99, 98, 97, 96)) }
            val secondNew = File(srcDir, "new2.png").apply { writeBytes(byteArrayOf(11, 22, 33, 44)) }

            try {
                repo.replaceAllFromFiles(listOf("sig_new1" to validNew, "sig_block" to secondNew))
                fail("Expected IOException when replacing onto a non-empty directory")
            } catch (_: IOException) {
                // Expected
            } finally {
                blockingDir.deleteRecursively()
            }

            val after = repo.signaturesSnapshot()
            assertEquals("Original signature must remain after failed atomic replace", listOf(existing.id), after.map { it.id })
            assertTrue(existingBytes.contentEquals(File(existing.path).readBytes()))
            assertFalse(File(sigDir, "sig_new1.png").exists())
            val leftovers = sigDir.listFiles()?.filter { it.name.endsWith(".tmp") || it.name.startsWith(".rollback_") }.orEmpty()
            assertTrue("No .tmp or rollback dirs should remain: $leftovers", leftovers.isEmpty())
        } finally {
            srcDir.deleteRecursively()
        }
    }

    // ---- 5. OmniQuickWidgetProvider ----

    @Test
    fun widgetProvider_hideFilenameNeverStoresPlaintextAndClearsLegacyKeyOnEnable() {
        val prefs = UserPreferencesRepository(context)
        val widgetPrefs = context.getSharedPreferences("omniformat_widget_state", Context.MODE_PRIVATE)
        val secretName = "SalaryReport_2027.pdf"

        // Record while visible -> stored normally
        prefs.setWidgetHideFilename(false)
        OmniQuickWidgetProvider.recordLatestTaskSummary(context, "✓ $secretName")
        assertTrue(widgetPrefs.getString("latest_status", null)?.contains(secretName) == true)

        // Enabling hide filename must immediately wipe plaintext key
        prefs.setWidgetHideFilename(true)
        assertFalse(widgetPrefs.contains("latest_status"))
        assertFalse(widgetPrefs.all.values.any { it.toString().contains(secretName) })

        // Recording another task while hidden must write ZERO plaintext filename
        val secondSecret = "PassportScan_Confidential.jpg"
        OmniQuickWidgetProvider.recordLatestTaskSummary(context, "✓ $secondSecret")
        assertFalse(widgetPrefs.contains("latest_status"))
        assertFalse(widgetPrefs.all.values.any { it.toString().contains(secondSecret) })

        // Default fallback language matches UserPreferencesRepository.resolveDefaultLanguage
        Locale.setDefault(Locale.US)
        assertEquals(AppLanguage.EN, UserPreferencesRepository.resolveDefaultLanguage())
        val resolvedEn = OmniQuickWidgetProvider.resolveDisplayStatus(
            rawStatus = "✓",
            hideFilename = true,
            language = UserPreferencesRepository.resolveDefaultLanguage()
        )
        assertEquals(stringsForLanguage(AppLanguage.EN).v140.widgetHiddenSummary, resolvedEn)
    }

    // ---- 6. ConversionNotifier ----

    @Test
    fun conversionNotifier_resolveForegroundServiceTypeMatchesSdkAndTaskKinds() {
        val docTask = sampleTask(sourceFormat = FileFormat.DOCX, targetFormat = FileFormat.PDF)
        val imageTask = sampleTask(sourceFormat = FileFormat.PNG, targetFormat = FileFormat.JPG)
        val ocrTask = sampleTask(sourceFormat = FileFormat.PDF, targetFormat = FileFormat.TXT, isOcrTask = true)
        val archiveTask = sampleTask(sourceFormat = FileFormat.PDF, targetFormat = FileFormat.ZIP).copy(isArchivePack = true)
        val barcodeTask = sampleTask(
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.PNG,
            barcodeAction = BarcodeTaskAction.GENERATE
        )
        val mediaPipelineTask = sampleTask(
            sourceFormat = FileFormat.PDF,
            targetFormat = FileFormat.PDF,
            pipelineSpecJson = """{"steps":[{"kind":"OFFLINE_OCR"}]}"""
        )

        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            ConversionNotifier.resolveForegroundServiceType(listOf(docTask), Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            ConversionNotifier.resolveForegroundServiceType(listOf(imageTask), Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            ConversionNotifier.resolveForegroundServiceType(listOf(ocrTask), Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            ConversionNotifier.resolveForegroundServiceType(listOf(mediaPipelineTask), Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            ConversionNotifier.resolveForegroundServiceType(listOf(archiveTask), Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            ConversionNotifier.resolveForegroundServiceType(listOf(barcodeTask), Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            ConversionNotifier.resolveForegroundServiceType(listOf(imageTask), Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        )
        assertEquals(
            0,
            ConversionNotifier.resolveForegroundServiceType(listOf(imageTask), Build.VERSION_CODES.P)
        )
    }

    @Test
    fun conversionNotifier_notificationsUsePrivateVisibilityAndRedactedPublicVersion() {
        val prefs = UserPreferencesRepository(context)
        prefs.setAppLanguage(AppLanguage.EN)
        prefs.setOutputSubfolder("PrivateTaxes")
        val notifier = ConversionNotifier(context, prefs)
        val secretFile = "ConfidentialPayroll.pdf"

        val progress = notifier.progressNotification(
            index = 0,
            total = 2,
            fileName = secretFile,
            progress = 0.45f,
            waiting = false,
            jobId = UUID.randomUUID().toString()
        )
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, progress.visibility)
        assertNotNull(progress.publicVersion)
        val progressPublic = requireNotNull(progress.publicVersion)
        val progressPubTitle = progressPublic.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val progressPubText = progressPublic.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertFalse(progressPubTitle.contains(secretFile))
        assertFalse(progressPubText.contains(secretFile))
        assertFalse(progressPubTitle.contains("PrivateTaxes"))
        assertFalse(progressPubText.contains("PrivateTaxes"))

        notifier.postSummary(notificationId = 4101, succeeded = 1, failed = 0, lastName = secretFile)
        val notifMgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(notifMgr).allNotifications.single()
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)
        assertNotNull(posted.publicVersion)
        val resultPublic = requireNotNull(posted.publicVersion)
        val resultPubTitle = resultPublic.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val resultPubText = resultPublic.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertFalse(resultPubTitle.contains(secretFile))
        assertFalse(resultPubText.contains(secretFile))
        assertFalse(resultPubTitle.contains("PrivateTaxes"))
        assertFalse(resultPubText.contains("PrivateTaxes"))
    }

    // ---- 7. ConversionWorkScheduler ----

    @Test
    fun conversionWorkScheduler_enqueuesCancelsAndReconcilesOrphans() = runBlocking {
        initializeWorkManagerIfNeeded()
        val wm = WorkManager.getInstance(context)
        val prefs = UserPreferencesRepository(context)
        prefs.setAppLanguage(AppLanguage.EN)
        val repo = TaskRepository(context)
        val scheduler = ConversionWorkScheduler(context, repo, prefs)

        val liveJobId = UUID.randomUUID().toString()
        val orphanJobId = UUID.randomUUID().toString()
        repo.insertAll(
            listOf(
                sampleTask(id = "live-task", jobId = liveJobId, status = TaskStatus.QUEUED),
                sampleTask(id = "orphan-task", jobId = orphanJobId, status = TaskStatus.CONVERTING)
            )
        )

        scheduler.enqueue(liveJobId)
        val liveInfo = requireNotNull(wm.getWorkInfoById(UUID.fromString(liveJobId)).get(3, TimeUnit.SECONDS))
        assertFalse(liveInfo.state.isFinished)

        scheduler.reconcileOrphanedTasks()
        assertEquals(TaskStatus.QUEUED, repo.find("live-task")?.status)
        assertEquals(TaskStatus.FAILED, repo.find("orphan-task")?.status)

        scheduler.cancelJob(liveJobId)
        val cancelledInfo = requireNotNull(wm.getWorkInfoById(UUID.fromString(liveJobId)).get(3, TimeUnit.SECONDS))
        assertEquals(WorkInfo.State.CANCELLED, cancelledInfo.state)
    }

    // ---- 8. ConversionCancelReceiver ----

    @Test
    fun conversionCancelReceiver_cancelsMatchingActiveTasksAndCleansOnlyQueuedStagedFiles() = runBlocking {
        initializeWorkManagerIfNeeded()
        val prefs = UserPreferencesRepository(context)
        prefs.setAppLanguage(AppLanguage.EN)
        val repo = TaskRepository(context)
        val uriCache = UriCacheRepository(context)
        val notifier = ConversionNotifier(context, prefs)
        val scheduler = ConversionWorkScheduler(context, repo, prefs)

        val stagingDir = File(context.cacheDir, "import_staging").apply { mkdirs() }
        val queuedFile = File(stagingDir, "queued.pdf").apply { writeText("q") }
        val convertingFile = File(stagingDir, "converting.pdf").apply { writeText("c") }
        val jobId = UUID.randomUUID().toString()

        repo.insertAll(
            listOf(
                sampleTask(
                    id = "q1",
                    jobId = jobId,
                    status = TaskStatus.QUEUED,
                    sourcePaths = listOf(queuedFile.absolutePath)
                ),
                sampleTask(
                    id = "c1",
                    jobId = jobId,
                    status = TaskStatus.CONVERTING,
                    sourcePaths = listOf(convertingFile.absolutePath)
                )
            )
        )

        val receiver = ConversionCancelReceiver().apply {
            this.taskRepository = repo
            this.workScheduler = scheduler
            this.uriCacheRepository = uriCache
            this.notifier = notifier
            this.userPreferencesRepository = prefs
        }

        // Call performCancelJob directly so Hilt_ConversionCancelReceiver.onReceive does not overwrite test fields.
        receiver.performCancelJob(jobId)

        assertEquals(TaskStatus.FAILED, repo.find("q1")?.status)
        assertEquals(TaskStatus.FAILED, repo.find("c1")?.status)
        assertFalse("Queued staged file should be deleted on cancel", queuedFile.exists())
        assertTrue("Converting staged file must be kept until worker exits", convertingFile.exists())

        // Unrelated action or blank jobId must be ignored without touching other tasks
        repo.insertAll(listOf(sampleTask(id = "keep", jobId = "other-job", status = TaskStatus.QUEUED)))
        receiver.onReceive(context, Intent("com.omniformat.app.action.OTHER"))
        receiver.onReceive(context, Intent(ConversionCancelReceiver.ACTION_CANCEL_JOB))
        assertEquals(TaskStatus.QUEUED, repo.find("keep")?.status)
    }

    @Test
    fun savedSignatureRepository_awaitsLoadedAndRollsBackOnCopyFailure() = runBlocking {
        val sigDir = File(context.filesDir, "saved_signatures").apply { mkdirs() }
        val preExisting = File(sigDir, "sig_pre.png").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }
        val repo = SavedSignatureRepository(context)
        withTimeout(3_000L) {
            repo.awaitLoaded()
        }
        assertEquals(listOf("sig_pre"), repo.signatures.value.map { it.id })

        val srcDir = File(context.cacheDir, "sig_copy_fail_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val first = File(srcDir, "a.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val second = File(srcDir, "b.png").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
            var copied = 0
            try {
                repo.replaceAllFromFilesInternal(
                    validatedPngs = listOf("sig_a" to first, "sig_b" to second),
                    copyFile = { src, dest ->
                        copied++
                        if (copied == 2) throw IOException("Injected disk-full failure")
                        dest.writeBytes(src.readBytes())
                    }
                )
                fail("Expected IOException on copy failure")
            } catch (_: IOException) {
                // Expected
            }
            assertTrue("Original signature must remain intact", preExisting.exists())
            assertEquals(listOf("sig_pre"), repo.signaturesSnapshot().map { it.id })
            val leftovers = sigDir.listFiles()?.filter { it.name.endsWith(".tmp") || it.name.startsWith(".rollback_") }.orEmpty()
            assertTrue("No .tmp or rollback artifacts should remain: $leftovers", leftovers.isEmpty())
        } finally {
            srcDir.deleteRecursively()
        }
    }

    @Test
    fun conversionWorker_failBatchOnForegroundTimeoutFailsQueuedSiblingsOnlyInSameBatch() = runBlocking {
        val repo = TaskRepository(context)
        val batchJobId = UUID.randomUUID().toString()
        val otherJobId = UUID.randomUUID().toString()
        repo.insertAll(
            listOf(
                sampleTask(id = "cur", jobId = batchJobId, status = TaskStatus.CONVERTING, archivePassword = "pw"),
                sampleTask(id = "q-sib", jobId = batchJobId, status = TaskStatus.QUEUED, pdfProtectPassword = "pw2"),
                sampleTask(id = "done-sib", jobId = batchJobId, status = TaskStatus.COMPLETED, progress = 1f),
                sampleTask(id = "other", jobId = otherJobId, status = TaskStatus.QUEUED)
            )
        )

        val snapshots = ConversionWorker.failBatchOnForegroundTimeout(
            taskRepository = repo,
            jobId = batchJobId,
            currentTaskId = "cur",
            pendingTaskIds = listOf("cur", "q-sib"),
            timeoutMessage = "Timed out",
            timestamp = "01-02 12:34"
        )
        assertEquals(setOf("cur", "q-sib"), snapshots.map { it.id }.toSet())
        assertEquals(TaskStatus.FAILED, repo.find("cur")?.status)
        assertEquals(TaskStatus.FAILED, repo.find("q-sib")?.status)
        assertEquals("Timed out", repo.find("q-sib")?.errorMessage)
        assertEquals(TaskStatus.COMPLETED, repo.find("done-sib")?.status)
        assertEquals(TaskStatus.QUEUED, repo.find("other")?.status)

        // Blank jobId legacy path also fails pending queued siblings
        repo.insertAll(
            listOf(
                sampleTask(id = "leg-cur", jobId = "", status = TaskStatus.CONVERTING),
                sampleTask(id = "leg-q", jobId = "", status = TaskStatus.QUEUED)
            )
        )
        val legacySnaps = ConversionWorker.failBatchOnForegroundTimeout(
            taskRepository = repo,
            jobId = "",
            currentTaskId = "leg-cur",
            pendingTaskIds = listOf("leg-cur", "leg-q"),
            timeoutMessage = "Legacy timeout",
            timestamp = "01-02 12:35"
        )
        assertEquals(setOf("leg-cur", "leg-q"), legacySnaps.map { it.id }.toSet())
        assertEquals(TaskStatus.FAILED, repo.find("leg-cur")?.status)
        assertEquals(TaskStatus.FAILED, repo.find("leg-q")?.status)
        assertEquals(TaskStatus.QUEUED, repo.find("other")?.status)
    }

    @Test
    fun conversionWorker_getForegroundInfoAwaitsTaskRepositoryLoad() = runBlocking {
        // Seed disk history with an active image task so getForegroundInfo must await load to detect mediaProcessing.
        val jobId = UUID.randomUUID().toString()
        val arr = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("id", "fg-img")
                    put("sourceName", "photo.png")
                    put("sourceFormat", "PNG")
                    put("targetFormat", "JPG")
                    put("status", "QUEUED")
                    put("jobId", jobId)
                }
            )
        }
        File(context.filesDir, "conversion_history.json").writeText(arr.toString(), Charsets.UTF_8)

        val repo = TaskRepository(context)
        val prefs = UserPreferencesRepository(context)
        val notifier = ConversionNotifier(context, prefs)
        val params = allocateWorkerParams(jobId)
        val worker = ConversionWorker(
            appContext = context,
            params = params,
            taskRepository = repo,
            coordinator = allocateWithoutInit(ConversionCoordinator::class.java),
            notifier = notifier,
            uriCacheRepository = UriCacheRepository(context),
            userPreferencesRepository = prefs
        )

        val fgInfo = worker.getForegroundInfo()
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, fgInfo.foregroundServiceType)
    }
}

private fun sampleTask(
    id: String = UUID.randomUUID().toString(),
    jobId: String = UUID.randomUUID().toString(),
    sourceName: String = "secret_contract.pdf",
    sourceFormat: FileFormat = FileFormat.PDF,
    targetFormat: FileFormat = FileFormat.PDF,
    status: TaskStatus = TaskStatus.COMPLETED,
    progress: Float = 1f,
    sourcePaths: List<String> = emptyList(),
    archivePassword: String = "",
    pdfProtectPassword: String = "",
    pdfAction: PdfTaskAction = PdfTaskAction.NONE,
    videoAction: VideoTaskAction = VideoTaskAction.NONE,
    barcodeAction: BarcodeTaskAction = BarcodeTaskAction.NONE,
    isOcrTask: Boolean = false,
    pipelineSpecJson: String = "",
    imageEditOptions: ImageEditOptions = ImageEditOptions()
) = ConversionTask(
    id = id,
    sourceName = sourceName,
    sourceFormat = sourceFormat,
    targetFormat = targetFormat,
    quality = QualityPreset.RECOMMENDED,
    fileSizeText = "12 KB",
    progress = progress,
    status = status,
    outputDisplayPath = "Download/OmniFormat/$sourceName",
    timestampText = "01-02 12:00",
    jobId = jobId,
    sourcePaths = sourcePaths,
    archivePassword = archivePassword,
    pdfProtectPassword = pdfProtectPassword,
    pdfAction = pdfAction,
    videoAction = videoAction,
    barcodeAction = barcodeAction,
    isOcrTask = isOcrTask,
    pipelineSpecJson = pipelineSpecJson,
    imageEditOptions = imageEditOptions
)

private fun customPipeline(id: String, name: String): ConversionPipeline = ConversionPipeline(
    id = id,
    name = name,
    builtInKey = null,
    inputDomain = PipelineInputDomain.IMAGE,
    steps = listOf(
        PipelineStep(kind = PipelineStepKind.IMAGE_TRANSFORM, targetFormat = FileFormat.PNG),
        PipelineStep(kind = PipelineStepKind.IMAGE_COMPRESS_KB, targetFormat = FileFormat.JPG, targetSizeKb = 150)
    )
)

private fun allocateWorkerParams(jobId: String): WorkerParameters {
    val ctor = WorkerParameters::class.java.declaredConstructors.first { it.parameterCount >= 6 }
    ctor.isAccessible = true
    val data = androidx.work.Data.Builder().putString(ConversionWorker.KEY_JOB_ID, jobId).build()
    val args = ctor.parameterTypes.map { type ->
        when (type) {
            UUID::class.java -> UUID.fromString(jobId)
            androidx.work.Data::class.java -> data
            java.util.Collection::class.java -> emptyList<String>()
            java.util.concurrent.Executor::class.java -> Executors.newSingleThreadExecutor()
            Int::class.javaPrimitiveType -> 0
            else -> null
        }
    }.toTypedArray()
    return ctor.newInstance(*args) as WorkerParameters
}

@Suppress("UNCHECKED_CAST")
private fun <T> allocateWithoutInit(clazz: Class<T>): T {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = field.get(null)
    val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
    return allocate.invoke(unsafe, clazz) as T
}
