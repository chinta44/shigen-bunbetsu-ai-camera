package com.example.data.reminder

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Schedules the daily collection-eve reminder check at around 19:00 local time.
 */
object CollectionReminderScheduler {

    const val WORK_NAME = "collection_reminder_daily"
    private const val CHECK_HOUR = 19

    fun schedule(context: Context) {
        val now = LocalDateTime.now()
        var firstRun = now.toLocalDate().atTime(CHECK_HOUR, 0)
        if (!now.isBefore(firstRun)) {
            firstRun = firstRun.plusDays(1)
        }
        val initialDelayMs = Duration.between(now, firstRun).toMillis()

        val request = PeriodicWorkRequestBuilder<CollectionReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }
}
