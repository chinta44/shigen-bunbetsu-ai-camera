package com.example.data.reminder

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
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.data.model.CollectionSchedule
import com.example.data.model.ScheduleRecurrence
import com.example.data.repository.GarbageRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId

/**
 * Runs every evening (~19:00). For each category whose collection day is tomorrow,
 * if there are items judged after the previous collection day (i.e. not yet put out),
 * posts a reminder notification.
 */
class CollectionReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val repository = GarbageRepository(context)

        if (!repository.collectionReminderEnabledFlow.first()) {
            return Result.success()
        }
        // Android 13+: without the runtime permission we cannot post notifications
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }

        val municipality = repository.selectedMunicipalityFlow.first()
        val history = repository.scanHistoryFlow.first()
        if (history.isEmpty()) return Result.success()

        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val zone = ZoneId.systemDefault()
        val tomorrowStartMs = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli()

        createChannel(context)
        val manager = NotificationManagerCompat.from(context)

        municipality.schedules.groupBy { it.categoryId }.forEach { (categoryId, schedules) ->
            val validSchedules = schedules.filter {
                it.dayOfWeek != null && it.recurrence !is ScheduleRecurrence.OnDemandReservation
            }
            if (validSchedules.isEmpty()) return@forEach

            val nextDate = validSchedules
                .mapNotNull { it.getNextCollectionDate(today).rawDate }
                .minOrNull() ?: return@forEach
            if (nextDate != tomorrow) return@forEach

            // Items judged after the previous collection day are still waiting to be put out
            val prevDate = previousCollectionDate(validSchedules, tomorrow) ?: tomorrow.minusDays(7)
            val windowStartMs = prevDate.atStartOfDay(zone).toInstant().toEpochMilli()
            val pendingItems = history.filter {
                it.categoryId == categoryId && !it.disposed && it.timestamp >= windowStartMs && it.timestamp < tomorrowStartMs
            }
            if (pendingItems.isEmpty()) return@forEach

            val category = municipality.categories.firstOrNull { it.id == categoryId } ?: return@forEach
            val names = pendingItems.map { it.itemName }.distinct()
            val namesText = if (names.size <= 3) {
                names.joinToString("、")
            } else {
                names.take(3).joinToString("、") + " ほか${names.size - 3}件"
            }

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val pendingIntent = PendingIntent.getActivity(
                context, categoryId.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // "出した" action: marks these items as put out so they are excluded
            // from future reminder notifications.
            val disposedIntent = Intent(context, DisposalMarkReceiver::class.java).apply {
                action = DisposalMarkReceiver.ACTION_MARK_DISPOSED
                putExtra(DisposalMarkReceiver.EXTRA_HISTORY_IDS, pendingItems.map { it.id }.toLongArray())
                putExtra(DisposalMarkReceiver.EXTRA_NOTIFICATION_ID, categoryId.hashCode())
            }
            val disposedPendingIntent = PendingIntent.getBroadcast(
                context, categoryId.hashCode(), disposedIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("明日は${category.shortName}の収集日です（${municipality.name}）")
                .setContentText("今週判定した $namesText を出せます")
                .setStyle(NotificationCompat.BigTextStyle().bigText("今週判定した $namesText を出せます。朝の収集時間までに出してください。"))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_menu_save, "出した", disposedPendingIntent)
                .build()

            try {
                manager.notify(categoryId.hashCode(), notification)
            } catch (_: SecurityException) {
                // Permission revoked between check and post; ignore
            }
        }

        return Result.success()
    }

    private fun isCollectionDay(schedule: CollectionSchedule, date: LocalDate): Boolean {
        if (schedule.dayOfWeek != date.dayOfWeek) return false
        return when (val rec = schedule.recurrence) {
            is ScheduleRecurrence.Weekly -> true
            is ScheduleRecurrence.MonthlyWeeks -> {
                val weekOfMonth = ((date.dayOfMonth - 1) / 7) + 1
                rec.weeksOfMonth.contains(weekOfMonth)
            }
            is ScheduleRecurrence.OnDemandReservation -> false
        }
    }

    private fun previousCollectionDate(schedules: List<CollectionSchedule>, before: LocalDate): LocalDate? {
        for (i in 1..62) {
            val candidate = before.minusDays(i.toLong())
            if (schedules.any { isCollectionDay(it, candidate) }) return candidate
        }
        return null
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "収集日リマインダー",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "収集日の前日に、判定した品目の出し忘れ防止通知を送ります"
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "collection_reminder"
    }
}
