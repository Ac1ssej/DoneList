package com.donelist.app.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import com.donelist.app.DoneListApplication
import com.donelist.app.widget.DayCutoffReceiver
import com.donelist.app.data.local.prefs.ActiveFocus
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.FocusMode
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusServiceTest {
    private val app get() = RuntimeEnvironment.getApplication() as DoneListApplication

    @After fun close() = runBlocking { app.container.close() }

    @Test fun deniedNotificationsStillBuildSpecialUseForegroundAndSilentChannels() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val service = Robolectric.buildService(FocusTimerService::class.java).create()
        val running = shadowOf(service.get()).lastForegroundNotification
        assertEquals("focus_running_channel", running.channelId)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.get().foregroundServiceType)
        val manager = app.getSystemService(NotificationManager::class.java)
        assertNull(manager.getNotificationChannel(running.channelId).sound)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.remind(ActiveFocus.Phase.FOCUS, UserPreferences(focusSoundEnabled = false, focusVibrateEnabled = false))
        val complete = manager.getNotificationChannel("focus_complete_channel")
        assertEquals(NotificationManager.IMPORTANCE_HIGH, complete.importance)
        assertNull(complete.sound)
        assertFalse(complete.shouldVibrate())
        service.destroy()
    }

    @Test fun countdownArmsWakeupWithAndWithoutExactAccessAndCancelsOnPauseAndReset() = runBlocking {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        app.container.refreshWidget().join()
        fun scheduledFor(receiver: Class<*>) = alarms.scheduledAlarms.filter {
            shadowOf(requireNotNull(it.operation)).savedIntent.component?.className == receiver.name
        }
        fun assertOnlyDayCutoffRemains() {
            assertTrue(scheduledFor(FocusAlarmReceiver::class.java).isEmpty())
            assertEquals(AlarmManager.RTC, scheduledFor(DayCutoffReceiver::class.java).single().getType())
        }
        val focus = app.container.focus
        focus.start(FocusMode.COUNTDOWN, 5, "")
        val fallback = scheduledFor(FocusAlarmReceiver::class.java).single()
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, fallback.getType())
        assertTrue(fallback.isAllowWhileIdle)
        assertNotEquals(0L, fallback.windowLengthMs)
        focus.pause()
        assertOnlyDayCutoffRemains()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        focus.resume()
        assertEquals(0L, scheduledFor(FocusAlarmReceiver::class.java).single().windowLengthMs)
        focus.reset()
        assertOnlyDayCutoffRemains()
    }
}
