# <img src="docs/images/linti-icon.png" alt="临题图标" width="38" align="absmiddle" /> 临题 Linti

![Version](https://img.shields.io/badge/version-v0.9.0-2563EB?style=flat-square)
![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=flat-square&logo=android&logoColor=white)
![Offline](https://img.shields.io/badge/%E7%BA%AF%E6%9C%AC%E5%9C%B0%E7%A6%BB%E7%BA%BF-%E6%97%A0%E5%B9%BF%E5%91%8A%20%C2%B7%20%E5%85%A8%E5%85%8D%E8%B4%B9-0F766E?style=flat-square)
![Stack](https://img.shields.io/badge/Kotlin-%26%20Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)

> **自用刷题 · 导入即练** —— 一款本地优先、零广告的 Android 个人题库与刷题工具，覆盖多渠道导题、AI 解析追问、沉浸刷题、模拟考试与间隔复习完整学习闭环。

<div align="center">

![临题 Linti v0.9.0 界面预览](docs/images/linti-showcase.jpg)

</div>

## 核心体验亮点

### 1. 3 Tab 学习工作台与护眼设计
- **Apple 精致工具风 + 护眼纸张模式**：温润纸感浅色、深石墨深色、多套主题配色与全局「护眼纸张模式」，支持外观页实时样题预览、答题字号调节与完整读屏无障碍语义。
- **「学习 / 题库 / 我的」3 Tab 架构**：当前学习题库持久化记忆；「学习」页聚焦当前题库工作台、每日目标进度环与续练入口，「题库」页聚合题库管理与统一导题中心。
- **多词高亮搜题**：全局搜题支持多关键词同步命中高亮，搭配搜索历史与题库维度快速筛选。

### 2. 沉浸刷题、全模式复习与 AI 多轮追问
- **高频刷题手感升级**：答题卡支持按题型分组的底部抽屉与全屏视图；刷题内支持一键快切护眼纸张模式、选项排除法、内联标签笔记抽屉、错题微动效、确定性选项乱序与可调自动跳题延迟（`0.6s / 1.2s / 2.0s`）。
- **AI 解析与多轮追问（可选）**：按题生成并缓存轻量 Markdown 解析，支持多轮追问（内置「逐项排错 / 助记口诀 / 举一反三」快捷追问，回复一键存入笔记）；默认支持 DeepSeek 官方接口，也可切换自定义 HTTPS OpenAI 兼容端点与模型。
- **全模式学习闭环**：涵盖顺序练习、专项练习、章节练习、历年真题、错题本（高频排序与移出撤销）、收藏练习、背题/默背模式、3 档间隔调度闪卡，以及可自定义题型分值与倒计时交卷的模拟考试和 14/30 天学习趋势统计。

### 3. 全渠道导题与批量管理闭环
- **全格式与粘贴导题**：支持文本粘贴直接导题（内置标准格式模板）、TXT / DOCX / XLSX / CSV / PDF 本地规则解析、试题与答案分文件导入、手动录入、图片与扫描 PDF 在线 OCR，以及 AI 按主题/材料/仿题出题。
- **智能去重与校对入库**：导题自动检测重复题并支持一键跳过；校对页可对照原图/PDF 页编辑题干、选项、答案、解析与知识点，支持多选批量处理。
- **题库详情 5 态筛选与批量整理**：题库内支持按「全部 / 未做 / 错题 / 收藏 / 待复核」5 态筛选，一键针对筛选结果开练，或进入多选模式批量移动章节与删除。

### 4. 数据安全与备份分享
- **全量 ZIP 备份与单题库分享**：支持题库、题图、作答记录、错题、收藏、笔记、闪卡与待校对草稿全量 ZIP 导出/恢复（兼容旧版 ZIP/JSON）；支持导出单题库 `.zip` 分享包（自动剥离个人学习痕迹），内置 10 道虚构临床基础示例题开箱体验。

## 核心学习闭环

```mermaid
flowchart LR
    A["多渠道导题：粘贴 / 文档 / OCR / AI 出题"] --> B["智能去重与校对：模板解析与批量整理"]
    B --> C["当前题库工作台：3 Tab 导航与 5 态筛选"]
    C --> D["沉浸刷题与模考：分组答题卡 / 排除法 / AI 追问"]
    D --> E["错题 · 闪卡 · 笔记 · 统计：间隔复习闭环"]
    E --> C
```

## 本机构建

环境要求：JDK 17、Android SDK 35、仓库内置 Gradle 8.9 Wrapper。

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon --stacktrace
```

Windows PowerShell 下可执行：

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --no-daemon --console=plain
```

- 调试 APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`
- `local.properties` 仅用于本机 SDK 路径，已被 `.gitignore` 排除。

## 数据与隐私

- **本地数据库（零迁移升级）**：题库、作答记录、错题、收藏、笔记、闪卡、待校对草稿与模考快照均保存在应用私有目录 `linti.db` 中；`v0.9.0` 保持 Room schema `v14` 零数据库结构迁移，100% 兼容旧版数据与全量 ZIP 备份（历代版本均采用非破坏性增量迁移）。
- **本地偏好与密钥安全**：`QuizPreferences` 保存在私有 SharedPreferences `linti_quiz_prefs` 中（包含刷题行为、每日目标、字号、主题外观、全局护眼纸张模式 `eye_care_paper_mode` 及当前学习题库 `active_bank_id`）；AI 与 OCR API Key 使用 `EncryptedSharedPreferences` 本机加密存储，仅支持 HTTPS Base URL 且禁止自动重定向，应用不内置任何 API Key。
- **纯净无追踪**：无账号、无会员、无广告、无付费解锁，自身功能全部免费；用户自行配置的第三方 AI / OCR 服务按其各自计费规则结算。
- **示例数据说明**：内置示例题与测试数据均为虚构教材内容，不含真实患者身份信息。

## 安全与发版边界

- 仓库不包含签名 Release Keystore；正式包签名材料仅由 CI 从 GitHub Secrets（`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`、`EXPECTED_CERT_SHA256`）注入，绝不保存在仓库中。

## CI

- `.github/workflows/android.yml` 在 `main` 分支 push 与 PR 时自动运行 `testDebugUnitTest` 与 `lintDebug`；
- 仅手动 `workflow_dispatch` 时构建并上传 debug APK，不构建签名的 release 包。

## 发版

维护者先在 `app/build.gradle.kts` 设置 `appVersionName` 并递增 `appVersionCode`，更新 `docs/releases/vX.Y.Z.md` 后在 `main` 上推送同名 `vX.Y.Z` tag（例如 `v0.9.0`）。
`.github/workflows/release.yml` 会运行单测与 lint，构建正式签名 APK，校验签名证书、包名和版本信息，然后创建 GitHub Release，并附带 `linti-X.Y.Z.apk` 与对应的 `.sha256` 文件。

手动 `workflow_dispatch` 重跑也必须选择已推送的 `v*` tag；在普通分支上触发会失败。
