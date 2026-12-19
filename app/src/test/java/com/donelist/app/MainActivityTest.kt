package com.donelist.app

import android.content.pm.ApplicationInfo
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

    @Test fun declaresLauncherWithDoneListApplicationAndSystemBackupDisabled() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(app is DoneListApplication)
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)
        assertEquals(MainActivity::class.java.name, launch?.component?.className)
    }
}
