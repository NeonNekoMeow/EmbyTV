# 实现细则参考（自 AGENTS.md 拆出）

优先级：`AGENTS.md` > 本文件与各专题文档 > `docs/agents-archive.md`（归档，仅查历史细节）。冲突时以 AGENTS.md 与对应专题为准。本文件只是原本写在 AGENTS.md 的细则原文，供定位到具体实现；硬约束条目仍在 AGENTS.md。

## A. 登录、会话与服务器切换
- **`ServerUrlNormalizer`**（唯一规范化）：trim、补 `http://`、仅 http/https、`HttpUrl` 校验、去尾 `/` 保留 base path、非法抛 `IllegalArgumentException`。
- **`ServerAddressPortParser`**：`splitPortFromAddress`（IPv6 仅 `[::1]:8096`）、`splitPortFromPastedValue`（仅带协议粘贴）、`sanitizePortInput`（数字≤5）、`compose`（端口字段>地址内嵌>方案默认 http 8096/https 443，非法返回错误不发请求）；已保存回填用 `savedServerDefaultPortFor`（http 80/https 443）。
- **`SessionManager`**：`authState` 三态 `Unauthenticated/Authenticating/Authenticated`；`restoreState`；`loginEpoch`；`launchSession`（`Loading/None/Saved`）/`launchExpired`；`pendingSwitchServerUrl` 一次性消费；`switchServer(url)` 复用单飞 logout（先发布目标再清理），普通 `logout()` 清空目标；`EmbyTvApplication.onCreate` 只调一次 `start()`；`LaunchTimeouts(connect=8_000, overall=12_000)`。
- **连接流程**：`compose`→`connectServer`→切服务器清旧会话与缓存→`GET /System/Info/Public`（120s 缓存 `server:public:{url}`，失败不缓存）→成功 Toast“已连接：{serverName}”+记录 `SavedServerStore`→同流 `GET /Users/Public`（60s 缓存 `login:publicUsers:{url}`）进 `USERS`；用户列表失败不阻塞（错误行+重试+手动输入+返回）。连接中按钮“连接中…”且 `onClick=null` 仍可聚焦，原子锁防重复。
- **登录**：`POST /Users/AuthenticateByName` body 精确 `{"Username","Pw"}`；`HasPassword=false` 仅 `allowEmptyPassword=true` 时空密码直登（失败进 `PASSWORD`）；`login(autoLogin=true, allowEmptyPassword=false, beforeAuthenticatedPublish)`；`autoLogin=false` 先清持久化会话再内存会话并写 `auto_login_enabled=false`；成功后先清内存密码→SUCCESS 过渡（~900ms）→发布 `Authenticated`；原子锁防连点，失败仅提示手动重试。
- **冷启动**：无 token→`Unauthenticated`；有 token 只调一次 `GET /Users/{userId}`：2xx→Authenticated；401→清会话（保 deviceId/已保存列表）、`setAutoLogin(false,"")`、清缓存、`loginEpoch+1`、启动 `auth`；其他失败→`Failed(对应错误)` 只手动重试，不自动重试不清 token。
- **登出**：防连点（按钮“退出中…”禁用）→`POST Sessions/Logout`→无论结果 `clearSession()`（保 device_id）、`TtlCache.clear()`、`activeServerUrl=null`、`Unauthenticated`、`restoreState=Idle`、`setAutoLogin(false,"")`、清 Coil 内存→登录页 `SERVER`。
- **`SavedServerStore`**（`emby_saved_servers`）：最近优先最多 8 条；仅探测/登录成功记录；`clearSession` 不清；手动登出与 401 关闭自动登录；`lastConnectedLabelRes` 区分今天/1 天前/N 天前。
- **登录页**（`LoginHtmlStyle.kt`/`LoginIcons.kt`）：
  - 五步 `SERVER/USERS/MANUAL/PASSWORD/SUCCESS`。
  - 固定黑底+彩色环境光、白卡反色焦点（尺寸/缓动见 `docs/agents-archive.md`）、内容列 500dp、页内 Toast 顶部 30dp（不用系统 Toast）。
  - `USERS` >5 用户用 `TvLazyRow`；`PASSWORD` 自动登录行整行唯一焦点（默认开启、同会话切用户重置）；`loginInitialFocus` 纯函数。
  - BACK 逐级（PASSWORD→USERS/MANUAL、MANUAL→USERS、USERS→SERVER、SUCCESS 忽略、SERVER Toast 不退出），进行中 BACK 取消 Job。
  - `loginEpoch` 变化重置 SERVER 并清输入（保留 savedServers），同 epoch 配置变化保留输入；密码仅内存即清。
- **快速切换服务器页**（`servers`）：列出已保存服务器（当前绿点/“当前”，初始焦点当前/首条），选当前仅 Toast，选其他 `switchServer`；空列表显示说明+返回+关于服务器；首页/媒体库服务器胶囊打开；`MainActivity` 传 `pendingSwitchServerUrl` 给 `LoginRoute`，登录页 `connectPendingSwitchServer()` 消费一次；关于页「关于服务器」入口。

## B. 播放器细则

### B.1 字幕与音轨选择
- Media3 `onCues` 保留原始 `CharSequence`（禁止 `toString()`）与布局字段（含 bitmap 字幕，如 PGS）为 `SubtitleCue` 写入状态；`PlayerScreen` 在视频上用不可聚焦 `SubtitleView` 渲染，参数来自起播快照，底/顶 padding 0.08/0.80（HUD 可见且底部 0.40）；正延迟延迟显示/清除。
- ASS 提示由 `SubtitleSupportPolicy`/`shouldShowAssOverrideHint` 判定（外挂 srt/vtt、mpv 不提示），mpv 由 libass 直绘；`shouldOfferMpvSwitch` 仅在 Media3 选中 ASS/SSA 字幕时提供 `sub:mpv_switch` 一键本地切 mpv 行；`assMpvSwitchMode=AUTO` 且 `kernel=AUTO` 时 Media3 首次选中 ASS/SSA 自动本地切 mpv（同 plan，0 新增 `PlaybackInfo`）。
- **初始轨道选择**（`TrackSelectionPolicy`）：音轨为剧集偏好 → 首选语言（`audioLanguagePreference`）→ 记忆语言 → 服务器默认（评论/解说轨仅无普通轨匹配时选用）；字幕为显式偏好（关闭/指定）→ 首选语言 → 备用语言（`subtitleLangBackup`）→ 记忆语言；`showForcedSubtitles` 控制 forced 轨参与；`preferEmbeddedSubtitles` 决定内嵌/外挂排序；手动选轨写入按 `userId|serverUrl` 隔离的语言记忆（`rememberTrackLanguage` 关闭时不读不写，仅存规范化语言标签）。
- **字幕外观**：`subtitleStyle=DEFAULT/OUTLINE/TRANSLUCENT_BG/PURE_WHITE/CUSTOM`，`CUSTOM` 时使用 `subtitleColor`（白/黄/青/绿）、`subtitleBackgroundOpacityPercent`、`subtitleOutline`（无/细/中/粗）；延迟/字号/位置/样式与自定义外观在播放中实时生效（面板与设置共用，0 网络）。

### B.2 本地能力
- 范围：选轨、倍速、比例/FIT-ZOOM/缩放、音量、字幕延迟/字号/位置/样式/自定义外观/ASS 覆盖、mpv 音频延迟、硬解/分辨率/缓冲/tone mapping/缩放算法/运动插值/声道/直通/夜间压缩、mpv 画面亮度/对比度/饱和度/伽马（构造期参数同内核本地重建）、本地版本切换、章节 seek、长按 2×/回退、真实统计（含解码器名/码率/丢帧，清单见 `docs/player-prototype.md`）。
- 连续数值（字幕延迟/字号、音量、mpv 音频延迟、画面缩放、播放速度、mpv 亮度/对比度/饱和度/伽马）通过底部 HUD 数值调节器（`PlayerStepperUi.kt`/`PlayerStepperModels.kt`，10 项）调整，整数步序号存储，实时生效。

### B.3 上一集 / 下一集
- **入口**：仅底部圆形按钮区播放暂停两侧（剧集 7 键、非剧集 5 键），`episodeNeighborAvailability` 判断，不可用/切集中置灰可聚焦但 `onClick=null`；响应 `KEYCODE_MEDIA_PREVIOUS/NEXT`。
- **跨季剧集**：`GET Shows/{seriesId}/Episodes` 60s 缓存每系列每会话最多 1 次。
- **切集**：锁→取消旧上报→旧 Stopped 一次→释放→新 PlaybackInfo→Playing→单一循环。
- **下一集触发**：`nextEpisode` 解析一次，进度回调仅内存判断（（剩余 <30s 或进入已获取的 IntroDB 片尾区间）&& 有下一集 && 未弹过 && 自动连播开启 && 跳过卡片未显示；`NextEpisodePromptPolicy`）。
- **预取**：仅提示显示时预取一次 `fetchPlan`（每集仍至多一次 PlaybackInfo，不发 Playing/Progress，失败静默，起播不预取），切集优先复用。
- **倒计时**：卡片秒数来自设置 `nextEpisodeCountdownSeconds`（5/10/15/30/60，默认 10），取消后不再弹。
- **开关与保护**：关闭自动连播不弹不切不预取；`passoutProtectionMinutes`（0/60/120/180）到期且无用户交互时不弹提示/不自动连播（`noteUserInteraction` 重置空闲计时）。
- **暂停回退**：用户暂停后恢复可选 `resumeRewindSeconds`（0/3/5/10/15/30）本地回退，0 新增 PlaybackInfo。

### B.4 seek 预览与真实统计
- **seek 预览**：首次拖动/方向键 seek 时才懒加载一次 `GET Items/{itemId}/ThumbnailSet?Width=320&MediaSourceId=…`（Emby 4.9+ 生成的 BIF 预览，404/空集记失败不重试），按 `PositionTicks` 选最近帧并经 `EmbyImageUrlBuilder.seekPreview` 由 Coil 加载；每播放项最多 1 次元数据请求、不产生 PlaybackInfo/Playing/Progress/Stopped，无数据静默隐藏。
- **连续快进**：方向键连续同向快进按 `RepeatedSeekStepTracker`（750ms 窗口内 1×/3×/6×/10× 步长）加速并保持 500ms debounce。
- **真实统计**：补全 `videoDecoderName/audioDecoderName/videoBitrateBps/audioBitrateBps/droppedVideoFrames`（Media3 `AnalyticsListener` + Format bitrate；mpv `hwdec-current`/`video-bitrate`/`audio-bitrate`/丢帧属性），无真实值仍隐藏。

### B.5 偏好与扩展能力
- **`PlaybackPreferences`**（独立 DataStore `emby_playback_preferences`，key `v1|{userId}|{serverUrl}|series:{seriesId}` / `v1|{userId}|{serverUrl}|item:{itemId}`；语言记忆单独 key `v1|{userId}|{serverUrl}|language-memory`）：保存音轨/字幕（含关闭）/倍速/画面/缩放/分辨率/硬解/缓冲/tone mapping/缩放算法/声道/直通/夜间压缩/画面亮度/对比度/饱和度/伽马与末次音轨/字幕语言（仅标签）；起播与同剧切集合并（引擎创建前）；不含音量/延迟；不写全局设置；退出/重置/登出不删；首次读取整表缓存内存，保存即时更新内存并 300ms 合并为单次 DataStore edit（单写协程串行，编辑前合并最新持久化表），`stopAndRelease()` 调 `flush()` 落盘。
- **片头片尾跳过**（`docs/skip-segments.md`）：默认 `OFF` 零请求；仅 `engine.seekTo`，0 新增请求；每播放项查询一次；进度条按 IntroDB 片段绘制 `SkipBarMarkers`（≥2s 区间，片头绿/片尾白半透明，无章节刻度）；提示卡片 `SkipSegmentCard` 默认焦点「立即跳过」；与下一集提示互斥且跳过优先；其余规则见文档。
- **弹幕**（`docs/danmaku.md`、`docs/akdanmaku-fork.md`）：`core/danmaku/` 自带 AkDanmaku fork 渲染引擎 + 外部播放时钟 + 不可聚焦覆盖层 `PlayerDanmakuOverlay`；独立配置 DataStore `emby_danmaku_config`（默认关闭；不随设置重置/登出清除）；通用弹幕 HTTP 契约与 `danmu_api` 自动回退（404/401 负缓存 10 分钟），弹幕独立 OkHttp（搜索/匹配总预算 15s、评论 60s、`ExternalRequestLimiter`、≤10MB、≤20000 条）；「更多」面板 `more:danmaku` 打开 `PlayerMenu.DANMAKU`，含开关/手动选择/重试/显示区域/不透明度/字号/速度/密度/类型/时间偏移；手动搜索弹窗 `PlayerDanmakuSearchUi.kt`；所有显示设置本地实时生效，不触发 `PlaybackInfo`/播放器重建/网络（手动搜索/加载除外）；预告片模式跳过弹幕。
- **Trakt**（`docs/trakt-scrobble.md`）：仅 Emby→Trakt start/pause/stop；凭据仅 BuildConfig（空=零请求）；独立栈+限流+脱敏日志；token 独立 DataStore 不随重置/登出清除；`PlaybackController` 末尾追加 `traktScrobbleSink = NoOpTraktScrobbleSink`；不改变 PlaybackInfo/Playing/Progress/Stopped 次数；规则见文档。
- **在线字幕**：`core/subtitles/` 存 `opensubtitles_api_key`（或 BuildConfig）；独立栈+限流；下载链接同域校验+重定向复检、10MB 限制；字幕面板 `sub:online`→`PlayerSubtitleSearchDialog`；`addExternalSubtitle` 仅本地加入 `file://` 流，0 新增请求。
- **播放页 UI**（`docs/player-prototype.md`）：模态面板、字幕单选、下拉弹层、底部 HUD 数值调节器、跳过卡片、三区焦点、BACK 优先级、`PhosphorBoldIcons`、`PlayerMenu` 末尾追加 `SUBTITLES/AUDIO/AV/MORE/VERSIONS/QUALITY/DANMAKU`，全部要求以该文档为准。
- **预告片播放**（`docs/trailer.md`）：详情页 ACTIONS 第 6 项按标题/年份生成查询词，经免 Key 的 YouTube InnerTube 搜索（Piped→Invidious 兜底；空查询零请求）；选中结果后经多个 InnerTube 客户端 profile 解析渐进直链（Piped→Invidious 兜底；同一外部短超时 + `ExternalRequestLimiter`，逐个回退，失败 `RESOLVE_FAILED`），以 `PlayerActivity` 预告片 extras 复用同一播放页；独立 `TrailerPlaybackRepository` 返回合成直放 plan，0 `PlaybackInfo`/`Playing`/`Progress`/`Stopped`、不写 `PlaybackPreferences`、不启用下一集/跳过/Trakt/弹幕/seek 预览。

## C. 设置中心细则

### C.1 设置页
- 代码位于 `SettingsGroups.kt`/`SettingsScreenUi.kt`/`SettingsHtmlComponents.kt`；7 分区：播放/视频/音频/字幕/界面/网络/账户。分组内容：播放（内核、自动连播/快退/防睡/倒计时、片头片尾跳过、弹幕、弹幕服务弹窗）；视频（解码、画面、高级含 mpv 只读 vo 与亮度/对比度/饱和度/伽马）；音频（首选音轨语言/记住语言、声道/直通/offload、音量/音频延迟/夜间）；字幕（语言/备用/强制/内嵌、样式/颜色/背景/描边/字号/位置/ASS 覆盖/ASS→mpv/延迟）；界面；网络；账户（资料、元数据与评分三 Key、Trakt 账户/同步/数据中心、数据：清搜索/清历史/重置/切换用户/上传日志/清图片缓存/退出）。
- 视觉：固定深色 `#07070A`+环境光、白卡反色焦点、前景与背景同 200ms 动画、`LocalTvMotionEnabled=false` 0ms；禁 `STAGE_BG` 边缘遮罩与 `compositingStrategy=Offscreen+DstIn`。
- 弹窗：`usePlatformDefaultWidth=false`+`ConfigureSettingsDialogWindow()`。
- 焦点：侧栏页签独立 `FocusRequester`（获焦只改 `selectedSection`），`lastRowKeyBySection`/`dialogReturnRowKey`；4 个 `BackHandler` 优先级。
- 提示：`IMAGE_CACHE_CLEARED` 单次保留，新增提示走 `uiState.toast`；`settings.theme` 仍作用其他页面；其余视觉/交互细节见归档 §19b。

### C.2 禁用行、懒加载与网络
- **禁用行**：`MPV_ONLY_SETTING_KEYS = video/hdr, video/tunnel, video/non_secure, audio/delay_slider, video/brightness_slider, video/contrast_slider, video/saturation_slider, video/gamma_slider`，仅 `kernel=MPV` 可用（否则灰显不可聚焦，胶囊“仅 mpv 生效”）；条件禁用：`skipIntro/skipOutro` 仅 `skipMode!=OFF`、`skipCountdown` 仅 `COUNTDOWN`、字幕颜色/背景/描边仅 `subtitleStyle=CUSTOM`；`firstFocusableRowKey` 跳过禁用行；滑块 LEFT/RIGHT 单次增量夹紧。
- **懒加载**：账户/网络懒加载 `GET Users/{userId}`（120s，失败降级+可聚焦重试）；`GET System/Ping` 手动、in-flight 防连点、延迟从取许可后计时；在线需 INTERNET+VALIDATED。
- **负载**：进入设置仅 `GET System/Info`（120s 缓存 `settings:system-info:{serverUrl}`）；切账户最多 1 次 `GET Users/{userId}`；0 PlaybackInfo；网络类型/本机 IP 纯系统 API（`NetworkTypeProvider` 默认 `NONE`，IP 在 `Dispatchers.IO`）。

### C.3 账户分组与动作
- **Key 行**：`sources/tmdb_key`/`mdblist_key`/`opensubtitles_key` 三个 Key 行（不回显；`ApiKeyEditorDialog` 见 `docs/api-key-dialog.md`；独立 DataStore 不随重置/登出清除；DataStore > BuildConfig；TMDB 32 位十六进制、MDBList 25 位、OpenSubtitles 16 位；TMDB/MDBList 保存/清除 `invalidateCache()`）；预告片免 Key（InnerTube 搜索与解析，`docs/trailer.md`），设置页无 YouTube Key 行。
- **Trakt**：`trakt/account`（`TraktAuthDialog`）+ `trakt/scrobble_enabled` + `trakt/hub`（仅已连接可操作，进入 `AppRoutes.TRAKT` 数据中心；`SettingsUiState` 追加 `traktConfigured/Connected/ScrobbleEnabled/Auth`，仅打开弹窗后轮询）。
- **动作**：`clearImageCache` 3s 冷却；`exportLogs` in-flight+`LogExportResultDialog` 不泄露异常；`about/upload_logs` 确认后上传（见 AGENTS §4.3）；`requestLogout/confirmLogout`（危险确认默认取消→`logout()`+清 Coil 内存）；`clearWatchHistory`（≤20 页/2000 条串行 DELETE `markUnplayed`、失败计数继续、`truncated`、完成失效 `home:` 前缀、危险确认默认取消、Toast 真实数量、不吞 `CancellationException`）。

### C.4 ViewModel 契约
- `SettingsViewModel` 既有契约/`SettingsUiState` 字段保留；`start()` 不额外发异步 HTTP；新依赖末尾追加纯 JVM 默认参数。
- Key 弹窗/Trakt/弹幕配置/日志/系统信息/观看历史由 `feature/settings` 同包普通控制器（`ApiKeyEditorController`/`TraktAccountController`/`DanmakuConfigController`/`LogsController`/`SystemInfoController`/`WatchHistoryController`）持有并委托；ViewModel 保留 `_uiState` 汇总、事件发射与所有公开签名，不引入改变同步断言的异步 `combine`/`stateIn`。
- 检查更新必须诚实（当前版本+未配置在线更新源+`adb install -r`，不伪造“已是最新版本”）；开源许可列全依赖（含 AkDanmaku/libGDX/Ashley、Jellyfin FFmpeg GPL-3.0、libmpv GPL-2.0+）。

### C.5 屏保
- `IdleSaverController`（注入 clock+scope，单 Job，0=永不启动，`notifyInteraction()` 只更新 deadline、计时 Job 仅在未启动或需要重排时重建，`onStop` 暂停隐藏、`onStart` 重置）；`MainActivity.dispatchKeyEvent` 刷新并消费按键。
- 纯黑全屏 + `HH:mm` 本地时钟每分钟刷新，无网络无蓝；`PlayerActivity` 不启用。

### C.6 关于页（`docs/about-prototype.md`）
- 入口：服务器切换页 `servers` 内「关于服务器」按钮（`onOpenAbout`）→ `AppRoutes.ABOUT`；首页/媒体库/搜索/片单顶栏无「关于」按钮。左栏三个动作（检查更新/开源许可/导出日志）；真实版本/内核（含 FFmpeg 音频扩展）/设备数据，无服务器行；`moveAboutFocus` 纯函数；本地 0 HTTP；BACK/OK 返回上一页（回到 `servers`）。

## D. 各页面细则

### D.1 首页（`docs/home-prototype.md`）
- 行序：继续观看→接下来看→最新添加-{库}。
- 显示偏好：`applyHomeDisplayPreferences(rows, layout, hideWatched, mergeContinueWatching)` 纯函数；`LIBRARY_FIRST` 仅移非空非占位 latest 行；`mergeContinueWatching` 本地按 `seriesId` 合并继续观看中的同一剧集，保留最近一条；`hideWatched` 本地过滤 `isPlayed` 并隐藏空行。settings combine 在网络 flow 下游，绝不触发 `loadHome()`。
- 顶栏：服务器胶囊→`servers`（页内可进关于）、媒体库→首库或 Toast、搜索、片单→`watch`、刷新 3s 冷却、设置。
- 焦点：`dataVersionForFocus` 只恢复一次焦点。
- Hero 播放：电影与分集映射候选直接以 `playItemId` 起播；Series 且 `playItemId` 仍为剧集 id 时先经 `DetailRepository.getSeriesEpisodes`（60s 缓存）解析可播放分集（进行中→首个未看→首集，正片季优先）再起播，解析中防连点，失败回退详情页。
- 详情跳转：`Episode && seriesId!=null` 详情跳所属剧集（`homeDetailTargetId`）。
- Hero 元信息：分集映射出的剧集 Hero 元信息按需经 `DetailRepository.getItem` 补齐（每剧一次、in-flight 去重、失败不重试，写 `heroSeriesMetadata` 合并）。
- Hero Logo：以 TMDB Logo 为主（`images.logos` 选 PNG，中文→英文→无语言→其他，失败/无则回退 Emby Logo，均无用文字 Logo），Logo 下方显示片名；不显示分辨率徽标。

### D.2 详情（`docs/media-detail-tmdb.md`）
- 数据：Emby 源 + TMDB/MDBList 独立栈（24h 持久缓存、失败不缓存、Key 变更清缓存、`mergeDetailRatings` 优先级 MDBList>TMDB>Emby）。
- 布局：下方自定义 Layout 全高滚动；剧集媒体信息取当集（缺回退剧集）。
- 相关推荐：`RECOMMENDATIONS`（命中缓存 10 分钟/未找到 2 分钟，不触发 PlaybackInfo）。
- 标题区：以 TMDB Logo 为主（无/失败回退 Emby Logo，均无则原大标题），Logo 下方显示片名（单集不显示 Logo）。
- 焦点：`TOP→ACTIONS→[SEASON]→选集/版本→CAST→RECOMMENDATIONS→INFO`。
- 操作：ACTIONS=6（播放/想看/收藏/已看/评分/预告片）；想看写 Trakt watchlist（未连接 Trakt 置灰并 Toast）、收藏写 Emby `FavoriteItems` + Trakt collection 双写、已看写 Emby `PlayedItems` + Trakt `sync/history` 双写、评分写 Trakt 1–10/清除弹窗；各写操作 in-flight 锁、失败仅页内 Toast、成功后本地更新并精确失效（详见 `docs/trakt-scrobble.md` §8）；分享仍移除。预告片（第 6 项）打开页内预告片选择弹窗（免 Key InnerTube 搜索结果，加载/错误/空态 + 重试/关闭，失败仅页内错误提示）；选中后解析直链并交 `onPlayTrailer` 打开 `PlayerActivity` 预告片模式，0 `PlaybackInfo`（详见 `docs/trailer.md`）。

### D.3 媒体库（`docs/library-prototype.md`）
- 筛选：类型页签数据驱动；类型下拉 `GET Users/{userId}/Items/Filters`（120s，失败降级空）；排序四组。
- 缓存：`library:page:{userId}:{libraryId}:{scope}:{startIndex}`；`selectKind/Genre/Sort` 重置分页并 `StartIndex=0`；`refresh()` 3s 冷却仅清本库前缀。
- 页签记忆：`rememberLibraryTab=true` 时经独立 `emby_library_view_state` DataStore 按 `userId|serverUrl|libraryId` 记住并恢复 kind/kindGenre/genre/sort（本地 0 网络，设为 false 不读不写）。
- 分页与焦点：末尾 10 项触发 `onLoadMore()`；焦点 `LibraryArea.TOP/CHIPS/TOOLS/GRID` + 纯函数，弹层焦点锁定，`focusRestoreToken`+`focusedItemId` 恢复。

### D.4 搜索（`docs/search-prototype.md`）
- 结构：一级 Tab；筛选仅全部/电影/电视剧（不做人物）。
- 查询：追加 `StartIndex` 与 `SEARCH_FIELDS`；`LibraryRepository.search` 返回 `SearchPage`；`loadMore()` 预取/去重/单锁/旧页丢弃；`retryToken` 强制同词重发。
- 历史：`SearchHistoryStore`（按 userId 隔离、≤12 条 MRU、0 网络）仅点击结果进详情时记录；空查询显示最近搜索回填；`clearSearch` 清当前用户历史。
- 榜单（`core/leaderboard/`）：空查询最近搜索下方四行——豆瓣电影（`movie_weekly_best`）、豆瓣剧集（`tv_chinese_best_weekly` + `tv_global_best_weekly` 轮转合并去重，必须带 `Referer`）、Trakt 热门电影与 Trakt 热门剧集（公开 movies/shows trending，`TRAKT_CLIENT_ID` 空则两行零请求）；失败/空/未配置隐藏对应行；`ExternalRequestLimiter` + 独立栈，`leaderboards_v1.json`（version 2，四个 key）24h 按行成功才写缓存（豆瓣剧集单边成功展示但不写）；点击按 provider id / 标题+年份解析 Emby 条目跳详情（`detail:external-match` 独立缓存 key），未入库/失败只页内 Toast，不写搜索历史；刷新强制重拉四行且单飞。
- 输入与返回：短按 OK 软键盘、长按 ≥500ms 系统 IME；BACK 软键盘→搜索页签→首页。

### D.5 启动页（`docs/splash-prototype.md`）
- 状态：六态无 update（`boot`→`connect`→`ready`/`fail`/`auth`/`first`）；有已保存服务器则 boot 后交登录页。
- 行为：`SplashViewModel` 0 网络；`MainActivity` 在 `launchFinished=false` 只渲染 `SplashScreen`；固定深色；仅 `first`/`fail` 有按钮，BACK 全消费不退出；旧 `SessionRestoreScreens` 已移除。

### D.6 片单（`docs/watch-hub.md`）
- 路由与入口：`AppRoutes.WATCH_HUB = "watch"`；顶栏第 4 页签「片单」；页内分段 tab 最近观看/收藏/想看/在看（Trakt 未连接时隐藏后两个，不发起 Trakt 请求）。
- 最近观看：`getHistoryPage`（`Filters=IsPlayed`，客户端再按 `Played==true` 过滤，30s 缓存 `history:page:{userId}:{start}`）。
- 收藏：`getFavoritePage`（`Filters=IsFavorite`、`Movie,Series`、`SortName/Ascending`，客户端再按 `IsFavorite==true` 过滤，30s 缓存 `favorites:page:{userId}:{start}`）；详情页收藏/已看写成功后 `invalidateAfterUserDataChange` 追加失效 `history:` 与 `favorites:` 前缀。
- 想看/在看：Trakt `fetchWatchlistEntries()`/`fetchPlaybackEntries()` 仅选中且未加载时请求一次；卡片 TMDB 海报（`TmdbArtworkLoader` 仅可视卡片）、点击经 `findLibraryItemForRecommendation` 解析 Emby 条目后跳详情，失败/未入库页内 Toast；`resolvingEntry` 防连点。
- 处理：每 tab 独立分页守卫/30s 缓存/`FocusMemoryStore` key（`recent`/`favorites`）；切 tab 取消在途 Job + 序列号丢弃过期结果；`refresh()` 3s 冷却只清当前 tab（Emby 前缀失效/Trakt 重拉）。
- 布局与焦点：固定 6 列；分段 tab 行（OK 确认切换，LEFT/RIGHT 仅移动）；焦点 `TOP/TABS/GRID`（加载/空/错态 GRID 为状态按钮），BACK 网格→tab 行→顶栏→`onBack()`。

### D.7 Trakt 数据中心（`docs/trakt-scrobble.md` §7）
- 路由 `AppRoutes.TRAKT = "trakt"`；入口：设置 → 账户 → Trakt 分组 `trakt/hub`（仅已连接可操作）→ `TraktHubRoute`。
- 6 个页签：继续观看（`sync/playback`）、想看（`sync/watchlist`）、我的列表（`users/me/lists`，可进入列表项）、热门（`movies|shows/trending`）、播出日历（`calendars/my/shows` 14 天）、观看统计（`users/me/stats`）；只读端点走 Trakt 独立外部栈与 60s 内存快照缓存；列表项按 TMDB/标题解析为 Emby 条目后跳详情，未找到/失败仅页内 Toast，不打开外部链接。
- 焦点：首次进入只聚焦一次返回；列表加载中回退返回、加载完成聚焦首条（空回退返回、失败聚焦重试）；关闭列表后回到对应列表行（不可见时回退首条列表或返回）。

## E. 日志上传细节
- 设置 → 账户 → 数据 `about/upload_logs` 先弹确认框，确认后上传与导出同源的脱敏内容（诊断日志 + 最近崩溃段，已脱敏）；`POST text/plain` 带 `X-File-Name`/`Accept: application/json`，上限 2MB；独立 OkHttp（5/15/15s + callTimeout 30s、无 Emby 拦截器、`retryOnConnectionFailure(false)`）+ `ExternalRequestLimiter`，不自动重试；响应需含非空 `id`；in-flight 锁，日志只记行数/字节/错误枚举，不记 URL/Token/日志正文。

## F. 网络、缓存、图片与日志细则
- **`EmbyAuthorization`+`EmbyAuthInterceptor`**：仅请求 origin 与 `session.serverUrl` 一致才附加凭据；第三方主机、登出后 Coil 图片请求不带 DeviceId/客户端身份；登录前仅 Emby 请求带基础头；跨主机重定向由 network interceptor 逐跳剥离 `Authorization`/`X-Emby-Token`/`X-Emby-Authorization`，跨主机 401 不触发会话过期。
- **`DeviceId`**：应用生成持久化随机 UUID（非 ANDROID_ID/硬件），跨登录登出保留，`Mutex` 保护。
- **`SessionStore`**：内存 `StateFlow<SessionSnapshot>` + `currentSnapshot()` 同步读；拦截器不得每请求 `runBlocking` 读盘；`saveSession`/`clearSession` 返回前发布快照。
- **`EmbyBaseUrlInterceptor`**：占位 baseUrl `http://emby.invalid/` 重写 scheme/host/port 并拼 base path；绝对 `@Url` 登录前接口不重写；无 serverUrl 抛 `IOException`。
- **超时与重试**：默认 connect 10s/read 20s/write 20s（`NetworkTimeouts`）；Retrofit API 调用整体 30s `callTimeout`（媒体流直连客户端不受限）；只读客户端 `retryOnConnectionFailure(true)`（GET/图片/Media3），变更客户端 `false`（仅 POST/DELETE）；无应用层重试，401/403/404/400 不重试，POST/DELETE 永不重试；外部栈 5/10/10s + callTimeout 15s（字幕下载与弹幕评论获取 60s，弹幕搜索/匹配链仍 15s）；TMDB/MDBList/IntroDB/Trakt/YouTube 预告片同等短超时。
- **TLS**：`TransportErrorClassifier` 将 `SSLHandshakeException(CertificateException)`/`SSLPeerUnverifiedException` 归 `TlsCertificate`（文案“服务器证书不受信任”）；不绕过证书校验。
- **401 与会话过期**：`EmbyUnauthorizedInterceptor` 仅对带 token 的 401 发 `SessionExpiryEvents`；`SessionManager` 仅在 `Authenticated` 且 token 匹配时幂等清理（清会话 / `TtlCache.clear()` / `loginEpoch+1` / `Unauthenticated`）；旧 token 迟到 401 不影响新会话；登录 401 仍 `InvalidCredentials`。
- **登出与上报超时**：`POST Sessions/Logout` 总体 3s，失败/取消仍 `NonCancellable` 本地清理，`loggingOut` 在 `finally` 复位；媒体流（`/videos/` 不区分大小写）独立客户端读超时 120s；`Sessions/Playing*` 每次整体 8s（`Stopped` 3s），超时静默丢弃不重试。
- **限流**：Emby 核心请求 `NetworkRequestLimiter` `Semaphore(4)`；`Sessions/Playing/Stopped` 独立 `Semaphore(1)` 专用路径（不排队共享许可，3s 总超时）；外部源（TMDB/MDBList/OpenSubtitles/IntroDB/Trakt/豆瓣榜单/YouTube 预告片/弹幕/日志上传）`ExternalRequestLimiter` `Semaphore(2)`。
- **外部源独立栈**：无 Emby 拦截器、短超时（5/10/10s；字幕下载与弹幕评论 callTimeout 60s、日志上传 5/15/15s + callTimeout 30s）、独立缓存；日志只记标签/方法/host/状态/异常类名/耗时（不记 URL/查询串/Key/头/体/message）；取消须取消 Call。
- **错误分类**：`InvalidServerUrl/Unreachable/NotEmbyServer/Timeout/TlsCertificate/InvalidCredentials/ServerError/InvalidResponse`。
- **`TtlCache`**（`core/network/cache/`）：线程安全、默认 100 条、LRU、可注入时钟；`put/get/invalidate/invalidateByPrefix/removeExpired/clear/size`；`ttlMillis>0`；读取不续期；前缀带分隔符。
- **TTL**（`EmbyCacheTtls`）：首页行 60s、Views 120s、详情/季/集 60s、分页第一页 30s、`/System/Info` 120s、`Items/Filters` 类型聚合 120s。
- **缓存策略**：未过期直接展示不重发；仅手动刷新或过期重拉；写成功后本地更新 StateFlow + 精确失效（不清全缓存、不重拉整页）。
- **首页 key**：`home:views:{userId}`、`home:resume:{userId}`、`home:nextup:{userId}`、`home:latest:{userId}:{libraryId}`；`loadHome()` 加载中/TTL 内一轮请求；`refresh()` 3s 冷却 + in-flight 忽略，仅清该用户 `home:` 前缀；失败不缓存不重试。
- **限流懒加载**：限流 4；首屏只并行 resume/nextup/前 5 库 latest；第 6+ 库由占位行可见触发（in-flight 去重）；单库失败不阻塞。
- **分页**：以 `(列表, StartIndex, Limit)` 去重；空列表/不足 Limit/已加载 ≥ TotalRecordCount 置 `canLoadMore=false` 后不再请求；ViewModel 串行化；`core/common/paging/PagedListGuard` 统一序列号/在途 Job 取消/`nextStartIndex`/`canLoadMore`/3s 刷新冷却与过期结果丢弃（Library/Search/WatchHub/Home/Detail 共用）；TMDB 卡片封面经每 VM 独立的 `TmdbArtworkBinder` 接入，无共享缓存。
- **搜索与并发**：搜索 500ms debounce + `flatMapLatest` + `distinctUntilChanged`；trim 空零请求。禁 `GlobalScope`、无界 `while(true)` 重试；WebSocket 仅前台退避 5/10/30/60s。
- **外部持久缓存**（`docs/external-cache.md`）：`filesDir/external_cache/*_v1.json`（tmdb/mdblist ≤500 LRU、leaderboards ≤20 LRU），24h 从写入起算不续期，损坏静默重建，失败/空/部分成功不缓存。
- **`EmbyImageUrlBuilder` 唯一入口**：Primary 350、Backdrop 1280、头像 300、`thumb`（无 Thumb tag 回退 Primary）、`logo` 800、seek 预览 `seekPreview` 320（`/Items/{id}/Images/Thumbnail?maxWidth=320&tag=…&PositionTicks=…&quality=90`，可选 `MediaSourceId`；无 API Key，凭据由拦截器注入）；无 tag 省略；保留 base path 并编码；非法参数抛 `IllegalArgumentException`；**禁止无 maxWidth 加载原图**。
- **Coil 缓存**：内存 15%、磁盘 `filesDir/emby_image_cache` 256MiB、24h 新鲜度索引 `filesDir/external_cache/image_freshness_v1.json`（sha256、≤5000 LRU，过期强制网络成功后续期）；`clearImageCache` 清内存/磁盘/索引；退出登录只清内存；Key 变更只清元数据缓存。
- **`DiagnosticLog`**：环形缓冲（1200 条/≤2000 字符/`droppedCount`）；logcat 仅 DEBUG；写入与导出各经 `LogRedactor.sanitizeText`；Throwable 只留类名；`EmbyNetworkLoggingInterceptor` 只记方法/脱敏 URL/状态/异常类名/耗时，绝不记头与体。密码/token 不进 URL/日志/Toast/异常。
- **崩溃日志**：`AndroidCrashLogging.install` 于 `EmbyTvApplication.onCreate`；`Download/EmbyTV/embytv-crash-*.txt`（10+ 走 MediaStore，失败回退私有目录），保留 5 份、同步落盘、逐行脱敏、不阻塞读 DataStore、不替换原崩溃流程；导出时追加最近崩溃段（再脱敏）。
- **导出日志**：仅用户显式触发（`AndroidLogExporter`），`embytv-log-<时间戳>.txt`，头含版本/设备/脱敏 DeviceId 与 serverUrl/条目数。
- **禁止服务端转码**（覆盖旧表述）：PlaybackInfo 请求恒 `EnableDirectPlay=true/EnableDirectStream=true/EnableTranscoding=false/MaxStreamingBitrate=1000000000`；`DeviceProfiles.forEngine` 最大化 DirectPlay，`TranscodingProfiles` 为空；`preferDirectPlay/playbackQuality/wifiOnlyHighDef/enableDirectPlay` 不再影响请求；忽略 `Transcode`/`TranscodingUrl`，始终 `DirectStreamUrl` 或本地拼 `/Videos/{itemId}/stream.{container}?Static=true&MediaSourceId=…&PlaySessionId=…`；`isDirectPlay=true`（plan 已移除 `transcodingUrl` 字段）；无 `MediaSources` → `NO_MEDIA_SOURCE`；删除转码/切轨重载/HLS 分支。
- **直放失败**：不请求转码；仅 `kernel=AUTO && MEDIA3 && 本集未用兜底` 本地一次切 MPV（同 plan/位置，0 新增 PlaybackInfo/Playing，复用上报循环，Stopped 最终一次）；显式内核/MPV 再失败进错误页（重试/切换内核）。
- **本地兼容**：mpv `audio-spdif=ac3,eac3,dts,dts-hd,truehd`，`AUDIO_OUTPUT` 错误同 plan 本地重建一次立体声 PCM（仅内存，不落盘），再失败 `MPV_AUDIO_OUTPUT`；Media3 用 FFmpeg 音频扩展；mpv 固定 `gpu-next`；不做本地视频重编码。
- **杜比/动态范围**（`docs/dolby-support.md`）：`DolbyFormats` 按 Emby 元数据识别 `DOLBY_VISION/HDR10/HDR10_PLUS/HLG/SDR`，仅 `Profile/ChannelLayout` 含 Atmos 才标 Atmos；plan/状态携带真实字段（未知 null）；浮层只展示真实值；`shouldShowDolbyVisionHint` 仅 Media3+片源 DV+引擎未报 DV。

## G. 独立配置与附属存储字段
- **弹幕配置**（`DanmakuConfigStore`，DataStore `emby_danmaku_config`，不存放在 `emby_settings`）：`enabled=false`、`serverUrl`/`apiToken`、`opacityPercent=100`(20–100)、`fontSizePercent=100`(50–200)、`speedPercent=100`(50–200)、`displayArea=HALF`、`densityPercent=100`(25–200)、`modeFilter=ALL`、`blockedKeywords`≤100、`blockedColors`≤50、`blockedUsers`≤100、`blockedRegexes`≤20（每条≤100 字符）、`timeOffsetMs=0`(-5000..5000)；不随设置重置/登出清除。
- **`SettingsStore` 快照读取**：`PreferencesSettingsStore` 在收集器首次发射或自身首次加载后置 `loaded`，此后 `snapshot()` 直接返回内存 `_settings.value`，不再读取 DataStore（仅未加载时 `safeData.first()`）。
- **`SettingsStore` 新字段**（末尾追加，按分组；默认值与键名以代码 `SettingsStore` 与归档 §19b 为准）：
  - 播放/内核：`kernel=AUTO`、`hwDec=AUTO`、`buffer=BALANCED`、`allowNonSecureDecoder=false`、`seekStepSeconds=10`、`defaultSpeed=1.0f`、`resumeRewindSeconds=0`、`passoutProtectionMinutes=0`、`nextEpisodeCountdownSeconds=10`
  - 画面：`resolution=AUTO_4K`、`refreshRateMode=MATCH_SOURCE`、`aspect=AUTO`、`zoomPercent=100`、`videoRenderSurface=SURFACE_VIEW`、`hdrOutput=AUTO`、`tunnelEnabled=true`、`mpvVideoOutput=GPU_NEXT`、`mpvGpuApi=AUTO`、`mpvTonemap=AUTO`、`mpvScaleAlgorithm=LANCZOS`、`mpvMotionInterpolation=false`、`videoBrightness/Contrast/Saturation/Gamma=0`（-50..50，仅 mpv）
  - 音频：`audioOutputChannels=AUTO`、`media3AudioPassthrough=true`、`mpvAudioPassthrough=false`、`audioOffload=true`、`nightMode=false`、`defaultVolumePercent=80`、`audioDelayMs=0`、`audioLanguagePreference=AUTO`、`rememberTrackLanguage=true`
  - 字幕：`subtitleLangBackup=OFF`、`showForcedSubtitles=false`、`preferEmbeddedSubtitles=true`、`subtitleStyle=DEFAULT`、`subtitleSizePercent=100`、`subtitlePosition=BOTTOM`、`assOverride=NO_OVERRIDE`、`subtitleDelayTenths=0`、`assMpvSwitchMode=MANUAL`、`subtitleColor=WHITE`、`subtitleBackgroundOpacityPercent=0`、`subtitleOutline=MEDIUM`
  - 界面/首页：`theme=DARK`、`motionEnabled=true`、`showItemTitles=true`、`homeLayout=STANDARD`、`screenSaverMinutes=15`、`hideWatched=false`、`mergeContinueWatching=true`、`rememberLibraryTab=true`
  - 网络/缓存：`wifiOnlyHighDef=true`、`maxCacheMb=128`
  - 跳过：`skipMode=OFF`、`skipIntro=true`、`skipOutro=true`、`skipCountdownSeconds=5`

## H. 播放器：进度上报、交互、切集与统计细则
- **`PlaybackInfo` 与进度**：`PlaybackInfo` 仅起播一次（in-flight 保护）；seek/切内核/切轨/本地版本/画质重建/实时调节/焦点恢复绝不重发。`PositionTicks=positionMs*10_000L`；字段 `ItemId/MediaSourceId/PositionTicks/AudioStreamIndex/SubtitleStreamIndex/PlayMethod/PlaySessionId`，`Progress` 带 `EventName="timeupdate"`；`Playing` 每会话 1 次；周期 `Progress` 唯一串行循环 10s（失败静默、非 READY/reload 跳过）；pause/unpause/seek 1s 合并；`Stopped` 每会话一次（`AtomicBoolean`+`NonCancellable`+3s），发送前取消循环（并汇合/取消在途 Progress），仅退出/`onDestroy`；`onStop` 原播放时暂停+1 次 Progress（背景暂停标志每轮复位），`onStart` 仅原播放时恢复。
- **控制与交互**：自动隐藏 5s（播放开始/唤醒重置，位置更新不重置；暂停/缓冲/准备/重载/切轨/面板/提示期间取消，缓冲结束且播放重新计时）；隐藏时方向键/OK 只唤醒，`MEDIA_PLAY_PAUSE` 直接切；seek 500ms debounce；`onEngineError` 处理重载/切轨期间错误并清除标志（不吞真实失败）；`onSurfaceDestroyed` 记录播放态，`attachSurface` 恢复；retry 取消 debounce+原子锁；起播快照一次读取全程复用；下一集倒计时暂停/后台冻结。
- **上一集 / 下一集**：入口仅底部圆形按钮区播放暂停两侧（剧集 7 键、非剧集 5 键），`episodeNeighborAvailability` 判断，不可用/切集中置灰可聚焦但 `onClick=null`；响应 `KEYCODE_MEDIA_PREVIOUS/NEXT`；跨季 `GET Shows/{seriesId}/Episodes` 60s 缓存每系列每会话最多 1 次；切集：锁→取消旧上报→旧 Stopped 一次→释放→新 PlaybackInfo→Playing→单一循环；触发：`nextEpisode` 解析一次，进度回调仅内存判断（（剩余 <30s 或进入已获取的 IntroDB 片尾区间）&& 有下一集 && 未弹过 && 自动连播开启 && 跳过卡片未显示；`NextEpisodePromptPolicy`）；预取：仅提示显示时预取一次 `fetchPlan`（每集仍至多一次 PlaybackInfo，不发 Playing/Progress，失败静默，起播不预取），切集优先复用；倒计时秒数来自 `nextEpisodeCountdownSeconds`（5/10/15/30/60，默认 10），取消后不再弹；关闭自动连播不弹不切不预取；`passoutProtectionMinutes`（0/60/120/180）到期且无用户交互时不弹提示/不自动连播（`noteUserInteraction` 重置空闲计时）；暂停回退 `resumeRewindSeconds`（0/3/5/10/15/30）本地回退，0 新增 PlaybackInfo。
- **seek 预览、连续快进与统计**：首次拖动/方向键 seek 时才懒加载一次 `GET Items/{itemId}/ThumbnailSet?Width=320&MediaSourceId=…`（Emby 4.9+ BIF，404/空集记失败不重试），按 `PositionTicks` 选最近帧并经 `EmbyImageUrlBuilder.seekPreview` 由 Coil 加载；每播放项最多 1 次元数据请求、不产生 PlaybackInfo/Playing/Progress/Stopped，无数据静默隐藏；方向键连续同向快进按 `RepeatedSeekStepTracker`（750ms 窗口内 1×/3×/6×/10× 步长）加速并保持 500ms debounce；真实统计补全 `videoDecoderName/audioDecoderName/videoBitrateBps/audioBitrateBps/droppedVideoFrames`（Media3 `AnalyticsListener` + Format bitrate；mpv `hwdec-current`/`video-bitrate`/`audio-bitrate`/丢帧属性），无真实值仍隐藏。
- **双内核切换**：取消旧 prepare、复用 plan/`PlaySessionId`（0 PlaybackInfo/0 重复 Playing）、保存位置/播放态、互斥锁、屏蔽 seek、暂停保持暂停；默认内核唯一来源 `SettingsStore.kernel`（AUTO→`PlayerPreferences.defaultEngine()` 默认 MEDIA3）。
- **Media3 参数**：`setMediaCodecSelector` 纯过滤（空回退原列表、透传 `requiresSecureDecoder`）、`DefaultLoadControl`、分辨率/声道/offload/passthrough/`DynamicsProcessing`/音量/`applyPlaybackConfig`；禁调不存在 API `setForceAllowNonSecureDecoder`/`setTunnelingEnabled`/`setAudioDelay`/`C.ROLE_FLAG_FORCED`；Media3 下 `audioDelayMs/hdrOutput/tunnelEnabled/allowNonSecureDecoder` 仅保存偏好；`DefaultDataSource.Factory` 含 OkHttp 支持 `file://`。
