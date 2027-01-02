# 播放页 Apple TV 风格原型还原（feature/player）

依据 `emby-player.html`（1920×1080 画布）重做 `PlayerScreen` 控制层；保留 Stage 5/6 的播放内核、字幕渲染、设置快照、网络上报与生命周期约定。最终规则：DirectPlay 失败不再请求服务端转码（仅保留 AUTO 内核 MEDIA3→MPV 单次本地兜底）；Emby `MediaSegments` / 服务端 Intro 已移除，片头片尾跳过改为可选 IntroDB v4 在线查询 + 本地 seek（`docs/skip-segments.md`，默认关闭、0 新增 `PlaybackInfo`）；播放中实时字幕/音频/画面调节、本地版本切换、本地解码/画质控制全部本地生效，0 新增 `PlaybackInfo`。

## 1. 比例与安全区

- `PlayerScreen` 根节点使用 `BoxWithConstraints`，按 `scale = min(maxWidth / 1920, maxHeight / 1080).coerceAtLeast(0.1)` 建立 `PlayerMetrics`（dp 比值；1080p@xhdpi 宽 960dp 时 scale = 0.5）。
- 所有原型 px 尺寸经 `metrics.d(px)` / `metrics.s(px)` 换算为 dp/sp（46px → 23sp、88px → 44dp、800px → 400dp，4K 自动等比放大）。
- 左右/上/下边距分别取 `max(48dp, 88px*scale)`、`max(32dp, 58px*scale)`、`max(32dp, 56px*scale)`，保证位于 `TvOverscan`（48dp/32dp）以内且不小于原型边距。
- 根背景纯黑 `#000000`；设计令牌：`#F5F5F7` / `#101014`、白 62%/38%、黑 38%、`#36C95A`、`#FF5A52`/`#D92A22`、缓动 `cubic-bezier(0.22, 0.9, 0.26, 1)`，无蓝色。Compose 无 backdrop-filter，用半透明深色 + 1px 内描边近似，不使用 `RenderEffect`。
- 所有动画读取 `LocalTvMotionEnabled`：关闭时全部时长 0ms 立即到位；显式 `TextStyle` 均携带 `HarmonyOsFontFamily`，时间/数值使用 `fontFeatureSettings = "tnum"`。
- **焦点阴影升降规则**：白色焦点卡片的 `.shadow(elevation)` 仅在聚焦时用 240ms 升起（`PlayerRoundButton`/`PlayerControlButton`/`PanelOptionRow` 与设置/登录焦点卡同一规则）；**失焦时 elevation 必须在当帧 `snap()` 到 `0.dp`**，禁止与 200ms 背景淡出做同长度动画，否则透明/玻璃背景会透出硬件阴影的深色圆角填充残影。`clip = false`、圆角 shape 与 modifier 顺序保持不变；`LocalTvMotionEnabled=false` 时升起同样 0ms 立即到位。

## 2. UI 还原

- 暂停遮罩：`!isPlaying && isReady && !isBuffering && !isPreparing && !isReloadingStream && error == null` 时显示 `rgba(0,0,0,.28)`，0.3s ease。
- HUD：整层 0.3s 淡入淡出；隐藏时不可聚焦、不参与按键；顶部 360px / 底部 560px scrim。
- 顶部栏（返回圆形按钮 76px / 标题 46px + 副标题 26px / 真实音轨徽章 / 播放信息圆形按钮 76px）；`unsupportedSubtitleHint`、ASS override 提示保留为标题下小字，全部来自 `strings.xml`（`player_fallback_notice` 已删除）。`unsupportedSubtitleHint` 由纯函数 `SubtitleSupportPolicy.shouldShowUnsupportedAssHint` 判定：仅 Media3 且 plan 的 `subtitleStreams` 存在任意 `ass`/`ssa`（含内嵌与外挂、大小写不敏感）；`player_unsupported_ass_hint` 文案统一为“ass/ssa 字幕”而非仅外挂。`shouldShowAssOverrideHint` 为纯函数：Media3 && `unsupportedSubtitleHint`（plan 含 ass/ssa）&& `AssOverrideMode.fromPreference(assOverride) != NO_OVERRIDE`，不再依赖 `selectedSubtitleTrack.isExternal`；两条提示可同时显示。Media3 的 `onCues` 通过纯 Kotlin `SubtitleCue` 保留原始 `CharSequence`（`Spanned` 样式）与 line/lineType/lineAnchor/position/positionAnchor/size/textSize/textSizeType/windowColor/textAlignment/multiRowAlignment，`PlayerSubtitleOverlay` 用 `Cue.Builder` 逐项还原（Media3 1.8 无独立背景/前景色 getter，颜色由文本 span 携带）；字幕样式/字号/位置/延迟起播取快照初值，播放中由字幕面板实时调整并驱动覆盖层重绘；mpv 由 libass 直绘并实时更新 `sub-*`/`sub-ass-override`。不显示无真实来源的分辨率/HDR/Audio 徽章。
- 底部栏：`正在播放/已暂停 · <b>当前标题</b>`（`buildAnnotatedString`）、当前/总时长、60px 进度条（轨道 10→14px、knob 26px→1.3× + 18% 光晕）、居中圆形按钮行（全部统一 88px/36px，间距 26px，`zIndex` 聚焦置顶）：剧集为 上一集 / 播放暂停 / 下一集 / 字幕 / 音轨 / 画面 / 更多（上一集与下一集紧邻播放暂停左右两侧），非剧集为 播放暂停 / 字幕 / 音轨 / 画面 / 更多；无相邻集或切集中时对应按钮置灰但仍可聚焦、不触发切集。图标全部来自本地 `PhosphorBoldIcons`（补充 `CaretLeft`、`Info`、`SpeakerHigh`、`Monitor`、`DotsThree`、`SkipBack`）。
- 进度条跳过区间刻度：仅当片头片尾跳过开启且 IntroDB 返回片段时，在进度条轨道上按时间比例绘制片段区间（片头绿色半透明、片尾白色半透明），不绘制章节刻度；关闭跳过时零请求、无刻度。
- 进度气泡：按原型 `.bubble` `top: 76px` 位于进度条与按钮行之间；水平锚点夹在 8%..92%，显示当前时间与 `+N 秒 / −N 秒` 增量（无移动为空）；增量 900ms 后开始 0.25s 淡出，**淡出结束后从布局中移除增量文本及其 14dp 间距**，气泡收缩为仅当前时间宽度（`LocalTvMotionEnabled=false` 时淡出 0ms 并立即移除，不残留空白；淡出期间新 seek 通过 `seekDeltaToken` 取消旧清理并重新显示）；气泡宽度变化后 `onSizeChanged` 更新 `bubbleWidthPx`，`bubbleX` 夹紧定位保持稳定；焦点/左右 seek 防抖与 `PlaybackProtectionTest` 契约保持不变。
- Toast：顶部居中，`#F0F0F5` 胶囊 + `#101014` 文字，1600ms；播放/暂停、字幕/音轨/倍速/画面比例/缩放、播放版本、内核、选集切换均提示；实时滑块/开关行直接在面板右侧值刷新。
- 缓冲圈：居中 96px/8px 白色 20% 底环 + 110° 旋转弧（1s linear），淡入 0.2s，无文字，仅 `contentDescription`；显示条件 `isBuffering || isPreparing || isReloadingStream || isTrackSwitching`。
- 右侧面板：全屏 `rgba(0,0,0,.38)` 遮罩 + 贴右 800px 全高面板（padding 70/60/60、`rgba(26,26,31,.8)`、左侧 1px 白 10% 线、阴影），translateX 104%→0 0.38s。选项行 min-height 92px / radius 24px / 名称 32px / tag 19px / 右侧值 26px + 绿色对勾；当前项对勾常驻，danger 行 `#FF5A52`（聚焦 `#D92A22`）；焦点背景/文字/标签/对勾均使用同一 200ms `PlayerProtoEase` 动画同步过渡。
- **轨道下拉选择（emby-dialog.html）**：仅字幕 / 音轨面板把原平铺轨道列表收进锚定下拉弹层。面板首行为触发器行（key `subtitle:select` / `audio:select`）：标题为当前选中轨道名（字幕无选中显示“关闭字幕”，音轨无选中显示“未选择音轨”），标签沿用所选轨道（强制/外挂），右侧 `PhosphorBoldIcons.CaretDown` 箭头；打开时触发器原位替换为白卡激活态副本（不缩放、不抢焦点），再次确认触发器或选完/返回后关闭并回焦触发器。字幕面板在触发器后保留“关闭字幕”普通行（`selectedSubtitleTrack == null` 选中），再排实时调节行；音轨面板触发器后直接排调节行。弹层与触发器同宽（680px）、圆角 24px、表面 `#26262B` + 1px 白 10% 描边，几何由纯函数 `computeSelectDropdownGeometry` 计算：距触发器 12px、默认向下、下方不足时向上翻转，两侧都不足取较大一侧并限高 560px；内边距 12/14。选项行固定高 88px（带标签 112px，`selectOptionHeight`）、圆角 20px、标题 32px、右侧绿色对勾常显于当前项；选中项仅白 8% 微亮底，焦点行沿用白卡 `#F5F5F7`/`#101014` + scale 1.015 与阴影快落规则；焦点上下夹紧不循环，弹层内按 `computeSelectScroll` 保持焦点项上下 24px 可见（内容 `translationY` 平移 + 视口 `clipToBounds`），上/下 22px 渐隐仅在仍有隐藏内容的一侧显示。`subtitleSelectOptions` 不含“关闭字幕”，`audioSelectOptions` 与 `buildAudioChoices` 一致；画面与倍速面板的倍速/画面比例复用同一弹层（`avSpeedSelectOptions` / `avAspectSelectOptions`，`PlayerTrackChoice.avChoice` 携带 `PlayerAvChoice`，标题经 `playerAvChoiceLabel` 解析）；`buildAudioChoices` 按 `engineId + embyIndex` 精确匹配选中项。选择轨道不再关闭侧面板，只关闭弹层并回焦触发器 + Toast（`player_toast_subtitle` / `player_toast_audio`）。空轨道时弹层显示“暂无可选轨道”（`player_track_select_empty`，`PlayerSelectLayout.EMPTY_CONTENT_HEIGHT`）。Compose 无 backdrop-filter，弹层用不透明深色 + 阴影近似原型模糊。
- 播放信息浮层：右上 640px 卡片（top 152px/right 88px），显隐 opacity 0.26s + translateY -12px→0 0.3s，头部“播放信息”+ 内核胶囊（Media3/mpv），键值行仅展示真实字段（新增真实分辨率/视频编码/音频编码，来源为引擎状态 `videoWidth/videoHeight/videoCodec/audioCodec`；另新增 `动态范围`（引擎真实值优先，否则片源元数据标注“（片源）”）、`音频规格`（片源 profile/Atmos 标记）、`音频声道`、`音频直通`，详见 `docs/dolby-support.md`）。
- 片头/片尾跳过卡片：`SkipSegmentCard`（460dp 卡片，标题 `player_skip_intro_title`/`player_skip_outro_title`，倒计时文案 `player_skip_auto_countdown`/`player_skip_prompt_countdown`，按钮「立即跳过」`player_skip_action`（默认焦点，`PhosphorBoldIcons.SkipForward`）与「本次不跳过」`player_skip_dismiss`（`PhosphorBoldIcons.X`））；确认跳过 Toast「已跳过片头/片尾」；跳过提示显示期间 HUD 隐藏、下一集提示不创建；旧 `PlayerSkipIntroButton` 已移除。下一集提示卡除最后 30 秒外，在已获取 IntroDB 片尾区间时也触发（`NextEpisodePromptPolicy`，跳过卡片仍优先）；错误页由 `PlayerErrorUi.kt` 的 `PlayerErrorState` 按播放页原型重做：全屏固定 `#07070A` 底 + 左侧红警示环境光（`rgba(255,90,82,.22)` 径向）与右上中性雾光、底部暗角，内容位于 `metrics.horizontalInset/topInset/bottomInset` 安全区内左对齐居中；96 设计 px 警示徽章（`rgba(255,90,82,.14)` 底 + 2px `rgba(255,90,82,.50)` 描边 + 48px `#FF5A52` `PhosphorBoldIcons.WarningCircle`）、64/700 标题「播放失败」、28/500 白 62% 错误说明（最多 3 行省略）；动作行 3 个胶囊按钮（高 84、最小宽 320、圆角 999、padding 44、图标 30 + 文字 30/600，间距 20）：重试（primary 白 24%）/ 切换内核播放 / 返回（白 14% + 1px 白 10% 描边）；焦点白卡 `#F5F5F7`/`#101014` + scale 1.06 + 4px 白 42% 外环 + 阴影快落规则 + 200ms 前后景同步动画，`LocalTvMotionEnabled=false` 0ms；busy（重试中/切内核中）保持可聚焦但不触发；入场 0.32s 淡入上移 18 设计 px；初始焦点重试、失败回退返回；`BACK` 仍退出播放，Media3 字幕覆盖层 `PlayerSubtitleOverlay` 保持兼容并读取实时字幕样式。

## 3. 焦点模型与按键

- `PlayerPrototypeModels.kt` 提供纯函数 `movePlayerFocus` / `movePanelFocusIndex` / `initialPanelFocusIndex`：三区域 `TOP`（返回、信息）、`BAR`（进度条）、`CONTROLS`（底部圆形按钮：`playerDockControls(uiState.isEpisode)` 生成 7 个或 5 个，`controlCount` 随槽位数量传入）。
- HUD 显示后/唤醒后初始焦点 `BAR`；`UP`：CONTROLS→BAR、BAR→TOP(0)、TOP 夹紧；`DOWN`：TOP→BAR、BAR→CONTROLS(0)、CONTROLS 夹紧；`LEFT/RIGHT`：TOP/CONTROLS 夹紧移动，BAR 仅 KeyDown 触发 seek 预览（沿用 500ms 防抖，零 PlaybackInfo）。
- `OK/Enter`：TOP 返回=退出、信息=切换浮层；BAR=播放/暂停；CONTROLS=对应按钮。
- `BACK` 优先级：错误页退出 → 数值调节器关闭 → 轨道下拉弹层关闭（回焦触发器） → 播放信息浮层关闭 → 面板关闭并恢复焦点到触发按钮 → 跳过卡片关闭（`dismissSkipPrompt`） → 下一集提示取消 → 焦点回 BAR → 隐藏 HUD → 退出播放。`PlayerActivity.onKeyDown` 在 HUD 隐藏时对方向键/OK 只唤醒并消费按键（不穿透 seek/播放），BACK 直接交给 BackHandler。
- 面板打开时 HUD 的 `clickable/focusable` 全部禁用（清除底层焦点），焦点仅由面板行持有；UP/DOWN 夹紧移动，OK 执行并关闭（更多里的选集/章节进入子面板，其返回焦点仍指向“更多”按钮）。**轨道下拉打开时**：`activeSelectKey` 命中后根 `onPreviewKeyEvent` 优先转入弹层分支——UP/DOWN 按 `moveSelectIndexByDirection` 夹紧移动选项，OK 选择当前选项（`selectSubtitleTrack` / `selectAudioTrack` + Toast，弹层关闭、面板保持打开、`panelFocusKey` 回触发器），LEFT/RIGHT 吞掉不移动，其余键不拦截；弹层选项行焦点经独立的 `selectFocusRequesters`（key 为 `subtitle:{engineId}:{embyIndex}` / `audio:{engineId}:{embyIndex}`）申请，不复用面板行映射；面板 `panelKeys` 改变或关闭面板时自动清理弹层状态。
- 自动隐藏保持 `PlayerViewModel.CONTROLS_AUTO_HIDE_MILLIS = 5_000L`：播放开始/用户唤醒重置，位置更新不重置；暂停、缓冲/准备/重载/切轨、面板/数值调节器、跳过提示、下一集提示期间取消计时，缓冲结束后若仍播放且 HUD 可见则重新计时。新增 `hideControls()` 供 BACK 手动隐藏。

## 4. 真实能力映射（不伪造）

| 控件 | 映射 |
|---|---|
| 主按钮 | `PlayerViewModel.togglePlayPause()` + Toast 继续播放/已暂停 |
| 上一集 / 下一集按钮（仅剧集，播放暂停两侧） | 按 `episodeNeighborAvailability` 与 `isEpisodeSwitching` 启用/置灰；点击 `selectEpisode` + Toast；无相邻集或切集中不触发 |
| 字幕按钮 | `PlayerMenu.SUBTITLES`：首行轨道下拉触发器（标题=当前字幕，弹层列出真实 `subtitleTracks`、选中 `selectSubtitleTrack(track)` + Toast“字幕：{name}”，选择后面板保持打开）→ 普通“关闭字幕”行（`selectSubtitleTrack(null)` + Toast）→ 实时调节行：字幕延迟、字幕字号（数值调节器，见下）、位置上/下、样式五档（默认/描边/半透明底/纯白/自定义）、仅在样式=自定义时显示的颜色/背景透明度/描边、仅在 mpv 显示的 ASS 覆盖、在线搜索字幕；Media3 选中 ASS/SSA 字幕时显示「用 mpv 播放完整 ASS 特效」行（`sub:mpv_switch`，复用 plan 本地切 mpv，0 新增 PlaybackInfo/Playing）；`assMpvSwitchMode=AUTO` 且 `kernel=AUTO` 时首次选 ASS/SSA 自动切 mpv；全部本地零网络，保留 ASS 提示 |
| 音轨按钮 | `PlayerMenu.AUDIO`：首行轨道下拉触发器（标题=当前音轨，弹层列出真实 `audioTracks`，选中 `selectAudioTrack(track)` + Toast“音轨：{name}”，选择后面板保持打开）→ 实时调节行：音量、静音、mpv 音频延迟（数值调节器，见下），全部本地零网络 |
| 画面与倍速 | `PlayerMenu.AV`：首行播放速度行（`av:speed`，数值调节器，0.25–4.0× 步进 0.05×）→ 画面比例下拉触发器（`av:aspect:select`，标题=当前比例，弹层 `AUTO/16:9/4:3/ORIGINAL`，选择 `setAspect` + Toast，仅关闭弹层）→ FIT/ZOOM 普通行 + 画面缩放（数值调节器）；无倍速下拉、无虚假码率/分辨率档位 |
| 数值调节器（底部 HUD 内嵌，`PlayerStepperUi.kt`/`PlayerStepperModels.kt`，设计来源 `emby-stepper.html`） | 10 项连续数值：字幕延迟（±5.0s，步进 0.1s）、字幕字号（80–200%，步进 10%）、音量（0–100%，步进 5%，默认 80%）、mpv 音频延迟（±500ms，步进 50ms）、画面缩放（50–200%，步进 5%）、播放速度（0.25–4.0×，步进 0.05×，加速档 1/3/6）、mpv 画面亮度/对比度/饱和度/伽马（各 -50..50，步进 5，来自画质与解码面板）；内部以整数步序号存储与下发（`setSubtitleDelayTenths/setSubtitleSizePercent/setAudioDelayMs/setVolumePercent/setZoomPercent/setPlaybackSpeed/setVideoBrightness/setVideoContrast/setVideoSaturation/setVideoGamma`），实时生效零 `PlaybackInfo`/`Playing`。面板行 OK 打开：右侧面板收起重开、HUD 隐藏、视频保持可见；卡片表面不透明 `#26262B` + 1px 白 10% 描边（与下拉弹层同表面）；焦点块=读数（96/700 `tnum`）+ 刻度尺（每步 28px、按 `labelEvery` 主刻度带标签、两侧 120px alpha 渐隐、固定白色指针）+ 语义说明；左右键调值（长按 <500ms×1、500–1400ms×accel[1]、>1400ms×accel[2]，到边界停住不循环、末端按钮 30% 透明）；DOWN/UP 在调节区与「重置/完成」间切换（按钮列不循环、初始落「完成」），调节区 OK 无响应；「重置」回默认（已是默认值 Toast「已是默认值」），「完成」或 BACK 关闭并在值变化时 Toast「{标签} {值}」、面板滑入回焦原行；`uiState.error` 或切集时静默关闭；动画走 `LocalTvMotionEnabled`（关闭 0ms） |
| 更多 | `PlayerMenu.MORE`：播放信息（已显示/已隐藏开关浮层）、播放内核（`switchEngine()` + Toast“已切换到 {内核}，正在重新加载”）、弹幕（`more:danmaku`，显示启用状态与当前条数，进入 `PlayerMenu.DANMAKU`）、播放版本（`availableVersions.size > 1`，当前版本名，进入 `PlayerMenu.VERSIONS`）、画质与解码（进入 `PlayerMenu.QUALITY`）、选集（仅 `isEpisode`，当前集右侧值，进入 `PlayerMenu.EPISODES`）、章节（`chapters` 非空，章节数，进入 `PlayerMenu.CHAPTERS`）、退出播放（danger → `onBack`）；不实现睡眠定时 |
| 弹幕面板 | `PlayerMenu.DANMAKU`（`playerDanmakuPanelKeys`）：启用弹幕、搜索/手动选择（右侧未加载/已加载来源与条数）、重试、显示区域（1/4、半屏、全屏）、不透明度、字号、弹幕速度、弹幕密度、弹幕类型（全部/仅滚动/仅顶部/仅底部）、提前/延后 0.5 秒；全部本地实时生效，手动搜索/加载才发请求；详见 `docs/danmaku.md` |
| 播放版本 | `PlayerMenu.VERSIONS`：仅列出同一次 `PlaybackInfo` 响应中可本地直放的 `availableSources`（排除纯转码源），选中调用 `selectMediaSource`，当前引擎本地 prepare 新版本（保留位置/播放暂停/音轨字幕选择），0 新增 `PlaybackInfo`/`Playing`/`Stopped`，Toast“已切换到：{name}”或当前版本提示 |
| 画质与解码 | `PlayerMenu.QUALITY`：硬解/自动/软解、Media3 分辨率上限、缓冲策略、mpv tone mapping/缩放算法、画面亮度/对比度/饱和度/伽马（仅 mpv，数值调节器）、音频声道、直通、夜间压缩；实时属性走 `applyPlaybackConfig`，构造期参数（硬解/缓冲）走同内核本地重建，右侧显示当前值，0 新增 `PlaybackInfo`/`Playing`/`Stopped`，不改写持久化设置 |
| 片尾下一集提示 | 下一集提示除最后 30 秒外，当跳过功能已启用且 IntroDB 返回片尾区间时，进入片尾区间即显示；跳过卡片仍优先；跳过关闭时保持原 30 秒规则且零请求 |
| 音轨语言/记忆 | 设置页「音频」分组新增首选音轨语言与“记住上次音轨/字幕语言”；起播优先级：剧集偏好 → 首选语言 → 记住的语言 → 服务器默认音轨；手动选轨时写入按 `userId|serverUrl` 隔离的语言记忆（`emby_playback_preferences` 的 `v1|userId|serverUrl|language-memory`，仅语言标签，`rememberTrackLanguage=false` 时不读不写），不产生网络请求 |
| 播放信息浮层 | 内核、解码方式（`isDirectPlay` true=DirectPlay/false=转码，null 隐藏）、倍速、画面比例（FIT/ZOOM）、音轨（无选中隐藏）、字幕（关闭/名称）、帧率（`videoFrameRate > 0`）、真实分辨率（`videoWidth > 0 && videoHeight > 0`）、视频编码（`videoCodec`）、音频编码（`audioCodec`）、进度/时长（`durationMs > 0`）、渲染表面（surface_view/texture_view）、刷新率模式、动态范围（引擎真实值优先，否则片源标注）、音频规格/声道/直通；真实引擎统计追加视频/音频解码器名（Media3 `AnalyticsListener` / mpv `hwdec-current`）、视频/音频码率（Media3 `Format` / mpv `video-bitrate`、`audio-bitrate`）、丢帧数（Media3 `onDroppedVideoFrames` / mpv 丢帧属性），无真实值继续省略 |
| 进度条预览 | 首次拖动/方向键 seek 时懒加载一次 Emby 4.9 `Items/{itemId}/ThumbnailSet` 并在进度条上方显示当前时间点最近的预览帧（`EmbyImageUrlBuilder.seekPreview`，Coil 加载）；无预览数据静默隐藏，0 新增 `PlaybackInfo`/`Playing`/`Progress`/`Stopped` |
| 快进与播放保护 | 方向键连续同向快进按 750ms 窗口 1×/3×/6×/10× 步长加速并保持 500ms debounce；暂停恢复可选 `resumeRewindSeconds` 本地回退；`passoutProtectionMinutes` 无交互时抑制下一集提示与自动连播；下一集倒计时秒数读设置 `nextEpisodeCountdownSeconds`（默认 10） |

## 5. 数据与资源

- `PlayerMenu` 末尾追加 `SUBTITLES`、`AUDIO`、`AV`、`MORE`、`VERSIONS`、`QUALITY`、`DANMAKU`，保留 `EPISODES`/`CHAPTERS`（已移除未使用的旧 `TRACKS`/`SPEED_RESIZE`）；`PlaybackController.openMenu(EPISODES)` 仍触发选集加载，`closeMenu`/`nextEpisode` 逻辑不变；Emby `MediaSegments`/服务端 Intro 逻辑与相关状态/接口已删除，在线跳过见 `docs/skip-segments.md`。
- `PlayerSessionState`/`PlayerUiState` 追加默认字段 `seasonNumber`/`episodeNumber`（由 `PlayerItemContext` 真实派生）用于顶部剧集副标题；以及实时调节字段（`volumePercent/muted/audioDelayMs`、`hwDecPreference/resolutionPreference/bufferStrategyPreference/mpvTonemapPreference/mpvScalePreference/audioChannelsPreference/passthroughEnabled/nightMode`）、`availableVersions/currentMediaSourceId`、真实统计字段 `videoWidth/videoHeight/videoCodec/audioCodec`。
- 新增文案全部写入 `values/strings.xml`（仅简体中文资源，无多语言切换），键唯一且占位符一致。
- 单元测试：`PlayerPrototypeModelsTest` 覆盖焦点移动/夹紧、底部按钮槽位顺序（剧集 7 键 / 非剧集 5 键）与相邻集可用性、面板选项顺序与当前项、更多面板条件项（版本/画质）、字幕/音频/缩放实时调节行、播放信息真实字段与省略、倍速/帧率格式化、seek 增量与边界、副标题派生；`PlaybackEnhancementsTest` 覆盖实时本地调节零网络、本地版本切换 0 新增 `PlaybackInfo`/`Playing`、本地画质实时/重建、上一集下一集、DirectPlay 失败无服务端转码；`PlayerAutoHideTest` 继续通过。

## 6. 与原型/旧实现的差异说明

- 播放速度以底部 HUD 数值调节器（0.25–4.0× 步进 0.05×）替代原 10 档下拉（`PLAYER_AV_SPEED_SELECT_KEY`/`avSpeedSelectOptions`/`PlayerAvChoice.speed` 与 `PlayerTrackTag.SPEED` 已移除）；连续数值项统一由调节器承载，不再使用成对 ± 面板行。
- 原型中的占位数据（4K HDR、Dolby Atmos、码率、解码器名、丢帧、睡眠定时、画质转码档位）不伪造；码率/解码器/丢帧仅在引擎上报真实值时展示，其余按上表替换为真实能力；顶部只显示真实音轨徽章。
- 进度气泡按 `emby-player.html` 的 `.bubble { top: 76px }` 放在进度条与按钮行之间（空隙 100px 内），不遮挡元信息行。
- 原型 4s 自动隐藏不采用，继续使用既有 5s 契约以通过既有测试。
- 旧跳过片头玻璃胶囊与 `MediaSegments`/服务端 Intro 逻辑已彻底移除；片头/片尾跳过改由 `docs/skip-segments.md` 的 `SkipSegmentCard` 与进度条刻度承载；下一集提示卡布局沿用，触发条件加入片尾区间（见 §4 表）；错误页改为 `PlayerErrorState` 固定深色环境光舞台 + 白卡焦点胶囊按钮（见 §2）。
- 轨道下拉弹层（`emby-dialog.html`）：原型 `backdrop-filter` 模糊以不透明 `#26262B` + 1px 白 10% 描边 + 阴影近似；弹层不跨越触发器行之外对齐，内部滚动为手算平移（无惯性/回弹），选中项仅对勾 + 8% 白微亮底，焦点白卡与面板行同规则。`subtitle:off` 选择后保持面板打开（与下拉选择一致，仅 Toast）。

## 6.5 预告片模式

- `PlayerActivity` 额外接受 `trailerUrl` + 可选 `trailerTitle` extras（`newTrailerIntent`），由 `PlayerViewModel.startTrailer` 使用独立 `PlaybackController` + `TrailerPlaybackRepository` 启动：合成直放 plan、空服务端身份、`reportPlaying/Progress/Stopped` 全部本地成功无 HTTP；不写 `PlaybackPreferences`、不启用下一集/跳过/Trakt/弹幕/seek 预览（`syncDanmakuItem` 跳过）。界面、按键、焦点、字幕样式与 Panels 复用同一播放页；详见 `docs/trailer.md`。

## 7. 在线字幕 / 弹幕搜索弹窗

- `PlayerSubtitleSearchDialog`（在线搜索字幕）继续使用 `feature/player/PlayerSearchDialogUi.kt` 按 `trakt-rating-appletv.html` 的 Apple TV 玻璃材质弹窗风格重做；网络/状态/回调契约与 `PlayerViewModel` 不变。
- `PlayerDanmakuSearchDialog`（搜索弹幕）按 `emby-danmaku-search.html` 独立重做（`PlayerDanmakuSearchUi.kt` + 纯模型 `PlayerDanmakuSearchModels.kt`，规范详见 `docs/danmaku.md`「搜索弹幕弹窗」）：左对齐标题、关键词 + 搜索、季/集步进器 + 取消（电影隐藏季集并合并取消）、摘要行、固定高 400 设计 px 结果容器与五种状态（未搜索/搜索中/有结果/无结果/失败）、候选行「来源 · 集标题 / 条数 · 更新时间 / 匹配度 / 已加载胶囊」、白卡焦点 + 22 渐隐滚动与 D-pad 行结构焦点模型。面板触发行右侧显示「未加载」或「已加载 · 来源 · N 条」（未加载 38% 白）；加载候选后 Toast「已加载 N 条弹幕」。
- 字幕弹窗（Apple TV 面板）：`BoxWithConstraints` 按 `scale = min(maxWidth/1920, maxHeight/1080)` 建立 `PlayerMetrics`，宽 1010 设计 px（圆角 56、padding 左右 64 / 顶 58 / 底 54、`rgba(38,38,42,.90)` 玻璃底 + 1px 白 12% 描边 + 深投影；Compose 无 backdrop-filter 用半透明深色近似）；全屏 55% 黑遮罩；打开时面板 `scale .94→1` + 上移 46 设计 px + 淡入（0.55s `cubic-bezier(0.32,0.72,0,1)`），`LocalTvMotionEnabled=false` 时 0ms 直接到位。
- 字幕标题 56/700 居中（字距 -0.01em）；副标题（caption）26/500 白 60%，按状态切换：搜索中文案 /「共 N 条结果」(=`player_search_dialog_result_count`) / 原提示文案。
- 字幕输入框：自绘 `BasicTextField` 玻璃胶囊（圆角 30、白 10% 底、34/600 文字 / 34% 白占位符），聚焦变白卡黑字 + scale 1.02 + 投影（阴影仅聚焦升起、失焦当帧 `snap()` 归零）；DPAD_CENTER/Enter/OK 抬起时调起系统 IME（短按行为与 `TvTextField` 一致）；busy 时仅拦截 `onValueChange`/回调，输入框保持可聚焦。
- 字幕弹窗底部动作行 24 间距居中：`语言：{当前}`（非「全部」时以白色 3px 内描边 + 16% 白底标 selected；主题禁用蓝色）/ `搜索` / `取消`；动作胶囊高 88、圆角 44、水平 padding 58、文字 32/600，聚焦白卡黑字 + scale 1.13（340ms `cubic-bezier(0.3,1.35,0.5,1)`）+ 投影；busy 时语言/搜索置灰（alpha 0.45、不可聚焦）。
- 字幕结果行：高 ≥118、圆角 30、白 10% 底、padding 32/20、行距 20；标题 30/600 + 副行 22/500（release + 语言/格式 + 下载量），聚焦白卡黑字 + scale 1.13 + 投影，前后景颜色同一 220ms 动画；下载中的行以 3px 白色内描边 + 16% 白底标 selected，busy 时不可点击但仍可聚焦（保持焦点不丢）。
- 字幕列表 `heightIn(max = 440 设计 px)` + `verticalScroll`，滚动容器占满面板全宽、内容左右留 64 设计 px，使 1.13 缩放不越出面板；错误文案红色 26/500 居中显示在列表上方；加载中/空态用居中 28/500 白 60% 文案。
- 字幕弹窗初始焦点仍落在主输入框（逐帧重试 20 次），BACK/外部点击/BACK 回调沿用 `onDismiss`；无蓝色、无系统 Toast、无 `RenderEffect`。
