# AGENTS.md — Neko（Emby Android TV 客户端）总规范

本文件只列生效硬约束，是修改代码时的首要依据。

- 优先级：本文件 > `docs/` 专题文档 > `docs/agents-archive.md`（旧完整规范归档，仅查历史细节）；冲突时以本文件与对应专题为准。
- 本文件未展开的实现细节，以对应 `docs/` 专题为准。
- 改动已记录的行为时，同步更新对应 `docs/` 文档与本文件。

## 目录
- §0 构建与验收（强制）
- §1 项目与工具链
- §2 AndroidManifest
- §3 全局 UI / 焦点 / 安全区
- §4 数据、网络、缓存、日志
- §5 登录、会话与服务器切换
- §6 播放器
- §7 设置中心、屏保与关于
- §8 各页面
- §9 测试与文档索引

## 0. 构建与验收（强制）
- 构建/单测只在 GitHub Actions 执行。**禁止本地 Gradle 或改本地工具链**；工作流 `.github/workflows/ci.yml`，等价命令 `./gradlew --no-daemon --stacktrace assembleDebug assembleRelease testDebugUnitTest`。
- 推送后核对最新 CI run：`GET https://tmdbneko.dpdns.org/gh/api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs?per_page=1`。
  - 通过标准：`head_sha` = 当前提交、`status=completed`、`conclusion=success`；失败读日志修复后重新推送。
  - 代理与日志/APK 下载见 `docs/git-workflow.md`。
  - 代理返回 API `error` 时原样报告并暂停，不得回退本地 Gradle 或伪造结果。
- 获取最新日志：`curl -s https://tmdbneko.dpdns.org/log-view/latest -o latest-log.txt`。
- 交付报告必须包含最新 `head_sha`、`conclusion`、`html_url`。
- 本地静态检查只能称“静态检查”。
- 环境：Windows 仅编辑源码（`JAVA_HOME=C:\Android\jdk\temurin-17`、`ANDROID_HOME=C:\Android\sdk` 仅参考）。
- Release 配置：`minifyEnabled=true`、`shrinkResources=true`、`signingConfig=debug`（仅侧载）。
  - `proguard-rules.pro` 覆盖 kotlinx.serialization / Retrofit / OkHttp / Media3 / Hilt / libmpv `dev.jdtech.mpv.MPVLib` / Coil / DataStore / 枚举。
  - APK 路径 `app/build/outputs/apk/release/app-release.apk`，仅含 `arm64-v8a`/`armeabi-v7a`。

## 1. 项目与工具链
- **工程**：Kotlin + Compose for TV 应用 **Neko**；`@string/app_name`；单模块 `:app`；`namespace`/`applicationId`=`com.neko.tv`；根包 `com.neko.tv`；内部类名、Authorization `Client="EmbyTV"`、DataStore/日志前缀、`Download/EmbyTV/` 不变。
- **SDK/版本**：`minSdk=26`、`compileSdk=36`、`targetSdk=36`、JVM 17；版本见 `gradle/libs.versions.toml`（AGP 8.13.2、Kotlin 2.2.21、Hilt 2.57.2、`tv-material:1.0.1`、Coil 3；Media3/mpv 见下）。
- **分层**：`core` 不依赖 `feature`，feature 间不直接依赖（导航层拼回调）；Composable 禁止直接调网络，只消费 ViewModel/`SessionManager` 的不可变 `StateFlow`；`SessionManager` 是登录态唯一来源。
- **UI 栈**：仅 Compose for TV（`androidx.tv.material3`）；禁止手机端 material3 组件/主题、`material-icons-extended`、运行时下载图标或 so。
- **字体**：统一 **HarmonyOS Sans SC**（`HarmonyOsFontFamily` 注入全部 15 role 与 `LocalTextStyle`）；任何显式 `TextStyle(...)` 必须带 `fontFamily = HarmonyOsFontFamily`。
- **图标**：非播放器界面用本地 **Lucide**（`LucideIcons.kt`），播放器用本地 **Phosphor Bold**（`PhosphorBoldIcons.kt`）；设置侧栏/`Chev`/`Check`/`LoginIcons`/登录手写图标/启动图标与 banner/各页 `*PrototypeIcons` 保持原样；见 `docs/icon-sources.md`。
- **主题**：默认中性暗色（背景 `#0F1115`），允许中性浅色（`#F4F5F7`/`#FFFFFF`/`#17191D`/`#5A606B`）；**无任何蓝色**；绿 `#36C95A` 仅开启/选中/在线，危险 `#FF5A52`（白底 `#D92A22`）；播放器遮罩恒暗。
- **基础设施**：Hilt + Navigation Compose；Retrofit/OkHttp/kotlinx.serialization（`ignoreUnknownKeys`、`coerceInputValues`、`encodeDefaults=true`）；`usesCleartextTraffic=true`；DataStore 持久化，**永不持久化密码**，`allowBackup=false`；任何处不记录密码/token。
- **图片加载**：Coil 3 由单例 `OkHttpClient` 派生独立 Dispatcher（4/4）客户端，仅当前服务器 origin 带凭据；`SingletonImageLoader.setSafe` 于 `EmbyTvApplication.onCreate`。
- **播放器依赖**：Media3 1.8.0 + Jellyfin FFmpeg 音频扩展（GPL-3.0，仅音频软解，`EXTENSION_RENDERER_MODE_ON`，`docs/jellyfin-media3-ffmpeg.md`）；mpv `dev.jdtech.mpv:libmpv:1.0.0`，`ndk.abiFilters` 仅两个 ARM ABI，`MpvBridge` 隔离，JVM 单测不加载 native so。
- **依赖排除（强制）**：Media3 四个依赖与 ffmpeg-decoder **必须保留 `exclude(group="org.jetbrains.kotlin", module="kotlin-bom")`**（否则 Kotlin 2.2.21 下 `Corrupt serialized resolution result`）。

## 2. AndroidManifest
- **TV 特性**：leanback `required=true`、touchscreen `required=false`。
- **启动 Activity**：exported=true + MAIN/LEANBACK_LAUNCHER/LAUNCHER、`banner=@drawable/tv_banner`（640×360 PNG `drawable-nodpi`）、landscape、`@style/Theme.EmbyTv`。
- **权限与图标**：权限仅 `INTERNET`、`ACCESS_NETWORK_STATE`；自适应图标 `mipmap-anydpi-v26`。
- **`PlayerActivity`**：exported=false、sensorLandscape、`FLAG_KEEP_SCREEN_ON`，Emby 播放 extras 仅 `itemId`+可选 `mediaSourceId`；预告片 extras 为 `trailerUrl`+可选 `trailerTitle`（不发起 Emby 请求，见 §6 与 `docs/trailer.md`）。

## 3. 全局 UI / 焦点 / 安全区
- **可聚焦性**：全部控件 D-pad 可聚焦，OK/DPAD_CENTER/Enter 触发。
- **文案**：全部 `values/strings.xml`，仅简体中文（无语言切换；`ResourceStringsCompletenessTest`）。
- **默认焦点** `Modifier.tvFocusable(...)`：聚焦 1.05x + 2dp 纯白边框（浅色经 `LocalTvDarkTheme`/`LocalTvPalette` 用 `0xFF101014`）+ 同 shape + 轻阴影，未聚焦无框无阴影；`indication=null`、无蓝、120ms；`LocalTvMotionEnabled=false` 时 0ms。焦点阴影仅聚焦时按原时长升起、失焦当帧 `snap()` 归零；各页原型焦点外环（`homeRing`/`libraryRing`/`searchRing`/`splashRing`/`detailOuterRing`）必须在 `.shadow(...)` 之后绘制，避免阴影压暗白环。
- **安全区**：非原型例外页必须包 `TvScreen`（overscan 48dp/32dp）；播放器画面全屏，控制层/提示/对话框/错误页用 `TvOverscan`/`TvScreen`。
- **原型例外**：仅作用于对应页面私有组件，不改 `TvFocusable`/`TvScreen`/全局主题。共性：白卡黑字反色焦点（`#F5F5F7`/`#101014`）+ 缩放、无蓝无波纹；焦点前景色与背景同动画；`LocalTvMotionEnabled=false` 0ms；显式 TextStyle 带 `HarmonyOsFontFamily`、数字 `tnum`；缺失数据诚实隐藏。各页规范见 §5/§7 与 `docs/` 对应文档。
- **Compose 副作用与并发**：`LaunchedEffect`/`collectAsStateWithLifecycle` 只用稳定原始值/ID key，禁止 lambda 或重组新建对象；新加载取消旧 Job，过期结果不覆盖；点击网络调用须 in-flight 锁；局部更新不抢焦点。Toast 用页内自绘胶囊，设置页禁 `android.widget.Toast`。

## 4. 数据、网络、缓存、日志

### 4.1 网络
- **Authorization**：精确格式 `MediaBrowser Client="EmbyTV", Device="AndroidTV", DeviceId="<uuid>", Version="0.1.0"`，登录后追加 `, Token="<accessToken>"`；已登录同时发 `X-Emby-Token`（登出移除）；无 `X-Emby-Authorization`。
- **鉴权拦截**（`EmbyAuthorization` + `EmbyAuthInterceptor`）：仅当请求 origin 与 `session.serverUrl` 一致才附加凭据。
  - 第三方主机不带；登录前仅 Emby 请求带基础头；登出后的 Coil 图片请求不携带 DeviceId/客户端身份。
  - 跨主机重定向由 network interceptor 逐跳剥离 `Authorization`/`X-Emby-Token`/`X-Emby-Authorization`；跨主机 401 不触发会话过期。
- **`DeviceId`**：应用生成持久化随机 UUID（非 ANDROID_ID/硬件）；跨登录登出保留；`Mutex` 保护。
- **`SessionStore`**：内存 `StateFlow<SessionSnapshot>` + `currentSnapshot()` 同步读；拦截器不得每请求 `runBlocking` 读盘；`saveSession`/`clearSession` 返回前发布快照。
- **`EmbyBaseUrlInterceptor`**：以占位 baseUrl `http://emby.invalid/` 重写 scheme/host/port 并拼 base path；绝对 `@Url` 登录前接口不重写；无 serverUrl 抛 `IOException`。
- **超时与重试**：
  - 默认 connect 10s / read 20s / write 20s（`NetworkTimeouts`）；Retrofit API 调用另有整体 30s `callTimeout`（媒体流直连客户端不受此限）。
  - 传输层按方法分流：只读客户端 `retryOnConnectionFailure(true)`（GET/图片/Media3），变更客户端 `false`（仅 POST/DELETE）。
  - 无应用层重试；401/403/404/400 不重试；POST/DELETE 永不重试。
  - 外部栈 connect/read/write 5/10/10s + callTimeout 15s（字幕下载与弹幕评论获取整体 60s；弹幕搜索/匹配链仍 15s）；TMDB/MDBList/IntroDB/Trakt/YouTube 预告片与弹幕搜索同等短超时约束。
- **TLS**：`TransportErrorClassifier` 将 `SSLHandshakeException(CertificateException)`/`SSLPeerUnverifiedException` 归 `TlsCertificate`（各错误枚举含此类，文案“服务器证书不受信任”）；不绕过证书校验。
- **401 与会话过期**：`EmbyUnauthorizedInterceptor` 仅对带 token 的 401 发 `SessionExpiryEvents`；`SessionManager` 仅在 `Authenticated` 且 token 匹配时幂等清理（清会话 / `TtlCache.clear()` / `loginEpoch+1` / `Unauthenticated`）；旧 token 迟到 401 不影响新会话；登录 401 仍 `InvalidCredentials`。
- **登出与上报超时**：`POST Sessions/Logout` 总体 3s 超时，失败/取消仍 `NonCancellable` 本地清理；`loggingOut` 在 `finally` 复位。媒体流（`/videos/` 路径不区分大小写）用独立客户端读超时 120s；`Sessions/Playing*` 每次整体 8s（`Stopped` 3s），超时静默丢弃不重试。
- **限流**：Emby 核心请求经 `NetworkRequestLimiter` `Semaphore(4)`；终止 `Sessions/Playing/Stopped` 走独立 `Semaphore(1)` 专用路径（不排队共享许可，3s 总超时）；外部源（TMDB/MDBList/OpenSubtitles/IntroDB/Trakt/豆瓣榜单）经 `ExternalRequestLimiter` `Semaphore(2)`。
- **外部源独立栈**：无 Emby 拦截器、短超时（5/10/10s）、独立缓存；日志只记标签/方法/host/状态/异常类名/耗时（不记 URL/查询串/Key/头/体/message）；取消须取消 Call。
- **错误分类**：`InvalidServerUrl/Unreachable/NotEmbyServer/Timeout/TlsCertificate/InvalidCredentials/ServerError/InvalidResponse`；不泄露密码/token。

### 4.2 缓存与并发
- **`TtlCache`**（`core/network/cache/`）：线程安全、默认 100 条、LRU、可注入时钟；`put/get/invalidate/invalidateByPrefix/removeExpired/clear/size`；`ttlMillis>0`；读取不续期；前缀带分隔符。
- **TTL**（`EmbyCacheTtls`）：首页行 60s、Views 120s、详情/季/集 60s、分页第一页 30s、`/System/Info` 120s。
- **缓存策略**：未过期直接展示不重发；仅手动刷新或过期重拉；写成功后本地更新 StateFlow + 精确失效（不清全缓存、不重拉整页）。
- **首页 key**：`home:views:{userId}`、`home:resume:{userId}`、`home:nextup:{userId}`、`home:latest:{userId}:{libraryId}`；`loadHome()` 加载中/TTL 内一轮请求；`refresh()` 3s 冷却 + in-flight 忽略，仅清该用户 `home:` 前缀；失败不缓存不重试。
- **限流懒加载**：限流 4；首屏只并行 resume/nextup/前 5 库 latest；第 6+ 库由占位行可见触发（in-flight 去重）；单库失败不阻塞。
- **分页**：以 `(列表, StartIndex, Limit)` 去重；空列表/不足 Limit/已加载 ≥ TotalRecordCount 置 `canLoadMore=false` 后不再请求；ViewModel 串行化。
- **搜索与并发**：搜索 500ms debounce + `flatMapLatest` + `distinctUntilChanged`；trim 空零请求。禁 `GlobalScope`、无界 `while(true)` 重试；WebSocket 仅前台退避 5/10/30/60s。
- **外部持久缓存**（`docs/external-cache.md`）：`filesDir/external_cache/*_v1.json`（tmdb/mdblist/leaderboards），≤500 LRU，24h 从写入起算不续期，损坏静默重建，失败/空/部分成功不缓存。

### 4.3 图片与日志
- **`EmbyImageUrlBuilder` 唯一入口**：
  - 尺寸：Primary 350、Backdrop 1280、头像 300、`thumb`（无 Thumb tag 回退 Primary）、`logo` 800、seek 预览 `seekPreview` 320（`/Items/{id}/Images/Thumbnail?maxWidth=320&tag=…&PositionTicks=…&quality=90`，可选 `MediaSourceId`；无 API Key，凭据由拦截器注入）。
  - 规则：无 tag 省略；保留 base path 并编码；非法参数抛 `IllegalArgumentException`；**禁止无 maxWidth 加载原图**。
- **Coil 缓存**：内存 15%、磁盘 `filesDir/emby_image_cache` 256MiB、24h 新鲜度索引 `filesDir/external_cache/image_freshness_v1.json`（sha256、≤5000 LRU，过期强制网络成功后续期）；`clearImageCache` 清内存/磁盘/索引；退出登录只清内存；Key 变更只清元数据缓存。
- **`DiagnosticLog`**：环形缓冲（1200 条/≤2000 字符/`droppedCount`）；logcat 仅 DEBUG；写入与导出各经 `LogRedactor.sanitizeText`；Throwable 只留类名；`EmbyNetworkLoggingInterceptor` 只记方法/脱敏 URL/状态/异常类名/耗时，绝不记头与体。密码/token 不进 URL/日志/Toast/异常。
- **崩溃日志**：`AndroidCrashLogging.install` 于 `EmbyTvApplication.onCreate`；`Download/EmbyTV/embytv-crash-*.txt`（10+ 走 MediaStore，失败回退私有目录），保留 5 份、同步落盘、逐行脱敏、不阻塞读 DataStore、不替换原崩溃流程；导出时追加最近崩溃段（再脱敏）。
- **导出日志**：仅用户显式触发（`AndroidLogExporter`），`embytv-log-<时间戳>.txt`，头含版本/设备/脱敏 DeviceId 与 serverUrl/条目数。

### 4.4 禁止服务端转码与本地兼容（覆盖旧表述）
- **PlaybackInfo 请求**：恒 `EnableDirectPlay=true/EnableDirectStream=true/EnableTranscoding=false/MaxStreamingBitrate=1000000000`；`DeviceProfiles.forEngine` 最大化 DirectPlay，`TranscodingProfiles` 为空；`preferDirectPlay/playbackQuality/wifiOnlyHighDef/enableDirectPlay` 不再影响请求。
- **响应处理**：忽略 `Transcode`/`TranscodingUrl`，始终 `DirectStreamUrl` 或本地拼 `/Videos/{itemId}/stream.{container}?Static=true&MediaSourceId=…&PlaySessionId=…`；`isDirectPlay=true`、`transcodingUrl=null`；无 `MediaSources` → `NO_MEDIA_SOURCE`。删除转码/切轨重载/HLS 分支。
- **直放失败**：不请求转码；仅 `kernel=AUTO && MEDIA3 && 本集未用兜底` 本地一次切 MPV（同 plan/位置，0 新增 PlaybackInfo/Playing，复用上报循环，Stopped 最终一次）；显式内核/MPV 再失败进错误页（重试/切换内核）。
- **本地兼容**：mpv `audio-spdif=ac3,eac3,dts,dts-hd,truehd`，`AUDIO_OUTPUT` 错误同 plan 本地重建一次立体声 PCM（仅内存，不落盘），再失败 `MPV_AUDIO_OUTPUT`；Media3 用 FFmpeg 音频扩展；mpv 固定 `gpu-next`；不做本地视频重编码。
- **杜比/动态范围**（`docs/dolby-support.md`）：`DolbyFormats` 按 Emby 元数据识别 `DOLBY_VISION/HDR10/HDR10_PLUS/HLG/SDR`，仅 `Profile/ChannelLayout` 含 Atmos 才标 Atmos；plan/状态携带真实字段（未知 null）；浮层只展示真实值；`shouldShowDolbyVisionHint` 仅 Media3+片源 DV+引擎未报 DV。

## 5. 登录、会话与服务器切换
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

## 6. 播放器

### 6.1 双内核与切换
- 双内核 `MEDIA3`/`MPV`，UI 只调 `PlaybackController`/`PlayerViewModel`；默认内核唯一来源 `SettingsStore.kernel`（AUTO→`PlayerPreferences.defaultEngine()` 默认 MEDIA3）。
- 切内核：取消旧 prepare、复用 plan/`PlaySessionId`（0 PlaybackInfo/0 重复 Playing）、保存位置/播放态、互斥锁、屏蔽 seek、暂停保持暂停。

### 6.2 mpv 引擎
- **执行模型**（`docs/mpv-engine-fixes.md`）：单串行 Executor 管理调用/状态/回调；`loadGeneration` 旧代次忽略；END_FILE 读 `eof-reached`；15s 无 FILE_LOADED 或 vo 10s 报错；`prepare` 先 `pause=1`，play/pause 以 mpv `pause` 为准，`wasPlaying` 恢复；`release()` 幂等无回调。
- **选项/鉴权**：init 前 `MpvInitOptions.build` 检查 `setOptionString`；`vo=gpu-next`+`gpu-context=android` critical（失败 `VO_INIT`，不回退 gpu）；其余选项/fallback 见 `docs/mpv-engine-fixes.md`；运行时 `setProperty*` 检查返回 + file-loaded 重放；`MpvHeaderFormatter` string-list 编码，仅当播放 URL 与当前 `session.serverUrl` 同源时设置 `http-header-fields`（跨源流不注入并在 re-prepare 时清空旧值），init 前设置、re-prepare 前刷新，失败 `AUTH_HEADERS`；日志只记版本/选项/轨道与成败（无 URL/token）。
- **轨道/焦点**：`MpvTrackMapper`（`aid/sid` 无选中为 null）；`sub-add` 后按 `track-list/count` 应用 pending 默认轨；缓冲/音频焦点（LOSS 暂停、GAIN 仅原播放且非用户暂停恢复一次、CAN_DUCK 降音）/`PlayerEngineErrorReason` 映射见 `docs/mpv-engine-fixes.md`。

### 6.3 Media3
- 参数细节见归档 §19b。`setMediaCodecSelector` 纯过滤（空回退原列表、透传 `requiresSecureDecoder`）、`DefaultLoadControl`、分辨率/声道/offload/passthrough/`DynamicsProcessing`/音量/`applyPlaybackConfig`。
- **禁调不存在 API**（`setForceAllowNonSecureDecoder`/`setTunnelingEnabled`/`setAudioDelay`/`C.ROLE_FLAG_FORCED`）。
- Media3 下 `audioDelayMs/hdrOutput/tunnelEnabled/allowNonSecureDecoder` 仅保存偏好；`DefaultDataSource.Factory` 含 OkHttp 支持 `file://`。

### 6.4 字幕
- Media3 `onCues` 保留原始 `CharSequence`（禁止 `toString()`）与布局字段为 `SubtitleCue` 写入状态；`PlayerScreen` 在视频上用不可聚焦 `SubtitleView` 渲染，参数来自起播快照，底/顶 padding 0.08/0.80（HUD 可见且底部 0.40）；正延迟延迟显示/清除。
- ASS 提示由 `SubtitleSupportPolicy`/`shouldShowAssOverrideHint` 判定（外挂 srt/vtt、mpv 不提示），mpv 由 libass 直绘。

### 6.5 PlaybackInfo 与进度上报
- **`PlaybackInfo` 仅起播一次**（in-flight 保护）；seek/切内核/切轨/本地版本/画质重建/实时调节/焦点恢复绝不重发。
- **进度**：`PositionTicks=positionMs*10_000L`；字段 `ItemId/MediaSourceId/PositionTicks/AudioStreamIndex/SubtitleStreamIndex/PlayMethod/PlaySessionId`，`Progress` 带 `EventName="timeupdate"`；`Playing` 每会话 1 次；周期 `Progress` 唯一串行循环 10s（失败静默、非 READY/reload 跳过）；pause/unpause/seek 1s 合并；`Stopped` 每会话一次（`AtomicBoolean`+`NonCancellable`+3s），发送前取消循环（并汇合/取消在途 Progress），仅退出/`onDestroy`；`onStop` 原播放时暂停+1 次 Progress（背景暂停标志每轮复位），`onStart` 仅原播放时恢复。

### 6.6 控制与交互
- 自动隐藏 5s（播放开始/唤醒重置，位置更新不重置；暂停/缓冲/准备/重载/切轨/面板/提示期间取消，缓冲结束且播放重新计时）。
- 隐藏时方向键/OK 只唤醒，`MEDIA_PLAY_PAUSE` 直接切；seek 500ms debounce；`onEngineError` 处理重载/切轨期间错误并清除标志（不吞真实失败）。
- `onSurfaceDestroyed` 记录播放态，`attachSurface` 恢复；retry 取消 debounce+原子锁；起播快照一次读取全程复用；下一集倒计时暂停/后台冻结。

### 6.7 本地能力
- 零网络、只改会话 `settingsCache`/引擎、不写 `SettingsStore`、0 新增 PlaybackInfo/Playing/Stopped。
- 范围：选轨、倍速、比例/FIT-ZOOM/缩放、音量、字幕延迟/字号/位置/样式/ASS 覆盖、mpv 音频延迟、硬解/分辨率/缓冲/tone mapping/缩放/声道/直通/夜间压缩（构造期参数同内核本地重建）、本地版本切换、章节 seek、长按 2×/回退、真实统计（清单见归档 §19b）。

### 6.8 上一集 / 下一集
- **入口**：仅底部圆形按钮区播放暂停两侧（剧集 7 键、非剧集 5 键），`episodeNeighborAvailability` 判断，不可用/切集中置灰可聚焦但 `onClick=null`；响应 `KEYCODE_MEDIA_PREVIOUS/NEXT`。
- **跨季剧集**：`GET Shows/{seriesId}/Episodes` 60s 缓存每系列每会话最多 1 次。
- **切集**：锁→取消旧上报→旧 Stopped 一次→释放→新 PlaybackInfo→Playing→单一循环。
- **下一集触发**：`nextEpisode` 解析一次，进度回调仅内存判断（剩余 <30s && 有下一集 && 未弹过 && 自动连播开启）。
- **预取**：仅提示显示时预取一次 `fetchPlan`（每集仍至多一次 PlaybackInfo，不发 Playing/Progress，失败静默，起播不预取），切集优先复用。
- **倒计时**：卡片秒数来自设置 `nextEpisodeCountdownSeconds`（5/10/15/30/60，默认 10），取消后不再弹。
- **开关与保护**：关闭自动连播不弹不切不预取；`passoutProtectionMinutes`（0/60/120/180）到期且无用户交互时不弹提示/不自动连播（`noteUserInteraction` 重置空闲计时）。
- **暂停回退**：用户暂停后恢复可选 `resumeRewindSeconds`（0/3/5/10/15/30）本地回退，0 新增 PlaybackInfo。

### 6.9 seek 预览与真实统计
- **seek 预览**：首次拖动/方向键 seek 时才懒加载一次 `GET Items/{itemId}/ThumbnailSet?Width=320&MediaSourceId=…`（Emby 4.9+ 生成的 BIF 预览，404/空集记失败不重试），按 `PositionTicks` 选最近帧并经 `EmbyImageUrlBuilder.seekPreview` 由 Coil 加载；每播放项最多 1 次元数据请求、不产生 PlaybackInfo/Playing/Progress/Stopped，无数据静默隐藏。
- **连续快进**：方向键连续同向快进按 `RepeatedSeekStepTracker`（750ms 窗口内 1×/3×/6×/10× 步长）加速并保持 500ms debounce。
- **真实统计**：补全 `videoDecoderName/audioDecoderName/videoBitrateBps/audioBitrateBps/droppedVideoFrames`（Media3 `AnalyticsListener` + Format bitrate；mpv `hwdec-current`/`video-bitrate`/`audio-bitrate`/丢帧属性），无真实值仍隐藏。

### 6.10 偏好、扩展能力与播放页 UI
- **`PlaybackPreferences`**（独立 DataStore `emby_playback_preferences`，key `userId|serverUrl|series:{seriesId}`/`item:{itemId}`）：保存音轨/字幕（含关闭）/倍速/画面/缩放/分辨率/硬解/缓冲/tone mapping/缩放算法/声道/直通/夜间压缩；起播与同剧切集合并（引擎创建前）；不含音量/延迟；不写全局设置；退出/重置/登出不删。
- **片头片尾跳过**（`docs/skip-segments.md`）：默认 `OFF` 零请求；仅 `engine.seekTo`，0 新增请求；每播放项查询一次；与下一集提示互斥且跳过优先；其余规则见文档。
- **Trakt**（`docs/trakt-scrobble.md`）：仅 Emby→Trakt start/pause/stop；凭据仅 BuildConfig（空=零请求）；独立栈+限流+脱敏日志；token 独立 DataStore 不随重置/登出清除；`PlaybackController` 末尾追加 `traktScrobbleSink = NoOpTraktScrobbleSink`；不改变 PlaybackInfo/Playing/Progress/Stopped 次数；规则见文档。
- **在线字幕**：`core/subtitles/` 存 `opensubtitles_api_key`（或 BuildConfig）；独立栈+限流；下载链接同域校验+重定向复检、10MB 限制；字幕面板 `sub:online`→`PlayerSubtitleSearchDialog`；`addExternalSubtitle` 仅本地加入 `file://` 流，0 新增请求。
- **播放页 UI**（`docs/player-prototype.md`）：模态面板、字幕单选、下拉弹层、三区焦点、BACK 优先级、`PhosphorBoldIcons`、`PlayerMenu` 末尾追加 `SUBTITLES/AUDIO/AV/MORE/VERSIONS/QUALITY`，全部要求以该文档为准。
- **预告片播放**（`docs/trailer.md`）：详情页 ACTIONS 第 6 项按标题/年份生成查询词，经 YouTube Data API v3 搜索（Key 为 `sources/youtube_key`，未配置零请求）；选中结果后经 Piped→Invidious 外部解析栈（同一外部短超时 + `ExternalRequestLimiter`，逐个回退，失败 `RESOLVE_FAILED`）解析直链，以 `PlayerActivity` 预告片 extras 复用同一播放页；独立 `TrailerPlaybackRepository` 返回合成直放 plan，0 `PlaybackInfo`/`Playing`/`Progress`/`Stopped`、不写 `PlaybackPreferences`、不启用下一集/跳过/Trakt/弹幕/seek 预览。

## 7. 设置中心、屏保与关于

### 7.1 `SettingsStore`（`emby_settings`）
- **旧字段保留兼容**：`playbackQuality=AUTO/preferDirectPlay=true/autoPlayNext=true/subtitlePreference=SERVER_DEFAULT`。
- **新字段（末尾追加，按分组列默认值）**：
  - 播放/内核：`kernel=AUTO`、`hwDec=AUTO`、`buffer=BALANCED`、`allowNonSecureDecoder=false`、`seekStepSeconds=10`、`defaultSpeed=1.0f`、`resumeRewindSeconds=0`、`passoutProtectionMinutes=0`、`nextEpisodeCountdownSeconds=10`
  - 画面：`resolution=AUTO_4K`、`refreshRateMode=MATCH_SOURCE`、`aspect=AUTO`、`zoomPercent=100`、`videoRenderSurface=SURFACE_VIEW`、`hdrOutput=AUTO`、`tunnelEnabled=true`、`mpvVideoOutput=GPU_NEXT`、`mpvGpuApi=AUTO`、`mpvTonemap=AUTO`、`mpvScaleAlgorithm=LANCZOS`、`mpvMotionInterpolation=false`
  - 音频：`audioOutputChannels=AUTO`、`media3AudioPassthrough=true`、`mpvAudioPassthrough=false`、`audioOffload=true`、`nightMode=false`、`defaultVolumePercent=80`、`audioDelayMs=0`
  - 字幕：`subtitleLangBackup=OFF`、`showForcedSubtitles=false`、`preferEmbeddedSubtitles=true`、`subtitleStyle=DEFAULT`、`subtitleSizePercent=100`、`subtitlePosition=BOTTOM`、`assOverride=NO_OVERRIDE`、`subtitleDelayTenths=0`
  - 界面/首页：`theme=DARK`、`motionEnabled=true`、`showItemTitles=true`、`homeLayout=STANDARD`、`screenSaverMinutes=15`、`hideWatched=false`、`mergeContinueWatching=true`、`rememberLibraryTab=true`
  - 网络/缓存：`wifiOnlyHighDef=true`、`maxCacheMb=128`
  - 跳过：`skipMode=OFF`、`skipIntro=true`、`skipOutro=true`、`skipCountdownSeconds=5`
- **规则**：选项由 `PlaybackQoSSettings` 校验回落默认；枚举英文 `preferenceValue`，`fromPreference(null/未知)` 落默认，DataStore 不存中文；`SubtitlePreference` 含 `PREFER_ZH_HANT/PREFER_ENGLISH/PREFER_JAPANESE`；`mpvVideoOutput` 仅 `GPU_NEXT`。

### 7.2 接口与契约
- `suspend fun update(transform)`（单次原子 edit 后发布快照）；`resetToDefaults()` 仅清 `emby_settings`，不动 Session/Coil/SavedServer/搜索历史/Key/Trakt。
- `SettingsPreferencesMapping.toAppSettings` 收口；设置快照仅起播/切集读取一次，设置变更不触发 PlaybackInfo/不重启播放；纯 UI 项立即生效；`EnginePlaybackConfig` 契约，`applyPlaybackSettings` 已删除。

### 7.3 设置页
- 代码位于 `SettingsGroups.kt`/`SettingsScreenUi.kt`/`SettingsHtmlComponents.kt`；7 分区：播放/视频/音频/字幕/界面/网络/账户。
- 视觉：固定深色 `#07070A`+环境光、白卡反色焦点、前景与背景同 200ms 动画、`LocalTvMotionEnabled=false` 0ms；禁 `STAGE_BG` 边缘遮罩与 `compositingStrategy=Offscreen+DstIn`。
- 弹窗：`usePlatformDefaultWidth=false`+`ConfigureSettingsDialogWindow()`。
- 焦点：侧栏页签独立 `FocusRequester`（获焦只改 `selectedSection`），`lastRowKeyBySection`/`dialogReturnRowKey`；4 个 `BackHandler` 优先级。
- 提示：`IMAGE_CACHE_CLEARED` 单次保留，新增提示走 `uiState.toast`；`settings.theme` 仍作用其他页面；其余视觉/交互细节见归档 §19b。

### 7.4 禁用行、懒加载与网络
- **禁用行**：`MPV_ONLY_SETTING_KEYS = video/hdr, video/tunnel, video/non_secure, audio/delay_slider`，仅 `kernel=MPV` 可用（否则灰显不可聚焦，胶囊“仅 mpv 生效”）；`firstFocusableRowKey` 跳过禁用行；滑块 LEFT/RIGHT 单次增量夹紧。
- **懒加载**：账户/网络懒加载 `GET Users/{userId}`（120s，失败降级+可聚焦重试）；`GET System/Ping` 手动、in-flight 防连点、延迟从取许可后计时；在线需 INTERNET+VALIDATED。
- **负载**：进入设置仅 `GET System/Info`（120s 缓存 `settings:system-info:{serverUrl}`）；切账户最多 1 次 `GET Users/{userId}`；0 PlaybackInfo；网络类型/本机 IP 纯系统 API（`NetworkTypeProvider` 默认 `NONE`，IP 在 `Dispatchers.IO`）。

### 7.5 账户分组与动作
- **Key 行**：`sources/tmdb_key`/`mdblist_key`/`opensubtitles_key`/`youtube_key`（不回显；`ApiKeyEditorDialog` 见 `docs/api-key-dialog.md`；独立 DataStore 不随重置/登出清除；DataStore > BuildConfig；TMDB/MDBList 保存/清除 `invalidateCache()`；YouTube Key 为 39 位，用于详情页预告片搜索）。
- **Trakt**：`trakt/account`（`TraktAuthDialog`）+ `trakt/scrobble_enabled`（仅已连接可操作；`SettingsUiState` 追加 `traktConfigured/Connected/ScrobbleEnabled/Auth`，仅打开弹窗后轮询）。
- **动作**：`clearImageCache` 3s 冷却；`exportLogs` in-flight+`LogExportResultDialog` 不泄露异常；`requestLogout/confirmLogout`（危险确认默认取消→`logout()`+清 Coil 内存）；`clearWatchHistory`（≤20 页/2000 条串行 DELETE `markUnplayed`、失败计数继续、`truncated`、完成失效 `home:` 前缀、危险确认默认取消、Toast 真实数量、不吞 `CancellationException`）。

### 7.6 ViewModel 契约
- `SettingsViewModel` 既有契约/`SettingsUiState` 字段保留；`start()` 不额外发异步 HTTP；新依赖末尾追加纯 JVM 默认参数。
- 检查更新必须诚实（当前版本+未配置在线更新源+`adb install -r`，不伪造“已是最新版本”）；开源许可列全依赖（含 GPL-3.0/GPL-2.0+）。

### 7.7 屏保
- `IdleSaverController`（注入 clock+scope，单 Job，0=永不启动，`notifyInteraction()` 重置，`onStop` 暂停隐藏、`onStart` 重置）；`MainActivity.dispatchKeyEvent` 刷新并消费按键。
- 纯黑全屏 + `HH:mm` 本地时钟每分钟刷新，无网络无蓝；`PlayerActivity` 不启用。

### 7.8 关于页（`docs/about-prototype.md`）
- 首页顶部栏「关于」入口（`AppRoutes.ABOUT`）；真实版本/内核/设备数据，无服务器行；`moveAboutFocus` 纯函数；本地 0 HTTP；BACK/OK 返回。

## 8. 各页面（细节见各 docs 与归档）

### 8.1 首页（`docs/home-prototype.md`）
- 行序：继续观看→接下来看→最新添加-{库}。
- 显示偏好：`applyHomeDisplayPreferences(rows, layout, hideWatched, mergeContinueWatching)` 纯函数；`LIBRARY_FIRST` 仅移非空非占位 latest 行；`mergeContinueWatching` 本地按 `seriesId` 合并继续观看中的同一剧集，保留最近一条；`hideWatched` 本地过滤 `isPlayed` 并隐藏空行。settings combine 在网络 flow 下游，绝不触发 `loadHome()`。
- 顶栏：服务器胶囊→`servers`、媒体库→首库或 Toast、搜索、片单→`watch`、刷新 3s 冷却、设置、关于。
- 焦点：`dataVersionForFocus` 只恢复一次焦点。
- Hero 播放：电影与分集映射候选直接以 `playItemId` 起播；Series 且 `playItemId` 仍为剧集 id 时先经 `DetailRepository.getSeriesEpisodes`（60s 缓存）解析可播放分集（进行中→首个未看→首集，正片季优先）再起播，解析中防连点，失败回退详情页。
- 详情跳转：`Episode && seriesId!=null` 详情跳所属剧集（`homeDetailTargetId`）。
- Hero 元信息：分集映射出的剧集 Hero 元信息按需经 `DetailRepository.getItem` 补齐（每剧一次、in-flight 去重、失败不重试，写 `heroSeriesMetadata` 合并）。
- Hero Logo：以 TMDB Logo 为主（`images.logos` 选 PNG，中文→英文→无语言→其他，失败/无则回退 Emby Logo，均无用文字 Logo），Logo 下方显示片名；不显示分辨率徽标。

### 8.2 详情（`docs/media-detail-tmdb.md`）
- 数据：Emby 源 + TMDB/MDBList 独立栈（24h 持久缓存、失败不缓存、Key 变更清缓存、`mergeDetailRatings` 优先级 MDBList>TMDB>Emby）。
- 布局：下方自定义 Layout 全高滚动；剧集媒体信息取当集（缺回退剧集）。
- 相关推荐：`RECOMMENDATIONS`（命中缓存 10 分钟/未找到 2 分钟，不触发 PlaybackInfo）。
- 标题区：以 TMDB Logo 为主（无/失败回退 Emby Logo，均无则原大标题），Logo 下方显示片名（单集不显示 Logo）。
- 焦点：`TOP→ACTIONS→[SEASON]→选集/版本→CAST→RECOMMENDATIONS→INFO`。
- 操作：ACTIONS=6（播放/想看/收藏/已看/评分/预告片），收藏与已看写 Emby + Trakt 双同步（详见 `docs/trakt-scrobble.md`）；分享仍移除。预告片（第 6 项）打开页内预告片选择弹窗（YouTube 搜索结果，加载/错误/空态 + 重试/关闭，失败不回显 Key）；选中后解析直链并交 `onPlayTrailer` 打开 `PlayerActivity` 预告片模式，0 `PlaybackInfo`（详见 `docs/trailer.md`）。

### 8.3 媒体库（`docs/library-prototype.md`）
- 筛选：类型页签数据驱动；类型下拉 `GET Users/{userId}/Items/Filters`（120s，失败降级空）；排序四组。
- 缓存：`library:page:{userId}:{libraryId}:{scope}:{startIndex}`；`selectKind/Genre/Sort` 重置分页并 `StartIndex=0`；`refresh()` 3s 冷却仅清本库前缀。
- 页签记忆：`rememberLibraryTab=true` 时经独立 `emby_library_view_state` DataStore 按 `userId|serverUrl|libraryId` 记住并恢复 kind/kindGenre/genre/sort（本地 0 网络，设为 false 不读不写）。
- 分页与焦点：末尾 10 项触发 `onLoadMore()`；焦点 `LibraryArea.TOP/CHIPS/TOOLS/GRID` + 纯函数，弹层焦点锁定，`focusRestoreToken`+`focusedItemId` 恢复。

### 8.4 搜索（`docs/search-prototype.md`）
- 结构：一级 Tab；筛选仅全部/电影/电视剧（不做人物）。
- 查询：追加 `StartIndex` 与 `SEARCH_FIELDS`；`LibraryRepository.search` 返回 `SearchPage`；`loadMore()` 预取/去重/单锁/旧页丢弃；`retryToken` 强制同词重发。
- 历史：`SearchHistoryStore`（按 userId 隔离、≤12 条 MRU、0 网络）仅点击结果进详情时记录；空查询显示最近搜索回填；`clearSearch` 清当前用户历史。
- 榜单（`core/leaderboard/`）：空查询最近搜索下方两行——豆瓣一周（`movie_weekly_best` + `tv_chinese_best_weekly` + `tv_global_best_weekly` 轮转合并去重，必须带 `Referer`）与 Trakt 热门（公开 films/shows trending，`TRAKT_CLIENT_ID` 空则零请求）；失败/空/未配置隐藏整行；`ExternalRequestLimiter` + 独立栈，`leaderboards_v1.json` 24h 缓存（部分成功展示但不写缓存）；点击按 provider id / 标题+年份解析 Emby 条目跳详情（`detail:external-match` 独立缓存 key），未入库/失败只页内 Toast，不写搜索历史；刷新强制重拉且单飞。
- 输入与返回：短按 OK 软键盘、长按 ≥500ms 系统 IME；BACK 软键盘→搜索页签→首页。

### 8.5 启动页（`docs/splash-prototype.md`）
- 状态：六态无 update（`boot`→`connect`→`ready`/`fail`/`auth`/`first`）；有已保存服务器则 boot 后交登录页。
- 行为：`SplashViewModel` 0 网络；`MainActivity` 在 `launchFinished=false` 只渲染 `SplashScreen`；固定深色；仅 `first`/`fail` 有按钮，BACK 全消费不退出；旧 `SessionRestoreScreens` 已移除。

### 8.6 片单（`docs/watch-hub.md`）
- 路由与入口：`AppRoutes.WATCH_HUB = "watch"`；顶栏第 4 页签「片单」；页内分段 tab 最近观看/收藏/想看/在看（Trakt 未连接时隐藏后两个，不发起 Trakt 请求）。
- 最近观看：`getHistoryPage`（`Filters=IsPlayed`，客户端再按 `Played==true` 过滤，30s 缓存 `history:page:{userId}:{start}`）。
- 收藏：`getFavoritePage`（`Filters=IsFavorite`、`Movie,Series`、`SortName/Ascending`，客户端再按 `IsFavorite==true` 过滤，30s 缓存 `favorites:page:{userId}:{start}`）；详情页收藏/已看写成功后 `invalidateAfterUserDataChange` 追加失效 `history:` 与 `favorites:` 前缀。
- 想看/在看：Trakt `fetchWatchlistEntries()`/`fetchPlaybackEntries()` 仅选中且未加载时请求一次；卡片 TMDB 海报（`TmdbArtworkLoader` 仅可视卡片）、点击经 `findLibraryItemForRecommendation` 解析 Emby 条目后跳详情，失败/未入库页内 Toast；`resolvingEntry` 防连点。
- 处理：每 tab 独立分页守卫/30s 缓存/`FocusMemoryStore` key（`recent`/`favorites`）；切 tab 取消在途 Job + 序列号丢弃过期结果；`refresh()` 3s 冷却只清当前 tab（Emby 前缀失效/Trakt 重拉）。
- 布局与焦点：固定 6 列；分段 tab 行（OK 确认切换，LEFT/RIGHT 仅移动）；焦点 `TOP/TABS/GRID`（加载/空/错态 GRID 为状态按钮），BACK 网格→tab 行→顶栏→`onBack()`。

## 9. 测试与文档索引
- **测试**：依赖 JUnit4、coroutines-test、MockWebServer；改动网络/缓存/分页/搜索/重试/播放保护/焦点模型必须新增或更新 JVM 单测；既有测试类清单见 `docs/agents-archive.md` §16。
- **关键实现**：`core/{datastore,auth,common,network,logging,home,detail,library,leaderboard,player,settings,subtitles,skip,trakt,tmdb,mdblist,designsystem}`、`feature/{home,login,detail,library,search,splash,player,settings}`、`navigation/`、`MainActivity.kt`、`EmbyTvApplication.kt`。
- **文档索引**（`docs/`）：`git-workflow.md`、`player-prototype.md`、`media-detail-tmdb.md`、`trailer.md`、`search-prototype.md`、`splash-prototype.md`、`home-prototype.md`、`library-prototype.md`、`watch-hub.md`、`about-prototype.md`、`api-key-dialog.md`、`skip-segments.md`、`trakt-scrobble.md`、`mpv-engine-fixes.md`、`jellyfin-media3-ffmpeg.md`、`stage6-2-fixes.md`、`ui-polish-fixes.md`、`external-cache.md`、`dolby-support.md`、`icon-sources.md`、`danmaku.md`、`akdanmaku-fork.md`、`agents-archive.md`（归档）。
- **真机自检**：登录/会话/切服；各页面；双内核/切换/兜底/字幕/上报/Stopped/面板/BACK；设置分区/弹窗/Key/Trakt/日志/缓存/退出；关于页；logcat 无凭据。
