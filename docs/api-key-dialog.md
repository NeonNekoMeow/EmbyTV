# 设置页 API Key 输入弹窗还原（emby-input-dialog.html）

依据 `emby-input-dialog.html`（1920×1080 设计画布）重做设置页四个 Key 行（`sources/tmdb_key`、`sources/mdblist_key`、`sources/opensubtitles_key`、`sources/youtube_key`）共用的编辑弹窗。实现位于 `feature/settings/SettingsScreenUi.kt`（`ApiKeyEditorDialog` 及私有组件）、`ApiKeyDialogModels.kt`（纯逻辑）、`SettingsViewModel.kt` 与 `SettingsHtmlComponents.kt`（图标）。

## 1. 换算与布局

- 设计 px × 0.5 → dp/sp。弹窗宽 920→460dp、圆角 44→22dp、padding 52/56→26/28dp；背景使用不透明 `#26262B`（`0xFF26262B`，避免底层设置页文字透过底板产生重影）+ 0.5dp 白 10% 描边 + 阴影近似 `0 40px 90px`（elevation 30dp）。
- 标题 44/700→22sp/700 居中；说明 26/500→13sp/500、62% 白、行高 1.5、居中（`去哪申请`一句话）；输入行距说明 18dp、列间距 7dp。
- 输入框高 96→48dp、圆角 24→12dp、水平 padding 14dp、白 8% 底 + 1px 白 10% 内描边；等宽字体 28/500→14sp/500、字距 0.04em→0.56sp；占位符 30% 白（无衬线）。聚焦：底 14% 白 + 2dp 白外环 + scale 1.02 + 阴影；错误：红色内描边（1dp），聚焦错误时红内线 + 白外环同时保留。
- 眼睛按钮 96→48dp 圆形、白 10% 底、图标 32→16dp；默认遮蔽显示 `Eye`，明文时显示 `EyeOff`；焦点白底 `#F5F5F7`/`#101014` + scale 1.06 + 2dp 白 42% 外环 + 阴影。
- meta 行：固定最小高 15dp（始终占位，不推动按钮行）；左侧红色错误 11sp/500 + 11dp 警示图标；右侧计数 `n / 预期长度`（11sp tabular、38% 白、超长转红）。计数取 trim 后长度。
- 按钮行：高 84→42dp、最小宽 240→120dp、padding 22dp、圆角 999、15sp/600；取消=白 14% 底，保存=白 24% 底，清除（仅已配置时显示在最右列）=次级底 + 红字 `#FF5A52`（聚焦 `#D92A22`）；焦点白卡黑字 + scale 1.06 + 2dp 白 42% 外环 + 阴影。
- 打开动画：opacity 0→1 + scale 0.96→1 240ms；`LocalTvMotionEnabled=false` 为 0ms。全屏遮罩随同一进度淡入 50% 黑。
- 颜色/缓动沿用 `SettingsHtmlColors`/`SettingsHtmlEase`：`#F5F5F7`/`#101014`、白 62%/38%、`#36C95A`、`#FF5A52`/`#D92A22`，无蓝色、无 ripple。

## 2. 背景层与窗口

- `Dialog` 使用全屏透明窗口（`ConfigureSettingsDialogWindow`，无平台 dim、无 decor padding）；窗口内绘制全屏 50% 黑遮罩 + 居中不透明底板，点击底板外空白等同原型点击遮罩（关闭不保存）。遮罩与底板都在 Dialog 窗口内，因此在所有 Android TV 版本上表现一致，不依赖 `Modifier.blur` / Android 12+ `RenderEffect`。
- 打开弹窗时 `SettingsScreen` 通过 `LocalFocusManager.clearFocus(force = true)` 清除底层设置页焦点，被触发行不再保留白卡高亮（也不会在遮罩后透出白块）；关闭后由 `dialogReturnRowKey` 将焦点还给触发行。
- 不再在主内容上叠加 `Modifier.blur` / `graphicsLayer alpha`；其它确认/选择弹层保持既有 `SettingsDialogScrim` 逻辑。

## 3. 校验与状态

- 字符集按 Key 类型区分：TMDB 严格十六进制（`^[0-9a-fA-F]+$`，32 位）；MDBList（25 位，官方签发的 nanoid 风格 Token）、OpenSubtitles（16 位）与 YouTube（39 位，Google API Key 形如 `AIza...`）允许字母、数字、下划线与连字符（`^[A-Za-z0-9_-]+$`），避免官方签发的非十六进制 Token 被误判为非法字符。输入上限 = 预期长度 + 8（可演示超长计数与长度报错）。
- 输入规范化：`normalizeApiKeyInput` 先 trim 首尾空白再截断到上限，粘贴带首尾空白的长 Key 不会被空白占满上限而截断；中间空白保留并在校验时判为非法字符。
- 校验时机：仅按「保存」或在输入框按 OK 时校验一次；输入过程只更新计数并清除旧错误。错误顺序：空「请输入 API Key」→ 非法字符（TMDB「只能包含 0-9 与 a-f」；其它「只能包含字母、数字、下划线与连字符」）→ 长度（TMDB「应为 N 位十六进制字符，当前 M 位」；其它「应为 N 位字符，当前 M 位」）。保存按钮不置灰。
- 合法保存：trim 首尾空白、保留输入大小写；持久化、失效对应缓存、关闭弹窗、Toast「已保存」；不记录/不回显 Key。
- 空值不再清除 Key。已配置时弹窗按钮行有次级「清除」按钮（`[取消 | 保存 | 清除]`），按下即清空该 Key、失效缓存、关闭并 Toast「已清除 %1$s API Key」。
- 打开已有 Key：预填草稿并默认掩码、光标置于末尾。触发行右侧状态保持现有「已配置 / 未配置」（不显示末 4 位）。

## 4. 焦点、按键与输入法

- 行结构：第 1 行 `[输入框 | 眼睛]`，第 2 行 `[取消 | 保存]`（已配置时 `[取消 | 保存 | 清除]`）。打开时焦点在输入框并请求真实焦点，光标置末尾。
- 上下键在两行间按列移动（目标列越界夹到最后一列；眼睛向下=保存列，清除从保存向右到达）；眼睛左→输入框、右不循环；按钮行左右夹紧不循环。
- 输入框内左右键移动光标；仅当光标位于文本末尾（或文本为空）再按右键切到眼睛，光标位于开头按左键留在输入框；空文本按左键留在输入框；非折叠选区保持交给输入框。切回输入框时光标置末尾。
- OK：输入框=保存（校验），眼睛=切换明文/遮蔽，按钮=激活。BACK/Esc 关闭不保存；退格在输入框内只删字符（交给 `BasicTextField`），焦点不在输入框时退格等同关闭。
- 真实 `BasicTextField` 承接系统输入法、手机遥控 App 键盘、系统粘贴与语音输入；不自建屏幕软键盘，OK 不唤起系统 IME。输入值以 `TextFieldValue` 保存以驱动光标边缘规则。
- 关闭（取消/BACK/保存/清除）后由 `SettingsScreen` 既有 `dialogReturnRowKey` 将焦点还给触发行。

## 5. 与原型差异 / 取舍

- Compose 无 `backdrop-filter`：弹窗底板使用不透明 `#26262B` + 描边 + 阴影，背景由 Dialog 内 50% 黑遮罩压暗；不实现主区 5px 模糊（低端 TV 上不可靠，且会导致底板透字重影）。
- 关闭为立即移除（无 220/240ms 退场动画），与既有设置弹层一致；打开动画按原型。
- 「清除」按钮为项目保留能力（原型仅 取消/保存）；MDBList 25 位与 OpenSubtitles 16 位、非十六进制字符集为补充规格。
