# 临题 v2.2.1 稳定性修复交接书

适用仓库为 xjb1337/linti。审计基线为 7c9171f1f19557f2e0cc2d9ca54246c784789ba6。下文“实施计划”保留原始范围与验收标准；**实际进度以下方“当前实施快照”为准**。

## 当前实施快照

**2026-12-26 继续接手完成。** 已在上轮暂停工作区上完成二次复核、lint 复现检查、17 项审查风险修复和最终门禁。当前所有改动仍在工作区，**未提交、推送或发布**。Room 仍为 **schema v19**，备份协议仍为 **v17**；后续批次表格保留历史背景，冲突时以本节为准。

后续已按最新 `AGENTS.md` 的最小改动规则清理新增重型/压测测试、测试专用生产钩子和冗余代码；功能修复、v19 迁移回归与 Web 回归保留。下文中的 TDD、完整门禁、20 次重复和压测命令仅作历史记录，不再作为执行要求。

### 清理前验证记录（历史）

- 强制重跑完整门禁成功：`testDebugUnitTest testReleaseUnitTest lintDebug --rerun-tasks --no-daemon --stacktrace`，72 个任务全部执行，日志 `/tmp/linti-final-gate3-20261226-131929.log`。
- 最终 XML：Debug **895 项**、Release **895 项**，失败、错误、跳过均为 0；lint **0 error、34 warning**；Web 语法检查与 **49 项**测试通过；`git diff --check` 通过。
- 上轮暂停时 `:app:lintAnalyzeDebugUnitTest`、`:app:lintAnalyzeDebugAndroidTest` 的失败在单独强制重跑和完整强制门禁中均未复现。未据此宣称已定位根因，也不得禁用 lint；后续若再现，保留首个完整异常栈。
- 最终审查流确认上述修复覆盖严格草稿校验、导出与恢复记录上限一致、所有归档重载在打开 ZIP 前校验、HTTP 失败传播及 PDF 页码失败处理。

### 最新审查与新增修复

| 范围 | 处理与防线 | 回归入口 |
|---|---|---|
| 图片发布与清理竞态 | 校对草稿保存、草稿首次发布、正式导入事务和直接题目入库均先取得图片目录协调范围，再进入 Room 事务；发布后释放 retain 也不影响清理快照一致性。 | QuestionImageConcurrencyTest |
| 考试快照引用 | `cleanImages()` 改为完整解码 ExamPaperCodec / ExamDraftCodec，不再用原始 JSON 正则扫描；合法 `\u` 转义题图引用可保留，损坏快照会中止清理。 | ExamDraftBackupRestoreTest |
| 考试快照严格性 | acceptedAnswers 与 sharedOptions 使用严格 JSON 形状校验，拒绝非数组、非对象、非字符串及空选项，不再静默丢弃后重写。 | ExamDraftBackupRestoreTest |
| 备份读取边界 | 未知字段跳过也执行 64 层深度限制；导出和恢复统一执行每节 250,000、总计 1,000,000 条记录上限；所有归档重载在打开 ZIP 前校验，超限不写出半截 ZIP。 | BackupMemoryStressTest、BackupCodecTest |
| 大校对草稿 | 分块读取先校验元数据、顺序、大小和 SHA-256，再验证跨块 UTF-8，全部通过后才分配完整载荷；严格解码校验 confidence、aiFailures.kind、sourcePages/splitProblems 键、题图数量/文件名/尺寸；保留 `decode()` 对旧草稿的宽容兼容，生产读写和备份走 `decodeStrict()`。 | ImportReviewDraftPersistenceTest、ImportReviewLargeDraftStressTest、Phase2DataIntegrityTest |
| AI 导入边界 | 响应头到达后的慢响应体也会随取消中止；根题干对象可恢复；解析/空结果失败优先于计费提示同时保留两者；PDF 页数仅在未知页时后台加载且失败不会无限翻页；多图无页码映射时可浏览全部原图。 | OpenAiCompatibleAiClientTest、ImportPdfPartialSuccessTest |

### 剩余风险

- 未连接真机，未完成最低支持 API 与低内存设备上的 v18→v19、超大草稿、恢复、旋转/退出及中断演练；禁止使用真实用户库做破坏性测试。
- ZIP 恢复仍持有完整实体列表，单条超大校对快照仍会构建嵌套对象，旧版纯 JSON 入口仍整包解析；大库恢复峰值和目标 URI 中途写入失败仍需后续评估。
- C1 仍只有上轮连续 20/20 未复现记录，跨线程偶发异常根因未定位；不得把未复现写成已修复。

### 工作区边界

- 接手前已有未提交 Web 改动：`app/src/main/assets/web/api.js`、`quiz.js`、`state.js`、`app/src/main/java/com/xjb/linti/data/lanweb/LanApiRouter.kt`、`app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt`、`Phase2DataIntegrityTest.kt`、`LanHttpServerIntegrationTest.kt`、`tests/web/recovery.test.mjs`；另有未跟踪的 `.build/`。不要 reset、清理或整文件覆盖，尤其 `LintiRepository.kt` 同时包含原有 Web 修复和稳定性修复。
- 当前已修改和新增文件完整范围以 `git status --short` 为准；不要用旧标签或基线文件覆盖。所有新增源码、测试和 KSP 导出的 `19.json` 都应保留。
- Room 当前为 **schema v19**，`app/schemas/com.xjb.linti.data.db.LintiDatabase/19.json` 由 KSP 导出。不要回退为 v18，也不要手改 schema。继续改表时必须新增连续迁移、注册迁移并同步所有打开最新库的测试。
- `/tmp/linti-*.log` 是本地过程证据，重启后可能消失；最终交付仍需重跑并记录正式结果。

### 本机验证环境

```bash
export JAVA_HOME="$PWD/.gradle/tools/jdk/Contents/Home"
export ANDROID_HOME="$PWD/.gradle/tools/sdk"
GRADLE=./.gradle/tools/gradle-8.9/bin/gradle
```

### A 批（上轮实现背景，复核结论见顶部）

| 项 | 当前实现与关键决策 | 已补测试/证据 |
|---|---|---|
| 01 备份与考试草稿 | 导出/恢复共用草稿结构校验；把“草稿快照题”和“当前库可更新题”分开，缺题或移库题保留快照身份及图片，不误建题或串题；恢复安装图片与事务结果、回滚纳入同一图片目录锁。 | `ExamDraftBackupRestoreTest`、`Phase2DataIntegrityTest` 及既有草稿恢复用例。 |
| 02 AI 草稿损坏隔离 | 对存档内部 JSON 做严格校验；已坏本地记录按条隔离，正常草稿仍可观察和操作，结构损坏默认拒绝整包恢复，不丢原记录。 | `AiQuestionDraftRecoveryTest`、`BackupCodecTest`。 |
| 08 历史待校对任务 | 用草稿存在性区分可继续项与缺内容的旧任务；旧任务保留但不能继续，不伪造草稿。 | `ImportReviewDraftPersistenceTest`、`Review` 相关 DAO/Flow 回归。 |
| 03 图片并发、回滚与提交边界 | 题目保存、恢复、导入、清理和导出所需文件操作共用图片目录协调；提交前拒绝缺失图片；回滚项容错，失败时保留备份；以 Room 事务块完成与实际 COMMIT 结果区分提交前失败和提交后取消，避免数据库回滚但图片不回滚。 | `QuestionImageConcurrencyTest`、`QuestionImagesTest`、`Phase2DataIntegrityTest`。 |
| 04 异常兜底与编辑生命周期 | 草稿读取异常在业务边界显示可恢复错误，不自动删库。编辑器使用可保存到配置变更的页面 UUID token；旧页面 dispose/保存结果不会污染新页面；同题保存进行中重开时等待旧保存完成后再读，覆盖 WAL 提交可见性。 | `ImportReviewRecoveryBoundaryTest`、`QuestionEditImageLifecycleTest`（当前 5 项）。 |

最近落盘记录：`/tmp/linti-a-batch-final2.log` 为 `BUILD SUCCESSFUL`；`QuestionEditImageLifecycleTest` 的页面 token、延迟关闭、保存失败保留、重试和 WAL 重开读取用例已跑绿。最后一次 A 批独立审查指出的“旧保存未提交时重开读到旧版本”MEDIUM 已通过 `questionEditSaveWaiters` 与文件型 Room/WAL 用例修复，但审查代理尚未看到这组最新改动，必须复核。

### B 批（上轮实现背景，复核结论见顶部）

| 项 | 当前实现与关键决策 | 已补测试/证据 |
|---|---|---|
| 05 PDF 页码追溯 | 原生 PDF、扫描子 PDF、混合 PDF 和图片批次都按实际上传顺序/原页映射；只有确定单页时才自动补页，多页无可信页码保留未定位并允许查看原文件。 | `OpenAiCompatibleAiClientTest`、`ImportPdfPartialSuccessTest`，包含删除草稿后的 `sourcePages` 重排及重开持久化。 |
| 06 坏条目与异常可见 | `AiParseResult` 的 failures/truncated 沿 Pipeline、Run、Coordinator、快照和编解码传递；成功项保留，异常项、空响应、截断、非法选项与格式问题进入统计及校对提示；null 文本用 `optText`；本地配图仅在题干或题号唯一可信匹配时绑定。 | `OpenAiCompatibleAiClientTest`、`ImportPipelineTest`、`ImportPipelineImageMatchingTest`、`ImportTargetDefaultsTest`。 |
| 07 部分成功与计费提示 | 永久失败停止后续请求并保留前批；比较请求页与实际渲染页；混合 PDF 保留文字层和已成功扫描题；重试成功、重试耗尽、累积为空、原生 PDF 重试后降级图片均保留“可能重复计费”提示；PDF/图片临时文件取消时用 `NonCancellable + Dispatchers.IO` 清理。 | `OpenAiCompatibleAiClientTest`（含 40 项）、`ImportPdfPartialSuccessTest`（含全扫描失败、取消清理）。 |

最近一次 B 定向运行生成 7 个测试类共 72 项、0 failure/error/skip，日志 `/tmp/linti-b-batch-final2.log`；其后单独补的“原生 PDF 重试后图片降级仍保留计费提示”用例在 `/tmp/linti-b-fallback-warning.log` 通过。旧 B 审查提出的 HIGH/MEDIUM 已逐项处理，但该审查结论早于最新修复，必须重新复核，不能直接标为已关闭。

### C 批与 C1：主体完成，存在设备和内存风险

| 项 | 当前实现与关键决策 | 已补测试/证据 |
|---|---|---|
| 04 大校对草稿 | schema 升至 v19，新增 `import_review_draft_manifests` 与 `import_review_draft_chunks`。128 KiB 按 UTF-8 字节分块，64 MiB 上限，MANIFEST 记录字节数、块数、SHA-256；读取严格校验缺块、越界、校验值及 UTF-8。`MIGRATION_18_19` 通过 SQLite `substr(CAST(payload_json AS BLOB), ...)` 分片搬运旧行，不改写为破坏性空值；旧坏内容也保留供读取层报告损坏。所有打开最新库的迁移测试已切到 v19。 | `ImportReviewLargeDraftStressTest`、`LintiDatabaseMigrationTest`、`ImportReviewDraftPersistenceTest`；`/tmp/linti-c04-v19-fix.log` 通过。 |
| 09 流式备份 | 新增 `BackupJsonWriter`，`BackupCodec.encode` 与 `BackupArchive.write` 直接流式写 ZIP，并按实际 UTF-8 字节限制；旧字符串入口使用 `StringReader/CharArray` 分块。`Staged` 不再保留原始 JSON 字符串，解码后删除临时 `backup.json`，只留图片。 | `BackupCodecTest`、`BackupMemoryStressTest`；`/tmp/linti-c09-after.log` 通过。 |
| 10 历史回填诊断 | v1 升级/恢复路径保留原会话，区分合法空答案、部分异常、无法解码、缺题和考试排除；只记录脱敏诊断计数，不猜测答案或自动重写无法证明幂等的历史统计。 | `SessionBackfillTest`。 |
| C1 偶发跨线程异常 | 指定失败用例已连续独立执行 20 次，20/20 通过；日志为 `/tmp/linti-c1-run1.log` 至 `run20.log`，汇总为 `/tmp/linti-c1-repeat-summary.log`。 | 原始偶发异常仍未根因定位；不能把 20 次未复现写成已修复。后续仍需记录真机退出/旋转/返回及最低支持 API 结果。 |

100,000 题本机合成压测记录：流式导出归档写入观测峰值约从 862 MiB 降至 221 MiB；临时目录不再保留约 63 MiB 的 `backup.json`，现约为图片本身 1.25 MiB。**剩余高风险**是恢复端 `BackupCodec.decode(String)`/`org.json` 仍整份解析，Stage 峰值仍约 839 MiB；该结果也来自 Robolectric/JVM，不代表低内存真机安全。

### 上轮审查记录（历史状态，已由顶部进度取代）

1. **C 批独立审查尚无有效结论**：首次代理因模型不支持而报错，第二次代理被中断。必须重新发起默认模型的只读审查，重点核查 v19 迁移、分块读取边界、备份流式写入/恢复峰值和临时文件失败路径。
2. **A 批需二次复核**：旧审查确认页面 token 隔离正确，同时提出保存与重开读序竞态；后者已修复并补 WAL 用例。请复核 `questionEditSaveWaiters`、保存失败/取消/关闭交错及无死锁。
3. **B 批需二次复核**：请核对最新收费提示传播、`content:null`、PDF 降级关键词、非法选项可见性和取消清理；旧审查结论不可直接沿用。
4. `BackupCodec.kt` 中部分旧 `*Json()` 编码辅助函数已无调用，可在 C 批审查确认后清理，避免双维护；不要顺便改协议。
5. 尚未在最新工作区运行完整 `testDebugUnitTest testReleaseUnitTest lintDebug`、Web 测试和最终 `git diff --check`。现有定向通过不等于最终门禁通过。
6. 未做最低支持 API/低内存真机上的 v18→v19 迁移、超大草稿打开、备份恢复峰值和取消/磁盘不足演练；这是当前主要剩余风险，不应在最终报告中省略。

### 合并定向回归与完整门禁命令

1. 按顶部记录优先诊断 lint。需要复查业务修复时使用以下定向套件。
2. 运行合并定向套件：

```bash
"$GRADLE" testDebugUnitTest --no-daemon --stacktrace \
  --tests '*QuestionImagesTest' \
  --tests '*QuestionImageConcurrencyTest' \
  --tests '*QuestionEditImageLifecycleTest' \
  --tests '*ExamDraftBackupRestoreTest' \
  --tests '*AiQuestionDraftRecoveryTest' \
  --tests '*BackupCodecTest' \
  --tests '*BackupMemoryStressTest' \
  --tests '*ImportReviewLargeDraftStressTest' \
  --tests '*LintiDatabaseMigrationTest' \
  --tests '*ImportReviewDraftPersistenceTest' \
  --tests '*ImportReviewRecoveryBoundaryTest' \
  --tests '*SessionBackfillTest' \
  --tests '*ImportPipelineTest' \
  --tests '*ImportPipelineImageMatchingTest' \
  --tests '*ImportTargetDefaultsTest' \
  --tests '*ImportPdfPartialSuccessTest' \
  --tests '*OpenAiCompatibleAiClientTest'
```

3. 历史完整门禁命令（不再作为当前要求）：

```bash
for f in app/src/main/assets/web/*.js; do node --check "$f" || exit 1; done
node --test tests/web/*.test.mjs
"$GRADLE" testDebugUnitTest testReleaseUnitTest lintDebug --no-daemon --stacktrace
git diff --check
git status --short
```

4. 最终报告按 01–10 逐项列首次失败证据、最终测试、文件、兼容/回退影响、审查结论和剩余风险；单独说明 schema v19 迁移、备份内存测量、C1 的 20 次结果及未定位根因，并列出本轮修改与原 Web 改动边界。未经授权仍不得提交、推送或发布。

## 给接手模型的任务

请先读项目 AGENTS.md、这份计划和当前 git diff。先完成第一批，按每项“失败用例 → 最小修改 → 回归验证”执行。后续批次按下表顺序开展。若只能做一批，交付该批可独立验证的完整改动和剩余清单。不要因本文件中的推测直接改数据格式。若失败用例无法成立，记录反证和剩余风险。所有数据库操作只用合成测试库和临时目录，禁止接触用户真实数据。未经授权不提交、不推送、不发布、不调用付费模型。

- 审计时工作区已有上一轮 Web 作答恢复及顺序进度修复，涉及 api.js、quiz.js、state.js、LintiRepository.kt、LanApiRouter.kt、Phase2DataIntegrityTest.kt、LanHttpServerIntegrationTest.kt、tests/web/recovery.test.mjs，以及未跟踪的 .build/。保留本地改动，不要 reset、清理或整文件覆盖。换机器后以实际文件为准，单独拉取标签不会包含这些变动。
- 以下行号用于快速定位，以符号名和当前代码为准。主目录为 app/src/main/java/com/xjb/linti/，单测目录为 app/src/test/java/com/xjb/linti/。先用 CodeGraph 定位调用方和影响范围。
- 实际 Room 版本为 18。备份协议为 17，12 起使用 ZIP。二者独立演进。没有持久化结构变化时不要升版。禁止破坏性迁移、清库兜底、手写 Room schema、吞掉取消、用空集合掩盖损坏或跳过失败测试。
- 当前基线曾跑通 Web 49 项、Debug 和 Release 各 770 项。AI 出题界面测试曾出现一次跨线程异常并伴随 Espresso 等待超时，单独复测及全量重跑通过。不能据此认定生产闪退已定位。上次 lint 为 0 错误、34 警告。请记录本机基线和变动。

| 批次 | 工作项 | 独立交付条件 |
|---|---|---|
| A 数据保护 | 01、02、08、03；04 的异常兜底及独立调查 C1 | 坏备份不覆盖本地，正常快照可恢复，旧任务不会误导用户，强制并发交错测试通过。无需改表 |
| B AI 导题 | 05、06、07 | 页码可追溯，异常可见，后续批次失败仍能校对已完成结果。先不新增持久化格式 |
| C 大数据与兼容 | 04 压测及必要时分块、09、10 | 先交测量结果，再按实测选择变更。涉及 schema 时单独评审迁移和回退 |
| D 可选增强 | 跨进程断点续传、异常草稿导出工具 | 另行确定产品策略，不与必要修复绑定 |

## A 批次

### 01 高优先级 · 题目变更后，考试草稿可能阻断整个备份恢复

**依据**　data/repo/LintiRepository.kt 的 deleteQuestions（约 567 行）、buildBackupPayload（1819）、restoreBackupPayloadInTransaction（约 2296、2470）、交卷事务（1597）。data/db/ExamDraftCodec.kt 的 encodeInitial 保存完整题面。删除题目不级联删除对应快照，恢复却要求每题还在原库，随后又对所有 ID 调用 getValue。只删除第一处 require 仍会失败。代码路径明确，待端到端复现。

**先写失败测试**　创建 A、B 两个库，在 A 建含 Q1、Q2 的可续考草稿。Q1 配图并打乱选项，已答、标记且收藏。分别删除 Q1、将其移入 B、清空 A 但保留 A 库。通过真实 ZIP 导出，恢复到有哨兵数据的另一个测试库。记录哪一步失败，核对失败后原库未改变。增加普通无缺题对照。

**建议实现**

1. 抽取导出与恢复共用的只读校验逻辑。先检查草稿的 bankId 指向有效题库、草稿版本和分块完整、题数与实际题块数一致、题序合法、每道快照题 bankId 等于草稿 bankId、题号 ID 正且不重复。先检查分块数量再按元数据分配列表。答案键、已提交、标记、收藏都必须是快照题 ID 的子集。
2. 将“快照中的题”与“当前库可更新的题”分开。缺失或已移库题保留历史内容和原始 ID，绝不重新建题、覆盖现题或误挂到另一题。当前恢复保留显式主键时，优先原样写入已校验的草稿和分块。若必须重映射，生成完整、无冲突的快照 ID 映射并同步转换所有进度集合。对历史 ID 被重新分配的情况验证身份，不能仅凭同号写学习记录。
3. 核对 Android 和 LAN 续考、交卷、原卷回看均按快照判分。保留交卷事务现有的题库归属过滤，缺失题计入卷面成绩，但不写错题、闪卡、练习历史。验证原卷图片在清理后仍存在。
4. 导出先完成一致性校验和临时归档，再复制到目标 URI。写入失败不能显示成功。恢复先校验后替换，禁止自动丢弃全部草稿来绕过错误。

**验收**　上述三个变体都能恢复、续考、交卷和回看；题序、选项映射、草稿 revision、原答案、题图均保留。伪造跨库快照、重复 ID、孤立答案、缺块均应拒绝，原库和原图片不变。

### 02 高优先级 · AI 出题草稿的内部 JSON 缺少校验

**依据**　data/backup/BackupCodec.kt 的 aiQuestionDraftFromJson 只校验外部类型。data/aigeneration/AiQuestionDraft.kt 的 decode 直接构造 JSONObject。AiQuestionRepository.observe 批量 map，ui/screens/AiQuestionScreen.kt 约 186 行直接收集。确定存在解码异常路径，尚无真机崩溃记录。

**先写失败测试**　从合法 v17 备份生成变体，只替换一条 AI 出题草稿的 payload 为单个左花括号，另测非对象、problemsJson 非数组及非字符串元素。另在测试库直接放两条正常、一条损坏草稿，打开对应题库的 AI 出题页。

**建议实现**

- 恢复预检复用 AiDraftCodec 的字段语义，严格验证内部 JSON 外形及问题列表。允许“能解码但题干待补、选项待修正”的可编辑草稿。保留现有 BackupCodecTest 的旧字段兼容用例。不要把未通过入库业务校验等同于存档损坏。
- 默认整包拒绝结构损坏的备份，说明类别、记录编号和原数据未变化。不要打印原文、密钥或模型响应。导出发现本地坏草稿时保留原记录，提供明确修复指引，不可悄悄省略。
- 已安装用户的坏记录逐条隔离。向 UI 提供正常条目和异常条目 ID。损坏项不可批准入库，其他项仍可操作。审查同组编辑、删除、批量批准中再次解码兄弟记录的路径。异常组应原子失败且不影响其他组。删除异常记录需用户明确操作。
- 只捕获预期的 JSON、格式和数据库异常。Flow 单条异常不能结束整个订阅。数据库级错误提供重试入口，取消继续抛出。

**验收**　恢复失败时原数据字节/行数核对通过。已损坏库能打开、正常草稿可编辑，修复异常行后列表自动更新。测一次旋转及切换题库。

### 08 已用 SQLite 复现 · 历史待校对任务没有草稿

**依据**　data/db/Migrations.kt 的 MIGRATION_13_14 仅建表。data/db/Daos.kt 的 observePendingReviews 只按 REVIEW 过滤。ui/ImportOcrCoordinator.kt 的 openImportJobForReview 缺草稿时返回 false。已有 ImportReviewDraftPersistenceTest 在升级后手工插入了草稿才能验证级联关系。

**复现**　沿用上述测试的 v13 fixture，插入 1 条 REVIEW 记录，升级到 v18，保持草稿表为空。审计时内存 SQLite 实测待校对数 1、草稿数 0、外键错误 0。还需用 Room 和 UI 验证。

**建议实现**　可继续列表用 EXISTS 关联 import_review_drafts.job_id 与 import_jobs.id，保留原排序。历史列表保留不可恢复的任务，显示“旧任务缺少校对内容，请重新导入”，禁用继续按钮。缺行与内容损坏分开处理。核对首页横幅、题库页、最近记录、旧备份恢复。不要伪造题目或删除历史任务。

**验收**　v13 升级、现有 v18、旧备份还原三种入口行为一致。存在有效草稿时可继续，无草稿时不计入待办。插入、删除草稿行能触发 Room Flow 更新，不依赖重启。

### 03 高优先级并发风险 · 过期引用集合误删新图片

**依据**　LintiRepository.cleanImages（866）退出数据库事务后才 synchronized(store) 删除。installStagedImages（1981）在恢复事务中安装图片。data/images/QuestionImageStore.kt 的 QuestionImageCleaner 直接删除未命中文件。尚未证明用户设备已丢图。

**失败用例**　用 CompletableDeferred 或测试钩子暂停清理，位置在引用读取完毕、删除之前。先放一张旧图确保清理不会提前返回。让恢复或分享包导入尝试安装并提交一张新图，再继续清理。旧实现应能暴露引用存在但文件缺失。修复后允许任务串行，测试不能要求被互斥阻塞的任务先完成。禁用依赖 sleep 的竞态测试。

**建议实现**

1. 按图片目录共用协调器，列出所有写入、临时 retain/release、恢复、分享导入、清理、导出读图路径。选择统一锁顺序，例如外层协程 Mutex → Room 事务 → 短时文件锁。禁止拿着 synchronized 锁挂起，禁止持有事务反向等待外层锁。
2. 清理从读取引用到删除期间，与会发布新引用的文件操作互斥。普通导入已通过 retain 保护时，核对保留期覆盖事务提交。恢复与分享导入从最终复核、安装到提交或回滚都受保护。提交后的清理移出非重入锁，防止自身死锁。若采用代次校验，检查代次和执行删除也必须原子化。
3. 不依赖“删除前再查一次”单独消除竞态。导出所需图片在快照与复制之间也要保护。引用解码失败中止删除并告警，检查 ImportReviewCodec.extractImageFileNames 对缺 drafts、非法文件名、缺字段的宽松分支，区分合法旧格式与损坏。
4. 安装中断、取消、磁盘写满时回滚，校验旧图哈希、临时保留计数和事务结果。提交成功后不要因界面取消再回滚已提交图片。

**验收**　并发恢复、分享导入、正常新增题图、同哈希复用、取消、解码失败全部覆盖。提交后所有有效引用均可打开，孤儿图后续可清理。用合法 64 位小写哈希文件名及真实图片字节。

### C1 独立调查 · AI 出题页面偶发跨线程异常

先运行 ui/screens/HomeAiQuestionIntegrationTest.kt 的 failureLeavesNoBankAndInFlightGenerationSurvivesExit，再运行整个类及完整 Debug 套件。记录首次异常的完整 cause、线程、首个业务栈帧、Android SDK、运行顺序及后续 Espresso 超时。重点核查退出后异步结果回调、Compose 状态更新、测试的 Looper 推进和资源关闭顺序。用事件屏障替代时间猜测。若只在 Robolectric 发生，单独记录测试基础设施问题。严禁靠延长等待、忽略异常、跳过测试或把所有数据库工作挪到主线程来消除失败。验收建议独立跑 20 次并配合设备退出、旋转、返回场景，报告实际运行次数。

## B 批次

### 05 多页 PDF 对照页码错误

**依据**　data/import/OpenAiCompatibleAiClient.kt 的 parsePdfWithMultimodal 约 312–325 行保留 pageNumbers 后又统一使用 firstPage。parseImageBatchesLazily 对无效页码使用批次首页。ui/ImportOcrCoordinator.kt 将页码传给 ImportReviewScreen.kt，后者以 pageNum - 1 渲染原 PDF。

**失败用例**　MockWebServer 返回分别属于上传文件第 1、2、3 页的题目。原文件仅上传零基索引 [2,6,11] 三页。当前结果全为 3，预期为 [3,7,12]。另测原 PDF 直传、混合 PDF、图片降级、缺页码、越界、同页多题及模型乱序。

**实现约定**

- 在 PDF 提示词明确 pageNumber 从上传文件第 1 页开始。子 PDF 必须依据实际生成时的有序映射转换，不能只做固定偏移。整份 PDF 使用原页码并校验真实页数。图片批次当前提示使用原始页号，按批次合法页号集合校验，避免二次转换。
- 只有确定仅一页时自动补页。多页无可信页码则不写映射，UI 提示“未定位原页”，保留查看文件能力。题目索引与 PDF 页索引分别处理。
- 校验合并文字层的索引偏移、删除草稿后的重排、持久化后重开。备份恢复本来会移除本机临时预览路径，不能把路径不存在误认为页码错误。

### 06 AI 响应含坏条目时静默漏题

**依据**　OpenAiCompatibleAiClient.kt 的 parseQuestionArrayWithPages、toDraftQuestion（约 805–915）会跳过非对象与空题干。data/import/ImportPipeline.kt 约 109 行的 failedCount 无法表达部分失败，图片导入也存在固定写 0 的路径。

**失败用例**　响应数组依次为合法题、null、缺题干对象、合法题。断言保留第 1 和第 4 项，来源页码与分组不串位，明确提示两个异常项。再测纯空数组、全部损坏、截断 JSON、非法选项和缺答案。缺答案的有效题继续进入待校对。

**建议实现**

1. 在解析边界保留批次、原数组索引、可确认的页码、成功题或失败原因。先按原索引绑定页码再过滤。避免将 JSON null 转成字符串 "null"。不保存完整响应、用户原卷或密钥到日志。
2. AiParseResult 增加有默认值的统计及问题列表，兼容已有 fake 和调用方。沿 ImportPipeline → ImportRun → ImportOcrCoordinator → ImportJob / ImportReviewSnapshot → 校对界面传递。普通文本、图片、扫描 PDF 和混合 PDF 分别验收。无法确定原始总数的截断响应只报告已恢复数及可能缺失。
3. 可精确统计时，返回对象总数等于成功数加被拒数。待校对是成功题中的子集。失败页、失败批次、失败题目分别计数。不要扭曲 recognizedCount 与实际 drafts.size 的关系，否则 BackupCodec 会拒绝备份。明确区分本地追加的图片原题和 AI 返回数量。
4. 对同批次题组共享材料缺失给出校对提示。检查 ImportPipeline 的按位置配图降级，当模型重排且题号、题干均不匹配时，不得仅凭数量相同自动绑定图片。先补失败测试再决定调整。

### 07 部分成功保留与失败页定位

**依据**　OpenAiCompatibleAiClient.kt 约 187–269、424–467 行。后续批次被判“不支持”时直接抛出，之前已累积结果无法返回。PdfPageRenderer.renderPagesToJpegBatch 约 125 行可能返回空列表或部分页，题目识别路径对空批直接 continue。原先审计提到的渲染异常常被下层转换为空列表，需要测实际返回值。

**最小可交付修复**

- 每批覆盖渲染、编码、请求、解析四个阶段，比较请求页和实际渲染页。保留已成功页并明确缺页。区分暂时失败、永久不支持、用户取消和全部失败。用结构化状态代替对中文错误文案 contains 的依赖。
- 第一批成功、第二批永久失败时停止后续请求，返回第一批和未处理页范围。临时失败遵守现有重试上限。全部失败保留首个有效错误。取消应向上传播，不能把取消展示成成功。文本提取与题目导入保持一致。
- 混合 PDF 已有文字层时同时保留已识别扫描题，避免只剩文字层。只上传选中的扫描页，不能因失败自动把完整原件改发给其他服务。
- 本批保证同一次任务内的部分成功，跨进程恢复另做。用户主动重试只处理明确失败或未提交的批次，结果按稳定来源键合并，保留手工编辑。响应丢失时标记结果未知，不能承诺第三方一定不会重复收费。

**验收矩阵**　成功→永久失败→未发送；成功→超时→成功；个别页无法渲染；整批为空；单页截断；多页截断；纯取消；混合文字层成功但扫描部分失败。逐项断言请求次数、题目顺序、来源页、警告、收费风险提示、临时文件释放。仅用本地假服务。

## C 批次

### 04 大型校对草稿单行读取和闪退风险

**依据**　data/db/ImportReviewCodec.kt 整份序列化。LintiRepository.saveImportReviewDraftLocked 写单行 payload_json，Daos.kt 的 getByJobId/getAll 整行读取。首页、题库页通过 AppViewModel.launchTask 进入 openImportJobForReview，DAO 读取异常可能直接逃逸。具体设备阈值及用户发生率未知。

**A 批次先做**　在打开任务的业务边界处理可恢复的读取和格式异常，保持旧界面状态，显示重试或重新导入指引，禁止自动删除草稿。用抛错 DAO 或测试替身验证界面不跳转且能继续使用。不要在通用 launchTask 中吞所有异常。检查删除、清理和导出是否也会触发全字段读取。

**压力复现**　合成约 128 KiB、512 KiB、1、2、4、8 MiB 的编码后草稿，含中文、emoji、长解析、共享材料与合法图片引用。分别测试写入、关闭重开、编辑保存、清理、备份、恢复、删除。至少在最低支持 API 和较新 Android 环境测试。记录实际 UTF-8 字节数、异常类型、峰值内存、首次打开耗时。Robolectric 通过不能单独证明设备安全。

**如确认需要分块，建议 v19 草案**

- 先评估保留原表及添加独立 manifest 与 chunks 子表的方案。manifest 记录 jobId、格式版本、块数、字节数、题数及校验值。chunks 以 jobId、part 为联合主键，外键级联。旧行与新格式有明确标志，不能让旧 payload 占位符被普通读路径误解为有效空草稿。
- 每块建议 128 KiB 起，按实测调整。按字节分块可用 BLOB，读取时按顺序拼接后再解码，防止切断多字节字符。在单个事务中写完块、元信息和任务计数，失败保留上一版。校验缺块、重块、越界、长度及内容一致性。
- 迁移阶段不要 SELECT * 读取旧大行。先仅取 ID 和长度，再通过 SQLite 的 substr(CAST(payload_json AS BLOB), offset, size) 分片读取，offset 从 1 开始。也可先建表再懒迁移，前提是所有读取入口都有旧格式安全分片通道。迁移失败保留可恢复原数据。
- 抽取统一的草稿读写接口。打开、保存、删除、最近任务查询、备份导出、恢复、cleanImages 均走同一格式判定。禁止用 getAll 把全部块再次堆到内存。图片引用未解析完整时停止清理。
- 按项目规定新增并注册 MIGRATION_18_19，更新打开最新库的全部迁移测试，KSP 自动导出 19.json。检查 roomSchemasTestApk 执行顺序。分块仅改变本地存储时，导出仍可保持现有逻辑快照及备份 v17。
- 回退演练用升级前备份或测试副本。禁止用旧 APK 强开新库或启用 destructive migration。若基线已升版，重新选择目标版本，不与其他分支抢占同一迁移号。

### 09 备份峰值内存与中途失败

**依据**　LintiRepository.buildBackupPayload 在事务中读取全部表，BackupCodec.encode 构造完整对象和字符串，BackupArchive.write 再转 UTF-8；恢复阶段 Staged 同时持有原始 JSON 和 payload。现有上限为 JSON 64 MiB、单图 30 MiB、总展开 256 MiB、条目 10000。上限不等于安全堆占用。

**实施顺序**

1. 采集 1 万、5 万、10 万题及接近现有限额的合成样本。记录堆上限、峰值、耗时、数据库锁持有时间和临时空间。超过格式上限的样本预期明确拒绝，不要求全部导出成功。
2. 优先减少重复驻留。核对 Staged.json 的实际调用方，移除不必要的保留。导出在流中计数，超限立刻中止。先在私有临时文件完成归档及验证，再写目标 URI。目标提供方不一定支持原子替换，明确报告复制失败并保留原备份。
3. 若仍超预算，使用流式 JSON 读写和稳定主键分页。保证各表来自同一个一致快照，分批取数不能混入并发修改。参考在短事务内生成临时数据快照，再在事务外压缩。从 ZIP 读取时允许合法的不同条目顺序，保留现有路径、数量、解压大小、图片哈希和尺寸校验。
4. 大型恢复使用隔离的临时文件或测试验证过的临时库做完整预检，正式库在最终事务内替换。不要让部分导入可见。取消、损坏、空间不足和写入拒绝时检查旧数据及图片完整性。不要用捕获 OutOfMemoryError 作为主要策略。

**验收**　新旧版本双向兼容现有协议，合法备份逐表核对内容和关联，损坏 ZIP、截断 JSON、超限、图片缺失、磁盘不足均有明确错误且不误报成功。若计划调整格式或限额，另提兼容方案。

### 10 历史答题回填的异常数据可见性

**依据**　Migrations.kt 的 MIGRATION_1_2、data/db/SessionBackfill.kt、JsonCodec.decodeAnswers 及 LintiRepository 中 version < 2 的备份分支。答案 JSON 解析失败可能返回空映射，与合法空答案无法区分。旧会话本身未必丢失，风险集中在回填记录与统计。

**失败用例**　同库放入有效会话、合法空对象、损坏 JSON、非数字题号、题目已删除、已完成考试和未完成练习。分别执行 v1 升级与 v1 备份恢复。记录哪些记录被跳过、何时重算进度，并验证同一数据不会重复补写。

**建议实现**　新增回填专用解码结果，区分正常、空、部分异常、无法解码。保留原会话，仅记录脱敏计数。有效答案按原规则回填，不为残缺答案猜测对错。题目已删和考试排除应独立统计。避免更改所有通用 JSON 读取语义。对已升级用户先只诊断，未证明幂等性前不自动改写旧统计。

## 验证与交付

以下命令从仓库根目录执行。先确认环境和已有未提交改动。项目标准入口是 Gradle Wrapper。本机若系统找不到 Java，可临时使用下方现有工具链，不要修改全局配置。

```bash
git status --short --branch
git diff --stat
for f in app/src/main/assets/web/*.js; do node --check "$f" || exit 1; done
node --test tests/web/*.test.mjs

# 本机可选的进程级环境设置
if [ -x "$PWD/.gradle/tools/jdk/Contents/Home/bin/java" ]; then
  export JAVA_HOME="$PWD/.gradle/tools/jdk/Contents/Home"
fi
if [ -d "$PWD/.gradle/tools/sdk" ]; then
  export ANDROID_HOME="$PWD/.gradle/tools/sdk"
fi
GRADLE=./gradlew
if [ -x "$PWD/.gradle/tools/gradle-8.9/bin/gradle" ]; then
  GRADLE="$PWD/.gradle/tools/gradle-8.9/bin/gradle"
fi

"$GRADLE" testDebugUnitTest --no-daemon --stacktrace \
  --tests '*BackupCodecTest' --tests '*Phase2DataIntegrityTest' \
  --tests '*ImportReviewDraftPersistenceTest' --tests '*LintiDatabaseMigrationTest' \
  --tests '*SessionBackfillTest' --tests '*OpenAiCompatibleAiClientTest' \
  --tests '*HomeAiQuestionIntegrationTest'
# 同步运行新增测试类，并在目标测试结束后再跑全量，避免并发写同一报告。
"$GRADLE" testDebugUnitTest testReleaseUnitTest lintDebug --no-daemon --stacktrace
git diff --check
git status --short
```

**迁移验证边界**　审计只用内存 SQLite 重放各版本 DDL，比较了表字段、索引及外键。17 条路径结构相符不代表 Room 身份校验、Kotlin 数据转换、真实设备大行读取已验证。必须以现有 app/src/test/ 迁移套件补齐数据用例。不要复制一套迁移测试到 androidTest。

**每批交付报告模板**

| 编号 | 复现证据与原失败断言 | 修改文件与关键决策 | 回归结果 | 剩余风险 |
|---|---|---|---|---|
| 01 等 | 标明实测或静态推断 | 写明数据兼容影响 | 命令、通过/失败/跳过数 | 包括未测设备和未覆盖故障 |

另附新增逻辑覆盖率、实际测量范围、lint 新增警告、性能前后对比和回退步骤。按项目要求验证 80% 覆盖目标，工具未配置或未达标时明确注明。任何失败均保留首次堆栈与重跑结果，不得将重跑通过直接写成根因已修。交付前列出本轮修改和上轮已有改动的边界。
