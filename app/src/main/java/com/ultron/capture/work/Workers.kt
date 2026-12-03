package com.ultron.capture.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ultron.capture.MainActivity
import com.ultron.capture.R
import com.ultron.capture.UltronApp
import com.ultron.capture.data.VaultRepository
import com.ultron.capture.data.WorkScheduler
import java.util.concurrent.TimeUnit

class AndroidWorkScheduler(private val context: Context) : WorkScheduler {
    override fun enqueueProcessing(entryId: Long) {
        val request = OneTimeWorkRequestBuilder<ProcessEntryWorker>()
            .setInputData(workDataOf(ProcessEntryWorker.KEY_ENTRY to entryId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(ProcessEntryWorker.TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("process-$entryId", ExistingWorkPolicy.REPLACE, request)
    }

    override fun scheduleDigest(enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) { wm.cancelUniqueWork(DailyDigestWorker.NAME); return }
        val request = PeriodicWorkRequestBuilder<DailyDigestWorker>(1, TimeUnit.DAYS).build()
        wm.enqueueUniquePeriodicWork(DailyDigestWorker.NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Organises one capture with the configured AI provider, retrying transient failures. */
class ProcessEntryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_ENTRY = "entryId"
        const val TAG = "ai-processing"
        const val MAX_ATTEMPTS = 4
    }

    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ENTRY, -1)
        if (id < 0) return Result.failure()
        val repo = (applicationContext as UltronApp).container.repository
        return when (val outcome = repo.processWithAi(id, runAttemptCount, MAX_ATTEMPTS)) {
            VaultRepository.AiOutcome.Success, is VaultRepository.AiOutcome.Skipped -> Result.success()
            is VaultRepository.AiOutcome.Failed -> if (outcome.willRetry) Result.retry() else Result.success()
        }
    }
}

/** Once a day: due/overdue tasks and one resurfaced note. Only posts when there is something real to show. */
class DailyDigestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val NAME = "daily-digest"
        const val CHANNEL = "daily_digest"
    }

    override suspend fun doWork(): Result {
        val container = (applicationContext as UltronApp).container
        if (!container.settings.state.value.dailyDigest) return Result.success()
        val repo = container.repository
        val snap = repo.snapshot.value.takeIf { it.loaded } ?: return Result.retry()
        val due = repo.dueTasks(snap)
        val review = repo.dailyReview(snap, 1).firstOrNull()
        if (due.isEmpty() && review == null) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()

        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, applicationContext.getString(R.string.channel_digest), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = applicationContext.getString(R.string.channel_digest_desc)
        })
        val title = if (due.isNotEmpty()) "${due.size} task${if (due.size == 1) "" else "s"} due soon" else "Daily knowledge review"
        val body = buildString {
            due.take(3).forEach { (t, _) -> appendLine("☐ ${t.text}${t.dueDate?.let { " — $it" } ?: ""}") }
            review?.let { append("Rediscover: ${it.entry.title}") }
        }.trim()
        val intent = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(1001, n) }
        return Result.success()
    }
}
