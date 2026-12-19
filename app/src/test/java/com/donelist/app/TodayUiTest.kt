package com.donelist.app

import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.domain.model.RecordMode
import com.donelist.app.domain.model.ThemeMode
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class TodayUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @After fun releaseDatabase() {
        val app = compose.activity.application as DoneListApplication
        compose.activityRule.scenario.close()
        runBlocking { app.container.close() }
    }

    private fun clickInDialog(label: String) {
        compose.onNodeWithText(label).performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun waitFor(text: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun todayReviewAndGrowthShareSavedRecords() = with(compose) {
        assertTrue(activity.hasWindowFocus() || activity.window.decorView.isAttachedToWindow)
        onNodeWithText("新建习惯").performClick()
        onAllNodes(hasSetTextAction())[0].performTextInput("每日刷题")
        clickInDialog("保存习惯")
        waitFor("＋  每日刷题")
        onNodeWithText("＋  每日刷题").performClick()
        clickInDialog("保存记录")
        waitFor("已完成  1")
        onNodeWithText("每日刷题").performScrollTo().performClick()
        onAllNodes(hasSetTextAction())[0].performTextReplacement("刷题复盘")
        clickInDialog("保存记录")
        waitFor("刷题复盘")
        val db = (activity.application as DoneListApplication).container.database
        runBlocking {
            val record = db.doneRecords().all().single()
            assertEquals("刷题复盘", record.title)
            assertEquals(2L, record.revision)
            assertEquals(db.habits().all().single().id, record.habitId)
        }
        onNodeWithText("刷题复盘").performScrollTo().performClick()
        clickInDialog("删除记录")
        onNodeWithText("删除").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("已完成  0")
        runBlocking { assertEquals(0, db.doneRecords().all().size) }
        onNodeWithContentDescription("设置").performClick()
        onNodeWithText("deepseek-flash").assertExists()
        onNodeWithText("测试连接").assertIsNotEnabled()
        clickInDialog("保存设置")
        settingsAndTimer()
        reviewAndGrowth()
        quickEntryBreakdownAndLockedSummary()
    }

    private fun settingsAndTimer() = with(compose) {
        val container = (activity.application as DoneListApplication).container
        onNodeWithText("设置与数据").assertIsDisplayed()
        onNodeWithText("深色").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { onAllNodes(hasText("深色") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(ThemeMode.DARK, runBlocking { container.preferences.current().themeMode })
        onNodeWithText("自动本地快照").performScrollTo().assertIsDisplayed()
        onNodeWithText("导出 JSON").performScrollTo().assertIsEnabled()
        onNodeWithText("导入 JSON").assertIsEnabled()
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("专注").performClick()
        onNodeWithText("25:00").assertIsDisplayed()
        onNodeWithText("番茄").performClick()
        onNodeWithText("45m").performClick()
        onNodeWithText("45:00").assertIsDisplayed()
        onNodeWithText("正计时").performClick()
        onNodeWithText("00:00").assertIsDisplayed()
        org.robolectric.Shadows.shadowOf(activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        onNodeWithText("开始").performClick()
        waitFor("暂停")
        onNodeWithText("暂停").performClick()
        waitFor("继续")
        onNodeWithText("重置").performClick()
        waitFor("开始")
        assertEquals(null, runBlocking { container.activeFocus.current() })
        onNodeWithText("今日独立专注流水").performScrollTo().assertExists()
        runOnUiThread { activity.onNewIntent(android.content.Intent().putExtra(MainActivity.QUICK_ADD, true)) }
        waitFor("记下已完成的事")
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))[0]
            .performSemanticsAction(SemanticsActions.Dismiss)
        onNodeWithContentDescription("随手记").assertIsDisplayed()
    }

    private fun reviewAndGrowth() = with(compose) {
        val app = activity.application as DoneListApplication
        val today = LocalDate.now()
        val past = today.minusDays(7)
        runBlocking {
            val habit = app.container.database.habits().all().single()
            app.container.done.add(DoneRecord(
                dateKey = past.toString(), title = "单调队列", habitId = habit.id,
                recordMode = RecordMode.QUANTIFIABLE, quantity = 1.0, unitLabel = "题",
                feynmanReflection = "先淘汰过期下标", completedAt = 1
            ), manual = 1.0)
            app.container.done.archive(habit.id)
        }
        onNodeWithText("回顾").performClick()
        onNodeWithContentDescription("上个月").performClick()
        onNodeWithText("今天").performClick()
        if (YearMonth.from(past) != YearMonth.from(today)) onNodeWithContentDescription("上个月").performClick()
        val date = "$past，行动力 21"
        waitUntil(5000) { onAllNodesWithContentDescription(date).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription(date).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("行动力  21")
        val calendar = onNode(hasScrollToIndexAction())
        calendar.performScrollToNode(hasText("＋  补记"))
        onNodeWithText("＋  补记").performScrollTo().performClick()
        onNodeWithText("补记 · $past").assertExists()
        // A summary arriving while the editor is open can push records outside the lazy viewport.
        val summary = "今天完成了单调队列练习。\n".repeat(8)
        runBlocking { app.container.done.saveSummary(past.toString(), summary) }
        waitFor(summary)
        onAllNodes(hasSetTextAction())[0].performTextInput("补记阅读")
        clickInDialog("保存记录")
        calendar.performScrollToNode(hasText("＋  补记"))
        waitFor("已完成  2")
        runBlocking {
            val added = app.container.database.doneRecords().forDay(past.toString()).single { it.title == "补记阅读" }
            val localDate = java.time.Instant.ofEpochMilli(added.completedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            assertEquals(past, localDate)
        }
        calendar.performScrollToNode(hasText("补记阅读"))
        onNodeWithText("补记阅读").performScrollTo().performClick()
        onNodeWithText("编辑记录").assertExists()
        clickInDialog("删除记录")
        onNodeWithText("删除").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("已完成  1")
        onNodeWithText("按项目趋势").performClick()
        waitFor("每日刷题 · 已归档")
        waitFor("累计  1 题")
        onNodeWithText("单调队列").assertExists()
        onNodeWithText("复盘金句").performClick()
        waitFor("先淘汰过期下标")
        onNodeWithText("成长").performClick()
        waitFor("36 XP")
        onNodeWithText("当前 · 启程营地").assertExists()
        onNodeWithContentDescription("启程营地，已点亮").assertExists()
        onNodeWithContentDescription(date).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("$past  ·  21 分")
        onNodeWithContentDescription("晨光林径，未解锁").performClick()
        onNodeWithText("还差 44 XP").assertExists()
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))[0]
            .performSemanticsAction(SemanticsActions.Dismiss)
        onNodeWithText("今日").performClick()
    }

    private fun quickEntryBreakdownAndLockedSummary() = with(compose) {
        onNodeWithContentDescription("随手记").performClick()
        onAllNodes(hasSetTextAction())[0].performTextInput("复现实验")
        onNodeWithText("阶段推进").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("关键节点").performSemanticsAction(SemanticsActions.OnClick)
        clickInDialog("保存记录")
        waitFor("已完成  1")
        waitFor("离线")
        onNodeWithContentDescription("编辑总结").performClick()
        onAllNodes(hasSetTextAction())[0].performTextReplacement("本日实验记录")
        clickInDialog("保存")
        waitFor("本日实验记录")
        onNodeWithContentDescription("刷新总结").performClick()
        waitFor("有新 AI 建议 · 查看 / 采纳")
        onNodeWithText("本日实验记录").assertExists()
        onNodeWithText("有新 AI 建议 · 查看 / 采纳").performClick()
        clickInDialog("采纳并解除锁定")
        waitFor("离线")
        onNodeWithText("查看构成  ›").performClick()
        onNodeWithText("行动力构成拆解").assertExists()
        Unit
    }
}
