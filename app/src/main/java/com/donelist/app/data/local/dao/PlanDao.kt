package com.donelist.app.data.local.dao

import androidx.room.*
import com.donelist.app.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PlanDao {
    @Query("""SELECT * FROM focus_sessions WHERE date_key BETWEEN :start AND :end OR EXISTS
        (SELECT 1 FROM focus_plan_links l JOIN plan_items i ON i.id=l.plan_item_id
        JOIN weekly_plans p ON p.id=i.plan_id WHERE l.session_id=focus_sessions.id
        AND p.week_start<=:end AND p.week_end>=:start) ORDER BY started_at, id""")
    fun sessions(start: String, end: String): Flow<List<FocusSession>>
    @Query("""SELECT * FROM done_records WHERE date_key BETWEEN :start AND :end OR plan_item_id IN
        (SELECT i.id FROM plan_items i JOIN weekly_plans p ON p.id=i.plan_id
        WHERE p.week_start<=:end AND p.week_end>=:start) ORDER BY completed_at, id""")
    fun records(start: String, end: String): Flow<List<DoneRecord>>
    @Query("SELECT * FROM weekly_plans WHERE :day BETWEEN week_start AND week_end ORDER BY id")
    suspend fun covering(day: String): List<WeeklyPlan>
    @Query("SELECT coalesce(sum(allocated_seconds),0) FROM focus_plan_links WHERE plan_item_id=:id")
    suspend fun seconds(id: String): Long
    @Query("SELECT * FROM weekly_plans ORDER BY id")
    suspend fun all(): List<WeeklyPlan>
    @Query("SELECT * FROM plan_items ORDER BY id")
    suspend fun items(): List<PlanItem>
    @Query("SELECT * FROM weekly_plans WHERE week_start <= :end AND week_end >= :start ORDER BY created_at, id")
    fun observe(start: String, end: String): Flow<List<WeeklyPlan>>
    @Query("SELECT * FROM plan_items ORDER BY sort_order, id")
    fun observeItems(): Flow<List<PlanItem>>
    @Query("SELECT * FROM weekly_plans WHERE id = :id")
    suspend fun plan(id: String): WeeklyPlan?
    @Query("SELECT * FROM weekly_plans WHERE source_key = :key AND week_start = :start")
    suspend fun find(key: String, start: String): WeeklyPlan?
    @Query("SELECT * FROM plan_items WHERE id = :id")
    suspend fun item(id: String): PlanItem?
    @Query("SELECT * FROM plan_items WHERE plan_id = :id ORDER BY sort_order, id")
    suspend fun children(id: String): List<PlanItem>
    @Query("""SELECT i.* FROM plan_items i JOIN weekly_plans p ON p.id=i.plan_id
        WHERE :date BETWEEN p.week_start AND p.week_end AND i.is_archived=0
        AND (i.external_status='PENDING' OR i.id=:keepId)""")
    suspend fun candidates(date: String, keepId: String? = null): List<PlanItem>
    @Query("""SELECT EXISTS(SELECT 1 FROM focus_plan_links WHERE plan_item_id=:id)
        OR EXISTS(SELECT 1 FROM focus_sessions WHERE plan_item_id=:id)
        OR EXISTS(SELECT 1 FROM done_records WHERE plan_item_id=:id)""")
    suspend fun referenced(id: String): Boolean
    @Upsert suspend fun save(plans: List<WeeklyPlan>)
    @Upsert suspend fun saveItems(items: List<PlanItem>)
    @Delete suspend fun delete(plan: WeeklyPlan)
    @Delete suspend fun deleteItems(items: List<PlanItem>)
    @Query("DELETE FROM plan_items") suspend fun clearItems()
    @Query("DELETE FROM weekly_plans") suspend fun clearPlans()

    @Query("""UPDATE plan_items SET external_status='DONE', updated_at=max(updated_at+1,:now)
        WHERE id=:id AND is_archived=0 AND external_status!='DONE'""")
    suspend fun markDone(id: String, now: Long): Int

    @Query("SELECT * FROM focus_plan_links ORDER BY session_id, sort_order, plan_item_id")
    suspend fun links(): List<FocusPlanLink>
    @Query("SELECT * FROM focus_plan_links ORDER BY session_id, sort_order, plan_item_id")
    fun observeLinks(): Flow<List<FocusPlanLink>>
    @Query("SELECT * FROM focus_plan_links WHERE session_id=:id ORDER BY sort_order, plan_item_id")
    suspend fun linksForSession(id: String): List<FocusPlanLink>
    @Query("""SELECT CASE WHEN min(l.allocation_source = 'WEIGHTED') = 1 OR sum(l.allocated_seconds) = 0
            THEN avg(i.difficulty_anchor)
            ELSE sum(l.allocated_seconds * i.difficulty_anchor) / sum(l.allocated_seconds) END
        FROM focus_plan_links l JOIN plan_items i ON i.id = l.plan_item_id WHERE l.session_id = :id""")
    suspend fun sessionDifficulty(id: String): Double?

    @Upsert suspend fun saveLinks(links: List<FocusPlanLink>)
    @Query("DELETE FROM focus_plan_links WHERE session_id=:id")
    suspend fun deleteLinks(id: String)
    @Query("DELETE FROM focus_plan_links") suspend fun clearLinks()

    @Query("SELECT DISTINCT session_id FROM focus_plan_links WHERE plan_item_id IN (:ids)")
    suspend fun linkedSessionIds(ids: List<String>): List<String>
    @Query("DELETE FROM focus_plan_links WHERE plan_item_id IN (:ids)")
    suspend fun releaseLinks(ids: List<String>)
    @Query("""UPDATE done_records SET plan_item_id=NULL, revision=revision+1, updated_at=max(updated_at+1,:now)
        WHERE plan_item_id IN (:ids)""")
    suspend fun releaseRecords(ids: List<String>, now: Long)
}
