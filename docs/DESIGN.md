# DoneList v2.1 详细技术与产品设计文档（DESIGN.md）

> **版本与状态**：`v2.1.0`（`versionCode = 3`）**设计定稿 · 已完成只读审核与复核**

> **演进基线**：基于已发布的 `v2.0.0`（Tag `v2.0.0` / commit `8f05d81`）增量升级；**强制保障 `v1.0.0` 与 `v2.0.0` 本地数据库及 JSON 备份 100% 无损继承**。

> **开发基线约束**：审核整合定稿并提交至 `master` 后，本文档为 v2.1 编码、分阶段验收与全局验收的唯一基线；严禁擅自扩充未约定功能或引入多余抽象。

---

## 1. v2.1 产品升级目标与边界

### 1.1 已确认的产品决策
1. **定位不变**：纯粹 DoneList（不做待办清单、无 DDL 催促、无逾期标红、无未完成焦虑）。导入的外部周计划定位为 **「本周行动蓝图 & AI 难度校准参考系」**。
2. **多轨道并存与多次整合**：支持同一周从多个独立外部对话（例如「算法·轻量版」+「期末五科」）**多次导入或一次多选多个 `.donelist.json` 批量导入**，按轨道（`sourceKey`）共存、按任务编号（`code`）幂等原地更新，**绝不相互覆盖或破坏历史关联**。
3. **无侵入伴生 JSON 工作流**：外部 AI 对话维持各自原有的 Obsidian `.md` 结构与维护习惯不变，仅额外同目录输出/同步一份 `.donelist.json` 伴生文件。
4. **纯手动同构支持**：不依赖 AI 也能用——用户可手动新建轨道、逐条增删改周任务；表单采用「极简必填 + 可展开进阶校准」，底层字段与伴生 JSON 100% 同构对齐。
5. **取消强制「主线 CORE +10%」行动力加权**：评分保持客观公平（`ActionScoreConfig` 公式与边界不变）；优先级拆解为纯粹的筛选与决策标签：**重要度 `priority`（必做 / 普通 / 选做）** + **精力档 `energyLevel`（高脑力 / 中等 / 低耗能）**。
6. **`externalStatus = DONE` 仍可补充专注记录**：重导时 `.md` 中已勾 `[x]` 的项自动显示为柔和灰勾「外部已完成」（**不伪造专注流水或虚增 XP/行动力**），点击后仍可随时「去专注」或「补录专注」。
7. **底部栏新增第 5 个 Tab「蓝图」**：`今日` · **`蓝图`** · `专注` · `回顾` · `成长`（均为两字标签，符合 Material 3 NavigationBar 最多 5 项规范）。
8. **Obsidian 轻量双向回传**：支持一键复制「本周战报（Markdown）」与单条/单段「Obsidian 速记行」，方便回填主对话与速记表。

### 1.2 保留不变的 v2.0 红线基线
- **应用标识与签名**：`com.donelist.app`（Debug `com.donelist.app.debug`），沿用 `E:\.donelist-signing\donelist-release.jks`，`android:allowBackup="false"`；
- **工具链与依赖**：维持 `compileSdk = 34`, `targetSdk = 34`, `minSdk = 29`, JDK 21 / `JvmTarget.JVM_17`, Gradle `8.10.2`, AGP `8.7.2`, Kotlin `2.1.0`, Room `2.7.0`, Compose BOM `2025.01.01`, Navigation `2.8.5`, DataStore `1.1.1`, Serialization `1.7.3`, OkHttp `4.12.0`（**不新增任何第三方依赖**）；
- **既有核心引擎保持稳定**：5 套主题色板、Adaptive Icon、全链路专注时间正序、`MomentumEngine`（日/周/月均 + 最高 `1.50x`）、16 站/12 星印/3 秘境 `GrowthMapEngine`、`ActionScoreConfig` v2（`SCORE_RULES_VERSION = 2`、效率 `[0.65, 1.35]` / `[0.70, 1.35]`、单段防刷分 `48.0`）、手编 `user_edited` 与手写总结保护均保持不变。
- **版本升级**：`app/build.gradle.kts` 升级为 `versionCode = 3`、`versionName = "2.1.0"`。

---

## 2. 数据库演进与迁移（Room `v2 → v3` + DataStore）

### 2.1 迁移铁律
- `DoneListDatabase` 升级为 **`version = 3`**, `exportSchema = true`（保留 `1.json`、`2.json`，新增 `3.json` 纳入 Git）；
- **严禁使用 `fallbackToDestructiveMigration()`**；在 `AppContainer` 中注册 `.addMigrations(MIGRATION_1_2, MIGRATION_2_3)`；
- 与现有表风格一致，关联字段（`plan_id`、`plan_item_id`）**不声明 SQLite `FOREIGN KEY` 约束**，统一在仓储层事务与 `BackupValidator` 中保证引用一致性，避免批量导入/合并因写入顺序报错。

### 2.2 `MIGRATION_2_3` 精确 SQL 与 Entity 注解契约

> 所有新增非空列在 Entity 上的 `@ColumnInfo(defaultValue = ...)` 必须与 SQL `DEFAULT` 字面量逐字一致。

#### 1. 新增表 8：`weekly_plans`（一条轨道的某一周）
```sql
CREATE TABLE IF NOT EXISTS weekly_plans (
    id TEXT NOT NULL PRIMARY KEY,
    source_key TEXT NOT NULL,
    source_label TEXT NOT NULL,
    week_start TEXT NOT NULL,
    week_end TEXT NOT NULL,
    week_theme TEXT NOT NULL DEFAULT '',
    weekly_context TEXT NOT NULL DEFAULT '',
    total_budget_minutes INTEGER DEFAULT NULL,
    raw_json TEXT NOT NULL DEFAULT '',
    is_manual INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_plan_source_week ON weekly_plans(source_key, week_start);
CREATE INDEX IF NOT EXISTS idx_plan_week_range ON weekly_plans(week_start, week_end);
```

#### 2. 新增表 9：`plan_items`（轨道内任务项）
```sql
CREATE TABLE IF NOT EXISTS plan_items (
    id TEXT NOT NULL PRIMARY KEY,
    plan_id TEXT NOT NULL,
    code TEXT NOT NULL,
    group_name TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL,
    tag TEXT NOT NULL DEFAULT '',
    priority TEXT NOT NULL DEFAULT 'NORMAL',
    energy_level TEXT NOT NULL DEFAULT 'MEDIUM',
    estimated_minutes INTEGER NOT NULL DEFAULT 60,
    difficulty_anchor REAL NOT NULL DEFAULT 1.0,
    difficulty_context TEXT NOT NULL DEFAULT '',
    substeps_json TEXT NOT NULL DEFAULT '[]',
    done_criteria TEXT NOT NULL DEFAULT '',
    suggested_window TEXT NOT NULL DEFAULT '',
    external_status TEXT NOT NULL DEFAULT 'PENDING',
    external_note TEXT NOT NULL DEFAULT '',
    is_archived INTEGER NOT NULL DEFAULT 0,
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_plan_item_plan_code ON plan_items(plan_id, code);
CREATE INDEX IF NOT EXISTS idx_plan_item_plan_order ON plan_items(plan_id, sort_order);
```

新增枚举（放入 `domain/model/Types.kt`）：
- `enum class PlanPriority { MUST, NORMAL, OPTIONAL }`
- `enum class EnergyLevel { HIGH, MEDIUM, LOW }`
- `enum class PlanItemStatus { PENDING, DONE }`

#### 3. `focus_sessions` 新增列与索引
| 列名 | SQL 定义与默认值 | `@ColumnInfo(defaultValue)` | 语义 |
| :--- | :--- | :--- | :--- |
| `plan_item_id` | `TEXT DEFAULT NULL` | 无需（可空） | 关联 `plan_items.id`（可选） |
| `matched_substeps_json` | `TEXT NOT NULL DEFAULT '[]'` | `"'[]'"` | 本次推进的子步骤文本快照 JSON `List<String>` |
| `plan_match_locked` | `INTEGER NOT NULL DEFAULT 0` | `"0"` | 用户显式选择计划项或显式选择“不挂靠”后置 `1`，阻止异步 AI 覆盖 |

```sql
ALTER TABLE focus_sessions ADD COLUMN plan_item_id TEXT DEFAULT NULL;
ALTER TABLE focus_sessions ADD COLUMN matched_substeps_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE focus_sessions ADD COLUMN plan_match_locked INTEGER NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS idx_focus_plan_item ON focus_sessions(plan_item_id);
```

#### 4. `done_records` 新增列与索引
| 列名 | SQL 定义与默认值 | `@ColumnInfo(defaultValue)` | 语义 |
| :--- | :--- | :--- | :--- |
| `plan_item_id` | `TEXT DEFAULT NULL` | 无需（可空） | 关联 `plan_items.id`（随专注提取继承或独立匹配） |
| `matched_substeps_json` | `TEXT NOT NULL DEFAULT '[]'` | `"'[]'"` | 本条推进的子步骤文本快照 JSON `List<String>` |

```sql
ALTER TABLE done_records ADD COLUMN plan_item_id TEXT DEFAULT NULL;
ALTER TABLE done_records ADD COLUMN matched_substeps_json TEXT NOT NULL DEFAULT '[]';
CREATE INDEX IF NOT EXISTS idx_done_plan_item ON done_records(plan_item_id);
```

> **子步骤快照设计说明**：`matched_substeps_json` 存子步骤文本（而非 0-based 下标），避免周中重导增删或重排 `substeps` 后历史记录高亮错位或失真。

#### 5. 历史数据与 `daily_summaries` 保护
- `MIGRATION_2_3` **不修改** 任何已有 `focus_sessions`、`done_records`、`daily_summaries`、`unlocked_landmarks`、`hidden_tags` 行的值与得分版本。

### 2.3 `ActiveFocusStore` 与标签池扩展
- **`ActiveFocus`** 新增字段：`val planItemId: String? = null` 和 `val planMatchLocked: Boolean = false`（带默认值，旧版持久化 JSON 无缝反序列化）。
- 专注计时结束/到期落盘 `FocusSession` 时：
  - 若 ID 为空，原样保留显式不挂靠的锁。若 `timer.planItemId != null`，在写入事务内校验该 `plan_items.id` 仍存在（防计时期间用户删除计划项或导入备份）；
  - 存在 → 写入 `planItemId = timer.planItemId, planMatchLocked = true`；
  - 不存在 → 降级写入 `planItemId = null, planMatchLocked = false`，不产生悬空引用。
- **`TagHistoryDao.recent()`**：新增 `UNION ALL SELECT trim(tag, $WHITESPACE), updated_at FROM plan_items WHERE is_archived = 0`，仍严格过滤 `hidden_tags` 并取前 10；导入计划后未隐藏的非空标签参与去重排序，前 10 项出现在专注/补录/随手记快捷胶囊栏中。

---

## 3. 伴生 JSON 契约（`planSchemaVersion = 1`）与多选整合

### 3.1 外部伴生 JSON Schema
一个 `.donelist.json` 对应 **一条轨道的一周**：

```json
{
  "planSchemaVersion": 1,
  "sourceKey": "finals-2026-fall",
  "sourceLabel": "期末五科",
  "weekStart": "2026-12-14",
  "weekEnd": "2026-12-20",
  "weekTheme": "Ch1-3收官与硬件基础",
  "weeklyContext": "总预算42.5h，线代1.11早考，计系/数科/数构1.13考；按科内顺序推进。",
  "totalBudgetMinutes": 2550,
  "items": [
    {
      "code": "CS-4",
      "group": "计算机系统III",
      "title": "第二单元·第2章 逻辑运算和 ALU",
      "tag": "计系复习",
      "priority": "MUST",
      "energyLevel": "HIGH",
      "estimatedMinutes": 60,
      "difficultyAnchor": 1.45,
      "difficultyContext": "补码加减复用电路、两种溢出判别法、CLA 超前进位与逻辑/算术右移易混。",
      "substeps": [
        "P4–P5：默画补码加减复用电路并背两种溢出判别式",
        "P6–P8：对比行波进位与 CLA，区分逻辑/算术右移",
        "P9–P12：看懂 1 位与多位 ALU 控制选择结构"
      ],
      "doneCriteria": "白纸能默画补码加减复用电路并写出两种溢出判别式",
      "suggestedWindow": "周中整块",
      "externalStatus": "PENDING",
      "externalNote": ""
    }
  ]
}
```

### 3.2 `PlanJsonParser` 解析与校验规则（宽容围栏、严控结构）
1. **输入容错预处理**：
   - 去除可选 UTF-8 BOM；
   - 若整段文本含 Markdown 代码围栏，自动剥离外层围栏；若前后夹杂 AI 说明文字，仅接受可唯一定位的完整根对象，拒绝数组包裹、多个根对象和截断输入；
   - 解析必须为合法 `JsonObject`（拒绝注释、尾逗号）。
2. **字段与范围校验**（校验上限略宽松于给外部 AI 的提示建议，避免因多 2 个汉字误拒）：
   - `planSchemaVersion`：必填整数（非字符串），仅接受 `1`；`> 1` 提示升级 App；
   - `sourceKey`：trim 非空，`1..64` codePoints，禁止控制字符；
   - `sourceLabel`：trim 非空，`1..32` codePoints；
   - `weekStart` / `weekEnd`：合法 `YYYY-MM-DD`，`weekEnd >= weekStart`，含首尾共 `1..14` 天；
   - `weekTheme`：trim，默认 `""`，`<= 40` codePoints；
   - `weeklyContext`：trim，默认 `""`，`<= 300` codePoints；
   - `totalBudgetMinutes`：可选可空 `Int`，若非空须在 `0..10080`；
   - `items`：非空数组，`1..100` 项，文件内 `code`（trim 后）必须唯一；
   - 单项：
     - `code`：trim 非空，`1..48` codePoints；
     - `group`：可选默认 `""`，`<= 32` codePoints；
     - `title`：trim 非空，`1..64` codePoints；
     - `tag`：可选默认 `""`，`<= 24` codePoints；
     - `priority`：可选默认 `NORMAL`（`MUST` / `NORMAL` / `OPTIONAL`）；
     - `energyLevel`：可选默认 `MEDIUM`（`HIGH` / `MEDIUM` / `LOW`）；
     - `estimatedMinutes`：`Int` in `1..2880`；
     - `difficultyAnchor`：有限 `Double` in `0.6..2.0`；
     - `difficultyContext`：可选默认 `""`，`<= 240` codePoints；
     - `substeps`：可选默认 `emptyList()`，自动 trim 丢弃空串，最多 `10` 条，每条 `<= 120` codePoints；
     - `doneCriteria`：可选默认 `""`，`<= 160` codePoints；
     - `suggestedWindow`：可选默认 `""`，`<= 32` codePoints；
     - `externalStatus`：可选默认 `PENDING`（`PENDING` / `DONE`）；
     - `externalNote`：可选默认 `""`，`<= 160` codePoints。

### 3.3 多文件批量导入、预览 Diff 与幂等 Upsert（`PlanRepository`）
- **导入入口支持**：
  - `OpenMultipleDocuments()`（MIME 使用 `arrayOf("application/json", "text/plain", "*/*")`，兼容各手机文件管理器把 `.json` 标为 `application/octet-stream`）；
  - 粘贴文本（可连续追加进待导入队列，一次统一确认）；
  - 单个文件或批次内部分文件解析失败时：逐文件标明文件名与具体错误原因，用户可勾选/移除失败文件后继续导入其余合法文件。
- **同批次冲突检测**：同一批待导入列表中若出现两个相同的 `(sourceKey, weekStart)`，在预览页标黄并禁止同时确认（必须移除其中一份，杜绝静默覆盖）。
- **预览 Diff 统计**：每份合法文件与本地库按 `(sourceKey, weekStart)` 对比，展示：
  - `新建轨道` / `更新已有轨道`；
  - `新增 N` · `原地更新 M` · `归档保留 K（已有关联记录）` · `移除无关联旧项 R`。
- **事务内 Upsert 规则（持 `imports.mutex`）**：选中的合法文件一起提交，写前复查冲突及预览差异。预览后若覆盖或移除的内容变化，先刷新再确认。任一写入失败，整批回滚。
  1. 若 `(sourceKey, weekStart)` 已存在 → 复用 `plan.id` 与 `createdAt`，更新其余轨道元信息、`rawJson`、`isManual = false`、`updatedAt`；否则新建 `weekly_plans` 行；
  2. 对新 `items` 按 `(plan.id, code)` 匹配本地旧项：
     - **命中**：保留旧 `item.id` 与 `createdAt`，更新元数据、`externalStatus`、`externalNote`、`isArchived = false`、`sortOrder`、`updatedAt`（历史挂靠记录与累计专注分钟数 100% 保留）；
     - **未命中**：生成新 UUID 插入；
  3. 对新 JSON 中已消失的旧项，统计 `focus_sessions.plan_item_id` 与 `done_records.plan_item_id` 引用总数，正在计时的 `ActiveFocus.planItemId` 也算引用：
     - `引用数 > 0` → 置 `isArchived = true`（界面默认折叠收起，历史关联完整保留）；
     - `引用数 == 0` → 物理删除；
  4. `externalStatus == DONE` **不自动生成** `focus_sessions` 或 `done_records`，**不修改** `daily_summaries` 得分；
  5. 同内容重导保留原时间戳，避免无变化的文件在备份合并时覆盖其他设备的编辑。有实际变更时，提交后调用 `onDataChanged()`（触发自动备份与微件刷新）。

### 3.4 手动轨道与任务 CRUD 及安全删除
- **新建轨道**：仅需 `sourceLabel`（必填）、`weekStart`/`weekEnd`（默认当前浏览周周一至周日）、可选 `weekTheme`/`weeklyContext`/`totalBudgetMinutes`；自动生成 `sourceKey = "manual-" + shortUuid`、`isManual = true`。
- **手动添加/编辑任务**：
  - 必填：`title`、归属轨道、`tag`（复用 `TagHistoryDao` 快捷胶囊）、`estimatedMinutes`（默认 `60`）；
  - 可展开进阶区（与 JSON 完全对齐）：`groupName`、`priority`、`energyLevel`、`difficultyAnchor`（`0.6..2.0` 滑块 + 4 档说明）、`difficultyContext`、`substeps`（逐行增删，上限 10）、`doneCriteria`、`suggestedWindow`、`externalStatus`、`externalNote`；
  - 自动生成稳定 `code`（如 `"M-" + timestamp36`），编辑时保持 `code`、`id`、所属轨道不变。已有轨道的 `sourceKey` 与 `weekStart` 固定，避免多设备上一个 ID 对应两个自然键；
  - 支持直接切换任务 `externalStatus`（`PENDING ↔ DONE`）。
- **删除任务 / 删除轨道（安全解除关联，绝不删历史流水）**：
  - 在单个 Room 事务内将关联 `focus_sessions` 的 `plan_item_id` 置 `NULL`、`plan_match_locked` 置 `0`，将关联 `done_records` 的 `plan_item_id` 置 `NULL`（保留 `matched_substeps_json` 文本快照与全部历史分数/记录），再删除对应 `plan_items` / `weekly_plans`。
  - 解除引用的行同步递增 `revision`、单调更新 `updatedAt`，按 §5.5 结束失效的在途分析。删除计划或任务**不触发**历史日期 `actionScore` 重算。

---

## 4. 伴生提示词模板（供 App 内一键复制）

在「导入周计划」页提供 **「复制外部 AI 伴生提示词」** 按钮，内置纯文本模板（不含嵌套 Markdown 围栏，避免渲染截断）：

````text
【附加输出约定：同步生成 DoneList 伴生 JSON，不改变原 Markdown 工作流】

请继续严格按我们原本的约定生成、更新和维护你的 Obsidian Markdown 计划文件，不要删改或打乱原 .md 的任何结构、表格、链接和打卡规则。

在此基础上，每次新建或更新周计划 .md 时，请额外在同目录生成（或覆盖更新）一份配套文件，命名格式为：<原文件名去后缀>.donelist.json；如果当前环境无法写文件，则在同一条回复末尾额外附上一份合法 JSON 内容。

生成 JSON 时遵守以下规则：
1. 只输出合法 JSON（UTF-8，无注释、无尾逗号、不要夹杂解释文字）。
2. sourceKey 在本对话的整个周期内必须保持固定（例如算法线固定为 "algo-training"，期末线固定为 "finals-2026-fall"），用于 DoneList 多轨合并时识别同一轨道。
3. 每条任务的 code 必须在该轨道内稳定唯一（如 "LA-3"、"CS-4"、"ALGO-7-2"、"ALGO-P3379"），周中更新 .md 后重新导出 JSON 时复用相同 code，方便 DoneList 原地更新而不丢失历史专注记录。
4. 粒度控制：每个 item 尽量对应 0.5h ~ 3h 的可推进模块（太大可拆成 2 条，太碎可合并）；substeps 建议提炼 2~6 条核心动作（最多 10 条）。
5. 重点写透 difficultyContext：把 .md 里已有的考点、识别信号、隐性坑点、公式推导难度或已记录的错因/“仍不太懂”原话浓缩进去，这是 DoneList 内置 AI 计算难度与行动力的核心依据。
6. difficultyAnchor 范围为 0.6 ~ 2.0：
   - 0.60 ~ 0.85：低认知负荷、整理归档、听网课泛读
   - 0.90 ~ 1.15：常规熟练度训练、基础概念复盘、一般刷题
   - 1.20 ~ 1.50：中高难度（精读难点、手算公式/代码、模板新题、排错）
   - 1.55 ~ 2.00：高认知攻坚（核心证明、硬核模拟/综合大题、闭卷验收突破）
7. 字段同步规则：把 .md 中的 [x] 映射为 externalStatus: "DONE"，[ ] 映射为 "PENDING"；若有“独立/提示/题解”等状态或新卡点，写入 externalNote（无则填 ""）。
8. 严格使用以下字段名与取值范围：
{
  "planSchemaVersion": 1,
  "sourceKey": "固定轨道ID",
  "sourceLabel": "轨道短名（如 算法·轻量版 / 期末五科）",
  "weekStart": "YYYY-MM-DD",
  "weekEnd": "YYYY-MM-DD",
  "weekTheme": "本周主题（≤24字）",
  "weeklyContext": "阶段目标、总预算、考期压力或执行原则（≤160字）",
  "totalBudgetMinutes": 2550,
  "items": [
    {
      "code": "轨道内稳定唯一编号",
      "group": "所属科目或专题分组",
      "title": "具体任务标题（≤32字）",
      "tag": "短标签（用于专注快捷标签，≤10字）",
      "priority": "MUST 或 NORMAL 或 OPTIONAL",
      "energyLevel": "HIGH 或 MEDIUM 或 LOW",
      "estimatedMinutes": 60,
      "difficultyAnchor": 1.35,
      "difficultyContext": "认知难点、考点信号与已知卡点（≤120字）",
      "substeps": ["动作1", "动作2", "动作3"],
      "doneCriteria": "过关/验收标准（≤80字）",
      "suggestedWindow": "建议节奏（如 周初优先 / 周五 / 弹性安排）",
      "externalStatus": "PENDING 或 DONE",
      "externalNote": "独立/提示/题解或卡点备注，无则留空"
    }
  ]
}
````

---

## 5. 内置 AI 深度融合设计（在线 DeepSeek + 离线兜底）

> **评分公平铁律**：`ActionScoreConfig` 公式、饱和阈值与效率边界 **完全不变**；不给 `MUST` 强加额外分数加成。周计划仅通过提供真实难度锚点、认知瓶颈、子步骤与验收标准，让 AI 给出的 `difficulty`（`[0.6, 2.0]`）、`milestoneLevel` 和 `aiIntensity`（`[0.65, 1.35]`）更精准。

### 5.1 候选计划项构建规则
给定目标日期 `dateKey`：
- 查询 `weekly_plans` 中满足 `week_start <= dateKey && dateKey <= week_end` 的全部轨道下、`is_archived == 0` 的 `plan_items`（在全量候选中先匹配完整编号、标题关键词和唯一标签，再按 MUST、`sort_order`、`id` 稳定排序，最多发送 **25** 条；同标签或跨轨同编号的歧义在截取前判断）；
- 显式不挂靠时（锁定且 ID 为空），不提供任何计划，禁止自动匹配。若用户已绑定 `planItemId`（`planMatchLocked == true`）：单独以完整详情传入 `boundPlanItem`，候选列表置空；
- 否则（未锁定且有周计划）：传入精简版 `candidatePlanItems`（每条含 `id`, `code`, `sourceLabel`, `group`, `title`, `tag`, `difficultyAnchor`, `difficultyContext` ≤80c, `substeps`, `doneCriteria`）。候选序列化后合计最多 16 KiB，按相关性优先保留完整项。明确绑定的单项独立传入，不受候选截断影响。禁止发送整份 `rawJson`。

### 5.2 `AiEngine` 契约增量扩展（新增参数带默认值，保留原调用兼容性）
```kotlin
@Serializable
data class PlanItemPrompt(
    val id: String,
    val code: String,
    val sourceLabel: String,
    val group: String,
    val title: String,
    val tag: String,
    val difficultyAnchor: Double,
    val difficultyContext: String,
    val substeps: List<String>,
    val doneCriteria: String,
    val externalNote: String = ""
)
```
- `FocusReflectionInput` 新增：
  - `boundPlanItem: PlanItemPrompt? = null`
  - `candidatePlanItems: List<PlanItemPrompt> = emptyList()`
  - `planMatchLocked: Boolean = false`
- `FocusAnalysisResult` 新增：
  - `matchedPlanItemId: String? = null`
  - `matchedSubsteps: List<String> = emptyList()`
- `TaskInput` 新增（随手记同时传入实际标签，构造每日总结时不重复嵌入候选）：
  - `tag: String = ""`
  - `boundPlanItem: PlanItemPrompt? = null`
  - `candidatePlanItems: List<PlanItemPrompt> = emptyList()`
- `TaskEvaluation` 新增：
  - `matchedPlanItemId: String? = null`
  - `matchedSubsteps: List<String> = emptyList()`

### 5.3 DeepSeek 在线校准与防幻觉校验
- 在 `analyzeFocusReflection` 与 `evaluateTask` 系统提示中增加蓝图校准条款：
  1. 以命中项的 `difficultyAnchor` 与 `difficultyContext` 为基准，结合心得真实阻力/独立程度微调 `difficulty`（例如“看题解抄通”低于锚点，“独立攻克最难证法/边界”略高于锚点）；
  2. 对照 `substeps` 与 `doneCriteria` 判定 `milestoneLevel`；
  3. 仅当语义明确归属某候选时返回 `matchedPlanItemId`（临时杂事返回 `null`，绝不强凑）；若已锁定 `boundPlanItem`，固定沿用其 `id`；
  4. `matchedSubsteps` 只允许填写命中项 `substeps` 中真实被推进的原文条目。
- **返回后严格净化（在线与离线共用）**：
  - `matchedPlanItemId` 必须在允许集合（`boundPlanItem.id` 或 `candidatePlanItems.map { it.id }`）中，否则降级为 `null`（绝不让 AI 返回幻觉 ID）；
  - `matchedSubsteps` 逐条与该命中项的 `substeps` 做标准化精确匹配，丢弃不在清单里的幻觉文本；若 `matchedPlanItemId == null`，`matchedSubsteps` 强制清空。

### 5.4 `OfflineAiEngine` 离线兜底校准
- **绑定模式（`boundPlanItem != null`）**：以 `boundPlanItem.difficultyAnchor` 为基准，按心得正负向难度词微调（正向如 `证明/推导/闭卷/独立/排错/调试/手算` `+0.08..+0.20`；降载如 `题解/泛读/听课/整理/抄/浏览/回顾` `-0.25..-0.08`），钳位 `[0.6, 2.0]`；
- **未绑定自动匹配（保守策略防误配）**：
  - 计算 `code` 精确命中（最高权重）> `title` 关键词重叠 > `tag` 精确唯一命中；
  - 若同一个 `tag` 对应本周多条任务（如 4 道线代章节共享 `线代`）且标题/编号无区分度，宁可返回 `null` 也不盲猜误配；
- **子步骤提取**：排除否定、计划和仅提及，要求有实际推进证据。用 `substeps` 中提取的编号/关键短词（如 `LA-3`、`P39`、`补码`、`CLA`）与心得/标题匹配。

### 5.5 仓储链路、并发安全与手动重绑
- **`FocusRepository.start` 与 `addManualSession`** 均接受 `planItemId: String? = null, planMatchLocked: Boolean = false`。非空 ID 必须存在且未归档，自动锁定。计时开始保存 ID 和锁到 `ActiveFocus`，休息段不继承；
- **`FocusRepository.addManualSession`** 在同一事务保存选择的 ID 与锁，再进行首次离线分析；
- **`FocusRepository.applyAnalysis`**：
  - 事务内读取目标计划项，若 `!row.planMatchLocked` 则用净化后的 `result.matchedPlanItemId` 更新 `session.planItemId`；写入净化后的 `matchedSubstepsJson`；
  - 同步将 `session.planItemId` 与 `matchedSubstepsJson` 继承写入本次新创建的 AI 提取 `DoneRecord`（`user_edited = 1` 项仍按原逻辑保护不覆盖）；
  - **并发竞态保护**：在线返回前若用户手动调用 `bindPlanItem` 更改了归属，因为 `bindPlanItem` 会递增 `revision` 并置 `planMatchLocked = true`，旧的在途在线结果因 `revision` 不一致会被自动丢弃！
- **`FocusRepository.bindPlanItem(sessionId, planItemId)`**（`null` 表示显式解除挂靠）：
  - 持 `imports.mutex`，事务内校验非空 `planItemId` 存在；
  - 置 `planItemId = target, planMatchLocked = true, matchedSubstepsJson = '[]', revision = revision + 1, updatedAt = nextUpdate(old)`；
  - 清空旧步骤快照，并同步更新该专注下未手编提取项（`source_focus_id = sessionId AND is_ai_extracted = 1 AND user_edited = 0`）的 `plan_item_id`、`matched_substeps_json = '[]'`、版本与更新时间；
  - 触发总结刷新与 `onDataChanged()`（不改写历史 `actionScore`）。
- **`DoneRepository` 随手记**：创建独立 `DoneRecord`（无 `sourceFocusId`）时同样支持构造 `TaskInput` 候选蓝图；在线/离线返回后仅在 `revision` 一致且未删除时回填 `planItemId` 与 `matchedSubstepsJson`（同步 `difficulty` 评估结果）。
- **失效处理**：改绑、解绑、删除使旧请求失效时，同事务将受影响会话的 `PENDING` 收尾为 `DONE`，保留已写入的离线结果。专注与随手记均在回写事务内核对行版本、锁、目标是否仍存在及其当前子步骤。若请求所用计划已被替换或归档，丢弃过期评估并收尾，禁止用旧结果改分。旧回调不能结束新版本的请求。沿用 v2 导入时取消并等待的机制，禁止持锁等待网络。

### 5.6 每日总结 Context 增强（`SummaryContext`）
- `FocusInput` 增加可选字段：`val planCode: String = ""`, `val planTitle: String = ""`；
- `ScoredTask` 增加可选字段：`val planCode: String = ""`, `val planTitle: String = ""`；
- `SummaryContext` 增加可选字段：`val weeklyPlans: List<WeeklyPlanSummaryInput> = emptyList()`（包含覆盖当天的轨道 `sourceLabel`、`weekTheme`、`weeklyContext`，以及**当天被推进到的计划项**的 `code`、`title`、累计已专注分钟、`estimatedMinutes`）；
- 无周计划的日期 `weeklyPlans` 为空列表，输出风格与 v2.0 完全一致；`OfflineAiEngine.generateDailySummary` 若检测到当天命中的计划项，在末尾补充一句简洁进度收尾（如 `推进 2 项蓝图任务（CS-4 累计 60/60 分钟）。`）。

### 5.7 DeepSeek 调用与离线成果提取

**在线调用**

- 维持现有在线优先、离线即时保存、专注失败可重试的流程。仅对官方 HTTPS 主机 `api.deepseek.com` 的已知支持模型（含默认 `deepseek-flash`）显式发送 `thinking: {"type":"disabled"}`。测试连接、评测、心得和总结共用此规则，自定义兼容端点不附加专有参数。保留 HTTPS 校验和禁止重定向。参考 [思考模式](https://api-docs.deepseek.com/zh-cn/guides/thinking_mode/)。
- 测试连接要求明确的 OK 回复。测试、评测、心得、总结的初始输出上限分别为 64、512、1536、768 tokens。结构化请求附 JSON 示例，覆盖新增的可空 ID 和子步骤数组。检查 `finish_reason`、正文和字段类型，截断、空白以及无效结构均不得当作成功，绝不使用思考内容补正文。参考 [JSON Output](https://api-docs.deepseek.com/zh-cn/guides/json_mode/)。
- 连接超时 8 秒，读取超时 30 秒，单次业务调用含重试和退避总计最多 60 秒。只对暂时性连接中断、超时、408、429、500/502/503/504，或空白、长度截断，进行至多一次有界重试。短退避并尊重 Retry-After，超过预算即回退；截断重试提高输出上限。禁止底层重复重试。认证、余额、参数、证书或结构校验错误直接报告。区分内部超时和外部取消，用户取消、编辑替换、备份导入取消时立即停止请求及退避，不记录失败或触发二次写入。
- 设置页仅在内存中显示最近一次业务调用的类型、耗时、尝试次数及结果（成功、超时、网络失败、HTTP 状态、空回复、截断或格式错误，失败注明已回退）。不保存或输出 Key、请求头、心得、计划、原始响应或异常原文。无 Key 或仅离线时不发起自动请求。
- 用本地 OkHttp 拦截器验证上述请求参数与失败分类，覆盖 503 后成功、连续失败、不可重试错误、空白、截断、取消、自定义端点、无网络模式及同一版本只落一次最终结果。禁止使用真实 Key 运行自动测试。

**在线提示与离线规则共用的成果标准**

- 仅提取已完成或确实推进的动作，最多三项，按原顺序去重。一个动作涉及多个对象时合并为一项。逗号、顿号、连接词及“完成了”均不能单独作为分割依据。独立动作有各自对象时才拆分，保留题号、并列对象、条件与必要细节。离线继续使用本地规则，不新增模型依赖。
- 否定、将来计划、单纯感受和卡点不生成独立成果，不据此点亮步骤或提升里程碑。没有明确成果时返回空列表，仍保存原心得、时长和强度，取消原来用“某标签专注 N 分钟”凑成果的行为。仅影响新分析，禁止批量重写旧数据。
- 下表为 M2 必测输入，另保留三条上限、重复动作、长标题与手编保护用例。仅调整与新契约直接冲突的旧断言。

| 心得 | 预期 |
| --- | --- |
| 复习了栈、队列和链表，重点是边界条件。 | 1 项，三个对象完整，说明不另计 |
| 没完成实验，明天继续调试。 | 0 项 |
| 好 | 0 项 |
| 推导了公式，但还没证明收敛性。 | 1 项，只记录推导 |
| 完成了洛谷 P1886，然后整理了线代笔记。 | 2 项，题号保留 |

---

## 6. UI / UX 与双向回传设计

### 6.1 5-Tab 底部导航结构（`DoneListApp.kt`）
```text
今日 (CheckCircle)  |  蓝图 (AltRoute)  |  专注 (Timer)  |  回顾 (CalendarMonth)  |  成长 (Spa)
```
- `Tab.BLUEPRINT` 为新增一级路由，保留 `settings`、`growth_map` 全屏无底栏行为；
- 新增二级路由 `"blueprint_import"`（全屏无底栏，专用于粘贴/多选导入与 Diff 预览）。

### 6.2 「蓝图」页（`BlueprintScreen`）
- **周切换栏**：`<  2026.12.14 – 12.20  >`（按 ISO 周一～周日切换，默认包含 `today` 的周；自定义跨周轨道只要与当前周区间重叠 `[weekStart, weekEnd]` 即纳入展示）。
- **克制顶部筛选条**：
  - 轨道胶囊：`全部` / 各 `sourceLabel`（如 `算法·轻量版` / `期末五科` / `个人计划`）；
  - 精力筛选胶囊：`高脑力` / `中等` / `低耗能`（点中再点取消）；
  - 轻量汇总：`已推进 X/Y 项 · 本周专注 H.H / 预算 H.H h`（`totalBudgetMinutes` 为空时取该周活跃任务 `estimatedMinutes` 之和）。
- **快捷操作条**：`导入`（跳 `blueprint_import`）· `＋ 添加`（弹手动新建任务 Sheet）· `战报`（复制全部/当前轨道本周 Markdown 战报）。
- **分层展示卡片**（零红色逾期、零焦虑提示）：
  - **轨道头**：`sourceLabel`、`weekTheme`、可折叠 `weeklyContext`、右上菜单（复制本轨战报 / 编辑轨道信息 / 再次导入更新 / 删除轨道）；
  - **分组标题**：`groupName`（空分组归入默认“未分组”，仅单组且无名时省略分组标题）；
  - **任务卡片**：
    - 左侧状态徽标：`externalStatus == DONE` 显示柔和灰勾（标注“外部已完成”），**整卡依然可点击进入并补充专注记录**；
    - 信息行：可选 `必做`/`选做` 小签（`NORMAL` 隐去保持清爽）、精力圆点（`HIGH`/`MEDIUM`/`LOW` 三色）、`tag`、难度锚点（如 `1.45`）、`suggestedWindow`；
    - 进度条：柔和填充 `已专注 X / Y min`（统计所有关联 `focus_sessions.actual_seconds` 总和；超出预估时柔和切换为主题翡翠高亮，不标红）；
    - 若有 `externalNote`：展示轻量备注小签（如 `提示` / `题解`）；
  - **已归档折叠区**：若有 `isArchived == true` 的历史关联项，默认折叠在轨道底部“已归档（N）”，仅可查看历史记录。
- **任务详情 Sheet（点击卡片弹出）**：
  - 展示完整 `difficultyContext`、`doneCriteria`、`externalNote`；
  - `substeps` 列表：若该项关联的任意 `focus_sessions` 或 `done_records` 的 `matched_substeps_json` 命中某步，柔和亮起已完成勾；
  - 关联历史流水（可点击跳编辑或查看心得）；
  - 底部操作按钮：
    - **`去专注`**：切换至 `Tab.FOCUS` 并预填 `planItemId` + `tag`（仅当无在途计时时预填，若有在途计时提示先结束当前专注）；
    - **`补录专注`**：直接复用 `ManualSessionSheet` 并预填 `planItemId` + `tag`（**对 `externalStatus == DONE` 同样开放！**）；
    - **`复制速记行`**：一键复制 Obsidian Markdown 表格行；
    - 更多操作：编辑任务 / 切换外部完成状态 / 删除任务。
- **空状态**：温柔简洁的引导卡片，提供「导入伴生 JSON（支持多选）」、「手动添加本周任务」、「复制外部 AI 伴生提示词」。

### 6.3 导入页（`BlueprintImportScreen`）
- 顶部操作：**「选择 JSON 文件（可多选）」** + **「粘贴文本」** + **「复制伴生提示词」**；
- 待导入队列卡片列表：
  - 合法项展示：文件名/来源、`sourceLabel`、`weekStart ~ weekEnd`、`weekTheme`、Diff 摘要（新增/更新/归档/移除）、可展开查看全部任务（含 `externalStatus`、`energyLevel`、`difficultyAnchor`、`substeps` 数）；
  - 冲突项（同批重复 `(sourceKey, weekStart)`）与错误项（格式/范围错误）：清晰高亮原因并提供「移除」按钮；
- 底部主按钮：**「确认导入（N 份轨道）」**（仅当合法项 `>= 1` 且无未解决同批重复冲突时可用）。

### 6.4 「专注」页与 `ManualSessionSheet` 极简增强
- `FocusScreen`：在标签胶囊栏下方，若当前周存在活跃蓝图任务，新增一行极轻的 **「挂靠计划项」** 胶囊（默认「自动匹配」，另有「不挂靠」和指定任务，三态分别对应空 ID 未锁、空 ID 已锁、有 ID 已锁；点击弹出按轨道与分组排列的选择面板，选中后若标签为空自动填入该项 `tag`）；
- `ManualSessionSheet`：按补录结束日同步支持三态「挂靠计划项」（从蓝图详情点击时自动预填）；
- 专注结束心得整理卡与历史专注卡：显示命中/绑定的计划项小签（如 `CS-4 · 逻辑运算和 ALU`），点击可手动改绑/解绑，并提供快捷图标「复制速记行」。

### 6.5 Obsidian 双向回传格式
- **单条/单段速记行**（对齐用户样例二表格）：
  `| MM.dd | <groupName 或 sourceLabel> | <code title + 已专注分钟/推进总结> | <reflection 或 externalNote 或空> |`
- **本周战报 Markdown**（按 `sourceLabel → groupName` 分组）：
  包含本周起止日期、总专注时长 vs 预算、每项 `code` / `title` / 外部状态 / `实际 min / 预估 min` / 平均 AI 强度 / 关联提取成果 / 心得卡点摘录，以及「计划外完成」小节（本周内 `planItemId == null` 的专注与记录）。

---

## 7. 跨版本备份升级与多设备合并（`BACKUP_SCHEMA_VERSION = 3`）

### 7.1 `BackupData` 扩展（覆盖全部 9 张表）
- `BACKUP_SCHEMA_VERSION = 3`；
- `BackupData` 新增带默认值的：
  - `val weeklyPlans: List<WeeklyPlan> = emptyList()`
  - `val planItems: List<PlanItem> = emptyList()`
- 仍严格脱敏不含 `aiApiKey`。

### 7.2 链式 JSON 树层迁移（`BackupSchemaMigrator`）
- `version == 1` → 复用现有 `1 → 2` 逻辑（中间版本显式写 `2`，不得直接使用当前版本常量） → 再衔接 `2 → 3`；
- `version == 2` → 执行 `2 → 3`：
  - `focusSessions` 逐行补 `"planItemId": JsonNull`, `"matchedSubstepsJson": "[]"`, `"planMatchLocked": false`；
  - `doneRecords` 逐行补 `"planItemId": JsonNull`, `"matchedSubstepsJson": "[]"`；
  - `data` 补 `"weeklyPlans": []`, `"planItems": []`；
  - 置 `"backupSchemaVersion": 3`；
- `version == 3` → 直接放行；
- 其他版本或 `> 3` → 拒绝。

### 7.3 `BackupValidator` v3 新增校验
- `weeklyPlans`：主键 `id` 唯一非空、`sourceKey` / `sourceLabel` 非空、`weekStart`/`weekEnd` 合法且 `weekEnd >= weekStart`、`(sourceKey, weekStart)` 唯一、`totalBudgetMinutes` 为空或 `>= 0`；
- `planItems`：主键 `id` 唯一非空、`planId` 必须存在于 `weeklyPlans`、`(planId, code)` 唯一、`title`/`code` 非空、`estimatedMinutes in 1..2880`、`difficultyAnchor` 有限且在 `0.6..2.0`、`substepsJson` 合法 JSON 字符串数组且 `<= 10` 项；
- `focusSessions`：非空 `planItemId` 必须存在于 `planItems`；`matchedSubstepsJson` 合法 JSON 字符串数组；
- `doneRecords`：非空 `planItemId` 必须存在于 `planItems`；`matchedSubstepsJson` 合法 JSON 字符串数组。

### 7.4 `REPLACE_ALL` 与 `MERGE_BY_UUID` 自然键重映射
- **`REPLACE_ALL`**：清空全部 9 张表写入导入数据；保留已有且计数一致的 `daily_summaries` 得分快照（沿用 v2 规则）。
- **`MERGE_BY_UUID`（解决双端各自导入同轨道导致 UUID 不同的关键场景！）**：
  1. `weekly_plans` 按自然键 **`(sourceKey, weekStart)`** 合并：冲突时取 `updatedAt` 较新者（同时间戳按 `id` 字典序稳定决胜），生成 `planIdRemap: Map<oldId, winnerId>`；
  2. `plan_items` 按自然键 **`(remappedPlanId, code)`** 合并：冲突时取 `updatedAt` 较新者（同时间戳按 `id` 字典序决胜），生成 `itemIdRemap: Map<oldId, winnerId>`；
  3. 合并 `focus_sessions` 与 `done_records` 前，将其非空 `planItemId` 经过 `itemIdRemap` 重映射（**同时对本地行与导入行执行**，确保双方引用均指向胜出 ID，零悬空引用）；
  4. **历史分绝对保护**：仅合并/变更 `weekly_plans` 或 `plan_items` **绝不**触发 `daily_summaries` 重算；仅当 `done_records` 或 `focus_sessions` 发生影响统计的增改或跨日迁移时按 v2 规则重算受影响日（纯计划引用重映射不改写历史分数）；
  5. 相同时间戳取字典序较大的 ID。同一 ID 若对应不同自然键（任务先映射父 ID），拒绝有歧义的合并并保留原库。事务内先算出双方完整映射，再写入胜出行并清掉旧 ID，禁止依赖 `REPLACE` 隐式删行。验证双方最终引用和唯一性，失败整批回滚。重复合并同一备份必须幂等。

---

## 8. v2.1 分阶段开发与验收里程碑

在独立 Git Worktree 按 M1 → M2 → M3 推进。M1 同时验证 §3.3、§7 的冲突与回滚，M2 同时执行 §5.7 的 AI 回归，M3 核对设置页诊断与三种挂靠状态。

| 阶段 | 交付内容 | 必须通过的验收门禁 |
| :--- | :--- | :--- |
| **v2.1-M1** | `versionCode = 3` / `2.1.0`、Room `version = 3` + `MIGRATION_2_3` + `3.json`、`ActiveFocus.planItemId`、`TagHistoryDao` 并入计划标签、Backup `1→2→3` 链式迁移 + `BackupValidator` v3 + 自然键重映射合并、`PlanJsonParser`（围栏剥离 + 严校结构）、`PlanRepository`（多文件预览 Diff、同批冲突检测、幂等 Upsert、软归档、手动轨道/任务 CRUD、安全删除解绑、战报 Markdown & Obsidian 速记行格式化） | 固化真实 `v1`、`v2` JSON 样本与 `2.json` Schema 测试：验证真实 SQLite `v2→v3`（含 `v1→v2→v3` 连续迁移）、`ActiveFocus` 旧会话恢复、多轨道共存不覆盖、同轨道重导保留 `item.id` 与历史专注累计、移除已关联项软归档、删除任务不断开专注/不改分、双端同自然键不同 UUID 合并幂等且无悬空引用、`PlanJsonParser` 边界与样例一/二结构解析测试；`assembleDebug` 绿灯 |
| **v2.1-M2** | `AiEngine` / `DeepSeekAiClient` / `OfflineAiEngine` 蓝图校准扩展（难度锚点、认知瓶颈、子步骤与验收标准、语义匹配 vs `planMatchLocked`、幻觉 ID 与子步骤净化、离线多同标签保守防误配）、`FocusRepository`（`start`/`addManualSession`/`bindPlanItem`/防悬空/并发改绑防脏写/子项继承 `planItemId`）、`DoneRepository` 随手记匹配、`RealtimeSummaryCoordinator` 周计划上下文注入 | 新增 DeepSeek 响应解析与幻觉过滤单测、离线锚点微调与同标签防误配单测、绑定锁定与异步在线竞态丢弃单测、专注提取继承 `planItemId` 与手编保护单测、`SummaryContext` 含周计划进度且无计划时向后兼容单测；全量单测与 `assembleDebug` 绿灯 |
| **v2.1-M3** | 5-Tab 底部导航新增 `蓝图`、`BlueprintScreen`（周切换、轨道/精力筛选、分组卡片、柔和灰勾外部已完成仍可补录专注、子步骤进度高亮、已归档折叠、空状态与提示词复制、任务详情 Sheet）、`BlueprintImportScreen`（多选文件 SAF + 粘贴队列 + Diff/冲突预览）、手动轨道/任务表单 Sheet（极简必填 + 可展开进阶校准）、`FocusScreen` / `ManualSessionSheet` 挂靠选择与 `复制速记行`、端到端 Compose/Robolectric UI 回归 | 覆盖 5-Tab 导航、空态到多文件导入两轨整合、外部已完成项仍可补录专注、`去专注`预填、手动添加同构任务、复制战报与速记行、挂靠与重绑 UI 交互测试；Debug / Release 双变体测试 100% 通过；Debug 与未签名 Release APK 构建与 Manifest 核查通过 |

---

## 9. 验收红线

1. **v1 & v2 数据 100% 无损继承**：`MIGRATION_1_2 → MIGRATION_2_3` 与 Backup `1→2→3` 均经真实旧样本自动化验证；同包名 + 同固定 Keystore 支持直接覆盖升级 `v2.0.0`。
2. **多轨零覆盖、重导零丢历史**：不同 `sourceKey` 必共存；同 `(sourceKey, weekStart)` 按 `code` 原地更新并保留 `item.id`；已关联项只归档不物理删除。
3. **评分公平且历史分不变**：无强制 `CORE`/`MUST` 分数加成；`externalStatus = DONE` 不伪造流水或分数；仅变更/合并计划元数据不重算历史 `daily_summaries`。
4. **AI 防幻觉与并发零污染**：`matchedPlanItemId` 与 `matchedSubsteps` 均强制白名单净化；`planMatchLocked` 与 `revision` 锁保护用户手动挂靠/解绑不被在途在线响应覆盖。
