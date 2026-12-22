package com.donelist.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import android.content.res.Configuration
import com.donelist.app.ui.theme.colors
import com.donelist.app.ui.theme.dark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import com.donelist.app.DoneListApplication
import com.donelist.app.MainActivity
import com.donelist.app.domain.engine.LogicalDay

class DoneListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = DoneListWidget()
}

class DoneListWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as DoneListApplication).container
        val dao = container.database.dailySummaries()
        val initial = container.preferences.current()
        val day = LogicalDay.today(initial.dayCutoffHour).toString()
        container.widgetDay.value = day
        DayCutoffReceiver.schedule(context, initial.dayCutoffHour)
        val snapshot = dao.find(day)
        provideContent {
            val prefs by container.preferences.data.collectAsState(initial)
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val colors = prefs.colorPalette.colors(prefs.themeMode.dark(night))
            val today by container.widgetDay.collectAsState()
            val summary by key(today) { remember { dao.observe(today) }.collectAsState(snapshot.takeIf { today == day }) }
            val ink = ColorProvider(colors.primary)
            val intent = Intent(context, MainActivity::class.java)
            Column(GlanceModifier.fillMaxSize().background(colors.background)
                .clickable(actionStartActivity(intent)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight()) {
                        Text("行动力  ${summary?.actionScore ?: 0}", style = TextStyle(ink, 20.sp, FontWeight.Bold))
                        Text("今日完成 ${summary?.doneCount ?: 0} 件", style = TextStyle(ink, 13.sp))
                    }
                    Text("＋", modifier = GlanceModifier.clickable(actionStartActivity(
                        Intent(intent).setAction(MainActivity.QUICK_ADD).putExtra(MainActivity.QUICK_ADD, true))).padding(8.dp),
                        style = TextStyle(ink, 26.sp, FontWeight.Bold))
                }
                val line = summary?.summaryText.orEmpty().trim().takeWhile { it !in "。！？!?\n" }
                Text(line.ifBlank { "记下今天做成的小事" }, maxLines = 1,
                    style = TextStyle(ColorProvider(colors.onSurfaceVariant), 13.sp))
            }
        }
    }
}
