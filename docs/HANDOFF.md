# 开发交接

开发规则、约束见 [AGENTS.md](../AGENTS.md)。本文维护功能概览、架构与实现细节、维护注意与待验证项。

## 功能概览

- 应用 `totp-vault`（应用名「身份验证器」）当前实现：
  - 添加：扫码（Camera2 + ZXing core，识别后跳「确认添加」页保存）、从图片选择（`ACTION_GET_CONTENT` + `QrCodec.decodeBitmap`，直接保存并 toast「已添加：…」）、文本导入（FAB 菜单「文本导入」打开二级页 `TextImportActivity`，输入框粘贴文本：单条 `otpauth://` 链接跳「确认添加」页；多行文本（每行一个，与全部导出文本格式一致）弹「总共检测到 N 个账号，是否导入」确认框后批量导入，重复项跳过；有无法解析的行时提供「查看解析失败的文本」按钮）、手动输入（名称/账户/密钥 + 「高级设置」折叠：算法/位数/周期）；
  - 主页：白卡（无阴影）三行布局——第一行名称、第二行账户、第三行验证码 + `CountdownRingView`（细环、中心数字、顺时针收）+ 右侧 chevron；点击验证码复制（toast「已复制验证码」）；点击卡片进编辑；
  - 编辑：已有条目只显示名称/账户（`advanced_fields` 隐藏），可导出二维码（需验证）、删除；保存 toast「已保存」、删除 toast「已删除」；无输入框 hint、无底部说明文案；
  - 排序：长按条目直接拖动 → `startDragAndDrop`，越过目标 30%（`DRAG_SWAP_RATIO=0.3`）换位，`while` 连跨，160ms 换位动画；长按拖起后原位立即显示虚线占位卡（`bg_card_placeholder`），拖影用拖动开始前的正常卡片位图（自定义 `DragShadowBuilder`，拖影不会变成占位样式），松手 `ACTION_DROP` 立即恢复 + 后台线程保存顺序（`VaultStore.reorder`）；
  - 导出：设置 →「全部导出」→ 验证后逐条（「下一个」/「完成」）；二维码下方「复制文本」按钮复制当前条目的 otpauth 文本，进入全部导出页时自动复制全部条目的 otpauth 文本（每行一个）到剪贴板；点击二维码切换最高亮度、再点还原；截屏由全局「禁止截屏」开关控制；
  - 设置：开关「打开应用时验证身份」「禁止截屏」（默认开，`ScreenPolicy` 统一加 `FLAG_SECURE`）+ 行「全部导出」「关于」（`AboutActivity`：版本 + 导出验证/数据安全说明）；
  - 打开主页验证：冷启动或退到后台 > 60 秒回前台时验证（`TotpApp` 前景/背景计数 + `AuthGate.requiresAuth`）；
  - AndroidKeyStore 主 key（StrongBox 优先）+ AES-256-GCM 存储（`vault.bin`，JSON 结构 id/issuer/account/secret/algorithm/digits/period）；
  - 桌面图标：白底 + 锁形主体图标（顶弧 + 心形锁形 + 渐变圆叠层）；无 monochrome 层（`ic_launcher_foreground.xml` 已删）；
  - 验证码字体：系统 `roboto-flex`（设备无该字族时回退默认 sans-serif）；不内置字体文件。

## 架构与实现细节

### TOTP 与 otpauth

- `TotpGenerator`：RFC 6238（HmacSHA1/256/512 + 动态截断），`digits` 6..8，`period` 1..300；`remainingSeconds` 返回 1..period；`formatForDisplay` 把 6/8 位码分成两段（`123 456` / `1234 5678`）。
- `OtpauthUri.build`：`otpauth://totp/{issuer}:{account}?secret=..[&issuer=..][&algorithm=..][&digits=..][&period=..]`，issuer/account 完整百分号编码，secret 大写无填充；issuer 为空时不带 `issuer` 参数；algorithm=SHA1、digits=6、period=30 为默认值时不写入 query（解析端缺省即默认值）。
- `OtpauthUri.parse`：只接受 `otpauth://totp/...`；解析失败抛出 `ParseException`，携带强类型的 `ParseError`（`NotOtpauth`、`UnsupportedType`、`MissingSecret`、`InvalidSecret`、`UnsupportedAlgorithm`、`InvalidDigits`、`InvalidPeriod`、`OutOfRange`、`InvalidEncoding` 等，`detail` 为展示文案，`message` 与之一致）；label 形如 `issuer:account` 时冒号前为 issuer、后为 account，query 的 `issuer` 参数优先于 label 前缀；label 无冒号时整段视为 account（`?` 前的内容默认填入「账户」栏，名称留空），但若与 query 的 `issuer` 相同（忽略大小写）则账户留空；缺省 algorithm=SHA1、digits=6、period=30。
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
- `Prefs`（SharedPreferences `totp_vault_prefs`）：`require_auth_on_open`（默认 false）、`block_screenshots`（默认 true）。

### 身份验证与截屏

- `AuthGate`：优先平台 `BiometricPrompt`（`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`，`setConfirmationRequired(false)`）；`activity.getSystemService(BiometricManager::class.java)?.canAuthenticate(...) == BIOMETRIC_SUCCESS` 才走 Prompt，否则回退 `KeyguardManager.createConfirmDeviceCredentialIntent` + `startActivityForResult`，各 Activity 的 `onActivityResult` 必须调用 `AuthGate.onActivityResult(requestCode, resultCode)`。
- 设备未设置安全锁屏（`KeyguardManager.isDeviceSecure == false`）→ 回调取消并提示设置锁屏，不绕过。
- `AuthGate` 记录 `verifiedAt` 与 App 前后台时间（`TotpApp` 通过 `ActivityLifecycleCallbacks` 统计 resumed Activity 数：从 0 变 1 调 `onAppForeground()`，从 1 变 0 调 `onAppBackground()`）；`GRACE_MS = 60_000L`；`requiresAuth()` = 未验证过，或退后台超过 60 秒且期间未重新验证。
- 验证时机：单项导出每次必须验证；全部导出开始时验证一次（导出页 `onResume` 后若 `AuthGate.isVerified()` 已失效则 `finish()`）；主页在 `Prefs.requireAuthOnOpen == true` 且 `AuthGate.requiresAuth()` 为 true 时显示锁定页并验证（冷启动必然验证；退到后台超过 60 秒再回来也会重新验证，一直在 App 内不重复验证）。
- 「打开应用时验证身份」开关默认关闭；无安全锁屏时不允许开启。
- **禁止截屏**：由 `Prefs.blockScreenshots`（默认 true）控制全 App；`ScreenPolicy.apply(activity)` 在 `TotpApp` 的 `onActivityCreated` / `onActivityResumed` 中统一加/去 `FLAG_SECURE`；`SettingsActivity` 切换开关时立即对自身 `ScreenPolicy.apply(this)`。导出页不再单独固定 `FLAG_SECURE`。
- 导出/扫码流程不写任何日志或文件。

### 二维码

- 生成：`QrCodec.encode(text, sizePx)`，ZXing `QRCodeWriter`，纠错级别 M，`MARGIN=4`，固定黑白（不随主题变化）。
- 解码：`QrCodec.decodeMultiLuma(luma, w, h)`（相机 Y 平面，`QRCodeMultiReader.decodeMultiple`，返回文本 + 中心坐标 luma 坐标，支持单码/多码）、`QrCodec.decodeLuma(luma, w, h)`（单码 `MultiFormatReader`，保留）与 `QrCodec.decodeBitmap(bitmap)`（相册图片，`RGBLuminanceSource`）；`PlanarYUVLuminanceSource` + `HybridBinarizer`（`TRY_HARDER`）。
- `ScanActivity`：Camera2 `ImageReader`（`YUV_420_888`）取 Y 平面，每 150ms 用 `decodeMultiLuma` 解码一帧：只检测到 1 个 `otpauth://` 码时自动带 `EXTRA_PREFILL_URI` 跳 `EntryEditActivity` 确认编辑页（标题「确认添加」，预填名称/账户/密钥/算法/位数/周期），用户点保存后才写入；检测到 ≥2 个 `otpauth://` 码时进入多码选择态：`selectionMode=true` 并 `closeCamera()` 冻结当前预览画面、停止后续解码，覆盖 `QrOverlayView`（画面变暗 + 每个码中心画可点击圆形箭头 + 顶部「取消」+ 底部「扫描到多个二维码，请选择一个打开」），点箭头用对应 URI 跳确认页；点「取消」或空白处隐藏遮罩、`startCamera()` 恢复预览，且 2 秒（`MULTI_SUPPRESS_MS`）内不再弹多码选择；luma 坐标经 `mapToView`（`previewRotation` 旋转 + cover 缩放裁剪）映射为 `TextureView` 屏幕坐标；非 otpauth 只提示一次“这不是 TOTP 二维码”。
- 「从图片选择」（主页 FAB 菜单）：`ACTION_GET_CONTENT` 选图 → 按需 `inSampleSize` 缩小 → `QrCodec.decodeBitmap` → 仅接受 `otpauth://totp/...` → 去重后直接保存并 toast「已添加：<名称>」。
- 相机输出尺寸选 `width*height <= 1280*960` 中最大者，否则取最小；预览用 `TextureView.setTransform`（`setRectToRect` + cover `postScale`）按显示比例等比缩放居中裁剪，避免与 TextureView 尺寸不一致时被拉伸变形（按 `SENSOR_ORIENTATION` 与屏幕旋转判断显示宽高是否交换）。

### 界面（Material 3 风格）

- 配色集中在 `values/colors.xml`（浅色背景、白色卡片、蓝色主色、验证码蓝、错误红、次要文字等）。
- **主页 `MainActivity`**：
  - toolbar：左侧标题「身份验证器」，右侧是设置按钮（`ic_settings`）；没有导出图标（导出入口在设置）。
  - 列表 `ListView`（`BaseAdapter`）item：白色圆角卡片（无阴影），右侧 `ic_chevron` 表示可点进二级页；第一行 = 名称（单行省略）；第二行 = 账户（单行省略）；第三行 = 验证码 `TextView`（`CodeText` 样式，`bindCode` 中按位数固定宽度让圆环横向位置稳定）+ `CountdownRingView`（细环，剩余 ≤20% 变 `failure` 色，环中心显示剩余秒数，**顺时针收**）。
  - 点击**验证码** → 复制当前验证码到剪贴板 + toast「已复制验证码」；点击卡片其它区域 → `EntryEditActivity`（点击挂在 `entry_card` 的 `OnClickListener` 上，不用 `ListView.setOnItemClickListener`）；`ListView` 的 `listSelector` 设为透明，按压/长按的涟漪由卡片 `bg_card_clickable` 承担，不出现矩形阴影；长按卡片/验证码直接开始拖动排序（`OnLongClickListener` 调 `startEntryDrag` 并返回 true，不触发点击）。
  - 每 250ms 刷新可见子项的码与倒计时（`refreshCountdowns → bindCode`）。
  - 右下角 FAB（`ic_add`）→ 展开式 FAB 菜单（参考 Aegis `FabMenuHelper`）：全屏遮罩 `fab_menu_scrim` + FAB 上方 `fab_menu_container` 竖排四个白色胶囊按钮（`bg_fab_menu_item.xml`）：「扫描二维码」(`ic_qr_code`)、「选择图片」(`ic_photo`)、「文本导入」(`ic_text_import`)、「手动输入」(`ic_edit`)；FAB 旋转 45° 成 ×；菜单项从下往上错峰弹入，关闭反向；再点 FAB / 遮罩 / 返回键关闭（API 33+ `OnBackInvokedCallback`，`onBackPressed` 兼容）；`onPause`、锁定页出现时自动关闭。
  - 空态：浅蓝圆底二维码图标（`ic_qr_code`）+ 「还没有账户」+ 说明（无按钮）；`empty_view` 底部留白补偿 toolbar 高度并略高于整屏中心，使空态视觉居中；`ListView` 底部留白避让 FAB。
  - **排序（长按拖动）**：长按列表项（卡片或验证码）→ `OnLongClickListener` 调 `startEntryDrag`（先用 `renderCardBitmap` 抓正常卡片位图 + 自定义 `DragShadow` 做拖影，再 `View.startDragAndDrop`）直接开始拖动；`handleEntryDrag`：`ACTION_DRAG_LOCATION` 中越过目标条目 30%（`DRAG_SWAP_RATIO=0.3f`；向上拖为 70%）就交换，`while` 循环支持快速跨多行，靠近边缘 `scrollListBy` 自动滚动；`moveEntry` 交换数据 + `bindEntryView` 两个可见 child + `translationY` 换位动画；`bindEntryView` 中 `position == dragPosition` 时把卡片换成占位样式（`bg_card_placeholder`，内容与箭头 `INVISIBLE`，用 `view.tag=TAG_PLACEHOLDER` 只在状态变化时切换背景）；`startEntryDrag` 在 `startDragAndDrop` 之后立即 `bindEntryView(view, position)` 把原位换成占位卡（拖影位图已提前生成，不受影响）；`ACTION_DROP`（松手瞬间）调 `finishEntryDrag()` 立即重绑可见 child 恢复占位（不再 `notifyDataSetChanged`）并在后台线程保存顺序，`ACTION_DRAG_ENDED` 兜底幂等调用；`saveEntryOrder()` 在 `Thread` 中调 `VaultStore.reorder`（加密+fsync 不阻塞主线程）。
- **`EntryEditActivity`**（`EXTRA_ENTRY_ID` / `EXTRA_PREFILL_URI`）：
  - 编辑已有条目：标题「编辑验证码」；只显示「名称」「账户」两个输入框（`advanced_fields` 整块 `GONE`，含密钥 + 高级设置）；底部「导出」(`ButtonTonal`)、「删除」(`ButtonDanger`)；顶栏右侧「保存」文字按钮（`ButtonText`，键盘不遮挡）。
  - 手动添加（均无）：标题「手动添加」；显示名称、账户、密钥（`secret_edit`，monospace，自动大写）+「高级设置」折叠行（`advanced_toggle` + `advanced_arrow`，点击展开/收起 `advanced_section`）：算法（SHA1/SHA256/SHA512）、位数（6/8）、周期（秒）；隐藏导出/删除。
  - 扫码确认（`EXTRA_PREFILL_URI`）：标题「确认添加」，按 URI 预填全部字段（模式同手动添加）。
  - 输入框无 hint（`form_*_hint` 已删）、无底部说明文案（`form_note` 已删）。
  - 保存成功（add/update）→ 立即 toast「已保存」并 `finish()`（不等待写盘）；删除成功 → 立即 toast「已删除」并 `finish()`；重复/校验失败有 toast；`saving` 标志防重复点击。`VaultStore` 写操作立即更新内存缓存，加密 + fsync 由内部单线程队列异步执行，写盘失败在主线程 toast「保存失败」。
  - 键盘：root insets 监听设置 `padding`，底部取 `max(bars.bottom, ime.bottom)`（判断**四个方向** padding 是否变化再 `setPadding`，勿只判断 bottom，否则 gesture nav 下 top padding 不生效）；IME 弹出时 `view.post { currentFocus.requestRectangleOnScreen(...) }` 把聚焦输入框滚到键盘上方。
- **`TextImportActivity`**：FAB 菜单「文本导入」打开的二级页；toolbar 返回 + 标题「文本导入」；白色卡片内多行输入框 `text_input`（hint「粘贴 otpauth 链接，每行一个」）+ `ButtonFilled`「导入」（`import_button`）；不自动读取剪贴板，由用户自行粘贴/输入；点「导入」用 `OtpauthUri.parseLines` 解析：空文本 toast「请粘贴或输入文本」；全部解析失败时弹 `TextDialog` 展示强类型错误（每条「第 N 行：错误」+ 原始行文本），不再 toast；无失败行时，1 条跳 `EntryEditActivity` 确认页，多条弹 `ConfirmDialog`（「总共检测到 N 个账号，是否导入」/「取消」「导入」）；有成功有失败时弹 `ConfirmDialog`（「总共检测到 N 个账号，M 行解析失败，是否导入」，附中性按钮「查看解析失败的文本」→ `TextDialog` 同样展示失败行），确认「导入」后单条跳确认页、多条 `VaultStore.addAll` 批量导入并 toast 结果；导入有新增后 `finish()` 回主页；insets 监听含 IME（同 `EntryEditActivity`）。
- **`ExportQrActivity`**（`EXTRA_MODE=single|all`、`EXTRA_ENTRY_ID`；`onSaveInstanceState` 保存当前 index）：白色圆角卡片内二维码 + 名称 + 页码 + `ButtonTonal`「复制文本」（复制当前条目的 otpauth URI 到剪贴板，toast「已复制文本」）+ `ButtonFilled`「下一个/完成」（最后一项显示「完成」）；全部导出顺序与主页列表一致；进入全部导出页时（`modeAll` 且 `savedInstanceState == null`）自动用 `OtpauthUri.buildLines` 把全部条目的 otpauth URI 每行一个复制到剪贴板并 toast「已复制 N 条文本」（旋转屏幕恢复不重复复制，页面不显示该按钮）；点击二维码（`qr_card`）切换窗口最高亮度（`screenBrightness = BRIGHTNESS_OVERRIDE_FULL`），再次点击还原为系统亮度（`BRIGHTNESS_OVERRIDE_NONE`），`bright` 状态随 `onSaveInstanceState` 保存；截屏由全局 `blockScreenshots` 控制；`onResume` 里 `decorView.post { if (!AuthGate.isVerified()) finish() }`。
- **`SettingsActivity`**：卡片一（两个 `Switch`）：「打开应用时验证身份」「禁止截屏」；卡片二（两行可点击，带 `ic_chevron`）：「全部导出」（空列表 toast「还没有验证码」，否则验证身份后启动 `ExportQrActivity` MODE_ALL）、「关于」→ `AboutActivity`；`onActivityResult` 调 `AuthGate.onActivityResult`。
- **`AboutActivity`**：应用图标（`ic_launcher`）+ `app_name` + 版本（`PackageManager`，`版本 %1$s`）+「导出始终需要验证身份」说明卡片 +「数据安全」说明卡片。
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
| `TextImportActivity.kt` | 文本导入二级页（多行输入框 → 单条跳确认添加 / 多条确认后批量导入；解析失败的行可查看） |
| `ExportQrActivity.kt` | 单项与全部导出二维码页（「下一个」流程、复制当前 otpauth 文本、进入全部导出页自动复制全部文本） |
| `SettingsActivity.kt` | 两个开关（打开验证/禁止截屏）、全部导出入口、关于入口 |
| `AboutActivity.kt` | 应用名/版本、导出验证说明、数据安全说明 |
| `ConfirmDialog.kt` | 应用风格确认弹窗（批量导入/删除确认） |
| `TextDialog.kt` | 应用风格文本弹窗（查看解析失败的文本） |
| `ScreenPolicy.kt` | 按 `Prefs.blockScreenshots` 统一给 Activity 加/去 `FLAG_SECURE` |
| `TotpApp.kt` | Application：统计 App 前后台（驱动 AuthGate 60 秒宽限）、统一应用 ScreenPolicy |
| `TotpGenerator.kt` / `Base32.kt` / `OtpauthUri.kt` / `TotpEntry.kt` | TOTP 算法、Base32、otpauth URI 编解码、条目模型 |
| `MasterKey.kt` / `VaultStore.kt` | AndroidKeyStore 主 key、AES-GCM 加密存储、重复判定、`reorder` |
| `AuthGate.kt` | 生物识别 / 锁屏密码验证与 60 秒前后台宽限 |
| `QrCodec.kt` | ZXing 二维码生成、Y 平面单码/多码解码、Bitmap 解码 |
| `QrOverlayView.kt` | 扫码页多码选择遮罩（变暗、二维码中心圆形箭头、取消、底部提示） |
| `CountdownRingView.kt` | 条目倒计时环（细环 + 中心数字 + 顺时针收） |
| `Prefs.kt` | `require_auth_on_open`、`block_screenshots` |
| `app/src/test/.../TotpTest.kt` | RFC 6238 向量、Base32、otpauth 往返、多行文本与错误类型单元测试（13 个） |
| `app/src/test/.../QrCodecTest.kt` | 多码 luma 解码单元测试（3 个） |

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
- 没有 git 仓库时 `versionName` 的 commit 段为 `unknown`（`app/build.gradle.kts` 的 `gitShortCommitId` 回退）。

## 待验证

- 真机全流程回归：
  1. 扫码标准 otpauth 二维码 → 「确认添加」页 → 保存后验证码与参照工具一致；无名称二维码（label 无冒号）时 Account 预填账户栏、名称为空（若 label 与 issuer 相同则账户留空）；
  2. 从图片选择（相册中 TOTP 二维码截图）识别添加；手动添加（Base32 小写/带空格/带 `=`）与「高级设置」展开后改算法/位数/周期；
  3. 编辑（仅名称/账户可改，密钥/算法/位数/周期隐藏且保存后保持原值）、删除（确认弹窗为应用风格弹窗，确认按钮红色）、重复提示；
  4. 单项导出：弹出 BiometricPrompt（或锁屏凭证页），通过后显示二维码；取消/失败不显示；再次导出需重新验证；
  5. 全部导出：验证一次 → 第 1 条 → 「下一个」逐条到「完成」；导出页返回后重进需重新验证；
  6. 「打开应用时验证身份」：冷启动验证、退后台 <60 秒不验证、>60 秒验证；关闭后不验证；导出页退后台 >60 秒回来会退出；
  7. 设备未设置锁屏时：导出被拒绝并提示；设置页开关不能开启；
  8. 「禁止截屏」开/关切换立即生效；开启时导出页等无法截屏、最近任务不显示内容；
  9. 杀掉进程重启后数据仍在（AndroidKeyStore 主 key 正常解密）；
  10. StrongBox 设备确认主 key 生成在 StrongBox，不支持时回退 TEE；`adb shell dumpsys keystore` 可辅助确认；
  11. 旋转屏幕（导出页 index 保持、编辑页内容）；
  12. 导出页「复制文本」：剪贴板为当前条目的 otpauth URI（与二维码内容一致），toast「已复制文本」；全部导出翻页后复制内容随当前条目变化；进入全部导出页：剪贴板自动为全部条目的 otpauth URI（每行一个、顺序与主页一致），toast「已复制 N 条文本」；旋转屏幕后不重复复制；单条导出页不自动复制；
  13. 导出页点击二维码：屏幕亮度切到最高，再点一次恢复系统亮度；旋转屏幕后亮度状态保持；
  14. 首页无条目时显示空态（二维码图标 +「还没有账户」+ 说明）；条目卡片三行显示（名称 / 账户 / 验证码 + 圆环）；
  15. 首次进入扫码页自动弹相机权限请求；拒绝后显示「相机权限已被拒绝」（可再询问时「授予相机权限」，永久拒绝时「前往设置」）；
  16. 相机画面内有 2 个以上 otpauth 二维码：画面冻结变暗、每个码中心出现圆形箭头；点箭头进对应确认页；点「取消」/空白处恢复预览且 2 秒内不再弹；只有 1 个码时仍自动跳转。
  17. FAB 菜单「文本导入」：打开二级页显示多行输入框（硬换行处有间距、自动换行无额外间距）；输入单条 otpauth 链接点「导入」跳「确认添加」页并预填；输入多行 otpauth 文本（每行一个，与全部导出文本一致）时弹确认弹窗「总共检测到 N 个账号，是否导入」（按钮「取消」/「导入」），确认后批量导入（重复项跳过并提示）并回到主页、取消不导入；混合有效/无效行时弹窗提示「总共检测到 N 个账号，M 行解析失败，是否导入」，弹窗内提供「查看解析失败的文本」按钮（点击弹窗显示失败行及错误原因，可选中，关闭后回到确认弹窗）；全部解析失败时弹窗显示「第 N 行：错误」+ 原文（不 toast）；空文本仍有 toast；键盘弹出时输入框不被遮挡。
  18. 编辑/添加点「保存」后立即 toast 并回到首页（无停顿）；连续快速点保存不会重复添加；保存后杀掉进程重启，修改仍在（异步写盘已落盘）。


