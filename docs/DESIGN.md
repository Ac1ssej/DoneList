# DoneList v2.2 详细技术与产品设计文档（DESIGN.md）

> **版本与状态**：`v2.2.0`（`versionCode = 4`）**已定稿**（已完整整合程序员 Astra high 只读审核全部 7 项 🔴 阻塞性风险、8 项 🟠 重要细节与 5 项 🟡 建议）  
> **演进基线**：基于已发布的 `v2.1.0`（commit `56b3dfb`）增量升级；**强制保障 `v1.0.0`、`v2.0.0`、`v2.1.0` 本地数据库及 JSON 备份 100% 无损继承**。  
> **开发基线约束**：本文档为 v2.2 编码、分阶段验收与双路全局验收的唯一基线；严禁擅自扩充未约定功能或引入多余抽象。

---

## 1. v2.2 产品升级范围与严格边界

### 1.1 已确认的升级清单
1. **统一「已完成 / 未完成」状态与减噪管理**：
   - 合并「外部已完成」与「内部已完成」为统一完成态（UI、速记行、战报全面去除“外部”字样）；
   - 导入页新增持久化开关 **`不导入已完成任务`**（仅跳过本地尚不存在的新增已完成项，绝不误删/误归档本地已追踪项）；
   - 重导已有轨道时，**单向保留本地已勾选的「已完成」状态**，避免外部旧文件冲回未完成；
   - 蓝图任务卡左侧增加轻圆圈一键勾选（隐藏态下带 `撤销` Snackbar）；专注后心得整理卡支持一键勾选本次挂靠的未完成项；
   - 蓝图页筛选栏增加持久化切换 **`隐藏已完成 (N)` / `显示已完成 (N)`**，保留顶部统计与底部展开入口，兼顾清爽界面与成就感。
2. **轨道与分组一键折叠**：
   - 蓝图页每个轨道头整行可点击折叠/展开（折叠态显示精简完成数与累计小时数），多轨（`>= 2`）时顶部提供「全部折叠 / 全部展开」；
   - 轨道内科目/专题分组头同步支持点击折叠/展开；周标题点击可一键回到本周。
3. **清理手建任务的机器码编号（`M-mxwtsoby42d8`）**：
   - 手动任务「短编号」改为选填；留空则内部生成隐藏唯一键，UI 与导出仅展示纯净标题；
   - 数据层统一按正则 **`^M-[a-z0-9]{10,}$`** 识别机器码并自动隐藏（不误伤 `M-ABC-2026` 等人工编号），编辑页支持自定义修改短编号（对导入轨附一行提示说明改号会影响旧文件匹配）。
4. **一段专注支持多计划项挂靠（最多 5 项）+ 总量严格守恒 + 精准时间分配**：
   - 新增多对多关联表 `focus_plan_links`，任意有链接专注严格满足 `Σ allocated_seconds == session.actual_seconds`（本周总专注按 `session_id` 去重绝不双算，单段防刷分上限 `48.0` 保持不变）；
   - **保护等级序**：**`MANUAL > CHECKPOINT > AI > WEIGHTED`**（高保护等级不被低等级异步覆写）：
     1. **手动微调锁定（`MANUAL`）**：专注卡片可展开 `±5m` 微调并锁定；
     2. **运行中一键切任务打点（`CHECKPOINT`）**：计时不停，轻点「切任务」记录真实精确秒数，并可选顺手标记上一项完成；未归属前缀单独按预估比例分摊，绝不误归给新切换项；
     3. **写心得后 AI 语义校准（`AI`）**：在线 DeepSeek / 离线解析识别心得时间与主次比例，每条提取 `DoneRecord` 精准归属到各自对应计划项并只继承该项子步骤；
     4. **默认零操作分摊（`WEIGHTED`）**：按各项剩余预估时长比例以最大余数法自动分摊。
   - **倒计时「心流续时 +10m / +15m」**：倒计时到期落盘后，在心得整理卡开放无缝续时，复用同一 `sessionId`、保留原链接基线与来源，仅对新增秒数执行本轮分配；事务条件更新保证崩溃重放幂等，续时中途重置不丢失原专注。
5. **熬夜模式（自定义日切时间 `00:00 / 01:00 / 02:00 / 03:00 / 04:00`）**：
   - 全应用统一使用 `LogicalDay` 逻辑日函数（今日页、顶栏熬夜提示、微件与后台切日刷新、实时专注、补录专注、随手记、解锁地标快照、蓝图周视图、护盾与自动备份）；
   - 数据库保留真实物理 Unix 时间戳，`ORDER BY started_at ASC` 天然正序；跨日时段统一标注 `前日 ` / `次日 ` 前缀；修改日切时间**绝不回溯改写历史 `dateKey` 与历史得分**。
6. **「此刻精力帮我选」**：
   - 蓝图页新增 `帮我选` 轻面板：选择此刻精力（`清醒攻坚 / 平稳推进 / 疲惫收尾`，熬夜窗口自动预选疲惫收尾）与可选可用时长，按确定性评分推荐 1～3 项本周未完成任务（疲惫态严格过滤高脑力项，允许返回空推荐）。
7. **「本周战果画卷」**：
   - 蓝图页提供本地渲染的「本周战果」总览面板（完成项数、按轨道着色的专注时间占比条、周均行动力与周内动量峰值、本周最硬核突破 Top 1、已完成清单节选），支持 `IS_PENDING` 原子保存高清 PNG 长图至相册（API 29+ 零存储权限弹窗），并保留文字战报一键复制。
8. **4 项 V2.1 源码隐患同步修复**：
   - 修复 `Editors.kt` 随手记在熬夜窗口拼错时间戳为 24 小时前的问题，并为随手记补上可选计划项挂靠与 `plan_match_locked` 防 AI 覆盖保护；
   - 修复 `FocusScreen.kt` 二次从蓝图点「去专注」更换任务时 `prefill` 不刷新的滞留问题；
   - 「今日」页 `RecordCard` 补显关联蓝图任务标签；
   - 同步更新 `app/src/main/assets/plan-prompt.txt` 伴生提示词。

### 1.2 明确不做的范围与工具链基线
- 严禁私自扩增未约定功能（不做战报估时校准倍率、不做未完顺延下周、不做考前扫雷本）；
- 不新增任何第三方依赖库，维持 `compileSdk = 34`, `targetSdk = 34`, `minSdk = 29`, JDK 21 / `JvmTarget.JVM_17`, Room `2.7.0`, Compose BOM `2025.01.01`, `com.donelist.app` 与固定发布签名证书；
- `app/build.gradle.kts` 升级为 `versionCode = 4`、`versionName = "2.2.0"`。

---

## 2. 数据库演进与迁移（Room `v3 → v4` + DataStore）

### 2.1 迁移铁律
- `DoneListDatabase` 升级为 **`version = 4`**, `exportSchema = true`（保留 `1.json`、`2.json`、`3.json`，导出 `4.json` 纳入 Git）；
- 严禁使用 `fallbackToDestructiveMigration()`；`AppContainer` 注册 `.addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)`；
- 延续无 SQLite `FOREIGN KEY` 约束风格，由仓储事务与 `BackupValidator` 严格保障引用完整性。

### 2.2 `MIGRATION_3_4` 精确 SQL 与 Entity 契约

#### 1. 新增枚举（`domain/model/Types.kt`）
```kotlin
@Serializable enum class AllocationSource { WEIGHTED, AI, CHECKPOINT, MANUAL }
```
> 枚举声明序即保护等级序（`ordinal` 越高保护等级越高：`MANUAL > CHECKPOINT > AI > WEIGHTED`）。

#### 2. 新增表 10：`focus_plan_links`
```sql
CREATE TABLE IF NOT EXISTS focus_plan_links (
    session_id TEXT NOT NULL,
    plan_item_id TEXT NOT NULL,
    allocated_seconds INTEGER NOT NULL,
    matched_substeps_json TEXT NOT NULL DEFAULT '[]',
    allocation_source TEXT NOT NULL DEFAULT 'WEIGHTED',
    sort_order INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (session_id, plan_item_id)
);
CREATE INDEX IF NOT EXISTS idx_focus_plan_links_item ON focus_plan_links(plan_item_id);
```
Entity 注解契约：
```kotlin
@Serializable
@Entity(
    tableName = "focus_plan_links",
    primaryKeys = ["session_id", "plan_item_id"],
    indices = [Index("plan_item_id", name = "idx_focus_plan_links_item")]
)
data class FocusPlanLink(
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "plan_item_id") val planItemId: String,
    @ColumnInfo(name = "allocated_seconds") val allocatedSeconds: Int,
    @ColumnInfo(name = "matched_substeps_json", defaultValue = "'[]'") val matchedSubstepsJson: String = "[]",
    @ColumnInfo(name = "allocation_source", defaultValue = "'WEIGHTED'") val allocationSource: AllocationSource = AllocationSource.WEIGHTED,
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0
)
```

#### 3. `done_records` 新增列（随手记显式挂靠防 AI 覆盖保护）
| 列名 | SQL 定义与默认值 | `@ColumnInfo(defaultValue)` | 语义 |
| :--- | :--- | :--- | :--- |
| `plan_match_locked` | `INTEGER NOT NULL DEFAULT 0` | `"0"` | 独立随手记显式挂靠或显式选择“不挂靠”后置 `1`，阻止异步 AI/重评覆盖 |

```sql
ALTER TABLE done_records ADD COLUMN plan_match_locked INTEGER NOT NULL DEFAULT 0;
```

#### 4. 存量单挂靠数据无损回填 SQL
```sql
INSERT OR IGNORE INTO focus_plan_links (
    session_id, plan_item_id, allocated_seconds, matched_substeps_json, allocation_source, sort_order
)
SELECT id, plan_item_id, actual_seconds, matched_substeps_json, 'WEIGHTED', 0
FROM focus_sessions
WHERE plan_item_id IS NOT NULL;
```
- **镜像一致性不变量（从 M1 起全路径强制维护！）**：
  - `focus_plan_links` 为专注↔计划关联及耗时分摊的**唯一真相来源**（每段专注 `0..5` 行；有链接时使用 `Long` 累加满足 `sum(allocated_seconds) == session.actual_seconds` 且每项 `allocated_seconds >= 0`）；
  - 每次写入/变更某 `session` 的链接集合时，在同一 Room 事务内同步维护 `focus_sessions.plan_item_id`（取 `minWith(compareBy(sortOrder, planItemId))` 的主项，空集合置 `NULL`）及 `focus_sessions.matched_substeps_json`（按链接 `sort_order, plan_item_id` 顺序去重并集）；
  - `plan_items` 既有列 `external_status` 保持列名不变，业务与界面统一按「已完成 / 未完成」语义呈现；
  - `MIGRATION_3_4` **绝不修改**任何历史 `daily_summaries` 得分、效率或 `score_rules_version`。

### 2.3 DataStore 扩展（100% 向后兼容旧 JSON）
1. **`UserPreferences`** 新增带默认值字段（`ignoreUnknownKeys = true`）：
   - `val dayCutoffHour: Int = 0`（范围 `0..4`，`0` 为标准零点，`1..4` 为次日凌晨对应整点）
   - `val hideCompletedBlueprint: Boolean = false`
   - `val skipCompletedOnImport: Boolean = false`
2. **`ActiveFocus`** 新增带默认值字段：
   - `@Serializable data class FocusCheckpoint(val planItemId: String, val seconds: Int)`
   - `val planItemIds: List<String> = emptyList()`
   - `val currentSegmentItemId: String? = null`
   - `val currentSegmentStartElapsedSec: Int = 0`
   - `val checkpoints: List<FocusCheckpoint> = emptyList()`
   - `val switchedInSession: Boolean = false`（仅由 `switchCheckpoint` 置 `true`，严禁靠链接数量推断打点来源）
   - `val extendingExisting: Boolean = false`
   - `val baseActualSeconds: Int = 0`（续时前已提交基线秒数）
   - `val baseRevision: Long = 0`（续时前已提交基线修订号）
   - `val baseLinks: List<FocusPlanLink> = emptyList()`（续时前原链接秒数与 `allocationSource` 快照）
   - **旧版单项会话升级兼容**：`ActiveFocusStore` 读取 JSON 后若检测到 `planItemId != null && planItemIds.isEmpty()`，自动补全 `planItemIds = listOf(planItemId)`, `currentSegmentItemId = planItemId`, `currentSegmentStartElapsedSec = 0`，确保升级后的首次切任务不丢失升级前计时！
   - **`ActiveFocus.referencedPlanItemIds()`**：统一返回 `(planItemIds + listOfNotNull(planItemId, currentSegmentItemId) + checkpoints.map { it.planItemId } + baseLinks.map { it.planItemId }).toSet()`，作为 `AppContainer` 传给 `PlanRepository` 的 `activeItems` 集合！

---

## 3. 核心业务引擎设计

### 3.1 熬夜模式：`LogicalDay`（全应用唯一逻辑日真相）
新增纯函数工具 `domain/engine/LogicalDay.kt`：
- `of(instant: Instant, cutoffHour: Int, zone: ZoneId = ZoneId.systemDefault()): LocalDate`：
  `instant.atZone(zone).minusHours(cutoffHour.coerceIn(0, 4).toLong()).toLocalDate()`
- `today(cutoffHour: Int, clock: Clock = Clock.systemDefaultZone()): LocalDate`
- `isLateNight(instant: Instant, cutoffHour: Int, zone: ZoneId = ZoneId.systemDefault()): Boolean`：
  `cutoffHour > 0 && instant.atZone(zone).hour < cutoffHour`
- `nextTransitionDelayMs(cutoffHour: Int, clock: Clock = Clock.systemDefaultZone()): Long`：
  计算距离下一次**午夜 `00:00` 或日切点 `cutoffHour:00`**（取更早者，含 500ms 缓冲）的毫秒数，保证午夜及时亮起「熬夜中」标识、日切点准时切换 `today`！
- `resolveManualWindow(logicalDate: LocalDate, startTime: LocalTime, endTime: LocalTime, cutoffHour: Int, zone: ZoneId = ZoneId.systemDefault()): Pair<ZonedDateTime, ZonedDateTime>`（UI 与 `FocusRepository.addManualSession` 唯一共用！）：
  - 若 `cutoffHour > 0 && endTime.hour < cutoffHour` → `actualEndDate = logicalDate.plusDays(1)`；否则 `actualEndDate = logicalDate`；
  - `actualStartDate = if (endTime < startTime) actualEndDate.minusDays(1) else actualEndDate`；
  - 返回 `actualStartDate.atTime(startTime).atZone(zone)` 与 `actualEndDate.atTime(endTime).atZone(zone)`。
- `formatTimeRange(dateKey: String, startedAt: Long, endedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String` & `formatInstantTime(dateKey: String, epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String`：
  - 将时间戳所在自然日与 `LocalDate.parse(dateKey)` 比较：`+1` 天加前缀 `次日 `、`-1` 天加前缀 `前日 `（例如零点日切下补录 `23:30–00:45` 记入次日时展示 `前日 23:30–00:45`；熬夜模式凌晨 `00:15–01:20` 记入前日时展示 `次日 00:15–01:20`），起止同为 `次日` 时不重复前缀（`次日 00:15–01:20`）。
- **全链路接入点（零遗漏）**：
  1. `MainActivity`、`DoneListApp`（响应偏好变更、系统时间/时区/日期广播、前台恢复及 `nextTransitionDelayMs` 定时）、`DoneListWidget`、`AppContainer.refreshWidget()`；
  2. **App 关闭后的微件切日刷新**：在 `AppContainer` 中复用轻量 `AlarmManager` 闹钟 + `DayCutoffReceiver`（声明在 `AndroidManifest.xml`，接收后调用 `container.refreshWidget()` 并重排下一次日切闹钟；允许非精确闹钟在系统 Doze 下数分钟延迟，零后台耗电、零新增依赖）；
  3. `FocusRepository.change`：`dateKey = LogicalDay.of(Instant.ofEpochMilli(end), cutoffHour()).toString()`；
  4. `FocusRepository.addManualSession` & `ManualSessionSheet`：共用 `LogicalDay.resolveManualWindow`，校验 `endDate <= LogicalDay.today(cutoffHour)`、`start >= 0 && end <= now && end - start in 60_000L..28_800_000L`；
  5. `Editors.kt` 随手记：若 `day == logicalToday.toString()` → `completedAt = System.currentTimeMillis()`；若补记历史日 → 使用 `LocalDate.parse(day).atTime(12, 0)`（不超过 `now`）；
  6. `DoneRepository.unlockLandmark()`：改用 `LogicalDay.today(cutoffHour)`；
  7. `BackupRepository`：自动快照名及 `StreakEngine.calculate` 使用 `LogicalDay.today(cutoffHour, clock)`；**导入 `importJson` 重建护盾时必须显式传入即将恢复的 `data.preferences.dayCutoffHour`**（而非读取恢复前的旧偏好）；
  8. **修改日切时间绝不回溯改写任何历史 `dateKey` 与 `daily_summaries`**。

### 3.2 多计划项分摊引擎：`AllocationEngine`
新增纯函数引擎 `domain/engine/AllocationEngine.kt`：
- **防溢出最大余数法整数分配** `distribute(totalSeconds: Int, weights: List<Double>): List<Int>`：
  - 先取所有有限正权重的最大值 `maxW` 做缩放归一 `w / maxW`（复用 `ActionScoreEngine` 同款防大浮点求和溢出写法），若无有效正权重则退化为等权；
  - 保证全部输出 `>= 0` 且 `sum == totalSeconds`（余数按小数部分降序、同余按索引升序补足，完全确定幂等）。
- **默认剩余预估时长加权** `weightedByRemaining(totalSeconds: Int, items: List<PlanItem>, focusedSeconds: Map<String, Long>): List<Int>`：
  - 每项权重 `w_i = max(300.0, (item.estimatedMinutes * 60L - (focusedSeconds[item.id] ?: 0L)).toDouble())`；若全部已超预算，直接按 `estimatedMinutes.toDouble()` 加权。
- **运行中精确切任务结算（解决前缀误分配与死锁！）**：
  - `FocusRepository.start(..., planItemIds: List<String> = emptyList(), planMatchLocked: Boolean = false)`（去重上限 5 项）：
    - `planItemIds.size == 1` → 初始化 `currentSegmentItemId = planItemIds.first()`, `currentSegmentStartElapsedSec = 0`；
    - `planItemIds.size >= 2` → 初始化 `currentSegmentItemId = null`, `currentSegmentStartElapsedSec = 0`（等待自然结束走 `WEIGHTED → AI`，或用户主动点切任务进入打点）。
  - `FocusRepository.switchCheckpoint(nextPlanItemId: String, markPreviousDone: Boolean = false): Boolean`：
    - 持共享 `mutex.withLock`：
      1. 读取 `timer = store.current()`，必须为 `Phase.FOCUS`；先检查是否已到期（`plannedSeconds > 0 && elapsedSec >= plannedSeconds`），若已到期直接交由结算逻辑结束计时并返回 `false`；
      2. 若 `nextPlanItemId == timer.currentSegmentItemId` 直接返回 `false`；
      3. 校验 `db.plans().item(nextPlanItemId)?.isArchived == false`；校验合并去重后的总任务数 `<= 5`（超过返回错误提示）；
      4. 计算 `elapsedSec = (timer.elapsedMs(now) / 1000).toInt()`（暂停态下 `elapsedMs` 冻结，不额外累加秒数），计算 `delta = (elapsedSec - timer.currentSegmentStartElapsedSec).coerceAtLeast(0)`；
      5. 若 `timer.currentSegmentItemId != null && delta > 0`，将 `(previousId, delta)` 累加合并进 `checkpoints`；
      6. 更新 `ActiveFocus`：`currentSegmentItemId = nextPlanItemId`, `currentSegmentStartElapsedSec = elapsedSec`, `planItemIds = (timer.planItemIds + nextPlanItemId).distinct()`, `planMatchLocked = true`, `switchedInSession = true`，**先持久化 `store.save(updated)`**；
      7. 若 `markPreviousDone && previousId != null`：**严禁调用会重入 `mutex` 的 `PlanRepository.markDone()`！** 在同锁内直接调用幂等 DAO `db.plans().markDone(previousId, now.wall)`（若该步失败不影响已切换成功的计时，仅记录/返回提示），成功后触发 `onDataChanged()`。
  - **结算算法 `AllocationEngine.settleTimer(...)`（纯函数，易于完备单测！）**：
    - 输入：`totalSeconds`（本轮待分配秒数：普通专注为 `actualSeconds`，续时为 `addedSeconds`）、`validIds`（过滤计时期间已被删除的项）、`rawCheckpoints`（含闭环后的末段）、`switchedInSession`、`itemsById`、`focusedSeconds`；
    - 过滤 `rawCheckpoints` 只保留 `planItemId in validIds` 并按 `planItemId` 聚合秒数 `cp[id]`；
    - 计算精确打点总秒数 `cpSum = cp.values.sum().coerceAtMost(totalSeconds)` 与 **未归属余量** `unassigned = (totalSeconds - cpSum).coerceAtLeast(0)`（覆盖预选多项后的未指定前缀、或某打点项被删后空出的秒数）；
    - 若 `cpSum > totalSeconds`（极端系统时钟回跳边界），按 `cp` 比例 `distribute(totalSeconds, ...)`；
    - 否则：每项保留精确 `cp[id]`，**仅把 `unassigned` 单独按 `weightedByRemaining` 分摊给全部 `validIds`**，各项最终秒数 = `cp[id] + unassignedShare[id]`（总和严格等于 `totalSeconds`，绝不会把 40 分钟未指定前缀误归给后切换的 10 分钟项 B！）；
    - `allocationSource`：当 `switchedInSession && cpSum > 0` 且某项获得真实打点时标记 `CHECKPOINT`（全段纯打点为 `CHECKPOINT`；若无打点则 `WEIGHTED`）。
- **手动微调锁定（并发防旧覆盖）**：
  - `FocusRepository.updateAllocations(sessionId: String, expectedRevision: Long, allocations: Map<String, Int>): Boolean`：
    - 持 `mutex`；若该 `sessionId` 正处于 `extendingExisting` 活跃续时则拒绝；
    - 事务内校验 `current.revision == expectedRevision`、键集与当前链接完全一致、全值 `>= 0` 且 `Long` 总和 `== current.actualSeconds.toLong()`；
    - 更新 `focus_plan_links` 全部置 `allocation_source = MANUAL`，递增 `session.revision + 1`、`updatedAt`，收敛遗留 `PENDING → DONE`；同步镜像列；触发 `onDataChanged()`（不改历史分）。
- **多选重绑**：
  - `FocusRepository.bindPlanItems(sessionId: String, planItemIds: List<String>): Boolean`（空列表 = 显式不挂靠，上限 5 项去重）：
    - 持 `mutex`；若该 `sessionId` 正处于 `extendingExisting` 活跃续时则拒绝；
    - 事务内校验全部 ID 存在且未归档；按 `weightedByRemaining` 生成新 `focus_plan_links`（空列表则清空链接）；
    - 更新 `focus_sessions.plan_item_id = firstOrNull()`, `matched_substeps_json = "[]"`, `plan_match_locked = true`, `revision + 1`, `updatedAt`, 收敛 `PENDING → DONE`；
    - 同步清理未手编提取子项（`source_focus_id = sessionId AND is_ai_extracted = 1 AND user_edited = 0`）中已不在新集合内的 `plan_item_id`（归一至新主项或 `NULL`）；
    - 触发总结刷新与 `onDataChanged()`（不改历史分）。

### 3.3 倒计时「心流续时 +10m / +15m」（基线冻结 + 崩溃重放幂等）
- `FocusRepository.extendSession(sessionId: String, extraMinutes: Int): Boolean`：
  - 校验 `extraMinutes in 1..120`；
  - 持 `mutex`：要求 `store.current() == null`；读取 `session` 与 `links = db.plans().linksForSession(sessionId)`；
  - 校验 `session.source == FocusSource.TIMER && session.mode == FocusMode.COUNTDOWN && session.actualSeconds + extraMinutes * 60 <= 28800`；
  - 取 `now = clock()`，构造 `ActiveFocus`：
    - 复用 `sessionId = session.id`, `startedAtWallMs = session.startedAt`, `pauseCount = session.pauseCount`, `resetCount = session.resetCount`, `breakAfterFocus = lastBreakAfterFocus`；
    - **重新锚定本次计时**：`accumulatedSeconds = session.actualSeconds`, `partialMs = 0`, `anchorElapsedMs = now.elapsed`, `anchorWallMs = now.wall`, `bootCount = now.boot`, `plannedSeconds = session.actualSeconds + extraMinutes * 60`, `isRunning = true`；
    - **冻结续时基线**：`extendingExisting = true`, `baseActualSeconds = session.actualSeconds`, `baseRevision = session.revision`, `baseLinks = links`, `planItemIds = links.map { it.planItemId }`, `checkpoints = emptyList()`, `switchedInSession = false`, `currentSegmentItemId = if (links.size == 1) links.first().planItemId else null`, `currentSegmentStartElapsedSec = session.actualSeconds`, `planMatchLocked = session.planMatchLocked`；
  - 清空 `rating` 与 `offerBreak`，持久化 `ActiveFocus` 并调用 `onTimer(timer, true)`（启动闹钟与前台服务）。
- **续时结算规则（事务条件更新 + 保留基线来源！）**：
  - 到期使用 `expectedEndWallMs`，提前结束要求本轮已至少经过 `>= 1` 秒（或总秒数 `> baseActualSeconds`）；
  - 事务内读取 `current = db.focusSessions().find(timer.sessionId)`：
    - 若 `current == null` 或 `current.revision != timer.baseRevision || current.actualSeconds != timer.baseActualSeconds`：**视为本轮已提交（崩溃重放）或已失效**，不做任何 DB 写，外层仍清理 `ActiveFocusStore` 与计时服务！
    - 否则：计算 `addedSeconds = (totalSeconds - timer.baseActualSeconds).coerceAtLeast(0)`；
    - 过滤 `validBaseLinks = timer.baseLinks.filter { db.plans().item(it.planItemId) != null }`（若有旧基线项在续时期间被删，将剩余 `validBaseLinks` 重归一至 `baseActualSeconds`）；
    - 对 `addedSeconds` 独立分摊：
      - 若 `timer.switchedInSession || timer.currentSegmentItemId != null` → 用 `AllocationEngine.settleTimer(addedSeconds, ...)` 分配本轮增量；
      - 若多项基线且未切任务（`currentSegmentItemId == null`）→ 按 `validBaseLinks` 既有秒数比例分摊 `addedSeconds`（绝不盲塞给最后一项！）；
    - 按 `planItemId` 合并 `base + delta` 秒数，每项 `allocationSource` 取 `maxOf(baseSource, deltaSource)`（严格遵守 `MANUAL > CHECKPOINT > AI > WEIGHTED`！）；
    - 更新 `FocusSession`（`actualSeconds = totalSeconds`, `plannedSeconds = maxOf(timer.plannedSeconds, totalSeconds)`, `endedAt = end`, `dateKey = newDateKey`, `pauseCount = timer.pauseCount`, `efficiencyFactor = ...`, `revision = current.revision + 1`, `extractionStatus = if (PENDING) DONE else current.extractionStatus`, `updatedAt = now.wall`）并保存链接与镜像列；
    - 若 `oldDateKey != newDateKey`（续时跨过了日切点）：同事务将 `source_focus_id == timer.sessionId` 的**全部** `DoneRecord`（含 `userEdited == true`，保留原 `completedAt`、`difficultyLocked` 与内容）的 `dateKey` 迁移至 `newDateKey`，并重算 `oldDateKey` 与 `newDateKey` 两日统计、刷新两日总结！
  - **续时中途 `RESET`**：取消闹钟与前台服务，仅清空 `ActiveFocusStore`（不累加 `pendingResets`），原已提交的基础专注在 Room 中完好保留！
  - **续时期间互斥保护**：当 `store.current()?.let { it.extendingExisting && it.sessionId == id } == true` 时，拒绝针对该 `id` 的 `bindPlanItems`、`updateAllocations`、`saveReflection`、`updateIntensity`、`delete`。

### 3.4 统一完成态、导入跳过已完成与干净编号（`PlanRepository` + `PlanJsonParser`）
1. **`PlanJsonParser` 兼容升级**：
   - 单项状态同时支持 `"status"` 与 `"externalStatus"`（若同时存在优先取 `"status"`，均省略默认 `PENDING`）；其余校验保持不变。
2. **`PlanRepository.preview(doc, skipCompleted)` 与 `commit` 一致性**：
   - `PlanPreview` 字段：`document`, `skipCompleted`, `original`, `oldItems`, `effectiveItems`, `skippedCompleted`, `archive`, `remove`，其中 `update`/`insert` 严格按 `effectiveItems` 计算！
   - 过滤逻辑：
     - `skipCompleted == false` → `effectiveItems = doc.items`, `skippedCompleted = 0`；
     - `skipCompleted == true` → 凡 `row.externalStatus == DONE && row.code !in oldCodes` 的项跳过不纳入 `effectiveItems` 并计入 `skippedCompleted`；凡 `row.code in oldCodes` 的项（哪怕为 `DONE`）**保留进 `effectiveItems`**（只更新为 `DONE`，绝不误删/误归档！）；
   - **单向完成态保护**：命中旧项 `prev` 时，`mergedStatus = if (prev.externalStatus == PlanItemStatus.DONE) PlanItemStatus.DONE else row.externalStatus`；
   - **空结果轨道规则**：
     - 新建轨道（`original == null`）且 `effectiveItems.isEmpty()` → 预览标记 `noOp = true`（“全部 N 项已完成已跳过，不创建空轨道”），`commit` 时跳过不入库；
     - 已有轨道（`original != null`）且 `effectiveItems.isEmpty() && skippedCompleted > 0` → 若新文件所有项都是本地未见过的新增已完成项，同样标记 `noOp`（不清空已有轨道旧任务！）；
   - `commit(batch)` 事务内以原始 `document` + 同一 `skipCompleted` 重算完整 `diff` 并比对相等，整批失败原子回滚；UI 切换 `skipCompleted` 刷新队列期间禁用「确认导入」按钮，且采用请求序号丢弃过期异步预览。
3. **统一机器码识别与编辑 `code`**：
   - 数据层统一扩展（供 UI、`quickLine`、`PlanReport`、`SummaryContext` 全部共用）：
     ```kotlin
     private val AUTO_CODE_REGEX = Regex("^M-[a-z0-9]{10,}$")
     val PlanItem.isAutoCode: Boolean get() = AUTO_CODE_REGEX.matches(code)
     val PlanItem.displayCode: String get() = if (isAutoCode) "" else code
     val PlanItem.label: String get() = if (isAutoCode) title else "$code · $title"
     ```
   - `PlanRepository.saveItem(input)`:
     - 新建任务：若用户填了非空短编号则 trim 校验（`1..48` 字）且校验同轨道无重复 `code`；留空则生成 `"M-" + UUID.randomUUID().toString().replace("-", "").take(12)`（正则严格匹配 `isAutoCode`）；
     - 编辑任务：允许修改短编号（留空若原是 `isAutoCode` 则保持原 `code`，否则新生成 `isAutoCode`；填新短编号则校验同轨道无重复后更新 `code`，保留 `id`）；编辑导入轨任务时，UI 在短编号下方提示“修改导入任务的编号后，下次重导原文件将按旧编号重新建项”。
4. **整轨 / 单项删除（一次性分组重归一，零累积误差）**：
   - `PlanRepository.remove(items)`：收集全部待删 `itemIds` 与全部受影响 `sessionIds`；一次性删除 `focus_plan_links WHERE plan_item_id IN (:itemIds)`；
   - 对每个受影响 `sessionId` 一次性查剩余 `focus_plan_links`：
     - 若空 → 清空 `focus_sessions.plan_item_id = NULL, matched_substeps_json = '[]', plan_match_locked = 0`，`revision + 1`，`updated_at`，收敛 `PENDING → DONE`；
     - 若非空 → 用 `AllocationEngine.distribute(session.actualSeconds, remaining.map { it.allocatedSeconds.toDouble() })` 一次性重归一保存，同步双镜像列、`revision + 1`、`updated_at`、收敛 `PENDING → DONE`；
   - 同步释放 `done_records.plan_item_id = NULL`（`revision + 1`, `updated_at`）；绝不删专注或改历史分。
5. **批量标记完成**：`PlanRepository.markDone(ids: List<String>)`（持锁事务内将非归档项置 `DONE` 并 `onDataChanged()`）；另有内部不加锁的 `PlanDao.markDone(id, now)` 供 `FocusRepository.switchCheckpoint` 在同锁内安全调用。

### 3.5 AI 多挂靠校准与随手记绑定保护
1. **专注多挂靠 AI 校准**：
   - `FocusReflectionInput` 扩展：`val boundPlanItems: List<PlanItemPrompt> = emptyList()`（单挂靠时等于 `listOf(boundPlanItem)`，多挂靠时列出全部 `2..5` 项及各自 `version`）；
   - `ExtractedTaskItem` 扩展：`val planItemId: String? = null`；
   - `FocusAnalysisResult` 扩展：`val itemAllocations: Map<String, Double> = emptyMap()`、`val matchedSubstepsByItem: Map<String, List<String>> = emptyMap()`；
   - **净化规则**：
     - `ExtractedTaskItem.planItemId` 必须在允许的绑定/命中项集合内，否则回落主项（或 `null`）；每条生成的 `DoneRecord` **只继承它所属那一个 `planItemId` 的 `matchedSubsteps`**（不复制全部链接的并集！）；
     - `itemAllocations` 仅保留属于 `boundPlanItems` 且有限 `> 0` 的键；在线 DeepSeek 要求输出全部挂靠项的权重，若返回缺失全部或含非法值则视为无效并保留现有分摊；
     - 离线引擎（`OfflineAiEngine`）：逐句提取成果并分别匹配至最贴合的绑定项；若在子句中识别出显式时长（如 `(\d+)\s*(?:分钟|min|m)`、`半小时`、`(\d+(?:\.\d+)?)\s*小时`），仅当识别到的已知总时长 `< actualSeconds` 时将识别秒数赋给对应项、剩余秒数按 `weightedByRemaining` 分给其余绑定项（若子集时长已超过总时长则放弃覆盖、保留 `WEIGHTED`，绝不把整段全归给单一子集！）；
   - **保护与防脏写**：
     - `FocusRepository.currentPending()` 校验完整绑定 `planItemIds` 集合及各项 `updatedAt` 版本；
     - 在 `applyAnalysis` 中：若当前专注存在任何 `AllocationSource.MANUAL` 或 `AllocationSource.CHECKPOINT` 链接，**绝不覆盖 `allocated_seconds` 与 `allocation_source`**，仅更新每项 `matched_substeps_json` 与精准归属的提取成果！仅当全为 `WEIGHTED`/`AI` 且 `itemAllocations` 有效时更新分摊并置 `AllocationSource.AI`。
2. **独立随手记显式挂靠保护（`DoneRepository`）**：
   - 独立随手记新增/编辑时支持可选单挂靠（或显式“不挂靠”），置 `planMatchLocked = true`；
   - `PlanDao.inputFor(DoneRecord)`：若 `row.planMatchLocked == true`，直接传入 `boundPlanItem = row.planItemId?.let { ... }` 且 `candidatePlanItems = emptyList()`；离线初评、在线终评、`reevaluate` 与 `edit` 均尊重 `planMatchLocked`，绝不覆盖用户手选归属！
3. **周统计与每日总结（`PlanDao`、`PlanWeek`、`RealtimeSummaryCoordinator`）**：
   - `PlanDao.sessions(start, end)` 使用 `EXISTS (SELECT 1 FROM focus_plan_links l JOIN plan_items i ON i.id = l.plan_item_id JOIN weekly_plans p ON p.id = i.plan_id WHERE l.session_id = focus_sessions.id AND p.week_start <= :end AND p.week_end >= :start)`（补全非主挂靠跨周历史！）；
   - `PlanDao.seconds(itemId)` 查 `SELECT coalesce(sum(allocated_seconds), 0) FROM focus_plan_links WHERE plan_item_id = :id`；
   - `PlanWeek` 直接组合观察 `focus_plan_links`：全周总专注按 `weekFocus` 去重累加 `actualSeconds`；单轨 / 分组 / 单项累计时长全部按 `focus_plan_links.allocatedSeconds` 精确累加秒数后再换算分钟；
   - `RealtimeSummaryCoordinator`：`timeRange` 与 `completedTime` 改用 `LogicalDay.formatTimeRange` / `LogicalDay.formatInstantTime`；多挂靠 `FocusInput` 的 `planCode`/`planTitle` 汇总所有绑定项（使用 `displayCode` / `label` 隐藏机器码）。

### 3.6 创意 2：「此刻精力帮我选」（`PlanRecommendationEngine`）
新增纯函数引擎 `domain/engine/PlanRecommendationEngine.kt`：
- 输入：`mood: EnergyLevel`、`availableMinutes: Int?`、`items: List<PlanItem>`（仅本周未归档且 `PENDING`）、`focusedSeconds: Map<String, Long>`；
- **严格疲惫过滤**：当 `mood == EnergyLevel.LOW` 时，**直接过滤掉所有 `energyLevel == EnergyLevel.HIGH` 的任务**（允许返回空列表，绝不向疲惫用户推高脑力硬骨头！）；
- 确定性评分：
  - 精力匹配：`energyLevel == mood` `+100`，相邻档 `+30`；
  - 时长贴合（当 `availableMinutes != null`）：`remaining = max(5, estimatedMinutes - focusedMin)`，`<= available` `+40`，`<= available * 1.3` `+15`，`> available * 2` `-20`；
  - 优先级：`MUST` `+25`、`NORMAL` `+10`、`OPTIONAL` `0`；已启动惯性：`focusedMin > 0` `+15`；
  - 稳定排序（分降序 → `sortOrder` → `id`），取前 `1..3` 项并返回简明推荐理由。

### 3.7 创意 6：「本周战果画卷」（`WeeklyShowcase` + `ShowcaseBitmap`）
- **复用 `MomentumEngine` 历史窗口**：在现有 `Momentum` 模型上增加 `val dayMultipliers: Map<LocalDate, Double> = emptyMap()`（复用原逐日累积算法，保留选中周之前的完整历史连胜与均值窗口！）；
- **`PlanWeek.showcase(summaries, momentum, today)`**：
  - 已完成蓝图项 `doneCount / activeCount`；本周真实总专注分钟（`weekFocus` 去重不双算）；
  - 按轨道汇总专注分钟分布（含“计划外专注”）；
  - 周均行动力（当前周分母取本周截至 `today` 已过自然/逻辑天数 `1..7`，完整历史周分母取 `7`）与本周动量峰值倍率；
  - **本周最硬核突破 Top 1**：候选集合 = 本周已完成蓝图项与本周 `weekDone`（去重关联），得分 `difficulty * (1.0 + ln(1.0 + focusedMinutes / 30.0))`，并列按 `difficulty DESC → focusedMinutes DESC → id ASC` 确定性决胜；
  - 已完成亮点清单（最多 6 条，使用 `label` 隐藏机器码）。
- **`ShowcaseBitmap`（渲染与写入彻底解耦）**：
  - `render(showcase: WeeklyShowcase, colors: ColorScheme): Bitmap`：纯 `android.graphics.Canvas` + `StaticLayout` 离屏绘制 `1080px` 宽自适应高度（硬上限 `2600px`，长文本安全截断省略），支持浅/深 5 套配色；
  - `saveToGallery(context: Context, bitmap: Bitmap, weekStart: String): Result<Uri>`：使用 `MediaStore.Images.Media.EXTERNAL_CONTENT_URI` + `RELATIVE_PATH = "Pictures/DoneList"` + `IS_PENDING = 1` → 写入并检查 `bitmap.compress(PNG, 100, stream)` 返回 `true` → 更新 `IS_PENDING = 0`；任意异常或取消立即 `contentResolver.delete(uri, null, null)` 清理残缺条目！

---

## 4. UI / UX 交互要点

1. **蓝图页（`BlueprintScreen`）**：
   - 周标题点击回到当前逻辑周（非本周时显示小字 `回本周`）；
   - 筛选区：轨道胶囊 + 精力胶囊 + 持久化 **`隐藏已完成 (N)` / `显示已完成 (N)`**；
   - 汇总行：`已完成 A · 进行中 B · 共 Y 项 · 本周专注 X.X / 预算 Z.Z h`；
   - 操作行：`导入` · `＋ 添加` · `帮我选` · `战果`（多轨时右侧增设 `全部折叠/展开`）；
   - 轨道头与分组头点击折叠/展开（轨道折叠态显示 `已完成 A/B · X.Xh`）；
   - 任务卡左侧轻圆圈一键勾选完成（无“外部”字样），隐藏态勾选弹 `已完成「...」 · 撤销` Snackbar；隐藏态列表底部展示 `已隐藏 N 项已完成任务 · 点此展开`；
   - 「帮我选」Sheet 熬夜窗口默认预选 `疲惫收尾`，推 1～3 卡一点直达专注（空推荐给出温和休息提示）；
   - 「战果」Sheet 展示本周战果预览卡 + **`保存画卷图片`** + **`复制文字战报`**（统一 `已完成/未完成` 文案）。
2. **导入页（`BlueprintImportScreen`）**：
   - 顶部增加持久化开关 **`不导入已完成任务`**（切换时递增请求序号刷新全部队列 Diff，刷新期间禁用确认按钮）；
   - 预览显示 `新增 N · 原地更新 M · 跳过已完成 S · 归档 K · 移除 R`；全部跳过的空新轨标明无需导入。
3. **专注页（`FocusScreen`）& `ManualSessionSheet`**：
   - `Timer` 用 `LaunchedEffect(prefill)` 同步蓝图「去专注」新传入的任务；普通预设时长 `minutes` 始终独立钳位 `1..240`，不从超过 240 分钟的续时会话继承非法预设；
   - 开始前与补录弹窗支持 **多选挂靠（最多 5 项）**（`PlanMultiChoice`）；
   - 运行态计时环下方展示当前项与 **`切任务`** 轻胶囊（切任务弹窗底部附可选 `同时标记当前项已完成`）；
   - 心得整理卡（`ReflectionPrompt`）：倒计时完成后显示 **`趁热续时 +10m` / `+15m`**；列出本次挂靠的未完成项供顺手勾选 **`☐ 标记「...」已完成`**；
   - 历史专注卡（`FocusCard`）：多挂靠展示各任务耗时摘要；编辑 Sheet 支持多选重绑与展开 `±5m` 微调分配（携带 `expectedRevision` 锁定 `MANUAL`）；跨日时段带 `前日/次日` 标注。
4. **今日页（`TodayScreen` & `Editors.kt`）& 设置页（`SettingsScreen`）**：
   - 顶栏熬夜窗口显示 `熬夜中 · 0${cutoff}:00 切日`；
   - `RecordCard` 补显关联蓝图项小签（隐藏机器码）；`RecordEditor` 随手记支持可选单挂靠/显式不挂靠，修复逻辑当日时间戳；
   - 设置页「外观与专注」新增 **`日切时间（熬夜模式）`** 5 档选择器（`00:00 ~ 04:00`）。
5. **更新 `app/src/main/assets/plan-prompt.txt`**：同步统一 `status`（兼容 `externalStatus`）与简洁 `code` 规范。

---

## 5. 跨版本备份升级与多设备合并（`BACKUP_SCHEMA_VERSION = 4`）

### 5.1 `BackupData` 扩展（覆盖全部 10 张表）
- `BACKUP_SCHEMA_VERSION = 4`；
- `BackupData` 新增 `val focusPlanLinks: List<FocusPlanLink> = emptyList()`；
- `DoneRecord` 含 `planMatchLocked: Boolean = false`；`UserPreferences` 含 `dayCutoffHour`、`hideCompletedBlueprint`、`skipCompletedOnImport`（严格脱敏不含 `aiApiKey`）。

### 5.2 顺序链式树层迁移（`BackupSchemaMigrator`）
- 按版本顺序依次执行 **`1 → 2` → `2 → 3` → `3 → 4`**，最后显式断言 `version == BACKUP_SCHEMA_VERSION`（`4`），每步保留 `extend()` 冲突检测，未知或 `> 4` 版本直接拒绝：
  - `upgrade3To4(root)`：
    - 遍历 `focusSessions`，为每条 `planItemId != null` 合成一条 `focusPlanLinks`（`allocatedSeconds = actualSeconds`, `matchedSubstepsJson = row.matchedSubstepsJson`, `allocationSource = "WEIGHTED"`, `sortOrder = 0`）；
    - 为 `doneRecords` 逐行补 `"planMatchLocked": false`；
    - 为 `preferences` 补 `"dayCutoffHour": 0`、`"hideCompletedBlueprint": false`、`"skipCompletedOnImport": false`；
    - 置 `"backupSchemaVersion": 4`。

### 5.3 `BackupValidator` v4 严校规则
- `preferences.dayCutoffHour in 0..4`；
- `focusPlanLinks`：
  - `(sessionId, planItemId)` 唯一，`sessionId in sessionIds`，`planItemId in itemIds`；
  - `allocatedSeconds >= 0`、`sortOrder >= 0`、`matchedSubstepsJson` 为合法 JSON 字符串数组；
  - 按 `sessionId` 分组每组 `size <= 5`；
  - 对每条 `session`：若有链接，使用 `Long` 累加校验 `links.sumOf { it.allocatedSeconds.toLong() } == session.actualSeconds.toLong()`，校验 `session.planItemId == primary.planItemId`（`minWith(compareBy(sortOrder, planItemId))`）且 `session.matchedSubstepsJson` 等于各链接去重并集；若无链接，校验 `session.planItemId == null`；
- **输入自洽与合并后校验分离**：
  - `BackupValidator.parse()` 先校验导入备份自身内部 `sourceFocusId` 同日引用一致性（对未出现在导入专注里的外键，按本地专注校验）；
  - 合并跨日续时后的子记录对齐放到 `applyData` 合并后统一收敛与复验，彻底杜绝旧备份子记录或手编成果阻断合法合并！

### 5.4 `MERGE_BY_UUID` 双端改号、跨日续时与多链接合并规则
1. **轨道与任务两阶段合并（支持编辑 `code`！）**：
   - 先合并 `weekly_plans`（自然键 `(sourceKey, weekStart)`，`maxWith(compareBy(updatedAt, id))`），构建 `planIds` 重映射；
   - **任务阶段 A（同 UUID 改号仲裁）**：将所有 `plan_items` 的 `planId` 重映射后按 `id` 分组——若同一 `id` 落入两个不同的重映射 `planId` 直接拒绝；若同 `id` 同 `planId` 仅 `code` 不同，按 `(updatedAt, code)` 取胜出版本（记录该 `id` 曾发生改号）；
   - **任务阶段 B（不同 UUID 自然键合并与冲突保护）**：对阶段 A 胜出集按 `(planId, code)` 分组——若组内出现来自同一侧的重复或因改号撞上另一个原本独立存在的真实任务（即其中一方 `id` 在原两侧拥有不同 `code` 而撞入另一方已有 `code` 的不同 `id`），**明确拒绝有歧义的改号撞车**；其余正常跨端独立导入同 `(planId, code)` 按 `maxWith(compareBy(updatedAt, id))` 合并并记录 `itemIds` 重映射！
2. **胜出专注的 `focus_plan_links` 整组替换与碰撞归并**：
   - 对每条最终胜出的 `FocusSession`，取其同源（胜出侧）的 `focusPlanLinks`（胜出侧为空即解绑，清空链接），将 `planItemId` 经 `itemIds` 重映射；
   - 若重映射后同专注内出现重复 `planItemId`，合并为一行：`allocatedSeconds` 相加、`matchedSubstepsJson` 去重合并、`allocationSource` 取较高保护级（`maxOf`）、`sortOrder` 取较小者，再同步刷新 `session` 双镜像列。
3. **跨日续时与 `sourceFocusId` 成果对齐**：
   - 对未手编机器提取项（`isAiExtracted == true && userEdited == false`），仅保留属于胜出 `FocusSession` 同一侧的提取集合（避免双端各自分析生成不同 UUID 叠加重复）；
   - 对所有最终保留且带 `sourceFocusId == winningSession.id` 的 `DoneRecord`（**包含 `userEdited == true` 手编成果**），若其 `dateKey != winningSession.dateKey`，自动将 `dateKey` 对齐至 `winningSession.dateKey`（保留原手编内容、难度锁和真实 `completedAt`），并将新旧两日均加入 `changed` 集合重算统计！
4. **恢复护盾与历史分保护**：
   - 纯计划/链接重映射不改写历史 `daily_summaries` 得分；
   - `restoreStatsAndShields` 使用 `data.preferences.dayCutoffHour` 计算参考日；重复合并同一备份 100% 幂等。

---

## 6. v2.2 分阶段开发与验收里程碑

所有编码在独立 Git Worktree 中按以下 3 阶段推进，每阶段程序员自测提交，架构师逐阶段验收：

| 阶段 | 交付内容 | 必须通过的验收门禁 |
| :--- | :--- | :--- |
| **v2.2-M1** | `versionCode = 4` / `2.2.0`、Room `version = 4` + `MIGRATION_3_4` + `4.json`、`FocusPlanLink` 表 + `done_records.plan_match_locked` + 存量回填、**同步接入现有单挂靠全写入路径双表同步（消除校验空窗）**、`LogicalDay` 逻辑日引擎、`AllocationEngine`（防溢出最大余数 + 剩余预估加权 + 结算纯函数）、`PlanRecommendationEngine`（含疲惫严格过滤 HIGH）、`PlanJsonParser` 兼容 `status`/`externalStatus`、`PlanRepository`（跳过新增已完成 + 不误删本地已有项 + 重导保留本地完成态 + 正则 `^M-[a-z0-9]{10,}$` 干净编号/可改 `code` + `activeItems` 集合 + 整轨/单项删项一次性重归一）、`ActiveFocus` 扩展与旧单挂靠恢复兼容、`BackupSchemaMigrator` `1→2→3→4` + `BackupValidator` v4 + `BackupRepository` 两阶段改号/冲突合并、多链接整组替换与跨日对齐、传入恢复后 `dayCutoffHour` 重建护盾 | 冻结真实 `v2.1.0` 导出 JSON 样本，验证真实 SQLite `v1→v2→v3→v4` 与 `v3→v4` 及 Backup `v1/v2/v3→v4` 升级；验证同 UUID 改号合并、双端改号撞车拒绝、胜出空链接解绑、非主项引用归档、整轨删除一次重归一、手编成果跨日对齐与保护、重复合并幂等、导入跳过已完成不误删已有项及失败整批回滚、`LogicalDay` 与 `AllocationEngine` 与 `PlanRecommendationEngine` 全边界单测；`assembleDebug` 绿灯 |
| **v2.2-M2** | `FocusRepository`（多挂靠 `start`/`addManualSession`/`bindPlanItems`、运行中 `switchCheckpoint` 精确打点+防死锁+到期/暂停守卫+未指定前缀不误归、`extendSession` 心流续时基线冻结/崩溃重放幂等/续时期间互斥保护/跨日迁移/RESET 保留原记录、`updateAllocations` 携带 `expectedRevision` 锁定 `MANUAL`、`LogicalDay` 全路径接入）、`AiEngine`/`DeepSeekAiClient`/`OfflineAiEngine` 多挂靠校准（尊重 `MANUAL`/`CHECKPOINT` 不覆盖、逐条提取精准归属及独立子步骤、部分时长离线合理分摊、完整版本校验防脏写）、`DoneRepository` 随手记 `planMatchLocked` 显式挂靠与 `unlockLandmark` 逻辑日、`RealtimeSummaryCoordinator` 跨零点前后日标注与多挂靠累计时长、`PlanDao`/`PlanWeek` 观察链接表与跨周非主项查询、`PlanReport` 统一文案与 `MomentumEngine` 周内倍率 + `WeeklyShowcase` 统计引擎 | 覆盖预选多项后迟到打点（前缀不误归）、暂停切换、到期同时切换、连续续时、提前结束提交后崩溃重放、续时 RESET 保留原记录、续时跨日手编成果迁移、AI 返回与手动微调并发、单条提取成果独立归属与子步骤、独立随手记显式挂靠/不挂靠不被重评覆盖、多挂靠全周不双算总时长、`SummaryContext` 前日/次日正序标注与 `WeeklyShowcase` 排序决胜单测；全量单测与 `assembleDebug` 绿灯 |
| **v2.2-M3** | `DoneListApp` / `MainActivity` / `DoneListWidget` + `DayCutoffReceiver` 逻辑日、午夜熬夜标识与日切自动刷新、`SettingsScreen` 5 档日切时间设置、`BlueprintScreen`（统一已完成文案、卡片轻圆圈一键勾选+撤销、隐藏/显示已完成持久化、轨道与分组一键折叠、全部折叠/展开、点击周标题回本周、「此刻精力帮我选」面板、「本周战果画卷」预览与 `ShowcaseBitmap` PNG `IS_PENDING` 保存及失败清理+文字战报）、`BlueprintImportScreen`「不导入已完成任务」开关与刷新防竞态、`FocusScreen` & `ManualSessionSheet`（修复 `prefill` 滞留、续时不污染 240m 预设、多选挂靠、运行中「切任务」胶囊、心得卡心流续时与勾选完成、历史卡多挂靠展示与 `±5m` 微调）、`TodayScreen` & `Editors.kt`（补显蓝图标签、修复熬夜随手记时间戳、随手记挂靠）、更新 `plan-prompt.txt` | 端到端 Compose/Robolectric UI 回归（覆盖日切前后各 1 秒、午夜前后台切换、运行中修改日切、微件独立刷新、重复蓝图预填、统一完成态+隐藏/显示、导入跳过已完成、轨道/分组折叠、乱码编号隐身、多挂靠与运行中切任务、心流续时、仅有高脑力任务时的疲惫推荐、PNG 成功与失败清理及深色超长文本渲染）；Debug / Release 双变体全量测试 100% 通过；Debug 与未签名 Release APK 构建与 Manifest 核查通过 |

---

## 7. 验收红线

1. **v1 / v2 / v2.1 数据 100% 无损继承**：`MIGRATION_1_2 → MIGRATION_2_3 → MIGRATION_3_4` 与 Backup `1→2→3→4` 全链路自动验证；固定 Keystore 覆盖安装 `v2.1.0` 零失败。
2. **多挂靠绝对守恒、保护序清晰、评分公平**：有链接时 `Σ allocated_seconds == session.actual_seconds`；保护等级严格遵循 `MANUAL > CHECKPOINT > AI > WEIGHTED`；本周总专注按 `session_id` 去重绝不双算；单段防刷分上限 `48.0` 不被绕过。
3. **熬夜模式绝不乱序、不改历史**：数据库存真实物理时间戳保证全链路正序；跨日标注 `前日/次日`；修改日切时间绝不回溯改写历史 `dateKey` 或历史得分。
4. **崩溃幂等与防误删**：续时条件更新保证崩溃重放零重复、中途 RESET 保留原记录；导入「不导入已完成」绝不误删本地已存在项；`planMatchLocked` 同步保护专注与独立随手记。
