# Stage 6 P0/P1 缺陷修复说明

本文件记录 Stage 6 收尾阶段针对 P0/P1 缺陷的修复内容、涉及文件与验收方式。
构建与单元测试只在 GitHub Actions 上运行（`.github/workflows/ci.yml`），本地不执行 Gradle。

## P0 修复

### 1. Media3 字幕真实渲染
- `Media3PlayerEngine.onCues` 将每条 cue 的原始 `CharSequence`（保留 `Spanned` 内嵌样式）与布局字段（line/lineType/lineAnchor/position/positionAnchor/size/textSize/textSizeType/windowColor/textAlignment/multiRowAlignment）复制为纯 Kotlin `SubtitleCue`，连同 `cueGroup.presentationTimeUs / 1000` 写入 `PlayerEngineState.subtitleCues: List<SubtitleCue>` / `subtitleCuePresentationMs`，并在 `prepare()` 时清空旧 cue；`PlayerScreen.PlayerSubtitleOverlay` 用 `Cue.Builder().setText(cue.text)`（保留 span）并逐项还原非空布局字段，`CaptionStyleCompat`/字体参数/延迟调度不变（Media3 1.8 Cue 无独立背景/前景色 getter，颜色由 span 携带）。
- `unsupportedSubtitleHint` 由 `SubtitleSupportPolicy.shouldShowUnsupportedAssHint` 判定：仅 Media3 且 plan 含任意 ass/ssa 流（含内嵌与外挂、大小写不敏感），简体中文 `player_unsupported_ass_hint` 文案统一为“ass/ssa 字幕”；`shouldShowAssOverrideHint` 为纯函数：Media3 && plan 含 ass/ssa（`unsupportedSubtitleHint`）&& assOverride != NO_OVERRIDE，不再用 `selectedSubtitleTrack.isExternal`（避免在 srt/vtt 上误显示、mpv 上误显示），两条提示可同时显示；引擎切换时重算 `unsupportedSubtitleHint`。测试：`SubtitleSupportPolicyTest`、`PlayerPrototypeModelsTest.assOverrideHint_requiresMedia3AssPlanAndNonNoOverride`。
- `PlayerScreen` 在视频层之上、控制层之下挂载不可聚焦的 `androidx.media3.ui.SubtitleView`
  （仅 Media3；mpv 由 libass 直绘）。样式全部取自起播快照：
  `subtitleStyle/subtitleSizePercent/subtitlePosition/subtitleDelayTenths/assOverride`。
  - `CaptionStyleCompat` 使用 `EngineConfigMappers.media3CaptionStyleSpec`（中性白/黑，无蓝色）。
  - `setFractionalTextSize(DEFAULT_TEXT_SIZE_FRACTION * size%)`（80%–200% 夹紧）。
  - `setBottomPaddingFraction(0.08 底部 / 0.80 顶部)`。
  - `setApplyEmbeddedStyles(true 仅 DEFAULT，其余 false)`。
  - 正字幕延迟延迟显示与清除 cue；负延迟不能提前显示，按即时显示处理。
  - Media3 无法应用 ASS/SSA 样式覆盖时显示 `player_subtitle_ass_override_hint` 诚实提示。
- 播放菜单轨道名称移到 `strings.xml`：`player_track_external`、`player_track_unnamed`。
- 新增/更新：`EnginePlaybackConfig.kt`、`Media3PlayerEngine.kt`、`PlaybackController.kt`、
  `PlayerEngine.kt`、`PlayerUiState.kt`、`PlayerScreen.kt`。

### 2. 首页显示偏好纯函数
- `HomeDisplayPreferences.kt`：`applyHomeDisplayPreferences(rows, layout, hideWatched)`。
  - `STANDARD`/`COMPACT` 保持原行序；`LIBRARY_FIRST` 把非空 `latest:*` 行移到
    `RESUME`/`NEXT_UP` 之前，保留其它未知行相对顺序，不改 `row.key` / `HomeItem.id`。
  - `hideWatched` 本地过滤 `isPlayed`，过滤后为空的行整行隐藏，占位行保留（0 网络）。
- 测试：`feature/home/HomeDisplayPreferencesTest.kt` 覆盖三种布局、未知行保留、
  hideWatched 过滤/空行隐藏、占位行保留、稳定 key。

### 3. 检查更新 / 开源许可弹窗关闭与焦点恢复
- `SettingsViewModel` 新增 `dismissUpdateCheck()`、`dismissLicenses()`。
- `SettingsScreenUi`：`UpdateCheckDialog`/`LicenseDialog` 的 `onDismiss` 接到真实方法，
  `BackHandler` 分支不再 `Unit`；弹窗关闭后按 `dialogReturnRowKey` 把焦点还给触发行动行
  （`about/check_update`、`about/licenses`，确认类弹窗同理），并更新 `lastRowKeyBySection`。
- `SettingsScreen` 移除未使用的 `onRetrySystemInfo` 幽灵参数。

### 4. 应用内语言全量生效
- （已移除）原新增 `core/settings/AppLocale.kt`：`@Volatile` 内存 holder，`wrap(base)` 只读 holder，
  不 `runBlocking`；`EmbyTvApplication`/`MainActivity`/`PlayerActivity` 的 `attachBaseContext`
  统一包裹。`MainActivity` 观察 `settings.appLanguage`，不一致时 `AppLocale.apply` 并单次
  `recreate()`，不触发缓存清空或网络请求。
- `values/`、`values-en/`、`values-zh-rTW/`、`values-ja/` 四套 `strings.xml` 键集合与占位符
  完全一致（537 键），补齐所有 `login_*`/`settings_*` 等缺失翻译。
- 设置页 toast 文本经 `feature/settings/SettingsTextProvider.kt` 从资源解析：
  `settings_toast_clear_search_history`、`settings_toast_clear_history`、
  `settings_toast_clear_history_truncated`、`settings_toast_clear_history_partial`、
  `settings_toast_clear_history_all_failed`、`settings_toast_reset_settings`、
  `settings_clear_image_cache_cleared`（均由 `AndroidSettingsTextProvider` 注入）。
- 测试：`core/settings/ResourceStringsCompletenessTest.kt` 校验 XML 合法、键集合一致、
  占位符一致、英文无残留 CJK（语言名称除外）。

### 5. 死设置处置
- 真实接线：
  - `videoRenderSurface`：`PlayerScreen` 按起播快照在 `SurfaceView` / `TextureView` 间切换。
  - `aspect` / `zoomPercent`：Media3 画面容器尺寸（`media3VideoContainerSize`；AUTO/原画按
    引擎上报的片源宽高比适配 Surface 容器，避免 MediaCodec `SCALE_TO_FIT` 被 16:9 屏幕拉伸，
    ZOOM 仍全屏裁剪）；mpv `video-aspect-override` / `video-zoom`。
  - `refreshRateMode`：`PlayerScreen` 根据 `videoFrameRate` 选择并设置
    `Display.Mode.preferredDisplayModeId`，离开恢复；mpv `video-sync`。
  - `audioDelayMs`：mpv `audio-delay`（Media3 无公开接口，标注仅 mpv 生效）。
  - `nightMode`：Media3 `DynamicsProcessing`（MBC） / mpv `loudnorm`。
  - `media3AudioPassthrough` / `mpvAudioPassthrough` / `audioOffload`：Media3 轨道参数与
    offload 偏好 / mpv `audio-spdif`。
  - `showForcedSubtitles` / `preferEmbeddedSubtitles` / `subtitle*` / `assOverride`：
    轨道选择与 Media3 `SubtitleView` / mpv `sub-*`。
  - `screenSaverMinutes`：`IdleSaverController` + `MainActivity` 纯黑 `HH:mm` 屏保。
  - `EnginePlaybackConfig`：起播一次性快照；`PlayerEngine.applyPlaybackSettings` 已删除
    （无运行时调用方）；`keepDecoderList` 已接入 Media3 解码器选择；
    `selectDisplayModeForPreference` 已接入播放页面刷新率选择。
- 明确标注“仅保存偏好 / 系统限制 / 仅 mpv 生效”，不伪造生效：
  - Media3 下 `audioDelayMs`、`hdrOutput`、`tunnelEnabled`、`allowNonSecureDecoder`。
  - 标题、`settingsRowHintRes`、`settingsRowParam` 同步标注（英文/繁体/日文均已翻译）。
  - `mpvVideoOutput` 仍不提供不可用的 `sdl` 选项。
- 测试：`core/player/EnginePlaybackConfigTest.kt` 覆盖 `EnginePlaybackConfig.from` 按内核
  解析直通、全部纯映射器、字幕延迟/cue 调度、画面容器尺寸、显示模式选择、解码器过滤回退。

## P1 修复

### 6. 账户页用户加载
- `SettingsScreenUi.handleRowAction` 新增 `"account/load_user"` → `viewModel.loadCurrentUserIfNeeded()`；
  ViewModel 无参重载从 `SessionSnapshotProvider` 读取 session userId，120s 缓存窗口内只发一次
  `GET Users/{id}`，选中/聚焦账户页签即可刷新管理员角色。
- 测试：`SettingsTest.accountLoadCurrentUser_usesSessionUserId_andHitsServerAtMostOnce`。

### 7. 加载/失败提示行与重试动作；移除幽灵参数
- `SettingsGroups.rememberNetworkGroups` 增加 `network/system_info_loading` 与可聚焦
  `network/retry_info`；`rememberAccountGroups` 增加 `account/user_loading` 与
  `network/retry_user`；均受 `isLoadingSystemInfo/systemInfoFailed/isLoadingUser/userLoadFailed` 驱动。
- `SettingsScreen` 签名删除未使用的 `onRetrySystemInfo`。
- `about/clear_image_cache` 行动行使用 `isClearingImageCache` 作为 busy/禁用状态并显示
  `settings_clear_image_cache_busy`（保持可聚焦但防重复触发）。

### 8. 设置页移除系统 Toast；清缓存 IO + in-flight 锁
- `SettingsScreenUi` 删除 `android.widget.Toast` 与事件收集；清缓存成功写入 ViewModel
  `toast` 状态，由页内 `SettingsToastPill` 显示（`SettingsEvent.IMAGE_CACHE_CLEARED` 仍单次发出）。
- `SettingsViewModel.clearImageCache` 增加 `AtomicBoolean` in-flight 锁，磁盘/内存清理通过可注入
  `ioDispatcher`（默认 `Dispatchers.IO`）执行；保留 3 秒冷却。
- 测试更新：`SettingsTest.clearImageCache_hasInFlightAnd3sCooldown_thenWorksAgain`（注入
  `Dispatchers.Unconfined` 并断言 toast 文本）。

### 9. 滑块步长与 `audio/delay_slider`
- `SettingsRow.Slider` 增加 `step`（默认 1）；音量/缩放/字幕大小/字幕延迟 5，音频延迟 50ms。
- `SettingsScreenUi.SliderRowInternal` 按 `±step` 调整；`applySliderDelta` 补齐
  `audio/delay_slider`（-500..500 ms 夹紧），所有滑块夹紧区间不变。
- 测试：`feature/settings/SettingsPureHelpersTest.kt`。

### 10. 已保存服务器时间文案
- `lastConnectedLabelRes` 区分今天 / 1 天前（`login_saved_server_last_yesterday`）/ N 天前；
  新增 `lastConnectedDayCount` 与可测试的 `lastConnectedLabelText`；`SavedServerRow` 传真实天数，
  不再显示 `%1$d` 原始占位符。
- 测试：`feature/login/SavedServerLabelTest.kt`。

## 其他增量单测
- `core/settings/IdleSaverControllerTest.kt`：屏保超时触发、交互重置、0 分钟禁用、
  onStop/onStart、AppLocale 标签映射。
- `SettingsTest` 新增 `updateCheckAndLicenseDialogs_canBeDismissed`、账户用户加载缓存测试。

## CI
- 新增 `.github/workflows/ci.yml`：push/PR/workflow_dispatch 上在 `ubuntu-latest` 用 JDK 17 Temurin
  与 Android SDK 运行 `./gradlew --no-daemon assembleDebug assembleRelease testDebugUnitTest`。
- 验收以推送后代理接口返回的匹配 `head_sha` 且 `conclusion=success` 的运行为准。

## 代码审查 P1/P2 修复补充
- 播放器：自动隐藏只在播放开始/唤醒时重启计时；进度条左右键只在 KeyDown 触发预览；mpv PLAYBACK_RESTART 事件号修正为 21，主动 loadfile replace 的 END_FILE 静默，FILE_LOADED 后挂载外挂字幕并读取 track-list，interpolation 选项生效；引擎错误在 reload/track switch 期间忽略；下一集倒计时暂停/后台冻结、恢复播放后续跑并在触发前校验前台与播放态；Surface 销毁记录播放态并在重新 attach 后恢复 play；起播 settings 快照只读一次并复用；pending 字幕未匹配时不强制 OFF；retry 清理 debouncer。
- 字幕延迟：按 cue presentationTimeUs 与 subtitleCueDisplayDelayMs/subtitleCueClearDelayMs 调度，不再每次 cue 变化整体 sleep。
- 设置页：方向键在 KeyDown 处理并消费 KeyUp；侧栏每个页签各自持有独立 `FocusRequester` 映射（`focusRequesters[selectedSection]`），页签获得焦点只驱动 `selectedSection`（不再递增 `focusReturnTick` 或反向请求焦点，修复两页签互抢焦点导致狂闪）；`focusReturnTick` 仅用于内容 LEFT 返回侧栏与 BACK 重置分区，程序化聚焦失败在后续帧重试 6 次；分区焦点隔离并清理失效 requester；参数胶囊资源化（简体中文一致）；离线/在线网络胶囊、导出日志 busy 文案、日志大小单位与头像 fallback 资源化；清观看历史增加 maxPages=20 页上限；三个弹窗显式请求 Close 初始焦点。
- 登录/路由：无密码公开用户失败保留 selectedUser；loginEpoch 重置保留 savedServers；地址解析支持 host:port/path、IPv6 空端口回退与 base path；USERS 超过 5 个用户可滚动；Library 路由可选 libraryName 避免额外 Views GET。
- 主题与搜索：基础组件与首页/详情/媒体库/搜索统一读取 LocalTvPalette，tvFocusable 默认边框随主题切换；SearchViewModel 同词 retry/历史点击强制重发；HomeDisplayPreferences.LIBRARY_FIRST 只移动非占位非空 LATEST 行。
- Media3 夜间模式保持真实可用的 DynamicsProcessing MBC 并支持音频 sessionId 变化重绑，AGENTS/docs 同步更正；无音轨视频也应用初始字幕；PlayerActivity 任意键唤醒控制层且 busy 按钮保持可聚焦。

## 应用字体：HarmonyOS Sans
- 新增 `res/font/harmonyos_sans_sc_regular.ttf` / `_medium.ttf` / `_bold.ttf`（HarmonyOS Sans SC，原样未修改），`Type.kt` 定义 `HarmonyOsFontFamily` 并应用到 `EmbyTvTypography` 全部角色，`Theme.kt` 同时将 `HarmonyOsFontFamily` 写入 `LocalTextStyle`，覆盖所有未显式指定样式的 `Text`。
- `TvTextField`、`LoginHtmlStyle` 的输入框样式、`LoginScreen` 的 `LocalTextStyle` 覆盖以及设置页两处 `tnum` 等宽数字样式显式携带 `HarmonyOsFontFamily`，避免 `TextStyle(...)` 替换后回退系统默认字体。
- HarmonyOS Sans 字体许可全文内置为 `app/src/main/assets/licenses/HARMONYOS_SANS_LICENSE.txt`，设置“开源许可”弹窗简体中文文案同步注明 HarmonyOS Sans 及版权归属（© Huawei Device Co., Ltd.）。

## 焦点卡片阴影残影修复（设置/登录/播放页）

- 设置页 `settingsHtmlFocusCard`（`SettingsHtmlComponents.kt` `settingsHtmlElev`）、登录页 `loginHtmlFocusCard`（`LoginHtmlStyle.kt` `loginHtmlElev`）与播放页原型 `PlayerRoundButton`/`PlayerControlButton`/`PanelOptionRow` 的 elevation 统一规则：仅聚焦时用 240ms tween 升起；**失焦当帧 `snap()` 到 `0.dp`**，不再与 200ms 背景淡出同时动画，避免透明/玻璃背景透出 Android 硬件阴影的深色圆角填充（失焦后 100–240ms 的按钮内深色圆角矩形残影）。
- `LocalTvMotionEnabled=false` 时聚焦升起同样 0ms 立即到位；背景 200ms、缩放 240/200ms、边框/文字颜色、`clip = false`、shape 与 modifier 顺序均保持不变；`PlayerSkipIntroButton` 仍为瞬时 `if (focused) 18dp else 0.dp`。
- 播放页原型同名规则同样记录于 `docs/player-prototype.md` 的动画/焦点约定章节。

## 焦点阴影失焦归零与焦点环绘制顺序统一（首页/媒体库/片单/搜索/详情/启动页/全局焦点）

- 首页（`HomeScreen.kt`：服务胶囊、页签、圆形按钮、Hero 主按钮、Hero 左右箭头、内容卡与占位卡）、媒体库（`LibraryScreen.kt` 9 处焦点阴影）、片单（`WatchHubScreen.kt` 页签与 Trakt 海报卡）、详情（`DetailScreen.kt` 所有 `elevation` 焦点阴影）的阴影 elevation 改为：仅聚焦时按原时长（220/240/260ms）tween 升起，**失焦当帧 `snap()` 到 `0.dp`**（与设置/登录/播放页一致，消除失焦 240ms 内残留的深色圆角阴影）；`SearchScreen.kt` 与 `SplashScreen.kt` 原已按 `focused` 条件使用 0ms，保持不变。首页内容卡与占位卡移除 `if (focused || shadow > 0.dp)` 条件挂载 `.shadow(...)`，改为恒定挂载（失焦时 0dp 不可见）。
- 焦点外环绘制顺序：首页 `homeRing`、媒体库 `libraryRing`（含片单复用）、搜索 `searchRing`、启动页 `splashRing` 全部由 `.shadow(...)` **之前**移到之后（`.graphicsLayer → .shadow → *Ring → .clip → .background`），避免硬件阴影层绘制在白色焦点环之上把环压暗，与 `detailOuterRing`/`loginHtmlFocusCard` 的顺序一致。
- 全局 `TvFocusable.kt` `tvFocusChrome` 的焦点阴影同样改为仅聚焦时 `tween(duration)`、失焦 `snap()`（边框与底色本来就即时切换）。

## 设置页 UI 修正（列表边缘、卡片圆角、标题/参数胶囊）

- 删除 `SettingsContent` 中 `TvLazyColumn` 的 `drawWithContent` 顶部 17dp / 底部 24dp 不透明 `STAGE_BG` 覆盖渐变：该遮罩与 `SettingsAmbientBackground` 环境渐变颜色不一致且只覆盖列表宽度，滚动/静止时形成硬边黑色矩形带；现仅依靠列表自身视口裁剪与 `SettingsTopBar` 分隔，保留 `contentPadding(top=13dp, end=5dp, bottom=30dp)`，且不引入 `Offscreen`/`DstIn`。
- 多行组卡片 `drawBehind` 拆分顶部/底部圆角：`topRadii = if (isFirst) 15dp else 0`、`bottomRadii = if (isLast) 15dp else 0`；1px 内描边同步拆分 `ringTopRadii`/`ringBottomRadii`。修复多行组末行 `isFirst=false` 复用 `radii` 导致底部两个角为直角的问题；单行组（first 且 last）四角 15dp，连续行描边无缝。
- 设置行标题与参数胶囊：标题（`SettingsActionRowBase`/`SliderRowInternal`）不再带 weight，优先按固有宽度完整显示“画面缩放”等中文标题；`SettingsParamChip` 增加可选 `modifier` 并支持 `maxLines=1` + `Ellipsis`，在行内使用 `Modifier.weight(1f, fill = false)`，空间不足时只截断 `media3VideoContainerSize` 等辅助参数，不挤占标题；最小行高 49dp、焦点视觉与既有 `settings_param_*` 文案不变，未新增字符串资源。