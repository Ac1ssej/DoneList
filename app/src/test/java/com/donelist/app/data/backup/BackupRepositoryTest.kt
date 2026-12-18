package com.donelist.app.data.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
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
@Config(sdk = [34])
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
    private val locked = DailySummary(day, summaryText = "手写总结", summarySource = SummarySource.USER_EDITED,
        isUserLocked = true, pendingAiSuggestion = "建议", lastRecordFingerprint = "ab".repeat(16), updatedAt = 5)
    private val log = StreakShieldLog("2026-01-09", createdAt = 7)
    private val empty = BackupData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), UserPreferences())
    private val sample = BackupData(listOf(habit), listOf(done), listOf(session), listOf(locked), listOf(log), UserPreferences())
    private val directory get() = File(folder.root, "auto_backups")
    private var active = false
    private var cancellations = 0

    private fun repository(time: Clock = clock) = BackupRepository(db, prefs, folder.root, background,
        BackupImportCoordinator({ active }, { cancellations++ }), "1.0.0", time)

    private fun json(data: BackupData) = backupJson.encodeToString(Backup(1, APP_PACKAGE, "1", 1, data))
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

    @Test fun invalidBackupsNeverTouchStorage() = runBlocking {
        val text = json(sample)
        val invalid = listOf(
            "", "{", "{}", text.replace(APP_PACKAGE, "wrong"),
            text.replace("backupSchemaVersion", "missing"),
            text.replace("\"backupSchemaVersion\":1", "\"backupSchemaVersion\":\"1\""),
            text.replace("\"backupSchemaVersion\":1", "\"backupSchemaVersion\":2"),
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
}
