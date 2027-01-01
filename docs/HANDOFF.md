# 开发交接

开发规则、约束见 [AGENTS.md](../AGENTS.md)。本文维护功能概览、架构与实现细节、维护注意与待验证项。

## 功能概览

- 应用 `totp-vault`（应用名「身份验证器」）当前实现：
  - 添加：扫码（Camera2 + ZXing core，识别后跳「确认添加」页保存）、从图片选择（`ACTION_GET_CONTENT` + `QrCodec.decodeBitmap`，直接保存并 toast「已添加：…」）、文本导入（FAB 菜单「文本导入」打开二级页 `TextImportActivity`，输入框粘贴文本：单条 `otpauth://` 链接跳「确认添加」页；多行文本（每行一个，与导出到剪贴板文本格式一致）弹「总共检测到 N 个账号，是否导入」确认框后批量导入，重复项跳过；有无法解析的行时提供「查看解析失败的文本」按钮）、手动输入（名称/账户/密钥 + 「高级设置」折叠：算法/位数/周期）；
  - 主页：白卡（无阴影）三行布局——第一行名称、第二行账户、第三行验证码 + `CountdownRingView`（细环、中心数字、顺时针收）+ 右侧 chevron；点击验证码复制（toast「已复制验证码」）；点击卡片进编辑；
  - 编辑：已有条目只显示名称/账户（`advanced_fields` 隐藏），可导出二维码（需验证）、删除；保存 toast「已保存」、删除 toast「已删除」；无输入框 hint、无底部说明文案；
  - 排序：长按条目直接拖动 → `startDragAndDrop`，越过目标 30%（`DRAG_SWAP_RATIO=0.3`）换位，`while` 连跨，160ms 换位动画；长按拖起后原位立即显示虚线占位卡（`bg_card_placeholder`），拖影用拖动开始前的正常卡片位图（自定义 `DragShadowBuilder`，拖影不会变成占位样式），松手 `ACTION_DROP` 立即恢复 + 后台线程保存顺序（`VaultStore.reorder`）；
  - 导出：设置 →「导入导出」二级页 → 三个导出入口：「二维码导出」验证后逐条（「下一个」/「完成」），每页「复制文本」复制当前条目明文 otpauth，点击二维码切换最高亮度、再点还原；「导出到剪贴板」验证后复制全部条目明文（每行一个）；「导出到文件」验证后在单页输入两次密码（或勾选「明文导出（不推荐）」禁用密码框），通过 SAF 选择位置写入文件，文件可选密码加密；截屏由全局「禁止截屏」开关控制；
  - 设置：第一项「主题」入口（副标题显示当前选择）→ 弹窗 `ThemeDialog`（跟随系统 / 浅色模式 / 深色模式，默认跟随系统）；开关「打开应用时验证身份」「禁止截屏」（默认开，`ScreenPolicy` 统一加 `FLAG_SECURE`）；行「导入导出」「关于」（`AboutActivity`：版本 + 「检查更新」（点击弹窗选择 GitHub / Gitee，用系统默认浏览器打开 GitHub 发行版页 / Gitee 仓库首页，应用不联网）+ 导出验证/数据安全说明）；
  - 打开主页验证：冷启动或退到后台 > 60 秒回前台时验证（`TotpApp` 前景/背景计数 + `AuthGate.requiresAuth`）；
  - AndroidKeyStore 主 key（StrongBox 优先）+ AES-256-GCM 存储（`vault.bin`，JSON 结构 id/issuer/account/secret/algorithm/digits/period）；
  - 桌面图标：白底 + 锁形主体图标（顶弧 + 心形锁形 + 渐变圆叠层）；无 monochrome 层（`ic_launcher_foreground.xml` 已删）；
  - 验证码字体：系统 `roboto-flex`（设备无该字族时回退默认 sans-serif）；不内置字体文件。

## 架构与实现细节

### TOTP 与 otpauth

- `TotpGenerator`：RFC 6238（HmacSHA1/256/512 + 动态截断），`digits` 6..8，`period` 1..300；`remainingSeconds` 返回 1..period；`formatForDisplay` 把 6/8 位码分成两段（`123 456` / `1234 5678`）。
- `OtpauthUri.build`：`otpauth://totp/{issuer}:{account}?secret=..[&issuer=..][&algorithm=..][&digits=..][&period=..]`，issuer/account 完整百分号编码，secret 大写无填充；issuer 为空时不带 `issuer` 参数；algorithm=SHA1、digits=6、period=30 为默认值时不写入 query（解析端缺省即默认值）。
- `OtpauthUri.parse`：只接受 `otpauth://totp/...`；解析失败抛出 `ParseException`，携带强类型的 `ParseError`（`NotOtpauth`、`UnsupportedType`、`MissingSecret`、`InvalidSecret`、`UnsupportedAlgorithm`、`InvalidDigits`、`InvalidPeriod`、`OutOfRange`、`InvalidEncoding` 等，展示文案在 `strings.xml` 中按 `detailRes`/`detailArgs` 解析，UI 用 `displayMessage(context)` 取文案）；label 形如 `issuer:account` 时冒号前为 issuer、后为 account，query 的 `issuer` 参数优先于 label 前缀；label 无冒号时整段视为 account（`?` 前的内容默认填入「账户」栏，名称留空），但若与 query 的 `issuer` 相同（忽略大小写）则账户留空；缺省 algorithm=SHA1、digits=6、period=30。
- `Base32`：RFC 4648 无填充大写编码；解码容忍小写、空格、`-`、`=`；`normalize` 返回规范形式或 null。
- 多行文本（批量导入/导出用）：`OtpauthUri.buildLines(entries)` 每行一个 `otpauth` URI（`\n` 连接，无尾随换行）；`OtpauthUri.parseLines(text)` 按行解析（`lineSequence`，忽略空行），返回 `ParsedLines(entries, failedLines)`：成功条目 + 失败行 `FailedLine(lineNumber, text, error: ParseError)`。

### 加密存储

- `MasterKey`：`AndroidKeyStore` 别名 `totp_vault_master`，AES-256-GCM；先试 `setIsStrongBoxBacked(true)`，失败回退 TEE；不设 `setUserAuthenticationRequired`。
- `VaultStore`：`filesDir/vault.bin`，格式 `TVLT(4) | version(1) | iv(12) | ciphertext+tag`；AAD = `TVLT:<version>`；每次保存新随机 IV；写 `.tmp` + `fd.sync()` + `renameTo`（失败则删目标重试）；进程内缓存 `List<TotpEntry>`。
- 明文 JSON：`{"version":1,"entries":[{"id","issuer","account","secret","algorithm","digits","period"}]}`；`secret` 为 Base32 大写无填充；`entries` 顺序即列表/导出顺序。
- 重复判定：只看 `secret`，`secret` 相同即视为相同账户（重复），不保存；`issuer`/`account`/`algorithm`/`digits`/`period` 不参与比较。
- `VaultStore.addAll(context, entries)`：批量添加，跳过与已有条目或本批次重复的项，返回实际新增数量；有新增时整表保存一次。
- `VaultStore.reorder(context, ordered)`：校验 id 集合一致后按新顺序整表保存（拖动排序落盘用；由 `MainActivity.saveEntryOrder()` 在后台 `Thread` 调用，避免主线程卡顿）。
- 解密失败抛出 `IllegalStateException`，UI 应提示但不要清空/覆盖原文件。
- `Prefs`（SharedPreferences `totp_vault_prefs`）：`require_auth_on_open`（默认 false）、`block_screenshots`（默认 true）、`theme_mode`（0 跟随系统 / 1 浅色 / 2 深色，默认 0）。

### 文件导入导出与加密

- 入口：设置 →「导入导出」→ `ImportExportActivity`：导出分组「二维码导出」「导出到剪贴板」「导出到文件」，导入分组「从文件导入」；三个导出入口都先经过 `AuthGate.authenticateForExport`：设备已设置安全锁屏时验证，未设置时直接导出。
- `ExportQrActivity`：单项/全部二维码页；`MODE_ALL` 逐条翻页，不再自动复制全部文本；每页「复制文本」复制当前明文 `otpauth://`；点击二维码切换亮度。
- 导出到剪贴板：验证后使用 `OtpauthUri.buildLines(entries)` 复制全部条目明文（每行一个），用 `TextDialog` 弹窗提示「已复制 N 条文本」（标题「成功」、按钮「确定」，不 toast）；列表为空时与另外两个导出入口一致 toast「还没有验证码」；读取失败、身份验证取消/失败、剪贴板不可用或复制异常统一 toast 提示原因（与二维码导出、导出到文件、主页及导出二维码页的复制操作一致）。
- `ExportFileActivity`：单页完成导出到文件；默认密码加密，两个密码框（密码/再次输入密码）；下方复选框「明文导出（不推荐）」用 `failure` 红色加粗；勾选后弹 `PlaintextExportDialog` 安全提醒弹窗（标题加粗「安全提醒」、正文和确认按钮使用红色），确认按钮经过 5 秒倒计时后才可点击，取消会恢复未勾选；确认后清空并禁用两个密码框（`bg_input_disabled` 深色背景 + 眼睛图标变暗），主按钮变为红色「导出明文文件」；密码框右侧眼睛图标可切换显示/隐藏密码；页面固定提示「密码忘记后无法恢复」；`ACTION_CREATE_DOCUMENT` 选择保存位置；加密/写入期间显示不可取消的 `BlockingProgressDialog` 阻塞蒙版，导出成功或失败后用 `TextDialog`（标题「成功/失败」、按钮「确定」）提示，不 toast；默认文件名 `totpvault-YYYYMMDD-HHmmss.totpvault`，MIME `application/json`；加密/写入在后台线程执行，密码不保存到 `Intent` / `Bundle` / `onSaveInstanceState`，页面销毁时清空；两个密码框都在失焦时按与点击导出相同的顺序校验（先密码规则，再两次输入一致性），列表读取失败 toast 后直接退出（不再追加「还没有验证码」）；`onResume` 发现 `AuthGate` 已失效时 toast「身份验证已失效，请重新验证」并退出。
- `PasswordRules`：密码仅允许 ASCII 可见字符 `0x21..0x7E`（大小写字母、数字、标准英文可见符号），禁止空格、Tab、换行、控制字符、DEL、中文、emoji、全角符号和不可见字符；至少 8 位；两次输入必须一致；不做 trim/Unicode 归一化。
- 文件格式 `ExportFileCodec`：
  - 明文：`{"format":"totp-vault-export","version":1,"encrypted":false,"uris":[...]}`；
  - 加密：`{"format":"totp-vault-export","version":1,"encrypted":true,"salt":"...","iv":"...","ciphertext":"..."}`；
  - **不写入 `cipher`、`kdf`、`iterations`**，由 `version=1` 固定映射内置常量；版本号仍保留，升级算法时用新版本号；v1 严格校验字段集合，未知版本和多余字段拒绝。
- 加密参数（内置）：`PBKDF2WithHmacSHA256` 600000 次、16 字节随机盐、32 字节密钥；`AES-256-GCM`、12 字节随机 IV、128 位标签；明文为 `OtpauthUri.buildLines(entries)` 的 UTF-8；Base64URL 无填充且严格校验；AAD = `totp-vault-export-v1|AES-256-GCM|PBKDF2-HMAC-SHA256|600000|<salt>|<iv>`；每次导出新随机盐/IV，不做压缩；解密失败统一提示「密码错误或文件已损坏」。
- 从文件导入：`ACTION_OPEN_DOCUMENT`（`*/*`，读取上限 `MAX_FILE_BYTES=10 MiB`）→ 后台读取并解析外层 JSON；明文文件直接取 `uris`；加密文件弹出 `PasswordDialog` 输入密码，解密期间显示不可取消的 `BlockingProgressDialog` 蒙版；解密失败时保持密码弹窗不关闭，在输入框上方以红字显示「密码错误或文件已损坏」并清空输入；解密成功后直接进入导入确认流程（不额外弹解密成功提示；解密内容为空时与明文文件为空一致 toast「文件中没有可导入的账号」）；解密/明文文本复用 `ImportFlow`（与 `TextImportActivity` 共用解析失败行、单条确认添加、多条确认后 `VaultStore.addAll`、按 `secret` 跳过重复，只追加不覆盖）。
- `PasswordDialog`：用于加密文件导入密码输入；应用白卡弹窗，密码框关闭 autofill/状态保存，按全局 `blockScreenshots` 给弹窗窗口加 `FLAG_SECURE`；错误时保留弹窗重新输入。

### 身份验证与截屏

- `AuthGate`：优先平台 `BiometricPrompt`（`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`，`setConfirmationRequired(false)`）；`activity.getSystemService(BiometricManager::class.java)?.canAuthenticate(...) == BIOMETRIC_SUCCESS` 才走 Prompt，否则回退 `KeyguardManager.createConfirmDeviceCredentialIntent` + `startActivityForResult`，各 Activity 的 `onActivityResult` 必须调用 `AuthGate.onActivityResult(requestCode, resultCode)`。
- 设备未设置安全锁屏（`KeyguardManager.isDeviceSecure == false`）→ 导出专用入口 `AuthGate.authenticateForExport` 直接调用 `onSuccess()`（不提示、不弹窗）；主页「打开应用时验证身份」使用的 `AuthGate.authenticate` 仍回调取消并提示设置锁屏。
- `AuthGate` 记录 `verifiedAt` 与 App 前后台时间（`TotpApp` 通过 `ActivityLifecycleCallbacks` 统计 resumed Activity 数：从 0 变 1 调 `onAppForeground()`，从 1 变 0 调 `onAppBackground()`）；`GRACE_MS = 60_000L`；`requiresAuth()` = 未验证过，或退后台超过 60 秒且期间未重新验证。
- 验证时机：设备已设置安全锁屏时，单项导出每次必须验证；设置中的二维码导出、导出到剪贴板、导出到文件开始时各验证一次（`ExportQrActivity` / `ExportFileActivity` 的 `onResume` 后若 `AuthGate.isExportSessionValid(this)` 为 false 则 toast「身份验证已失效，请重新验证」并 `finish()`；`isExportSessionValid` = 未设置安全锁屏或 `AuthGate.isVerified()`；`ExportFileActivity` 从 SAF 返回的成功结果允许完成本次已在进行的导出，取消则重新检查）；设备未设置安全锁屏时上述导出直接放行，导出页 `onResume` 也不会因未验证而关闭。各页面 `AuthGate` 取消/失败统一 toast 提示（主页同时在锁定页显示原因）；主页在 `Prefs.requireAuthOnOpen == true` 且 `AuthGate.requiresAuth()` 为 true 时显示锁定页并验证（冷启动必然验证；退到后台超过 60 秒再回来也会重新验证，一直在 App 内不重复验证）。
- 「打开应用时验证身份」开关默认关闭；无安全锁屏时不允许开启。
- **禁止截屏**：由 `Prefs.blockScreenshots`（默认 true）控制全 App；`ScreenPolicy.apply(activity)` 在 `TotpApp` 的 `onActivityCreated` / `onActivityResumed` 中统一加/去 `FLAG_SECURE`；`SettingsActivity` 切换开关时立即对自身 `ScreenPolicy.apply(this)`。导出页不再单独固定 `FLAG_SECURE`。
- 扫码流程不写日志；导出只写入用户通过系统文件选择器明确选择的文件，不记录密钥、otpauth 或导出内容。

### 二维码

- 生成：`QrCodec.encode(text, sizePx)`，ZXing `QRCodeWriter`，纠错级别 M，`MARGIN=4`，固定黑白（不随主题变化）。
- 解码：`QrCodec.decodeMultiLuma(luma, w, h)`（相机 Y 平面，`QRCodeMultiReader.decodeMultiple`，返回文本 + 中心坐标 luma 坐标，支持单码/多码）、`QrCodec.decodeLuma(luma, w, h)`（单码 `MultiFormatReader`，保留）与 `QrCodec.decodeBitmap(bitmap)`（相册图片，`RGBLuminanceSource`）；`PlanarYUVLuminanceSource` + `HybridBinarizer`（`TRY_HARDER`）。
- `ScanActivity`：Camera2 `ImageReader`（`YUV_420_888`）取 Y 平面，每 150ms 用 `decodeMultiLuma` 解码一帧：只检测到 1 个 `otpauth://` 码时自动带 `EXTRA_PREFILL_URI` 跳 `EntryEditActivity` 确认编辑页（标题「确认添加」，预填名称/账户/密钥/算法/位数/周期），用户点保存后才写入；检测到 ≥2 个 `otpauth://` 码时进入多码选择态：`selectionMode=true` 并 `closeCamera()` 冻结当前预览画面、停止后续解码，覆盖 `QrOverlayView`（画面变暗 + 每个码中心画可点击圆形箭头 + 顶部「取消」+ 底部「扫描到多个二维码，请选择一个打开」），点箭头用对应 URI 跳确认页；点「取消」或空白处隐藏遮罩、`startCamera()` 恢复预览，且 2 秒（`MULTI_SUPPRESS_MS`）内不再弹多码选择；luma 坐标经 `mapToView`（`previewRotation` 旋转 + cover 缩放裁剪）映射为 `TextureView` 屏幕坐标；非 otpauth 与解析失败的 otpauth 统一对同一段文本只提示一次 toast（切换不同文本才会再次提示，避免每 150ms 重复弹出）。
- 「从图片选择」（主页 FAB 菜单）：`ACTION_GET_CONTENT` 选图 → 按需 `inSampleSize` 缩小 → `QrCodec.decodeBitmap` → 仅接受 `otpauth://totp/...` → 去重后直接保存并 toast「已添加：<名称>」。
- 相机输出尺寸选 `width*height <= 1280*960` 中最大者，否则取最小；预览用 `TextureView.setTransform`（`setRectToRect` + cover `postScale`）按显示比例等比缩放居中裁剪，避免与 TextureView 尺寸不一致时被拉伸变形（按 `SENSOR_ORIENTATION` 与屏幕旋转判断显示宽高是否交换）。

### 界面（Material 3 风格）

- 配色集中在 `values/colors.xml`（浅色）与 `values-night/colors.xml`（暗色，同名颜色覆盖）：背景、卡片、主色（`primary`）与按钮主色（`primary_button`）、验证码蓝、错误文字红（`failure`）与危险按钮背景（`danger_bg`）、次要文字、输入框、占位卡虚线等；`values-night/themes.xml` 提供暗色 `Theme.TotpVault`（`Theme.Material.NoActionBar`，状态栏/导航栏浅色图标）与 `Theme.TotpVault.Dialog`。
- **暗色模式**：设置「主题」三选一：跟随系统（默认）/ 浅色模式 / 深色模式（`Prefs.theme_mode`）。`ThemeController.apply(context)` 调 `UiModeManager.setApplicationNightMode(MODE_NIGHT_AUTO/NO/YES)`（API 31+），由系统切换 `-night` 资源并重建 Activity；`TotpApp.onCreate` 启动时同步一次，`ThemeDialog` 选中后立即应用。布局与代码颜色全部引用 `@color` 资源；扫码页黑底白字与二维码图像固定黑白，不随主题变化。`values/themes.xml` 与 `values-night/themes.xml` 都设 `forceDarkAllowed=false`，不使用系统强制暗色。
- **主页 `MainActivity`**：
  - toolbar：左侧标题「身份验证器」，右侧是设置按钮（`ic_settings`）；没有导出图标（导出入口在设置）。
  - 列表 `ListView`（`BaseAdapter`）item：白色圆角卡片（无阴影），右侧 `ic_chevron` 表示可点进二级页；第一行 = 名称（单行省略）；第二行 = 账户（单行省略）；第三行 = 验证码 `TextView`（`CodeText` 样式，`bindCode` 中按位数固定宽度让圆环横向位置稳定）+ `CountdownRingView`（细环，剩余 ≤20% 变 `failure` 色，环中心显示剩余秒数，**顺时针收**）。
  - 点击**验证码** → 复制当前验证码到剪贴板 + toast「已复制验证码」（剪贴板不可用/复制异常时 toast 原因）；点击卡片其它区域 → `EntryEditActivity`（点击挂在 `entry_card` 的 `OnClickListener` 上，不用 `ListView.setOnItemClickListener`）；`ListView` 的 `listSelector` 设为透明，按压/长按的涟漪由卡片 `bg_card_clickable` 承担，不出现矩形阴影；长按卡片/验证码直接开始拖动排序（`OnLongClickListener` 调 `startEntryDrag` 并返回 true，不触发点击）。
  - 每 250ms 刷新可见子项的码与倒计时（`refreshCountdowns → bindCode`）。
  - 右下角 FAB（`ic_add`）→ 展开式 FAB 菜单（参考 Aegis `FabMenuHelper`）：全屏遮罩 `fab_menu_scrim` + FAB 上方 `fab_menu_container` 竖排四个白色胶囊按钮（`bg_fab_menu_item.xml`）：「扫描二维码」(`ic_qr_code`)、「选择图片」(`ic_photo`)、「文本导入」(`ic_text_import`)、「手动输入」(`ic_edit`)；FAB 旋转 45° 成 ×；菜单项从下往上错峰弹入，关闭反向；再点 FAB / 遮罩 / 返回键关闭（API 33+ `OnBackInvokedCallback`，`onBackPressed` 兼容）；`onPause`、锁定页出现时自动关闭。
  - 空态：浅蓝圆底二维码图标（`ic_qr_code`）+ 「还没有账户」+ 说明（无按钮）；`empty_view` 底部留白补偿 toolbar 高度并略高于整屏中心，使空态视觉居中；`ListView` 底部留白避让 FAB。
  - **排序（长按拖动）**：长按列表项（卡片或验证码）→ `OnLongClickListener` 调 `startEntryDrag`（先用 `renderCardBitmap` 抓正常卡片位图 + 自定义 `DragShadow` 做拖影，再 `View.startDragAndDrop`）直接开始拖动；`handleEntryDrag`：`ACTION_DRAG_LOCATION` 中越过目标条目 30%（`DRAG_SWAP_RATIO=0.3f`；向上拖为 70%）就交换，`while` 循环支持快速跨多行，靠近边缘 `scrollListBy` 自动滚动；`moveEntry` 交换数据 + `bindEntryView` 两个可见 child + `translationY` 换位动画；`bindEntryView` 中 `position == dragPosition` 时把卡片换成占位样式（`bg_card_placeholder`，内容与箭头 `INVISIBLE`，用 `view.tag=TAG_PLACEHOLDER` 只在状态变化时切换背景）；`startEntryDrag` 在 `startDragAndDrop` 之后立即 `bindEntryView(view, position)` 把原位换成占位卡（拖影位图已提前生成，不受影响）；`ACTION_DROP`（松手瞬间）调 `finishEntryDrag()` 立即重绑可见 child 恢复占位（不再 `notifyDataSetChanged`）并在后台线程保存顺序，`ACTION_DRAG_ENDED` 兜底幂等调用；`saveEntryOrder()` 在 `Thread` 中调 `VaultStore.reorder`（加密+fsync 不阻塞主线程）。
- **`EntryEditActivity`**（`EXTRA_ENTRY_ID` / `EXTRA_PREFILL_URI`）：
  - 编辑已有条目：标题「编辑验证码」；只显示「名称」「账户」两个输入框（`advanced_fields` 整块 `GONE`，含密钥 + 高级设置）；底部「导出」(`ButtonTonal`)、「删除」(`ButtonDanger`)；顶栏右侧「保存」文字按钮（`ButtonText`，键盘不遮挡）。
  - 手动添加（均无）：标题「手动添加」；显示名称、账户、密钥（`secret_edit`，monospace，自动大写）+「高级设置」折叠行（`advanced_toggle` + `advanced_arrow`，点击展开/收起 `advanced_section`）：算法（SHA1/SHA256/SHA512）、位数（6/8）、周期（秒）；隐藏导出/删除。
  - 扫码确认（`EXTRA_PREFILL_URI`）：标题「确认添加」，按 URI 预填全部字段（模式同手动添加）。
  - 输入框无 hint（`form_*_hint` 已删）、无底部说明文案（`form_note` 已删）。
  - 保存成功（add/update）→ 立即 toast「已保存」并 `finish()`（不等待写盘）；删除成功 → 立即 toast「已删除」并 `finish()`；重复/校验失败有 toast；编辑已有条目只读名称/账户并沿用原密钥/算法/位数/周期（不校验隐藏字段）；手动添加/确认添加时周期为空、非数字或超出 1–300 均 toast「周期必须在 1–300 秒之间」，不再静默回退 30；`saving` 标志防重复点击。`VaultStore` 写操作立即更新内存缓存，加密 + fsync 由内部单线程队列异步执行，写盘失败在主线程 toast「保存失败」。
  - 键盘：root insets 监听设置 `padding`，底部取 `max(bars.bottom, ime.bottom)`（判断**四个方向** padding 是否变化再 `setPadding`，勿只判断 bottom，否则 gesture nav 下 top padding 不生效）；IME 弹出时 `view.post { currentFocus.requestRectangleOnScreen(...) }` 把聚焦输入框滚到键盘上方。
- **`TextImportActivity`**：FAB 菜单「文本导入」打开的二级页；toolbar 返回 + 标题「文本导入」；白色卡片内多行输入框 `text_input`（hint「粘贴 otpauth 链接，每行一个」）+ `ButtonFilled`「导入」（`import_button`）；不自动读取剪贴板，由用户自行粘贴/输入；点「导入」用 `OtpauthUri.parseLines` 解析：空文本 toast「请粘贴或输入文本」；全部解析失败时弹 `TextDialog` 展示强类型错误（每条「第 N 行：错误」+ 原始行文本），不再 toast；无失败行时，1 条跳 `EntryEditActivity` 确认页，多条弹 `ConfirmDialog`（「总共检测到 N 个账号，是否导入」/「取消」「导入」）；有成功有失败时弹 `ConfirmDialog`（「总共检测到 N 个账号，M 行解析失败，是否导入」，附中性按钮「查看解析失败的文本」→ `TextDialog` 同样展示失败行），确认「导入」后单条跳确认页、多条 `VaultStore.addAll` 批量导入并 toast 结果；导入有新增后 `finish()` 回主页；insets 监听含 IME（同 `EntryEditActivity`）。
- **`ExportQrActivity`**（`EXTRA_MODE=single|all`、`EXTRA_ENTRY_ID`；`onSaveInstanceState` 保存当前 index）：白色圆角卡片内二维码 + 名称 + 页码 + `ButtonTonal`「复制文本」（复制当前条目的 otpauth URI 到剪贴板，toast「已复制文本」）+ `ButtonFilled`「下一个/完成」（最后一项显示「完成」）；`MODE_ALL` 顺序与主页列表一致；不再自动复制全部文本（已拆到「导出到剪贴板」）；点击二维码（`qr_card`）切换窗口最高亮度（`screenBrightness = BRIGHTNESS_OVERRIDE_FULL`），再次点击还原为系统亮度（`BRIGHTNESS_OVERRIDE_NONE`），`bright` 状态随 `onSaveInstanceState` 保存；截屏由全局 `blockScreenshots` 控制；`onResume` 里 `decorView.post { if (!AuthGate.isExportSessionValid(this)) { toast 已失效; finish() } }`（未设置安全锁屏时直接允许）；读取数据失败只 toast「无法读取数据」并退出，`MODE_ALL` 无条目 toast「还没有验证码」、单项条目不存在 toast「条目不存在」；「复制文本」剪贴板不可用/异常 toast 原因。
- **`SettingsActivity`**：每个设置项单独一张卡片（不合并）：第一张「主题」入口行（`theme_row`，副标题 `theme_summary` 显示当前选择，`onResume` 刷新）→ 弹窗 `ThemeDialog`；「打开应用时验证身份」`Switch`；「禁止截屏」`Switch`；「导入导出」行 → `ImportExportActivity`；「关于」行 → `AboutActivity`（后两行带 `ic_chevron`）；`onActivityResult` 调 `AuthGate.onActivityResult`。
- **主题弹窗 `ThemeDialog`**（`dialog_theme.xml` + `Theme.TotpVault.Dialog`）：标题「主题」+ `RadioGroup`「跟随系统」「浅色模式」「深色模式」+「取消」；打开时按 `Prefs.themeMode` 回显选中项，点击选项立即保存 `Prefs.theme_mode`、关闭弹窗并调 `ThemeController.apply(activity)`（由系统重建 Activity 应用新主题；点已选项仅关闭）。
- **`ImportExportActivity`**：设置里的「导入导出」二级页；导出分组「二维码导出」「导出到剪贴板」「导出到文件」，导入分组「从文件导入」。二维码导出启动 `ExportQrActivity`（`MODE_ALL`），导出到剪贴板复制全部明文，导出到文件启动 `ExportFileActivity`，三者均先经 `AuthGate.authenticateForExport`（有安全锁屏时验证，无安全锁屏时直接导出）；从文件导入使用 `ACTION_OPEN_DOCUMENT`，读取上限 10 MiB，解析 `ExportFileCodec`，加密文件弹 `PasswordDialog`，解密后交给 `ImportFlow`；`onActivityResult` 同时处理 `REQ_OPEN_FILE` 和 `AuthGate.onActivityResult`；三个导出入口在无验证码、读取失败、身份验证取消时统一 toast，从文件导入的空内容/解密失败提示也统一为 toast，密码错误仍保留 `PasswordDialog` 内联错误。
- **`ExportFileActivity`**：单页导出到文件；默认密码加密，支持「明文导出（不推荐）」复选框；密码校验用 `PasswordRules`（两个输入框失焦与点击导出时都校验）；`ACTION_CREATE_DOCUMENT` 选择位置后后台写文件；后台加密/写入期间禁用按钮，成功后清空密码并 `finish()`；密码字段 `saveEnabled=false`，不进入实例状态；从 SAF 返回后处理 `skipAuthCheckOnce`，取消时重新受 `AuthGate.isExportSessionValid(this)` 约束（无安全锁屏时直接允许）。
- **`AboutActivity`**：应用图标（`ic_launcher`）+ `app_name` + 版本（`PackageManager`，`版本 %1$s`）+ 入口行「检查更新」（副标题「选择 GitHub 或 Gitee 打开对应页面查看最新版本」）→ 弹窗 `UpdateSourceDialog`（`dialog_update_source.xml`：标题「检查更新」+ 单选项「GitHub」「Gitee」+「取消」，点选后关闭弹窗并用默认浏览器打开对应页面：GitHub 为发行版页 `https://github.com/zcteo/totp-vault/releases`，Gitee 为仓库首页 `https://gitee.com/zcteo/totp-vault`）；先探测默认浏览器（用 `http://example.com` 的 `resolveActivity` / `queryIntentActivities`，manifest 用 `<queries>` 声明 http VIEW 查询）并用 `setPackage` 显式指定浏览器打开，避免 github.com 链接被 GitHub App 的 App Link 拦截；探测不到时回退系统默认处理，无浏览器 toast「无法打开浏览器」。应用本身不联网、不加 `INTERNET` 权限。+「导出前验证身份」说明卡片（说明有安全锁屏时导出前需验证、无安全锁屏时直接允许） +「数据安全」说明卡片。
- **确认弹窗 `ConfirmDialog`**（`dialog_confirm.xml` + `Theme.TotpVault.Dialog`）：应用风格白卡弹窗（文案 + 可选中性文字按钮 `dialog_neutral` +「取消」+ 确认按钮；`destructive=true` 时用 `bg_button_danger` 红色），点外部/返回可取消；用于文本导入的批量确认/部分解析失败确认（「总共检测到 N 个账号，是否导入」/「总共检测到 N 个账号，M 行解析失败，是否导入」+「查看解析失败的文本」，确认按钮「导入」）和删除确认（「删除后无法恢复，确定要删除吗？」，确认按钮红色「删除」）。
- **文本弹窗 `TextDialog`**（`dialog_text.xml` + `Theme.TotpVault.Dialog`）：应用风格白卡弹窗，可选中/可滚动文本 +「关闭」；用于查看解析失败的文本。
- **`ScanActivity`**：黑色预览 + 居中取景框（`bg_scan_frame`）+ 顶部白色返回箭头与标题 + 底部提示；进入页面无相机权限时自动 `requestPermissions` 弹系统权限请求，被拒绝后才显示浅色引导页（圆底锁图标 + 「相机权限已被拒绝」；可再询问时按钮「授予相机权限」，永久拒绝时按钮「前往设置」）；`permissionDenied` / `permanentlyDenied` 随 `onSaveInstanceState` 保存；检测到多个 otpauth 码时冻结画面并显示 `QrOverlayView` 选择遮罩（变暗 + 二维码中心圆形箭头 + 顶部「取消」+ 底部提示），点箭头跳 `EntryEditActivity` 确认。
- **桌面图标**：`drawable/ic_launcher.xml` 为 adaptive-icon，白色背景 + 锁形主体图标。没有 monochrome 层（`ic_launcher_foreground.xml` 已删除），开启主题图标时保持原彩色图标。

### 代码结构

| 文件 | 职责 |
| --- | --- |
| `MainActivity.kt` | 主页列表、倒计时刷新、验证码复制、FAB 菜单、从图片选择、长按拖动排序（动画/占位/保存顺序）、主页验证锁屏 |
| `ScanActivity.kt` | Camera2 预览 + ZXing 解码 otpauth 二维码（多码时冻结画面、覆盖选择遮罩）→ 跳确认添加页 |
| `EntryEditActivity.kt` | 条目编辑（仅名称/账户）、删除、手动添加/扫码确认添加（高级设置折叠）、IME insets |
| `TextImportActivity.kt` | 文本导入二级页（多行输入框 → 复用 `ImportFlow`） |
| `ExportQrActivity.kt` | 单项与全部导出二维码页（「下一个」流程、复制当前 otpauth 文本；不再自动复制全部文本） |
| `SettingsActivity.kt` | 主题入口、两个开关（打开验证/禁止截屏）、导入导出入口、关于入口 |
| `ThemeDialog.kt` | 主题选择弹窗（跟随系统 / 浅色模式 / 深色模式单选，立即生效） |
| `AboutActivity.kt` | 应用名/版本、检查更新（弹窗选 GitHub/Gitee 后浏览器跳转）、导出验证说明、数据安全说明 |
| `UpdateSourceDialog.kt` | 检查更新来源选择弹窗（GitHub / Gitee） |
| `ImportExportActivity.kt` | 导入导出二级页（二维码/剪贴板/文件导出、从文件导入） |
| `ExportFileActivity.kt` | 导出到文件单页（双密码框、明文导出复选框、SAF 写入） |
| `ExportFileCodec.kt` | 文件 JSON 编解码、PBKDF2、AES-256-GCM、版本与字段校验 |
| `PasswordRules.kt` | 导出/导入文件密码字符与长度规则 |
| `PasswordVisibility.kt` | 密码框显示/隐藏切换（眼睛图标） |
| `PlaintextExportDialog.kt` | 明文导出安全提醒弹窗（5 秒倒计时确认） |
| `ImportFlow.kt` | 文本导入与文件导入共用流程（解析失败、确认、批量导入、去重） |
| `PasswordDialog.kt` | 加密文件导入密码弹窗 |
| `ConfirmDialog.kt` | 应用风格确认弹窗（批量导入/删除确认） |
| `TextDialog.kt` | 应用风格文本弹窗（查看解析失败的文本） |
| `ScreenPolicy.kt` | 按 `Prefs.blockScreenshots` 统一给 Activity 加/去 `FLAG_SECURE` |
| `TotpApp.kt` | Application：统计 App 前后台（驱动 AuthGate 60 秒宽限）、统一应用 ScreenPolicy |
| `TotpGenerator.kt` / `Base32.kt` / `OtpauthUri.kt` / `TotpEntry.kt` | TOTP 算法、Base32、otpauth URI 编解码、条目模型 |
| `MasterKey.kt` / `VaultStore.kt` | AndroidKeyStore 主 key、AES-GCM 加密存储、重复判定、`reorder` |
| `AuthGate.kt` | 生物识别 / 锁屏密码验证、导出无锁屏放行与 60 秒前后台宽限 |
| `QrCodec.kt` | ZXing 二维码生成、Y 平面单码/多码解码、Bitmap 解码 |
| `QrOverlayView.kt` | 扫码页多码选择遮罩（变暗、二维码中心圆形箭头、取消、底部提示） |
| `CountdownRingView.kt` | 条目倒计时环（细环 + 中心数字 + 顺时针收） |
| `Prefs.kt` | `require_auth_on_open`、`block_screenshots`、`theme_mode` |
| `AppText.kt` | `LocalizedException`（资源 ID 异常）与 `displayMessage(context)` 文案解析扩展 |
| `ThemeController.kt` | 按 `Prefs.themeMode` 调 `UiModeManager.setApplicationNightMode` 切换应用夜间模式 |
| `app/src/test/.../TotpTest.kt` | RFC 6238 向量、Base32、otpauth 往返、多行文本与错误类型单元测试（13 个） |
| `app/src/test/.../QrCodecTest.kt` | 多码 luma 解码单元测试（3 个） |
| `app/src/test/.../ExportFileCodecTest.kt` | 文件格式、密码规则、PBKDF2 向量、加密往返、篡改/非法字段单元测试（6 个） |

## 维护注意

- `AuthGate.GRACE_MS = 60_000L`（退后台超 60 秒需重新验证；App 内切换页面不重复验证）；`TotpApp` 统计前后台并统一调 `ScreenPolicy.apply(activity)`。
- 平台 `BiometricManager` 没有 `getInstance`，用 `context.getSystemService(BiometricManager::class.java)`；manifest 需 `USE_BIOMETRIC`。
- `EntryEditActivity` 的 insets 监听需判断**四个方向** padding 是否变化（只判断 bottom 会导致手势导航下 top padding 不生效、toolbar 压状态栏）；IME 出现时 bottom = `max(bars.bottom, ime.bottom)` 并 `requestRectangleOnScreen`。
- `VaultStore` 的写操作（`add/update/delete/reorder`）立即更新内存 `cache` 并返回，AES 加密 + `fd.sync()` + rename 写盘由内部 `writeExecutor`（`Executors.newSingleThreadExecutor()`）串行异步执行，写盘失败在主线程 toast「保存失败」；调用方可在主线程直接调用，点保存后立即 toast 并返回，无停顿。首次 `entries()` 读盘解密仍是同步的（仅进程首次加载）。
- 验证码 `TextView` 宽度在 `bindCode` 中按位数固定（6/8 位分别固定），改字号/字体后需复测圆环是否仍对齐。
- 排序：拖动状态用 `dragPosition`（-1 表示未拖动）标记；拖影用自定义 `DragShadow`（`renderCardBitmap` 预渲染的正常卡片位图，不依赖 view 当前状态），`startEntryDrag` 在 `startDragAndDrop` 之后立即把原位绑定成占位卡；`bindEntryView` 内用 `view.tag == TAG_PLACEHOLDER` 仅在状态变化时 `setBackgroundResource`；`finishEntryDrag` 不调用 `notifyDataSetChanged`（直接重绑可见 child）；`saveEntryOrder` 在 `Thread` 中调 `VaultStore.reorder`。长按入口是 card 与 codeView 的 `OnLongClickListener`（返回 true 消费，不触发点击），直接调 `startEntryDrag`。
- 首页列表项点击与涟漪：`entry_card` 自身 `clickable` 并绑定点击（不用 `ListView.setOnItemClickListener`），`ListView` 的 `listSelector` 设为 `@android:color/transparent`（否则默认 selector 会画出矩形阴影）；长按（card 与 codeView 都设 `OnLongClickListener`）直接调 `startEntryDrag` 开始拖动并返回 true。
- `block_screenshots` 默认 true；「截图验证」前需在设置里关闭，测完恢复。
- 图标 `ic_launcher.xml`：无 monochrome。
- 文件加密版本 1 的算法参数固定在 `ExportFileCodec`（`PBKDF2WithHmacSHA256` 600000 次 / `AES-256-GCM`），文件里不写 `cipher`、`kdf`、`iterations`；升级参数必须提升 `version` 并保留旧版本解析；AAD 使用内置常量 + salt/iv。
- 导出密码只允许 ASCII `0x21..0x7E`、至少 8 位、不 trim/归一化；忘记无法恢复；密码字段 `saveEnabled=false`，禁止进入 `onSaveInstanceState`；`ExportFileActivity` 从 SAF 返回成功时允许完成本次导出，取消/失败后恢复 `AuthGate` 过期检查。
- 文件导入和文本导入共用 `ImportFlow`；改导入确认、失败行展示或去重逻辑只改这里。
- 主题：`ThemeController.apply` 依赖 API 31 的 `UiModeManager.setApplicationNightMode`（minSdk 31，无需版本判断）；切换主题由系统重建 Activity，不要给 Activity 声明 `configChanges="uiMode"`。新增颜色需同时加到 `values/colors.xml` 与 `values-night/colors.xml`；不要在布局或代码里硬编码主题色（扫码页固定黑底白字、二维码固定黑白除外）。
- 文案：只把要展示给用户的文案放进 `values/strings.xml`（便于后续多语言）；不展示的内部诊断消息、默认数值等保留在代码中。纯逻辑层（`OtpauthUri`、`TotpEntry`、`VaultStore` 等）无 Context，抛 `LocalizedException(资源 id, 参数列表, cause)`；UI 层统一用 `Throwable.displayMessage(context)` 取当前语言文案（`ParseException` 取 `error.detailRes/detailArgs`）。`ParseError` 用 `detailRes`/`detailArgs` 携带资源，`OtpauthUri.ParseException` 不带 message；`TotpEntry.displayName` 空名返回空串，由调用方用 `R.string.unnamed_entry` 兜底。协议/格式常量（算法 ID、JSON 字段、otpauth URI 等）与内部断言消息不属于文案，保留在代码中。
- 没有 git 仓库时 `versionName` 的 commit 段为 `unknown`（`app/build.gradle.kts` 的 `gitShortCommitId` 回退）。

## 待验证

- 真机全流程回归：
  1. 扫码标准 otpauth 二维码 → 「确认添加」页 → 保存后验证码与参照工具一致；无名称二维码（label 无冒号）时 Account 预填账户栏、名称为空（若 label 与 issuer 相同则账户留空）；
  2. 从图片选择（相册中 TOTP 二维码截图）识别添加；手动添加（Base32 小写/带空格/带 `=`）与「高级设置」展开后改算法/位数/周期；
  3. 编辑（仅名称/账户可改，密钥/算法/位数/周期隐藏且保存后保持原值）、删除（确认弹窗为应用风格弹窗，确认按钮红色）、重复提示；
  4. 单项导出：弹出 BiometricPrompt（或锁屏凭证页），通过后显示二维码；取消/失败不显示；再次导出需重新验证；
  5. 二维码导出：验证一次 → 第 1 条 → 「下一个」逐条到「完成」；导出页返回后重进需重新验证；
  6. 「打开应用时验证身份」：冷启动验证、退后台 <60 秒不验证、>60 秒验证；关闭后不验证；导出页退后台 >60 秒回来会退出；
  7. 设备未设置锁屏时：单项二维码、全部二维码、导出到剪贴板、导出到文件均直接允许导出，无提示；导出页退后台回来不退出；设置页「打开应用时验证身份」开关不能开启；另有安全锁屏的设备导出仍需验证；
  8. 「禁止截屏」开/关切换立即生效；开启时导出页等无法截屏、最近任务不显示内容；
  9. 杀掉进程重启后数据仍在（AndroidKeyStore 主 key 正常解密）；
  10. StrongBox 设备确认主 key 生成在 StrongBox，不支持时回退 TEE；`adb shell dumpsys keystore` 可辅助确认；
  11. 旋转屏幕（导出页 index 保持、编辑页内容）；
  12. 导出页「复制文本」：剪贴板为当前条目的 otpauth URI（与二维码内容一致），toast「已复制文本」；二维码导出翻页后复制内容随当前条目变化；「导出到剪贴板」：剪贴板为全部条目的 otpauth URI（每行一个、顺序与主页一致），弹窗提示「已复制 N 条文本」；二维码导出页不再自动复制全部文本。
  13. 导出页点击二维码：屏幕亮度切到最高，再点一次恢复系统亮度；旋转屏幕后亮度状态保持；
  14. 首页无条目时显示空态（二维码图标 +「还没有账户」+ 说明）；条目卡片三行显示（名称 / 账户 / 验证码 + 圆环）；
  15. 首次进入扫码页自动弹相机权限请求；拒绝后显示「相机权限已被拒绝」（可再询问时「授予相机权限」，永久拒绝时「前往设置」）；
  16. 相机画面内有 2 个以上 otpauth 二维码：画面冻结变暗、每个码中心出现圆形箭头；点箭头进对应确认页；点「取消」/空白处恢复预览且 2 秒内不再弹；只有 1 个码时仍自动跳转。
  17. FAB 菜单「文本导入」：打开二级页显示多行输入框（硬换行处有间距、自动换行无额外间距）；输入单条 otpauth 链接点「导入」跳「确认添加」页并预填；输入多行 otpauth 文本（每行一个，与导出到剪贴板文本一致）时弹确认弹窗「总共检测到 N 个账号，是否导入」（按钮「取消」/「导入」），确认后批量导入（重复项跳过并提示）并回到主页、取消不导入；混合有效/无效行时弹窗提示「总共检测到 N 个账号，M 行解析失败，是否导入」，弹窗内提供「查看解析失败的文本」按钮（点击弹窗显示失败行及错误原因，可选中，关闭后回到确认弹窗）；全部解析失败时弹窗显示「第 N 行：错误」+ 原文（不 toast）；空文本仍有 toast；键盘弹出时输入框不被遮挡。
  18. 编辑/添加点「保存」后立即 toast 并回到首页（无停顿）；连续快速点保存不会重复添加；保存后杀掉进程重启，修改仍在（异步写盘已落盘）。
  19. 导出到文件（加密）：验证身份 → 单页默认两个密码框 → 输入匹配的 ASCII 可见密码（至少 8 位）→ 选择文件位置 → 成功 toast；再次选择文件并用同样密码可导入；密码错误/文件被篡改统一提示「密码错误或文件已损坏」。
  20. 导出到文件（明文）：勾选「明文导出（不推荐）」后两个密码框清空且不可输入，安全提醒此时才出现，按钮变为「导出明文文件」；取消勾选后密码框恢复空白可输入；明文文件可被「从文件导入」直接读取，不需要密码。
  21. 密码校验：空格、Tab、换行、中文、全角符号、emoji、不可见字符被拒绝；长度不足 8 位、两次输入不一致被拒绝；提示忘记密码无法恢复。
  22. 从文件导入：明文文件直接进入导入确认；加密文件弹密码框；单条跳确认添加，多条弹确认框后批量导入（重复跳过、只追加不覆盖）；解析失败行可查看；超过 10 MiB 提示文件过大；取消文件选择器不产生文件/导入。
  23. 暗色模式：设置第一个入口「主题」（副标题显示当前选择）弹出主题弹窗，选择「跟随系统 / 浅色模式 / 深色模式」立即生效（Activity 重建），设置页副标题同步更新；点击「取消」不改主题；
  24. 关于页：「检查更新」弹窗选择 GitHub / Gitee 后，用默认浏览器打开 GitHub 发行版页 / Gitee 仓库首页（不被 GitHub App Link 拦截、不弹 GitHub 应用确认；点「取消」不跳转）；应用不申请 `INTERNET` 权限；无浏览器时提示「无法打开浏览器」。跟随系统时切换系统深色开关，应用跟随；冷启动与重启进程后保持选择；各页面（主页列表/空态/锁定页/FAB 菜单/编辑页/文本导入/导出二维码/导入导出/导出文件/关于/设置/各类弹窗）在深色模式下文字与卡片可读、无白块；二维码扫描页保持黑底白字且二维码可识别。
