# 临题 Linti 审查问题修复记录（2026-12-18）

对应审查报告：`docs/reviews/2026-12-18-linti-code-review.md`

## 已修（17 / 20）

| 编号 | 状态 | 修复摘要 |
| --- | --- | --- |
| F-01 | 已修 | `LintiViewModel.launchTask()` 用 `viewModelScope` 启动；AI 出题、材料解析、图片 OCR、确认导入、分文件匹配等长任务不再用 `rememberCoroutineScope()`。删除 `goBack` 的 `scope.cancel()`，离页后任务继续、不丢结果。 |
| F-02 | 已修 | `XlsxWorksheetReader.columnIndex` 改 Long，超 `MAX_COLUMNS=16384` 返回 -1，`parseWorksheet` 抛「列号超出范围」；不再用超大 `0..maxColumn` 建稠密 List。 |
| F-03 | 已修 | `buildOcrImportState` 在走 AI 且 `joined.length > MAX_INPUT_CHARS` 时补与 `ImportPipeline` 相同的 warning。 |
| F-04 | 已修 | `ZipSupport.readEntries` 对 selector 未命中的非目录条目也 `drainLimited(MAX_ENTRY_BYTES)` 并计入 `total`；条目数超 `maxEntries` 改抛错。 |
| F-05 | 已修 | `BackupPayload` 增加 `examDrafts` / `examDraftChunks`，`BackupCodec.CURRENT_VERSION` 13→14，编解码+恢复校验/回填（含 questionId 映射）；`exportBackupJson` 导出；`backupImageReferences` 纳入 draft 图片。 |
| F-06 | 已修 | 恢复 `QuizExamCoordinator._eliminatedOptions: StateFlow` 与 `toggleEliminated`：startQuiz 清空、selectAnswer 清选项、retry 清题、clearIfBank 清空；`LintiViewModel` 暴露 `eliminatedOptions`/`toggleEliminated`；`QuizScreen` 改收集 VM 状态，并恢复判断题的 `eliminated/canEliminate/onToggleEliminate`。 |
| F-07 | 已修 | `MaterialQuestionState` 挂到 `LintiViewModel.materialQuestionState`（不再 `remember`），删除 dispose 时 `clearMaterialFile()`。 |
| F-08 | 已修 | `OpenAiQuestionClient.generate(counts)`：`questions.length() > total` 直接 `IllegalArgumentException`（→ RESPONSE），结果数严格 `== total`；`AiQuestionRepository` mixed 分支校验 `mixedFields.size == total`。 |
| F-09 | 已修 | `MaterialChunks.plan`：chunks 多于总题数时倍增 `maxChars` 重切并循环至 `chunks.size <= total`，全部材料都进 batch。 |
| F-10 | 已修 | `ImageOcrBitmaps.applyExifTransform` 的 TRANSPOSE/TRANSVERSE 改为 `setRotate(±90f)` 再 `postScale(-1f,1f)`，与 `QuestionImageStore` 一致。 |
| F-11 | 已修 | `XmlSupport.parse` 增加 `ACCESS_EXTERNAL_DTD/SCHEMA` 属性（字符串名）与空 `EntityResolver`（另 `isExpandEntityReferences=false` 原有）。 |
| F-12 | 已修 | `XlsxWorksheetReader.parseWorksheet` 当 `rowNodes.length > 5000` 抛「超过 5000 行上限」错误，不再静默截断。 |
| F-13 | 已修 | `TextDecoder.decode` 先识别 UTF-16 LE/BE BOM 并返回对应 `charsetName`；不再落 GB18030 乱码。 |
| F-14 | 已修 | 新增 `TextDecoder.readBytesLimited`（30MB 上限）；TXT/CSV/答案文件三处 `readBytes()` 改走有界读。 |
| F-16 | 已修 | `BackupCodec` 两个 portable 拷贝同时 `originalPreviewPaths = emptyList()`；不再把原设备绝对路径写进备份。 |
| F-17 | 已修 | `QuestionAttemptDao.updateBank` / `WrongItemDao.updateBank` 新增；`saveQuestion` 跨库移动同事务更新 flashcard、wrong_items、question_attempts 的 `bank_id`。 |
| F-19 | 已修 | 新增 `Response.readBodyTextBounded(8MB)` 并替换 6 处 `body?.string()`；`OpenAiCompatibleAiClient.defaultHttpClient()` 补 `callTimeout(120s)`。 |

## 未改（3 项，均为 P2 加固项）

- F-15：EncryptedSharedPreferences 初始化失败仍回退明文（需要产品/兼容性取舍：改 fail-closed 可能让部分设备无法启动 App，不建议本轮静默改）。
- F-18：更新 APK 仍只校同源 SHA-256，未做本地签名证书校验（需要补 BuildConfig 证书指纹与发布环境配合）。
- F-20：CI Actions 未 pin commit SHA、Gradle wrapper 未加 distributionSha256Sum（发布基础设施改动，单独提 PR 更合适）。

## 验证

- `./gradlew testDebugUnitTest --no-daemon --no-build-cache` → BUILD SUCCESSFUL（1m49s），101 suites / 582 tests / 0 failures / 0 errors / 0 skipped（新增 7 个回归测试）
- 新增回归测试：XLSX 列号越界、UTF-16 BOM + readBytesLimited、ZipSupport 未命中条目限流、exam draft 备份往返、MaterialChunks 合并、AI 多返回数量拒绝；外加 Home AI 集成测试按 viewModelScope 语义更新（离页后任务存活）
- `lintDebug assembleDebug assembleDebugAndroidTest --no-daemon --no-build-cache` → BUILD SUCCESSFUL（3m13s），lint 0 errors / 30 warnings，debug APK 与 androidTest APK 均编译成功
