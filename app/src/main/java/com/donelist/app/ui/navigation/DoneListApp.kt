package com.donelist.app.ui.navigation

import android.content.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.AltRoute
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
import com.donelist.app.domain.model.ColorPalette
import com.donelist.app.ui.theme.PalettePicker
import com.donelist.app.ui.growth.GrowthMapScreen
import com.donelist.app.ui.growth.GrowthScreen
import com.donelist.app.ui.review.ReviewScreen
import com.donelist.app.ui.settings.SettingsScreen
import com.donelist.app.ui.focus.FocusScreen
import com.donelist.app.ui.blueprint.*
import com.donelist.app.data.local.entity.PlanItem
import com.donelist.app.ui.theme.DoneListTheme
import com.donelist.app.ui.today.*
import java.time.Clock
import kotlinx.coroutines.delay
import com.donelist.app.domain.engine.LogicalDay
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("今日", Icons.Outlined.CheckCircle), BLUEPRINT("蓝图", Icons.AutoMirrored.Outlined.AltRoute),
    FOCUS("专注", Icons.Outlined.Timer), REVIEW("回顾", Icons.Outlined.CalendarMonth), GROWTH("成长", Icons.Outlined.Spa)
}

@Composable
fun DoneListApp(resumeTick: Int, quickAdd: Int, vm: TodayViewModel = viewModel(),
                clock: () -> Clock = Clock::systemDefaultZone) {
    val prefs by vm.preferences.collectAsState()
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val tab = Tab.entries.find { it.name == entry?.destination?.route } ?: Tab.TODAY
    val context = LocalContext.current
    val cutoff = prefs?.dayCutoffHour ?: return
    var timeChange by remember { mutableIntStateOf(0) }
    var now by remember(cutoff, resumeTick, timeChange) { mutableStateOf(clock()) }
    val today = LogicalDay.today(cutoff, now)
    val lateNight = LogicalDay.isLateNight(now.instant(), cutoff, now.zone)
    LaunchedEffect(cutoff, resumeTick, timeChange) {
        while (true) {
            val current = clock()
            now = Clock.fixed(current.instant(), current.zone)
            vm.refreshWidget()
            delay(LogicalDay.nextTransitionDelayMs(cutoff, now))
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                timeChange++
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        onDispose { context.unregisterReceiver(receiver) }
    }
    var prefill by remember { mutableStateOf<PlanItem?>(null) }
    val importing = entry?.destination?.route == "blueprint_import"
    val map = entry?.destination?.route == "growth_map"
    var picking by remember { mutableStateOf(false) }
    val settings = entry?.destination?.route == "settings"
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(quickAdd) {
        if (quickAdd > 0) {
            nav.popBackStack(Tab.TODAY.name, false)
            picking = false
            adding = true
        }
    }
    val notices = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.notices.collect { notices.showSnackbar(it) } }

    DoneListTheme(prefs?.themeMode ?: ThemeMode.SYSTEM, prefs?.colorPalette ?: ColorPalette.EMERALD) {
        val view = LocalView.current
        val light = palette.background.luminance() > 0.5f
        SideEffect {
            (context as? android.app.Activity)?.let {
                val bars = WindowCompat.getInsetsController(it.window, view)
                bars.isAppearanceLightStatusBars = light
                bars.isAppearanceLightNavigationBars = light
            }
        }
        if (picking) prefs?.let { Sheet("调色盘", { picking = false }) { PalettePicker(it, vm) } }

        Scaffold(
            snackbarHost = { SnackbarHost(notices) },
            topBar = {
                if (!map) Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (settings || importing) IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回")
                    }
                    Text(if (settings) "设置与数据" else if (importing) "导入周计划" else tab.label, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f)) {
                        if (!importing && !settings && tab == Tab.TODAY) {
                            Text(today.format(DateTimeFormatter.ofPattern("M 月 d 日  EEEE", Locale.CHINA)),
                                Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        if (lateNight) Text("熬夜中 · 0$cutoff:00 切日", Modifier.padding(start = 12.dp),
                            style = type.labelSmall, color = palette.primary)
                    }
                    if (!settings && !importing) IconButton(onClick = { picking = true }, enabled = prefs != null) {
                        Icon(Icons.Outlined.Palette, "调色盘")
                    }
                    if (!settings && !importing) IconButton(onClick = { nav.navigate("settings") }, enabled = prefs != null) {
                        Icon(Icons.Outlined.Settings, "设置")
                    }
                }
            },
            bottomBar = {
                if (!importing && !settings && !map) NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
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
                if (!importing && !settings && !map && tab == Tab.TODAY) FloatingActionButton(
                    onClick = { adding = true }, containerColor = MaterialTheme.colorScheme.primary
                ) { Icon(Icons.Outlined.Add, "随手记") }
            }
        ) { padding ->
            NavHost(nav, Tab.TODAY.name, Modifier.padding(padding),
                enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 12 } },
                popEnterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { -it / 12 } },
                exitTransition = { fadeOut(tween(140)) }) {
                composable(Tab.TODAY.name) {
                    key(today) { TodayScreen(today.toString(), vm, adding) { adding = false } }
                }
                composable(Tab.REVIEW.name) { ReviewScreen(today, vm) }
                composable(Tab.GROWTH.name) { GrowthScreen(today, vm) { nav.navigate("growth_map") } }
                composable("growth_map") { GrowthMapScreen(today, vm) { nav.popBackStack() } }
                composable(Tab.BLUEPRINT.name) {
                    BlueprintScreen(today, vm, notices, lateNight, { nav.navigate("blueprint_import") }) { selected ->
                        prefill = selected
                        nav.navigate(Tab.FOCUS.name) { popUpTo(Tab.TODAY.name) }
                    }
                }
                composable("blueprint_import") { BlueprintImportScreen(vm) { nav.popBackStack() } }
                composable(Tab.FOCUS.name) {
                    prefs?.let { FocusScreen(today, it, vm, prefill) { prefill = null } }
                }
                composable("settings") { prefs?.let { SettingsScreen(it, vm) } }
            }
        }
    }
}
