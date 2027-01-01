# AGENTS.md

本项目是独立的 Android 极简工具 **身份验证器（totp-vault）**，只含以下几类约束。架构、界面、存储格式、代码结构等实现细节见 `docs/HANDOFF.md`。

## 1. 语言与回复

- 默认用**简体中文**回复；代码、命令、路径、标识符、错误信息保持原文。
- git commit message 必须用一句简短中文。

## 2. 项目边界（必须遵守）

本应用只做一件事：

> 本地保存 TOTP 验证码：扫码/从图片/手动添加、点击验证码复制、点击条目编辑（仅名称/账户）、列表拖动排序、标准 otpauth 二维码导出（设备已设置安全锁屏时导出前必须验证锁屏密码或生物识别；未设置安全锁屏时直接导出）、全部导出逐条翻页。

- 不联网、不上传、不云同步、不做用户账号体系、不做备份/恢复；
- 仅支持标准 TOTP（RFC 6238）；不支持 HOTP、Steam 自定义编码；
- 不接入 Google Play Services / ML Kit；
- 不引入 AndroidX / Compose，不内置字体文件；
- 不绕过系统验证：设备已设置安全锁屏时，导出前的身份验证必须且不能提供关闭开关；设备未设置安全锁屏时直接允许导出；
- 不记录/上传密钥、otpauth URI、二维码内容。

## 3. 包名、版本与依赖

- 语言：Kotlin。
- `namespace` / `applicationId`：`io.github.zcteo.totpvault`；debug 追加 `.debug` 包名与 `_debug` 版本后缀，应用名「身份验证器Debug」。
- 应用名：`身份验证器`；minSdk 31 / targetSdk 35 / compileSdk 36。
- Gradle 8.13 / AGP 8.13.2 / Kotlin 2.2.20。
- 运行时依赖仅 `com.google.zxing:core:3.5.3`；测试依赖 `junit:junit:4.13.2`。
- `android.useAndroidX=false`，`android.nonTransitiveRClass=true`。
- 版本号仅在用户明确要求时修改。

## 4. 开发与提交流程

### 4.1 默认不提交（硬性规则）

- **没有用户在当次对话中的明确提交指令时，不执行任何 git 写操作**：不要 `git commit`、`git add`、`git reset`、`git push`。改代码、改文档、构建、安装、验证都不等于提交。
- 只有“提交”“commit”“提交代码”“把这些改动提交一下”等直接祈使句才算指令；一次指令最多 commit 一次。
- “随仓库提交”“放到仓库里”“纳入版本管理”“以后发布”“等会提交”等不算提交指令。
- 有歧义先问“要我现在提交吗？”，不要自行解读。
- 未经明确要求，不 push、不改远程、不 `--amend`、不改写历史。
- 任务结束后最多提示一句“改动未提交，需要的话我来提交”。

### 4.2 收到明确提交指令后

- 先 `git status --short`、`git diff --stat`，只提交本任务改动；不提交 `build/`、`.gradle/`、`local.properties`、APK。
- commit message 用一句简短中文，如 `新增扫码添加验证码`；不写“更新版本号”之类废话。
- 作者与历史提交一致：读取 `git log -1 --format="%an <%ae>"`，用 `git config --local user.name/email` 设置仓库本地身份（不改全局）。报 `Author identity unknown` 时同样配置并在回复中说明。
- 文档与代码一起提交；完成后回复 commit hash，默认不 push。

## 5. 构建、验证与安装

### 5.1 环境

- 各机器环境不同，不写死路径：使用本机 JDK 17+ 的 `JAVA_HOME` 与 Android SDK 的 `ANDROID_HOME`，或在未提交的 `local.properties` 中设置 `sdk.dir`。
- 命令行构建使用 Gradle wrapper（Windows `gradlew.bat`，macOS/Linux `./gradlew`）。
- `adb` 使用本机 Android SDK 的 `platform-tools/adb`。

### 5.2 构建与安装

Windows PowerShell：

```powershell
$env:JAVA_HOME = '<JDK 17+ 路径>'
$env:ANDROID_HOME = '<Android SDK 路径>'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

macOS / Linux：

```bash
export JAVA_HOME='<JDK 17+ 路径>'
export ANDROID_HOME='<Android SDK 路径>'
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

APK 输出：`app/build/outputs/apk/debug/app-debug.apk`

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n io.github.zcteo.totpvault.debug/io.github.zcteo.totpvault.MainActivity
```

### 5.3 验收要求

- 每次功能改动至少通过 `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:lintDebug`；发布前通过 `:app:lintRelease :app:assembleRelease`。
- 未明确要求验证时，构建通过后把 debug APK 安装到手机即可，不自行做真机验证（不要额外跑 adb 交互、uiautomator、截图、日志调试等流程）。
- 只有用户明确要求“验证/测试/跑一遍”时，才在真机做相应验证并记录结果；涉及加密存储/验证/扫码的改动也一样，用户没要求时不要自行验证。

### 5.4 签名与发布

- debug 固定使用仓库内 `keystore/totp-vault-debug.jks`（不得用于正式发布）；release 签名材料不提交。
- release 签名由环境变量 `RELEASE_KEYSTORE_PATH`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 提供；未设置时保持 unsigned。
- `.github/workflows/release.yml`：push `vX.Y.Z` tag 触发，去掉 `v` 后必须等于 `app/build.gradle.kts` 的 `baseVersionName`；执行 `:app:lintRelease :app:assembleRelease`，用 `RELEASE_KEYSTORE_BASE64` 等 Secrets 签名，发布 `totpvault-<versionName>.apk`。配置 `GITEE_ACCESS_TOKEN` 与 `GITEE_REPO_URL`（Gitee 仓库完整链接，必填）后同步创建 Gitee 发行版（同 tag 发行版已存在则先删除再重建；tag 打在 Gitee 仓库默认分支最新提交上）、上传同一 APK，并更新 Gitee 仓库 README 写入最新版 APK 直链。
- `.github/workflows/sync-gitee.yml`：可复用工作流（`workflow_call`，`release.yml` 的 `sync-gitee` job 通过 `uses:` 调用），同时支持 `workflow_dispatch` 手动触发（输入 `tag` 可留空取 GitHub 最新 Release），下载该 Release 的 APK 后同步 Gitee。

## 6. 安全与隐私

- 日志、截图、文档中不得出现真实密钥、otpauth URI、二维码内容；示例密钥只用 `JBSWY3DPEHPK3PXP` 这类公开示例。
- 不提交 release 签名材料；`local.properties`、APK、build 输出不入库；`keystore/totp-vault-debug.jks` 是公开共享 debug key，例外。
- 不要未经用户要求执行 `am force-stop`、`pm clear`、卸载等影响手机数据的操作。

## 7. 开工前检查清单

1. `git status -sb` 与 `git log --oneline -3`，确认当前分支和工作区状态；
2. 阅读 `docs/HANDOFF.md`（实现细节、待验证项以它为准）；
3. 确认需求未超出第 2 节边界；
4. 改动后统一单元测试 + 构建 + lint，并安装到手机；未明确要求时不做真机验证；是否提交以用户明确指令为准。
