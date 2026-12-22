# DoneList v3.0 详细技术与产品设计文档（DESIGN.md）

> - **版本与状态**：`v3.0.0`（`versionCode = 5`）**已定稿**（已完整整合程序员 Astra high 只读审核全部 6 项 🔴 阻塞性风险、9 项 🟠 重要细节与 4 项 🟡 建议）
> - **演进基线**：基于已发布的 `v2.2.0`（Tag `v2.2.0` / commit `d67e6b0`）重大体验、算法与动效升级；**强制保障 `v1.0.0`、`v2.0.0`、`v2.1.0`、`v2.2.0` 本地数据库及 JSON 备份 100% 无损继承**。
> - **开发基线约束**：本文档提交至 `master` 后为 v3.0 编码、分阶段验收与双路全局验收的唯一基线；严禁擅自扩充未约定功能或引入多余抽象。

---

## 1. v3.0 产品升级总览与基线边界

### 1.1 八大核心升级
1. **全新「能量主轴」行动力模型（`SCORE_RULES_VERSION = 3`）**：
   - 彻底解决 v2「专注基础分 2 小时撞天花板（2h50m=37 vs 4.5h=41 仅差 4 分）」与「死磕大任务不如拆小任务」的失真；
   - **彻底不依赖预估时长（`estimatedMinutes`）**：以 **真实有效专注分钟 × 单段效率 × 柔和压缩难度（`[0.80, 1.45]`）** 为主干（~80%），单段成果最高档位与独立随手记（全天 90m 软上限）为温和辅翼（~20%）；纯 `WEIGHTED` 多挂靠采用无权算术均难度，确保修改 `estimatedMinutes` 对行动力分 **零影响**；
   - 新增设置页可选按钮 **「按 v3 重算历史行动力」**（持共享锁检查无在途专注与分析 → 写独立轮换紧急快照 `pre_recalc_*.json` → 单事务仅重算历史统计列与 `task_raw_score`，完整保留 `updated_at`、手写总结、护盾日志与已解锁地标）。
2. **回顾页 / 今日总结统一 4 段固定模板（新生成的非空 AI 总结在线 + 离线 100% 对齐）**：
   - 严格输出 `【今日总览】→【专注脉络】→【成果与进展】→【简评】` 4 段；首行总专注时长由本地用 `Long` 秒数精确计算并强制校验，在线格式跑偏时自动重试一次（总超时 60s 内）并兜底离线同模板。
3. **挂靠选择弹窗升级（默认屏蔽已完成 + 快速筛选）**：
   - 待挂靠列表默认仅展示未完成（`PENDING`）项，底部提供 `显示已完成项 (N)` 开关；顶部新增 **关键词搜索 + 轨道胶囊 + 分组胶囊**；确认提交始终从完整有效目录解析 `chosen`（筛选不丢已选项）。
4. **重做「运行中切任务」与双入口「拖动调整分配时间」**：
   - 预选 `1..5` 项开始专注时默认首项为当前段；运行中直接以横向胶囊一键切换预选挂靠项（右侧放 `＋ 追加`）；点击其他任务胶囊弹迷你确认框（`仅切换` / `标完成并切换`）；全程未切换过则平滑回落智能分摊，绝不把全段错归首项；
   - **专注结束后心得整理卡（`ReflectionPrompt`）与历史专注编辑卡（`FocusCard`）双入口直出整数秒滑块 + `±5m / ±1m` 微调**，心得卡采用**单锁单事务原子组合提交**。
5. **彻底修好「自动匹配」并透明化**：
   - 自动候选查询 `PlanDao.candidates` 聚焦未完成项（不破坏已绑定项查询；单挂靠未锁定旧项在重分析时保留在候选中防误解绑）；离线扫描完整心得与标签，分层纳入 `group` 与 `substeps` 关键词（全文仅用于归属匹配，成果/子步骤证据仍严格过滤否定与未来计划）；UI 明确展示机制与未命中提示。
6. **精简快捷标签池**：
   - 彻底移除 `plan_items` 与 `habits` 灌水，`TagHistoryDao.recent()` 仅查用户真实使用过的 `focus_sessions.tag` 与 `done_records.tag`；空输入时仅显**最近 2 个标签胶囊**，键入字符时全量历史过滤展示最多 5 个。
7. **蓝图页极简高密度瘦身（一屏看 7～9 条）**：
   - 顶部压成紧凑 3 行（周切换+4 图标、极简汇总+隐藏已完成、轨道胶囊+精力筛选图标）；轨道头压成 1 行（背景收进 `ⓘ`）；保持 `LazyColumn` 独立任务 Item Key（用首尾圆角 + 连续底色 + `0.5dp` 细线构成视觉统一白卡，保留逐项懒加载与 `animateItem()`），每项紧凑 2 行（~64dp）。
8. **V3.0 原生高刷请求 + 120Hz 物理动效 + Tab 状态保持 + Release R8 优化**：
   - `MainActivity` 显式区分 API 30+ / API 29 请求同物理分辨率最高刷新率 `Display.Mode`；
   - `ui/theme/Motion.kt` 统一弹簧曲线、方向感知 Tab 切换、`saveState/restoreState` 状态保持（一次性事件解决 `prefill`/`QUICK_ADD` 冲突）、`Modifier.animateItem()` 与勾选微弹；
   - Release 开启 `isMinifyEnabled = true` + `isShrinkResources = true` 与精准 `proguard-rules.pro`（含 R8 产物与序列化/Room/Glance/枚举防裁剪核验）。

### 1.2 版本、分支与工具链基线
- `app/build.gradle.kts` 升级为 `versionCode = 5`、`versionName = "3.0.0"`，沿用 `com.donelist.app`（Debug `com.donelist.app.debug`）与固定发布签名证书（`E:\.donelist-signing\donelist-release.jks`），`android:allowBackup="false"`；
- 主分支统一以当前仓库实际分支 **`master`** 为准；开发在独立 Git Worktree 推进（M3 验证未签名 R8 Release 构建，阶段 4 合并 `master` 后执行固定证书签名、验签及与 `v2.2.0` 证书一致性校验）；
- 维持 `compileSdk = 34`, `targetSdk = 34`, `minSdk = 29`, JDK 21 / `JvmTarget.JVM_17`, Room `2.7.0`, Compose BOM `2025.01.01`, Navigation `2.8.5`（**不新增第三方依赖**）；
- **Room 数据库保持 `version = 4`**（复用全部 10 张表与 `MIGRATION_1_2 / MIGRATION_2_3 / MIGRATION_3_4`，保留 `1.json ~ 4.json`）。

---

## 2. 行动力算法 v3.0（`SCORE_RULES_VERSION = 3`）精确规格

### 2.1 配置常量与单条分公式（`ActionScoreConfig.kt` & `ActionScoreEngine.kt`）
- `SCORE_RULES_VERSION = 3`
- 柔和难度压缩函数（将原始难度 $d \in [0.6, 2.0]$ 柔和压缩至 `[0.80, 1.45]`）：
  $$D(d) = \text{clamp}\big(1.0 + 0.45 \cdot (\text{clamp}(d,\; 0.6,\; 2.0) - 1.0),\; 0.80,\; 1.45\big)$$
- 单段专注成果最高档位等效分钟加分（每段仅取最高档 1 次，同段内拆成 1～3 条同难度同最高档得分完全一致）：
  - `EXPLORE = 5.0`、`HALFWAY = 10.0`、`KEY_NODE = 16.0`、`BREAKTHROUGH = 24.0`
- 独立随手记（`sourceFocusId == null`）单条/分组等效分钟基数：
  - `MILESTONE`：`EXPLORE = 12.0`、`HALFWAY = 20.0`、`KEY_NODE = 28.0`、`BREAKTHROUGH = 36.0`，乘 $D(d)$（最大 `36 × 1.45 = 52.2 <= 66.0`）；
  - 历史 `QUANTIFIABLE / DURATION`：保留按 `(dateKey, habitId, recordMode)` 合并比例的饱和曲线 `quantMultiplier` × `20.0` × $D(d)$（最大 `47.85 <= 66.0`）；
  - 全天独立随手记总和经**一次**软饱和上限：`V3_STANDALONE_CAP = 90.0`（$-90 \cdot \text{expm1}(-S_{\text{raw}} / 90)$）。
- 每日总等效分钟 → `0..100` 平滑映射（`V3_DAILY_TAU_MINUTES = 260.0`）：
  $$\text{actionScore} = \text{round}\!\Big(100 \cdot -\text{expm1}(-M_{\text{total}} / 260.0)\Big).\text{coerceIn}(0, 100)$$
- `DoneRecord.taskRawScore` 继续存单条未聚合贡献值（`0.0..66.0`，兼容 v1/v2/v3）；`TodayScreen` `RecordCard` 对记录展示精简阶段与难度标签（如 `关键节点 · 难度 1.35`）而不以易误导对账的 `+52.2` 与日总分混淆；`HistoryStats.trend(habitId, today)` 直接汇总该习惯 `done_records` 的分组/单条 `taskScore` 贡献（不以空专注列表导致关联成果归零）。

### 2.2 统一日统计与难度解析入口（彻底消除分叉！）
在数据层抽取**唯一公共难度解析与日重算函数**，供普通写入、`FocusRepository`、`PlanRepository`、`DoneRepository.recalculateAllHistory` 与 `BackupRepository.restoreStatsAndShields` **全部共用**：
1. `db.sessionDifficulties(sessions: List<FocusSession>): Map<String, Double>`：
   - 对每段专注查其 `focus_plan_links` 与关联 `plan_items`：
     - **纯 `WEIGHTED` 多挂靠严格消除估时影响**：若该专注所有链接均为 `AllocationSource.WEIGHTED`（由 `estimatedMinutes` 推算），取所有链接 `difficultyAnchor` 的**无权算术平均**（使修改 `estimatedMinutes` 对得分影响严格为 **0**！）；
     - 若存在任一真实计时或人工/AI 分配（`CHECKPOINT`、`MANUAL`、`AI`），按 `allocatedSeconds` 加权平均 `difficultyAnchor`（全 0 退化等权）。
2. `ActionScoreEngine.calculate(records, sessions, planDifficulties: Map<String, Double> = emptyMap())`：
   - 对每段有效专注（`duration = session.seconds() >= 60`）：
     - 原始难度 $d_j$ 优先级：① 该段有 `sourceFocusId == session.id` 的提取成果 → 取提取成果平均 `difficultyScore`；② 否则有 `planDifficulties[session.id]` → 取蓝图难度；③ 否则 `1.0`；
     - 有效专注等效分钟：$M_{\text{focus}, j} = \frac{\text{duration}_j}{60.0} \cdot E_j \cdot D(d_j)$；
     - 成果突破加分：$M_{\text{bonus}, j}$ = 该段提取成果的最高 `milestoneLevel` 单档加分（无则 `0.0`）；
   - 汇总映射至现有 `DailySummary` 列（无需迁移表结构）：
     - `focusBaseScore = Σ M_focus,j`（有限 `>= 0`）；
     - `taskRawTotal = Σ M_bonus,j + M_standalone_capped`（有限 `>= 0`）；
     - `rawScore = focusBaseScore + taskRawTotal`（派生值，无须新列）；
     - `scoreRulesVersion = 3`。
3. **挂靠/分配变更与蓝图修改边界**：
   - 修改 `plan_items.difficultyAnchor` 或重导蓝图 **不追溯** 改写历史已完成日得分；
   - `FocusRepository.bindPlanItems`、`updateAllocations`、`commitReflectionPrompt` 及 `PlanRepository.remove` 变更某专注的链接或分配后，若受影响日的 `daily_summaries` 不存在或 `scoreRulesVersion >= 3`，在**同一 Room 事务内**调用统一 `db.recalculate(day)` 重算日统计（不触碰未变更的 v1/v2 历史日！）；
   - `BackupRepository.applyData`（`MERGE_BY_UUID`）判定 `changed` 时：对本地已为 `v3` 且未落入 `pureImportedDays` 的日期，同步比对专注链接集合/分配与关联难度变化；纯导入且计数自洽的历史旧日继续完整保留原分与原 `scoreRulesVersion`！

### 2.3 可选一键「按 v3 重算历史行动力」（防死锁、防覆盖手写总结、防污染护盾）
- 入口：`SettingsScreen` →「数据备份与迁移」卡片底部增加 **`按 v3 重算历史行动力`** 按钮（带确认对话框）。
- `BackupRepository` 暴露仅供已持共享 `imports.mutex` 调用方使用的内部方法 **`writePreActionSnapshotUnlocked(prefix: String, keep: Int)`**（严禁嵌套加锁！）：
  - `pre_recalc_<ts>.json` 使用独立轮换规则 `pre_recalc_\d+\.json`（保留最近 3 份，绝不误删 `pre_import_` 或 `auto_`），并在 `snapshots()` 中独立列举（`auto_` 7 + `pre_import_` 3 + `pre_recalc_` 3）。
- 执行流程（由 `AppContainer` 组装 `recalculateAllHistory(): Int`，持 `imports.mutex`）：
  1. 校验 `!focusActive()`，否则抛 `"请先结束或重置当前专注后再重算"`；
  2. 校验无在途分析与评测（`!focus.hasPendingWork() && !done.hasPendingWork()`），否则抛 `"AI 正在整理分析中，请稍候再试"`（保证零篡改 `focus_sessions.extraction_status`）；
  3. **先写**验证通过的紧急快照 `pre_recalc_<ts>.json`（快照失败直接中止，不动库；事务失败保留已验证快照）；
  4. 单 Room 事务内遍历全部已有日期（`daily_summaries ∪ done_records ∪ focus_sessions`）：
     - 使用 `DoneRecordDao.updateTaskRawScore(id, rawScore)` 更新每条记录单条分（**严禁修改 `updated_at` 与 `revision`**）；
     - 使用统一 `sessionDifficulties` + `ActionScoreEngine.calculate` 计算 v3 日统计；缺失摘要行时才用 `ensure` 补建（`updatedAt = maxOf(tasks, sessions)`），已有行调用 `DailySummaryDao.updateStatsPreservingTimestamp(...)` 仅更新统计列与 `score_rules_version = 3`（**严禁修改 `updated_at`、`summary_text`、`summary_source`、`is_user_locked`、`pending_ai_suggestion`、`last_record_fingerprint`**，杜绝重算旧手写总结在多设备合并时反杀更新的手写正文！）；
     - **严禁改动 `streak_shield_logs` 与 `unlocked_landmarks`**（动量、XP、印章余额等派生值自动随新分计算并兼容超支余额）；不批量触发历史在线总结；
  5. 事务外调用 `onDataChanged()`（刷新微件与自动快照）并返回重算天数。

---

## 3. 回顾页 / 今日总结统一 4 段固定模板（`SummaryTemplate`）

### 3.1 适用范围与固定格式
- 适用于**新生成的非空 AI 总结**（空日维持 `SummarySource.EMPTY`，已有历史原文与 `isUserLocked == true` 手写总结不强制改写，新建议按原规则进入 `pendingAiSuggestion`）。
- 统一 4 段结构（每个标题独立成行、按顺序各出现一次、正文非空、严禁出现多余 `【...】` 段落标题或重复总览）：
  ```text
  【今日总览】专注 4 小时 30 分钟（3 段，平均利用率 108%）｜行动力 68 分
  【专注脉络】
  · 09:00–10:30｜线性代数｜推进 LA-3 参数讨论与基础解系
  【成果与进展】蓝图进展与独立完成摘要
  【简评】1～2 句结合近 7 日均值与投入状态的客观复盘
  ```
- **精确总览行 `SummaryTemplate.overviewLine(context)`**（本地代码确定性生成）：
  - 用 `Long` 累加 `focus.sumOf { it.actualSeconds.toLong() }`，换算 `totalMinutes = totalSeconds / 60`（向下取整，与全应用口径一致）：`0` 分钟写 `专注 0 分钟｜完成 ${tasks.size} 项记录｜行动力 ${actionScore} 分`；`< 60m` 写 `Y 分钟`；整小时写 `X 小时`；其余写 `X 小时 Y 分钟`。
- **在线 DeepSeek 强校验与定向重试（`DeepSeekAiClient.generateDailySummary`）**：
  - System Prompt 显式给出上述 4 段模板及 `orderIndex` / `timeRange`（保留 `前日/次日` 标记）逐段正序要求；
  - 解析回调 `SummaryTemplate.validateAndNormalize(raw, context)`：
    1. 将首行替换为本地精确 `overviewLine(context)`（或校验首行标题后替换，防止重复总览）；
    2. 校验 4 个标题独立成行、严格按序各出现 1 次、无额外 `【...】` 标题、每段正文非空；
    3. 当 `focus.isNotEmpty()` 时，校验每段专注的 `timeRange` 全部出现在 `【专注脉络】` 中且**出现位置严格递增**（杜绝漏段与倒序！）；
    4. 校验失败在总结回调内显式抛出 **`Failure("格式错误", retry = true)`**（仅放开总结解析 1 次重试，沿用现有最多 2 次请求与 60s 总超时，不扩大其他 AI 接口重试面），耗尽后由 `HybridAiRouter` 降级至 `OfflineAiEngine` 产出同 4 段模板！
- **`OfflineAiEngine.generateDailySummary`**：直接输出完全相同的 4 段模板（无专注时 `【专注脉络】` 写 `· 今日以独立记录为主，无计时专注段。`）。

---

## 4. 挂靠筛选、切任务、双入口拖动滑块、自动匹配与标签精简

### 4.1 挂靠选择弹窗升级（`PlanChoice.kt`）
- `PlanMultiChoice` 默认过滤 `it.externalStatus == PlanItemStatus.PENDING`（已选 `ids` 中的项即使已完成仍保留在已选提示与底部开关内）；底部当存在已完成项时展示 **`显示已完成项 (N)`** 切换开关；
- 当有效可选列表 `> 4` 条或存在多轨/多组时，顶部展示精简筛选区：**关键词搜索框**（匹配 `title/code/groupName/tag`）+ **轨道胶囊**（多轨显示）+ **分组胶囊**（当前轨道含多组时显示）；
- **确认按钮防丢失**：点击「确认挂靠」时从**完整未归档有效目录 `allValidOptions`**（而非当前搜索/隐藏筛选后的子集）解析 `chosen`！

### 4.2 预选多任务一键切任务 + 迷你确认 + 结算矩阵
- **`FocusRepository.start`**：预选 `1..5` 项时均设 `currentSegmentItemId = ids.first()`、`currentSegmentStartElapsedSec = 0`、`switchedInSession = false`。
- **完整 6 场景结算锁定表**：

| 场景 | 精确结算行为 |
| :--- | :--- |
| 普通多选未切换（`!extending && !switchedInSession && ids.size > 1`） | 忽略默认首项产生的未切换段，传入 `rawCheckpoints = emptyList()`，按 `WEIGHTED` 公平分摊 |
| 普通多选已切换（`!extending && switchedInSession`） | 首项计入 `0..t1`，后续按精确打点 `CHECKPOINT` 结算，未归属余量单独加权分摊 |
| 多项续时未切换（`extending && !switchedInSession`） | 保留原 `baseLinks` 与来源，仅将新增秒数按原有效基线比例追加（不再依赖 `currentSegmentItemId == null`！） |
| 续时已切换（`extending && switchedInSession`） | 从 `baseActualSeconds` 起记录本轮增量打点，保留基线不重复计算，合并取 `maxOf(baseSource, deltaSource)` |
| 切换后某项被删除 | 过滤失效项，将其释放秒数重新分摊给幸存项，保留幸存项有效打点 |
| 旧版多选计时器恢复（持久化了 `currentSegmentItemId == null`） | 保持 `currentSegmentItemId == null`，绝不把升级前未知时间虚构为首项打点；`insertOnce`/`matchesBase` 崩溃幂等保持不变 |

- **运行中 UI（`FocusScreen.kt` `Checkpoint`）**：
  - 当 `timer.planItemIds.size >= 2` 时，计时环下方横向排列已挂靠任务胶囊（当前进行中项带 `●` 主题高亮，其余项点击触发迷你确认 Dialog：`切换至「目标」？`；若当前项仍为 `PENDING` 询问是否同时标完成，提供 **`仅切换`** 与 **`标完成并切换`**；若当前项已完成则直接切换）；
  - 最右侧提供 **`＋ 追加`**（`planItemIds.size < 5` 时显示，打开带筛选与默认隐藏已完成的选择 Sheet）；单挂靠或无挂靠时沿用原单行胶囊 + `切任务` 按钮。

### 4.3 双入口整数秒拖动分配与心得卡原子提交
- 统一复用组件 `AllocationControls(actualSeconds, items, values, onChange)`：
  - **2 项挂靠**：单滑块直接调整首项整数秒（按 60 秒吸附、拖动端点直达 `0` 与 `actualSeconds`），次项严格 **`b = actualSeconds - a`**（完整保留如 `901s` 的 1 秒余量！）+ `±5m / ±1m` 按钮；
  - **3～5 项挂靠**：每项配备独立滑块，拖动某项固定其新秒数，其余各项通过 `AllocationEngine.distribute(actualSeconds - newVal, otherWeights)` 实时重算整数秒（允许 `0s`、处理全零其余权重、总和恒等于 `actualSeconds`！）+ `±5m / ±1m` 按钮；
  - 草稿状态严格绑定 `remember(row.id, row.revision, links)`，绝不拿旧草稿配新 `revision` 误提交。
- **心得卡原子组合提交 `FocusRepository.commitReflectionPrompt(...)`**：
  - 签名：`(sessionId: String, expectedRevision: Long, allocations: Map<String, Int>? = null, markDoneIds: List<String> = emptyList(), flowChoice: FlowState? = null, reflection: String? = null): Boolean`；
  - 持 `imports.mutex` **一次**、单 Room 事务内执行：`校验 !extending && current.revision == expectedRevision` → 若 `allocations != null` 严校键集/非负/`Long` 总和并写 `MANUAL` 链接 → 调不加锁 `db.plans().markDone` 标完成 → 应用 `flowChoice` → 应用 `reflection` 并跑离线 `initialAnalysis`（尊重 `MANUAL`/`CHECKPOINT`）→ 整次提交只递增 **1 次** `revision` 并重算当日统计；事务外调度在线 AI 与 `changed(day)`；
  - `ReflectionPrompt` 中挂靠 `>= 2` 项时直接展示 `AllocationControls`；仅拖动滑块也可点击「保存状态」；**仅在提交返回 `true` 后才清空 `rating.value = null`**，失败保留用户输入草稿！

### 4.4 「自动匹配」修复与防误配（`PlanDao.kt`、`PlanMatching.kt`、`OfflineAiEngine.kt`）
- `PlanDao.candidates(date, keepId: String? = null)`：查询 `WHERE :date BETWEEN p.week_start AND p.week_end AND i.is_archived = 0 AND (i.external_status = 'PENDING' OR i.id = :keepId)`（仅用于自动候选，不改动按 ID 读取的手动/历史查询；同时保护已自动挂靠但刚标完成的旧项在重分析时不被意外解绑！）；
- 在完整候选集上统计 `ambiguousTag` / `ambiguousCode` 后再执行 25 项 / 16 KiB 截断；
- `PlanItemPrompt.rank(text, tag)` 分层权重（同分仍返回 `null` 防瞎猜）：
  1. 非歧义 `code` 精确命中：`10000`；
  2. `title` 关键词命中：`200 + hits * 10`（伴随歧义 `code` 再 `+50`）；
  3. `substeps` 关键词命中：`100 + hits * 5`；
  4. `group` 命中：`40`（仅当能区分唯一项或作为次级打破并列，避免同组多项拉平唯一标签！因此唯一 `tag` 命中置 `60` 高于泛化 `group` 命中 `40`！）；
- `OfflineAiEngine.analyzeFocusReflection`：`match(...)` 接收完整心得文本（`text`）+ 提取短语，**仅用于判断归属任务**；提取成果与子步骤证据依然严格走 `achievements(text)` 保留否定与未来计划过滤；
- UI 提示：未锁定时计划芯片写 `自动匹配（写心得后识别）`；`FocusCard` 若 `reflection.isNotBlank() && links.isEmpty() && !planMatchLocked` 显式展示 `未自动命中 · 点此手选`；`ReflectionField` 占位符给出简明写法引导。

### 4.5 快捷标签池精简（`Daos.kt` + `Editors.kt`）
- `TagHistoryDao.recent()` 移除 `plan_items` 与 `habits`，仅查用户真实用过的 `focus_sessions.tag` 与 `done_records.tag`（保留全量历史供键入搜索，不截断 `LIMIT 20`）：
  ```sql
  SELECT label FROM (
      SELECT trim(tag, $WHITESPACE) AS label, ended_at AS used FROM focus_sessions
      UNION ALL SELECT trim(tag, $WHITESPACE), completed_at FROM done_records
  )
  WHERE label != '' AND label NOT IN (SELECT tag FROM hidden_tags)
  GROUP BY label ORDER BY max(used) DESC, label
  ```
- `TagField`（`Editors.kt`）：输入框为空时显示 `recent.take(2)`（最近 2 个），输入关键词时过滤展示 `matches.take(5)`；`used()`、趋势与日志查询不变，长按隐藏继续仅作用于快捷建议。

---

## 5. 蓝图页极简高密度瘦身（`BlueprintScreen.kt`）

- **紧凑 3 行顶栏**：
  1. `< MM.dd–MM.dd >`（点击回本周）+ 右侧 4 紧凑操作：**`帮我选`** · **`战果`** · **`＋`（弹窗二选一：「手动添加任务」 / 「导入伴生 JSON」）** · **`⋯`（全部折叠/展开、复制伴生提示词）**；
  2. 左侧精简统计 `已完成 A/Y · 专注 X.X/Z.Zh` + 右侧紧凑切换 **`隐藏已完成`** / **`显示已完成 (A)`**；
  3. 左侧轨道横滑胶囊（单轨省略）+ 右侧 **`筛选`** 图标按钮（点击弹出高/中/低精力菜单，选中时高亮）。
- **紧凑 1 行轨道头 + 逐项懒加载视觉白卡（保留 `animateItem()`！）**：
  - 轨道头：`▾ 轨道名 · A/B · X.Xh` + 右侧极小 `ⓘ`（点击轻弹窗看 `weekTheme`/`weeklyContext`）+ `⋮` 轨道菜单；
  - 轨道折叠与分组折叠状态以 `rememberSaveable` 保存（Tab 切换不丢失！）；
  - **保持每个任务作为独立的 `LazyColumn` `items(key = "item-" + row.id)`**：通过给同轨首/中/尾行施加对应上下圆角、`surface` 背景与 `0.5dp` 极淡底部分割线，视觉上呈一整张干净白卡，同时 100% 保留懒加载与每条任务独立的 `Modifier.animateItem()` 丝滑补位动画；
  - 每项紧凑 2 行（~64dp）：
    - 第 1 行：`[○]`（`48dp` 触控区）+ 1 行截断干净标题 `row.label` + 右侧紧凑 `45/150m`（超预算翡翠高亮）；
    - 第 2 行：精力色点 + 可选 `必做/选做` + `难度 1.45` + 可选短备注 + `2dp` 极细圆角进度条（去除“未完成”和“已专注”冗余文字）。

---

## 6. 高刷请求 + 120Hz 物理动效 + Tab 状态保持 + Release R8

### 6.1 高刷新率请求（`MainActivity.kt`）
- 显式区分 API 30+（`display`）与 API 29（`@Suppress("DEPRECATION") windowManager.defaultDisplay`），读取当前 `Display.Mode` 的 `physicalWidth × physicalHeight`，从 `supportedModes` 中选取同物理分辨率下 `refreshRate` 最高者，设置 `window.attributes.preferredDisplayModeId = best.modeId`（无更高模式则保持默认，外层 `runCatching` 兜底兼容测试与受限设备）。

### 6.2 统一 120Hz 物理动效与 Tab 状态保持（`ui/theme/Motion.kt` + `DoneListApp.kt`）
- 新增 `ui/theme/Motion.kt`：`SnappySpring`（`dampingRatio = 0.84f, stiffness = 520f`）、`ExpandSpring`（`dampingRatio = 0.88f, stiffness = 440f`）、`EnterFade` / `ExitFade`、`TabSlide`；
- **统一一级导航与状态恢复（解决 `prefill` / `QUICK_ADD` 冲突！）**：
  - `DoneListApp` 抽取 `navigateTab(target: Tab)`，使用 `popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true`；
  - `prefill` 包装为一次性事件 **`data class FocusPrefill(val seq: Long, val item: PlanItem)`**（每点「去专注」递增 `seq`，同任务再次跳转亦触发！）；消费逻辑放在 **`FocusScreen` 顶层 `LaunchedEffect(prefill?.seq)`**（不放进可能滚出屏幕的 `Timer` item 内部！），收到后立即滚动至顶部 `list.animateScrollToItem(0)`、覆写未运行计时器的草稿选择并调用 `onPrefillConsumed()`（若计时器正运行则弹出 Toast 并同样消费清除事件，绝不遗留！）；
  - `QUICK_ADD` 通过一次性 `quickAdd` 计数触发时，强制 `TodayScreen` 置空 `selected = null` 并打开新建「随手记」，绝不误开旧记录编辑；
- **控件与列表动效**：
  - 蓝图页与今日页列表项施加 `Modifier.animateItem(...)`；折叠箭头 `animateFloatAsState` 旋转；勾选圆圈轻弹缩放 + 触觉反馈；`Theme.kt` 缓存 `Typography` 构造结果；热点派生集合使用 `remember(...)` 减少重组开销。

### 6.3 Release R8 优化与防裁剪验证（`app/build.gradle.kts` + `app/proguard-rules.pro`）
- `buildTypes.release` 开启 `isMinifyEnabled = true`、`isShrinkResources = true`、`proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")`；
- 编写精准 `app/proguard-rules.pro`（严禁全局 `-keep class **` 或全局 `-dontwarn **`）：
  - 保护 `com.donelist.app` 下所有 `@Serializable` 模型、生成 `$$serializer` 与 `Companion`；
  - 保护 Room `DoneListDatabase_Impl`、所有 DAO/Entity 与全部持久化枚举（`values()` / `valueOf(String)`，覆盖 Room TEXT、DataStore、JSON 备份与 `MilestoneLevel.valueOf`）；
  - 保护 Glance `DoneListWidget`、`DoneListWidgetReceiver` 及全部 Manifest 注册组件（`DoneListApplication`、`MainActivity`、`FocusTimerService`、`FocusAlarmReceiver`、`DayCutoffReceiver`）；
  - 核对传递依赖合并后的 consumer rules，确保 OkHttp / Coroutines / Compose 无缺失类警告；
- **M3 与发布验证门禁**：
  - 检查 R8 `mapping.txt` / `seeds.txt` / `usage.txt` 与 `apkanalyzer` / `aapt` 确认关键序列化类、Room 实现、枚举与 Glance 组件全部保留且包体显著瘦身；
  - 在 `RELEASE_NOTES_v3.0.0.md` 附带 5 步真机覆盖安装 R8 冒烟检查清单（因本机无实体 Android 手机连接，需用户在真机覆盖安装后验证）。

---

## 7. 备份升级与兼容（`BACKUP_SCHEMA_VERSION = 5`）

- `BACKUP_SCHEMA_VERSION = 5`（Room 保持 `version = 4`）：
  - `BackupSchemaMigrator` 顺序链式 `1 → 2 → 3 → 4 → 5`（`4 → 5` 仅升级版本号，10 表结构保持不变，确保旧版 v2.2 App 遇到含 v3 评分的 v5 备份明确提示 `"请先升级新版 App 后再导入"`）；
  - `BackupValidator` v5：校验 `scoreRulesVersion in 1..3`；`scoreRulesVersion in 1..2` 维持 `focusBaseScore in 0.0..30.0`，`scoreRulesVersion == 3` 校验 `focusBaseScore.isFinite() && focusBaseScore >= 0.0` 与 `taskRawTotal.isFinite() && taskRawTotal >= 0.0`；`DoneRecord.taskRawScore` 维持 `0.0..66.0` 兼容 v1/v2/v3；
  - 冻结真实 **`v2.2.0.json`（schema v4）** 样本纳入 `app/src/test/resources/`，与 `v1.0.0`、`v2.0.0`、`v2.1.0` 共同自动验证全链迁移与历史日保护。

---

## 8. v3.0 分阶段开发与验收里程碑（含旧测试迁移清单）

所有编码在独立 Git Worktree 中按以下 3 阶段推进：

| 阶段 | 交付内容 | 必须通过的验收门禁 |
| :--- | :--- | :--- |
| **v3-M1** | `versionCode = 5` / `3.0.0`、**先冻结真实 `v2.2.0.json`（schema v4）样本**、`ActionScoreConfig` & `ActionScoreEngine` v3（柔和难度 `[0.80, 1.45]` + 单段最高档突破 + 独立随手记 90m 软上限 + 纯 `WEIGHTED` 无权均难度不受估时影响）、统一 `db.sessionDifficulties` 与 `db.recalculate`（接入普通写入/`bindPlanItems`/`updateAllocations`/`PlanRepository.remove`/`BackupRepository`）、`recalculateAllHistory`（无死锁 `pre_recalc_` 独立轮换快照 + 在途分析拒绝 + 保留 `updatedAt`/手写总结/护盾/地标）、`BackupSchemaMigrator` `1→2→3→4→5` + `BackupValidator` v5 + `MERGE_BY_UUID` 链接变更检测与纯导入旧日保护、`HistoryStats.trend` 独立计算、`TagHistoryDao.recent()` 仅查真实用过标签 | 覆盖 v3 数值梯度（2h50m vs 4.5h 稳涨 +15~20 分、同段同最高档抗拆分、纯 `WEIGHTED` 改 `estimatedMinutes` 零得分差、独立随手记 90m 软上限）、`recalculateAllHistory` 不改 `updatedAt`（验证重算旧手写总结后再合并较新手写总结不被反杀）+ 护盾/地标不变 + 快照失败中止、`v1/v2/v2.1/v2.2 → v5` 全链升级、更新 `ActionScoreEngineTest`/`BackupRepositoryTest`/`DoneRepositoryTest` 旧断言而不删保护断言；双变体测试全绿、`assembleDebug` 绿灯 |
| **v3-M2** | `SummaryTemplate` 4 段固定模板（确定性 `【今日总览】` `Long` 秒换算 + 严校 4 标题顺序与 `timeRange` 正序 + 总结回调定向 `Failure(retry=true)` 重试与离线同模板降级 + 保留 `isUserLocked` 与空日 `EMPTY`）、`FocusRepository` 预选多任务默认首项 + 6 场景结算矩阵（普通未切换不误归首项、续时未切换按 `extending && !switchedInSession`、旧版 `currentSegmentItemId=null` 恢复兼容）+ 原子单锁单事务 `commitReflectionPrompt`、`PlanDao.candidates` 聚焦 `PENDING`（保留未锁旧绑项防解绑）+ `PlanMatching` 分层 `group/substeps` 权重 + `OfflineAiEngine` 全文归属匹配（保留成果/步骤否定过滤） | 覆盖在线/离线 4 段模板（0m/跨零点/仅随手记/格式跑偏重试与降级/手写保护）、6 场景结算（更新 `FocusRepositoryTest` 50m/40m 首次切换为 `[2400,600]` + 未切换回落 + 续时手动基线与崩溃重放）、`commitReflectionPrompt` 原子性与失败保留状态、自动匹配同标签仅 1 项未完成唯一命中及无短语心得按全文/子步骤命中；更新 `AiEngineTest`/`DoneRepositoryTest` Mock 合法模板；双变体测试全绿、`assembleDebug` 绿灯 |
| **v3-M3** | `MainActivity` API 29/30+ 高刷模式请求、`ui/theme/Motion.kt` 120Hz 物理动效、`DoneListApp` 统一 `navigateTab`（`saveState/restoreState` + 方向感知 Tab 切页 + 一次性 `FocusPrefill` 与 `QUICK_ADD` 防冲突）、`BlueprintScreen` 极简 3 行顶栏 + 1 行轨道头 + 逐项懒加载视觉白卡 64dp 两行项 + `animateItem` + `rememberSaveable` 折叠、`PlanChoice` 默认隐藏已完成 + 搜索/轨道/分组筛选（完整目录解析 `chosen`）+ `AllocationControls` 整数秒单/多滑块（`61s/901s/0s/5项`）、`FocusScreen` 预选一键切胶囊 + 迷你确认框 + 心得卡直出拖动条与未命中提示、`TagField` 空态前 2 标签、`TodayScreen` v3 拆解与简洁记录卡、`SettingsScreen` 一键重算入口、Release R8（`isMinifyEnabled = true` + `isShrinkResources = true` + `proguard-rules.pro`） | 覆盖连续 A→B 预填、切 Tab 后同项再预填、二级页与冷启动 `QUICK_ADD`、蓝图紧凑卡片/筛选/折叠持久、挂靠弹窗隐藏已完成与筛选不丢已选、预选切换胶囊与迷你确认、心得卡仅拖滑块保存与 `61s/901s/0s/5项` 分配、最近 2 标签、v3 拆解、一键重算历史；Debug + Release 双变体测试 100% 通过；R8 优化后未签名 Release APK 构建、包体瘦身、R8 `mapping/seeds` 序列化与枚举/Room/Glance 核查、Manifest 与 ZIP CRC 全部通过 |

---

## 9. 验收红线

1. **全版本数据 100% 无损继承**：Room `v4` 零破坏，冻结 `v1.0.0`、`v2.0.0`、`v2.1.0`、`v2.2.0` 四代样本通过 Backup `1→2→3→4→5` 自动验证；阶段 4 固定 Keystore 签名与 `v2.2.0` 指纹一致，覆盖安装零失败。
2. **行动力公平、口径统一、绝不反杀旧手写**：全入口复用统一难度解析与计分；纯 `WEIGHTED` 多挂靠严格不受 `estimatedMinutes` 影响；历史一键重算前必落盘独立轮换 `pre_recalc_` 快照且不改动 `updatedAt`、手写总结、护盾与地标。
3. **新生成 AI 总结 100% 遵循 4 段模板**：在线严格校验并定向重试，失败无损降级离线同模板，`【今日总览】` 时长精准、脉络按序完整。
4. **并发原子性与 R8 发布包安全**：心得卡单锁单事务原子提交且失败不丢草稿；R8 `proguard-rules.pro` 精准保护全部序列化模型、Room、枚举与 Glance 组件，双变体全测通过。
