package com.donelist.app

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.*
import java.time.LocalDate
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.donelist.app.ui.navigation.DoneListApp

class MainActivity : ComponentActivity() {
    companion object { const val QUICK_ADD = "com.donelist.app.QUICK_ADD" }
    private var quickAdd by mutableIntStateOf(0)
    private var today by mutableStateOf(LocalDate.now())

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
        if (today != LocalDate.now()) {
            today = LocalDate.now()
            container.refreshWidget()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        accept(intent)
        setContent { DoneListApp(today, quickAdd) }
    }
}
