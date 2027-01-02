# Linti 项目开发约束

## 0. 最小改动与克制原则
- 每次只做解决当前问题所需的最小改动，不顺手重构无关代码或新增多余抽象。
- 不增加不必要的 CI 门禁、重复校验脚本、静态扫源码元测试或纯常量/字面量断言测试；测试仅覆盖真实行为与关键回归。
- 不添加无依据的防御性代码（如空 `catch`、用 `runCatching` 吞 `CancellationException`/`Error`、对已知非空或静态导入内部符号的重复判空/`typeof` 守卫）；仅在外部边界、安全鉴权、数据库迁移、图片清理等必要处保留防护。

## 1. Room 数据库与迁移（当前 schema `v19`）
- 每次修改 `LintiDatabase` 表结构、索引或递增 `version` 时，必须：
  1. 在 `Migrations.kt` 新增对应 `MIGRATION_X_Y` 并在 `LintiDatabase.create()` 中注册；创建索引时必须与 Room `@Entity(indices = [...])` 默认命名（`index_<table>_<col1>_<col2>...`）一字不差。
  2. 同步更新所有直接打开最新版本号 `LintiDatabase` 的迁移测试（如 `app/src/test/java/com/xjb/linti/data/db/LintiDatabaseMigrationTest.kt` 中的 `.addMigrations(...)`），并补齐对应版本的迁移回归测试。
  3. 提交由 KSP 自动导出的最新 `app/schemas/com.xjb.linti.data.db.LintiDatabase/<version>.json`（禁止手写）。
- 数据库迁移测试统一维护在 `app/src/test/`（CI 的 `android.yml` 运行 Web 检查与 `testDebugUnitTest lintDebug`，`release.yml` 运行 Web 检查与 `testDebugUnitTest`；涉及数据库或核心逻辑改动时仍建议在本地先运行对应 `./gradlew testDebugUnitTest`）。
- `app/build.gradle.kts` 中 `roomSchemasTestApk` 应保证在 `kspDebugKotlin` 导出最新 schema 后再打包，避免升版时首轮测试缺 schema。

## 2. 图片存储与清理（`QuestionImageStore` / `cleanImages`）
- 任何新增或扩展的实体若引用了 `QuestionImage`（如草稿、原卷快照、待校对导入任务），必须在 `LintiRepository.cleanImages()` 中纳入其 `fileName` 引用，否则暂存图片会在启动或清理时被误删。
- `cleanImages()` 遇到任一引用源解码失败时必须中止本轮清理并记录告警，禁止吞异常返回空集导致误删暂存图片。
- `QuestionImageStore.FILE_NAME` 仅接受 64 位小写十六进制哈希文件名（`[0-9a-f]{64}\.(jpg|png)`）；测试中构造 `QuestionImage` 或调用 `JsonCodec.decodeImages()` 时需使用合法格式的文件名。

## 3. UI、ViewModel 与平板自适应边界
- `LintiViewModel`（`AppViewModel.kt`）是对外门面，新业务应优先拆入独立协调器（如 `ImportOcrCoordinator`、`QuizExamCoordinator`、`LanWebCoordinator`、`AiFollowUpCoordinator`、`AiQuestionCoordinator`、`UpdateCoordinator`），并在 `UiStates.kt` 中集中定义状态类型，避免 `AppViewModel.kt` 再次膨胀。
- 重构 `LintiViewModel` 时必须保留其现有构造函数命名参数（如 `aiExplanationRepository`、`aiQuestionRepository`、`practiceSessionStore`），以免破坏测试实例化。
- 长耗时后台任务（如 AI 导题、多模态 AI 文件/图片上传、大文件解析、备份导出、数据写入）必须在 `viewModelScope` 中启动，严禁使用 Composable 内的 `rememberCoroutineScope()`（仅限纯 UI 动画如 `Animatable`）；且禁止在 `launchTask` 中捕获 Activity `Context` 调 `startActivity`。
- 大容量/高频变更状态（如手写草稿纸笔迹、长文本粘贴）禁止放入 `rememberSaveable` Activity Bundle，防止触发 `TransactionTooLargeException`。
- Compose 高频列表（异构项）应补齐稳定 `key` 与 `contentType`；滚动透明度与拖拽位移应下沉至 `graphicsLayer` / `drawWithContent`；无悬浮底栏页面禁止开启全屏嵌套 `Modifier.haze`。

## 4. 局域网 Web（`app/src/main/assets/web/`）与安全规范
- 保持零构建原生 ES Module JS/CSS；全程严禁使用 `innerHTML` / `outerHTML` / `insertAdjacentHTML` / `document.write` / `eval` / `new Function`，一律使用安全 DOM 构建与 `markdown.js` 渲染器。
- 所有业务 API 路由（除配对/登录/健康探针外）必须位于 `LanApiRouter` 的 `401` 鉴权与 `403` 同源/Host 白名单守卫之后；写接口须保留 `X-Linti-Client: 1` 头与 `baseRevision` 冲突校验。
- 被动探针与 SSE 心跳（如 `/api/auth/status`、`/api/events`）禁止刷新 `lastActivityRef`，确保手机 30 分钟空闲自动停止与双锁释放生效。
- 共享判分与纯逻辑统一收口在 `state.js` 等模块，修改 JS 后必须同步通过：
  - `for f in app/src/main/assets/web/*.js; do node --check "$f" || exit 1; done`
  - `node --test tests/web/*.test.mjs`

## 5. AI 多模态导题与密钥安全
- API Key 须校验可打印 ASCII 字符并在所有错误摘要中脱敏；`SecureSettingsStore` 回退明文时必须保持 `plaintextFallbackState` 警告提示，清除密钥时同步清理 fallback 文件（含兼容清理历史 `deepseek_ocr_api_key` / `ocr_api_key` 残留键）。
- 混合 PDF `SCANS_ONLY` 优先拆分仅含扫描页的子 PDF 上传；多页/批量多模态 AI 识别失败或单页截断时尽量保留已成功识别页。
- AI 解析/追问需注入所属题组的 `groupType` / `sharedStem` / `sharedOptions` 上下文，并兼容 SSE 流式与普通 JSON 降级响应。

## 6. 发版与 CI 门禁（`.github/workflows/{android,release}.yml`）
- `android.yml` 运行 `Web checks`（`node --check`、`node scripts/check-web-apis.mjs`、`node --test tests/web/*.test.mjs`）与 `android-checks`（`testDebugUnitTest lintDebug`）；`release.yml` 的 `verify` 运行 Web 检查，`release` 运行 `testDebugUnitTest` 后构建签名 APK；`app/build.gradle.kts` 已在 `v2.2.2` 移除 `allWarningsAsErrors = true`。
- 合并/推送前本地涉及 Web 改动时需通过 `node --check` 与 `node --test tests/web/*.test.mjs`；涉及 Android 核心/数据库逻辑改动时按需运行 `./gradlew testDebugUnitTest --no-daemon --stacktrace`（及必要时的 `testReleaseUnitTest` / `lintDebug`）。
- 推送 `vX.Y.Z` tag 触发自动发版前，必须确保 `app/build.gradle.kts` 中的 `appVersionName` 与 `X.Y.Z` 完全一致，且 `appVersionCode` 已递增为正整数，并维护对应的 `docs/releases/vX.Y.Z.md`。
- Release 构建通过 `RELEASE_CERT_SHA256`（由 `release.yml` 从 `secrets.EXPECTED_CERT_SHA256` 注入）启用 `BuildConfig.RELEASE_CERT_SHA256` 本地签名证书指纹白名单校验。
