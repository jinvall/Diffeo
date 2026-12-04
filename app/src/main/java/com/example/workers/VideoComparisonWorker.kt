package com.example.workers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.R
import com.example.data.AnalysisRepository
import com.example.domain.model.AnalysisStatus
import com.example.storage.ArtifactStorage
import com.example.utils.FormatUtils

/**
 * WorkManager CoroutineWorker executing long-running pixel comparisons with foreground notification
 * (foregroundServiceType="dataSync") and full support for cancellation and Android execution limits.
 */
class VideoComparisonWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val analysisId = inputData.getLong(KEY_ANALYSIS_ID, -1L)
        if (analysisId <= 0L) {
            return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Invalid analysis ID."))
        }

        val repository = AnalysisRepository.create(applicationContext)
        val artifactStorage = ArtifactStorage(applicationContext)
        val runDetail = repository.getRunDetail(analysisId)
            ?: return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Analysis record not found."))

        // Promote to foreground service when permitted so OS doesn't prematurely kill long-running decode
        runCatching {
            setForeground(createForegroundInfo(0, "Starting frame comparison..."))
        }

        val runner = VideoComparisonRunner(applicationContext, repository, artifactStorage)
        var lastNotifyMs = 0L

        val finalStatus = runner.execute(
            analysisId = analysisId,
            referenceVideo = runDetail.referenceVideo,
            comparisonVideo = runDetail.comparisonVideo,
            referenceTimestampMs = runDetail.referenceTimestampMs,
            settings = runDetail.settings,
            onProgress = { progress ->
                val pct = (progress.progressFraction * 100f).toInt().coerceIn(0, 100)
                setProgressAsync(
                    workDataOf(
                        KEY_ANALYSIS_ID to analysisId,
                        KEY_PROGRESS_PCT to pct,
                        KEY_FRAMES_ANALYZED to progress.framesAnalyzed
                    )
                )
                val now = System.currentTimeMillis()
                if (now - lastNotifyMs > 800L) {
                    lastNotifyMs = now
                    val etaPart = progress.etaMs?.let { " • ETA ${FormatUtils.formatShortDurationMs(it)}" } ?: ""
                    val text = "Frame ${progress.framesAnalyzed} • ${FormatUtils.formatPercentage(progress.cumulativeChangedPercentage)} changed$etaPart"
                    runCatching { setForeground(createForegroundInfo(pct, text)) }
                }
            }
        )

        return when (finalStatus) {
            AnalysisStatus.COMPLETED -> Result.success(workDataOf(KEY_ANALYSIS_ID to analysisId))
            AnalysisStatus.CANCELLED -> Result.failure(workDataOf(KEY_ANALYSIS_ID to analysisId))
            else -> Result.failure(
                workDataOf(
                    KEY_ANALYSIS_ID to analysisId,
                    KEY_ERROR_MESSAGE to (repository.getRunDetail(analysisId)?.errorMessage ?: "Processing failed")
                )
            )
        }
    }

    private fun createForegroundInfo(progressPct: Int, contentText: String): ForegroundInfo {
        val channelId = applicationContext.getString(R.string.notification_channel_id)
        val title = applicationContext.getString(R.string.notification_title)
        val cancelLabel = applicationContext.getString(R.string.notification_cancel)
        ensureChannel(channelId)

        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification: Notification = NotificationCompat.Builder(applicationContext, channelId)
            .setContentTitle(title)
            .setTicker(title)
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPct, progressPct == 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, cancelLabel, cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel(channelId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(channelId) == null) {
                val channel = NotificationChannel(
                    channelId,
                    applicationContext.getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
                nm.createNotificationChannel(channel)
            }
        }
    }

    companion object {
        const val KEY_ANALYSIS_ID = "analysis_id"
        const val KEY_PROGRESS_PCT = "progress_pct"
        const val KEY_FRAMES_ANALYZED = "frames_analyzed"
        const val KEY_ERROR_MESSAGE = "error_message"
        private const val NOTIFICATION_ID = 48201

        fun uniqueWorkName(analysisId: Long) = "video_pixel_diff_$analysisId"

        fun enqueue(context: Context, analysisId: Long): java.util.UUID {
            val input: Data = workDataOf(KEY_ANALYSIS_ID to analysisId)
            val request = OneTimeWorkRequestBuilder<VideoComparisonWorker>()
                .setInputData(input)
                .addTag(uniqueWorkName(analysisId))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueWorkName(analysisId),
                ExistingWorkPolicy.REPLACE,
                request
            )
            return request.id
        }

        fun cancel(context: Context, analysisId: Long) {
            AnalysisControlBus.requestCancel(analysisId)
            WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(analysisId))
        }
    }
}
