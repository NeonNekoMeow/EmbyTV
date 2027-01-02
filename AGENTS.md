# AGENTS.md — Neko（Emby Android TV 客户端）总规范

修改代码的首要依据。优先级：本文件 > `docs/` 专题 > `docs/agents-archive.md`（归档，仅查历史细节）。实现细则见 `docs/implementation-details.md` 与各专题；改行为须同步对应文档与本文件。

## 0. 构建与验收（强制）
- 构建/单测只在 GitHub Actions；**禁本地 Gradle 或改工具链**；`.github/workflows/ci.yml`，等价 `./gradlew --no-daemon --stacktrace assembleDebug assembleRelease testDebugUnitTest`。
- 推送后核对 `GET https://tmdbneko.dpdns.org/gh/api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs?per_page=1`（`docs/git-workflow.md`）：`head_sha`=当前提交、`status=completed`、`conclusion=success`；失败读日志修复重推；代理返回 API `error` 时原样报告并暂停，禁回退本地 Gradle 或伪造结果。
- 日志 `curl -s https://tmdbneko.dpdns.org/log-view/latest -o latest-log.txt`；交付报告须含 `head_sha`/`conclusion`/`html_url`；本地结果只能称“静态检查”。
- 环境：Windows 仅编辑源码（`JAVA_HOME=C:\Android\jdk\temurin-17`、`ANDROID_HOME=C:\Android\sdk` 仅参考）。
- Release：`minifyEnabled=true/shrinkResources=true/signingConfig=debug`（仅侧载）；`proguard-rules.pro` 覆盖 kotlinx.serialization/Retrofit/OkHttp/Media3/Hilt/libmpv `dev.jdtech.mpv.MPVLib`/Coil/DataStore/枚举；APK `app/build/outputs/apk/release/app-release.apk` 仅 `arm64-v8a`/`armeabi-v7a`。

## 1. 项目与工具链
- Kotlin + Compose for TV 应用 **Neko**；`@string/app_name`；单模块 `:app`；`namespace`/`applicationId`/根包 `com.neko.tv`；内部类名、`Client="EmbyTV"`、DataStore/日志前缀、`Download/EmbyTV/` 不变。
- `minSdk=26`/`compileSdk=36`/`targetSdk=36`/JVM 17；版本见 `gradle/libs.versions.toml`（AGP 8.13.2、Kotlin 2.2.21、Hilt 2.57.2、`tv-material:1.0.1`、Coil 3）。
- 分层：`core` 不依赖 `feature`，feature 间不直接依赖；Composable 禁直接调网络，只消费 ViewModel/`SessionManager` 的 `StateFlow`；`SessionManager` 是登录态唯一来源。
- UI 仅 Compose for TV（`androidx.tv.material3`）；禁手机 material3、`material-icons-extended`、运行时下载图标或 so。
- 字体统一 HarmonyOS Sans SC（`HarmonyOsFontFamily` 注入 15 role 与 `LocalTextStyle`）；显式 `TextStyle(...)` 必带 `fontFamily = HarmonyOsFontFamily`。
- 图标：非播放器 Lucide（`LucideIcons.kt`）、播放器 Phosphor Bold（`PhosphorBoldIcons.kt`）；设置侧栏/登录/启动/各页原型图标保持原样（`docs/icon-sources.md`）。
- 主题默认中性暗 `#0F1115`，允许中性浅（`#F4F5F7/#FFFFFF/#17191D/#5A606B`）；**无任何蓝色**；绿 `#36C95A` 仅开启/选中/在线，危险 `#FF5A52`（白底 `#D92A22`）；播放器遮罩恒暗。
- Hilt + Navigation Compose；Retrofit/OkHttp/kotlinx.serialization（`ignoreUnknownKeys`/`coerceInputValues`/`encodeDefaults=true`）；`usesCleartextTraffic=true`；DataStore 持久化，**永不持久化密码**，`allowBackup=false`；任何处不记录密码/token。
- Coil 3 由单例 `OkHttpClient` 派生独立 Dispatcher（4/4）客户端，仅当前服务器 origin 带凭据；`SingletonImageLoader.setSafe` 于 `EmbyTvApplication.onCreate`。
- 播放器依赖：Media3 1.8.0 + Jellyfin FFmpeg 音频扩展（GPL-3.0，仅音频软解，`EXTENSION_RENDERER_MODE_ON`，`docs/jellyfin-media3-ffmpeg.md`）；mpv `dev.jdtech.mpv:libmpv:1.0.0`，`ndk.abiFilters` 仅两个 ARM ABI，`MpvBridge` 隔离，JVM 单测不加载 native so。
- Media3 四个依赖与 ffmpeg-decoder 必须保留 `exclude(group="org.jetbrains.kotlin", module="kotlin-bom")`（否则 `Corrupt serialized resolution result`）。

## 2. AndroidManifest
- leanback `required=true`、touchscreen `required=false`；权限仅 `INTERNET`、`ACCESS_NETWORK_STATE`；自适应图标 `mipmap-anydpi-v26`。
- 启动 Activity：exported=true + MAIN/LEANBACK_LAUNCHER/LAUNCHER、`banner=@drawable/tv_banner`（640×360 PNG `drawable-nodpi`）、landscape、`@style/Theme.EmbyTv`。
- `PlayerActivity`：exported=false、sensorLandscape、`FLAG_KEEP_SCREEN_ON`；Emby 播放 extras 仅 `itemId`+可选 `mediaSourceId`；预告片 extras 为 `trailerUrl`+可选 `trailerTitle`（不发起 Emby 请求）。

## 3. 全局 UI / 焦点 / 安全区
- 全部控件 D-pad 可聚焦，OK/DPAD_CENTER/Enter 触发；文案全走 `values/strings.xml`，仅简体中文（`ResourceStringsCompletenessTest`）。
- 默认焦点 `Modifier.tvFocusable(...)`：聚焦 1.05x + 2dp 纯白边框（浅色经 `LocalTvDarkTheme`/`LocalTvPalette` 用 `0xFF101014`）+ 同 shape + 轻阴影；未聚焦无框无阴影；`indication=null`、无蓝、120ms，`LocalTvMotionEnabled=false` 0ms；阴影仅聚焦时升起、失焦当帧 `snap()` 归零；原型外环统一用 `Modifier.protoOuterRing(...)`，须在 `.shadow(...)` 之后绘制。
- 安全区：非原型例外页包 `TvScreen`（overscan 48/32dp）；播放器画面全屏，控制层/提示/对话框/错误页用 `TvOverscan`/`TvScreen`。
- 原型例外只作用于对应页面私有组件，不改 `TvFocusable`/`TvScreen`/全局主题；共性：白卡黑字反色焦点（`#F5F5F7`/`#101014`）+缩放、无蓝无波纹、前景与背景同动画、`LocalTvMotionEnabled=false` 0ms、显式 TextStyle 带 `HarmonyOsFontFamily`、数字 `tnum`、缺数据诚实隐藏；共用件 `ProtoMotion`（统一缓动/0ms）、`ProtoFocusColors`、`Modifier.protoOuterRing(...)`。
- `LaunchedEffect`/`collectAsStateWithLifecycle` 只用稳定原始值/ID key，禁 lambda 或重组新建对象；新加载取消旧 Job、过期结果不覆盖；点击网络须 in-flight 锁；局部更新不抢焦点；Toast 用页内自绘胶囊，设置页禁 `android.widget.Toast`。

## 4. 数据、网络、缓存、日志（细则 `docs/implementation-details.md` §F）

### 4.1 网络
- Authorization 精确格式 `MediaBrowser Client="EmbyTV", Device="AndroidTV", DeviceId="<uuid>", Version="0.1.0"`，登录后追加 `, Token="<accessToken>"`；已登录同发 `X-Emby-Token`（登出移除）；无 `X-Emby-Authorization`。
- 凭据只发与 `session.serverUrl` 同源的请求；跨主机重定向逐跳剥离 `Authorization`/`X-Emby-Token`/`X-Emby-Authorization`，跨主机 401 不触发会话过期；登出后图片请求不带身份；`DeviceId` 为应用生成的持久化随机 UUID（`Mutex` 保护）；`SessionStore` 内存快照同步读，拦截器禁 `runBlocking` 读盘。
- 超时：默认 10/20/20s、Retrofit 整体 30s `callTimeout`、媒体流读 120s、外部栈 5/10/10s+15s（字幕下载/弹幕评论 60s）、`Sessions/Playing*` 8s、`Stopped` 3s、`Sessions/Logout` 3s。
- 重试：变更客户端 `retryOnConnectionFailure(false)`、只读客户端 `true`；无应用层重试，401/403/404/400 与 POST/DELETE 永不重试。
- 限流：Emby `Semaphore(4)`、`Sessions/Playing/Stopped` 独立 `Semaphore(1)`、外部源 `Semaphore(2)` 且用独立 OkHttp 栈（无 Emby 拦截器、独立缓存）。
- 401 仅带 token 触发，`SessionManager` 仅在 `Authenticated` 且 token 匹配时幂等清理；登录 401 仍 `InvalidCredentials`；TLS 失败归 `TlsCertificate`（“服务器证书不受信任”），不绕过校验。
- 错误枚举 `InvalidServerUrl/Unreachable/NotEmbyServer/Timeout/TlsCertificate/InvalidCredentials/ServerError/InvalidResponse`；密码/token 严禁进 URL/日志/Toast/异常；外部栈日志只记标签/方法/host/状态/异常类名/耗时；取消须取消 Call。

### 4.2 缓存与并发
- `TtlCache`（`core/network/cache/`）默认 100 条 LRU、可注入时钟、读取不续期；TTL 以 `EmbyCacheTtls` 为准（首页行 60s、Views/系统/筛选 120s、详情/季/集 60s、分页首页 30s）。
- 未过期直接展示不重发，仅手动刷新或过期重拉；写成功后本地更新 StateFlow + 精确失效（不清全缓存、不重拉整页）。
- 首页 key `home:views|resume|nextup:{userId}`、`home:latest:{userId}:{libraryId}`；`loadHome()` 一屏一轮；`refresh()` 3s 冷却+in-flight 忽略、只清该用户 `home:` 前缀、失败不缓存；首屏只并行 resume/nextup/前 5 库 latest，第 6+ 库占位行可见时触发（in-flight 去重）。
- 分页以 `(列表, StartIndex, Limit)` 去重，空/不足 Limit/达总数置 `canLoadMore=false`；ViewModel 串行化；分页/加载序列、在途 Job 取消、`nextStartIndex`/`canLoadMore`、3s 刷新冷却与过期结果丢弃统一走 `core/common/paging/PagedListGuard`（Library/Search/WatchHub/Home/Detail 共用）；TMDB 卡片封面经 VM 内 `TmdbArtworkBinder`（每 VM 独立、无共享缓存）。
- 搜索 500ms debounce + `flatMapLatest` + `distinctUntilChanged`，trim 空零请求；禁 `GlobalScope`/无界 `while(true)`；WebSocket 仅前台退避 5/10/30/60s。
- 外部持久缓存（`docs/external-cache.md`）24h 自写入不续期、损坏重建、失败/空/部分成功不缓存。

### 4.3 图片与日志（细则 §E、§F）
- `EmbyImageUrlBuilder` 是唯一入口（尺寸与参数见 §F）；无 tag 省略、保留 base path 并编码、非法参数抛 `IllegalArgumentException`；**禁无 maxWidth 加载原图**。
- Coil 缓存上限与新鲜度索引见 §F；`clearImageCache` 清内存+磁盘+索引；退出登录只清内存；Key 变更只清元数据缓存。
- `DiagnosticLog` 环形 1200 条/≤2000 字符、logcat 仅 DEBUG、写入与导出经 `LogRedactor.sanitizeText`、Throwable 只留类名；网络日志只记方法/脱敏 URL/状态/异常类名/耗时，绝不记头与体；密码/token 不进 URL/日志/Toast/异常。
- 崩溃日志（`AndroidCrashLogging.install`，`Download/EmbyTV/embytv-crash-*.txt`，留 5 份、逐行脱敏、不阻塞读 DataStore）与导出日志（仅显式触发）见 §F。
- 上传日志（`core/logging/LogUpload.kt`）：`about/upload_logs` 确认后上传脱敏内容；`LOG_UPLOAD_URL` 默认 `https://tmdbneko.dpdns.org/log-upload`（空白=未配置），可选 `LOG_UPLOAD_TOKEN` 作 `X-Upload-Token`；`POST text/plain`+`X-File-Name` ≤2MB；独立 OkHttp+`ExternalRequestLimiter`、不重试；响应须含非空 `id`；错误 `NOT_CONFIGURED/TOO_LARGE/TIMEOUT/NETWORK/TLS/HTTP/INVALID_RESPONSE/UNKNOWN`；日志只记行数/字节/错误枚举。

### 4.4 禁止服务端转码与本地兼容（细则 §F）
- 禁服务端转码：PlaybackInfo 恒 `EnableDirectPlay=true/EnableDirectStream=true/EnableTranscoding=false/MaxStreamingBitrate=1000000000`，`TranscodingProfiles` 为空；忽略 `Transcode`/`TranscodingUrl`，只用 `DirectStreamUrl` 或本地拼 `/Videos/{itemId}/stream.{container}?Static=true…`；`isDirectPlay=true`（plan 无 `transcodingUrl` 字段）；无源→`NO_MEDIA_SOURCE`；删除转码/切轨重载/HLS 分支。
- 直放失败不请求转码：仅 `kernel=AUTO && MEDIA3 && 本集未用兜底` 切一次 MPV（同 plan/位置，0 新增 PlaybackInfo/Playing）；再失败进错误页。
- 本地兼容：mpv `audio-spdif=ac3,eac3,dts,dts-hd,truehd`，`AUDIO_OUTPUT` 重建一次立体声 PCM 再失败 `MPV_AUDIO_OUTPUT`；Media3 用 FFmpeg 音频扩展；固定 `gpu-next`；不做视频重编码。
- 杜比（`docs/dolby-support.md`）：`DolbyFormats` 识别 `DOLBY_VISION/HDR10/HDR10_PLUS/HLG/SDR`，仅 `Profile/ChannelLayout` 含 Atmos 才标 Atmos；未知 null；浮层只展示真实值。

## 5. 登录、会话与服务器切换（细则 `docs/implementation-details.md` §A）
- URL/端口只经 `ServerUrlNormalizer`（trim、补 `http://`、仅 http/https、去尾 `/` 保留 base path、非法抛 `IllegalArgumentException`）与 `ServerAddressPortParser`（端口字段>地址内嵌>方案默认 http 8096/https 443，非法只报错不发请求）；`SavedServerStore` ≤8 条、仅成功记录、`clearSession` 不清。
- `SessionManager` 是登录态唯一来源：`authState` 三态、`loginEpoch`、`pendingSwitchServerUrl` 一次性消费、`switchServer(url)` 复用单飞 logout（先发布目标再清理）、`EmbyTvApplication.onCreate` 只调一次 `start()`、`LaunchTimeouts(connect=8_000, overall=12_000)`。
- 硬约束：`ServerUrlNormalizer` 外的 URL 拼接禁止；`POST /Users/AuthenticateByName` body 仅 `{"Username","Pw"}`、`HasPassword=false` 仅 `allowEmptyPassword=true` 空密码直登；成功先清内存密码→SUCCESS（~900ms）→发布 `Authenticated`；`autoLogin=false` 清持久化会话并写 `auto_login_enabled=false`；冷启动 401 与登出都清会话但保 deviceId/已保存列表、关自动登录、清缓存与 Coil 内存；连点由原子锁/禁用拦截。
- 登录页（`LoginHtmlStyle.kt`/`LoginIcons.kt`）：五步 `SERVER/USERS/MANUAL/PASSWORD/SUCCESS`、黑底+环境光、白卡反色焦点、内容列 500dp、页内 Toast 顶部 30dp；BACK 逐级不退出且进行中取消 Job；`loginEpoch` 变化重置 SERVER 清输入（保留 savedServers），同 epoch 保留输入；密码仅内存即清。
- `servers` 页列已保存服务器（当前绿点，初始焦点当前/首条），选当前仅 Toast，选其他 `switchServer`；首页/媒体库胶囊入口；`pendingSwitchServerUrl` 由登录页 `connectPendingSwitchServer()` 消费一次。

## 6. 播放器

### 6.1 双内核与切换（细则 §H）
- 双内核 `MEDIA3`/`MPV`，UI 只调 `PlaybackController`/`PlayerViewModel`；默认内核唯一来源 `SettingsStore.kernel`（AUTO→默认 MEDIA3）；切内核取消旧 prepare、复用 plan/`PlaySessionId`（0 PlaybackInfo/0 重复 Playing）、保存位置/播放态、互斥锁、屏蔽 seek、暂停保持暂停。

### 6.2 mpv 引擎（细则 `docs/mpv-engine-fixes.md`）
- 单串行 Executor 管全部调用/状态/回调；`loadGeneration` 旧代次忽略；15s 无 FILE_LOADED 或 vo 10s 报错；`prepare` 先 `pause=1`，play/pause 以 mpv `pause` 为准；`release()` 幂等无回调。
- `vo=gpu-next`+`gpu-context=android` critical（失败 `VO_INIT`，不回退 gpu）；`http-header-fields` 仅同源设置（init 前 + re-prepare 刷新，跨源清空），失败 `AUTH_HEADERS`；`aid/sid` 无选中为 null；日志只记版本/选项/轨道与成败（无 URL/token）。

### 6.3 Media3（细则 §H）
- **禁调不存在 API**：`setForceAllowNonSecureDecoder`/`setTunnelingEnabled`/`setAudioDelay`/`C.ROLE_FLAG_FORCED`；Media3 下 `audioDelayMs/hdrOutput/tunnelEnabled/allowNonSecureDecoder` 仅保存偏好；`DefaultDataSource.Factory` 含 OkHttp 支持 `file://`。

### 6.4 字幕与音轨选择（细则 §B.1）
- Media3 `onCues` 保留原始 `CharSequence`（禁 `toString()`）与布局字段（含 PGS）为 `SubtitleCue`；`PlayerScreen` 用不可聚焦 `SubtitleView`（参数取起播快照，底/顶 padding 0.08/0.80，HUD 可见且底部 0.40）；正延迟延迟显示/清除。
- ASS：mpv 由 libass 直绘；`shouldShowAssOverrideHint`（外挂 srt/vtt、mpv 不提示）；`shouldOfferMpvSwitch` 仅 Media3 选中 ASS/SSA 时提供 `sub:mpv_switch`；`assMpvSwitchMode=AUTO && kernel=AUTO` 首次选中自动本地切 mpv（同 plan，0 新增 PlaybackInfo）。
- `TrackSelectionPolicy`：音轨 剧集偏好→首选语言→记忆语言→服务器默认（评论/解说仅无普通轨时用）；字幕 显式偏好→首选语言→`subtitleLangBackup`→记忆语言；forced/内嵌顺序由 `showForcedSubtitles`/`preferEmbeddedSubtitles` 控制；语言记忆按 `userId|serverUrl` 隔离，`rememberTrackLanguage=false` 不读不写。
- 外观 `subtitleStyle=DEFAULT/OUTLINE/TRANSLUCENT_BG/PURE_WHITE/CUSTOM`（`CUSTOM` 用 `subtitleColor`/`subtitleBackgroundOpacityPercent`/`subtitleOutline`），延迟/字号/位置/样式播放中实时生效、0 网络。

### 6.5 PlaybackInfo 与进度上报（细则 §H）
- `PlaybackInfo` 仅起播一次（in-flight）；seek/切内核/切轨/本地版本/画质重建/实时调节/焦点恢复绝不重发。
- `Playing` 每会话 1 次；周期 `Progress` 唯一串行循环 10s（`EventName="timeupdate"`、`PositionTicks=positionMs*10_000L`）；pause/unpause/seek 1s 合并；`Stopped` 每会话一次（3s、`NonCancellable`），仅退出/`onDestroy`，发送前取消循环；`onStop` 原播放时暂停+1 次 Progress，`onStart` 仅原播放时恢复。

### 6.6 控制与交互（细则 §H）
- 自动隐藏 5s（播放开始/唤醒重置，位置更新不重置；暂停/缓冲/准备/重载/切轨/面板/提示期间取消，缓冲结束重新计时）；隐藏时方向键/OK 只唤醒，`MEDIA_PLAY_PAUSE` 直接切；seek 500ms debounce；`onEngineError` 不吞真实失败；起播快照全程复用。

### 6.7 本地能力（清单 `docs/player-prototype.md`、细则 §B.2）
- 零网络、只改会话 `settingsCache`/引擎、不写 `SettingsStore`、0 新增 PlaybackInfo/Playing/Stopped；构造期参数走同内核本地重建；连续数值走底部 HUD 调节器（`PlayerStepperUi.kt`/`PlayerStepperModels.kt`，10 项，整数步序号，实时生效）。

### 6.8 上一集 / 下一集（细则 §H）
- 入口仅底部播放暂停两侧（剧集 7 键、非剧集 5 键，`episodeNeighborAvailability`，不可用/切集中置灰但 `onClick=null`）；切集旧 Stopped 一次→新 PlaybackInfo→Playing→单一循环；`PlaybackInfo` 仍仅起播一次（预取 `fetchPlan` 仅提示显示时、不发 Playing/Progress、起播不预取）；关闭自动连播不弹不切不预取；`passoutProtectionMinutes` 到期无交互不弹不连播；`resumeRewindSeconds` 本地回退；倒计时 `nextEpisodeCountdownSeconds`，取消后不再弹。

### 6.9 seek 预览与真实统计（细则 §H）
- seek 预览仅首次 seek 懒加载一次 `ThumbnailSet`（404/空集不重试），每播放项 ≤1 次元数据请求、0 PlaybackInfo/Playing/Progress/Stopped，无数据静默隐藏；`RepeatedSeekStepTracker`（750ms 1×/3×/6×/10×）+500ms debounce；真实统计字段无真实值仍隐藏。

### 6.10 偏好与扩展能力（细则 §B.5）
- `PlaybackPreferences`（`emby_playback_preferences`，key `v1|{userId}|{serverUrl}|series:{seriesId}` / `…|item:{itemId}`，语言记忆 `…|language-memory`）保存音轨/字幕（含关闭）/倍速/画面/缩放/分辨率/硬解/缓冲/画质算法/声道/直通/夜间压缩/画面四参/末次语言（仅标签），起播与同剧切集在引擎创建前合并，不含音量/延迟、不写全局设置、退出/重置/登出不删；首次读取整表入内存，保存即时更新内存并按 300ms 合并为单次 DataStore edit（单写协程串行），`stopAndRelease()` 调用 `flush()` 落盘未写保存。
- 共性：默认关闭即零请求；0 新增 PlaybackInfo（Stopped 仍只一次）；显示设置本地实时生效不重建播放器；独立 DataStore（`emby_danmaku_config`/Trakt token）不随设置重置或登出清除；预告片模式不启用下一集/跳过/Trakt/弹幕/seek 预览、不写 `PlaybackPreferences`。
- 跳过默认 `OFF`、仅 `engine.seekTo`、与下一集互斥且优先（`docs/skip-segments.md`）；Trakt 仅 start/pause/stop、凭据仅 BuildConfig（`docs/trakt-scrobble.md`）；在线字幕 `addExternalSubtitle` 仅本地 `file://`；播放页 UI 以 `docs/player-prototype.md` 为准（`PlayerMenu` 末尾追加 `SUBTITLES/AUDIO/AV/MORE/VERSIONS/QUALITY/DANMAKU`）；预告片免 Key（InnerTube 搜索与解析，Piped/Invidious 兜底，空查询零请求、失败 `RESOLVE_FAILED`；`docs/trailer.md`/`docs/danmaku.md`）。

## 7. 设置中心、屏保与关于

### 7.1 `SettingsStore`（`emby_settings`）
- 旧字段保留兼容：`playbackQuality=AUTO/preferDirectPlay=true/autoPlayNext=true/subtitlePreference=SERVER_DEFAULT`。
- 新字段只能末尾追加，禁改名或改默认；键名、默认值与分组清单见 `docs/implementation-details.md` §G。
- 独立弹幕配置 `DanmakuConfigStore`（`emby_danmaku_config`，不入 `emby_settings`）：默认关闭；`opacityPercent`(20–100)/`fontSizePercent`(50–200)/`speedPercent`(50–200)/`densityPercent`(25–200) 默认 100；`displayArea=HALF`；`modeFilter=ALL`；`blockedKeywords`≤100、`blockedColors`≤50、`blockedUsers`≤100、`blockedRegexes`≤20（每条≤100 字符）；`timeOffsetMs`(-5000..5000)；字段清单见 §G。
- 规则：选项由 `PlaybackQoSSettings` 校验回落默认；枚举英文 `preferenceValue`，`fromPreference(null/未知)` 落默认，DataStore 不存中文；`SubtitlePreference` 含 `PREFER_ZH_HANT/PREFER_ENGLISH/PREFER_JAPANESE`。

### 7.2 接口与契约
- `suspend fun update(transform)`（单次原子 edit 后发布快照）；`resetToDefaults()` 仅清 `emby_settings`，不动 Session/Coil/SavedServer/搜索历史/三类 Key/Trakt/弹幕配置/播放偏好/库页签状态；`snapshot()` 在首次收集/首读完成后直接返回内存快照（不再读 DataStore）。
- `SettingsPreferencesMapping.toAppSettings` 收口；设置快照仅起播/切集读取一次，设置变更不触发 PlaybackInfo/不重启播放；纯 UI 项立即生效；`EnginePlaybackConfig` 契约，`applyPlaybackSettings` 已删除。

### 7.3 设置页（细则 §C.1）
- 代码 `SettingsGroups.kt`/`SettingsScreenUi.kt`/`SettingsHtmlComponents.kt`；7 分区：播放/视频/音频/字幕/界面/网络/账户。
- 固定深色 `#07070A`+环境光、白卡反色焦点、前景背景同 200ms 动画、`LocalTvMotionEnabled=false` 0ms；禁 `STAGE_BG` 边缘遮罩与 `compositingStrategy=Offscreen+DstIn`；弹窗 `usePlatformDefaultWidth=false`+`ConfigureSettingsDialogWindow()`；`IMAGE_CACHE_CLEARED` 单次保留，新增提示走 `uiState.toast`。

### 7.4 禁用行、懒加载与网络（细则 §C.2）
- 禁用行 `MPV_ONLY_SETTING_KEYS`（`video/hdr`、`video/tunnel`、`video/non_secure`、`audio/delay_slider`、`video/brightness_slider`、`video/contrast_slider`、`video/saturation_slider`、`video/gamma_slider`）仅 `kernel=MPV` 可用（灰显不可聚焦）；`firstFocusableRowKey` 跳过禁用行；条件禁用见 §C.2。
- 进入设置仅 `GET System/Info`（120s）；账户/网络懒加载 `GET Users/{userId}`（120s，失败降级可重试）；0 PlaybackInfo；`System/Ping` 手动、in-flight；其余见 §C.2。

### 7.5 账户分组与动作（细则 §C.3）
- 三 Key `sources/tmdb_key`/`mdblist_key`/`opensubtitles_key`：不回显、独立 DataStore 不随重置/登出清除、DataStore > BuildConfig、格式校验（32 位十六进制/25/16 位，见 §C.3）；TMDB/MDBList 变更 `invalidateCache()`；预告片免 Key（InnerTube）。
- Trakt 行 `trakt/account`+`trakt/scrobble_enabled`+`trakt/hub`（仅已连接→`AppRoutes.TRAKT`）；`clearImageCache` 3s 冷却；退出/重置等危险确认默认取消；`clearWatchHistory` 不吞 `CancellationException`；其余见 §C.3。

### 7.6 ViewModel 契约
- `SettingsViewModel` 既有契约/`SettingsUiState` 字段保留；`start()` 不额外发异步 HTTP；新依赖末尾追加纯 JVM 默认参数；检查更新必须诚实（当前版本+未配置更新源+`adb install -r`）；开源许可列全依赖（含 AkDanmaku/libGDX/Ashley、Jellyfin FFmpeg GPL-3.0、libmpv GPL-2.0+）。
- `SettingsViewModel` 的 Key 弹窗/Trakt/弹幕配置/日志/系统信息/观看历史逻辑由同包普通控制器持有并委托，ViewModel 保留 `_uiState` 汇总、事件与公开函数签名；控制器不引入异步 `combine`/`stateIn` 改变同步断言。

### 7.7 屏保
- `IdleSaverController`（注入 clock+scope，单 Job，0=永不启动，`notifyInteraction()` 只更新 deadline 并复用运行中的 Job，`onStop` 暂停隐藏、`onStart` 重置）；`MainActivity.dispatchKeyEvent` 刷新并消费按键；纯黑全屏+`HH:mm` 每分钟刷新、无网络无蓝；`PlayerActivity` 不启用。

### 7.8 关于页（`docs/about-prototype.md`、细则 §C.6）
- 入口仅 `servers` 页「关于服务器」（`onOpenAbout`）→`AppRoutes.ABOUT`，顶栏无「关于」按钮；左栏检查更新/开源许可/导出日志；真实版本/内核（含 FFmpeg 音频扩展）/设备数据，无服务器行；本地 0 HTTP；BACK/OK 返回上一页（回到 `servers`）。

## 8. 各页面（细则见 `docs/implementation-details.md` §D 与各页专题）

### 8.1 首页（`docs/home-prototype.md`、§D.1）
- 行序 继续观看→接下来看→最新添加-{库}；`applyHomeDisplayPreferences` 纯函数（`LIBRARY_FIRST`、`seriesId` 合并继续观看、`hideWatched`）且 settings combine 在网络 flow 下游，绝不触发 `loadHome()`。
- 顶栏 服务器胶囊→`servers`、媒体库→首库或 Toast、搜索、片单→`watch`、刷新 3s 冷却、设置；`dataVersionForFocus` 只恢复一次焦点；Hero 以 `playItemId` 起播（Series 先 `getSeriesEpisodes` 解析分集），Logo 以 TMDB 为主（回退 Emby），不显示分辨率徽标。

### 8.2 详情（`docs/media-detail-tmdb.md`、§D.2）
- Emby+TMDB/MDBList 独立栈（24h 持久缓存、失败不缓存、Key 变更清缓存、`mergeDetailRatings` MDBList>TMDB>Emby）；`RECOMMENDATIONS` 10 分钟/未找到 2 分钟；标题区 TMDB Logo 为主（回退 Emby），单集不显示 Logo。
- ACTIONS=6（播放/想看/收藏/已看/评分/预告片）：想看→Trakt watchlist（未连接置灰+Toast）、收藏→`FavoriteItems`+Trakt collection、已看→`PlayedItems`+Trakt `sync/history`、评分→Trakt 1–10；写操作 in-flight、失败页内 Toast、成功本地更新+精确失效；分享已移除；预告片弹窗选源后 `onPlayTrailer` 开 `PlayerActivity` 预告片模式、0 PlaybackInfo。

### 8.3 媒体库（`docs/library-prototype.md`、§D.3）
- 类型页签数据驱动；`Items/Filters` 120s；排序四组；缓存 `library:page:{userId}:{libraryId}:{scope}:{startIndex}`，筛选变更重置 `StartIndex=0`，`refresh()` 3s 冷却仅清本库前缀；`rememberLibraryTab=true` 经 `emby_library_view_state` 按 `userId|serverUrl|libraryId` 记住/恢复（0 网络，false 不读不写）；末尾 10 项 `onLoadMore()`；焦点 `LibraryArea.TOP/CHIPS/TOOLS/GRID`。

### 8.4 搜索（`docs/search-prototype.md`、§D.4）
- 一级 Tab、筛选全部/电影/电视剧；`StartIndex`+`SEARCH_FIELDS`，`loadMore()` 去重/单锁/旧页丢弃，`retryToken` 强制重发；历史 `SearchHistoryStore`（按 userId、≤12 条 MRU、0 网络）仅点结果进详情记录；`clearSearch` 清当前用户。
- 榜单四行（豆瓣电影 `movie_weekly_best`；豆瓣剧集 `tv_chinese_best_weekly`+`tv_global_best_weekly` 轮转去重；Trakt 热门电影/剧集公开 trending；豆瓣请求必须带 `Referer`，`TRAKT_CLIENT_ID` 空零请求）：失败/空/未配置隐藏对应行，`ExternalRequestLimiter`+独立栈、`leaderboards_v1.json`（version 2，四个 key，按行成功才写缓存）24h，点击解析 Emby 条目跳详情（`detail:external-match`），失败仅页内 Toast；刷新单飞；短按 OK 软键盘、长按 ≥500ms 系统 IME。

### 8.5 启动页（`docs/splash-prototype.md`）
- 六态无 update（`boot`→`connect`→`ready`/`fail`/`auth`/`first`）；有已保存服务器 boot 后交登录页；`SplashViewModel` 0 网络；`launchFinished=false` 只渲染 `SplashScreen`；仅 `first`/`fail` 有按钮，BACK 全消费不退出。

### 8.6 片单（`docs/watch-hub.md`、§D.6）
- `AppRoutes.WATCH_HUB="watch"`，顶栏第 4 页签；分段 tab 最近观看/收藏/想看/在看（Trakt 未连接隐藏后两个且不请求）；最近观看 `Filters=IsPlayed`、收藏 `Filters=IsFavorite`+`Movie,Series`+`SortName/Ascending`，客户端再过滤、30s 缓存 `history:`/`favorites:`；写成功 `invalidateAfterUserDataChange` 失效两前缀。
- 想看/在看仅 Trakt `fetchWatchlistEntries()`/`fetchPlaybackEntries()`（选中且未加载一次）；卡片点击解析 Emby 条目跳详情，失败页内 Toast；每 tab 独立分页/30s 缓存/`FocusMemoryStore`；切 tab 取消在途+序列号丢弃；`refresh()` 3s 冷却只清当前 tab；固定 6 列；焦点 `TOP/TABS/GRID`；BACK 网格→tab 行→顶栏→`onBack()`。

### 8.7 Trakt 数据中心（`docs/trakt-scrobble.md` §7、§D.7）
- `AppRoutes.TRAKT="trakt"`；入口 设置→账户→`trakt/hub`（仅已连接）→`TraktHubRoute`；6 页签 继续观看/想看/我的列表（可进列表项）/热门/播出日历 14 天/观看统计；只读端点走 Trakt 独立外部栈+60s 内存快照；列表项解析 Emby 条目跳详情，失败仅页内 Toast、不打开外部链接；首次进入只聚焦一次返回，加载中回退返回、完成聚焦首条、关闭列表回对应列表行。

## 9. 测试与文档
- 测试：JUnit4、coroutines-test、MockWebServer；改动网络/缓存/分页/搜索/重试/播放保护/焦点模型必须新增或更新 JVM 单测（清单见 `docs/agents-archive.md` §16）。
- 关键实现：`core/{datastore,auth,common,network,logging,home,detail,library,leaderboard,player,settings,subtitles,skip,trakt,trailer,danmaku,tmdb,mdblist,designsystem}`、`feature/{home,login,detail,library,search,splash,player,settings,trakt}`、`navigation/`、`MainActivity.kt`、`EmbyTvApplication.kt`。
- 文档：`docs/` 各专题、`docs/implementation-details.md`（自本文件拆出的实现细则）、`docs/agents-archive.md`（归档）；真机自检项见各专题。
