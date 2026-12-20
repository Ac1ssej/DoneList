package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.PlanItemStatus
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlanPreview(
    val document: PlanDocument, val original: WeeklyPlan?, val oldItems: List<PlanItem>,
    val archive: List<PlanItem>, val remove: List<PlanItem>
) {
    val update = document.items.count { row -> oldItems.any { it.code == row.code } }
    val insert = document.items.size - update
}

class PlanRepository(
    private val db: DoneListDatabase, private val mutex: Mutex,
    private val activeItem: suspend () -> String?, private val onDataChanged: () -> Unit
) {
    private val dao = db.plans()

    val catalog = kotlinx.coroutines.flow.combine(dao.observe("0001-01-01","9999-12-31"), dao.observeItems()) { plans, items ->
        plans to items
    }

    fun week(start: String, end: String) = kotlinx.coroutines.flow.combine(
        dao.observe(start, end), dao.observeItems(), dao.sessions(start, end), dao.records(start, end)
    ) { plans, items, sessions, records ->
        val ids = plans.map { it.id }.toSet()
        PlanWeek(start, end, plans, items.filter { it.planId in ids }, sessions, records)
    }

    suspend fun preview(document: PlanDocument) = mutex.withLock {
        db.withTransaction { diff(document, activeItem()) }
    }

    private suspend fun diff(doc: PlanDocument, active: String?): PlanPreview {
        val original = dao.find(doc.plan.sourceKey, doc.plan.weekStart)
        val old = original?.let { dao.children(it.id) }.orEmpty()
        val codes = doc.items.map { it.code }.toSet()
        val (archive, remove) = old.filterNot { it.code in codes }.partition { it.id == active || dao.referenced(it.id) }
        return PlanPreview(doc, original, old, archive, remove)
    }

    suspend fun commit(batch: List<PlanPreview>) = mutex.withLock {
        require(batch.isNotEmpty() && batch.distinctBy { it.document.key }.size == batch.size) { "同轨同周只能选一份" }
        val changed = db.withTransaction {
            val active = activeItem()
            check(batch.all { diff(it.document, active) == it }) { "蓝图已变化，请核对新预览再确认" }
            batch.map { applyPreview(it) }.any { it }
        }
        if (changed) onDataChanged()
    }

    private suspend fun applyPreview(preview: PlanPreview): Boolean = with(preview) {
        val now = System.currentTimeMillis()
        val old = oldItems.associateBy { it.code }
        val incoming = document.plan.copy(id = original?.id ?: document.plan.id,
            createdAt = original?.createdAt ?: now, updatedAt = original?.updatedAt ?: now)
        val plan = if (original != null && incoming.copy(rawJson = original.rawJson) == original &&
            runCatching { kotlinx.serialization.json.Json.parseToJsonElement(original?.rawJson.orEmpty()) }.getOrNull() ==
                kotlinx.serialization.json.Json.parseToJsonElement(incoming.rawJson)) original else incoming
        val writes = document.items.mapNotNull { row ->
            val prev = old[row.code]
            val item = row.copy(planId = plan.id, id = prev?.id ?: row.id, createdAt = prev?.createdAt ?: now,
                updatedAt = prev?.updatedAt ?: now)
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
        val now = System.currentTimeMillis()
        val row = if (old == null) {
            require(input.createdAt == 0L && dao.plan(input.planId) != null) { "任务或轨道已删除" }
            input.copy(code = "M-" + now.toString(36) + UUID.randomUUID().toString().take(4),
                sortOrder = (dao.children(input.planId).maxOfOrNull { it.sortOrder } ?: -1) + 1,
                createdAt = now, updatedAt = now)
        } else {
            require(old.updatedAt == input.updatedAt && !old.isArchived) { "任务已变化，请重新打开" }
            input.copy(code = old.code, planId = old.planId, sortOrder = old.sortOrder,
                createdAt = old.createdAt, updatedAt = maxOf(now, old.updatedAt + 1))
        }
        require(row.tag.isNotBlank()) { "请填写标签" }
        PlanJsonParser.validate(row).also { dao.saveItems(listOf(it)) }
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
        items.forEach {
            dao.releaseSessions(it.id, now)
            dao.releaseRecords(it.id, now)
        }
        dao.deleteItems(items)
    }
}
