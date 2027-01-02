# 详情页预告片（免 Key 的 YouTube 搜索 + 内置播放页）

## 1. 入口与交互

- 详情页操作行 ACTIONS 共 6 项：播放、想看、收藏、已看、评分、**预告片**（第 6 项，`LucideIcons.Film`，文案 `detail_action_trailer`）。焦点规则沿用 `DetailPrototypeModels`（`detailAreaItemCount(ACTIONS) = 6`，左右夹紧不循环）。
- 点击预告片打开页内弹窗 `DetailTrailerDialog`（`Dialog(usePlatformDefaultWidth = false)` + `TrackModalDialog()`，不透明底 `#26262B` + 全屏 50% 遮罩），显示：
  - 顶部标题「预告片」与右上解析中提示「正在获取播放地址…」；
  - 加载态（旋转弧 + 「正在搜索预告片…」）；
  - 错误/空态文案 + 底部按钮 `[重试] [关闭]`（默认焦点在重试，无结果时关闭可聚焦）；
  - 结果列表 `TvLazyColumn`：每条显示 YouTube 缩略图、标题（两行截断）、频道名；首条默认焦点；BACK/遮罩关闭并取消在途请求。
- 选中结果后弹窗内显示解析中状态并禁止重复选择；解析成功关闭弹窗并以一次性 `TrailerPlayRequest(id, streamUrl, title)` 交 `DetailRoute` 的 `onPlayTrailer` 打开 `PlayerActivity`；失败在弹窗顶部显示对应错误，保留结果可重选。
- 查询词由 `buildTrailerSearchQuery(title, originalTitle, year)` 生成：分集详情使用所属剧集名（缺失回退分集名）；标题含 CJK 追加「预告片」，否则追加「trailer」；有年份时加入年份；标题为空回退 `originalTitle`，仍为空零请求。
- 每次点击触发一次搜索；切换条目/关闭弹窗/加载取消旧 Job，过期结果不覆盖；不预取。

## 2. 免 Key 的 YouTube 访问（yt-dlp 风格 InnerTube + 兜底）

不需要用户配置任何 YouTube API Key（设置页无 YouTube Key 行）。实现方式与 yt-dlp 相同：直接调用 YouTube InnerTube 接口，仅使用 YouTube 客户端公开的 Innertube 公共 client key（常量，非用户密钥）。

- **搜索**：优先 `POST https://www.youtube.com/youtubei/v1/search?key=<公共 client key>`，`WEB` client 上下文（`clientName=WEB`、`clientVersion`、`hl=zh-CN`、`gl=US`）+ `query`。从响应递归收集 `videoRenderer`：`videoId`、`title.runs/simpleText`、`ownerText`/`longBylineText`、`thumbnail.thumbnails`（取最大宽度）；标题做基本 HTML 实体反转义；按 videoId 去重、最多 10 条。
- **播放地址解析**：按 yt-dlp 思路逐一尝试多个 YouTube 客户端 profile 调用 `POST https://www.youtube.com/youtubei/v1/player?key=<公共 client key>`（body 含 `context.client`、`videoId`、`contentCheckOk/racyCheckOk`，请求头带对应客户端 `User-Agent` 与 `X-YouTube-Client-Name/Version`）：
  - 客户端顺序：`ANDROID_VR` → `IOS` → `TVHTML5_SIMPLY_EMBEDDED_PLAYER` → `ANDROID`；
  - `playabilityStatus.status != OK` 或无直链时继续下一个客户端；
  - 解析 `streamingData.formats` 中已有 `url` 的**渐进流（带音轨）**（`signatureCipher` 形式需 JS 解签，跳过）；MP4 优先，1–1080p 中取最高分辨率；`videoDetails.title` 作为标题。
- **兜底提供方/解析方**（仅当 InnerTube 失败或无结果时按顺序回退）：
  - Piped：搜索 `GET {base}/search?q=...&filter=videos`；解析 `/streams/{videoId}` 的 `videoStreams`（仅 `videoOnly=false`）；
  - Invidious：搜索 `GET {base}/api/v1/search?q=...&type=video`；解析 `/api/v1/videos/{videoId}?local=true` 的 `formatStreams`。
  - 默认端点：Piped `pipedapi.kavin.rocks`、`pipedapi.adminforge.de`、`api.piped.private.coffee`；Invidious `inv.nadeko.net`、`yewtu.be`、`invidious.nerdvpn.de`（搜索回退最多各尝试前 2 个）。
- 错误映射：`AUTH`（401/403）、`RATE_LIMIT`（429）、`TIMEOUT`、`NETWORK`、`INVALID_RESPONSE`（400/解析失败/空响应/非法 videoId）、`EMPTY`（0 结果）、`RESOLVE_FAILED`（所有客户端与实例均无法解析直链）。搜索错误取优先级最高者；出现硬错误时不会被 `EMPTY` 覆盖。
- 说明：InnerTube 响应结构与客户端风控由 YouTube 侧控制，可能随服务端调整失效；此时自动回退 Piped/Invidious 实例。如果网络无法访问 `www.youtube.com` 或全部实例不可用，会显示对应错误提示。

## 3. 网络与安全约束

- 独立外部 OkHttp 栈（`NetworkModule.buildExternalHttpClient(tag = "YoutubeTrailerNetwork")`）：不带 Emby 拦截器、鉴权头或 token；短超时 5/10/10s + callTimeout 15s；`retryOnConnectionFailure(false)`；不自动重试。
- 外部请求共用 `ExternalRequestLimiter`（Semaphore 2）；失败不缓存；不新增持久缓存文件。
- 日志仅 `SanitizedExternalLoggingInterceptor` 记录 tag/方法主机/状态/异常类/耗时；查询串、完整 URL、响应体、异常 message 均不进日志或异常文本；取消时取消 OkHttp Call。
- 公开 client key 仅为 YouTube InnerTube 协议要求的客户端常量（与浏览器/yt-dlp 相同），不来自用户输入，不写入日志或设置页。

## 4. 内置播放页复用

- `PlayerActivity` 新增预告片 extras：`trailerUrl` + 可选 `trailerTitle`（`newTrailerIntent`）；存在 `trailerUrl` 时走 `PlayerViewModel.startTrailer(streamUrl, title)`，不读取 `itemId`。
- `PlayerViewModel` 为预告片构造独立 `PlaybackController` + `TrailerPlaybackRepository`（返回合成 `PlaybackSessionPlan`：`isDirectPlay=true`、`serverUrl=""`、`playSessionId=""`、空轨道），并注入 `NoOpPlayerExtrasSource`/`NoOpSkipSegmentSource`/`NoOpTraktScrobbleSink`/`NoOpSeekPreviewSource`/`InMemoryPlaybackPreferenceStore`：
  - `reportPlaying`/`reportProgress`/`reportStopped` 全部成功返回但不发 HTTP，0 `PlaybackInfo`/`Playing`/`Progress`/`Stopped`；
  - 不写 `PlaybackPreferences`、不启用跳过片头片尾、Trakt 上报、下一集提示/倒计时、seek 预览、弹幕（`syncDanmakuItem` 直接跳过）；
  - 沿用 `SettingsStore.kernel` 选择 Media3/mpv（AUTO → `PlayerPreferences.defaultEngine()`），沿用一个控制页的播放/暂停、seek、倍速、比例、音量、字幕外观等本地能力；mpv 因 `serverUrl` 为空不会注入 Emby 请求头。
- 标题显示为所选预告片标题；退出方式与普通播放一致（BACK/结束 Activity → `stopAndRelease`）。

## 5. 单测

- `TrailerRepositoryTest`：查询词 CJK/英文/年份/原名回退、HTML 反转义、流选择（MP4 优先、≤1080p、仅超高时取最低、非法 URL 丢弃、高度解析）；InnerTube 搜索解析（嵌套 `videoRenderer`、去重、标题/频道/缩略图）与请求断言（POST、`/youtubei/v1/search`、client 头、无用户 Key）；空查询零请求；InnerTube 失败→Piped→Invidious 搜索回退；403/429/空/非法 JSON 映射；InnerTube player 直链解析、非 OK 客户端跳过并切换下一个 client、失败→Piped→Invidious 解析回退、全部失败 `RESOLVE_FAILED`、非法 videoId。
- `TrailerPlaybackRepositoryTest`：合成直放 plan、空服务端身份、上报方法成功且无网络。
- `DetailViewModelTest`：触发搜索、查询词、结果写入、选择后解析并发出一次性 `TrailerPlayRequest`（消费后清空）、搜索失败错误文案、关闭清理状态。
- `DetailPrototypeModelsTest`：ACTIONS 6 项焦点夹紧。
- `SettingsTest` / `ApiKeyDialogModelsTest` / `SettingsPureHelpersTest`：既有三类 Key 行为保持不变（无 YouTube Key 行）。
