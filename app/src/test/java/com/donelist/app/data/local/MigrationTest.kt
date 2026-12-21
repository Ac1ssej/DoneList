package com.donelist.app.data.local

import android.app.Application
import androidx.room.Room
import com.donelist.app.domain.model.FocusMode
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class MigrationTest {
    @Test fun nativeV1DatabaseOpensWithAllRowsAndHistoricalScoresIntact() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "upgrade.db"
        createDatabase(name, 1) { sql ->
            sql.execSQL("""INSERT INTO habits VALUES
                ('h','已归档','学习','QUANTIFIABLE','题',1,1,0,'',NULL,'emerald',1,1,1,2)""")
            sql.execSQL("""INSERT INTO done_records VALUES
                ('a','2026-01-10','h','刷题','','','QUANTIFIABLE',1,'题',1,NULL,1,0,'HABIT_DEFAULT','',20,1,1,2),
                ('b','2026-01-10','missing','复盘','','','QUANTIFIABLE',1,'次',1,NULL,1,0,'HABIT_DEFAULT','',20,1,2,2)""")
            sql.execSQL("""INSERT INTO focus_sessions VALUES
                ('f','2026-01-10','POMODORO','数学',1500,901,1,2,'STEADY',0.9,0,901000,901001)""")
            sql.execSQL("""INSERT INTO daily_summaries VALUES
                ('2026-01-10',1,87,40,901,0.95,3.2,2,'旧正文','USER_EDITED',1,NULL,'',42)""")
            sql.execSQL("INSERT INTO streak_shield_logs VALUES ('2026-01-09',1,3)")
        }
        val db = Room.databaseBuilder(context, DoneListDatabase::class.java, name).allowMainThreadQueries()
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build()
        try {
            assertEquals(4, db.openHelper.writableDatabase.version)
            assertTrue(db.plans().links().isEmpty())
            assertTrue(db.habits().all().single().isArchived)
            val records = db.doneRecords().all()
            assertEquals(listOf("已归档", ""), records.map { it.tag })
            assertTrue(records.all { it.sourceFocusId == null && !it.isAiExtracted && !it.userEdited })
            val row = db.focusSessions().all().single()
            assertEquals(FocusMode.COUNTDOWN, row.mode)
            assertEquals(901, row.actualSeconds)
            assertEquals(0.9, row.efficiencyFactor, 0.0)
            assertEquals(1.0, row.aiIntensity, 0.0)
            assertEquals(1L, row.revision)
            assertEquals("TIMER", row.source.name)
            assertEquals("NONE", row.extractionStatus.name)
            val old = db.dailySummaries().all().single()
            assertEquals(1, old.scoreRulesVersion)
            assertEquals(87, old.actionScore)
            assertEquals(0.95, old.focusEfficiency, 0.0)
            assertEquals("旧正文", old.summaryText)
            assertEquals(42L, old.updatedAt)
            assertEquals("2026-01-09", db.shieldLogs().all().single().dateKey)
            assertTrue(db.tags().all().isEmpty() && db.landmarks().all().isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun nativeV2SchemaRetainsLocksAndScores() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "v2.db"
        createDatabase(name, 2) { sql ->
            sql.execSQL("""INSERT INTO focus_sessions VALUES
                ('f','2026-01-10','COUNTDOWN','数学',1500,901,1,2,'STEADY',0.9,0,901000,901001,
                 '推导',1.2,'独立',1,'TIMER','DONE',5)""")
            sql.execSQL("""INSERT INTO done_records VALUES
                ('a','2026-01-10',NULL,'题目','','','QUANTIFIABLE',1,'题',1,NULL,1,0,'HABIT_DEFAULT','',20,1,1,2,'数学','f',1,1)""")
            sql.execSQL("""INSERT INTO daily_summaries VALUES
                ('2026-01-10',1,87,40,901,0.95,3.2,1,'旧正文','USER_EDITED',1,NULL,'',42)""")
            sql.execSQL("INSERT INTO hidden_tags VALUES ('数学', 8)")
            sql.execSQL("INSERT INTO unlocked_landmarks VALUES ('camp_start',1,0,0,0)")
        }
        val db = Room.databaseBuilder(context, DoneListDatabase::class.java, name).allowMainThreadQueries()
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4).build()
        try {
            val focus = db.focusSessions().all().single()
            assertTrue(focus.intensityLocked && focus.revision == 5L && !focus.planMatchLocked)
            assertNull(focus.planItemId)
            val record = db.doneRecords().all().single()
            assertTrue(record.userEdited && record.sourceFocusId == focus.id)
            assertEquals("[]", record.matchedSubstepsJson)
            assertEquals(87, db.dailySummaries().all().single().actionScore)
            assertEquals("数学", db.tags().all().single().tag)
            assertEquals("camp_start", db.landmarks().all().single().nodeId)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun createDatabase(name: String, version: Int, populate: (android.database.sqlite.SQLiteDatabase) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val schema = File("schemas/${DoneListDatabase::class.java.name}/$version.json")
        val database = Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database").jsonObject
        context.openOrCreateDatabase(name, 0, null).use { sql ->
            for (table in database.getValue("entities").jsonArray.map { it.jsonObject }) {
                val tableName = table.getValue("tableName").jsonPrimitive.content
                fun create(definition: JsonObject) = sql.execSQL(definition.getValue("createSql")
                    .jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                create(table)
                table["indices"]?.jsonArray?.forEach { create(it.jsonObject) }
            }
            database.getValue("setupQueries").jsonArray.forEach { sql.execSQL(it.jsonPrimitive.content) }
            sql.version = version
            populate(sql)
        }
    }

    @Test fun nativeV3BackfillsOnlyBoundSessionsWithoutTouchingHistory() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "v3.db"
        createDatabase(name, 3) { sql ->
            sql.execSQL("""INSERT INTO weekly_plans(id,source_key,source_label,week_start,week_end,created_at,updated_at)
                VALUES('p','s','数学','2026-01-10','2026-01-10',1,2)""")
            sql.execSQL("""INSERT INTO plan_items(id,plan_id,code,title,created_at,updated_at)
                VALUES('i','p','A','积分',1,2)""")
            sql.execSQL("""INSERT INTO focus_sessions VALUES
                ('f','2026-01-10','COUNTDOWN','数学',1500,901,1,2,'STEADY',0.9,0,901000,901001,
                 '推导',1.2,'独立',1,'TIMER','DONE',5,'i','["积分"]',1),
                ('g','2026-01-10','STOPWATCH','',0,60,0,0,'STEADY',1,1,60001,60001,
                 '',1,'',0,'TIMER','NONE',1,NULL,'[]',0)""")
            sql.execSQL("""INSERT INTO done_records VALUES
                ('a','2026-01-10',NULL,'题目','','','QUANTIFIABLE',1,'题',1,NULL,1,0,'HABIT_DEFAULT','',20,1,1,2,
                 '数学','f',1,1,'i','["积分"]')""")
            sql.execSQL("""INSERT INTO daily_summaries VALUES
                ('2026-01-10',1,87,40,961,0.95,3.2,1,'旧正文','USER_EDITED',1,NULL,'',42)""")
        }
        val db = Room.databaseBuilder(context, DoneListDatabase::class.java, name).allowMainThreadQueries()
            .addMigrations(MIGRATION_3_4).build()
        try {
            assertEquals(4, db.openHelper.writableDatabase.version)
            assertEquals(com.donelist.app.data.local.entity.FocusPlanLink("f", "i", 901, """["积分"]"""),
                db.plans().links().single())
            assertFalse(db.doneRecords().all().single().planMatchLocked)
            assertTrue(db.focusSessions().find("f")!!.planMatchLocked)
            assertNull(db.focusSessions().find("g")!!.planItemId)
            val history = db.dailySummaries().all().single()
            assertEquals(87, history.actionScore)
            assertEquals(1, history.scoreRulesVersion)
            assertEquals(0.95, history.focusEfficiency, 0.0)
            assertEquals(42L, history.updatedAt)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
