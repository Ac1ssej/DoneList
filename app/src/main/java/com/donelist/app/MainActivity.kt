package com.donelist.app

import android.os.Build
import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.donelist.app.ui.navigation.DoneListApp

class MainActivity : ComponentActivity() {
    companion object { const val QUICK_ADD = "com.donelist.app.QUICK_ADD" }
    private var quickAdd by mutableIntStateOf(0)
    internal var resumeTick by mutableIntStateOf(0)
        private set

    private fun accept(intent: Intent) {
        if (intent.getBooleanExtra(QUICK_ADD, false)) {
            intent.removeExtra(QUICK_ADD)
            quickAdd++
        }
    }

    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    override fun onResume() {
        super.onResume()
        val container = (application as DoneListApplication).container
        container.recoverTimer(visible = true)
        resumeTick++
    }

    internal fun requestHighRefreshRate(screen: android.view.Display) {
        val current = screen.mode
        val best = screen.supportedModes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }.maxByOrNull { it.refreshRate } ?: return
        if (best.refreshRate > current.refreshRate) {
            window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runCatching {
            @Suppress("DEPRECATION")
            val screen = if (Build.VERSION.SDK_INT >= 30) display ?: return@runCatching else windowManager.defaultDisplay
            requestHighRefreshRate(screen)
        }
        accept(intent)
        setContent { DoneListApp(resumeTick, quickAdd) }
    }
}
