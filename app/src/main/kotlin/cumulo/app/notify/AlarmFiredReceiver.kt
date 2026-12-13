package cumulo.app.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import cumulo.app.AppGraph
import cumulo.app.boot.ReconcileScheduler
import cumulo.core.scheduling.AnchorIds
import cumulo.data.alarm.AlarmIntent

/** Platform arrival only; the persisted delivery queue owns publication and throttling. */
class AlarmFiredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmIntent.ACTION_ALARM) return
        val key = intent.getStringExtra(AlarmIntent.EXTRA_OCCURRENCE_ID) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (key == AnchorIds.DAY_ROLL) {
                    AppGraph.container(context).queries.occurrences.markLeaseFired(key)
                } else {
                    ReminderDeliveryService.onAlarm(context.applicationContext, key)
                }
            } catch (error: Exception) {
                Log.e("CumuloReminder", "Reminder arrival failed; persisted queue will be reconciled", error)
            } finally {
                ReconcileScheduler.enqueue(context.applicationContext, cold = false)
                pending.finish()
            }
        }
    }
}
