# 详情页预告片（YouTube 搜索 + 内置播放页）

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

## 2. 数据源与配置

- **搜索**：YouTube Data API v3 `GET https://www.googleapis.com/youtube/v3/search`，参数 `part=snippet&type=video&maxResults=10&videoEmbeddable=true&q=<query>&key=<key>`。解析 `items[].id.videoId`、`snippet.title/channelTitle/thumbnails`（high→medium→default），标题做基本 HTML 实体反转义，按 videoId 去重，最多 10 条。
- **播放地址解析**：YouTube Data API 不提供播放流，因此按顺序调用第三方解析端点获取**带音轨的渐进流（muxed）**：
  1. Piped `/streams/{videoId}`：取 `videoStreams` 中 `videoOnly=false` 的项，`format=MPEG_4`/`mimeType` 含 `mp4` 优先，`quality` 解析高度；
  2. Invidious `/api/v1/videos/{videoId}?local=true`（经实例代理避免古哥视频 IP 绑定）：取 `formatStreams`（混合流），`container=mp4`/`type` 含 `video/mp4` 优先，`height`/`qualityLabel`/`quality` 解析高度。
  - 选择规则（`selectBestTrailerStream`）：仅接受 http/https URL；MP4 优先；在 1–1080p 中取最高分辨率；仅有 >1080p 时取最低（避免超高码率）；多端点逐个回退，全部失败返回 `RESOLVE_FAILED`。
  - 默认端点列表：Piped `pipedapi.kavin.rocks`、`pipedapi.adminforge.de`、`api.piped.private.coffee`；Invidious `inv.nadeko.net`、`yewtu.be`、`invidious.nerdvpn.de`。实例不可用时自动继续下一个。
- **Key 配置**：设置页「账户」分区「元数据与评分」新增 `sources/youtube_key`（39 位字母/数字/`_`/`-`，掩码弹窗，见 `docs/api-key-dialog.md`）。独立 DataStore `emby_youtube_config`（`youtube_api_key`），不随设置重置/登出清除；优先级 DataStore > `BuildConfig.YOUTUBE_API_KEY`（Gradle 属性/环境变量 `YOUTUBE_API_KEY`，默认空，不提交真实密钥）。
- 未配置 Key：搜索/解析均零请求，弹窗显示「请先在设置 → 账户中配置 YouTube API Key」。
- 错误映射：`NOT_CONFIGURED`、`AUTH`（401/403）、`RATE_LIMIT`（429）、`TIMEOUT`、`NETWORK`、`INVALID_RESPONSE`（400/解析失败/空响应/非法 videoId）、`EMPTY`（0 结果）、`RESOLVE_FAILED`。

## 3. 网络与安全约束

- 独立外部 OkHttp 栈（`NetworkModule.buildExternalHttpClient(tag = "YoutubeTrailerNetwork")`）：不带 Emby 拦截器、鉴权头或 token；短超时 5/10/10s + callTimeout 15s；`retryOnConnectionFailure(false)`；不自动重试。
- 外部请求共用 `ExternalRequestLimiter`（Semaphore 2）；失败不缓存；不新增持久缓存文件。
- 日志仅 `SanitizedExternalLoggingInterceptor` 记录 tag/方法主机/状态/异常类/耗时；Key、查询串、完整 URL、响应体、异常 message 均不进日志或异常文本；取消时取消 OkHttp Call。
- 搜索 Key 仅作为 YouTube 官方要求的 `api_key` 查询参数发给 `www.googleapis.com`；不发送到解析端点。

## 4. 内置播放页复用

- `PlayerActivity` 新增预告片 extras：`trailerUrl` + 可选 `trailerTitle`（`newTrailerIntent`）；存在 `trailerUrl` 时走 `PlayerViewModel.startTrailer(streamUrl, title)`，不读取 `itemId`。
- `PlayerViewModel` 为预告片构造独立 `PlaybackController` + `TrailerPlaybackRepository`（返回合成 `PlaybackSessionPlan`：`isDirectPlay=true`、`serverUrl=""`、`playSessionId=""`、空轨道），并注入 `NoOpPlayerExtrasSource`/`NoOpSkipSegmentSource`/`NoOpTraktScrobbleSink`/`NoOpSeekPreviewSource`/`InMemoryPlaybackPreferenceStore`：
  - `reportPlaying`/`reportProgress`/`reportStopped` 全部成功返回但不发 HTTP，0 `PlaybackInfo`/`Playing`/`Progress`/`Stopped`；
  - 不写 `PlaybackPreferences`、不启用跳过片头片尾、Trakt 上报、下一集提示/倒计时、seek 预览、弹幕（`syncDanmakuItem` 直接跳过）；
  - 沿用 `SettingsStore.kernel` 选择 Media3/mpv（AUTO → `PlayerPreferences.defaultEngine()`），沿用一个控制页的播放/暂停、seek、倍速、比例、音量、字幕外观等本地能力；mpv 因 `serverUrl` 为空不会注入 Emby 请求头。
- 标题显示为所选预告片标题；退出方式与普通播放一致（BACK/结束 Activity → `stopAndRelease`）。

## 5. 单测

- `TrailerRepositoryTest`：查询词 CJK/英文/年份/原名回退、HTML 反转义、流选择（MP4 优先、≤1080p、仅超高时取最低、非法 URL 丢弃、高度解析）；YouTube 搜索解析与参数断言（`key`、`q`、`maxResults` 等）、未配置零请求、403/429/空/非法 JSON 映射；Piped 解析与 Invidious 回退、全部失败 `RESOLVE_FAILED`、非法 videoId。
- `TrailerPlaybackRepositoryTest`：合成直放 plan、空服务端身份、上报方法成功且无网络。
- `DetailViewModelTest`：触发搜索、查询词、结果写入、选择后解析并发出一次性 `TrailerPlayRequest`（消费后清空）、未配置错误文案、关闭清理状态。
- `DetailPrototypeModelsTest`：ACTIONS 6 项焦点夹紧。
- `SettingsTest` / `ApiKeyDialogModelsTest` / `SettingsPureHelpersTest`：YouTube Key 39 位校验、保存/清除、Toast 不回显、弹窗返回行与提示映射。
