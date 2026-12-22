package com.donelist.app.data.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import android.app.Application
import androidx.room.Room
import com.donelist.app.data.repository.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.donelist.app.data.ai.HybridAiRouter
import com.donelist.app.data.repository.DoneRepository
import com.donelist.app.domain.engine.RealtimeSummaryCoordinator
import kotlinx.coroutines.flow.first
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.data.local.prefs.UserPreferencesStore
import com.donelist.app.domain.model.*
import com.donelist.app.data.backup.ImportMode.*
import java.io.File
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var db: DoneListDatabase
    private lateinit var prefs: UserPreferencesStore
    private lateinit var repo: BackupRepository
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dispatcher = StandardTestDispatcher()
    private val background = CoroutineScope(SupervisorJob() + dispatcher)
    private val day = "2026-01-10"
    private val clock = Clock.fixed(Instant.parse("2026-01-10T12:00:00Z"), ZoneOffset.UTC)
    private val habit = Habit(name = "洛谷", category = "编程", recordMode = RecordMode.QUANTIFIABLE, createdAt = 1)
    private val done = DoneRecord(dateKey = day, habitId = habit.id, title = "刷题",
        recordMode = RecordMode.QUANTIFIABLE, quantity = 1.0, completedAt = 2)
    private val session = FocusSession(dateKey = day, mode = FocusMode.STOPWATCH,
        plannedSeconds = 0, actualSeconds = 901, startedAt = 0, endedAt = 901000)
    private val locked = DailySummary(day, scoreRulesVersion = 2, summaryText = "手写总结", summarySource = SummarySource.USER_EDITED,
        isUserLocked = true, pendingAiSuggestion = "建议", lastRecordFingerprint = "ab".repeat(16), updatedAt = 5)
    private val log = StreakShieldLog("2026-01-09", createdAt = 7)
    private val empty = BackupData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), UserPreferences())
    private val sample = BackupData(listOf(habit), listOf(done), listOf(session), listOf(locked), listOf(log), UserPreferences())
    private val directory get() = File(folder.root, "auto_backups")
    private var active = false
    private var cancellations = 0

    private fun repository(time: Clock = clock) = BackupRepository(db, prefs, folder.root, background,
        BackupImportCoordinator({ active }, { cancellations++ }), "1.0.0", time)

    private fun json(data: BackupData) = backupJson.encodeToString(Backup(BACKUP_SCHEMA_VERSION, APP_PACKAGE, "2.0.0", 1, data))
    private suspend fun exported() = BackupValidator.parse(repo.exportJson()).data

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), DoneListDatabase::class.java)
            .allowMainThreadQueries().build()
        prefs = UserPreferencesStore(PreferenceDataStoreFactory.create(scope = io) {
            File(folder.root, "test.preferences_pb")
        })
        repo = repository()
        db.habits().save(sample.habits)
        db.doneRecords().save(sample.doneRecords)
        db.focusSessions().save(sample.focusSessions)
        db.dailySummaries().save(sample.dailySummaries)
        db.shieldLogs().save(sample.streakShieldLogs)
        prefs.update { it.copy(aiApiKey = "secret-test-value") }
    }

    @After fun close() = runBlocking {
        background.cancel()
        io.coroutineContext.job.cancelAndJoin()
        db.close()
    }

    @Test fun exportAllTablesAndRedactEveryFile() = runBlocking {
        assertEquals(sample, exported())
        assertEquals("https://api.deepseek.com", exported().preferences.aiBaseUrl)
        assertEquals("deepseek-flash", exported().preferences.aiModel)
        repo.saveAutoBackup()
        repo.importJson(json(empty), REPLACE_ALL)
        val files = directory.listFiles()!!
        assertEquals(2, files.size)
        for (text in files.map { it.readText() } + repo.exportJson()) {
            assertFalse("aiApiKey" in text)
            assertFalse("secret-test-value" in text)
            BackupValidator.parse(text)
        }
        assertEquals(empty, exported())
        assertEquals("secret-test-value", prefs.current().aiApiKey)
    }

    @Test fun importedHistoryDrivesCalendarTrendMemoriesStreakAndGrowthTogether() = runBlocking {
        val today = LocalDate.parse("2026-01-08")
        val ai = HybridAiRouter(prefs::current)
        val doneRepo = DoneRepository(db, ai, RealtimeSummaryCoordinator(db, ai, io), io, kotlinx.coroutines.sync.Mutex())
        fun record(ago: Long, note: String = "") = done.copy(id = UUID.randomUUID().toString(),
            dateKey = today.minusDays(ago).toString(), feynmanReflection = note, unitLabel = "题",
            taskRawScore = 20.0, completedAt = 100 - ago)
        val rows = listOf(record(30, "一个月前"), record(7, "元旦复盘"), record(0, "  ")) +
            (8L..13L).map { record(it) } + (0L..4L).map { record(it) }
        val focus = listOf(session.copy(dateKey = "2026-01-03", actualSeconds = 900),
            session.copy(id = UUID.randomUUID().toString(), dateKey = "2025-12-11", actualSeconds = 899))
        val data = sample.copy(habits = listOf(habit.copy(isArchived = true)), doneRecords = rows,
            focusSessions = focus, dailySummaries = listOf(locked.copy(dateKey = "2026-01-01", actionScore = 100)))
        repository(Clock.offset(clock, Duration.ofDays(-2))).importJson(json(data), REPLACE_ALL)
        val history = doneRepo.growth(today).first()
        // 12 regular days at 7, one split day at 9 and two focus-only days at 6 each.
        assertEquals(105L, history.total)
        assertEquals(14, history.streak.activeDays)
        assertEquals(315L, history.map.xp)
        assertEquals(2, history.map.availableStamps)
        assertEquals("camp_start", history.map.stations.single { it.unlocked }.nodeId)
        assertEquals(14, history.streak.currentStreak)
        assertEquals(1, history.streak.shields)
        assertEquals(setOf(LocalDate.parse("2026-01-02")), history.streak.protectedDates)
        assertEquals("2026-01-02", db.shieldLogs().all().single().dateKey)
        assertEquals(16, history.weeks.size)
        assertTrue(history.weeks.all { it.size == 7 })
        assertNull(history.weeks.last()[4])
        assertEquals(today, history.weeks.last()[3]?.date)
        assertEquals(9, history.weeks.last()[3]?.score)
        val january = doneRepo.month(YearMonth.from(today)).first().flatten().filterNotNull()
        assertEquals(31, january.size)
        assertEquals(7, january.first().score)
        assertEquals(6, january[2].score)
        assertEquals(1, january[7].level)
        assertEquals(january.take(8), history.weeks.flatten().filterNotNull().takeLast(8))
        assertEquals(900, doneRepo.focus("2026-01-03").first().single().actualSeconds)
        val trend = doneRepo.trend(habit.id, today).first()
        assertTrue(doneRepo.habits.first().single().isArchived)
        assertEquals(13, trend.activeDays)
        assertEquals(mapOf("题" to 14.0), trend.totals)
        assertEquals(30, trend.daily.size)
        assertEquals(13.0, trend.daily.sum(), 0.0)
        assertEquals(2.0, trend.daily.last(), 0.0)
        assertEquals(267.8787878788, trend.contribution, 1e-7)
        assertEquals("2026-01-08", trend.records.first().dateKey)
        assertEquals(listOf("元旦复盘", "一个月前"), doneRepo.reflections().first().map { it.feynmanReflection })
        val memories = doneRepo.memories(today).first()
        assertEquals(listOf(7, 30), memories.map { it.daysAgo })
        assertEquals("手写总结", memories.first().summary?.summaryText)
        assertEquals("2025-12-09", memories.last().records.single().dateKey)
        assertTrue(doneRepo.memories(today.plusMonths(2)).first().isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun successfulBusinessWritesScheduleVerifiedSnapshotsAfterCommit() = runBlocking {
        val gate = BackupImportCoordinator({ false })
        val backup = BackupRepository(db, prefs, folder.root, background, gate, "1.0.0", clock)
        val count = java.util.concurrent.atomic.AtomicInteger()
        val changed = {
            count.incrementAndGet()
            backup.scheduleAutoBackup()
        }
        prefs.update { it.copy(aiMode = AiMode.OFFLINE_ONLY) }
        val ai = HybridAiRouter(prefs::current)
        val coordinator = RealtimeSummaryCoordinator(db, ai, io, changed)
        val business = DoneRepository(db, ai, coordinator, io, gate.mutex, changed)
        business.saveHabit(habit.copy(name = "新名字"))
        business.archive(habit.id)
        val extra = done.copy(id = UUID.randomUUID().toString())
        business.add(extra, 1.0)
        assertTrue(business.edit(extra.copy(title = "已更新"), 1.1))
        assertFalse(business.edit(extra, 1.0))
        business.delete(extra.id)
        business.delete(extra.id)
        business.saveSummary(day, "锁定")
        business.refresh(day).join()
        val suggestion = requireNotNull(db.dailySummaries().find(day)?.pendingAiSuggestion)
        assertFalse(business.acceptSuggestion(day, "错误建议"))
        assertTrue(business.acceptSuggestion(day, suggestion))
        assertEquals(8, count.get())
        // The evaluation schedules its debounced summary after notifying the backup.
        // Wait for both before issuing the force-refresh that supersedes that summary.
        withTimeout(5000) { requireNotNull(business.reevaluate(done.id)).join() }
        assertEquals(10, count.get())
        business.refresh(day).join()
        assertEquals(11, count.get())
        dispatcher.scheduler.advanceTimeBy(4999)
        assertFalse(directory.exists())
        dispatcher.scheduler.advanceTimeBy(1)
        withTimeout(5000) {
            while (background.coroutineContext.job.children.any()) {
                dispatcher.scheduler.runCurrent()
                delay(10)
            }
        }
        val file = directory.listFiles()!!.single()
        assertEquals("auto_$day.json", file.name)
        val saved = BackupValidator.parse(file.readText()).data
        assertTrue(saved.habits.single().isArchived)
        assertEquals("新名字", saved.habits.single().name)
        assertEquals(DifficultySource.AI_OFFLINE, saved.doneRecords.single().difficultySource)
        assertEquals(db.dailySummaries().all(), saved.dailySummaries)
    }

    @Test fun invalidBackupsNeverTouchStorage() = runBlocking {
        val text = json(sample)
        val invalid = listOf(
            "", "{", "{}", text.replace(APP_PACKAGE, "wrong"),
            text.replace("backupSchemaVersion", "missing"),
            text.replace("\"backupSchemaVersion\":5", "\"backupSchemaVersion\":\"2\""),
            text.replace("\"backupSchemaVersion\":5", "\"backupSchemaVersion\":6"),
            text.replace("focusSessions", "missing"), text.replace("QUANTIFIABLE", "UNKNOWN"),
            text.replace(day, "2026-02-30"), text.replace("\"quantity\":1.0", "\"quantity\":NaN"),
            text.replace("\"quantity\":1.0", "\"quantity\":\"1.0\""),
            json(sample.copy(habits = emptyList())), json(sample.copy(habits = listOf(habit, habit))),
            json(sample.copy(doneRecords = listOf(done, done))),
            json(sample.copy(focusSessions = listOf(session, session))),
            json(sample.copy(dailySummaries = listOf(locked, locked))),
            json(sample.copy(streakShieldLogs = listOf(log, log))),
            json(sample.copy(doneRecords = listOf(done.copy(quantity = 0.0)))),
            json(sample.copy(doneRecords = listOf(done.copy(revision = -1)))),
            json(sample.copy(habits = listOf(habit.copy(referenceQuantity = 0.0)))),
            json(sample.copy(focusSessions = listOf(session.copy(actualSeconds = 59)))),
            json(sample.copy(dailySummaries = listOf(locked.copy(actionScore = 101))))
        )
        for ((index, input) in invalid.withIndex()) {
            val error = runCatching { repo.importJson(input, REPLACE_ALL) }.exceptionOrNull()
            assertTrue("invalid case $index: $error", error is IllegalArgumentException)
        }
        assertFalse(directory.exists())
        assertEquals(sample, exported())
        assertEquals("secret-test-value", prefs.current().aiApiKey)
    }

    @Test fun activeFocusBlocksImportAndMergeCanResolveLocalHabit() = runBlocking {
        active = true
        assertTrue(runCatching { repo.importJson(json(empty), REPLACE_ALL) }.exceptionOrNull() is IllegalStateException)
        assertEquals(0, cancellations)
        assertFalse(directory.exists())
        active = false
        repo.importJson(json(sample.copy(habits = emptyList())), MERGE_BY_UUID)
        assertEquals(1, cancellations)
        assertEquals(listOf(done), exported().doneRecords)
    }

    @Test fun concurrentImportsSerializeBeforeSnapshotAndDatabaseWrites() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val gate = BackupImportCoordinator({ false }, {
            cancellations++
            entered.complete(Unit)
            release.await()
        })
        val guarded = BackupRepository(db, prefs, folder.root, background, gate, "1.0.0", clock)
        val first = async { guarded.importJson(json(empty), REPLACE_ALL) }
        withTimeout(5000) { entered.await() }
        val second = async { guarded.importJson(json(sample), REPLACE_ALL) }
        yield()
        assertEquals(1, cancellations)
        release.complete(Unit)
        awaitAll(first, second)
        assertEquals(2, cancellations)
        val snapshots = directory.listFiles()!!.sortedBy { it.name }
        assertEquals(listOf(sample, empty), snapshots.map { BackupValidator.parse(it.readText()).data })
        assertEquals(sample.habits, exported().habits)
    }

    @Test fun failedEmergencySnapshotAbortsBeforeReplace() = runBlocking {
        directory.writeText("blocked")
        val failure = runCatching { repo.importJson(json(empty), REPLACE_ALL) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertEquals(sample, exported())
        assertEquals("secret-test-value", prefs.current().aiApiKey)
    }

    @Test fun sqliteFailureAfterClearRollsBackAllTablesAndKeepsEmergencyCopy() = runBlocking {
        db.openHelper.writableDatabase.execSQL("""
            CREATE TRIGGER fail_write BEFORE INSERT ON focus_sessions
            BEGIN SELECT RAISE(ABORT, 'forced failure'); END
        """)
        val incoming = sample.copy(doneRecords = emptyList(),
            preferences = UserPreferences(aiBaseUrl = "https://changed.example"))
        val error = runCatching { repo.importJson(json(incoming), REPLACE_ALL) }.exceptionOrNull()
        assertTrue(error.toString(), error.toString().contains("forced failure"))
        assertEquals(sample, exported())
        assertEquals("secret-test-value", prefs.current().aiApiKey)
        val pre = directory.listFiles()!!.single()
        assertTrue(pre.name.startsWith("pre_import_"))
        assertEquals(sample, BackupValidator.parse(pre.readText()).data)
    }

    @Test fun mergeNewerRowsRebuildsStatsAndShieldsWithoutOverwritingHandwriting() = runBlocking {
        val week = (1..7).map {
            done.copy(id = UUID.randomUUID().toString(), dateKey = "2026-01-0$it")
        }
        val imported = sample.copy(
            habits = listOf(habit.copy(name = "新版", updatedAt = 3)),
            doneRecords = week + done.copy(quantity = 2.0, updatedAt = 4),
            focusSessions = listOf(session.copy(dateKey = "2026-01-09", updatedAt = 902000)),
            dailySummaries = listOf(locked.copy(summaryText = "AI", isUserLocked = false,
                summarySource = SummarySource.AI_ONLINE, updatedAt = 100)))
        repo.importJson(json(imported), MERGE_BY_UUID)
        val merged = exported()
        assertEquals("新版", merged.habits.single().name)
        assertEquals(8, merged.doneRecords.size)
        assertEquals(imported.focusSessions, merged.focusSessions)
        assertEquals(listOf("2026-01-08"), merged.streakShieldLogs.map { it.dateKey })
        val today = merged.dailySummaries.single { it.dateKey == day }
        assertTrue(today.isUserLocked)
        assertEquals(locked.summaryText, today.summaryText)
        assertEquals(locked.pendingAiSuggestion, today.pendingAiSuggestion)
        assertEquals(locked.lastRecordFingerprint, today.lastRecordFingerprint)
        assertEquals(1, today.doneCount)
        assertEquals(0L, today.focusTotalSeconds)
        assertTrue(today.taskRawTotal > 20)
        assertEquals(901L, merged.dailySummaries.single { it.dateKey == "2026-01-09" }.focusTotalSeconds)
        repo.importJson(json(imported), MERGE_BY_UUID)
        assertEquals(merged, exported())
        repo.importJson(json(sample), MERGE_BY_UUID)
        assertEquals(merged, exported())
    }

    @Test fun lockedTextWinsThenNewestLockWinsAndEndpointChangeClearsKey() = runBlocking {
        val unlocked = locked.copy(isUserLocked = false, summaryText = "AI", updatedAt = 100)
        db.dailySummaries().save(listOf(unlocked))
        assertFalse(repo.importJson(json(sample), MERGE_BY_UUID))
        assertEquals(locked.summaryText, exported().dailySummaries.single().summaryText)
        val newer = locked.copy(summaryText = "新手写正文", updatedAt = 6)
        assertTrue(repo.importJson(json(sample.copy(dailySummaries = listOf(newer),
            preferences = UserPreferences(aiBaseUrl = "https://changed.example"))), MERGE_BY_UUID))
        assertEquals("", prefs.current().aiApiKey)
        assertEquals("https://changed.example", prefs.current().aiBaseUrl)
        assertEquals(newer.summaryText, exported().dailySummaries.single().summaryText)
        repo.importJson(json(sample), REPLACE_ALL)
        assertEquals(locked.summaryText, exported().dailySummaries.single().summaryText)
    }

    @Test fun conditionalUpdateAndIdempotentFocusInsert() = runBlocking {
        assertEquals(-1L, db.focusSessions().insertOnce(session))
        suspend fun apply(revision: Long) = db.doneRecords().updateDifficulty(
            done.id, revision, 1.5, DifficultySource.AI_ONLINE, "困难", 30.0, 3)
        assertEquals(0, apply(2))
        assertEquals(1, apply(1))
        db.doneRecords().save(listOf(done.copy(difficultyLocked = true)))
        assertEquals(0, apply(1))
        assertEquals(1.0, exported().doneRecords.single().difficultyScore, 0.0)
    }

    @Test fun atomicRotationKeepsSevenDaysAndThreeIndependentEmergencyFiles() = runBlocking {
        repeat(9) { repository(Clock.offset(clock, Duration.ofDays(it.toLong()))).saveAutoBackup() }
        val latest = File(directory, "auto_2026-01-18.json")
        assertTrue(latest.exists())
        assertFalse(File(directory, "auto_2026-01-11.json").exists())
        repeat(4) { repo.importJson(json(sample), MERGE_BY_UUID) }
        val files = directory.listFiles()!!
        assertEquals(7, files.count { it.name.startsWith("auto_") })
        assertEquals(3, files.count { it.name.startsWith("pre_import_") })
        assertTrue(files.none { it.name.endsWith(".tmp") })
        files.forEach { BackupValidator.parse(it.readText()) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun debounceAndFailedSameDayReplacementPreserveLastGoodFile() = runBlocking {
        repo.scheduleAutoBackup()
        dispatcher.scheduler.advanceTimeBy(4000)
        repo.scheduleAutoBackup()
        dispatcher.scheduler.advanceTimeBy(4999)
        assertFalse(directory.exists())
        dispatcher.scheduler.advanceTimeBy(1)
        dispatcher.scheduler.runCurrent()
        withTimeout(10000) {
            while (background.coroutineContext.job.children.any()) {
                delay(10)
                dispatcher.scheduler.runCurrent()
            }
        }
        val target = directory.listFiles()!!.single()
        assertEquals(day, prefs.current().lastAutoBackupDate)
        db.doneRecords().clear()
        repo.saveAutoBackup()
        val valid = target.readText()
        assertTrue(BackupValidator.parse(valid).data.doneRecords.isEmpty())
        db.doneRecords().save(listOf(done.copy(quantity = -1.0)))
        assertTrue(runCatching { repo.saveAutoBackup() }.isFailure)
        assertEquals(valid, target.readText())
        assertEquals(1, directory.listFiles()!!.size)
    }

    @Test fun fourFrozenGenerationsMigrateToV5AndKeepConsistentOldScores() = runBlocking {
        for ((index, version) in listOf("1.0.0", "2.0.0", "2.1.0", "2.2.0").withIndex()) {
            val raw = requireNotNull(javaClass.getResource("/v$version.json")).readText()
            assertTrue(raw.contains("\"backupSchemaVersion\":${index + 1}"))
            val migrated = BackupValidator.parse(raw)
            assertEquals(5, migrated.backupSchemaVersion)
            assertEquals(version, migrated.appVersionName)
            val old = migrated.data
            if (version == "2.2.0") {
                assertEquals(42, old.dailySummaries.single().actionScore)
                assertEquals(2, old.dailySummaries.single().scoreRulesVersion)
                assertEquals(listOf(AllocationSource.CHECKPOINT, AllocationSource.WEIGHTED, AllocationSource.MANUAL),
                    old.focusPlanLinks.map { it.allocationSource })
                assertEquals(2, old.weeklyPlans.size)
                assertTrue(old.planItems.all { it.groupName.isNotBlank() })
                assertEquals(1, old.doneRecords.count { it.sourceFocusId == null })
                assertEquals(1, old.doneRecords.count { it.sourceFocusId != null })
                assertTrue(old.dailySummaries.single().isUserLocked)
            }
            for (mode in ImportMode.entries) {
                repo.importJson(json(empty), REPLACE_ALL)
                repo.importJson(raw, mode)
                val restored = exported()
                assertEquals(old.doneRecords, restored.doneRecords)
                assertEquals(old.focusSessions, restored.focusSessions)
                assertEquals(old.focusPlanLinks, restored.focusPlanLinks)
                assertEquals(old.planItems, restored.planItems)
                assertEquals(old.hiddenTags, restored.hiddenTags)
                if (version == "2.0.0") {
                    // This original fixture reports zero records and seconds despite containing both.
                    val repaired = restored.dailySummaries.single()
                    assertEquals(3, repaired.scoreRulesVersion)
                    assertEquals(1, repaired.doneCount)
                    assertEquals(901L, repaired.focusTotalSeconds)
                    assertEquals(old.dailySummaries.single().summaryText, repaired.summaryText)
                } else assertEquals(old.dailySummaries, restored.dailySummaries)
                repo.importJson(raw, MERGE_BY_UUID)
                assertEquals(restored.dailySummaries, exported().dailySummaries)
            }
        }
    }

    @Test fun v5RejectsUnsupportedRulesAndBoundsScoresByVersion() {
        fun input(version: Int, base: Double, tasks: Double = 0.0, single: Double = 66.0) =
            json(sample.copy(dailySummaries = listOf(locked.copy(scoreRulesVersion = version,
                focusBaseScore = base, taskRawTotal = tasks)), doneRecords = listOf(done.copy(taskRawScore = single))))
        for (version in 1..2) {
            BackupValidator.parse(input(version, 30.0))
            assertTrue(runCatching { BackupValidator.parse(input(version, 30.01)) }.isFailure)
        }
        BackupValidator.parse(input(3, 450.0, 300.0))
        for (bad in listOf(input(0, 0.0), input(4, 1.0), input(3, -0.1), input(3, 0.0, -1.0),
            input(3, 0.0, single = 66.01), input(3, 123.4).replace("123.4", "1e400"),
            input(3, 0.0, 123.4).replace("123.4", "1e400"))) {
            assertTrue(runCatching { BackupValidator.parse(bad) }.isFailure)
        }
    }

    @Test fun mergeDetectsLinkMembershipSourceSecondsAndDifficultyOnlyOnLocalV3Days() = runBlocking {
        val doc = track("math", "A", "B")
        val a = doc.items.first().copy(difficultyAnchor = 0.6)
        val b = doc.items.last().copy(difficultyAnchor = 2.0)
        val row = session.copy(actualSeconds = 3600, planItemId = a.id)
        val left = FocusPlanLink(row.id, a.id, 3600)
        val right = FocusPlanLink(row.id, b.id, 0, sortOrder = 1)
        val base = empty.copy(weeklyPlans = listOf(doc.plan), planItems = listOf(a,b),
            focusSessions = listOf(row), focusPlanLinks = listOf(left))
        repo.importJson(json(base), REPLACE_ALL)
        suspend fun checkBase(value: Double) {
            val stats = exported().dailySummaries.single()
            assertEquals(3, stats.scoreRulesVersion)
            assertEquals(value, stats.focusBaseScore, 1e-10)
            assertEquals(row.updatedAt, stats.updatedAt)
        }
        checkBase(49.2)
        suspend fun merge(revision: Long, vararg links: FocusPlanLink) {
            repo.importJson(json(base.copy(focusSessions = listOf(row.copy(updatedAt = row.updatedAt + revision)),
                focusPlanLinks = links.toList())), MERGE_BY_UUID)
        }
        merge(1, left, right)
        checkBase(68.1)
        val manual = left.copy(allocationSource = AllocationSource.MANUAL)
        merge(2, manual, right)
        checkBase(49.2)
        merge(3, manual.copy(allocatedSeconds = 0), right.copy(allocatedSeconds = 3600))
        checkBase(87.0)
        repo.importJson(json(empty.copy(weeklyPlans = listOf(doc.plan),
            planItems = listOf(b.copy(updatedAt = b.updatedAt + 1, difficultyAnchor = 1.0)))), MERGE_BY_UUID)
        checkBase(60.0)
    }

    @Test fun recalcRotationIsIndependentAndOnlyMatchesNumericSnapshotNames() = runBlocking {
        val gate = BackupImportCoordinator({ false })
        val backup = BackupRepository(db, prefs, folder.root, background, gate, "3.0.0", clock)
        repeat(7) { repository(Clock.offset(clock, Duration.ofDays(it.toLong()))).saveAutoBackup() }
        repeat(3) { backup.importJson(json(sample), MERGE_BY_UUID) }
        val original = backup.snapshots().associateWith { it.readText() }
        val unrelated = File(directory, "pre_recalc_manual.json").apply { writeText("keep") }
        repeat(6) { gate.mutex.withLock { backup.writePreActionSnapshotUnlocked("pre_recalc_", 3) } }
        val files = backup.snapshots()
        assertEquals(13, files.size)
        assertEquals(14, directory.listFiles()!!.size)
        assertEquals("keep", unrelated.readText())
        assertEquals((5 downTo 3).map { "pre_recalc_${clock.millis() + it}.json" }, files.takeLast(3).map { it.name })
        assertEquals(original, files.take(10).associateWith { it.readText() })
        files.forEach { BackupValidator.parse(it.readText()) }
    }

    @Test fun frozenV1ExportMigratesAndReplacePreservesMatchingSnapshots() = runBlocking {
        // Captured from v1.0.0 BackupRepository.exportJson(), before adding any v2 model fields.
        val raw = requireNotNull(javaClass.getResource("/v1.0.0.json")).readText()
        assertFalse("sourceFocusId" in raw)
        val migrated = BackupValidator.parse(raw)
        assertEquals(5, migrated.backupSchemaVersion)
        val data = migrated.data
        val record = data.doneRecords.single()
        assertNull(record.sourceFocusId)
        assertEquals("洛谷", record.tag)
        assertTrue(data.habits.single().isArchived)
        assertEquals(FocusMode.COUNTDOWN, data.focusSessions.single().mode)
        assertEquals(FocusSource.TIMER, data.focusSessions.single().source)
        assertEquals(ColorPalette.EMERALD, data.preferences.colorPalette)
        assertFalse(data.preferences.countdownBreakReminder)
        repo.importJson(raw, REPLACE_ALL)
        assertEquals(data.copy(streakShieldLogs = emptyList()), exported())
        val old = data.dailySummaries.single().copy(actionScore = 99, focusEfficiency = 1.11)
        repo.importJson(json(data.copy(dailySummaries = listOf(old))), REPLACE_ALL)
        assertEquals(old, exported().dailySummaries.single())
        repo.importJson(json(data.copy(dailySummaries = listOf(old.copy(focusTotalSeconds = 900)))), REPLACE_ALL)
        val repaired = exported().dailySummaries.single()
        assertEquals(901L, repaired.focusTotalSeconds)
        assertEquals(3, repaired.scoreRulesVersion)
        assertEquals("手写总结", repaired.summaryText)
        val partial = raw.replace(Regex(""""habits":\[.*?]"""), """"habits":[]""")
        db.habits().save(listOf(data.habits.single().copy(name = "本地归档")))
        db.doneRecords().clear()
        repo.importJson(partial, MERGE_BY_UUID)
        assertEquals("本地归档", exported().doneRecords.single().tag)
    }

    @Test fun mergeRebuildsBothMovedDatesOnlyAndPreservesUntouchedV1EvenWhenTextWins() = runBlocking {
        val yesterday = "2026-01-09"
        val earlier = "2026-01-08"
        val fixed = done.copy(id = UUID.randomUUID().toString(), dateKey = earlier)
        val old = locked.copy(scoreRulesVersion = 1, actionScore = 88, doneCount = 1, focusEfficiency = 1.17)
        val untouched = old.copy(dateKey = earlier)
        repo.importJson(json(sample.copy(doneRecords = listOf(done, fixed),
            dailySummaries = listOf(untouched, old.copy(focusTotalSeconds = 901)))), REPLACE_ALL)
        val moved = sample.copy(doneRecords = listOf(done.copy(dateKey = yesterday, updatedAt = 10)),
            focusSessions = listOf(session.copy(dateKey = yesterday, updatedAt = 999000)),
            dailySummaries = listOf(untouched.copy(actionScore = 5, focusEfficiency = 0.72, scoreRulesVersion = 2,
                summaryText = "更新正文", updatedAt = 8)))
        repo.importJson(json(moved), MERGE_BY_UUID)
        val after = exported()
        val stats = after.dailySummaries.associateBy { it.dateKey }
        assertEquals(untouched.copy(summaryText = "更新正文", updatedAt = 8), stats[earlier])
        assertEquals(3, stats[day]?.scoreRulesVersion)
        assertEquals(0, stats[day]?.actionScore)
        assertEquals(0, stats[day]?.doneCount)
        assertEquals(3, stats[yesterday]?.scoreRulesVersion)
        assertEquals(901L, stats[yesterday]?.focusTotalSeconds)
        assertEquals(1, stats[yesterday]?.doneCount)
        repo.importJson(json(moved), MERGE_BY_UUID)
        assertEquals(after, exported())
    }

    @Test fun finalFocusReferencesIncludeLocalWinnersAndCannotStrandChildren() = runBlocking {
        val linked = done.copy(sourceFocusId = session.id, updatedAt = 10, isAiExtracted = true, userEdited = true)
        val moved = session.copy(dateKey = "2026-01-09", updatedAt = 901001)
        val partial = empty.copy(doneRecords = listOf(linked))
        repo.importJson(json(partial), MERGE_BY_UUID)
        assertEquals(linked, exported().doneRecords.single())
        val before = exported()
        val invalid = listOf(partial.copy(focusSessions = listOf(moved)),
            partial.copy(doneRecords = listOf(linked.copy(sourceFocusId = UUID.randomUUID().toString()))),
            partial.copy(doneRecords = listOf(linked.copy(dateKey = moved.dateKey))))
        for (bad in invalid) {
            assertTrue(runCatching { repo.importJson(json(bad), MERGE_BY_UUID) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(before, exported())
        }
        repo.importJson(json(partial.copy(focusSessions = listOf(moved),
            doneRecords = listOf(linked.copy(dateKey = moved.dateKey, updatedAt = 12)))), MERGE_BY_UUID)
        assertEquals(moved.dateKey, exported().doneRecords.single().dateKey)
    }

    @Test fun bothSnapshotTypesRoundTripNewTablesAndMergeKeepsDebtAndNewestHiddenTime() = runBlocking {
        val camp = UnlockedLandmark("camp_start", 1, 0, 0, 0)
        val trail = UnlockedLandmark("trail_dawn", 10, 80, 20, 1)
        val data = empty.copy(unlockedLandmarks = listOf(camp, trail), hiddenTags = listOf(HiddenTag("阅读", 2)),
            preferences = UserPreferences(colorPalette = ColorPalette.OCEAN, countdownBreakReminder = true))
        repo.importJson(json(data), REPLACE_ALL)
        assertEquals(data, exported())
        repo.saveAutoBackup()
        repo.importJson(json(data.copy(unlockedLandmarks = listOf(camp.copy(unlockedAt = 3), trail.copy(unlockedAt = 4)),
            hiddenTags = listOf(HiddenTag(" 阅读 ", 8)))), MERGE_BY_UUID)
        val merged = data.copy(unlockedLandmarks = listOf(camp, trail.copy(unlockedAt = 4)),
            hiddenTags = listOf(HiddenTag("阅读", 8)))
        assertEquals(merged, exported())
        val snapshots = repo.snapshots().groupBy { it.name.substringBefore('_') }
        assertEquals(setOf("auto", "pre"), snapshots.keys)
        for (file in snapshots.values.map { it.first() }) {
            val saved = BackupValidator.parse(file.readText()).data
            assertEquals(data.unlockedLandmarks, saved.unlockedLandmarks)
            assertEquals(data.hiddenTags, saved.hiddenTags)
            assertFalse("aiApiKey" in file.readText())
        }
        repo.importJson(json(data), MERGE_BY_UUID)
        assertEquals(merged, exported())
        repo.importJson(json(empty), REPLACE_ALL)
        assertEquals(empty, exported())
    }

    @Test fun strictV2ShapeBoundsParentsAndTrimmedKeysAreCheckedBeforeSnapshot() = runBlocking {
        val camp = UnlockedLandmark("camp_start", 1, 0, 0, 0)
        val trail = UnlockedLandmark("trail_dawn", 2, 80, 1, 1)
        val good = session.copy(actualSeconds = 28800, efficiencyFactor = 1.35, aiIntensity = 0.65,
            aiIntensityReason = "🌱".repeat(40))
        fun focus(row: FocusSession) = json(sample.copy(focusSessions = listOf(row)))
        BackupValidator.parse(focus(good))
        val bad = listOf(
            json(sample).replace("\"sourceFocusId\":null,", ""),
            json(sample).replace("\"hiddenTags\":[]", "\"extra\":[]"),
            focus(good.copy(actualSeconds = 28801, source = FocusSource.MANUAL, mode = FocusMode.COUNTDOWN,
                plannedSeconds = 28801)), focus(good.copy(aiIntensity = 0.649)),
            focus(good.copy(efficiencyFactor = 1.351)), focus(good.copy(revision = 0)),
            focus(good.copy(aiIntensityReason = good.aiIntensityReason + "!")),
            json(sample.copy(dailySummaries = listOf(locked.copy(focusEfficiency = 0.69)))),
            json(sample.copy(hiddenTags = listOf(HiddenTag(" ", 1)))),
            json(sample.copy(hiddenTags = listOf(HiddenTag("x", -1)))),
            json(sample.copy(hiddenTags = listOf(HiddenTag(" x", 1), HiddenTag("x ", 2))))
        ) + listOf(listOf(trail), listOf(camp, trail.copy(nodeId = "mountain_steps")),
            listOf(camp, trail.copy(nodeId = "summit_beacon")), listOf(camp, camp),
            listOf(camp, trail.copy(costStamps = 0)), listOf(camp.copy(nodeId = "unknown")),
            listOf(camp.copy(xpSnapshot = -1))).map { json(sample.copy(unlockedLandmarks = it)) }
        for ((index, text) in bad.withIndex()) {
            assertTrue("case $index", runCatching { repo.importJson(text, REPLACE_ALL) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertFalse(directory.exists())
        assertEquals(sample, exported())
    }

    @Test fun repeatedMergeNeverWritesStatsOnAnUnchangedDay() = runBlocking {
        val incoming = sample.copy(doneRecords = listOf(done.copy(quantity = 3.0, updatedAt = 88)))
        repo.importJson(json(incoming), MERGE_BY_UUID)
        val first = exported()
        db.openHelper.writableDatabase.execSQL("""
            CREATE TRIGGER fail_recompute BEFORE UPDATE OF action_score ON daily_summaries
            BEGIN SELECT RAISE(ABORT, 'unexpected recalculation'); END
        """)
        repo.importJson(json(incoming), MERGE_BY_UUID)
        assertEquals(first, exported())
    }

    @Test fun nineHourStopwatchSurvivesExportEmergencySnapshotAndRestore() = runBlocking {
        val long = session.copy(actualSeconds = 32400, endedAt = 32400000, updatedAt = 32400000)
        db.focusSessions().save(listOf(long))
        val text = repo.exportJson()
        assertEquals(long, BackupValidator.parse(text).data.focusSessions.single())
        repo.importJson(json(empty), REPLACE_ALL)
        assertEquals(long, BackupValidator.parse(repo.snapshots().single().readText()).data.focusSessions.single())
        repo.importJson(text, REPLACE_ALL)
        assertEquals(long, db.focusSessions().all().single())
        assertEquals(32400L, db.dailySummaries().all().single().focusTotalSeconds)
        val manual = long.copy(source = FocusSource.MANUAL, mode = FocusMode.COUNTDOWN, plannedSeconds = 32400)
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidator.parse(json(empty.copy(focusSessions = listOf(manual))))
        }
        Unit
    }

    @Test fun newerUnbindingCannotEraseAnEditedExtractionInEitherMergeDirection() = runBlocking {
        val doc = track("systems", "CS-4")
        val itemId = doc.items.single().id
        val linked = session.copy(planItemId = itemId, planMatchLocked = true)
        val original = DoneRecord(dateKey = day, title = "推导补码", recordMode = RecordMode.MILESTONE,
            milestoneLevel = MilestoneLevel.EXPLORE, completedAt = session.endedAt, sourceFocusId = session.id,
            isAiExtracted = true, planItemId = itemId, difficultySource = DifficultySource.AI_OFFLINE)
        val base = empty.copy(weeklyPlans = listOf(doc.plan), planItems = doc.items,
            focusSessions = listOf(linked), doneRecords = listOf(original),
            focusPlanLinks = listOf(FocusPlanLink(session.id, itemId, session.actualSeconds)))
        repo.importJson(json(base), REPLACE_ALL)
        db.focusSessions().save(listOf(linked.copy(planItemId = null, updatedAt = 1200000, revision = 2)))
        db.plans().deleteLinks(session.id)
        db.doneRecords().rebind(session.id, null, 1200000)
        val unbound = exported()
        val edited = original.copy(userEdited = true, title = "默画补码电路", detailNote = "独立验证",
            feynmanReflection = "符号位进位异或", difficultyLocked = true, difficultyScore = 1.5,
            difficultySource = DifficultySource.USER_MANUAL, updatedAt = 1100000, revision = 2)
        val manual = base.copy(doneRecords = listOf(edited))
        for ((first, second) in listOf(manual to unbound, unbound to manual)) {
            repo.importJson(json(first), REPLACE_ALL)
            repo.importJson(json(second), MERGE_BY_UUID)
            val merged = exported()
            assertEquals(edited, merged.doneRecords.single())
            assertNull(merged.focusSessions.single().planItemId)
            assertTrue(merged.focusPlanLinks.isEmpty())
            repo.importJson(json(second), MERGE_BY_UUID)
            assertEquals(merged, exported())
            db.doneRecords().deleteUneditedExtractions(session.id)
            assertEquals(edited, db.doneRecords().find(edited.id))
        }
    }

    @Test fun frozenV2AndNaturalKeyMergeAreLossless() = runBlocking {
        val raw = requireNotNull(javaClass.getResource("/v2.0.0.json")).readText()
        assertFalse("planItemId" in raw)
        repo.importJson(raw, REPLACE_ALL)
        val old = exported()
        assertTrue(old.doneRecords.single().userEdited)
        assertEquals("历史标签", old.hiddenTags.single().tag)
        val plan = WeeklyPlan(id = "a", sourceKey = "s", sourceLabel = "线代", weekStart = day, weekEnd = day, createdAt = 1)
        val item = PlanItem(id = "b", planId = "a", code = "A", title = "矩阵", createdAt = 1)
        val local = old.copy(weeklyPlans = listOf(plan), planItems = listOf(item),
            focusSessions = listOf(old.focusSessions.single().copy(planItemId = "b")),
            focusPlanLinks = listOf(FocusPlanLink(old.focusSessions.single().id, "b", 901)),
            dailySummaries = listOf(old.dailySummaries.single().copy(actionScore = 97, scoreRulesVersion = 1)))
        repo.importJson(json(local), REPLACE_ALL)
        val other = empty.copy(weeklyPlans = listOf(plan.copy(id = "z")),
            planItems = listOf(item.copy(id = "x", planId = "z", updatedAt = 3)),
            doneRecords = listOf(old.doneRecords.single().copy(planItemId = "x", updatedAt = 88)))
        repo.importJson(json(other), MERGE_BY_UUID)
        val after = exported()
        assertEquals("z", after.weeklyPlans.single().id)
        assertEquals("x", after.focusSessions.single().planItemId)
        assertEquals("x", after.doneRecords.single().planItemId)
        assertEquals(97, after.dailySummaries.single().actionScore)
        repo.importJson(json(other), MERGE_BY_UUID)
        assertEquals(after, exported())
        for (bad in listOf(other.copy(weeklyPlans = listOf(plan.copy(id = "z", sourceKey = "bad"))),
            other.copy(planItems = emptyList()), other.copy(planItems = listOf(other.planItems.single().copy(substepsJson = "[1]"))))) {
            assertTrue(runCatching { repo.importJson(json(bad), MERGE_BY_UUID) }.isFailure)
            assertEquals(after, exported())
        }
    }

    private fun track(key: String, vararg codes: String) = PlanJsonParser.parse("""{
        "planSchemaVersion":1,"sourceKey":"$key","sourceLabel":"算法","weekStart":"$day","weekEnd":"$day",
        "items":[${codes.joinToString { """{"code":"$it","title":"原题","tag":"复习","estimatedMinutes":60,
            "difficultyAnchor":1.2,"externalStatus":"DONE"}""" }}]}""")

    @Test fun importsRecheckDiffPreserveReferencesAndRollbackWholeBatch() = runBlocking {
        var activeId: String? = null
        var notifications = 0
        val plans = PlanRepository(db, Mutex(), { setOfNotNull(activeId) }) { notifications++ }
        val one = plans.preview(track("a","A","B","C","D"))
        val two = plans.preview(track("b","A"))
        assertTrue(runCatching { plans.commit(listOf(one, one)) }.isFailure)
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER fail_second BEFORE INSERT ON weekly_plans
            WHEN NEW.source_key='b' BEGIN SELECT RAISE(ABORT, 'forced'); END""")
        assertTrue(runCatching { plans.commit(listOf(one,two)) }.isFailure)
        assertEquals(sample, exported())
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_second")
        plans.commit(listOf(one,two))
        val before = exported()
        assertEquals(2, before.weeklyPlans.size)
        assertEquals(sample.focusSessions, before.focusSessions)
        assertFalse("复习" in db.tags().recent().first())
        plans.commit(listOf(plans.preview(one.document)))
        assertEquals(1, notifications)
        assertEquals(before, exported())
        val stale = plans.preview(track("a","A"))
        val a = stale.oldItems.single { it.code == "A" }
        val b = stale.oldItems.single { it.code == "B" }
        activeId = stale.oldItems.single { it.code == "C" }.id
        db.focusSessions().save(listOf(session.copy(planItemId = a.id, planMatchLocked = true,
            extractionStatus = ExtractionStatus.PENDING, matchedSubstepsJson = "[]")))
        db.plans().saveLinks(listOf(FocusPlanLink(session.id, a.id, session.actualSeconds)))
        db.doneRecords().save(listOf(done.copy(planItemId = b.id)))
        assertTrue(runCatching { plans.commit(listOf(stale)) }.isFailure)
        val fresh = plans.preview(stale.document)
        assertEquals(2, fresh.archive.size)
        plans.commit(listOf(fresh))
        assertEquals(2, exported().planItems.count { it.isArchived })
        assertEquals(a.id, exported().focusSessions.single().planItemId)
        assertEquals(901, exported().focusSessions.single().actualSeconds)
        plans.deleteItem(a.id)
        val row = exported().focusSessions.single()
        assertNull(row.planItemId)
        assertFalse(row.planMatchLocked)
        assertEquals(ExtractionStatus.DONE, row.extractionStatus)
        assertEquals(2L, row.revision)
        plans.deletePlan(a.planId)
        assertNull(exported().doneRecords.single().planItemId)
        assertEquals(listOf(locked), exported().dailySummaries)
    }

    @Test fun manualEditsKeepIdentityAndReportsUseOnlySelectedWeek() = runBlocking {
        val repo = PlanRepository(db, Mutex(), { emptySet() }) {}
        val plan = repo.savePlan(WeeklyPlan(sourceKey = "", sourceLabel = "线代", weekStart = day, weekEnd = day, createdAt = 0))
        val item = repo.saveItem(PlanItem(planId = plan.id, code = "", title = "推导", tag = "数学", createdAt = 0))
        val edited = repo.saveItem(item.copy(code = "bad", title = "公式"))
        assertEquals("bad", edited.code)
        assertEquals(item.id, edited.id)
        assertTrue(plan.isManual && plan.sourceKey.startsWith("manual-"))
        val focus = session.copy(planItemId = item.id, reflection = "已推导|公式\n证明")
        val prior = focus.copy(id = "prior", dateKey = "2026-01-09")
        val report = PlanWeek(day, day, listOf(plan), listOf(edited), listOf(focus, prior),
            listOf(done), listOf(FocusPlanLink(focus.id, item.id, 901), FocusPlanLink(prior.id, item.id, 901))).report()
        assertTrue("15 / 60 min" in report && "计划外完成" in report && "刷题" in report)
        assertEquals("| 01.10 | 线代 | ${edited.code} 公式 · 15 min | 已推导\\|公式 证明 |",
            quickLine(plan, edited, focus))
    }

    @Test fun frozenV21ExportBackfillsLinksPreservesLockedSummaryAndRejectsVersionConflicts() = runBlocking {
        // Generated by the unmodified 56b3dfb BackupRepository.exportJson() with a bound session.
        val raw = requireNotNull(javaClass.getResource("/v2.1.0.json")).readText()
        assertFalse("focusPlanLinks" in raw)
        val backup = BackupValidator.parse(raw)
        assertEquals(5, backup.backupSchemaVersion)
        assertEquals("2.1.0", backup.appVersionName)
        val data = backup.data
        assertEquals(UserPreferences(), data.preferences)
        assertTrue(data.doneRecords.single().userEdited && !data.doneRecords.single().planMatchLocked)
        assertEquals(FocusPlanLink(data.focusSessions.single().id, data.planItems.single().id, 901, """["推导"]"""),
            data.focusPlanLinks.single())
        repo.importJson(raw, REPLACE_ALL)
        assertEquals(data.copy(streakShieldLogs = emptyList()), exported())
        assertEquals(83, exported().dailySummaries.single().actionScore)
        for (bad in listOf(raw.replace(""""data":{""", """"data":{"focusPlanLinks":[],"""),
            raw.replace(""""preferences":{""", """"preferences":{"dayCutoffHour":0,"""),
            raw.replace(""""doneRecords":[{""", """"doneRecords":[{"planMatchLocked":false,"""))) {
            assertTrue(runCatching { BackupValidator.parse(bad) }.isFailure)
        }
    }

    @Test fun v4RejectsInvalidLinksMirrorsCutoffsAndIntOverflow() {
        val doc = track("a", "A", "B", "C", "D", "E", "F")
        val links = doc.items.mapIndexed { i, row -> FocusPlanLink(session.id, row.id, 0, sortOrder = i) }
        val a = links[0].copy(allocatedSeconds = 900, matchedSubstepsJson = """["甲","乙"]""")
        val b = links[1].copy(allocatedSeconds = 1, matchedSubstepsJson = """["乙","丙"]""")
        val focus = session.copy(planItemId = a.planItemId, matchedSubstepsJson = """["甲","乙","丙"]""")
        val valid = sample.copy(weeklyPlans = listOf(doc.plan), planItems = doc.items, focusSessions = listOf(focus),
            focusPlanLinks = listOf(b, a) + links.drop(2).take(3))
        assertEquals(valid, BackupValidator.parse(json(valid)).data)
        fun invalid(vararg rows: FocusPlanLink) = valid.copy(focusPlanLinks = rows.toList())
        for (bad in listOf(
            invalid(), invalid(a, b, b.copy(allocatedSeconds = 0)), invalid(a, b.copy(sessionId = "unknown")),
            invalid(a, b.copy(planItemId = "unknown")), invalid(a, b.copy(sortOrder = -1)),
            invalid(a.copy(allocatedSeconds = 902), b.copy(allocatedSeconds = -1)),
            invalid(a, b.copy(matchedSubstepsJson = "[1]")), invalid(a.copy(allocatedSeconds = 899), b),
            invalid(a.copy(allocatedSeconds = Int.MAX_VALUE), b.copy(allocatedSeconds = Int.MAX_VALUE),
                links[2].copy(allocatedSeconds = 903)),
            valid.copy(focusPlanLinks = valid.focusPlanLinks + links.last()),
            valid.copy(focusSessions = listOf(focus.copy(planItemId = b.planItemId))),
            valid.copy(focusSessions = listOf(focus.copy(matchedSubstepsJson = """["甲","丙","乙"]"""))),
            valid.copy(preferences = UserPreferences(dayCutoffHour = -1)),
            valid.copy(preferences = UserPreferences(dayCutoffHour = 5)))) {
            assertTrue(runCatching { BackupValidator.parse(json(bad)) }.isFailure)
        }
    }

    @Test fun codeArbitrationUsesRemappedTracksAndRejectsIndependentCollisionsInBothDirections() = runBlocking {
        val doc = track("math", "A", "B")
        val a = doc.items.first().copy(updatedAt = 5)
        val local = empty.copy(weeklyPlans = listOf(doc.plan), planItems = listOf(a, doc.items.last()))
        val track = doc.plan.copy(id = "new", updatedAt = 3)
        fun renamed(code: String, time: Long) = empty.copy(weeklyPlans = listOf(track),
            planItems = listOf(a.copy(planId = track.id, code = code, updatedAt = time)))
        for ((code, time, expected) in listOf(Triple("Z", 4L, "A"), Triple("C", 5L, "C"), Triple("D", 6L, "D"))) {
            val remote = renamed(code, time)
            for ((first, second) in listOf(local to remote, remote to local)) {
                repo.importJson(json(first), REPLACE_ALL)
                repo.importJson(json(second), MERGE_BY_UUID)
                val merged = exported()
                assertEquals(expected, merged.planItems.single { it.id == a.id }.code)
                assertTrue(merged.planItems.all { it.planId == "new" })
                repo.importJson(json(second), MERGE_BY_UUID)
                assertEquals(merged, exported())
            }
        }
        val collision = renamed("B", 6)
        for (remote in listOf(collision, collision.copy(weeklyPlans = listOf(track.copy(sourceKey = "other"))))) {
            for ((first, second) in listOf(local to remote, remote to local)) {
                repo.importJson(json(first), REPLACE_ALL)
                val before = exported()
                assertTrue(runCatching { repo.importJson(json(second), MERGE_BY_UUID) }.exceptionOrNull() is IllegalArgumentException)
                assertEquals(before, exported())
            }
        }
    }

    @Test fun multiLinkWinnerReplacesWholeGroupAndRemapPreservesStrongestLock() = runBlocking {
        val doc = track("track", "A", "B", "C")
        val (a, b, c) = doc.items
        val first = FocusPlanLink(session.id, a.id, 400, """["甲"]""", AllocationSource.MANUAL, 2)
        val second = FocusPlanLink(session.id, b.id, 501, """["乙","甲"]""", AllocationSource.CHECKPOINT, 1)
        val combined = repo.remapLinks(listOf(first, second), mapOf(a.id to c.id, b.id to c.id)).single()
        assertEquals(FocusPlanLink(session.id, c.id, 901, """["乙","甲"]""", AllocationSource.MANUAL, 1), combined)
        val base = empty.copy(weeklyPlans = listOf(doc.plan), planItems = doc.items,
            dailySummaries = listOf(locked.copy(focusTotalSeconds = 901, actionScore = 89, scoreRulesVersion = 1)))
        val old = base.copy(focusSessions = listOf(session.copy(planItemId = c.id)),
            focusPlanLinks = listOf(FocusPlanLink(session.id, c.id, 901)))
        val latest = base.copy(focusSessions = listOf(session.copy(planItemId = b.id,
            matchedSubstepsJson = """["乙","甲"]""", updatedAt = 999999)), focusPlanLinks = listOf(second, first))
        for ((left, right) in listOf(old to latest, latest to old)) {
            repo.importJson(json(left), REPLACE_ALL)
            repo.importJson(json(right), MERGE_BY_UUID)
            val merged = exported()
            assertEquals(latest.focusPlanLinks, merged.focusPlanLinks)
            assertEquals(latest.focusSessions, merged.focusSessions)
            assertEquals(base.dailySummaries, merged.dailySummaries)
            repo.importJson(json(right), MERGE_BY_UUID)
            assertEquals(merged, exported())
        }
    }

    @Test fun extensionAlignsEditedChildrenAndOnlyKeepsWinningMachineSetInEitherDirection() = runBlocking {
        val next = "2026-01-11"
        val edited = done.copy(userEdited = true, sourceFocusId = session.id, isAiExtracted = true,
            title = "手编", difficultyLocked = true, completedAt = 42, updatedAt = 100)
        val stale = edited.copy(id = UUID.randomUUID().toString(), userEdited = false, title = "旧提取")
        val fresh = stale.copy(id = UUID.randomUUID().toString(), dateKey = next, title = "新提取")
        val old = sample.copy(doneRecords = listOf(edited, stale))
        val latest = sample.copy(focusSessions = listOf(session.copy(dateKey = next, actualSeconds = 1501, updatedAt = 999999)),
            doneRecords = listOf(fresh), dailySummaries = emptyList())
        for ((first, second) in listOf(old to latest, latest to old)) {
            repo.importJson(json(first), REPLACE_ALL)
            repo.importJson(json(second), MERGE_BY_UUID)
            val result = exported()
            assertEquals(setOf(edited.copy(dateKey = next), fresh), result.doneRecords.toSet())
            val stats = result.dailySummaries.associateBy { it.dateKey }
            assertEquals(0, stats.getValue(day).doneCount)
            assertEquals(0L, stats.getValue(day).focusTotalSeconds)
            assertEquals(2, stats.getValue(next).doneCount)
            assertEquals(1501L, stats.getValue(next).focusTotalSeconds)
            repo.importJson(json(second), MERGE_BY_UUID)
            assertEquals(result, exported())
        }
    }

    @Test fun restoredCutoffControlsBothShieldRebuildAndSnapshotName() = runBlocking {
        val early = repository(Clock.fixed(Instant.parse("2026-01-10T01:00:00Z"), ZoneOffset.UTC))
        val rows = (2..8).map { done.copy(id = UUID.randomUUID().toString(), dateKey = "2026-01-0$it") } + done
        val data = sample.copy(doneRecords = rows, preferences = UserPreferences(dayCutoffHour = 2,
            hideCompletedBlueprint = true, skipCompletedOnImport = true))
        early.importJson(json(data), REPLACE_ALL)
        assertTrue(exported().streakShieldLogs.isEmpty())
        assertEquals(data.preferences, prefs.current().copy(aiApiKey = ""))
        early.saveAutoBackup()
        assertTrue(File(directory, "auto_2026-01-09.json").exists())
        assertEquals("2026-01-09", prefs.current().lastAutoBackupDate)
        early.importJson(json(data.copy(preferences = UserPreferences())), REPLACE_ALL)
        assertEquals(listOf(log), exported().streakShieldLogs)
    }

    @Test fun skippedNewCompletionsNeverClearOldTracksAndStaleOrFailedBatchIsAtomic() = runBlocking {
        var changes = 0
        val plans = PlanRepository(db, Mutex(), { emptySet() }) { changes++ }
        val fresh = plans.preview(track("one", "A", "B"), true)
        assertTrue(fresh.noOp)
        assertEquals(2, fresh.skippedCompleted)
        plans.commit(listOf(fresh))
        assertTrue(db.plans().all().isEmpty())
        val base = track("one", "A", "B")
        plans.commit(listOf(plans.preview(base.copy(items = base.items.map { it.copy(externalStatus = PlanItemStatus.PENDING) }))))
        val original = exported()
        val emptyUpdate = plans.preview(track("one", "C", "D"), true)
        assertTrue(emptyUpdate.noOp && emptyUpdate.archive.isEmpty() && emptyUpdate.remove.isEmpty())
        plans.commit(listOf(emptyUpdate))
        assertEquals(original, exported())
        assertEquals(1, changes)
        val incoming = track("one", "A", "B", "C", "D")
        val mixed = incoming.copy(items = incoming.items.map {
            if (it.code == "D") it.copy(externalStatus = PlanItemStatus.PENDING) else it
        })
        val update = plans.preview(mixed, true)
        assertEquals(listOf("A", "B", "D"), update.effectiveItems.map { it.code })
        assertEquals(1, update.skippedCompleted)
        assertEquals(2, update.update)
        assertEquals(1, update.insert)
        val second = track("two", "E").let { it.copy(items = listOf(it.items.single().copy(externalStatus = PlanItemStatus.PENDING))) }
        val batch = listOf(update, plans.preview(second, true))
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER abort_second BEFORE INSERT ON weekly_plans
            WHEN NEW.source_key='two' BEGIN SELECT RAISE(ABORT, 'forced'); END""")
        assertTrue(runCatching { plans.commit(batch) }.isFailure)
        assertEquals(original, exported())
        assertEquals(1, changes)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER abort_second")
        plans.commit(batch)
        assertTrue(runCatching { plans.commit(batch) }.isFailure)
        val rows = db.plans().children(base.plan.id)
        assertEquals(listOf("A", "B", "D"), rows.map { it.code })
        assertEquals(original.planItems.map { it.id }.toSet(), rows.take(2).map { it.id }.toSet())
        assertTrue(rows.take(2).all { it.externalStatus == PlanItemStatus.DONE })
        plans.markDone(listOf(rows.last().id, rows.last().id))
        val completed = db.plans().children(base.plan.id)
        plans.markDone(completed.map { it.id })
        assertEquals(completed, db.plans().children(base.plan.id))
        plans.commit(listOf(plans.preview(mixed.copy(items = mixed.items.map { it.copy(externalStatus = PlanItemStatus.PENDING) }), true)))
        val reimported = db.plans().children(base.plan.id)
        assertEquals(setOf("A", "B", "D"), reimported.filter { it.externalStatus == PlanItemStatus.DONE }.map { it.code }.toSet())
        assertEquals("C", reimported.single { it.externalStatus == PlanItemStatus.PENDING }.code)
    }

    @Test fun customCodeIsUniquePerTrackAndOnlyGeneratedCodesAreHidden() = runBlocking {
        val plans = PlanRepository(db, Mutex(), { emptySet() }) {}
        val one = track("one", "M-ABC-2026")
        val two = track("two", "B")
        plans.commit(listOf(plans.preview(one), plans.preview(two)))
        val old = db.plans().children(one.plan.id).single()
        assertEquals("M-ABC-2026 · 原题", old.label)
        val auto = plans.saveItem(old.copy(code = " "))
        assertTrue(auto.isAutoCode && auto.displayCode.isEmpty() && auto.label == auto.title)
        assertFalse(auto.code in quickLine(one.plan, auto))
        assertFalse(auto.code in PlanWeek(day, day, listOf(one.plan), listOf(auto), emptyList(), emptyList()).report())
        assertEquals(auto.code, plans.saveItem(auto.copy(code = "")).code)
        assertFalse(auto.copy(code = "M-123456789").isAutoCode)
        assertTrue(auto.copy(code = "M-1234567890").isAutoCode)
        val input = PlanItem(planId = one.plan.id, code = " B ", title = "复习", tag = "数学", createdAt = 0)
        val custom = plans.saveItem(input)
        assertEquals("B", custom.code)
        assertTrue(runCatching { plans.saveItem(input.copy(id = "other")) }.isFailure)
        assertTrue(runCatching { plans.saveItem(custom.copy(code = auto.code)) }.isFailure)
        assertTrue(runCatching { plans.saveItem(custom.copy(code = "a".repeat(49))) }.isFailure)
        assertEquals(custom, db.plans().item(custom.id))
    }

    @Test fun nonPrimaryReferencesAreArchivedAndWholeTrackRemovalRenormalizesOnlyOnce() = runBlocking {
        val plans = PlanRepository(db, Mutex(), { emptySet() }) {}
        val remove = track("one", "A", "B")
        val keep = track("two", "C", "D")
        plans.commit(listOf(plans.preview(remove), plans.preview(keep)))
        val (a, b) = remove.items
        val (c, d) = keep.items
        val links = listOf(FocusPlanLink(session.id, a.id, 1, """["甲"]"""),
            FocusPlanLink(session.id, b.id, 897, """["乙"]""", sortOrder = 1),
            FocusPlanLink(session.id, c.id, 1, """["丙"]""", AllocationSource.MANUAL, 2),
            FocusPlanLink(session.id, d.id, 2, """["丁","丙"]""", AllocationSource.CHECKPOINT, 3))
        db.focusSessions().save(listOf(session.withLinks(links).copy(planMatchLocked = true, extractionStatus = ExtractionStatus.PENDING)))
        db.plans().saveLinks(links)
        db.doneRecords().save(listOf(done.copy(planItemId = b.id)))
        val preview = plans.preview(track("two", "C"))
        assertEquals(d.id, preview.archive.single().id)
        plans.commit(listOf(preview))
        assertTrue(db.plans().item(d.id)!!.isArchived)
        plans.deletePlan(remove.plan.id)
        val result = exported()
        val row = result.focusSessions.single()
        assertEquals(2L, row.revision)
        assertEquals(c.id, row.planItemId)
        assertTrue(row.planMatchLocked)
        assertEquals(ExtractionStatus.DONE, row.extractionStatus)
        assertEquals("""["丙","丁"]""", row.matchedSubstepsJson)
        assertEquals(listOf(300, 601), result.focusPlanLinks.map { it.allocatedSeconds })
        assertEquals(listOf(AllocationSource.MANUAL, AllocationSource.CHECKPOINT), result.focusPlanLinks.map { it.allocationSource })
        assertNull(result.doneRecords.single().planItemId)
        assertEquals(2L, result.doneRecords.single().revision)
        plans.deleteItem(c.id)
        assertEquals(901, exported().focusPlanLinks.single().allocatedSeconds)
        plans.deleteItem(d.id)
        val last = exported()
        assertTrue(last.focusPlanLinks.isEmpty())
        assertEquals("[]", last.focusSessions.single().matchedSubstepsJson)
        assertFalse(last.focusSessions.single().planMatchLocked)
        assertEquals(sample.dailySummaries, last.dailySummaries)
    }

    @Test fun losingMachineOnlyDayCannotRestoreStaleScoresOrChildren() = runBlocking {
        val old = sample.copy(doneRecords = listOf(done.copy(isAiExtracted = true, sourceFocusId = session.id)),
            dailySummaries = listOf(locked.copy(actionScore = 90, focusTotalSeconds = 901, doneCount = 1)))
        val moved = session.copy(dateKey = "2026-01-11", updatedAt = session.updatedAt + 1)
        repo.importJson(json(empty.copy(focusSessions = listOf(moved))), REPLACE_ALL)
        repo.importJson(json(old), MERGE_BY_UUID)
        val result = exported()
        assertTrue(result.doneRecords.isEmpty())
        val prior = result.dailySummaries.single { it.dateKey == day }
        assertEquals(0, prior.actionScore)
        assertEquals(0L, prior.focusTotalSeconds)
        assertEquals(0, prior.doneCount)
        assertEquals(locked.summaryText, prior.summaryText)
        repo.importJson(json(old), MERGE_BY_UUID)
        assertEquals(result, exported())
    }

    @Test fun mergeIntoEmptyDbPreservesUntouchedHistoricalScoresAndV1RulesVersion() = runBlocking {
        val rawV21 = requireNotNull(javaClass.classLoader!!.getResource("v2.1.0.json")).readText()
        repo.importJson(json(empty), REPLACE_ALL)
        repo.importJson(rawV21, MERGE_BY_UUID)
        val mergedV21 = exported()
        assertEquals(83, mergedV21.dailySummaries.single().actionScore)
        repo.importJson(rawV21, MERGE_BY_UUID)
        assertEquals(mergedV21, exported())

        val v1Day = "2025-11-20"
        val v1Record = done.copy(id = UUID.randomUUID().toString(), dateKey = v1Day,
            taskRawScore = 20.0, difficultyScore = 1.0, quantity = 1.0, completedAt = 100)
        val v1Focus = FocusSession(dateKey = v1Day, mode = FocusMode.COUNTDOWN, plannedSeconds = 1500,
            actualSeconds = 300, flowState = FlowState.DISTRACTED, efficiencyFactor = 0.70,
            startedAt = 1000, endedAt = 301000, updatedAt = 301000)
        val v1Summary = DailySummary(dateKey = v1Day, scoreRulesVersion = 1, actionScore = 17,
            taskRawTotal = 20.0, focusTotalSeconds = 300, focusEfficiency = 0.75, focusBaseScore = 4.0,
            doneCount = 1, summaryText = "v1历史", summarySource = SummarySource.AI_OFFLINE, updatedAt = 400000)
        val v1Backup = empty.copy(habits = listOf(habit), doneRecords = listOf(v1Record),
            focusSessions = listOf(v1Focus), dailySummaries = listOf(v1Summary))
        repo.importJson(json(empty), REPLACE_ALL)
        repo.importJson(json(v1Backup), MERGE_BY_UUID)
        val mergedV1 = exported()
        val preserved = mergedV1.dailySummaries.single { it.dateKey == v1Day }
        assertEquals(17, preserved.actionScore)
        assertEquals(1, preserved.scoreRulesVersion)
        repo.importJson(json(v1Backup), MERGE_BY_UUID)
        assertEquals(mergedV1, exported())

        val extra = done.copy(id = UUID.randomUUID().toString(), dateKey = v1Day,
            taskRawScore = 20.0, completedAt = 500, updatedAt = 500)
        repo.importJson(json(empty.copy(habits = listOf(habit), doneRecords = listOf(extra))), MERGE_BY_UUID)
        val mixed = exported().dailySummaries.single { it.dateKey == v1Day }
        assertEquals(2, mixed.doneCount)
        assertEquals(3, mixed.scoreRulesVersion)
    }
}
