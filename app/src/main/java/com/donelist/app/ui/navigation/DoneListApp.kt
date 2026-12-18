package com.donelist.app.ui.navigation

import android.content.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.*
import com.donelist.app.domain.model.ThemeMode
import com.donelist.app.ui.growth.GrowthScreen
import com.donelist.app.ui.review.ReviewScreen
import com.donelist.app.ui.settings.AiSettings
import com.donelist.app.ui.theme.DoneListTheme
import com.donelist.app.ui.today.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("今日", Icons.Outlined.CheckCircle), REVIEW("回顾", Icons.Outlined.CalendarMonth),
    FOCUS("专注", Icons.Outlined.Timer), GROWTH("成长", Icons.Outlined.Spa)
}

@Composable
fun DoneListApp(vm: TodayViewModel = viewModel()) {
    val prefs by vm.preferences.collectAsState()
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val tab = Tab.entries.find { it.name == entry?.destination?.route } ?: Tab.TODAY
    val context = LocalContext.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { today = LocalDate.now() }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        onDispose { context.unregisterReceiver(receiver) }
    }
    var settings by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val notices = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.notices.collect { notices.showSnackbar(it) } }

    DoneListTheme(prefs?.themeMode ?: ThemeMode.SYSTEM) {
        Scaffold(
            snackbarHost = { SnackbarHost(notices) },
            topBar = {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(tab.label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (tab == Tab.TODAY) {
                        Text(today.format(DateTimeFormatter.ofPattern("M 月 d 日  EEEE", Locale.CHINA)),
                            Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { settings = true }, enabled = prefs != null) {
                        Icon(Icons.Outlined.Settings, "设置")
                    }
                }
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = item == tab, icon = { Icon(item.icon, null) }, label = { Text(item.label) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.primary
                            ),
                            onClick = {
                                nav.navigate(item.name) {
                                    popUpTo(Tab.TODAY.name)
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                }
            },
            floatingActionButton = {
                if (tab == Tab.TODAY) FloatingActionButton(
                    onClick = { adding = true }, containerColor = MaterialTheme.colorScheme.primary
                ) { Icon(Icons.Outlined.Add, "随手记") }
            }
        ) { padding ->
            NavHost(nav, Tab.TODAY.name, Modifier.padding(padding)) {
                composable(Tab.TODAY.name) {
                    key(today) { TodayScreen(today.toString(), vm, adding) { adding = false } }
                }
                composable(Tab.REVIEW.name) { ReviewScreen(today, vm) }
                composable(Tab.GROWTH.name) { GrowthScreen(today, vm) }
                composable(Tab.FOCUS.name) {
                    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                        Icon(Tab.FOCUS.icon, null, Modifier.size(36.dp), MaterialTheme.colorScheme.primary)
                        Text(Tab.FOCUS.label, Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge)
                        Text("即将开放", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (settings) prefs?.let { AiSettings(it, vm) { settings = false } }
    }
}
