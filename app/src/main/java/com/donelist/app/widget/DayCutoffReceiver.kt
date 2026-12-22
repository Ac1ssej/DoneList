package com.donelist.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.donelist.app.DoneListApplication
import com.donelist.app.domain.engine.LogicalDay
import java.time.Clock

class DayCutoffReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        (context.applicationContext as DoneListApplication).container.refreshWidget()
            .invokeOnCompletion { pending?.finish() }
    }

    companion object {
        internal fun schedule(context: Context, cutoff: Int, clock: Clock = Clock.systemDefaultZone()) {
            val trigger = LogicalDay.today(cutoff, clock).plusDays(1).atStartOfDay(clock.zone)
                .plusHours(cutoff.toLong()).toInstant().toEpochMilli()
            val intent = PendingIntent.getBroadcast(context, 0, Intent(context, DayCutoffReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, trigger, intent)
        }
    }
}
