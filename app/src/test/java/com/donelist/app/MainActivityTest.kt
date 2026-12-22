package com.donelist.app

import android.content.pm.ApplicationInfo
import android.app.AlarmManager
import android.content.Intent
import com.donelist.app.domain.engine.LogicalDay
import com.donelist.app.widget.DayCutoffReceiver
import java.time.*
import org.robolectric.Shadows.shadowOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityTest {
    @After fun close() = runBlocking {
        (RuntimeEnvironment.getApplication() as DoneListApplication).container.close()
    }

    @Test fun widgetRefreshWithoutAnActivityReplacesAndRearmsTheNextCutoff() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as DoneListApplication
        val alarms = app.getSystemService(AlarmManager::class.java)
        val container = app.container
        container.preferences.update { it.copy(dayCutoffHour = 3) }
        container.refreshWidget().join()
        val zone = ZoneId.systemDefault()
        val date = LocalDate.of(2026, 12, 22)
        val cutoff = date.atTime(3, 0).atZone(zone)
        fun next() = shadowOf(alarms).scheduledAlarms.single {
            shadowOf(requireNotNull(it.operation)).savedIntent.component?.className == DayCutoffReceiver::class.java.name
        }
        for (offset in listOf(-1L, 1L)) {
            DayCutoffReceiver.schedule(app, 3, Clock.fixed(cutoff.plusSeconds(offset).toInstant(), zone))
            assertEquals(AlarmManager.RTC, next().getType())
            assertEquals(cutoff.plusDays(if (offset < 0) 0 else 1).toInstant().toEpochMilli(), next().triggerAtMs)
        }
        alarms.cancel(requireNotNull(next().operation))
        container.widgetDay.value = "stale"
        DayCutoffReceiver().onReceive(app, Intent(app, DayCutoffReceiver::class.java))
        withTimeout(5000) {
            while (container.widgetDay.value == "stale" || shadowOf(alarms).scheduledAlarms.isEmpty()) delay(10)
        }
        val today = LogicalDay.today(3)
        assertEquals(today.toString(), container.widgetDay.value)
        assertEquals(today.plusDays(1).atTime(3, 0).atZone(zone).toInstant().toEpochMilli(), next().triggerAtMs)
    }

    @Test fun declaresLauncherWithDoneListApplicationAndSystemBackupDisabled() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(app is DoneListApplication)
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)
        assertEquals(MainActivity::class.java.name, launch?.component?.className)
    }
}
