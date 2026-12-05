package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.model.ScheduleRecurrence
import com.example.data.repository.GarbageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Home-screen widget: shows the selected municipality's next collection
 * (category, date and days remaining). Refreshed daily by WidgetUpdateWorker
 * and whenever the app is opened.
 */
class NextCollectionWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> bindWidget(context, appWidgetManager, id) }
        refreshAsync(context)
    }

    companion object {
        fun bindWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_next_collection)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val pendingIntent = PendingIntent.getActivity(
                context, widgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            manager.updateAppWidget(widgetId, views)
        }

        /** Recomputes the next collection and pushes it to all placed widgets. */
        fun refreshAsync(context: Context) {
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val manager = AppWidgetManager.getInstance(appContext)
                    val ids = manager.getAppWidgetIds(ComponentName(appContext, NextCollectionWidgetProvider::class.java))
                    if (ids.isEmpty()) return@launch
                    val repository = GarbageRepository(appContext)
                    val municipality = repository.selectedMunicipalityFlow.first()
                    val today = LocalDate.now()
                    val next = municipality.schedules
                        .filter { it.dayOfWeek != null && it.recurrence !is ScheduleRecurrence.OnDemandReservation }
                        .mapNotNull { s -> s.getNextCollectionDate(today).rawDate?.let { date -> s to date } }
                        .minByOrNull { it.second }
                    ids.forEach { id ->
                        val views = RemoteViews(appContext.packageName, R.layout.widget_next_collection)
                        views.setTextViewText(R.id.widget_city, "${municipality.name}の次の収集")
                        if (next != null) {
                            val (schedule, _) = next
                            val info = schedule.getNextCollectionDate(today)
                            val category = municipality.categories.firstOrNull { it.id == schedule.categoryId }
                            views.setTextViewText(R.id.widget_category, category?.shortName ?: schedule.categoryId)
                            views.setTextViewText(R.id.widget_date, "${info.dateText}${info.dayOfWeekText}（${info.daysRemainingText}）")
                        } else {
                            views.setTextViewText(R.id.widget_category, "収集予定なし")
                            views.setTextViewText(R.id.widget_date, "スケジュールをご確認ください")
                        }
                        val intent = Intent(appContext, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                        val pendingIntent = PendingIntent.getActivity(
                            appContext, id, intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
                        manager.updateAppWidget(id, views)
                    }
                } catch (_: Exception) {
                    // Widget refresh is best-effort; the next scheduled run retries.
                }
            }
        }
    }
}

/** Daily worker that refreshes the home-screen widget (runs in the morning). */
class WidgetUpdateWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        NextCollectionWidgetProvider.refreshAsync(applicationContext)
        return Result.success()
    }
}

object WidgetUpdateScheduler {
    private const val WORK_NAME = "widget_update_daily"

    fun schedule(context: Context) {
        val now = LocalTime.now()
        val target = LocalTime.of(6, 0)
        var delayMinutes = java.time.Duration.between(now, target).toMinutes()
        if (delayMinutes < 0) delayMinutes += 24 * 60
        val request = PeriodicWorkRequestBuilder<WidgetUpdateWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request
        )
    }
}
