# DoneList v2.0 详细技术与产品设计文档（DESIGN.md）

> **版本与状态**：`v2.0.0`（`versionCode = 2`）**已定稿**（已完整吸纳程序员 Astra high 只读审核全部 6 项 🔴 阻塞性风险、6 项 🟠 重要细节与 3 项 🟡 建议）  
> **演进基线**：基于已发布的 `v1.0.0`（Tag `v1.0.0` / commit `b5f5c5d`）全面重构升级；**强制保障 `v1.0.0` 本地数据库与 JSON 备份 100% 无损继承**。  
> **开发基线约束**：本文档为 v2.0 编码、分阶段验收与双路全局验收的唯一基线；严禁擅自扩充未约定功能或引入多余抽象。

---

## 1. v2.0 产品范式升级与变更总览

### 1.1 核心定位与边界
- **应用标识**：展示名 `DoneList`，正式版包名永久锁定 `com.donelist.app`（Debug 版 `com.donelist.app.debug`），沿用本机固定发布签名证书（`E:\.donelist-signing\donelist-release.jks`），支持在手机上直接覆盖安装 `v1.0.0` 保留全部数据。
- **绝对边界**：纯粹 DoneList（不做待办清单、无 DDL 催促、无未完成焦虑）。
- **v2.0 八大核心升级**：
  1. **废弃繁琐三类任务表单**，转为 **“专注（或补录专注）→ 自然语言心得感受 → AI 自动分析专注强度 + 自动提取已完成事项”** 为主轴；今日页保留**极简一栏「随手记」**（一句话做了什么 + 可选标签）及「改记为补录专注」快捷入口；
  2. **合并倒计时与番茄钟**：专注模式精简为 **`倒计时`** 与 **`正计时`** 两项，倒计时内置可选「结束后提示休息（默认 5 分钟）」开关；正计时全程清晰展示 **满 1 分钟计入阈值** 提示；
  3. **专注标签智能记忆与快捷填写** + **自定义补录专注时间**（支持过去日期、1~480 分钟时长、起止时刻与心得）；
  4. **彻底根治多段专注顺序搞反 Bug**：DAO 查询按 `started_at ASC, ended_at ASC, id ASC`（Done 按 `completed_at ASC, id ASC`），送入 AI 与离线总结均附带精确序号与 `HH:mm–HH:mm` 时段；
  5. **5 套高级主题配色主界面一键切换**（浅/深双模式 + 320ms 平滑色彩渐变）+ **克制流畅的物理微动效体系**；
  6. **全新独立全屏「自由探索 · 分支成长地图」**：**共 16 座地标（13 座常规含起点 + 3 座成就秘境彩蛋）、12 枚探索星印**、3 条自由分支汇合终站、手动点亮仪式与具象化现实成就换算；
  7. **日 / 周 / 月平均行动力仪表与「动量加速（最高 1.50x）」**：按时间顺序逐日累积加速成长值，未来低分不影响历史已得倍率；
  8. **全新极简高级矢量应用图标（Adaptive Icon + Android 13+ Monochrome）**。

---

## 2. 本机环境与工具链基线

严格维持 `v1.0.0` 已验证通过的稳定构建矩阵：
- **Android SDK**：`E:\androi`（`compileSdk = 34`, `targetSdk = 34`, `minSdk = 29`）
- **JDK**：OpenJDK `21.0.8`（`D:\Pycharm\PyCharm 2025.2.4\jbr`），`JavaVersion.VERSION_17` / `JvmTarget.JVM_17`
- **Gradle / 插件**：Gradle `8.10.2`、AGP `8.7.2`、Kotlin `2.1.0`、Compose Compiler `2.1.0`、Serialization `2.1.0`、KSP `2.1.0-1.0.29`、Room `2.7.0`、Compose BOM `2025.01.01`、Navigation `2.8.5`、DataStore `1.1.1`、OkHttp `4.12.0`、Glance `1.1.1`
- **版本升级**：`app/build.gradle.kts` 中 `versionCode = 2`、`versionName = "2.0.0"`；保持 `android:allowBackup="false"`。

---

## 3. 数据库演进与双路无损迁移（Room `v1 → v2` + DataStore）

### 3.1 迁移铁律
- `DoneListDatabase` 升级为 **`version = 2`**, `exportSchema = true`（导出 `app/schemas/com.donelist.app.data.local.DoneListDatabase/2.json` 并纳入 Git，完整保留 `1.json` 供迁移单测验证）。
- **严禁使用 `fallbackToDestructiveMigration()`**；在 `AppContainer` 中通过 `.addMigrations(MIGRATION_1_2)` 注册显式迁移。
- 保留 `habits` 表以完整兼容 v1.0.0 历史数据与回归查询；v2 新增数据默认走统一标签体系，不再强迫创建习惯模板。

### 3.2 `MIGRATION_1_2` 精确 SQL 与 Room 注解契约

> **强约束**：所有新增非空列在 Entity 上必须声明匹配的 `@ColumnInfo(defaultValue = ...)`，与 `MIGRATION_1_2` SQL 中的 `DEFAULT` 字面量逐字一致（字符串加单引号，布尔值用 `0`/`1`）。

#### 1. `focus_sessions` 新增列与数据归一化
| 列名 | SQL 定义与默认值 | `@ColumnInfo(defaultValue)` | 语义 |
| :--- | :--- | :--- | :--- |
| `reflection` | `TEXT NOT NULL DEFAULT ''` | `""` | 本段专注心得感受 |
| `ai_intensity` | `REAL NOT NULL DEFAULT 1.0` | `"1.0"` | AI/手动强度系数 $I \in [0.65, 1.35]$ |
| `ai_intensity_reason` | `TEXT NOT NULL DEFAULT ''` | `""` | 强度短评（≤40 Unicode code points） |
| `intensity_locked` | `INTEGER NOT NULL DEFAULT 0` | `"0"` | 用户手动调整强度后为 `1`，阻止异步 AI 覆盖 |
| `source` | `TEXT NOT NULL DEFAULT 'TIMER'` | `"TIMER"` | `TIMER` / `MANUAL` |
| `extraction_status` | `TEXT NOT NULL DEFAULT 'NONE'` | `"NONE"` | `NONE` / `PENDING` / `DONE` / `FAILED` |
| `revision` | `INTEGER NOT NULL DEFAULT 1` | `"1"` | 乐观并发修订号（改心得/标签/手动强度均 `+1`） |

- **历史模式归一化**：`MIGRATION_1_2` 执行 `UPDATE focus_sessions SET mode = 'COUNTDOWN' WHERE mode = 'POMODORO'`；`FocusMode` 枚举精简为 `COUNTDOWN`、`STOPWATCH`（或仅在迁移层统一归一化为 `COUNTDOWN`）。

#### 2. `done_records` 新增列与标签回填
| 列名 | SQL 定义与默认值 | `@ColumnInfo(defaultValue)` | 语义 |
| :--- | :--- | :--- | :--- |
| `tag` | `TEXT NOT NULL DEFAULT ''` | `""` | 统一标签 |
| `source_focus_id` | `TEXT DEFAULT NULL` | 无需（可空） | 提取来源专注段 UUID（新增索引 `idx_done_source_focus`） |
| `is_ai_extracted` | `INTEGER NOT NULL DEFAULT 0` | `"0"` | 是否 AI 自动提取 |
| `user_edited` | `INTEGER NOT NULL DEFAULT 0` | `"0"` | 用户手动编辑后置 `1`，保护不被二次提取覆盖 |

- **历史标签回填 SQL**（覆盖含已归档习惯，查不到回退 `''` 绝不写 `NULL`）：
  ```sql
  UPDATE done_records
  SET tag = COALESCE((SELECT h.name FROM habits h WHERE h.id = done_records.habit_id), '')
  WHERE habit_id IS NOT NULL;
  CREATE INDEX IF NOT EXISTS idx_done_source_focus ON done_records(source_focus_id);
  ```
- **索引保留**：完整保留现有 `idx_done_date`、`idx_done_habit_date`、`idx_focus_date`，新增 `idx_done_source_focus`。
- **记录形态兼容**：`RecordMode` 保持 `QUANTIFIABLE` / `MILESTONE` / `DURATION`；v2 自动提取项与极简一栏随手记统一落盘为 `RecordMode.MILESTONE`（`quantity = null`，携带 `milestoneLevel` 与 `difficultyScore`）。
- **历史统计完整保留**：`MIGRATION_1_2` **不改动** `daily_summaries` 的任何既有得分、效率或 `score_rules_version = 1`。

#### 3. 新增表 6：`unlocked_landmarks`（分支成长地图手动点亮档案）
```sql
CREATE TABLE IF NOT EXISTS unlocked_landmarks (
    node_id TEXT NOT NULL PRIMARY KEY,
    unlocked_at INTEGER NOT NULL,
    xp_snapshot INTEGER NOT NULL,
    focus_minutes_snapshot INTEGER NOT NULL,
    cost_stamps INTEGER NOT NULL
);
```

#### 4. 新增表 7：`hidden_tags`（隐藏的快捷推荐标签）
```sql
CREATE TABLE IF NOT EXISTS hidden_tags (
    tag TEXT NOT NULL PRIMARY KEY,
    hidden_at INTEGER NOT NULL
);
```

### 3.3 DataStore 与在途专注会话兼容迁移
- **`UserPreferencesStore`**：Json 解析开启 `ignoreUnknownKeys = true`，新增带默认值字段：
  - `colorPalette: ColorPalette = ColorPalette.EMERALD`
  - `countdownBreakReminder: Boolean = false`
- **`ActiveFocusStore`（双路兼容老版本在途番茄会话）**：
  - `ActiveFocus` 新增 `breakAfterFocus: Boolean = false`；
  - 读取持久化 JSON 时先解析为 `JsonObject`：若检测到旧字段 `"mode": "POMODORO"`，在反序列化前原地改写为 `"mode": "COUNTDOWN"` 并补入 `"breakAfterFocus": true`（若原本缺失），完整保留 `sessionId`、`phase`（`FOCUS`/`BREAK`）、`isRunning`、`accumulatedSeconds`、`partialMs`、`anchorElapsedMs`、`anchorWallMs`、`bootCount`、`pauseCount`、`resetCount`、`startedAtWallMs`；
  - 结束后的休息提示与开始休息校验统一判断 `timer.breakAfterFocus`（而非枚举），`start(..., phase = Phase.BREAK)` 允许 `mode == COUNTDOWN`。

---

## 4. 核心算法与业务引擎升级设计

### 4.1 专注与事项排序 Bug 根治（全链路正序）
1. **DAO 查询排序修正**：
   - `FocusSessionDao.forDay(day)`：`ORDER BY started_at ASC, ended_at ASC, id ASC`；
   - `DoneRecordDao.forDay(day)`：`ORDER BY completed_at ASC, id ASC`；
   - UI 展示流仍可按最新在上（`ORDER BY started_at DESC, ended_at DESC, id DESC`），并清晰标注每段起止时刻 `HH:mm – HH:mm`。
2. **摘要输入与指纹扩展**：
   - `FocusInput` 增加：`orderIndex: Int`（从 1 起）、`timeRange: String`（本地 `HH:mm-HH:mm`）、`reflection: String`、`aiIntensity: Double`、`source: FocusSource`；
   - `ScoredTask` 增加：`completedTime: String`（`HH:mm`）、`tag: String`、`sourceFocusOrder: Int?`（按已排序专注列表 UUID 映射生成）；
   - 新增字段全部纳入 `SummaryContext.payload()` 与 SHA-256 指纹计算；
   - DeepSeek 提示词显式约束按 `orderIndex` 与 `timeRange` 时间先后顺序回顾，严禁颠倒；`OfflineAiEngine.generateDailySummary` 同步改为按正序简要串联各段专注与成果。

### 4.2 专注心得 AI 分析引擎（强度评估 + 自动提取 Done + 并发防竞态）

#### 1. `AiEngine.analyzeFocusReflection` 契约
- 输入 `FocusReflectionInput`：`tag`, `actualSeconds`, `pauseCount`, `resetCount`, `source`, `reflection`, `timeRange`；
- 输出 `FocusAnalysisResult`：
  - `intensity: Double`（钳位 `[0.65, 1.35]`）
  - `intensityReason: String`（截断 ≤ 40 Unicode code points）
  - `extractedTasks: List<ExtractedTaskItem>`（0..3 条，每条含非空 `title` ≤30 codePoints、`detailNote`、`difficulty ∈ [0.6, 2.0]`、`milestoneLevel`、`reason` ≤40 codePoints）；
- **DeepSeek 在线客户端**：调用 `deepseek-flash`（`response_format: json_object`, `max_tokens = 420`, 读取超时 15s），严格验证 JSON 类型与范围，异常透传 `CancellationException` 并绑定 `Call.cancel()`；
- **纯离线兜底引擎（`OfflineAiEngine.analyzeFocusReflection`）**：
  - 结合正负向心流关键词（正向：投入/专注/顺利/攻克/跑通/推导/高效/沉浸；负向：走神/分心/刷手机/困/卡壳很久/低效/断断续续）与文本密度给出 `intensity ∈ [0.75, 1.25]` 与短评；
  - 按中文标点/连接词切分行动短句，过滤纯情绪句，提取 1～3 条成果短语（极短心得结合 `tag` 生成 1 条），并调用离线难度评估器赋分。

#### 2. 状态机、并发防竞态与手编保护（`FocusRepository.saveReflection`）
- **明确状态机（`ExtractionStatus`）**：
  - 空心得（`reflection.isBlank()`）→ `NONE`；
  - 纯离线或未配 Key，离线初评提交完毕 → 直接 `DONE`；
  - 在线模式已提交离线初评、后台 DeepSeek 分析进行中 → `PENDING`；
  - 在线分析成功提交 → `DONE`；
  - 在线分析失败（网络/HTTP/格式错误）→ **完整保留已提交离线成果**，状态置 `FAILED`（UI 显示轻量重试按钮，不影响当前记录使用）；
  - 应用启动恢复或导入恢复若发现遗留 `PENDING` → 自动收敛为 `DONE`（避免进程被杀后永久显示“分析中”）。
- **同步离线初评 + 异步在线终评共用同一套手编保护逻辑**：
  - 标准化去重规则：`fun normalizeTitle(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")`；
  - **保存心得（同步 Room 事务内，持 `importMutex`）**：
    1. 校验原专注存在，递增 `revision = old.revision + 1`，更新 `reflection`；
    2. 若心得为空：删除 `source_focus_id = :id AND is_ai_extracted = 1 AND user_edited = 0` 的未手编子项；设置 `extraction_status = NONE`；若 `!old.intensityLocked`，重置 `ai_intensity = 1.0`, `ai_intensity_reason = ""` 并按 `flow_state` 重算 `efficiency_factor`；
    3. 若心得非空：先用 `OfflineAiEngine.analyzeFocusReflection` 计算初评；若 `!old.intensityLocked` 更新 `ai_intensity`、`ai_intensity_reason` 并重算 `efficiency_factor`；删除未手编旧提取项，查询该专注下保留的 `user_edited = 1` 项的标准化标题集合，跳过重复项后插入新提取项（`completedAt = session.endedAt`, `dateKey = session.dateKey`, `tag = session.tag`, `sourceFocusId = session.id`, `isAiExtracted = true`, `userEdited = false`）；状态置 `if (onlineEnabled) PENDING else DONE`；
    4. 同事务重算当日统计（`score_rules_version = 2`），事务提交后**立即**触发 `RealtimeSummaryCoordinator`、自动滚动快照与微件刷新（不等待在线完成！）。
  - **异步在线终评（不持有 `importMutex` 执行网络请求！）**：
    1. 在独立的 `SupervisorJob` 协程作用域中调用 `DeepSeekAiClient.analyzeFocusReflection()`（严格透传 `CancellationException`，绝不降级离线脏写）；
    2. 网络返回后，在 Room 事务内重新读取该 `focus_sessions`：若记录已被删除或 `current.revision != expectedRevision`，直接丢弃结果；
    3. 否则：仅当 `!current.intensityLocked` 时更新 `ai_intensity`/`ai_intensity_reason`/`efficiency_factor`；用同一套去重与 `user_edited = 1` 保护逻辑替换未手编提取项；置 `extraction_status = DONE`；同事务重算当日统计；事务外触发总结、快照与微件刷新；
    4. 若发生非取消异常，仅当 `revision == expectedRevision && extraction_status == PENDING` 时更新状态为 `FAILED`；
    5. **`AppContainer.cancelPendingTasks()` 必须同步取消并等待 `focus.cancelPending()` 结束**（在 `importMutex` 持有前或通过非互斥作用域取消，彻底避免死锁与跨导入污染！）。
- **手编保护与删除防孤儿契约**：
  - `DoneRepository.edit` 编辑记录时，强制从数据库旧行继承 `sourceFocusId` 与 `isAiExtracted`，并在保存时**强制置 `userEdited = true`**（绝不依赖 UI 传参）；
  - 删除某段 `focus_sessions` 时，在同一 Room 事务内：① 删除 `source_focus_id = :id AND is_ai_extracted = 1 AND user_edited = 0`；② 将 `source_focus_id = :id AND user_edited = 1` 更新为 `source_focus_id = NULL, is_ai_extracted = 0`（保留用户手编成果并转为独立 Done 记录，彻底杜绝孤儿外键）；③ 删除专注行并重算当日统计。

### 4.3 行动力模型 v2.0（强度优先级 + 效率区间 + 单段防刷分）

`ActionScoreConfig` 升级为 `SCORE_RULES_VERSION = 2`：
- **效率边界扩展（严格包含 v1 区间，历史值无需截断）**：
  - 单段 `EFFICIENCY_MIN = 0.65`, `EFFICIENCY_MAX = 1.35`（v1 为 `0.70..1.20`）；
  - 每日 `DAILY_EFFICIENCY_MIN = 0.70`, `DAILY_EFFICIENCY_MAX = 1.35`（v1 为 `0.75..1.20`）；
  - 单段提取饱和常量：`FOCUS_EXTRACT_CAP = 48.0`。
- **单段专注强度来源优先级（互斥，绝不双乘！）**：
  1. `intensityLocked == true`（用户手动调整锁定）→ 使用 `aiIntensity`；
  2. 否则若 `reflection.isNotBlank()` 且 `extractionStatus != NONE`（已有有效心得初评或终评，即使 `aiIntensity == 1.0` 亦有效）→ 使用 `aiIntensity`；
  3. 否则 → 使用原 `flowState` 系数（`HIGH_FLOW = 1.15`, `STEADY = 1.00`, `DISTRACTED = 0.85`）。
- **客观稳定性 $e_{\text{obj}}$**：`source == MANUAL` 时固定 `1.00`；`source == TIMER` 时沿用 `(0.75 + 0.25 * c_j) * stability`；最终单段效率 $e_j = \text{clamp}(e_{\text{obj}} \cdot I_j,\; 0.65,\; 1.35)$。
- **单段防拆分刷分分组顺序**：
  1. 先剥离所有 `sourceFocusId != null` 的记录（**包含仍关联该专注的 `userEdited = true` 记录**，防改标题绕过上限），按 `(dateKey, sourceFocusId)` 分组，组内求和 $U_f = \sum S_i$ 后应用单段饱和 $48.0 \cdot (1 - e^{-U_f / 48.0})$；
  2. 剩余 `sourceFocusId == null` 记录沿用 v1 逻辑（同日同非空 `habitId` 量化/时长型合并饱和，临时/阶段型按条累加）。
- **当日最终行动力**：$A_{\text{raw}} = S_{\text{tasks}} \cdot E_{\text{focus}} + S_{\text{focus\_base}}$，映射为 `0..100` 饱和整数（公式结构与 v1 一致，仅 `E_focus` 范围扩大至 `[0.70, 1.35]`）。

### 4.4 日 / 周 / 月平均行动力与「动量加速（`MomentumEngine`）」

纯函数、按时间正序逐日计算（确定且幂等）：
- **滚动平均仪表（基于自然日闭区间，缺失日补 `0`，分母固定 `7` / `30`）**：
  - `todayScore`：当日行动力（`0..100`）；
  - `weeklyAvg`：`[today - 6, today]` 共 7 天均值；
  - `monthlyAvg`：`[today - 29, today]` 共 30 天均值；
  - `displayHighEnergyStreak`：连续满足 `actionScore >= 60` 且活跃的天数（若今日尚未达 60，展示时允许回看截至昨日的连续天数，但**今日实际加速倍率绝不借用昨日连续奖励**）。
- **逐日加速成长值入账（兼顾非活跃但有行动分日期，完全兼容 v1 语义）**：
  - 遍历从最早记录日至 `today` 的每一天 $d$：
    - 活跃日判定沿用 `StreakEngine.isActive(doneCount, focusSeconds)`（`doneCount > 0 || focusSeconds >= 900`）；
    - 基础分：若该日活跃，基础分 = `actionScore(d) + 15`；若非活跃但 `actionScore(d) > 0`（如 1~14 分钟纯专注日），基础分 = `actionScore(d)`（绝不丢分！）；否则基础分 = `0`；
    - 连续高能追踪：仅当日活跃且 `actionScore(d) >= 60` 时 `highStreak++`，否则（空日、低分日、缓冲盾日）`highStreak = 0`；
    - 当日倍率 `multiplier(d)`（仅在基础分 $> 0$ 时生效）：
      - 连续高能加成：`highStreak >= 7` → `+0.25`；`highStreak in 3..6` → `+0.15`；否则 `0.0`；
      - 周均加成（闭区间 `[d-6, d]`）：`avg7 >= 70.0` → `+0.15`；`avg7 >= 55.0` → `+0.10`；否则 `0.0`；
      - 月均加成（闭区间 `[d-29, d]`）：`avg30 >= 50.0` → `+0.10`；否则 `0.0`；
      - `multiplier(d) = (1.0 + streakBonus + avg7Bonus + avg30Bonus).coerceAtMost(1.50)`；
    - 当日入账 `dayXp(d) = round(baseXp(d) * multiplier(d))`；
  - **语义明确**：未来任何低分/停记日绝不影响历史已计算日期的倍率与入账；若用户主动删除/修改过去记录，系统会基于真实剩余流水重新计算。

### 4.5 自由探索分支成长地图、探索星印与具象换算（`GrowthMapEngine` v2.0）

#### 1. 精确 16 座地标 & 12 枚探索星印（100% 严格对齐）
- **12 枚星印累计 XP 阈值表**：`[80, 200, 360, 560, 820, 1140, 1520, 1980, 2520, 3150, 3900, 4800]`；超过 `4800 XP` 后每 `+1500 XP` 进阶「星途 · 第 N 环」（永不封顶）。
- **全部 16 座固定地标节点（`node_id` 永不变更）**：
  - **主干起点（2 座，共耗 1 印）**：
    1. `camp_start`（启程营地，默认已点亮，`cost = 0`，父：`[]`）
    2. `trail_dawn`（晨光林径，`cost = 1`，父：`[camp_start]`）
  - **分支 A · 深研山脉（3 座，共耗 3 印）**：
    3. `mountain_study`（迷雾书斋，`cost = 1`，父：`[trail_dawn]`）
    4. `mountain_steps`（静思石阶，`cost = 1`，父：`[mountain_study]`）
    5. `mountain_ridge`（观星山脊，`cost = 1`，父：`[mountain_steps]`）
  - **分支 B · 恒心溪谷（3 座，共耗 3 印）**：
    6. `valley_ferry`（静溪渡口，`cost = 1`，父：`[trail_dawn]`）
    7. `valley_bridge`（苔石长桥，`cost = 1`，父：`[valley_ferry]`）
    8. `valley_station`（松风驿站，`cost = 1`，父：`[valley_bridge]`）
  - **分支 C · 洞察星廊（3 座，共耗 3 印）**：
    9. `corridor_pavilion`（微光笔亭，`cost = 1`，父：`[trail_dawn]`）
    10. `corridor_echo`（回声石窟，`cost = 1`，父：`[corridor_pavilion]`）
    11. `corridor_aurora`（极光观测站，`cost = 1`，父：`[corridor_echo]`）
  - **主干汇合终站（2 座，共耗 2 印；任一分支终点点亮即可进入！）**：
    12. `summit_beacon`（苍穹灯塔，`cost = 1`，父：`[mountain_ridge, valley_station, corridor_aurora]`）
    13. `summit_starfield`（无垠星原，`cost = 1`，父：`[summit_beacon]`）
  - **成就秘境彩蛋（3 座，达成条件即可免费手动点亮，`cost = 0`）**：
    14. `secret_lantern`（沉潜灯塔）：累计有效专注 `>= 600` 分钟；
    15. `secret_monolith`（思辨石碑）：累计专注心得 + 费曼复盘总数 `>= 10` 篇；
    16. `secret_peak`（破晓峰巅）：历史最高单日行动力 `>= 80` 分。
- **解锁与星印超支处理规则**：
  - 常规地标可解锁条件：`nodeId !in unlocked` 且 `parents.any { it in unlocked }` 且 `availableStamps >= 1`；
  - 秘境地标可解锁条件：`nodeId !in unlocked` 且对应成就条件达成（消耗 0 印）；
  - **已点亮地标永久保留，绝不因删记录或跨设备合并撤销**；`spentStamps` 永远按当前已点亮节点集合的固定成本重新统计（`unlocked.sumOf { cost(it) }`），可用余额 = `max(0, earnedStamps - spentStamps)`，超支部分由后续新赚星印自然抵消。

#### 2. 具象化现实成就换算（`AchievementMetaphorEngine`）
基于真实累计专注总分钟 `M`、总完成件数 `D`、总心得/复盘数 `R` 与前 2 个真实高频标签动态换算，支持点击切换 3 种视角（科研学习 / 人文阅读 / 耐力运动），并直接展示用户个人高频标签累计分钟数。

---

## 5. 专注模块、补录与快捷标签池

### 5.1 合并倒计时与番茄 + 正计时满 1 分钟阈值提示
- 顶部模式切换精简为 2 项：**`倒计时` / `正计时`**；
- **倒计时**：预设 `15/25/45/60m` + 自定义 `1..240m` + 紧凑开关「结束后提示休息（X 分钟）」（绑定 `countdownBreakReminder`）；
- **正计时**：计时环下方全程展示清晰阈值提示：
  - 未开始：`正计时满 1 分钟后计入专注记录`
  - 运行 `< 60s`：`还差 ${60 - elapsed} 秒计入有效专注`
  - 运行 `>= 60s`：`已达计入阈值，可随时结束并记录`

### 5.2 标签快捷池（`TagHistory`）
- 聚合 `focus_sessions.tag` + `done_records.tag` + 未归档 `habits.name`（trim 非空），过滤 `hidden_tags`，按最近使用时间优先 + 频次排序取前 10；
- 专注页、补录弹窗与今日随手记共用该横向快捷胶囊栏；输入时实时过滤；长按胶囊可确认隐藏（仅写 `hidden_tags`，不动历史记录）。

### 5.3 自定义补录专注（`FocusRepository.addManualSession`）
- 入口：专注页右上角 **`＋ 补录`** 及今日随手记弹窗顶部切换；
- **精确字段与校验契约**：
  - 固定 `source = FocusSource.MANUAL`、`mode = FocusMode.COUNTDOWN`、`plannedSeconds = actualSeconds`、`pauseCount = 0`、`resetCount = 0`；
  - 有效时长按真实起止时刻差校验 **`60..28800` 秒（`1..480` 分钟）**（独立于实时计时器 `1..240`m 限制）；
  - 所选日期为**结束日期**（不可大于今天，且 `endedAt <= now`）；若结束时刻早于开始时刻（跨午夜，如 `23:40 → 00:20`），开始日期自动回退一天，`dateKey` 严格按结束日期归属；
  - `updatedAt = System.currentTimeMillis()`（避免旧时间戳在合并时落败）；
  - 若填写心得，保存后立即同步执行离线初评与提取（`completedAt = endedAt`）并在在线模式触发后台 DeepSeek 终评。

---

## 6. 视觉、5 套主题色、微动效与全新应用图标

### 6.1 5 套高级主题配色（主界面顶栏调色盘一键切换）
- `EMERALD`（苔藓翡翠，默认）、`OCEAN`（深海靛青）、`TERRACOTTA`（陶土琥珀）、`WISTERIA`（暮光紫藤）、`GRAPHITE`（极简石墨），每套独立精调浅色与深色双套色板；
- `DoneListTheme` 对核心颜色施加 `animateColorAsState(tween(320))` 平滑渐变；
- 主界面顶栏设置图标左侧放置极简 **调色盘按钮**，弹出轻量底部面板（5 个双色预览圆点 + 跟随系统/浅色/深色），一键即时切换。

### 6.2 流畅微动效规范
- 核心数值与进度：`animateIntAsState` / `animateFloatAsState(spring(dampingRatio = 0.78f, stiffness = 260f))`；
- 页面与卡片：NavHost 一级 Tab 切换 `fadeIn(220ms) + slideInHorizontally`；心得整理卡/拆解卡/休息卡统一 `AnimatedVisibility` + `animateContentSize()`；
- 专注呼吸环：运行态柔和外缘呼吸光晕；
- 独立全屏成长地图：支持单指平移 + 双指缩放（`0.75f..1.8f`）+ 一键居中按钮；手动点亮地标触发 `650ms` 路径流光蔓延 + 节点光晕涟漪 + 触觉震动（`HapticFeedbackType.LongPress`）。

### 6.3 全新 Adaptive Icon 矢量图标
- 资源：`ic_launcher_background.xml`、`ic_launcher_foreground.xml`、`ic_launcher_monochrome.xml`、`mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml`；
- `AndroidManifest.xml` 显式配置 `android:icon="@mipmap/ic_launcher"` 与 `android:roundIcon="@mipmap/ic_launcher_round"`；
- 视觉：108×108dp 安全区内绘制苔藓翡翠柔角渐变底 + 暖宣纸白舒展一笔完成弧勾 + 右上角暖琥珀微光四角星。

---

## 7. 跨版本备份升级与严格校验（`backupSchemaVersion = 2`）

- `BACKUP_SCHEMA_VERSION = 2`，`BackupData` 完整覆盖 7 张表（新增 `unlockedLandmarks`, `hiddenTags`）与扩展后的 `UserPreferences`（仍严格脱敏不含 `aiApiKey`）。
- **`BackupSchemaMigrator.migrate(root, localHabitNames)`（JSON 树层迁移）**：
  - `backupSchemaVersion == 1` → 先在 `JsonObject` 层逐字段补齐所有 v2 字段（包含显式 `sourceFocusId = JsonNull`、`doneRecords.tag` 从导入 `habits` + `localHabitNames` 回填、`mode == "POMODORO"` 归一化为 `"COUNTDOWN"`、补齐 `unlockedLandmarks = []` / `hiddenTags = []` / `preferences.colorPalette = "EMERALD"` / `preferences.countdownBreakReminder = false`、`backupSchemaVersion = 2`），再解码执行 `BackupValidator.checkShape` 与全量语义校验；
  - 高于 `2` 的未知版本直接拒绝。
- **`BackupValidator` v2 新增校验**：
  - `focusSessions`：`efficiencyFactor ∈ [0.65, 1.35]`、`aiIntensity ∈ [0.65, 1.35]`、`aiIntensityReason ≤ 40 codePoints`、`revision > 0`、`actualSeconds <= 28800`（手动补录允许至 480 分钟）；
  - `doneRecords`：非空 `sourceFocusId` 必须在最终有效专注集合中存在，且 `record.dateKey == session.dateKey`；
  - `dailySummaries`：`focusEfficiency ∈ [0.70, 1.35]`；
  - `unlockedLandmarks`：合法固定 `nodeId`、无重复主键、成本与节点定义严格匹配、快照非负、已解锁常规节点父链从 `camp_start` 可达；
  - `hiddenTags`：trim 非空、无重复主键、`hiddenAt >= 0`。
- **导入重算与合并边界（绝不无意改写 v1 历史得分）**：
  - `REPLACE_ALL`：清空全部 7 表写入新数据；**保留导入中已有且统计计数一致的 `daily_summaries` 得分快照与 `score_rules_version`**，仅对缺失摘要行或计数不一致的残缺日期重建统计列（仍保护手写正文）；
  - `MERGE_BY_UUID`：
    - `habits` / `done_records` / `focus_sessions` 按 `id` 与 `updatedAt` 较新胜出；
    - `unlocked_landmarks` 按 `nodeId` 合并保留 `unlockedAt` 较早者（自动确保 `camp_start` 存在）；
    - `hidden_tags` 按 trim 后 `tag` 合并保留 `hiddenAt` 较新者；
    - **仅对本次合并实际导致 `done_records` 或 `focus_sessions` 发生增/改/跨日迁移的 `dateKey`（含跨日冲突的新旧两日）按 v2 重算统计列**，未发生流水变动的日期完整保留原得分、原效率与原 `score_rules_version`（重复合并同一备份 100% 幂等）；
    - 手写总结保护与 `streak_shield_logs` 重放沿用 v1 规则；
    - 导入前 `cancelPendingTasks()` 同步取消并等待 Done 难度、Focus 心得分析、实时总结三类异步任务全部结束。

---

## 8. v2.0 分阶段开发与验收里程碑

所有编码在独立 Git Worktree 中按以下 3 个阶段推进，每阶段完成后由程序员自测提交，架构师逐阶段验收：

| 阶段 | 交付内容 | 必须通过的验收门禁 |
| :--- | :--- | :--- |
| **v2-M1** | `versionCode = 2` / `versionName = "2.0.0"`、Room `version = 2` + `MIGRATION_1_2` + `2.json` Schema、`ActiveFocusStore` 旧 `POMODORO` 兼容、Backup `v1→v2` JSON 树迁移与严格校验（7 表全覆盖 + 仅变更日重算 + 历史分数不改写）、专注/Done 正序排序修复、`ActionScoreEngine` v2（效率新区间 + 强度优先级 + 单段防刷分）、`MomentumEngine`（日/周/月均 + 最高 `1.50x` 逐日累积）、`GrowthMapEngine` v2（精确 16 站 / 12 星印 / 3 秘境 / 超支兼容）+ `AchievementMetaphorEngine`、常用标签池与 `FocusRepository.addManualSession` | 固化真实 `v1.0.0` JSON 样本与 `1.json` Schema 测试：覆盖真实 SQLite `v1→v2` 迁移（含 `POMODORO` 归一化与归档习惯 `tag` 回填）、`ActiveFocusStore` 旧会话恢复、`v1` 备份包导入 `v2` 无损、重复合并幂等且不改写未变日历史分、`sourceFocusId` 同日引用校验、星印超支保留、`MomentumEngine` 1~14 分钟日与连高能/不借用昨日校验、`ActionScoreEngine` v2 单段防刷分与强度互斥、补录跨午夜与 480m 校验；`assembleDebug` 绿灯 |
| **v2-M2** | 双模 AI 心得分析（`DeepSeekAiClient` & `OfflineAiEngine` `analyzeFocusReflection`）、`FocusRepository.saveReflection`（同步离线初评 + 异步在线终评 + 状态机与 `PENDING` 恢复收敛 + 标准化标题去重 + `user_edited` 强制保护 + 删专注转独立成果防孤儿 + 导入取消防死锁）、`RealtimeSummaryCoordinator` & `OfflineAiEngine` 按时间正序与 `timeRange` 严格总结 | 新增 AI 心得 JSON 解析与离线提取单测、并发改心得/删专注/重复触发不覆盖不复活单测、`DoneRepository.edit` 强制 `user_edited = true` 保护与删专注解除外键不留孤儿单测、清空心得与 `PENDING` 恢复收敛单测、导入取消心得分析防跨导入污染单测、多段专注严格正序总结单测；全量单测与 `assembleDebug` 绿灯 |
| **v2-M3** | 5 套主题色板 + 顶栏调色盘平滑渐变切换 + 物理微动效体系、专注页重构（合并倒计时/番茄开关 + 正计时满 1 分钟全程阈值提示 + 历史快捷标签胶囊与长按隐藏 + `＋ 补录`弹窗 + 结束后心得整理卡）、今日页重构（极简一栏随手记 + 自动提取事项展示与手编编辑）、回顾页适配（按日历/按标签趋势/心得与复盘）、**全新独立全屏可平移缩放分支成长地图**（日/周/月均 + 动量加速徽标 + 星印手动点亮流光仪式 + 具象成就换算卡）、全新 Adaptive Icon 矢量图标与 Manifest 图标配置、全局视觉精修 | 扩展 Compose/Robolectric 端到端 UI 回归（涵盖顶栏换色、正计时阈值提示、补录专注、提交心得自动提取、极简一栏随手记、全屏分支成长地图手动点亮地标与秘境）；全量单测双变体 100% 通过；Debug 与未签名 Release APK 构建与 Manifest 核查通过 |

---

## 9. 验收红线

1. **老数据 100% 无损继承**：`MIGRATION_1_2` 与 Backup `v1→v2` 均经真实 v1 样本自动化验证；同包名 + 同固定 Release Keystore 保证覆盖升级零失败。
2. **绝不产生专注倒序**：DAO、AI Payload、指纹与离线总结四层均严格按 `started_at ASC` + 显式时间段。
3. **并发与手编零破坏**：心得分析、难度评测与实时总结全量接入 `cancelPendingTasks()`，严格透传 `CancellationException`，用户手编总结与手编提取事项全链路受保护。
