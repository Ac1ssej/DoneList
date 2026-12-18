package com.donelist.app.service

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.RingtoneManager
import android.os.*
import com.donelist.app.DoneListApplication
import com.donelist.app.MainActivity
import com.donelist.app.data.local.prefs.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

private const val RUNNING = "focus_running_channel"
private const val COMPLETE = "focus_complete_channel"
private const val TIMER_ID = 101
private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

private fun Context.notification(running: Boolean, title: String): Notification.Builder {
    val channel = if (running) NotificationChannel(RUNNING, "专注计时", NotificationManager.IMPORTANCE_LOW)
        else NotificationChannel(COMPLETE, "计时结束", NotificationManager.IMPORTANCE_HIGH)
    channel.setSound(null, null)
    channel.enableVibration(false)
    getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    return Notification.Builder(this, channel.id).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setContentTitle(title).setOngoing(running).setAutoCancel(!running).setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), FLAGS))
}

internal fun Context.updateTimer(timer: ActiveFocus?, visible: Boolean) {
    val manager = getSystemService(AlarmManager::class.java)
    val alarm = PendingIntent.getBroadcast(this, 0, Intent(this, FocusAlarmReceiver::class.java), FLAGS)
    val service = Intent(this, FocusTimerService::class.java)
    if (timer == null || !timer.isRunning) {
        manager.cancel(alarm)
        stopService(service)
        return
    }
    if (timer.plannedSeconds > 0) {
        val trigger = timer.anchorElapsedMs + (timer.plannedSeconds - timer.accumulatedSeconds) * 1000L - timer.partialMs
        val exact = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()
        try {
            if (exact) manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, alarm)
            else manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, alarm)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, alarm)
        }
    }
    // Alarm delivery can start our process in the background. Only a visible UI starts the FGS.
    if (visible) try {
        startForegroundService(service)
    } catch (_: IllegalStateException) {
        // The activity left the foreground during the DataStore write. The alarm remains armed.
    }
}

@Suppress("DEPRECATION")
internal fun Context.remind(phase: ActiveFocus.Phase, prefs: UserPreferences) {
    val title = if (phase == ActiveFocus.Phase.BREAK) "休息结束" else "本次专注已记录"
    runCatching {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled()) manager.notify(102, notification(false, title).build())
    }
    if (prefs.focusSoundEnabled) runCatching {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        RingtoneManager.getRingtone(this, uri)?.play()
    }
    if (prefs.focusVibrateEnabled) runCatching {
        getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(450, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

class FocusTimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        foreground(notification(true, "正在计时").build())
        val focus = (application as DoneListApplication).container.focus
        scope.launch {
            focus.active.collectLatest { timer ->
                if (timer == null || !timer.isRunning) {
                    stopSelf()
                    return@collectLatest
                }
                val now = FocusTime.now(this@FocusTimerService)
                val elapsed = timer.elapsedMs(now)
                val countdown = timer.plannedSeconds > 0
                val remaining = timer.plannedSeconds * 1000L - elapsed
                val title = if (timer.phase == ActiveFocus.Phase.BREAK) "休息中" else timer.tag.ifBlank { "专注中" }
                foreground(notification(true, title).setUsesChronometer(true).setChronometerCountDown(countdown)
                    .setWhen(now.wall + if (countdown) remaining else -elapsed).build())
                if (countdown) {
                    delay(remaining.coerceAtLeast(0))
                    focus.recover()
                }
            }
        }
    }

    private fun foreground(note: Notification) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(TIMER_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(TIMER_ID, note)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onBind(intent: Intent?) = null
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

class FocusAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        (context.applicationContext as DoneListApplication).container.recoverTimer()
            .invokeOnCompletion { pending.finish() }
    }
}
