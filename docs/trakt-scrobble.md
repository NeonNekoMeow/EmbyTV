# Trakt 播放 Scrobble 接入

包含 **Emby → Trakt 的单向播放 Scrobble**（开始、暂停含切后台与停止/播完时上报进度，`stop` 进度达到 80% 时由 Trakt 自动记为已看），以及 Trakt 数据中心与详情页的评分/已看/想看/收藏同步等双向能力（见 §6–§8）。

## 1. 配置 Trakt 应用凭据

在 <https://developer.trakt.tv/apps> 创建 Trakt API 应用后，通过 Gradle 属性或环境变量注入：

```properties
# ~/.gradle/gradle.properties 或环境变量
TRAKT_CLIENT_ID=...
# 旧版 Confidential 应用才需要；新版门户签发 PKCE 公共应用，只有 Client ID
TRAKT_CLIENT_SECRET=...
```

`app/build.gradle.kts` 会写入 BuildConfig 字段 `TRAKT_CLIENT_ID` / `TRAKT_CLIENT_SECRET`，默认空字符串。
`TRAKT_CLIENT_ID` 为必填（为空时设置页显示「未配置」，不发起任何 Trakt 请求）；
`TRAKT_CLIENT_SECRET` 可选，仅非空时才随设备码/刷新/撤销请求发送。真实密钥绝不提交到仓库。

## 2. OAuth 设备码流程

- `POST https://auth.trakt.tv/oauth/device/code` `{ "client_id": ... }`
  → `device_code / user_code / verification_url / expires_in / interval`
- 设置页「账户 → Trakt」打开弹窗展示 `user_code` 与 `verification_url`，按 `interval` 秒轮询
  `POST https://auth.trakt.tv/oauth/device/token`（`client_secret` 仅在已配置时发送）：
  - `200` 成功，保存 token 对并 Toast「已连接 Trakt」
  - `400` 继续等待；`429` 额外等待一个间隔后继续
  - `404` / `409` 设备码无效；`410` 已过期；`418` 用户拒绝
- 关闭弹窗、按返回或取消会立即取消轮询。
- Access token 有效期约 7 天；`TraktRepository.refreshAccessToken()` 在过期前 10 分钟内主动刷新，
  scrobble 遇到 `401` 时只刷新一次并重发一次。Refresh token 为一次性使用，刷新结果在
  `Mutex` 内原子写入独立 DataStore `emby_trakt_config`；刷新被 `400/401/403` 拒绝时清除本地会话。
- 断开连接时尽力调用 `POST https://auth.trakt.tv/oauth/revoke`，失败也会清除本地 token。

## 3. Scrobble 上报

`POST https://api.trakt.tv/scrobble/start|pause|stop`

请求头：

- `Authorization: Bearer <access_token>`
- `trakt-api-key: <client_id>`
- `trakt-api-version: 2`
- `Content-Type: application/json`

请求体（`encodeDefaults=false`，不输出多余 null 字段）：

```json
{ "progress": 50.0, "movie": { "ids": { "imdb": "tt0133093", "tmdb": 603 } } }
{ "progress": 12.5, "episode": { "ids": { "imdb": "tt0959621", "tmdb": 62085, "tvdb": 349232 } } }
```

- 仅支持 `Movie` 与 `Episode`；`ids` 由 Emby `ProviderIds` 忽略大小写映射
  (`Tmdb`/`TheMovieDb`、`Imdb`、`Tvdb`/`TheTVDB`、`Trakt`)，非法或空值丢弃。
- 剧集只使用剧集条目自身的 `ProviderIds`；缺失时跳过本次 scrobble（不额外搜索 Trakt，不发猜测请求）。
- 进度 = `positionMs / durationMs * 100` 夹紧到 0–100，保留一位小数；时长未知时跳过。
- 状态机位于 `core/trakt/TraktScrobbleSession.kt`：
  - 首次播放发送 `start`；暂停 / 切后台发送 `pause`；恢复发送 `start`；
  - 退出、播完（100%）、切集、失败终止发送 `stop`，每会话最多一次；
  - 切内核、切轨、本地版本/画质重建、重载不产生任何额外 Trakt 事件，也不影响
    Emby `PlaybackInfo` / `Playing` / `Progress` / `Stopped` 次数。
- 事件通过 `TraktScrobbler` 的有序队列串行发送（应用级协程作用域），单次整体超时 8 秒；
  失败仅记录动作/状态码/异常类名，不阻塞播放、不进入播放器错误页、不作无界重试。

## 4. 设置与隐私

- 入口：设置 → 账户 → Trakt 分组：`trakt/account`（账户状态/连接/断开）、
  `trakt/scrobble_enabled`（播放时同步，仅在已连接时可操作）与 `trakt/hub`（Trakt 数据中心，仅在已连接时可操作，进入 `AppRoutes.TRAKT`）。
- 网络使用独立 OkHttp/Retrofit 栈（`auth.trakt.tv` 与 `api.trakt.tv` 两个 base URL），
  不继承 Emby 拦截器，不发送 Emby token；日志仅记录 tag/方法/host/状态码/耗时/异常类名，
  绝不记录 token、refresh token、device code、请求体或完整 URL。
- Token 存在独立 DataStore `emby_trakt_config`，不随「重置设置」或 Emby 退出登录清除，
  只有用户在 Trakt 弹窗中「断开连接」才清除；`allowBackup=false` 已禁用备份。
- 应用启动/进入设置页不会发起任何 Trakt HTTP；只读取本地 DataStore 状态（已连接时首页大图会按需请求推荐与热门，见 §9）。

## 5. 测试

- `core/trakt/TraktModelsTest.kt`：ProviderIds 映射、媒体类型过滤、进度计算与凭据校验。
- `core/trakt/TraktScrobbleSessionTest.kt`：状态机去重、暂停/恢复、晚到媒体元数据、播完 100%。
- `core/trakt/TraktRepositoryTest.kt`（MockWebServer）：设备码、轮询状态码映射、token 刷新
  单飞与轮换、401 刷新重试一次、movie/episode 请求体与请求头、开关/未登录跳过、断开清理。
- `core/trakt/TraktScrobblerTest.kt`：有序队列、超时丢弃、异常不影响后续事件。
- `core/player/PlaybackTraktScrobbleTest.kt`：播放生命周期、切内核零额外事件、切集 stop+start、
  无 ID 跳过、自然结束 100%。
- `feature/settings/SettingsTest.kt`：设备码弹窗与取消、连接/断开/开关、未配置与拒绝错误、
  全程零 Emby 请求。
- `core/trakt/TraktExtendedRepositoryTest.kt`（MockWebServer）：账户/统计解析与 60s 快照缓存、
  详情聚合（watchlist/collection/watched/ratings/playback/搜索元数据/related）、剧集 show 进度与分集已看匹配、
  watchlist/collection/history/rating 写入请求体与失效、playback/watchlist/trending/calendar/lists/list items 映射、
  未配置/未连接零请求。
- `feature/detail/DetailViewModelTest.kt`：Trakt 详情加载、想看/评分/已看（Emby+Trakt）/收藏（Emby 收藏+Trakt collection）
  双写与失败提示；`feature/trakt/TraktHubRoute` 由导航 `trakt` 路由承载。
- `core/trakt/TraktHeroMixTest.kt`：首页大图个性化推荐与热门交错、去重、上限与过滤。
- `feature/home/HomeViewModelTest.kt`：首页大图 Trakt 混合解析顺序、未连接零请求、无库内匹配跳过、重复加载与刷新行为。

## 6. 扩展数据读取（60 秒内存快照）

- `TraktRepository` 对 `api.trakt.tv` 的只读端点做 60s 内存快照缓存（失败不缓存，写入成功后按前缀精确失效，
  断开连接/切换账户清空）：`users/settings`、`users/me/stats`、`sync/watchlist/{movies,shows}`、
  `sync/watched/{movies,shows?extended=progress}`、`sync/ratings/{movies,shows,episodes}`、
  `sync/collection/{movies,shows}`、`sync/playback`、`users/me/lists`、
  `users/me/lists/{slug}/items/{movies,shows}`、`calendars/my/shows`、`{movies,shows}/trending`、
  `recommendations/{movies,shows}?limit=10&extended=full&ignore_collected=true&ignore_watched=true`、
  `movies/{id}/related`、`shows/{id}/related`、`search/{idType}/{id}?type=movie|show&extended=full`。
- 所有读取走同一独立外部栈（无 Emby 拦截器、`ExternalRequestLimiter` Semaphore(2)、5/10/10s 短超时），
  每个请求都带 `Authorization: Bearer`、`trakt-api-key: <client_id>`、`trakt-api-version: 2`；
  401 时刷新一次并重试一次，其余失败返回 null、UI 降级为空/重试态，不缓存、不无限重试、不记录 token/URL/请求体。
- 应用启动/进入设置页不发起 Trakt HTTP；账户信息仅在打开已连接的 Trakt 弹窗时读取一次，统计/日历/列表/热门
  仅在进入 Trakt 数据中心对应页签、片单页选中「想看/在看」页签或首页大图加载时读取。

## 7. Trakt 数据中心（`feature/trakt/`，路由 `trakt`）

- 入口：设置 → 账户 → Trakt →「Trakt 数据中心」（仅已连接可操作）；顶部返回 + 6 个页签：
  继续观看（`sync/playback` 进度）、想看（`sync/watchlist`）、我的列表（`users/me/lists`，可进入列表项）、
  热门（`movies|shows/trending`）、播出日历（`calendars/my/shows` 14 天）、观看统计（`users/me/stats`）。
- 列表项点击 OK 时按 TMDB/标题解析为 Emby 媒体库条目并跳转详情页；未找到或失败仅页内 Toast，
  不打开外部链接、不发起猜测请求；失败态可聚焦重试。页面使用 `TvScreen`、`tvFocusable`、
  `HarmonyOsFontFamily`/纯文本布局，无蓝色、无系统 Toast。
- 焦点：首次进入只聚焦一次顶部返回；打开自定义列表后加载中回退返回，加载完成聚焦首个条目
  （空列表回退返回、失败聚焦重试）；关闭列表后回到对应列表行（行不在当前可见节点时回退首个列表行或返回）。

## 8. 详情页 Trakt 操作与展示

- 详情加载后异步读取当前条目的 Trakt 快照（watchlist/collection/watched/ratings/playback/搜索结果元数据/related），
  不阻塞 Emby/TMDB/MDBList，不触发 `PlaybackInfo`；剧集/单集额外读取父剧 ProviderIds 用于 show 级 wanted/collection/progress。
- 标题区评分行追加 Trakt 社区评分（`RatingSource.TRAKT`，固定排在 MDBList 四源之后，缺失隐藏）；
  元数据行追加真实 `Trakt 已看 x/y 集` 与 `Trakt 进度 n%`；相关推荐行合并 Trakt related（按 TMDB id 去重，
  通过既有 `resolveRecommendation` 解析 Emby 条目）。
- ACTIONS 依次为：播放、想看（Trakt watchlist，单集映射到父剧）、收藏（Emby `FavoriteItems` + Trakt collection 双写，
  状态取二者并集）、已看（Emby `PlayedItems` + Trakt `sync/history` 双写）、评分（Trakt `sync/ratings`，1–10 分或清除）。
  每个写操作有 in-flight 锁、永不自动重试；成功后本地更新 StateFlow 与精确失效相关缓存，失败仅页内 Toast；
  未连接 Trakt 时想看/评分置灰，触发后页内提示“未连接 Trakt，请先在设置中连接。”且不发起请求；收藏/已看仍可操作 Emby。评分弹窗为全屏遮罩 Dialog，D-pad 可选择 1–10/清除/取消。
- Emby 用户元数据写操作新增 `FavoriteItems`（POST/DELETE），沿用既有 `PlayedItems` 精确失效策略；
  Trakt 写操作不会改变 Emby `PlaybackInfo/Playing/Progress/Stopped` 次数。

## 9. 首页大图（个性化推荐混杂热门观看）

- 首页加载完成且 Trakt 已配置、已连接时，`HomeViewModel` 异步请求 `recommendations/movies` +
  `recommendations/shows`（个性化推荐，忽略已收藏/已看）与 `movies/trending` + `shows/trending`（热门观看），
  走同一独立外部栈、限流、60s 快照缓存与脱敏日志；未配置/未连接时零 Trakt 请求。
- `mixTraktHeroEntries(personalized, trending, limit = 8)` 各来源先电影/剧集交错，再按「个性化 → 热门 →
  个性化 → 热门…」交错混合，按任意共享 provider id（trakt/imdb/tmdb/tvdb）或「类型 + 标题 + 年份」去重，
  忽略分集与空条目；任一来源失败/为空仍保留另一来源。
- 混合条目逐条解析为 Emby 媒体库 Movie/Series（首页行内已有同 TMDB 条目时直接复用；否则经
  `DetailRepository.findLibraryItemForRecommendation` 与 `getItem` 解析，命中/未命中缓存沿用既有策略）；
  库内不存在的条目静默跳过，不展示无法播放的 Trakt 条目。
- 结果写入 `HomeUiState.traktHeroCandidates` 作为首页 Hero 候选；为空（未连接、无推荐/热门、全部不在库内、
  请求失败且无历史候选）时回退为原有行候选 `heroCandidates(rows)`。同用户同服务器页面会话内只加载一次，
  手动刷新首页会重新请求；失败保持已有候选且不自动重试；不触发 Emby `PlaybackInfo`/`Playing`/排序请求。
