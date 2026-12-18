package com.donelist.app

import android.app.Application
import com.donelist.app.di.AppContainer

class DoneListApplication : Application() {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.recoverTimer()
        container.refreshWidget()
    }
}
