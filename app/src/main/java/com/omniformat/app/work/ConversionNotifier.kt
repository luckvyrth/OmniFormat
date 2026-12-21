package com.omniformat.app.work

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo
import com.omniformat.app.MainActivity
import com.omniformat.app.R
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.stringsForLanguage
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class ConversionNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    private val manager = NotificationManagerCompat.from(context)

    private fun strings(): OmniStrings =
        stringsForLanguage(userPreferencesRepository.getAppLanguage())

    fun ensureChannels() {
        val s = strings()
        val progress = NotificationChannelCompat.Builder(CHANNEL_PROGRESS, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(s.notifChannelProgressName)
            .setDescription(s.notifChannelProgressDesc)
            .setShowBadge(false)
            .build()
        val result = NotificationChannelCompat.Builder(CHANNEL_RESULT, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(s.notifChannelResultName)
            .setDescription(s.notifChannelResultDesc)
            .build()
        manager.createNotificationChannelsCompat(listOf(progress, result))
    }

    fun progressNotification(
        index: Int,
        total: Int,
        fileName: String,
        progress: Float,
        waiting: Boolean,
        ongoing: Boolean = true
    ): Notification {
        val s = strings()
        val pct = (progress * 100f).roundToInt().coerceIn(0, 100)
        val title = if (total > 1) s.notifConvertingBatch(index + 1, total) else s.notifConvertingSingle
        val text = if (waiting) s.notifQueuedLine(fileName) else "$fileName · $pct%"
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_omniformat)
            .setColor(BRAND_NOTIFICATION_COLOR)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, pct, waiting)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent())
            .build()
    }

    fun foregroundInfo(notificationId: Int, notification: Notification): ForegroundInfo = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else -> ForegroundInfo(notificationId, notification)
    }

    /** Refreshes the foreground notification in place (same id). */
    fun update(notificationId: Int, notification: Notification) = safeNotify(notificationId, notification)

    /** Cancels a progress notification once work finishes, fails, or is cancelled. */
    fun cancel(notificationId: Int) {
        runCatching { manager.cancel(notificationId) }
    }

    fun postSummary(notificationId: Int, succeeded: Int, failed: Int, lastName: String) {
        val s = strings()
        val title = when {
            failed == 0 -> s.notifDoneTitle
            succeeded == 0 -> s.notifFailedTitle
            else -> s.notifPartialFailTitle
        }
        val subfolder = userPreferencesRepository.getOutputSubfolder()
        val text = when {
            succeeded + failed == 1 && failed == 0 -> s.notifSingleSuccess(lastName, subfolder)
            succeeded + failed == 1 -> s.notifSingleFail(lastName)
            else -> s.notifBatchSummary(succeeded, failed, subfolder)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_omniformat)
            .setColor(BRAND_NOTIFICATION_COLOR)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        safeNotify(notificationId, notification)
    }

    @SuppressLint("MissingPermission")
    private fun safeNotify(id: Int, notification: Notification) {
        // Without POST_NOTIFICATIONS (Android 13+) this is silently dropped; work continues anyway.
        runCatching { manager.notify(id, notification) }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        const val CHANNEL_PROGRESS = "omniformat_progress"
        const val CHANNEL_RESULT = "omniformat_result"
        private const val BRAND_NOTIFICATION_COLOR = 0xFF4D5346.toInt()
    }
}
