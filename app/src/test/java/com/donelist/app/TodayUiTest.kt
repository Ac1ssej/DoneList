package com.donelist.app

import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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

    @Test fun todayHabitAndQuickEntryWithSummaryAndSettings() = with(compose) {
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
        quickEntryBreakdownAndLockedSummary()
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
