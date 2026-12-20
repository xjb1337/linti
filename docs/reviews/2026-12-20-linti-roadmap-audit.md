# Linti 商业级迭代方案 审计报告（只读）

- 审计日期：2026-12-20
- 审计对象：`C:\Users\liu\Desktop\linti_commercial_grade_roadmap_spec.md`
- 对照实现：`E:\linti`，`HEAD` = `origin/main` = `7a690a2c488461de953c7027bcd1c65d4a40908a`（v1.3.0）
- 审计方式：逐条对照当前工作树与 git 历史，只读；未修改任何代码或数据。

## 结论

**方向值得做，但这份文档不能按原文直接交给编码模型执行。**

产品选题、阶段顺序和几处数据建模直觉是好的（独立 `mastered_questions` 表、独立高亮表、快照式同步而非 CRDT、不引入重型 WebDAV 库）。但文档的基线已经过期，且存在多处相互矛盾的版本规划、会把 Room 迁移/旧备份直接做挂的 DDL，以及不存在的函数名和入口名。以现状开工，Phase 1 第一刀就会在编译或开库校验处卡住，后面的版本号也全部对不上。

**建议：先退回修订为 v2，再启动实现。** 修订顺序：① 重定基线；② 统一版本/迁移账本；③ 修下面的 P0；④ 把“或”选项定死并补可测验收。

| 维度 | 评价 |
|---|---:|
| 产品方向与覆盖 | 8 / 10 |
| 技术判断（选型） | 6 / 10 |
| 作为“可直接执行规格”的成熟度 | 3 / 10 |
| 现状下的开工风险 | 高（P0 阻断） |

## 一、做得好的地方

1. **阶段顺序合理**：Phase 1 主要是低耦合的刷题体验；Phase 2 才动题干模型/内容结构；Phase 3 再做生态与同步。先让重度用户感知提速、再做重数据模型、最后铺生态，符合投入产出。
2. **几处数据建模是对的**：`mastered_questions` 独立表与题库内容解耦、高亮独立表不与笔记删除耦合、WebDAV 采用“可靠快照 + 冲突决策”而非字段级 CRDT、坚持本地优先。
3. **有约束意识**：明确写出 Room Migration + schema 导出、`BackupCodec` 兼容、`ai_question_drafts` 不进备份的既有测试契约、`BankShareArchive` 严禁带个人学习数据。
4. **部分验收标准写成了可验证行为**（如 1.2 的“连错 3 次再对 1 次”、2.1 的导入样例），且指出不引入重型第三方库。
5. **安全被当作一等公民提出**（https、拒私网、sha256、冲突不静默覆盖）——方向正确，但实现边界还差很多（见 P1）。

## 二、P0 阻断项（修完才谈执行）

### P0-1 基线已过期：原写的 `origin/main f87fb5b` 是 v1.2.0，当前 main 是 v1.3.0，Phase 1 (v1.3) 撞已发布版本

- 文档第 4 行称基线 `origin/main f87fb5b`。实际 `git rev-parse origin/main` = `7a690a2` = `HEAD`；`f87fb5b..HEAD` 有 3 个 commit：`6cbcbd8`（feat: 导题解析与刷题交互体验升级）、`f860dbf`（merge）、`7a690a2`（release: 临题 v1.3.0），合计 33 个文件 +592/−423。其中 [QuizScreens.kt](E:/linti/app/src/main/java/com/xjb/linti/ui/screens/QuizScreens.kt) 变动 236 行，[QuizExamCoordinator.kt](E:/linti/app/src/main/java/com/xjb/linti/ui/QuizExamCoordinator.kt)、[LintiRepository.kt](E:/linti/app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt)、[HomeScreen.kt](E:/linti/app/src/main/java/com/xjb/linti/ui/screens/HomeScreen.kt)、[ImportOcrCoordinator.kt](E:/linti/app/src/main/java/com/xjb/linti/ui/ImportOcrCoordinator.kt) 也被改过。
- [app/build.gradle.kts:12-13](E:/linti/app/build.gradle.kts#L12-L13) 当前 `appVersionCode = 21`、`appVersionName = "1.3.0"`（f87fb5b 处还是 20 / 1.2.0）；[docs/releases/v1.3.0.md:3](E:/linti/docs/releases/v1.3.0.md#L3) 明确写着“零数据库结构迁移、Room schema v14 不变”。v1.3.0 已占用，[release.yml](E:/linti/.github/workflows/release.yml) 还会拒绝覆盖已存在的 Release。
- 结论：文档的 Phase 1 (v1.3) / Phase 2 (v1.4) / Phase 3 (v1.5) 整个向后错位；全文对“现有代码”的描述和行号也要按 7a690a2 重校。
- 建议：基线改为 `7a690a2`，阶段版本改为 **v1.4.0 / v1.5.0 / v1.6.0**（versionCode 22 起），并同步更新 `docs/releases/`。**不要**退回 f87fb5b 开工，那会把已发布的 v1.3.0 改动丢掉。
- 仍然成立的事实：`LintiDatabase.version = 14`、`exportSchema = true`（[LintiDatabase.kt:32-33](E:/linti/app/src/main/java/com/xjb/linti/data/db/LintiDatabase.kt#L32-L33)），`BackupCodec.CURRENT_VERSION = 14`（[BackupCodec.kt:56](E:/linti/app/src/main/java/com/xjb/linti/data/backup/BackupCodec.kt#L56)），最高迁移为 `MIGRATION_13_14`。

### P0-2 “每次只让编码模型做一个子模块” × “Phase 级统一 Room 版本” 自相矛盾

- §0.1（第 11 行）与 §4（第 239/245 行）要求逐个 Phase、每次只做一个子模块；但 1.1（第 47 行）与 1.2（第 68 行）都写 `MIGRATION_14_15` + `BackupCodec 14→15`，2.1（第 136 行）与 2.2（第 155 行）都写 `MIGRATION_15_16`。
- 先做 1.1 会把 version 推到 15、导出 15.json；1.2 再改“14→15”的 migration，对已升级用户不会执行；改回去改 15.json 又违反 Room schema 不可变。先后顺序一换同理。2.1/2.2 也一样。
- 建议：每个 Phase 先做一次“schema 定稿”提交，把该 Phase 所有表/列/索引进**同一个**迁移，其余子模块只改业务层、不再动 version；或给每个子模块独占版本号并全表重排。不能两者都按本文执行。

### P0-3 1.2 的 `mistake_reason TEXT DEFAULT NULL` 与 `@ColumnInfo` 不匹配，14→15 迁移校验必挂

- 方案第 68 行写 `ALTER TABLE wrong_items ADD COLUMN mistake_reason TEXT DEFAULT NULL`，第 67 行 Entity 只写 `@ColumnInfo(name = "mistake_reason") val mistakeReason: String? = null`（没有 `defaultValue`）。SQLite 的 PRAGMA 会把该列 `dflt_value` 读成字符串 `"NULL"`，而 Room 期望的 `defaultValue` 是 null（参考生成的 `LintiDatabase_Impl.java:378` 的 `new TableInfo.Column(..., null, ...)`），`TableInfo` 比对失败 → 开库报 “Migration didn't properly handle wrong_items(...)”。
- 现有惯例：[Migrations.kt:87](E:/linti/app/src/main/java/com/xjb/linti/data/db/Migrations.kt#L87) 的 `mastered_at INTEGER` 就是不带 DEFAULT。建议 `ADD COLUMN mistake_reason TEXT`（要么让 entity 的 `defaultValue` 与 DDL 逐字一致）。
- 同类遗漏：新表要在 `LintiDatabase.entities` 注册（[LintiDatabase.kt:9-31](E:/linti/app/src/main/java/com/xjb/linti/data/db/LintiDatabase.kt#L9-L31)）、加 `abstract fun masteredQuestionDao()`（36-53 行）、`create()` 挂 `MIGRATION_14_15`（61 行）、导出 `15.json`；[LintiDatabaseMigrationTest.kt:150-154](E:/linti/app/src/test/java/com/xjb/linti/data/db/LintiDatabaseMigrationTest.kt#L150-L154) 的 `addMigrations(...)` 写死到 13→14，不追加 14→15 的 full-chain 会抛 IllegalStateException。

### P0-4 2.1 的 `group_id` 只 `ALTER TABLE ... DEFAULT NULL`，没有外键 → Room 迁移校验失败

- 方案 134-136 行让 `QuestionEntity` 加“外键指向 question_groups(id) ON DELETE SET NULL，加索引 `Index("group_id")`”，但给 `MIGRATION_15_16` 的 SQL 只有 `ALTER TABLE questions ADD COLUMN group_id INTEGER DEFAULT NULL`：没有 `REFERENCES question_groups(id) ON DELETE SET NULL`，也没有建 `index_questions_group_id`。
- Room 会按 Entity 的 FK 定义校验实际表：无 FK 就报 `Migration didn't properly handle questions(...)`；且给既有表加 FK 通常要重建 `questions` 表（SQLite 的 ADD COLUMN 可带 REFERENCES 但必须写全，且列默认 NULL），方案要把这一点写清楚。还要在 `QuestionEntity` 的 `foreignKeys` 数组加 FK、`indices` 加 `Index("group_id")`、`LintiDatabase.entities` 注册 `QuestionGroupEntity` 和新 DAO。
- 同节：`sharedStem: String` 非空对 SHARED_OPTIONS 型无意义（应用 `""` 或 nullable）；`sharedStem` 图/`sharedOptionsJson` 未进 `QuizQuestion`（`Models.kt:215-230` 无这些字段），`OptionShuffler` 乱序会把公用选项的 labelMap 打乱，必须规定 B 型不 shuffle。`ExamBuilder.build`（ExamBuilder.kt:34-56）按题型 shuffle→wrongFirst→take，`TopicPractice.drawQuestions` 两次 shuffle：目前的“必须相邻递增”只是口号，会在 `take()` 边界把组截断。需写成“组为最小抽取单位”，并处理 wrongFirst 组级判定。
- `QuestionEntity` → `Question`/`QuizQuestion` 的 Mappers 不补字段会静默丢 group 信息（Mappers.kt:30-76），`ExamDraftCodec` 等持久化构造点也要补。

### P0-5 多处函数/入口名是虚构的，照写会编译不过

| 方案写法 | 实际（证据） |
|---|---|
| `startRandomQuiz` / 随机刷题入口 | 无此函数。随机刷题 = [HomeScreen.kt:341-355](E:/linti/app/src/main/java/com/xjb/linti/ui/screens/HomeScreen.kt#L341-L355) 的 `startRandomFor` 调 `viewModel.startTopicQuiz(...)`；无 RANDOM 枚举 |
| `viewModel.startTopicPractice(bankId, chapterId, limit = 15, wrongFirst = true)`（第 172 行） | 不存在。实际 [AppViewModel.kt:387-393](E:/linti/app/src/main/java/com/xjb/linti/ui/AppViewModel.kt#L387-L393): `startTopicQuiz(bankIds: Set<Long>, types: Set<QuestionType>, count: Int, random: Random = Random.Default, chapterIds: Set<Long?>? = null)`；`types` 不能为空（QuizExamCoordinator.kt:319），count>候选返回 Failure（TopicPractice） |
| `submitExam`（第 190 行） | 不存在，[LintiRepository.kt:1017](E:/linti/app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt#L1017) 是 `submitExamSession(...)` |
| `BankShareArchive.importBankZip(...)`（第 215 行） | 不存在，实际是 [BankShareArchive.kt:395](E:/linti/app/src/main/java/com/xjb/linti/data/share/BankShareArchive.kt#L395) 的 `stage(...)` + [LintiRepository.kt:1261](E:/linti/app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt#L1261) 的 `importBankShare(...)` |
| `LintiRepository.SQL_IN_CHUNK_SIZE`（第 15 行） | 存在但 [LintiRepository.kt:1728-1729](E:/linti/app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt#L1728-L1729) 是 `private companion object` 的私有常量，类外根本无法引用（值 500 对）；要么改 internal、要么另设公共常量 |
| `ExamBuilder.build` 的 skipMastered 参数 | 实际 build 签名只有 config/questions/wrongQuestionIds/answeredQuestionIds/random（ExamBuilder.kt:6-12），没有 skip 参数；必须在 startExam:472 传过滤后的 questions，或在 build 增参 |

### P0-6 1.1 的“斩题过滤”直接改列表会弄坏顺序练习进度与完成判断，且漏掉 8 个入口

- `startSequenceQuiz`（QuizExamCoordinator.kt:179-225）：`currentIndex` 来自 `PracticeProgressEntity`，是对**全量 questions 列表**的下标（189 行 `coerceIn`、219-223 行回存）。过滤后下标整体移位 → 恢复错题；`sequenceRoundComplete` / `sequenceAnsweredCount` / HomeScreen:330 的 `sequenceAnsweredCount >= questionCount` 也按全量数算 → 永远不完成。要改 `questionId` 游标/在本轮保存“已斩题快照”的序号语义，不能只 filter。
- 漏的入口至少：`startPastPaperQuiz`、`startWrongQuiz`、`startFavoriteQuiz`、`startWeakPointQuiz`、`startSingleQuestionQuiz`、`startFilteredBankQuiz`、`resumeLastPractice`、`startExam`（ExamBuilder）。方案只说四种，其他入口会继续出已斩题。应抽一个统一过滤层并全入口列出。
- `startTopicQuiz` 的 count > 候选数会直接 Failure（TopicPractice.kt:81-83），过滤后要 `min(count, 候选数)`；过滤后 0 题的提示只在部分入口有。
- 命名冲突：现有 `WrongItemEntity.masteredAt`（错题已掌握）和 `QuizPreferences.masteryThreshold` 的 “mastery” 语义已占位，再用 `mastered_questions/masteredIds` 会混淆；建议叫 `skipped/mastered` 明确区分或改名 `skipped_questions`。`QuizPreferences` 没写 setter/StateFlow/UI 开关位置。

### P0-7 `BackupCodec.validateCurrentShape` 是 >=8 全量必填的严格校验：v15 新字段不按版本分支会拒掉所有 v14 旧备份

- [BackupCodec.kt:191-238](E:/linti/app/src/main/java/com/xjb/linti/data/backup/BackupCodec.kt#L191-L238) 的 `validateCurrentShape` 对 `version >= 8` 的每个 `fields` 数组逐字段 `require`，`root.requiredArray(arrayName)` 也一律必需。若把 `masteredQuestions` 简单加进必填表 / `wrongItems.mistakeReason` 设为必填，v14 旧备份全部抛“无效”。必须 `if (version >= 15)` 分支、encode 也只在 >=15 写；旧版走默认 null/empty。
- `BackupPayload` 只是数据结构，真正读写还要改：`LintiRepository.exportBackupJson` 1164-1195（手工组装、没抓新表）、`restoreBackupJsonInternal` 1518-1568（先删所有表、先插 questions 再插子表；masteredQuestions 的 questionId 要经 `questionIds` 重映射，否则指向旧号）。只改 Codec 不够。
- `BackupCodecTest.kt:33` 硬编码 14 的断言要改；`wrongJson/wrongFromJson` 的严格不变量（corrected==masteredAt!=null 等，439-465 行）也要与新字段一起验证。`ai_question_drafts` 的不备份契约确实存在（AiQuestionRepositoryTest.kt:157-162），不要动是对的。
- 另外 `SQL_IN_CHUNK_SIZE` 私有，1.2 的 `questionId IN (:ids)` 分块不能“沿用”。

### P0-8 2.2 的“放 NoteEntity 新增列”方案不可行：`saveNote` 会用新对象覆盖掉高亮列

- [LintiRepository.kt:798-813](E:/linti/app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt#L798-L813)：`saveNote(questionId, content)` 空文本就 `noteDao.delete(questionId)`（高亮一起没了），非空则 `NoteEntity(questionId, content, createdAt, updatedAt)` 新构造（不传 highlightsJson 就回默认 `"[]"`）→ 每次记笔记都清掉高亮。
- 方案第 155 行同时列“NoteEntity 列 / 独立 question_highlights 表”两案又说“推荐直接独立表”——一份“直接执行”的规格不该把决定留给执行者。**必须定为独立表**：`question_highlights(question_id PK, spans_json, updated_at)` + FK CASCADE + DAO/注册/迁移/备份和 `cleanImages` 都不涉及；并定义 offset 单位（UTF-16）、合并/重叠/相邻规则、编辑题干后截断、UI 选区的状态归属。
- 2.2 的验收只有“区间合并算法单测”，没有组件/持久化/备份验收；补。

### P0-9 3.3 OCR“拍完即刷”会绕过现有两道硬门槛，AI 草稿全带 needsReview 入了库会是 0 题

- `ImportOcrCoordinator` 的 OCR 状态 `requiresValidAnswers = true`（UiStates.kt:122-125 的 `blockingDraftCount`、isSplitFile/requiresValidAnswers 在 908-913 等），blocking 草稿存在时原本必须回校对；跳过 `ImportReviewScreen` 就绕过了这道门。`ConfirmImportUseCase.execute(... onlyValidAnswers=true)`（ConfirmImportUseCase.kt:50-58）会静默 `filter { !draft.needsReview && ... }`，而 OCR 的 AI 草稿一律 `needsReview = true`（ImportOcrCoordinator.kt:2090-2095）→ 极速路径可能“success 但 0 题”。方案必须写清：仅 `blockingDraftCount == 0` 的草稿允许极速；否则回退校对；不得绕 `DraftValidator`。
- 3.3 还漏：去重只在 `ImportReviewScreen` 做（185-187），`LintiRepository.insertImportQuestions` / ConfirmImportUseCase 没去重 → 极速路径必出重复题；“随手拍题本”无实现、`createBank` 无唯一约束（LintiRepository 240-251），并发/改名处理未定义；`startFilteredBankQuiz` 可接但需 `replaceQuestionInSession(828)` 才可“边刷边改”。
- 同类空头 API：3.1 的 `submitExam`（见 P0-5）、不存在 `linti://` deeplink（AndroidManifest 24-27 仅 MAIN/LAUNCHER，MainActivity 无 onNewIntent/取 intent）、无 `glance-appwidget/lifecycle-process/WorkManager` 依赖与 widget 类/XML/receiver；3.2 无持久化订阅表（数据库也没为 Phase 3 预留 Room 升版）；3.4 的 `SecureSettingsStore` 有明文 fallback（SettingsStore.kt:134-137）等。

### P0-10 3.2 的安全模型只有一句话，按现有 `SharedHttp` 做不出承诺的防护

- [SharedHttp.kt:16-17](E:/linti/app/src/main/java/com/xjb/linti/data/net/SharedHttp.kt#L16-L17) 是默认 `OkHttpClient()`：默认跟随 redirect，没有 DNS/IP 校验。“强制 https、拒绝 userinfo/私网/回环”必须 `followRedirects(false)` + 每一次跳转都重查 + 自定义 Dns 防 DNS rebinding + 拒绝 169.254.169.254 / 100.64/10 / 0.0.0.0 / ::1 / fc00::/fe80:: 等，还要限流式大小上限、.part 原子改名、清理。
- `sha256` 来自同一个可被篡改的 manifest/URL：只能防传输损坏，不能防恶意源（authenticity），需要 manifest 签名（内置公钥验签）或明确“用户自行担责”；`sizeBytes`/`questionCount` 是自报，不可信。ZIP 解压上限沿用 BankShareArchive stage 的 32/30/128MB/5000 条也需明列。
- 3.2 没有“已导入状态”的数据模型：无表、无字段，而新增表要 Room 14→15 迁移（和 Phase1/2 的版本规划一起重排）；也没有说订阅元数据是否进 BackupCodec。3.4 的 TOCTOU（GET manifest→PUT 无 ETag/If-Match）、无 `minReaderVersion`（BackupCodec.decode 的 `require(version in 1..CURRENT_VERSION)` 会拒绝新版本备份）同样要补。

## 三、P1 级：不改会大幅返工/有数据风险

1. **1.2 的 `mistakeReason` 不只在 Entity**：`WrongItemState`（Models.kt:284-293）、`Mappers.kt`、`WrongItemStateMachine.onWrong`（新构造而非 copy）、`Rows`/两段 WrongItem SQL（Daos.kt:435-483）都得透传，否则一次新错题记录就会经 `toEntity().upsert(REPLACE)` 把它写回 null。微轨迹只在“开启会话时一次性加载”也会在新提交后不更新；`question_attempts` 包含 answerViewed/RECITE/FLASHCARD/EXAM，口径必须先定，且 `(question_id, answered_at DESC)` 需要复合索引，不能 N+1 全表拉。
2. **1.3 音量键的“共享回调通道”不存在**：MainActivity 无 dispatchKeyEvent；`LintiRoot.kt` 的 navController 是局部变量，Activity 拿不到 `Routes.Quiz`。要新增进程级 dispatcher + DisposableEffect 注册 onNext/onPrev（AppViewModel:432-433 已有封装），处理 ACTION_DOWN 非 repeat、吞掉对应 UP、退出/转屏注销、全屏弹窗与 TextField 焦点 gate；否则会抢系统音量。草稿纸 `remember` 在 page 内切页就丢、`List<StrokePath>` 不可 rememberSaveable，还需自定 Saver；pointer 冲突要 `awaitEachGesture` 消费。
3. **1.4 无验收与测试**：该节没有验收/单测；“改 AiExplanationClient 的 prompt”会撞 `OpenAiExplanationClientTest.kt:67-70` 对原有 8 个关键词及 :62 key 的逐字断言；中文关键词分词无依赖（可复用 `QuestionDeduplicator.diceSimilarity`）；`startFilteredBankQuiz:411-415` 会丢跨题库结果。2.3 的 `computeWeakChapters` 是全新的（StudyStatsCalculator 无此函数），公式里 `unansweredRatio`、`<3 降权` 的系数都没有定义；也没有 `bankId` 范围参数，`UiStates.kt:352-360` 无章节字段；`observeTodayReviewSummary(now:Long)` 固定 `now` 过午夜不刷新；`dueFlashcardsCount` 不存在，`pendingWrongCount` 只有 `BankSummary.pendingWrongCount`（Models.kt:96, Daos.kt:58）；“错题 14 / 闪卡 10 合计 24”不是恒等式（可能重复），无合并复习 Mode。
4. **0 编译器警告无构建支撑**：app/build.gradle.kts 无 allWarningsAsErrors / -Werror；android.yml:35、release.yml:110 跑的是 `testDebugUnitTest lintDebug`，不是只跑单测。要么配置 `allWarningsAsErrors=true` + 补 lint gate，要么删掉这个指标。
5. **迁移测试与 AGENTS 不一致**：AGENTS.md:6 写的 `ChapterMigrationTest.kt` 不存在；实际唯一 `addMigrations` 调用点是 LintiDatabaseMigrationTest.kt:150-154，且 14→15 全链 test name/常量 (`…to-14.db`) 也要改；另 `ImportReviewDraftPersistenceTest.kt:37` 也走 MigrationTestHelper 13→14，须补新版本。文档第 0 节照抄时不要写这个错名。
6. **第 0 节漏引 AGENTS.md 的硬约束**：`cleanImages` 必须纳入引用 QuestionImage 的新实体、`QuestionImageStore.FILE_NAME` 64 位小写 hex、`LintiViewModel` 构造命名参数兼容、长耗时必须在 viewModelScope、发版 version/tag 规范。
7. **P1 安全/自动备份**：3.4 自动备份在 filesDir 无触发（无 ProcessLifecycleOwner/WorkManager）、无 lastAutoBackupAt、无配额；BackupArchive 含全部图片（MAX_TOTAL 256MB/单图 30MB），5 份最坏 1.28GB；exportBackup 在数据库事务内写 ZIP（LintiRepository.kt:1197-1200）不能接网络流。3.4 的“凭据同级加密”要盯 SecureSettingsStore 明文 fallback。
8. **P1 其他**：3.1 `studySummary` 是 AppViewModel 的 VM 方法（677-693），没有独立的“待复习题数”；只在 commitPracticeAnswer/submitExamSession 广播刷 widget 会漏 restoreBackup、deleteExamHistory、跨日等；onUpdate 主线程 10s 需 goAsync。3.3 的“随手拍题本”建库非幂等。3.2 列表/下载/校验还有更多需细化。

## 四、文档层面的优化（“审计意见”不仅是挑错）

1. **先冻结 baseline manifest**：写清 commit SHA、`appVersionName/Code/`、Room version、BackupCodec version、tests count；每次改动后重跑 `git diff --stat`。当前写 f87fb5b 的基线已经不可用。
2. **统一“一个 Phase 一次迁移”的账本**：给一张表：phase / DB version / migration / schema json / BackupCodec / BankShareArchive version。把 1.1、1.2 的 DDL 合成同一版；如果坚持子模块单次交付，则明确“只有第一个子模块动 schema，其它子模块等它合并后再开工”的依赖关系。
3. **所有“或”都定死**：1.2 的查询方式（SQL 还是 Repository 聚合）、2.2 的 NoteEntity vs 独立表（选独立表）、3.1 Glance vs 原生（选原生）、1.3 “保留或清空”（给规则）。“给编码大模型直接执行”的文档不能把设计决策留给模型。
4. **补 Definition of Done / 可测验收 / 非目标**：1.4 和整个 Phase 3 目前没有“验收与单测”；每条需求应有：前置数据、操作、可断言结果、涉及单测文件；并补“不做什么”、性能预算（题量 10 万时列表），优先级和粗略工作量。当前 11 个子功能横跨 3 个 release，建议砍到 1.x 每版 2–3 个核心功能，其余放 backlog。
5. **建议增补测试矩阵**：每个迁移给 1→N 全链 + 旧版备份（v14 最旧可读） + 新表写入恢复；每日复习跨天；斩题/高亮/错题恢复等状态迁移。测试文件名/路径按当前 repo 真实（`app/src/test/...`，不是 androidTest）。
6. **加回滚/灰度与安全说明**：DB 升级前应有强制备份或失败回滚；WebDAV/订阅源需要隐私告知、用户同意、凭据清除；不能只写“无后端成本”。
7. **文档引用方式**：全文的行号/函数名会随 v1.3.0 失效，建议用“符号名 + 文件”而不是行号描述现状。

## 五、建议的下一步

- **本次结论：方案不通过审计，暂不进入实现。** 建议把本报告回给方案作者，按 P0-1→P0-2→其余 P0 的顺序修订，产出 v2 后再审一轮。
- v2 最小可开工门：基线=7a690a2；阶段号=v1.4/1.5/1.6；一个 Phase 只有一张 migration 账；所有迁移有 old→new 全链测试及旧备份兼容策略；库内引用符号全部真实存在。
- 若要我继续：下一轮可以只审 v2 的 Phase 1 1.1（1 个垂直切片）并给实施步骤，不会先改代码。

---

*本报告为只读审计产物，未更改任何源码、测试或数据。*
