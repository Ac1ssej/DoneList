package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.engine.AllocationEngine
import com.donelist.app.domain.model.ExtractionStatus
import com.donelist.app.domain.model.PlanItemStatus
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlanPreview(
    val document: PlanDocument, val skipCompleted: Boolean, val original: WeeklyPlan?, val oldItems: List<PlanItem>,
    val effectiveItems: List<PlanItem>, val skippedCompleted: Int,
    val archive: List<PlanItem>, val remove: List<PlanItem>
) {
    val noOp = effectiveItems.isEmpty() && (original == null || skippedCompleted > 0)
    val update = effectiveItems.count { row -> oldItems.any { it.code == row.code } }
    val insert = effectiveItems.size - update
}

class PlanRepository(
    private val db: DoneListDatabase, private val mutex: Mutex,
    private val activeItems: suspend () -> Set<String>,
    private val extendingSession: suspend () -> String? = { null },
    private val onDataChanged: () -> Unit
) {
    private val dao = db.plans()

    val catalog = kotlinx.coroutines.flow.combine(dao.observe("0001-01-01","9999-12-31"), dao.observeItems()) { plans, items ->
        plans to items
    }

    fun week(start: String, end: String) = kotlinx.coroutines.flow.combine(
        dao.observe(start, end), dao.observeItems(), dao.sessions(start, end), dao.records(start, end), dao.observeLinks()
    ) { plans, items, sessions, records, links ->
        val ids = plans.map { it.id }.toSet()
        val sessionIds = sessions.map { it.id }.toSet()
        PlanWeek(start, end, plans, items.filter { it.planId in ids }, sessions, records,
            links.filter { it.sessionId in sessionIds })
    }

    suspend fun preview(document: PlanDocument, skipCompleted: Boolean = false) = mutex.withLock {
        db.withTransaction { diff(document, skipCompleted, activeItems()) }
    }

    private suspend fun diff(doc: PlanDocument, skipCompleted: Boolean, active: Set<String>): PlanPreview {
        val original = dao.find(doc.plan.sourceKey, doc.plan.weekStart)
        val old = original?.let { dao.children(it.id) }.orEmpty()
        val oldCodes = old.map { it.code }.toSet()
        val effective = doc.items.filterNot {
            skipCompleted && it.externalStatus == PlanItemStatus.DONE && it.code !in oldCodes
        }
        val skipped = doc.items.size - effective.size
        val codes = effective.map { it.code }.toSet()
        val missing = if (codes.isEmpty() && skipped > 0) emptyList() else old.filterNot { it.code in codes }
        val (archive, remove) = missing.partition { it.id in active || dao.referenced(it.id) }
        return PlanPreview(doc, skipCompleted, original, old, effective, skipped, archive, remove)
    }

    suspend fun commit(batch: List<PlanPreview>) = mutex.withLock {
        require(batch.isNotEmpty() && batch.distinctBy { it.document.key }.size == batch.size) { "同轨同周只能选一份" }
        val changed = db.withTransaction {
            val active = activeItems()
            check(batch.all { diff(it.document, it.skipCompleted, active) == it }) { "蓝图已变化，请核对新预览再确认" }
            batch.map { applyPreview(it) }.any { it }
        }
        if (changed) onDataChanged()
    }

    private suspend fun applyPreview(preview: PlanPreview): Boolean = with(preview) {
        if (noOp) return false
        val now = System.currentTimeMillis()
        val old = oldItems.associateBy { it.code }
        val incoming = document.plan.copy(id = original?.id ?: document.plan.id,
            createdAt = original?.createdAt ?: now, updatedAt = original?.updatedAt ?: now)
        val plan = if (original != null && incoming.copy(rawJson = original.rawJson) == original &&
            runCatching { kotlinx.serialization.json.Json.parseToJsonElement(original?.rawJson.orEmpty()) }.getOrNull() ==
                kotlinx.serialization.json.Json.parseToJsonElement(incoming.rawJson)) original else incoming
        val writes = effectiveItems.mapNotNull { row ->
            val prev = old[row.code]
            val status = if (prev?.externalStatus == PlanItemStatus.DONE) PlanItemStatus.DONE else row.externalStatus
            val item = row.copy(externalStatus = status, planId = plan.id, id = prev?.id ?: row.id,
                createdAt = prev?.createdAt ?: now, updatedAt = prev?.updatedAt ?: now)
            if (item == prev) null else item.copy(updatedAt = maxOf(now, (prev?.updatedAt ?: 0) + 1))
        } + archive.filterNot { it.isArchived }.map { it.copy(isArchived = true, updatedAt = maxOf(now, it.updatedAt + 1)) }
        if (plan != original) dao.save(listOf(plan.copy(updatedAt = maxOf(now, (original?.updatedAt ?: 0) + 1))))
        if (writes.isNotEmpty()) dao.saveItems(writes)
        if (remove.isNotEmpty()) dao.deleteItems(remove)
        plan != original || writes.isNotEmpty() || remove.isNotEmpty()
    }

    private suspend fun <T> change(block: suspend () -> T) = mutex.withLock {
        db.withTransaction { block() }.also { onDataChanged() }
    }

    suspend fun savePlan(input: WeeklyPlan): WeeklyPlan = change {
        val old = dao.plan(input.id)
        val now = System.currentTimeMillis()
        val row = if (old == null) {
            require(input.createdAt == 0L) { "轨道已删除" }
            input.copy(sourceKey = "manual-" + UUID.randomUUID().toString().take(12), isManual = true,
                createdAt = now, updatedAt = now)
        } else {
            require(old.updatedAt == input.updatedAt) { "轨道已变化，请重新打开" }
            input.copy(sourceKey = old.sourceKey, weekStart = old.weekStart, isManual = old.isManual,
                rawJson = old.rawJson, createdAt = old.createdAt, updatedAt = maxOf(now, old.updatedAt + 1))
        }
        PlanJsonParser.validate(row).also { dao.save(listOf(it)) }
    }

    suspend fun saveItem(input: PlanItem): PlanItem = change {
        val old = dao.item(input.id)
        val siblings = dao.children(old?.planId ?: input.planId)
        val code = input.code.trim().ifEmpty {
            if (old != null && old.isAutoCode) old.code else "M-" + UUID.randomUUID().toString().replace("-", "").take(12)
        }
        require(siblings.none { it.id != input.id && it.code == code }) { "同轨道编号重复" }
        val now = System.currentTimeMillis()
        val row = if (old == null) {
            require(input.createdAt == 0L && dao.plan(input.planId) != null) { "任务或轨道已删除" }
            input.copy(code = code,
                sortOrder = (siblings.maxOfOrNull { it.sortOrder } ?: -1) + 1,
                createdAt = now, updatedAt = now)
        } else {
            require(old.updatedAt == input.updatedAt && !old.isArchived) { "任务已变化，请重新打开" }
            input.copy(code = code, planId = old.planId, sortOrder = old.sortOrder,
                createdAt = old.createdAt, updatedAt = maxOf(now, old.updatedAt + 1))
        }
        require(row.tag.isNotBlank()) { "请填写标签" }
        PlanJsonParser.validate(row).also { dao.saveItems(listOf(it)) }
    }

    suspend fun markDone(ids: List<String>) = change {
        val now = System.currentTimeMillis()
        ids.distinct().forEach { dao.markDone(it, now) }
    }

    suspend fun toggle(id: String) = change {
        val row = requireNotNull(dao.item(id))
        require(!row.isArchived)
        val status = if (row.externalStatus == PlanItemStatus.DONE) PlanItemStatus.PENDING else PlanItemStatus.DONE
        dao.saveItems(listOf(row.copy(externalStatus = status, updatedAt = maxOf(System.currentTimeMillis(), row.updatedAt + 1))))
    }

    suspend fun deletePlan(id: String) = change {
        remove(dao.children(id))
        dao.delete(requireNotNull(dao.plan(id)))
    }

    suspend fun deleteItem(id: String) = change { remove(listOf(requireNotNull(dao.item(id)))) }

    private suspend fun remove(items: List<PlanItem>) {
        val now = System.currentTimeMillis()
        // A manually maintained track can exceed SQLite's bind parameter limit.
        val batches = items.map { it.id }.chunked(900)
        val affected = batches.flatMap { dao.linkedSessionIds(it) }.toSet()
        val extending = extendingSession()
        if (extending != null) {
            val active = activeItems()
            check(extending !in affected && items.none { it.id in active }) {
                "请先结束或重置当前续时后再删除关联任务"
            }
        }
        batches.forEach {
            dao.releaseLinks(it)
            dao.releaseRecords(it, now)
        }
        val days = mutableSetOf<String>()
        for (id in affected) {
            val session = requireNotNull(db.focusSessions().find(id))
            val remaining = dao.linksForSession(id)
            val seconds = AllocationEngine.distribute(session.actualSeconds, remaining.map { it.allocatedSeconds.toDouble() })
            dao.saveLinks(remaining.mapIndexed { index, link -> link.copy(allocatedSeconds = seconds[index]) })
            val status = session.extractionStatus
            val updated = session.withLinks(remaining).copy(
                planMatchLocked = remaining.isNotEmpty() && session.planMatchLocked,
                extractionStatus = if (status == ExtractionStatus.PENDING) ExtractionStatus.DONE else status,
                revision = session.revision + 1, updatedAt = maxOf(now, session.updatedAt + 1))
            db.focusSessions().save(listOf(updated))
            days += session.dateKey
        }
        dao.deleteItems(items)
        for (day in days) db.recalculateAfterLinkChange(day)
    }
}
