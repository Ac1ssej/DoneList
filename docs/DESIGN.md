# DoneList 详细技术与产品设计文档（DESIGN.md）

> **状态**：已定稿（已完整吸纳程序员 Astra high 阶段 1 只读审核全部 P0 及重要细节意见）  
> **基准需求**：根目录 [REQUIREMENTS.md](../REQUIREMENTS.md) 及阶段 0 用户确认结论  
> **开发基线约束**：本文档为后续编码、分阶段验收与双路全局验收的唯一基线；严禁擅自扩充未约定功能或引入多余抽象。

---

## 1. 产品定位与功能边界

### 1.1 核心定位
- **产品名称**：`DoneList`（应用展示名：`DoneList`，正式版包名永久锁定：`com.donelist.app`；Debug 构建使用 `applicationIdSuffix = ".debug"` 避免与正式版签名冲突）。
- **形态**：Android 原生手机应用，面向长期习惯、学习与科研推进的**纯粹已完成记录工具（DoneList）**。
- **硬性边界（绝对不做）**：
  - 不做待办清单（To-Do List）、不做任务截止日期（DDL）催促、不做“未完成标红”焦虑机制。
  - **专注记录流**与 **DoneList 完成事项流**彻底独立存储，互不污染、不强制互相转化；在计算当日行动力与生成每日总结时两者联合读取分析。

### 1.2 已确认功能范围（A1–A7 + B1–B6）
| 编号 | 模块 | 核心行为 |
| :--- | :--- | :--- |
| **A1** | 纯粹 DoneList 随手记 | 长期习惯快捷打卡 + 临时成就随手记；支持三种记录形态：`QUANTIFIABLE`（量化型）、`MILESTONE`（科研/阶段推进型）、`DURATION`（纯时长型）；支持当日增删改与时间戳记录 |
| **A2** | 长期习惯与多日回顾 | 月历行动力热力图 + 选中日期明细（完成事项 + 当日专注汇总 + 历史总结）+ 按习惯项目查看长期投入趋势 |
| **A3** | 非线性有界行动力引擎 | 三类任务统一量纲 + 同习惯同日合并防拆分刷分 + 专注时间利用率耦合 + 0~100 指数饱和有界评分；支持点击展开透明构成拆解；难度支持 AI 初评与用户 1 秒手动微调/锁定 |
| **A4** | 成长地图 | 基于「累计活跃天数 + 累计行动力」点亮 10 站探索地标（并支持无限轮次延伸），搭配月历热力图与成长页近 16 周热力图 |
| **A5** | 实时联动 AI 每日总结 | **在线 DeepSeek API 为主力 + 内置纯离线轻引擎无缝兜底**；联合分析当日 DoneList 与专注效率；每次完成/修改任务或结束专注后按日期独立防抖自动刷新；用户手动编辑后自动锁定保护不覆盖 |
| **A6 / B1** | 独立专注计时器 | 支持倒计时（15/25/45/60m 预设 + 自定义）、番茄节奏（专注+休息）、正计时心流模式；开始/暂停/继续/一键重置；前台服务保活 + 持久化防杀恢复 + 到点立即幂等入库与声音震动提醒；结束后可选 1 秒心流自评更新效率 |
| **A7** | 跨版本备份与无缝继承 | 锁定包名与 Release 签名连续性 + Room 显式版本迁移；版本化标准 JSON 导出/导入（支持完整覆盖与智能合并，默认脱敏不含 API Key）；同日变更防抖覆盖的近 7 日自动滚动本地快照 |
| **B2** | 微习惯最低底线（可选） | 习惯配置中的可选空白项，**默认关闭（`null`）**；仅在用户显式填写时启用达标点亮反馈 |
| **B3** | 费曼一句话微复盘 | 记录事项时完全可选的“一句话收获/卡点”字段，参与 AI 总结生成，并可在回顾页按时间线浏览 |
| **B4** | 弹性连续与缓冲盾 | 核心展示累计活跃天数，避免断签焦虑；按时间顺序逐日模拟，每满 7 个活跃日获 1 枚缓冲盾（上限 3 枚），单日缺席自动消耗 1 枚保护连续（最多连保 1 天，今天未结束不提前扣盾） |
| **B5** | 间隔时光回顾 | 在回顾页与成长页轻量展示“7 天前 / 30 天前的今天完成了什么” |
| **B6** | Android 桌面微件 | Glance 极简微件，直接读取持久化数据展示今日行动力、完成数与实时总结摘要，数据变更时主动刷新，点击直达随手记入口 |

---

## 2. 本机环境与技术栈选型

### 2.1 本机已验证构建环境与工具链基线
- **Android SDK**：`E:\androi`（已核实包含 `platforms/android-34`、`build-tools/34.0.0`、`platform-tools/adb`、`android-sdk-license`）
- **JDK（命令行构建）**：OpenJDK `21.0.8`（`D:\Pycharm\PyCharm 2025.2.4\jbr`）
- **严格对齐官方兼容矩阵的工具链版本**：
  - Gradle：`8.10.2`（在 Kotlin 2.1.0 官方支持的 8.10.x 范围内，兼容 JDK 21）
  - Android Gradle Plugin (AGP)：`8.7.2`（严格符合 Kotlin 2.1.0 官方兼容上限）
  - Kotlin：`2.1.0`
  - 必配编译插件：`org.jetbrains.kotlin.plugin.compose` (`2.1.0`)、`org.jetbrains.kotlin.plugin.serialization` (`2.1.0`)、`com.google.devtools.ksp` (`2.1.0-1.0.29`)
  - SDK 版本：`compileSdk = 34`、`targetSdk = 34`、`minSdk = 29`
  - 编译目标：Java `sourceCompatibility/targetCompatibility = JavaVersion.VERSION_17`，Kotlin `jvmTarget = JvmTarget.JVM_17`

### 2.2 核心依赖清单（克制、零臃肿）
- **UI**：Jetpack Compose BOM `2025.01.01`（Material 3、Material Icons Extended、Animation、Foundation）、Navigation Compose `2.8.5`
- **架构与异步**：Lifecycle ViewModel Compose `2.8.7`、Kotlinx Coroutines Android `1.9.0`
- **本地存储与序列化**：Room `2.7.0`（完整支持 Kotlin 2.1 + KSP；含 `room-runtime`、`room-ktx`、`room-compiler`）、DataStore Preferences `1.1.1`、Kotlinx Serialization JSON `1.7.3`
- **网络**：OkHttp `4.12.0`（直接请求 DeepSeek / OpenAI 兼容 HTTP 接口，不引入 Retrofit/Gson）
- **桌面微件**：Jetpack Glance AppWidget `1.1.1`
- **依赖注入**：**轻量手动依赖容器 `AppContainer`**（挂于 `DoneListApplication`），不引入 Hilt/Dagger。
- **测试**：JUnit 4、`kotlinx-coroutines-test`、`androidx.room:room-testing`、Robolectric `4.14.1`（用于 JVM 侧运行真实 Room 内存数据库事务与迁移测试，确保无需真机即可在 CI/本机验证数据库事务与回滚）。

### 2.3 本地构建脚本与签名连续性约定
- 根目录提供 `scripts/build.ps1`：自动检测 `E:\androi`（写入/校验 `local.properties`）及 JDK 21（优先 `JAVA_HOME` 若为 17/21，缺省自动探测 `D:\Pycharm\PyCharm 2025.2.4\jbr`），支持 `-Task test` / `-Task assembleDebug` / `-Task assembleRelease`。
- **Release 签名连续性**：
  - `app/build.gradle.kts` 从本地未入库的 `keystore.properties`（或环境变量）读取签名配置；
  - 首版发布时生成一套固定本地 Keystore（存放在项目外安全目录，**严禁提交进 Git**）并记录 SHA-256 证书指纹于 Release Notes；
  - 若 `assembleRelease` 未检测到配置好的 Keystore，显式报错或仅产出未签名包，**禁止静默重新生成随机替代签名发布**，确保未来迭代版可稳定覆盖安装继承旧数据；
  - 每次正式发布递增 `versionCode`。

---

## 3. 工程目录与分层架构

采用清晰的 **单模块 Clean-Lite MVVM** 结构（包根：`com.donelist.app`）：

```text
app/src/main/java/com/donelist/app/
├── DoneListApplication.kt          # Application + AppContainer 持有 + 启动微件刷新
├── MainActivity.kt                 # 单 Activity + Edge-to-Edge + DeepLink 路由
├── di/
│   └── AppContainer.kt             # 手动依赖组装（DB, Repos, Engines, AI, Backup, FocusState）
├── data/
│   ├── local/
│   │   ├── DoneListDatabase.kt     # Room Database (version = 1, exportSchema = true)
│   │   ├── Converters.kt           # 枚举类型转换器
│   │   ├── entity/                 # 5 张数据库实体
│   │   ├── dao/                    # 对应 DAO 接口（含条件更新与统计列局部更新）
│   │   └── prefs/
│   │       ├── UserPreferencesStore.kt  # DataStore（主题/AI/专注/备份状态）
│   │       └── ActiveFocusStore.kt      # DataStore（活动专注会话持久化与进程恢复）
│   ├── ai/
│   │   ├── AiEngine.kt             # 统一接口：evaluateTask & generateDailySummary
│   │   ├── DeepSeekAiClient.kt     # OkHttp 调用 DeepSeek / OpenAI 兼容接口
│   │   ├── OfflineAiEngine.kt      # 纯离线中文语义难度评估 + 统计洞察总结引擎
│   │   └── HybridAiRouter.kt       # 在线优先 + 超时/断网/无Key自动无缝降级
│   ├── backup/
│   │   ├── BackupModels.kt         # 版本化 JSON 备份契约 (backupSchemaVersion = 1)
│   │   ├── BackupSchemaMigrator.kt # 旧版本备份包逐级迁移器
│   │   ├── BackupValidator.kt      # 严格格式/类型/枚举/日期/数值/引用校验器
│   │   └── BackupRepository.kt     # 事务级导出/导入/紧急前置快照/近7日滚动原子快照
│   └── repository/
│       ├── DoneRepository.kt       # 习惯、Done记录、条件回填、统计事务重算协调
│       └── FocusRepository.kt      # 独立专注幂等入库、心流更新与统计事务重算
├── domain/
│   ├── model/                      # 枚举与领域值对象
│   ├── engine/
│   │   ├── ActionScoreConfig.kt    # 行动力超参数与 SCORE_RULES_VERSION = 1
│   │   ├── ActionScoreEngine.kt    # 纯函数：同习惯日合并、专注效率、0~100饱和行动力及拆解
│   │   ├── StreakEngine.kt         # 累计天数 + 按时间顺序逐日模拟缓冲盾与弹性连续
│   │   ├── GrowthMapEngine.kt      # 成长值与 10 站地标里程碑解锁计算
│   │   └── RealtimeSummaryCoordinator.kt # 按 dateKey 独立 2s 防抖 + 指纹幂等 + 手写保护
├── service/
│   ├── FocusTimerService.kt        # 前台服务：elapsedRealtime校准、AlarmManager唤醒、幂等结算
│   └── FocusAlarmReceiver.kt       # 锁屏休眠到点唤醒接收器
├── widget/
│   ├── DoneListWidget.kt           # Glance 极简桌面微件（读取持久化数据）
│   └── DoneListWidgetReceiver.kt
└── ui/
    ├── theme/                      # 浅/深极简色板、Typography (Tabular数字)、Shape
    ├── navigation/                 # 4 Tab 底部导航 + 二级页面路由
    ├── today/                      # 今日页
    ├── review/                     # 回顾页（三段切换：按日历 / 按项目趋势 / 复盘金句）
    ├── focus/                      # 专注页（极简环形计时器 + 1秒心流自评 + 独立专注流水）
    ├── growth/                     # 成长页（Canvas成长地图 + 近16周热力图 + 间隔时光回顾）
    └── settings/                   # 设置与数据页（DeepSeek配置测试 + 习惯管理 + 备份导入导出/快照）
```

---

## 4. 数据库与持久化设计（数据安全基石）

### 4.1 通用规范
- 所有流水与配置表主键采用 `UUID.randomUUID().toString()`；日期分区键 `date_key` 统一使用本地时区 ISO 格式 `YYYY-MM-DD`。
- Room 开启 `exportSchema = true`（导出 Schema JSON 至 `app/schemas/` 并纳入 Git），后续结构演进必须编写显式 `Migration`，**严禁在生产配置中使用 `fallbackToDestructiveMigration()`**。
- **统一事务边界**：Done 增删改、专注幂等入库/心流自评更新、AI 难度条件回填与对应 `date_key` 的统计重算必须在**同一 Room `@Transaction` / `withTransaction`** 内完成；所有网络请求严格放在事务之外；统计重算仅执行局部列更新（`action_score`, `task_raw_total`, `focus_total_minutes`, `focus_efficiency`, `focus_base_score`, `done_count`, `score_rules_version`, `updated_at`），**严禁覆盖总结正文及手写锁定列**。
- **Android Auto Backup 密钥隔离**：`AndroidManifest.xml` 显式配置 `android:allowBackup="false"`（由应用内可控 JSON 脱敏备份替代系统静默云备份），彻底避免 API Key 被系统静默备份外泄。

### 4.2 数据表结构（`schemaVersion = 1`）

#### 表 1：`habits`（长期习惯 / 常驻项目）
| 字段 | 类型 | 约束 / 说明 |
| :--- | :--- | :--- |
| `id` | `TEXT` | PK (UUID) |
| `name` | `TEXT` | 非空 |
| `category` | `TEXT` | 分类标签（科研/编程/学习/阅读/运动/生活） |
| `record_mode` | `TEXT` | `QUANTIFIABLE` / `MILESTONE` / `DURATION` |
| `unit_label` | `TEXT` | 单位名（量化如“题”“页”，时长默认“分钟”，阶段可空） |
| `reference_quantity` | `REAL` | 标准单日基准量 $Q_{\text{ref}}$（须 $>0$，量化默认 `1.0`，时长默认 `60.0`） |
| `default_difficulty` | `REAL` | 默认难度系数 $D \in [0.6, 2.0]$，默认 `1.0` |
| `difficulty_locked` | `INTEGER` | `Boolean`，`1` 表示用户手动锁定 |
| `difficulty_reason` | `TEXT` | AI 评测或用户备注的难度依据 |
| `min_baseline_quantity` | `REAL` | **可空（B2）**，默认 `NULL`（不启用微习惯底线）；填值时需 $>0$ |
| `accent_color_key` | `TEXT` | 预设强调色键（`emerald`/`amber`/`slate`/`indigo`/`terracotta`） |
| `sort_order` | `INTEGER` | 排序权重 |
| `is_archived` | `INTEGER` | `Boolean`，归档而非物理删除 |
| `created_at` | `INTEGER` | Epoch ms |
| `updated_at` | `INTEGER` | Epoch ms |

#### 表 2：`done_records`（每日已完成事项流）
| 字段 | 类型 | 约束 / 说明 |
| :--- | :--- | :--- |
| `id` | `TEXT` | PK (UUID) |
| `date_key` | `TEXT` | 索引 `idx_done_date` |
| `habit_id` | `TEXT` | 可空，联合索引 `idx_done_habit_date (habit_id, date_key)` |
| `title` | `TEXT` | 非空 |
| `detail_note` | `TEXT` | 进展详述，默认空串 |
| `feynman_reflection` | `TEXT` | **B3 费曼一句话微复盘**（可选，默认空串） |
| `record_mode` | `TEXT` | `QUANTIFIABLE` / `MILESTONE` / `DURATION` |
| `quantity` | `REAL` | 可空（量化/时长型须 $>0$） |
| `unit_label` | `TEXT` | 单位快照 |
| `reference_quantity_snapshot` | `REAL` | 基准量快照（防止改习惯破坏历史分） |
| `milestone_level` | `TEXT` | 可空，`EXPLORE` / `HALFWAY` / `KEY_NODE` / `BREAKTHROUGH` |
| `difficulty_score` | `REAL` | 生效难度 $D_i \in [0.6, 2.0]$ |
| `difficulty_locked` | `INTEGER` | `Boolean`，用户手动修改或习惯锁定时为 `1`，阻止异步 AI 覆盖 |
| `difficulty_source` | `TEXT` | `AI_ONLINE` / `AI_OFFLINE` / `HABIT_DEFAULT` / `USER_MANUAL` |
| `difficulty_reason` | `TEXT` | 简短评判依据（≤40字） |
| `task_raw_score` | `REAL` | 单条独立有效产出快照 $S_i$ |
| `revision` | `INTEGER` | 乐观并发修订号（初始 `1`，每次用户编辑 `+1`，供 AI 条件回填校验） |
| `completed_at` | `INTEGER` | Epoch ms |
| `updated_at` | `INTEGER` | Epoch ms |

#### 表 3：`focus_sessions`（独立专注记录流）
| 字段 | 类型 | 约束 / 说明 |
| :--- | :--- | :--- |
| `id` | `TEXT` | PK (固定会话 UUID，确保到点结算幂等) |
| `date_key` | `TEXT` | 索引 `idx_focus_date`，按**实际结束/到期时刻**本地日期归属 |
| `mode` | `TEXT` | `COUNTDOWN` / `POMODORO` / `STOPWATCH` |
| `tag` | `TEXT` | 可选专注标签，默认空串 |
| `planned_seconds` | `INTEGER` | 计划秒数（正计时为 `0`；倒计时/番茄须 $>0$） |
| `actual_seconds` | `INTEGER` | 实际有效专注秒数（仅保存 $\ge 60$ 秒；倒计时/番茄不得大于 `planned_seconds`） |
| `pause_count` | `INTEGER` | 中途暂停次数（$\ge 0$） |
| `reset_count` | `INTEGER` | 本轮前主动点击重置放弃的累计次数（$\ge 0$） |
| `flow_state` | `TEXT` | `HIGH_FLOW` / `STEADY` / `DISTRACTED`（到时默认 `STEADY`） |
| `efficiency_factor` | `REAL` | 本次效率系数 $e_j \in [0.70, 1.20]$ 快照 |
| `started_at` | `INTEGER` | Epoch ms |
| `ended_at` | `INTEGER` | Epoch ms（实际结束/到期时刻） |
| `updated_at` | `INTEGER` | Epoch ms（供心流更新与导入合并冲突裁决） |

#### 表 4：`daily_summaries`（每日行动力快照 + 实时联动 AI 总结）
| 字段 | 类型 | 约束 / 说明 |
| :--- | :--- | :--- |
| `date_key` | `TEXT` | PK (`YYYY-MM-DD`) |
| `score_rules_version` | `INTEGER` | 评分规则版本号（当前 `1`，用于标识历史得分口径） |
| `action_score` | `INTEGER` | 当日最终行动力 `0..100` |
| `task_raw_total` | `REAL` | 当日任务有效产出总分 |
| `focus_total_seconds` | `INTEGER` | 当日有效专注总秒数（展示时再换算分钟，避免多次取整误差） |
| `focus_efficiency` | `REAL` | 当日加权时间利用率 $E_{\text{focus}} \in [0.75, 1.20]$（无专注为 `1.00`） |
| `focus_base_score` | `REAL` | 当日专注基础投入分 $S_{\text{focus}}$ |
| `done_count` | `INTEGER` | 当日完成条数 |
| `summary_text` | `TEXT` | 当前展示的每日总结正文 |
| `summary_source` | `TEXT` | `AI_ONLINE` / `AI_OFFLINE` / `USER_EDITED` / `EMPTY` |
| `is_user_locked` | `INTEGER` | `Boolean`，用户手写保存后为 `1`，全流程防覆盖 |
| `pending_ai_suggestion` | `TEXT` | 可空，手写锁定期间新 AI 建议暂存于此 |
| `last_record_fingerprint` | `TEXT` | 最近一次**成功提交**总结对应的完整输入指纹（SHA-256 前 16 字节十六进制） |
| `updated_at` | `INTEGER` | Epoch ms |

#### 表 5：`streak_shield_logs`（B4 缓冲盾使用日志）
| 字段 | 类型 | 约束 / 说明 |
| :--- | :--- | :--- |
| `date_key` | `TEXT` | PK (`YYYY-MM-DD`，被保护的缺席日) |
| `auto_applied` | `INTEGER` | `Boolean` |
| `created_at` | `INTEGER` | Epoch ms |

### 4.3 DataStore 用户配置（`UserPreferences`）
- `themeMode`: `SYSTEM`（默认） / `LIGHT` / `DARK`
- `aiMode`: `ONLINE_WITH_FALLBACK`（默认） / `OFFLINE_ONLY`
- `aiBaseUrl`: 默认 `https://api.deepseek.com`
- `aiModel`: 默认 **`deepseek-flash`**（符合当前 DeepSeek 官方推荐；保留用户自定义输入框，支持自由填写 `deepseek-chat`、`deepseek-reasoner` 或其他 OpenAI 兼容模型）
- `aiApiKey`: 本地保存的用户 Key（**严禁写入任何备份 JSON、自动快照或日志**）
- `defaultFocusMinutes`: 默认 `25`
- `pomodoroBreakMinutes`: 默认 `5`
- `focusSoundEnabled`: 默认 `true`
- `focusVibrateEnabled`: 默认 `true`
- `lastAutoBackupDate`: 最近一次自动快照日期键

---

## 5. 核心算法与业务引擎设计

### 5.1 非线性有界行动力引擎（`ActionScoreEngine`）

所有参数集中定义于 `ActionScoreConfig`（`SCORE_RULES_VERSION = 1`），纯函数、无副作用、全浮点运算并防御非有限数（`NaN`/`Infinity`）：

```kotlin
object ActionScoreConfig {
    const val SCORE_RULES_VERSION = 1
    const val TASK_UNIT_WEIGHT = 20.0
    const val DIFFICULTY_MIN = 0.6
    const val DIFFICULTY_MAX = 2.0

    // 量化型/时长型饱和曲线：r=1 时精确等于 1.0，上限 1.65
    const val QUANT_CAP = 1.65
    val QUANT_DECAY_K = kotlin.math.ln(1.65 / 0.65) // ≈ 0.9315582
    const val DEFAULT_DURATION_REF_MINUTES = 60.0

    // 阶段推进型四档系数
    const val MILESTONE_EXPLORE = 0.45
    const val MILESTONE_HALFWAY = 0.80
    const val MILESTONE_KEY_NODE = 1.15
    const val MILESTONE_BREAKTHROUGH = 1.50

    // 专注效率与基础投入（全按秒数与浮点运算）
    const val MIN_VALID_FOCUS_SECONDS = 60
    const val EFFICIENCY_MIN = 0.70
    const val EFFICIENCY_MAX = 1.20
    const val DAILY_EFFICIENCY_MIN = 0.75
    const val DAILY_EFFICIENCY_MAX = 1.20
    const val FOCUS_BASE_CAP = 30.0
    const val FOCUS_BASE_TAU_SECONDS = 7200.0 // 120 分钟

    // 当日总行动力有界饱和映射 (0..100)
    const val DAILY_SCORE_MAX = 100.0
    const val DAILY_SCORE_TAU = 85.0
}
```

#### 计算规则与防拆分刷分机制
1. **单条展示产出分 $S_i$**（用于列表展示与非合并条目计分）：
   - 先对输入值消毒：非有限数或 $\le 0$ 视为 `0.0`，`difficulty` 钳位至 `[0.6, 2.0]`。
   - `QUANTIFIABLE` / `DURATION`：$r = \max(0.0, Q / \max(0.01, Q_{\text{ref}}))$，$M_i = 1.65 \cdot (1 - e^{-K \cdot r})$
   - `MILESTONE`：按档位取 `0.45 / 0.80 / 1.15 / 1.50`
   - $S_i = 20.0 \cdot D_i \cdot M_i$
2. **当日任务总分 $S_{\text{tasks}}$（防拆分刷分聚合规则）**：
   - 对于同一 `date_key` 下、具有相同非空 `habit_id` 且同为 `QUANTIFIABLE` 或同为 `DURATION` 的多条记录，**按 `(habit_id, record_mode)` 合并为一组**：
     - 累计有效标准化量比 $R_g = \sum_{i \in g} \frac{Q_i}{\max(0.01, Q_{\text{ref}, i})}$；
     - 按量比加权平均难度 $\bar{D}_g = \frac{\sum_{i \in g} D_i \cdot (Q_i / Q_{\text{ref}, i})}{R_g}$；
     - 该习惯当日合并贡献 $S_g = 20.0 \cdot \bar{D}_g \cdot 1.65 \cdot (1 - e^{-K \cdot R_g})$（因此一天把 2 题拆成 2 条 1 题记录，与一次记 2 题得分完全一致！）。
   - 对于临时记录（`habit_id == null`）以及 `MILESTONE` 阶段推进型记录，按条累加 $S_i$。
   - $S_{\text{tasks}} = \sum_g S_g + \sum_{\text{other}} S_i$。
3. **单次专注效率 $e_j$（浮点运算、防除零）**：
   - 仅统计 `actualSeconds >= 60` 的有效会话（`< 60` 秒不入库、不计分）；
   - `effectiveActual = if (mode == STOPWATCH) actualSeconds else min(actualSeconds, plannedSeconds)`；
   - 完成率 $c_j = 1.0$（正计时或 `plannedSeconds <= 0`）或 `(effectiveActual.toDouble() / plannedSeconds.toDouble()).coerceIn(0.0, 1.0)`；
   - 稳定性惩罚 $p_j = (1.0 - 0.03 \cdot \text{pauseCount} - 0.05 \cdot \text{resetCount}).\text{coerceIn}(0.80, 1.0)$；
   - 心流系数 $f_j \in \{0.85, 1.00, 1.15\}$；
   - $e_j = (f_j \cdot (0.75 + 0.25 \cdot c_j) \cdot p_j).\text{coerceIn}(0.70, 1.20)$。
4. **当日时间利用率 $E_{\text{focus}}$ 与专注基础分 $S_{\text{focus}}$**：
   - 设 $T_{\text{total}} = \sum_j \text{effectiveActual}_j$（秒）。若 $T_{\text{total}} \le 0$：$E_{\text{focus}} = 1.00$（中性不惩罚），$S_{\text{focus}} = 0.0$；
   - 否则：
     $$T_{\text{eff}} = \sum_j \text{effectiveActual}_j \cdot e_j, \quad E_{\text{focus}} = \left(\frac{T_{\text{eff}}}{T_{\text{total}}}\right).\text{coerceIn}(0.75, 1.20), \quad S_{\text{focus}} = 30.0 \cdot \left(1 - e^{-\frac{T_{\text{eff}}}{7200.0}}\right)$$
5. **当日最终行动力（`0..100`）**：
   - 若当日 `doneRecords.isEmpty()` 且 `validFocusSessions.isEmpty()`：直接返回 `0`；
   - 否则：
     $$A_{\text{raw}} = S_{\text{tasks}} \cdot E_{\text{focus}} + S_{\text{focus}}, \qquad \text{ActionScore} = \text{round}\!\left(100.0 \cdot \left(1 - e^{-\frac{A_{\text{raw}}}{85.0}}\right)\right).\text{coerceIn}(0, 100)$$
   - **明确设计意图**：当某日**仅专注、未记录 Done 事项**时，$A_{\text{raw}} = S_{\text{focus}} < 30$，当日行动力理论封顶约 `30` 分——既肯定时间投入，又避免只挂计时器不产出成果拿高分。
   - **历史分数稳定规则**：修改习惯模板或未来调整规则配置，**绝不自动批量改写历史日期的已存记录快照**；仅在某日自身的原始流水发生增删改、专注自评更新、AI 回填或数据导入合并时，针对受影响的 `date_key` 重算统计。

### 5.2 双模 AI 引擎（DeepSeek 主力 + 离线轻引擎无缝兜底）

#### 5.2.1 接口协议（`DeepSeekAiClient`）
- 端点：`{aiBaseUrl.trimEnd('/')}/chat/completions`（默认 `https://api.deepseek.com/chat/completions`）
- 默认模型：`deepseek-flash`（允许用户自由修改为任意兼容模型名）
- 超时控制：连接 5s、读取 12s；单次失败不重试风暴，直接降级至 `OfflineAiEngine`。
- 连通性测试：设置页提供「测试连接」按钮，发 `max_tokens=16` 探针请求，返回明确状态（成功及毫秒耗时 / 401 Key 无效 / 402 余额不足 / 404 模型或端点错误 / 网络超时）。

#### 5.2.2 能力 A：任务难度异步评测（条件更新防竞态）
- **交互与落盘流程**：
  1. 用户保存记录时，**同步在 Room 事务内**完成：使用习惯锁定难度或 `OfflineAiEngine` 瞬时初评（`<10ms`）写入 `done_records`（`revision = 1`，若用户手动调过难度或习惯锁定则 `difficulty_locked = true`）并同事务重算当日统计；
  2. 仅当 `aiMode == ONLINE_WITH_FALLBACK`、已配 `apiKey` 且 `difficulty_locked == false` 时，在事务外后台发起 `DeepSeekAiClient.evaluateTask()`（要求严格 JSON 输出：`{"difficulty": 1.45, "milestone": "KEY_NODE", "reason": "≤28字中文依据"}`），捕获异常时必须重新抛出 `CancellationException`；
  3. 异步结果返回并完成范围钳位后，在 **Room 事务内执行条件更新**：
     ```sql
     UPDATE done_records
     SET difficulty_score = :difficulty,
         difficulty_source = :source,
         difficulty_reason = :reason,
         milestone_level = COALESCE(:milestone, milestone_level),
         task_raw_score = :rawScore,
         updated_at = :now
     WHERE id = :id AND revision = :expectedRevision AND difficulty_locked = 0
     ```
     - **受影响行数 == 0**（记录已被用户编辑、已手动锁定或已删除）：直接静默丢弃旧 AI 结果，绝不覆盖新编辑、绝不复活已删记录；
     - **受影响行数 == 1**：在同一事务内重算该 `date_key` 统计，事务提交后触发当日实时总结刷新与微件刷新。
  4. 用户编辑记录任意字段时，`revision` 递增 `+1`；若用户手动拖动难度滑块，设置 `difficulty_locked = true`、`difficulty_source = "USER_MANUAL"`；点击「AI 重评」时显式清除锁定并携带当前最新 `revision` 发起评测。

#### 5.2.3 能力 B：按 `dateKey` 独立防抖的实时联动每日总结（`RealtimeSummaryCoordinator`）
- **并发与防抖架构**：
  - 内部维护 `ConcurrentHashMap<String, DateJobState>`（按 `dateKey` 独立隔离，切换或补记历史日期绝不互相吞掉事件），每条记录一个单调递增的 `requestSeq: AtomicLong` 与当前 `Job`；
  - 触发源：任意 `dateKey` 的 `done_records` 增删改、AI 难度回填成功、`focus_sessions` 入库或心流自评更新；
  - 执行管线：取消该 `dateKey` 尚未执行的旧防抖任务 → `delay(2000L)`（手动点刷新传 `immediate = true` 跳过等待）→ 读取当日全部最新 `done_records` 与 `focus_sessions` → 计算**完整输入指纹 `fingerprint`**（覆盖实际发给 AI 的全部有效字段：按 `id` 排序的 Done 的 `title, detail_note, feynman_reflection, record_mode, quantity, unit_label, milestone_level, difficulty_score, task_raw_score` + 按 `id` 排序的 Focus 的 `mode, tag, actual_seconds, flow_state, efficiency_factor` + 当日 `actionScore`）；
  - 若非手动强制刷新且 `fingerprint == currentSummary.lastRecordFingerprint`：直接跳过，避免浪费 Token；
  - **空日保护**：若当日既无 Done 记录又无有效专注：
    - 若 `is_user_locked == false`：更新为空引导态（`summary_text = ""`, `summary_source = "EMPTY"`, `pending_ai_suggestion = null`, `last_record_fingerprint = fingerprint`）；
    - 若 `is_user_locked == true`：**完整保留用户手写正文**，仅清空过期的 `pending_ai_suggestion` 并更新指纹。
  - **网络请求与取消安全**：在事务外调用 `HybridAiRouter.generateDailySummary(context)`；异常处理严格遵守 `if (e is CancellationException) throw e`，被新操作取消的旧请求立即中止，绝不降级离线回填脏数据！
  - **提交前二次校验（Room 事务内）**：再次核对 `requestSeq` 仍为该 `dateKey` 最新序号，且数据库中当日实时重新计算的指纹仍等于 `expectedFingerprint`；仅更新总结相关列（不覆盖统计列）：
    - 若 `is_user_locked == false`：写入 `summary_text`、`summary_source`、`pending_ai_suggestion = null`、`last_record_fingerprint = expectedFingerprint`；
    - 若 `is_user_locked == true`：保持 `summary_text` 与 `is_user_locked` 绝对不变，仅将新 AI 文案写入 `pending_ai_suggestion` 与 `last_record_fingerprint = expectedFingerprint`；
  - **用户交互契约**：
    - 用户编辑保存总结 → `is_user_locked = true`, `summary_source = "USER_EDITED"`, `pending_ai_suggestion = null`；
    - 用户点击「采纳新 AI 建议」→ 将 `pending_ai_suggestion` 覆写进 `summary_text`，**解除锁定（`is_user_locked = false`）** 并清空 `pending_ai_suggestion`，恢复自动实时联动；
    - 用户在锁定态点「手动刷新」→ 重新生成建议写入 `pending_ai_suggestion` 供确认，同样不直接抹掉手写内容。

### 5.3 成长地图与逐日模拟缓冲盾引擎

- **活跃日定义**：某日 `done_count > 0` 或 `focus_total_seconds >= 900`（15 分钟有效专注）即记为活跃日。
- **缓冲盾与弹性连续（`StreakEngine`，逐日时间顺序状态机）**：
  - 输入：历史所有活跃日集合 `activeDates` + 当前本地日期 `today`；
  - 从最早活跃日开始按日历顺序逐日推演至 **`yesterday = today.minusDays(1)`**（**绝不对尚未结束的 `today` 提前扣盾**）：
    1. 若当日活跃：`activeCounter++`，`currentStreak++`；每当 `activeCounter % 7 == 0` 且 `shields < 3` 时，`shields++`；`consecutiveMiss = 0`；
    2. 若当日缺席：`consecutiveMiss++`；
       - 仅当 `consecutiveMiss == 1`、且次日（或 `today`）存在活跃记录（确认为单日夹心缺席，或昨日刚缺席且可待今日补救时仅在今日活跃后才消耗）、且 `shields > 0` 时：消耗 `shields--`，将该日记录为受保护日，`currentStreak++`；
       - 若 `consecutiveMiss >= 2` 或无盾可用：`currentStreak = 0`（不消耗盾）。
  - 最后检查 `today`：若 `today` 已活跃，计入 `currentStreak++` 及满 7 天获盾；若 `today` 尚未活跃，保持截至昨日的连续与盾余额不变。
  - 状态机结果确定且幂等，导入合并后可完整重放并同步更新 `streak_shield_logs`。
- **成长地图（`GrowthMapEngine`）**：
  - 综合成长值：`GrowthXP = 累计总行动力 + 累计活跃天数 × 15`；
  - 10 座地标节点：`启程营地(0)` → `晨光林径(120)` → `静溪渡口(320)` → `苔石高台(650)` → `松风驿站(1100)` → `观星山脊(1700)` → `云海栈道(2500)` → `极光观测站(3500)` → `苍穹灯塔(4800)` → `无垠星原(6500)`；超过 6500 XP 后每 +2000 XP 进阶「星途 · 第 N 环」。

### 5.4 独立专注服务、进程恢复与防双响提醒（`FocusTimerService`）

- **Manifest 与 Android 14 合规**：
  - 声明权限：`INTERNET`、`VIBRATE`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`SCHEDULE_EXACT_ALARM`（可选引导，不强求，无授权自动降级）；
  - `<service android:name=".service.FocusTimerService" android:exported="false" android:foregroundServiceType="specialUse">` 并配置 `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="focus_countdown_timer" />`；
  - 由前台可见页面启动并立即调用 `startForeground()`；API 34+ 传入 `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE`，API 29–33 使用无类型重载；即使用户拒绝 `POST_NOTIFICATIONS`，仍正常构建常驻通知对象传入 `startForeground()` 防止崩溃。
- **活动状态持久化与进程恢复（`ActiveFocusStore`）**：
  - 开始一轮专注即生成固定 `sessionId`（UUID），并持久化：`sessionId, phase(FOCUS/BREAK), mode, tag, plannedSeconds, accumulatedSeconds, anchorElapsedMs, anchorWallMs, bootCount, isRunning, pauseCount, resetCount, startedAtWallMs`；
  - 进程被杀后重启（Application 启动或进入专注页时检查）：
    - 比对 `Settings.Global.BOOT_COUNT`：若同一次开机，用 `SystemClock.elapsedRealtime() - anchorElapsedMs` 精准计算已过秒数；若设备曾重启，用 `System.currentTimeMillis() - anchorWallMs` 兜底估算（钳位 $\ge 0$）；
    - 若倒计时已超过计划结束时刻，立即以**实际应到期时刻 `expectedEndWallMs`** 触发幂等结算，保证不因延迟恢复导致跨午夜归属错日或时长超出 `plannedSeconds`。
- **锁屏休眠唤醒**：
  - 倒计时运行期间同步通过 `AlarmManager` 注册到期唤醒广播（`canScheduleExactAlarms()` 为真时用 `setExactAndAllowWhileIdle`，否则降级为 `setAndAllowWhileIdle`），唤醒 `FocusAlarmReceiver` 触发服务结算；暂停/重置/提前结束时立即取消对应 `PendingIntent`。
- **到点立即幂等入库（零丢记录设计）**：
  - 倒计时归零（或用户点「提前结束并记录」且有效专注 $\ge 60$ 秒）瞬间，服务**立即**在 Room 事务中以固定 `sessionId` 执行 `INSERT OR IGNORE` 写入 `focus_sessions`（默认 `flow_state = STEADY`，`actual_seconds <= planned_seconds`，`date_key` 按实际到期时刻本地日期计算），同事务重算当日统计，清除活动会话状态并**清零 `resetCount`**，随后触发实时总结与微件刷新。
  - UI 弹出的 1 秒心流自评条（`高效心流 / 平稳投入 / 略分散`）只执行 `UPDATE focus_sessions SET flow_state = :state, efficiency_factor = :eff, updated_at = :now WHERE id = :sessionId`，同事务重算统计并触发总结刷新。用户即使杀进程或直接划掉弹窗，该次专注记录也已安全落盘！
- **业务语义明确**：
  - `resetCount`：仅在当前专注轮次内主动点击「重置」放弃重来时 `+1`；暂停、继续、提前结束并记录均不增加；成功入库后清零；
  - 番茄休息阶段（`phase == BREAK`）：仅提供倒计时休息提醒，**不计入专注时长，也不写入 `focus_sessions`**。
- **防双响提醒机制**：
  - 运行中通知使用低优先级静默渠道 `focus_running_channel`；
  - 完成提醒统一由高优先级渠道 `focus_complete_channel`（或应用在前台/无通知权限时改由应用内单路径触发提示音与震动，按 `focusSoundEnabled`/`focusVibrateEnabled` 开关控制），**绝不渠道发声与手动 MediaPlayer/Vibrator 同时触发造成双响**。

### 5.5 跨版本数据备份、严格校验与安全导入（`BackupRepository`）

#### 1. 备份 JSON 契约（`backupSchemaVersion = 1`）
- 顶层包含：`backupSchemaVersion`, `appPackage` (`"com.donelist.app"`), `appVersionName`, `exportedAt`, `data`（含 `habits`, `doneRecords`, `focusSessions`, `dailySummaries`, `streakShieldLogs`, `preferences`）。
- **脱敏硬规则**：`aiApiKey` 永不写入导出 JSON 与自动快照。
- **一致性导出**：在单一 Room 只读事务内读取全部 5 张表快照，再与非敏感偏好组装序列化，避免导出中途写入导致跨表不一致。

#### 2. 严格导入校验（`BackupValidator`）
- 导入前必须通过全量验证，任一项不通过即直接报错拒绝且**不触碰现有数据**：
  1. 顶层 JSON 合法、`appPackage == "com.donelist.app"`、`backupSchemaVersion` 为合法整数且 $\le$ 当前支持版本（大于当前版本则友好提示“请先升级新版 App 后再导入”）；
  2. 明确区分合法空备份（`data` 各数组为空）与缺失必需顶层键的损坏文件；
  3. 检查所有表的重复主键、非法枚举值、无效 `YYYY-MM-DD` 日期、非有限数（`NaN`/`Infinity`）或越界数值（如负时长、$Q \le 0$、$Q_{\text{ref}} \le 0$）；
  4. 引用完整性检查：`doneRecords` 中非空的 `habitId` 必须存在于导入的 `habits` 或（合并模式下）本机已有 `habits` 中。

#### 3. 事务隔离、紧急快照与安全导入流程
导入执行前统一经过导入互斥锁（`BackupImportCoordinator`）：
1. **并发写拦截**：若专注计时器正在运行，提示用户先结束或重置当前专注后再导入；导入开始时取消全部在途 AI 难度回填、实时总结防抖任务与自动快照写入；
2. **解析 → 逐级迁移（`BackupSchemaMigrator`）→ 严格校验**；
3. **生成导入前紧急回滚快照**：写入 `filesDir/auto_backups/pre_import_<timestamp>.json`（原子落盘）；
4. **Room 原子事务提交**：
   - `REPLACE_ALL`（完整覆盖）：清空 5 张表 → 批量写入导入数据 → 按规则重算受影响日期统计列（保留导入中的锁定手写正文）→ 按时间顺序重放 `StreakEngine` 同步 `streak_shield_logs`；
   - `MERGE_BY_UUID`（智能合并，UI 明确提示：物理删除的旧记录若存在于备份包中会重新补回，完全还原请选完整覆盖）：
     - `habits` / `done_records` / `focus_sessions`：按 `id` (UUID) 合并，`updated_at` 较新者胜出；
     - `daily_summaries`：统计数值列全部由合并后的原始流水重新计算；正文列保护规则：本地 `is_user_locked == true` 时禁止被非锁定总结覆盖；若双方均锁定则 `updated_at` 较新者保留；若本地未锁定且导入为锁定态则采纳导入锁定正文；
     - `streak_shield_logs`：由合并后的全部历史活跃日通过 `StreakEngine` 重新逐日重放生成。
5. **DataStore 偏好更新与密钥防泄**：Room 事务成功后再写入非敏感偏好；**若导入后的 `aiBaseUrl` 与本机原 `aiBaseUrl` 不同，强制清空本机已保存的 `aiApiKey`** 并提示用户重新填写，严防凭据发往陌生端点！最后主动刷新 Glance 桌面微件。

#### 4. 自动滚动本地快照（同日防抖原子覆盖）
- 每次有效数据写入后，后台按 5 秒防抖异步生成当日快照：先写 `auto_YYYY-MM-DD.json.tmp` → 校验非空合法 JSON → 原子替换（`renameTo` / `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`）为 `auto_YYYY-MM-DD.json` → 替换成功后再清理超过 7 份的历史按日快照（`pre_import_*` 独立保留最近 3 份），保证同日多次修改均受最新快照保护。

---

## 6. 视觉与交互设计规范（简洁、高级、一眼明了）

### 6.1 色彩与排版系统
- **浅色主题（暖宣纸极简）**：画布 `#F7F6F2`｜卡片 `#FFFFFF`｜次级容器 `#EFECE4`｜描边 `#E5E1D8`｜主字 `#1A1D1A`｜次字 `#646B63`｜苔藓翡翠主强调 `#2D6A4F`｜暖琥珀点缀 `#C48436`。
- **深色主题（深炭石护眼）**：画布 `#111311`｜卡片 `#1A1D1A`｜次级容器 `#232723`｜描边 `#2E332E`｜主字 `#ECEEE9`｜次字 `#959C93`｜翡翠浅绿主强调 `#57B58B`｜暖琥珀 `#DDA153`。
- **排版**：关键数值（行动力 `0..100`、计时器、累计天数）强制 `fontFeatureSettings = "tnum"` 等宽数字；圆角 `20.dp`、充裕留白（`16~20.dp`）、细描边替代重阴影。

### 6.2 页面信息架构（4 个一级 Tab）
1. **今日（Today）**：顶部日期 + 设置入口；① 今日行动力大卡（0~100 圆弧进度 + 今日专注时长/利用率徽标，点击弹「构成拆解」Sheet）；② 实时 AI 总结卡（正文、来源徽标、刷新微光、编辑/刷新按钮、手写锁定态新建议采纳条）；③ 长期习惯一键打卡横向胶囊条；④ 今日已完成列表（时间倒序，支持编辑/删除/费曼微复盘/可选底线达标点亮）；右下角单一 `+` 按钮随时记一笔。
2. **回顾（Review）**：顶部**三段切换**——`按日历` / `按项目趋势` / `复盘金句`。
   - `按日历`：月历热力图（5 档翡翠深浅映射 0~100 行动力）+ 选中日明细（行动力 + 历史总结 + Done 列表 + 当日独立专注汇总）+ 轻量间隔时光回顾（7 天/30 天前）。
   - `按项目趋势`：按习惯查看累计总量、活跃天数、近 30 天趋势图与历史记录。
   - `复盘金句`：聚合展示含费曼一句话微复盘的成长记录时间线。
3. **专注（Focus）**：顶部三模式切换（`倒计时` / `番茄` / `正计时`）+ 中央大字号极简环形计时器 + 预设时长（15/25/45/60m + 自定义）+ 可选标签 + 控制栏（开始/暂停、独立重置、提前结束并记录）+ 下方「今日独立专注流水与当日时间利用率」。
4. **成长（Growth）**：累计活跃天数 / 累计总行动力 / 当前弹性连续与缓冲盾余额 + Canvas 可滑动「成长地图」10 站地标与纪念卡 + 近 16 周行动力热力图 + 间隔时光胶囊。
5. **设置与数据（Settings）**：DeepSeek 在线 AI 配置（默认 `https://api.deepseek.com` + `deepseek-flash`，自定义模型与 Key + 连通性测试）、长期习惯管理（含 B2 可选底线开关）、数据备份（导出 JSON / 导入并选合并或覆盖 / 近 7 日自动快照列表一键恢复）、外观与专注偏好、版本与签名说明。

---

## 7. 分阶段开发与验收里程碑（依赖闭合顺序）

所有编码在独立 Git Worktree 中按以下 4 阶段推进，每阶段完成后由程序员自测通过并提交，再由架构师逐阶段验收：

| 阶段 | 交付内容 | 必须通过的验收门禁 |
| :--- | :--- | :--- |
| **Milestone 1** | Android Gradle 工程脚手架（Gradle 8.10.2 + AGP 8.7.2 + Kotlin 2.1.0 + KSP + Room 2.7.0 + Compose BOM 2025.01.01）、`scripts/build.ps1`、Room 5 表（含 Schema 导出至 `app/schemas/`）+ DataStore + 手动 DI、**前移 `ActionScoreEngine`（含同习惯日合并防刷分）与 `StreakEngine`（逐日状态机）纯函数引擎**、完整 `BackupRepository`（严格校验 + 前置快照 + 原子事务导入 + UUID 合并重算 + 脱敏 + 防抖原子滚动快照） | 全量 JVM/Robolectric 单测通过：覆盖评分引擎全场景（量化饱和、拆分防刷分、科研推进、专注效率差、仅专注封顶、边界/非法值）、缓冲盾逐日模拟（跨月/跨年/连缺/今日不预扣）、真实 Room 事务回滚、重复导入幂等、损坏备份与悬空引用拒绝、改 `aiBaseUrl` 清 Key；`assembleDebug` 成功出包 |
| **Milestone 2** | 双模 AI（`DeepSeekAiClient` 默认 `deepseek-flash` + `OfflineAiEngine` + `HybridAiRouter`）、条件更新难度异步回填（`revision` + `difficulty_locked`）、按 `dateKey` 独立防抖 `RealtimeSummaryCoordinator`（手写锁定全链路保护 + `CancellationException` 透传）、「今日」页面完整闭环 + 最小习惯创建与 AI 配置测试入口（保证 M2 可独立验收） | 新增并发与 AI 单测全通过：延迟返回不覆盖新编辑、删除记录后旧 AI 返回不复活、多日期并发防抖互不吞事件、手写锁定在空日/统计重算/刷新下不被覆盖、取消旧请求不触发离线脏回填；`assembleDebug` 成功 |
| **Milestone 3** | `GrowthMapEngine`、「回顾」页面（三段切换：月历热力图 + 当日明细含独立专注汇总 / 按项目长期趋势 / 复盘金句 + 间隔时光回顾）、「成长」页面（Canvas 成长地图 10 站地标与纪念卡 + 近 16 周热力图 + 弹性连续与缓冲盾展示） | 成长地图阈值解锁与无限星途单测、历史导入后成长值与联合统计一致性单测通过；UI 完整可导航无崩溃；`assembleDebug` 成功 |
| **Milestone 4** | `FocusTimerService` + `FocusAlarmReceiver` + `ActiveFocusStore`（前台服务 API 29–34 合规、进程被杀/重启恢复、AlarmManager 唤醒、到时立即幂等入库、1 秒心流自评更新、防双响单路径提醒、番茄休息不入流水）、「专注」页面、Glance 桌面微件（多节点主动刷新）、完整「设置与数据」页面（DeepSeek 连通测试、习惯管理、备份导出/导入与自动快照恢复、外观与专注偏好）、视觉细节精修 | 专注结算幂等/跨午夜到期归属/重置计数/番茄休息不计入单测通过；全量单测绿灯；`assembleDebug` 与配置签名后的 Release APK 均构建成功；Manifest 权限与 `allowBackup="false"` 核查通过 |

---

## 8. 风险清单与验收基线

1. **Android 14 前台服务与通知权限**：声明 `FOREGROUND_SERVICE_SPECIAL_USE` 及 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`，区分 API 34+ 与 API 29–33 的 `startForeground()` 重载；拒绝通知权限时应用不崩溃并走应用内单路径提醒；提醒不双响。
2. **DeepSeek 降级与密钥安全**：所有网络调用设硬超时，非 `CancellationException` 异常统一静默回落 `OfflineAiEngine`；`aiApiKey` 绝不进入任何备份、快照、日志与系统自动备份，变更 `aiBaseUrl` 自动清空旧 Key。
3. **跨版本数据继承与签名保护**：固定 `applicationId = "com.donelist.app"`，Room 开启 Schema 导出且禁用破坏性迁移；备份包带 `backupSchemaVersion` 与严格校验器，导入前自动落盘紧急回滚快照，事务级保证数据不损坏。
