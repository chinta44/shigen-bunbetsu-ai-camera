package com.example.data.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.example.data.repository.GarbageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles the "出した" action on the collection-eve reminder notification:
 * marks the notified history items as put out so they are excluded from
 * future reminder notifications, then dismisses the notification.
 */
class DisposalMarkReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MARK_DISPOSED) return
        val ids = intent.getLongArrayExtra(EXTRA_HISTORY_IDS)?.toList().orEmpty()
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, Int.MIN_VALUE)
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (ids.isNotEmpty()) {
                    GarbageRepository(context).markHistoryDisposed(ids)
                }
                if (notificationId != Int.MIN_VALUE) {
                    try {
                        NotificationManagerCompat.from(context).cancel(notificationId)
                    } catch (_: Exception) {
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_MARK_DISPOSED = "com.aistudio.gomi.bunbetsu.action.MARK_DISPOSED"
        const val EXTRA_HISTORY_IDS = "extra_history_ids"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
