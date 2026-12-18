# 临题 Linti 项目代码审查报告

- 审查日期：2026-12-18
- 审查基线：`main` @ `54bb109`（tag `v1.0.0`），工作区仅有一个未跟踪的 `linti-icon-concept-v1.png`
- 审查范围：`app/src/main/java` 158 个 Kotlin 文件（约 4.06 万行）、`app/src/test` 103 个测试文件，以及构建 / CI / 发布配置
- 复审方式：静态通读 + 对比 `c24ae77..HEAD`（v0.9.0 → v1.0.0）+ 本地复跑

## 验证情况

| 项目 | 结果 |
| --- | --- |
| `./gradlew testDebugUnitTest --no-daemon --no-build-cache --rerun-tasks` | BUILD SUCCESSFUL（3m53s），101 个测试套件 / 575 个测试，0 failures / 0 errors / 0 skipped |
| `./gradlew lintDebug --no-daemon --no-build-cache` | BUILD SUCCESSFUL（3m13s），0 errors，30 warnings（多数是 GradleDependency；另有 2 个 ModifierParameter、2 个 InputStream 未关闭告警等） |
| 真机 / 模拟器测试 | 未执行：`adb devices` 无设备 |

## 总体评价

项目的分层清楚：`MainActivity → LintiRoot → LintiViewModel` 门面下按业务拆了 `ImportOcrCoordinator` / `QuizExamCoordinator` / `UpdateCoordinator` / `AiFollowUpCoordinator`，状态集中在 `UiStates.kt`；Room 处于 v14，13 段迁移齐全并注册，`LintiDatabaseMigrationTest` 覆盖迁移链；备份和分享包对 zip 条目有路径/大小校验，导入事务、评分事务和备份回滚写得较严谨。

本次审查未发现「阻断发布级（P0）」的问题。但发现 **5 个 P1**（其中最明确的一条是直接违反 `AGENTS.md` 第 3 条的长耗时任务调度）和一组 P2，建议修完 P1 再进入下一版本。下面每条均给出当前 HEAD 的 file:line 和代码依据。

---

## 一、P1（建议下一版本前处理）

### F-01　AI 出题 / 材料解析 / 图片 OCR 仍用 Composable 的 `rememberCoroutineScope()` 启动，离页即被取消

- 位置：`app/src/main/java/com/xjb/linti/ui/screens/AiQuestionScreen.kt:175, 185, 291-315`；`app/src/main/java/com/xjb/linti/ui/screens/MaterialQuestionScreen.kt:103-107, 113-133, 177-181`；`app/src/main/java/com/xjb/linti/ui/screens/ImageOcrScreen.kt:116, 162, 169, 179`；`app/src/main/java/com/xjb/linti/ui/screens/ImportReviewScreen.kt:117, 640`；`app/src/main/java/com/xjb/linti/ui/screens/SplitImportScreen.kt:55, 124`；`app/src/main/java/com/xjb/linti/ui/screens/HomeScreen.kt:152, 216`；`app/src/main/java/com/xjb/linti/ui/screens/BankScreens.kt:129, 177`
- 依据：`AiQuestionScreen.kt:175` 取 `val scope = rememberCoroutineScope()`，:291 的 `scope.launch { repository.generate(...) }` 把 10–30 秒的 AI 网络请求绑在 composition 的 scope 上；`MaterialQuestionScreen.kt:103` 的 `viewModel.readMaterial(uri)`（大文件解析）、:113 的批量 `onGenerateBatch`（AI 出题）、:177 的 `viewModel.recognizeMaterialPdf()`（OCR 上传）也用同一个 scope；`AiQuestionScreen.kt:185` 的 `goBack` 末尾还会 `scope.cancel()`。
- 影响：`rememberCoroutineScope` 的生命周期只跟当前 composition 走。用户点「前往设置」(`LintiRoot.kt:367,371` 的 `navController.navigate(Routes.SettingsAi)`)、返回、转屏重建都会直接取消进行中的请求：草稿丢失、可能已计费仍被取消。**这正是 `AGENTS.md:17` 明令「长耗时后台任务…必须在 viewModelScope 中启动，严禁使用 Composable 内的 rememberCoroutineScope()」的情形。** `AiQuestionScreen` 界面上还写「约需 10–30 秒，请勿关闭页面」。
- 建议：把生成 / 材料解析 / OCR 任务移到 `viewModelScope`（新建协程协调器 + UiState 里的 loading/错误状态），Composable 只发事件、收集状态。全仓 `rememberCoroutineScope` 的其它长任务调用点（本段已列）要一起清。

### F-02　XLSX 的列引用没有上限，一个 `r` 属性即可把导入撑爆内存

- 位置：`app/src/main/java/com/xjb/linti/data/import/XlsxWorksheetReader.kt:149-164`（`columnIndex`），使用点 `:115-129`
- 依据：`columnIndex` 对单元格 `r` 的字母逐字符 `result = result * 26 + ...`，无 Excel 16384 列上限也无溢出判断；`:129` 随即 `rows += (0..maxColumn).map { values[it].orEmpty() }` 建稠密行。`r="ZZZZZZ1"` 算得 321,272,405，相当于尝试分配 3.2 亿个 String 引用（约 2.5 GB）。小而合法的 xlsx（一个 `<c r="ZZZZZZ1">`）即可触发 `OutOfMemoryError`。
- 影响：恶意 / 畸形 xlsx 使导入直接 OOM、进程被杀，外层 `runCatching` 也来不及防。
- 建议：`columnIndex` 用 Long 并检出 `> 16383`（XFD）即报解析错误 / 忽略该 cell；不要把不存在的列摊平成 List，按实际列建稀疏行并限制 cells 数。加一条 `ZZZZZZ1` 的回归测试。

### F-03　OCR 文字走 AI 整理时，超过 120,000 字的部分被 `text.take()` 静默截断

- 位置：`app/src/main/java/com/xjb/linti/ui/ImportOcrCoordinator.kt:1977, 2000` → `app/src/main/java/com/xjb/linti/data/import/OpenAiCompatibleAiClient.kt:82`（`MAX_INPUT_CHARS` 见 `:377`）
- 依据：`buildOcrImportState` 先 `val joined = pageTexts.joinToString("\n")`（:1977 无长度判断）再 `aiClient.parseQuestionsDetailed(joined, ...)`（:2000）；`parseQuestionsDetailed` 第一行 `val bounded = text.take(MAX_INPUT_CHARS)`（:82），`MAX_INPUT_CHARS = 120_000`，后才分块。对照普通文档路径 `ImportPipeline.kt:127-128` 专门加了「超出部分未送入识别」的 warning；OCR 路径的 `aiResult.warnings` 没有这一条。
- 影响：最多 1000 页的 OCR 很容易超过 12 万字，只有前 12 万字被送 AI，后半页的题静默消失，界面仍显示成功。
- 建议：先把 `joined` 按 `MAX_INPUT_CHARS` 真正分批（不要先 take 再 split），或至少复用 `ImportPipeline` 同款 warning；加「>120000 字且尾部有题」的测试。

### F-04　ZipSupport 只对 selector 命中的条目限流量，未命中条目 `closeEntry()` 仍会完整解压 → zip bomb 绕过 30/80 MB 上限

- 位置：`app/src/main/java/com/xjb/linti/data/import/ZipSupport.kt:20-32`（关键 `:23-31`）
- 依据：只有 `if (!entry.isDirectory && selector(entry.name))` 里的 `readLimited(zip, MAX_ENTRY_BYTES)` 才计 `total`（:24-28）；其他条目直接 `zip.closeEntry()`（:31）。`java.util.zip.ZipInputStream.closeEntry()` 会 read 完当前 entry 的 deflate 流，不经 `readLimited`、不计 `total`，也没有任何字节上限。只要在 docx/xlsx 里塞一个不匹配 selector（如 `junk/x`）的巨型压缩 entry 就能绕过 80MB。另 `:22` 的 `if (++count > maxEntries) break` 是静默截断不报错。
- 影响：几十 KB 的压缩文档可让导入长时间占满 CPU；超上限的文件还在无声地只读了一部分。
- 建议：给 `ZipInputStream` 包一层对所有读取计数的 InputStream / 对每个 entry 都限流并丢弃；超上限抛错；`maxEntries` 超限要报错。

### F-05　全量备份不含 `exam_drafts`，但恢复时无条件清空 → 进行中的模考进度必丢

- 位置：`app/src/main/java/com/xjb/linti/data/backup/BackupCodec.kt:26-47`（`BackupPayload` 无 `ExamDraftEntity` / `ExamDraftChunkEntity` 字段），`app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt:1087-1115`（`exportBackupJson` 没有导出 exam draft），`:1427`（恢复 `examDraftDao.deleteAll()`）及 `:1467-1527`（无任何 exam draft 回填）
- 依据：`BackupPayload` 的 20 个字段没有 exam draft 的容身处，`exportBackupJson` 自然导不出；`restoreBackupJsonInternal` 的删除阶段 `examDraftDao.deleteAll()` 会级联删掉 `exam_draft_chunks`，之后从不写回。`exportBackup → restoreBackup` 往返一次，进行中的模考（整卷快照、作答、倒计时起点）必丢；只要恢复任意备份，设备上现有 exam draft 也会被清。若加入备份，还要把 `ExamDraftCodec.decode(...).questions` 的 images 补进 `backupImageReferences`。
- 影响：用户「导出备份→恢复」后未交卷模考凭空消失，属于备份恢复的不完整与数据丢失。
- 建议：把 `examDrafts` / `examDraftChunks` 纳入 `BackupPayload`、`BackupCodec` 编解码和恢复回填（并纳入图片引用集），加 round-trip 单测；若不打算支持，至少恢复前明确提示会清空。

---

## 二、P2（下一迭代 / 加固）

### F-06　选项排除状态从 ViewModel 退化成 `remember`：转屏 / 编辑题目返回即清空，判断题的排除入口也被删掉

- `app/src/main/java/com/xjb/linti/ui/screens/QuizScreens.kt:183`：`var eliminatedByQuestion by remember(quiz.sessionToken) { mutableStateOf(...) }`（非 `rememberSaveable`，不在 ViewModel）。
- 同文件 `:965-980`：判断题两个 `QuizChoiceRow` 固定 `eliminated = false` / `canEliminate = false` / `onToggleEliminate = null`。
- 对比 `c24ae77`：旧版 `QuizExamCoordinator` 有 `_eliminatedOptions: MutableStateFlow<Map<Long, Set<String>>>`（toggle/clear），判断题也有 `eliminated = "true" in eliminatedKeys` / `onToggleEliminate = { onToggleEliminate("true") }`。6f06e90 删掉后成了纯本地 `remember`：点「更多设置→编辑题目」(`LintiRoot.kt:482-484` 的 `navigate(questionEdit)`) 或转屏时 QuizScreen 离开 composition，返回后全部清空；判断题更彻底无排除入口。是新引入的 UX 回归。

### F-07　「从材料出题」的整段输入存在普通 `remember` 对象里，去设置 / 转屏就全没了

- `app/src/main/java/com/xjb/linti/ui/screens/AiQuestionScreen.kt:176` `val materialState = remember { MaterialQuestionState() }`；`:184` `DisposableEffect(Unit) { onDispose { viewModel.clearMaterialFile() } }`；`MaterialQuestionScreen.kt:56-69` 的 material/counts/fileName/batches 都是类内 `mutableStateOf`。
- 同屏的 topic/counts 都用 `rememberSaveable`，唯独材料状态没保存；未配置 Key 时 :308-309 调 `onSettings` → `LintiRoot.kt:367,371` 直接 `navController.navigate(Routes.SettingsAi)`，composition 销毁 → 材料文字、文件名、分批全丢，`clearMaterialFile()` 还删掉已选 PDF 的临时文件。

### F-08　AI 多题型出题的返回数量没有硬校验：多返回的题仍会全部进入草稿

- `app/src/main/java/com/xjb/linti/data/aigeneration/AiQuestionClient.kt:159` 只判断 `questions.length() == 0`，`:163-184` 把 `questions.length()` 的每一题都 `result +=`；超额 / 错题型只把 `generationProblem` 写「题型或数量不符合要求」而不是拒绝。
- `app/src/main/java/com/xjb/linti/data/aigeneration/AiQuestionRepository.kt:54-56` 混合分支只判 `mixedFields.isEmpty()`，从未比较 `size == total` / 逐题型数量。对照单题型旧路 `:51` 有 `singleFields.size != onlyCount` 硬校验。模型对 counts 总计 2 返回 30 条时 30 条全被 `saveDrafts` 入库。
- 建议：在 mixed 分支 `if (result.size != total) throw RESPONSE` 并逐题型核数；别把超额题当草稿。

### F-09　`MaterialChunks.plan` 在 chunk 数 > 总题数时静默丢掉尾部材料

- `app/src/main/java/com/xjb/linti/data/aigeneration/MaterialChunks.kt:35-47`：`slot = (offset + index) % chunks.size` 只给 `allocations[slot]` 计数，`:45-47` 的 `mapIndexedNotNull { allocations[index].takeIf { it.isNotEmpty() } }` 把从未分配的 chunk 直接丢弃。
- 例：30000 字 → `split` 10 chunks、counts 合计 5（默认「单选 5」）→ 仅前 5 块被发出，第 6-10 块完全没送 AI、无 warning。建议 chunks.size > total 时合并 chunk 或告警。

### F-10　`ImageOcrBitmaps.applyExifTransform` 的 TRANSPOSE / TRANSVERSE 变换顺序写反

- `app/src/main/java/com/xjb/linti/data/ocr/ImageOcrBitmaps.kt:150-158`：TRANSPOSE 是 `postScale(-1f,1f)` 再 `postRotate(90f)`，TRANSVERSE 是 `postScale(-1f,1f)` 再 `postRotate(-90f)`。
- 同项目 `QuestionImageStore.kt:70-72` 的正确写法是先 `setRotate(90f)` 再 `postScale(-1f,1f)`（-90 同理）。`Matrix.post*` 的合成顺序下前者会把 5/7 两种镜像方向对调，`decodeExifCorrectedPreview` 与 `prepareUploadCopy` 都调用它 → 预览和上传 OCR 都错。加四角坐标准单测覆盖 5/7。

### F-11　XmlSupport 的 XXE 防护 `setFeature` 全部包在 `runCatching` 里，失败静默继续

- `app/src/main/java/com/xjb/linti/data/import/XmlSupport.kt:13-23`：三个 `factory.setFeature(...)` 全被 `runCatching { ... }` 吞掉并忽略；也没有 `setEntityResolver` / `ACCESS_EXTERNAL_DTD`。
- Android 的 `DocumentBuilderFactory` 实现不一定支持 Xerces 的 `disallow-doctype-decl`，`setFeature` 抛异常后照样 `builder.parse(...)` 解析用户提供的 DOCX/XLSX XML。应在设置失败时 fail-closed，或 `setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")` + 空 EntityResolver。

### F-12　XLSX 只读前 5000 行，超过部分完全无提示

- `app/src/main/java/com/xjb/linti/data/import/XlsxWorksheetReader.kt:109`：`for (rowIndex in 0 until minOf(rowNodes.length, 5000))`，无 error/warning，上层不检查。>5000 行的表格后半全丢仍显示成功。改为 error 或明确 warning。

### F-13　TextDecoder 不识别 UTF-16 BOM，UTF-16 文本按 GB18030 解成乱码

- `app/src/main/java/com/xjb/linti/data/import/TextDecoder.kt:20-39`：只剥 UTF-8 BOM（EF BB BF），没有 UTF-16 LE `FF FE` / BE `FE FF` 分支；UTF-16 不合法 UTF-8 → 走 gb18030 → U+FFFD 乱码且 `charsetName` 报 GB18030。Windows 记事本「Unicode」TXT 即中；TXT/CSV/答案文件共用。按 BOM 解 UTF-16LE/BE（也可考虑 UTF-32）。

### F-14　TXT / CSV / 答案文件 `input.readBytes()` 无大小上限

- `TxtDocumentExtractor.kt:7`、`CsvDocumentExtractor.kt:7`、`AnswerFileReader.kt:35,52`：`input.readBytes()` / `TextDecoder.decode(input.readBytes())`。content URI 没有长度检查（OCR/PDF 有 `OcrLimits.MAX_FILE_BYTES`），几十 MB 的 TXT/CSV 会把内存放大数倍 OOM；建议计数流封顶（20–50MB）并返回警告。

### F-15　EncryptedSharedPreferences 初始化失败时静默回退到明文 SharedPreferences

- `app/src/main/java/com/xjb/linti/data/prefs/SettingsStore.kt:122-137`（`runCatching { MasterKey.Builder... EncryptedSharedPreferences.create(...) }.getOrElse { appContext.getSharedPreferences(FALLBACK_FILE_NAME, MODE_PRIVATE) }`），写入点 :90-92 / :111-113，界面 `AiServiceSettingsScreen.kt:176,190` 及 README.md:137 仍写「API Key 仅在本机加密保存」。
- Keystore 损坏设备上 AI Key / OCR Key 以明文 XML 落盘，用户无感。建议失败时拒绝保存或显式警告并清理明文。

### F-16　ImportReview 备份只清 `originalPreviewPath` / `pdfPreviewPath`，漏了 `originalPreviewPaths`

- `app/src/main/java/com/xjb/linti/data/backup/BackupCodec.kt:72` 的 `portable = review.snapshot.copy(originalPreviewPath = null, pdfPreviewPath = null)` 没清 `originalPreviewPaths`（定义 `ImportReviewCodec.kt:28`，:47 原样写入 JSON）；多页 OCR 的原设备绝对路径会写进备份（隐私）并在恢复后悬空。应同时 `originalPreviewPaths = emptyList()`。

### F-17　`saveQuestion` 跨题库移动只更新 flashcard 的 bank_id，`wrong_items` / `question_attempts` 的 bank_id 仍是旧库

- `app/src/main/java/com/xjb/linti/data/repo/LintiRepository.kt:525-536`：仅 :535 调 `flashcardDao.updateBank(...)`；全库没有对 `wrong_items.bank_id` / `question_attempts.bank_id` 的 UPDATE。`Entities.kt` 两表 bank_id 外键均为 `ON DELETE CASCADE`。
- 结果：移库后新库统计看不到历史、旧库多计；删除旧库时 CASCADE 会把新库里的题目的错题记录与作答记录一起删掉。当前 UI 未暴露跨库移动（仅测试可直接调 `saveQuestion(...copy(bankId=...)`），但仍应改同事务 UPDATE 或移除该能力。

### F-18　更新 APK 只校验同源 SHA-256，未在本地校验签名证书

- `app/src/main/java/com/xjb/linti/data/update/UpdateClient.kt:57-58, 128-131`（`expected = parseChecksum(readText(release.checksumUrl))` → `checksumMatches(expected, actual)` → rename）与 `UpdateInstaller.kt:26-44`（直接交给系统安装器）。
- 校验文件与 APK 同来自 GitHub release（同源），只证完整性不证来源；`EXPECTED_CERT_SHA256` 只在 workflow 用于校验产物，App 侧没有用。建议下载后 `PackageManager.getPackageArchiveInfo(...).signingInfo` 的证书 SHA-256 与内置值比对（并限 host）。

### F-19　多个 AI 客户端的 `response.body?.string()` 无大小上限；`OpenAiCompatibleAiClient.defaultHttpClient()` 没有 callTimeout

- `AiExplanationClient.kt:196`、`AiQuestionClient.kt:82,149,228`、`OpenAiCompatibleAiClient.kt:217`、`AiConnectionTester.kt:69` 全部整包读 `response.body?.string().orEmpty()`，不查 `contentLength`、不设上限；`OpenAiCompatibleAiClient.kt:468-472` 只设 connect/read/write timeout，`callTimeout` 缺省 0（不限）。对照 `UpdateClient.readText` 有 `maxBytes` 循环、`DeepSeekOcrClient` 有 `MAX_RESPONSE_BYTES`。用户自配端点／中间人即可 OOM。统一 bounded read + callTimeout。

### F-20　CI/发布流水线未 pin 第三方 Action 与 Gradle 分发哈希

- `.github/workflows/release.yml`（`:35,67,104,125,131,167`）、`android.yml`（`:23,26,32,44,47,53`）全部 `actions/...@v4` 一类 tag，未 pin 40 位 commit SHA；`gradle/wrapper/gradle-wrapper.properties:3` 无 `distributionSha256Sum`。release job 有 `contents: write` 且能读签名 secret。pin 到完整 SHA 并加 wrapper 校验（可配 dependabot 更新）。

---

## 三、已核对、未发现问题的部分

- `LintiDatabase` v14 的 13 段迁移与 `app/schemas/.../14.json` 逐列/索引/外键一致（对照 `Migrations.kt`、`LintiDatabase.create()` 全部注册）；`LintiDatabaseMigrationTest` 覆盖 1→2 … 12→13，13→14 由 `ImportReviewDraftPersistenceTest` 覆盖。
- `LintiRepository.cleanImages()` 已覆盖 `question_images`、exam paper 快照、exam draft 快照、import review 草稿和 `store.retainedNames()` 的引用集。
- `commitPracticeAnswer`（`insertIfNew` 幂等 + 事务）、`submitExamSession`（草稿删除/成绩/原卷同事务）、备份恢复的 DB 事务 + 图片文件回滚、分享包导入回滚，逻辑正确。
- `AndroidManifest.xml:18` `usesCleartextTraffic="false"`、`allowBackup="false"` + dataExtractionRules 全 exclude；无自建 TrustManager；SQL 全部参数绑定（`execSQL` 仅 Migration 常量）；备份 zip 路径穿越检查完整。
- AGENTS.md §4 发版规范核对通过：`appVersionName = "1.0.0"` 与 tag 一致，`appVersionCode` 17 → 18（正整数）；release.yml 的 tag 校验/参数注入/aapt 校验/校验和步骤齐全。
- `c24ae77..HEAD` 多数是等价清理（删死代码、合并迁移测试、`executeCancellable` 简化等）；`sharedHttp`、`UpdateClient`、`UpdateProtocol` 无行为回归。注意测试数量从 616 个 `@Test` 降到 574（测试文件 120 → 103，少 17 个），主要来自迁移测试合并与旧 UI 测试删除，建议抽查是否仍有覆盖缺口。

## 四、建议的修复顺序

1. F-01（`rememberCoroutineScope` → `viewModelScope`，改一处就要全仓扫同型调用）
2. F-02、F-03、F-04（导入边界 / 资源上限）
3. F-05（备份丢失 exam draft）
4. F-06、F-07（本次重构新引入的状态丢失回归）
5. 其余 P2 按迭代排期
