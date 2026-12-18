package com.donelist.app

import android.content.pm.ApplicationInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityTest {
    @Test fun launchesWithDoneListApplicationAndSystemBackupDisabled() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertTrue(activity.application is DoneListApplication)
            assertEquals(0, activity.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
            assertTrue(activity.hasWindowFocus() || activity.window.decorView.isAttachedToWindow)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
