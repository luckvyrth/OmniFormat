package com.omniformat.app.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.omniformat.app.MainActivity
import com.omniformat.app.R
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.theme.stringsForLanguage

/**
 * Lightweight native Android Home Screen AppWidget (zero extra runtime dependencies):
 * offers one-tap entry to Quick Import, Offline OCR, and PDF Watermark alongside the latest
 * completed conversion summary.
 */
class OmniQuickWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val statusText = readLatestStatus(context)
        appWidgetIds.forEach { appWidgetId ->
            updateSingleWidget(context, appWidgetManager, appWidgetId, statusText)
        }
    }

    companion object {
        private const val PREFS_NAME = "omniformat_widget_state"
        private const val KEY_LATEST_STATUS = "latest_status"
        private const val RC_OPEN_HOME = 9200
        private const val RC_IMPORT = 9201
        private const val RC_OCR = 9202
        private const val RC_WATERMARK = 9203

        fun recordLatestTaskSummary(context: Context, summary: String) {
            runCatching {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LATEST_STATUS, summary.take(48))
                    .apply()
                requestRefresh(context)
            }
        }

        fun clearLatestTaskSummary(context: Context) {
            runCatching {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_LATEST_STATUS)
                    .apply()
                requestRefresh(context)
            }
        }

        fun requestRefresh(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appCtx) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, OmniQuickWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val statusText = readLatestStatus(appCtx)
                ids.forEach { id -> updateSingleWidget(appCtx, mgr, id, statusText) }
            }
        }

        fun resolveDisplayStatus(
            rawStatus: String,
            hideFilename: Boolean,
            language: AppLanguage
        ): String {
            val trimmed = rawStatus.trim()
            if (trimmed.isEmpty()) {
                return stringsForLanguage(language).uiCraft.heroTrustBadge
            }
            if (!hideFilename) return trimmed
            return stringsForLanguage(language).v140.widgetHiddenSummary
        }

        private fun readLatestStatus(context: Context): String {
            val appCtx = context.applicationContext
            val saved = runCatching {
                appCtx
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_LATEST_STATUS, null)
            }.getOrNull().orEmpty()
            val prefsRepo = runCatching { UserPreferencesRepository(appCtx) }.getOrNull()
            val languageOpt = runCatching { prefsRepo?.getAppLanguage() }.getOrNull()
            val hideFilename = if (prefsRepo != null) {
                runCatching { prefsRepo.isWidgetHideFilename() }.getOrElse { true }
            } else {
                saved.isNotBlank()
            }
            if (saved.isBlank() && languageOpt == null) {
                return appCtx.getString(R.string.widget_idle_status)
            }
            return resolveDisplayStatus(
                rawStatus = saved,
                hideFilename = hideFilename,
                language = languageOpt ?: AppLanguage.ZH_CN
            )
        }

        private fun updateSingleWidget(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            statusText: String
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_omni_quick)
            val strings = runCatching {
                stringsForLanguage(UserPreferencesRepository(context.applicationContext).getAppLanguage())
            }.getOrNull()
            val secondWorkspace = if (AppDistribution.hasOfflineOcr) {
                ToolWorkspaceId.WORKFLOW_OCR
            } else {
                ToolWorkspaceId.WORKFLOW_PDF_MERGE
            }
            views.setTextViewText(R.id.widget_status, statusText)
            if (strings != null) {
                val secondTitle = if (AppDistribution.hasOfflineOcr) {
                    strings.ocr.toolWsOcrTitle
                } else {
                    strings.toolsWfPdfMergeTitle
                }
                views.setTextViewText(R.id.widget_btn_import, strings.importButton)
                views.setTextViewText(R.id.widget_btn_ocr, secondTitle)
                views.setTextViewText(R.id.widget_btn_watermark, strings.track1.toolWsPdfWatermarkTitle)
            }

            val homeIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            views.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(
                    context,
                    RC_OPEN_HOME,
                    homeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_import,
                PendingIntent.getActivity(
                    context,
                    RC_IMPORT,
                    OmniShortcutManager.buildQuickImportIntent(context),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_ocr,
                PendingIntent.getActivity(
                    context,
                    RC_OCR,
                    OmniShortcutManager.buildWorkspaceIntent(context, secondWorkspace),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_watermark,
                PendingIntent.getActivity(
                    context,
                    RC_WATERMARK,
                    OmniShortcutManager.buildWorkspaceIntent(context, ToolWorkspaceId.WORKFLOW_PDF_WATERMARK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
