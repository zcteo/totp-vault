# 身份验证器（totp-vault）

极简 Android 身份验证器 / TOTP（Kotlin，无 AndroidX / 无 Compose / 无 GMS 依赖，无内置字体文件）：

- 扫码添加标准 TOTP（otpauth）二维码（识别后进入「确认添加」页，确认后保存）；支持从相册图片识别、剪贴板导入、手动输入 Base32 密钥添加；
- 主页列表：卡片第一行「名称 + 账户」，第二行 6/8 位验证码（深蓝粗体）+ 环形倒计时（环内显示剩余秒数，顺时针收，每 250ms 刷新）；
- 点击验证码 → 复制当前验证码；点击卡片其它区域 → 编辑页（只能改名称/账户）或删除条目；详情页可导出该条目二维码（设备已设置安全锁屏时需验证身份，未设置时直接导出）；
- 列表支持拖动排序：长按条目直接开始拖动（跟手卡片 + 原位占位卡 + 换位动画），松手即保存顺序；
- 「全部导出」在「设置」里：设备已设置安全锁屏时验证一次身份（未设置时直接导出）后从第 1 条开始逐条展示二维码，点「下一个」直到「完成」；
- 「打开应用时验证身份」为可选项（默认关闭）：开启后冷启动、或退到后台超过 60 秒再回来，需要先验证锁屏密码或生物识别；
- 「禁止截屏」开关（默认开）：开启时全 App 禁止截屏与最近任务预览，可在设置里关闭；
- 主加密 key 生成并保存在 AndroidKeyStore（设备支持时优先 StrongBox 安全芯片），条目数据以 AES-256-GCM 加密后写入应用私有目录；
- 设置页含「关于」：版本号、检查更新（弹窗选择 GitHub 发行版页 / Gitee 仓库首页）、导出验证说明、数据安全说明。

## 安全设计

| 项 | 方案 |
| --- | --- |
| 主加密 key | AndroidKeyStore（`AndroidKeyStore` provider）内生成，AES-256-GCM，不可导出；`StrongBox` 优先，失败回退 TEE |
| 数据存储 | `filesDir/vault.bin`：`MAGIC(4) | VERSION(1) | IV(12) | 密文+标签`，AAD = `TVLT:<version>`；每次保存生成新随机 IV，临时文件 + fsync + rename 原子替换；明文为条目 JSON（id/issuer/account/secret/algorithm/digits/period） |
| 身份验证 | 平台 `BiometricPrompt`（`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`，一次弹窗覆盖生物识别 + 锁屏密码）；不可用时回退 `KeyguardManager` 锁屏凭证页；设备未设置安全锁屏时直接允许导出 |
| 验证时机 | 单项导出：每次验证；全部导出：开始时验证一次，会话内「下一个」不再验证；打开主页：仅当设置开关开启，且冷启动或退到后台超过 60 秒时验证 |
| 禁止截屏 | `Prefs.block_screenshots`（默认 true）→ `ScreenPolicy` 给所有 Activity 加 `FLAG_SECURE`；设置里可关闭（立即生效） |
| 备份 | `allowBackup="false"` + `dataExtractionRules` 排除全部域，禁止云备份与设备迁移 |
| 日志 | 不记录密钥、otpauth URI、二维码内容 |

> 主 key 不设 `setUserAuthenticationRequired`（否则主页显示验证码也需要每次认证），身份验证由应用层完成。卸载应用或清除数据会同时丢失主 key 与数据，已保存的验证码无法恢复。

## 使用

1. 安装并打开应用（界面为参考 Google Authenticator 的 Material 3 风格：白色圆角卡片列表 + 右下角「+」按钮）；
2. 点击右下角「+」（或空态「添加账户」按钮）展开添加菜单（Aegis 风格展开式 FAB：三个胶囊按钮从 FAB 上方弹出，背景变暗，FAB 变成 ×）：
   - **扫描二维码**：扫 TOTP 二维码（`otpauth://totp/...`），识别后跳到「确认添加」页，确认后点「保存」才添加；
   - **选择图片**：从相册选一张含 TOTP 二维码的图片识别并添加；
   - **剪贴板导入**：读取剪贴板中的 `otpauth://totp/...` 链接，跳到「确认添加」页确认后保存；
   - **手动输入**：输入名称、账户、Base32 密钥；算法/位数/周期在「高级设置」里点击展开；
3. 主页点击验证码 → 复制验证码（toast「已复制验证码」）；点击卡片 → 编辑页（只可改名称、账户，「导出」需验证身份，「删除」不需验证）；
4. 拖动排序：长按列表条目直接开始拖动（原位变占位卡）→ 拖到目标位置松手即保存顺序；
5. 导出：顶栏「设置」→「全部导出」→ 验证身份 → 从第 1 条开始显示二维码，扫完点「下一个」，最后一项显示「完成」；
6. 设置中可开关「打开应用时验证身份」（需设备已设置锁屏密码）和「禁止截屏」；「关于」查看版本与说明（「检查更新」可选 GitHub 发行版页 / Gitee 仓库首页）。

## 发布

- 推送形如 `vX.Y.Z` 的 tag 会触发 `.github/workflows/release.yml` 自动发布；
- 去掉 `v` 后的版本号必须与 `app/build.gradle.kts` 中的 `baseVersionName` 一致，否则工作流直接失败，不会发布；
- 需在 GitHub 仓库的 Actions secrets 中配置：`RELEASE_KEYSTORE_BASE64`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`；
- 发布产物：GitHub Release 上的 `totpvault-<versionName>.apk`（已用 release keystore 签名）。
- 可选同步 Gitee 发行版：在 Gitee 建好仓库（不需要放源码，但至少要有一次提交，例如初始化 README），在 GitHub 仓库 Actions secrets 中配置 `GITEE_ACCESS_TOKEN`（Gitee 私人令牌，需 `projects` 权限）和 `GITEE_REPO_URL`（Gitee 仓库完整链接，如 `https://gitee.com/zcteo/totp-vault`）；工作流会在 GitHub Release 之后创建同 tag 的 Gitee 发行版（已存在同 tag 发行版则先删除再重新创建；tag 打在 Gitee 仓库默认分支最新提交上）、上传同一个 `totpvault-<versionName>.apk` 附件，并更新 Gitee 仓库 README（写入最新版 APK 直链）；未配置时跳过同步。
- 手动同步：Actions 里选择 `Sync Gitee Release` → Run workflow（`tag` 可留空，默认取 GitHub 最新 Release），会下载该 Release 的 APK 重新同步 Gitee 发行版与 README（已存在同 tag 则先删再建）；通过 `workflow_dispatch` 触发，使用 master 上最新的工作流，适合同步失败或改流程后重跑。

## 构建

需要 JDK 17 及以上和 Android SDK（compileSdk 36）。请按本机环境设置 `JAVA_HOME` / `ANDROID_HOME`，或在未提交的 `local.properties` 中设置 `sdk.dir`。

- **Windows（PowerShell）**：

```powershell
$env:JAVA_HOME = '<JDK 17+ 路径>'
$env:ANDROID_HOME = '<Android SDK 路径>'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

- **macOS / Linux**：

```bash
export JAVA_HOME='<JDK 17+ 路径>'
export ANDROID_HOME='<Android SDK 路径>'
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

APK 输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

安装（使用本机 Android SDK 的 `adb`）：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### debug 签名

- debug 构建固定使用仓库内的 `keystore/totp-vault-debug.jks`（PKCS12，alias `androiddebugkey`，store/key 密码均为 `android`，RSA 2048，有效期 10000 天），`app/build.gradle.kts` 的 debug signingConfig 已指向它；
- 该 keystore 随仓库提交：任何机器 clone 后构建出的 debug APK 签名一致，可直接 `adb install -r` 覆盖安装；
- 这是公开的共享调试签名，**仅用于调试**；正式发布请自备 release keystore，并确保 keystore 与密码不入库。

## 依赖

- 仅一个运行时依赖：`com.google.zxing:core:3.5.3`（二维码生成/解码，纯 Java，不依赖 GMS / AndroidX）；
- 不内置字体文件：验证码使用系统 `roboto-flex` 字族（ColorOS 内置 Roboto Flex 可变字体，700 字重即 Roboto Bold；其它设备无该字族时回退默认 sans-serif）。

## 已知限制

- 仅支持标准 TOTP（`otpauth://totp/...`）；不支持 HOTP、Steam 等自定义编码；
- 手动机密与导出二维码中的密钥均为 Base32；
- 卸载应用/清除应用数据后已保存的验证码不可恢复（主 key 在 AndroidKeyStore 中，随卸载删除）；
- 无 monochrome 主题图标：开启系统「主题图标」时本应用保持彩色图标；

## 文档

- [AGENTS.md](AGENTS.md)：给后续 Agent 的约束（项目边界、包名/依赖、构建与提交流程、安全与隐私）
- [docs/HANDOFF.md](docs/HANDOFF.md)：功能概览、架构与实现细节（TOTP/存储/验证/二维码/界面/代码结构）、维护注意与待验证项
