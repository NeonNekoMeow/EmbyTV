# 媒体详情页与 TMDB 数据源 / API Key 配置

依据 `emby-media-detail.html`（1920×1080 设计 px，density 2 下 960×540dp）用 Kotlin + Compose for TV 原生重写
`feature/detail/`；视觉、焦点和交互逻辑见 `DetailScreen.kt`、`DetailPrototypeModels.kt`。

## 1. 数据来源分工

| 数据 | 来源 | 说明 |
|---|---|---|
| 标题 / 原名 / 类型 / 简介 / 类型（genres） | TMDB 优先，缺失回退 Emby | 剧集 `/3/tv/{id}`、电影 `/3/movie/{id}`，`language=zh-CN` |
| 剧照、选集缩略图、演职人员头像 | TMDB 图片配置 base | `/3/configuration` 的 `images.secure_base_url` + `w1280` / `w500` / `w185`；无 TMDB 图时回退 Emby 图片（`EmbyImageUrlBuilder`，必带 maxWidth）；仍没有则黑色底/中性占位，不使用彩色渐变 |
| 季与分集（季名、年份、集数、集标题、简介、时长、缩略图） | Emby 季/集列表 + TMDB `/3/tv/{id}/season/{n}` 合并 | Emby 仍提供每集 `Id`、`UserData`（已看/进度）与 `MediaSources[0].Size`；TMDB 覆盖显示字段 |
| 演职人员（姓名、角色/职能、头像） | TMDB `credits.cast` + `crew`（Director / Writer / Screenplay / Teleplay） | 缺失时回退 Emby `People`（含 `PrimaryImageTag`） |
| 评分（IMDb / TMDB / 烂番茄 / M站，固定顺序） | **MDBList 评分聚合**为主，TMDB `vote_average` / Emby 最终回退 | MDBList 独立 `core/mdblist/` 客户端：`/imdb/{movie\|show}/{id}` 优先，失败回退 `/tmdb/{movie\|show}/{id}`；缺 ProviderIds 时用 TMDB 搜索得到的 id 回退。取不到的来源整项隐藏，不显示“暂无”、绝不编造 |
| 分级 | TMDB `content_ratings`（剧集，CN → US → 第一项）或 `release_dates`（电影，CN → US → 其他，优先 type=3 院线） | 缺失回退 Emby `OfficialRating` |
| 首播/上映日期、国家地区、语言 | TMDB `first_air_date` / `release_date`、`production_countries`、`spoken_languages` | 缺失隐藏对应行 |
| 播放版本 / 媒体规格 | Emby `MediaSources` + `MediaStreams` | 版本名、分辨率、帧率、编码、HDR、色彩空间/范围、音频编码/声道/采样率、大小、容器、字幕（内封/外挂计数） |
| 已看、播放进度 | Emby `UserData` + Trakt 快照 | 播放按钮文案/绿色进度条、已看完对勾；Trakt 已看/进度仅作真实补充展示；收藏/已看/想看/评分接入 Trakt 双向同步（分享仍移除，详见 `docs/trakt-scrobble.md` §8） |
| 播放流与播放写操作 | Emby | `onPlay(itemId, mediaSourceId)` 打开现有 `PlayerActivity`；已看写 Emby `PlayedItems` + Trakt `sync/history`，收藏写 Emby `FavoriteItems` + Trakt collection |
| 相关推荐（横版剧照卡） | TMDB `recommendations`（空时 `/similar` 兜底）+ Emby 库内匹配 | 详情 `append_to_response` 附带推荐，随 `TmdbCacheStore` 详情缓存（24h）保存；点击 OK 时按 `tmdb.{id}` ProviderId 优先、标题+原名/年份 ±1 回退匹配 Emby 条目，命中跳转详情页，未找到/失败仅 Toast |
| 预告片 | 免 Key 的 YouTube InnerTube 搜索/解析（yt-dlp 风格），Piped/Invidious 兜底（按需） | 点击操作行第 6 项「预告片」打开页内选择弹窗；查询词由标题（分集用所属剧集名）/年份/CJK 判定生成，无需用户配置 API Key；选中结果解析出带音轨的渐进流后交 `onPlayTrailer` 用 `PlayerActivity` 预告片模式播放（0 `PlaybackInfo`/上报）。详见 `docs/trailer.md` |

### 评分来源说明（MDBList 聚合 + 诚实降级）

评分统一由 `mergeDetailRatings(item, tmdb, mdblist)` 合并，首屏评分行与“详情信息”面板的“评分”两列网格共用同一份
`hero.ratings`，切换版本/焦点移动不会重新请求：

1. **MDBList（主）**：独立 OkHttp/Retrofit 栈请求 `https://api.mdblist.com/imdb/{movie|show}/{imdbId}`
   或 `/tmdb/{movie|show}/{tmdbId}`，Key 仅通过官方要求的 `apikey` 查询参数传递，并带 `Accept-Language: zh-CN`。
   解析 `ratings` 数组，按 `source` 独立映射固定四源：`imdb`(10 分制)、`tmdb`(10 分制)、
   `tomatoes`/Rotten Tomatoes(百分制 → `%`)、`metacritic`(百分制 → `/100`)；`value` 缺失时回退 `score`
   （10 分制取 `score/10`）；缺失、为 0、负数或超范围则该来源保持 null 并整项隐藏。
   IMDb 请求失败时自动回退 TMDB 端点；Emby 无 ProviderIds 时 `DetailViewModel` 用 TMDB 搜索结果 id 回退。
2. **TMDB 回退**：MDBList 无 `tmdb` 项或未配置/请求失败时，TMDB 评分使用 `vote_average`。
3. **Emby 最终回退**：IMDb 回退 `CommunityRating`，烂番茄回退 `CriticRating`（0–100）；M站无 Emby 回退。

TMDB 请求与 MDBList 请求在 `DetailViewModel` 并行启动，任一失败只隐藏对应字段、不阻塞另一方也不抛页面错误；
Key/完整 URL 不写入日志、异常信息或 DiagnosticLog。MDBList 结果写入持久化 `MdblistCacheStore`
（`filesDir/external_cache/mdblist_v1.json`，按类型+IMDb/TMDB id，**24 小时**从写入时刻起算、读取不续期、
进程/设备重启后按剩余有效期命中，最多 500 条 LRU），失败不缓存。`mapMdblistRatings()`、`mergeDetailRatings()` 与 `buildRatings()`
均为纯函数（固定顺序、缺失过滤、格式 `8.6/10`、`94%`、`78/100`），单测见 `MdblistRepositoryTest` 与
`DetailPrototypeModelsTest`。

## 2. 外部服务 API Key 配置（TMDB / MDBList / OpenSubtitles，设置页填写，不硬编码、不提交真实密钥）

**推荐入口：设置页 → “账户”分区 → “元数据与评分”分组**：

- **TMDB API Key**、**MDBList API Key**、**OpenSubtitles API Key** 三个 Action 行仅显示“已配置/未配置”，不回显 Key，也不进入参数胶囊/日志/无障碍文本；（预告片免 Key，使用 InnerTube 公开 client key + Piped/Invidious 兜底，无设置行）；
- 遥控器 OK 打开编辑弹窗（按 `emby-input-dialog.html` 重做，细节见 `docs/api-key-dialog.md`）：输入框默认掩码显示，右侧眼睛按钮/OK 切换明文；真实 `BasicTextField` 承接系统输入法/手机遥控键盘/粘贴（不自建软键盘），打开时输入框获焦且光标置末尾；严格校验三类 Key（TMDB 32 位 `0-9a-fA-F` 十六进制；MDBList 25 位、OpenSubtitles 16 位，允许字母/数字/`_`/`-`），按“空 → 非法字符 → 长度”顺序仅在按保存/在输入框按 OK 时报错，输入过程中只更新计数并清除旧错误；空值不再清除 Key；已配置时弹窗按钮行额外显示「清除」次级按钮，按下即清空该 Key 并关闭；合法保存自动 trim、保持原大小写，关闭弹窗并提示 Toast「已保存」；取消/返回不落盘；无网络校验；
- 保存/清除后调用对应 `invalidateCache()`（`suspend`），立即清空内存缓存并删除 `tmdb_v1.json` / `mdblist_v1.json`，详情页下次进入/刷新读取新 Key；不影响正在播放的会话；
- 三个 Key 分别存独立 DataStore：`emby_tmdb_config`（`tmdb_api_key`）、`emby_mdblist_config`（`mdblist_api_key`）、`emby_subtitles_config`（`opensubtitles_api_key`）；
  设置重置（`emby_settings`）与退出登录都不会清除这些 Key，除非用户主动清空。

构建期可选注入（默认空，绝不提交真实密钥）：

```properties
# ~/.gradle/gradle.properties 或环境变量 / -P 参数
TMDB_API_KEY=<tmdb key>
MDBLIST_API_KEY=<mdblist key>
```

解析优先级（`TmdbKeyResolver` / `MdblistKeyResolver`）：运行时 DataStore 覆盖 > `BuildConfig.TMDB_API_KEY` /
`BuildConfig.MDBLIST_API_KEY` > 空。未配置时对应客户端 `isConfigured() == false`：TMDB 只使用 Emby 字段，
MDBList 不发出任何请求，评分按 TMDB/Emby 可用项降级，页面不报错。

TMDB 认证方式：v3 API Key（普通字符串）作为 `api_key` 查询参数；v4 API Read Access Token（JWT 形式）只放在
`Authorization: Bearer` 请求头。MDBList Key 仅按官方要求作为 `apikey` 查询参数。两者都使用各自独立的
OkHttp/Retrofit 栈（不带 Emby base/auth/logging 拦截器），不复用 Emby token；`retryOnConnectionFailure(false)`，
失败不自动重试；Key 与完整 URL 不进入日志、异常消息或 DiagnosticLog。

认证方式：

- v3 API Key（普通字符串）：作为 `api_key` 查询参数（仅发往独立 TMDB OkHttp 客户端，绝不经过 Emby 日志/鉴权拦截器）；
- v4 API Read Access Token（JWT 形式，如 `eyJ...`）：只放在 `Authorization: Bearer` 请求头，不进入 URL。

TMDB 客户端（`NetworkModule.provideTmdbApi`）使用独立 OkHttp/Retrofit 栈：不带 Emby 的 base URL/auth/logging
拦截器，不复用 Emby token；`retryOnConnectionFailure(false)`，失败不自动重试。

## 3. 匹配与缓存

- 匹配：优先 Emby `ProviderIds["Tmdb"]`；缺失时用片名 + 年份（`productionYear`）调用
  `/3/search/tv` 或 `/3/search/movie`（`language=zh-CN`）。剧集分集页会读取已缓存的父剧集详情后匹配 TMDB 剧集。
- 详情：`/3/tv|movie/{id}?append_to_response=credits,external_ids,content_ratings|release_dates,images,recommendations&language=zh-CN`。
- 相关推荐：随详情 `recommendations` 一并返回（`TmdbMappers.toRecommendations` 过滤 adult/无效/无标题/自身、去重并截取最多 12 条），推荐为空时再请求一次 `/3/{type}/{id}/similar` 兜底；失败只隐藏该行。
- 分集：`/3/tv/{id}/season/{n}?language=zh-CN`；仅在当前季变化时读取一次。
- 缓存：持久化 `TmdbCacheStore`（`filesDir/external_cache/tmdb_v1.json`，`version=1`，最多 500 条 LRU，墙钟 `WallClock` 计算 `storedAt/expiresAt`，原子替换，损坏/旧版本静默重建）与 `ExternalRequestLimiter`（Semaphore 2）：
  - `tmdb:config`、`tmdb:detail:{type}:{id}`（含 `recommendations`）、`tmdb:search:{type}:{title}:{year}`、`tmdb:season:{id}:{n}` 全部 **24 小时**，从写入时刻起算，读取不续期；进程/设备重启后按剩余有效期命中；
  - 写入在返回结果前 await 落盘；回拨时钟/`storedAt > now` 或超 24h 的条目加载时丢弃；文件只保存领域快照，不保存 API Key/请求 URL；
  - 失败不缓存；焦点移动、版本切换、演职人员聚焦、复制详情均不触发任何网络请求。
- 相关推荐库内匹配（仅点击时发生，不预取）：先 `GET Users/{userId}/Items?AnyProviderIdEquals=tmdb.{id}&Recursive=true&IncludeItemTypes=Movie|Series`（`NetworkRequestLimiter`），无匹配/异常时回退 `searchItems` 标题搜索与原名搜索，由纯函数 `RecommendationMatcher.selectBestMatch` 按类型 + 年份 ±1 选优并排除当前条目（单集同时排除所属剧集）；命中 `detail:recommendation-match:{userId}:{type}:{tmdbId}` 缓存 10 分钟、确认未找到缓存 2 分钟，失败不缓存不重试；命中通过 `detail/recommendationOpenItemId` 一次性事件调用路由 `onOpenItem` 打开 Emby 详情，未找到/失败分别 Toast，不触发 `PlaybackInfo`。
- TMDB 失败只降级隐藏对应字段，不会把详情页切到错误态；Emby 详情/季/集失败仍沿用原型舞台风格错误页与手动重试（不自动重试）。

## 4. 视觉 / 焦点实现要点

- 下方内容（top 852）用自定义 `Layout` 以 `maxHeight = Infinity` 测量完整高度（`wrapContent` 自身高度），不受舞台剩余
  228px 限制；实际内容高度与每行顶部位置通过 `onSizeChanged`/`onGloballyPositioned` 回传，滚动偏移按实测值计算；
  下方渐变/底色由全舞台 `drawBehind` 层绘制并始终铺到屏幕底部（`#0A0A0D`），行缺失时其余行上移紧跟；
  舞台根 `Box` 保持 `clipToBounds`；末行滚到底时底部距屏幕下沿 140 设计 px。

- 舞台以 `BoxWithConstraints` 计算 `scale = min(w/1920, h/1080)`，全部尺寸/字号按设计 px × scale 换算 dp/sp；
  字体统一 HarmonyOS Sans SC，数值使用 `tnum` 的 `TextStyle(fontFamily = HarmonyOsFontFamily, ...)`。
- 全幅 TMDB 剧照/Emby 背景 + 左侧与底部双层渐变压暗；无蓝色、无彩色渐变占位。
- 标题区 Logo：非单集条目以 TMDB `images.logos` 选中的 PNG（`w500`，中文 → 英文 → 无语言 → 其他，取 vote 最高，跳过 SVG）为主，失败或无 TMDB Logo 时回退 Emby `ImageTags.Logo`（`EmbyImageUrlBuilder.logo(maxWidth=800)`）；Logo 下方显示片名（52/700，无 Logo 时保持原 92/700 大标题）；单集详情不显示 Logo。
- 固定顶栏（返回胶囊 / 设置；分享入口仍移除）、首屏标题区（评分行可含 Trakt 社区评分，操作行含 播放按钮与 5 个图标+文字按钮：想看 Bookmark/BookmarkCheck、收藏 Heart、已看 Circle/CircleCheck、评分 Star、预告片 Film，各按钮高 64dp、图标 28dp + 24sp 功能名（想看/收藏/已看/评分/预告片），状态文案写入 contentDescription）、右侧只读署名、下方可滚动内容（top 852）：
  - 剧集：选集行（季下拉胶囊、420×236 缩略图 + 标题 + 两行简介 + 左上集号 + 右下时长 + 底部进度 + 已看绿勾）；
  - 电影：播放版本行（460×150 信息卡、当前徽标按真实 `MediaSource.id`）；
  - 演职人员行（176 圆形头像 + 居中姓名 + 角色/职能）；
  - 相关推荐行（420×380 横版剧照卡：w500 backdrop 缺图回退 poster/中性首字占位、类型角标、片名、年份 · 类型 · 评分、两行简介；无推荐时整行隐藏）；
  - 详情信息面板（1728 宽、圆角 28、单一焦点项）：左侧关于 + 评分两列，右侧媒体信息四组；OK 复制
    `buildDetailCopyText()` 拼装的文本并弹出“已复制详情信息”；剧集“当集大小”随选集行焦点移动刷新，离开保持最后选中集。
- 区域顺序：`TOP → ACTIONS → [SEASON] → 选集/播放版本 → CAST → RECOMMENDATIONS → INFO`，ACTIONS 共 6 项（含预告片），上下不循环、左右夹紧、顶栏/按钮行恢复上次索引；
  初始焦点“播放”；回退（BACK）逐级回上一区域，在顶栏时返回上一页。季下拉打开时焦点锁定弹层、底层焦点态清除、背景模糊。
- 焦点态仅白/中性色：顶栏胶囊与圆形按钮 1.08 白卡黑字 + 4px 外环；主按钮 1.06（三点“更多”按钮暂时移除）；图片类卡片 1.06 + 4px 白环 +
  投影 + 文字提亮（不用白底）；版本信息卡 1.05 白底黑字；详情信息面板 1.004 白色外环。`LocalTvMotionEnabled=false` 时
  所有过渡 0ms。
- 加载/错误态（`DetailStatusScreen`）使用同一 1920×1080 舞台与舞台内径向暗底渐变：顶栏为玻璃返回胶囊（聚焦 1.08 白卡黑字 + 4px 外环）与右上“媒体详情”标题；加载态在标题区位置渲染 Logo/标题/元信息/操作行与下方选集行的骨架占位（`#1D1D24`/`#15151B`），下方为纯 Canvas 旋转加载弧（44px）与“正在加载详情…”；错误态在左侧（x 96 / y 280）显示错误图标（64px）+ 48/700 标题 + 26/38 说明 + 白卡反色焦点重试胶囊（默认焦点，UP 回返回胶囊），BACK 正常返回上一页；`LocalTvMotionEnabled=false` 时过渡 0ms。
- 跳过原型的“每集约 X GB”/假评分/假 4K 等占位：只有真实数据才显示；界面不出现按键提示条；Toast 位于右下角
  （right 96 / bottom 64 设计 px）停留 1.6s。
- 行内横向滚动按纯函数 `updateRowShiftPx()`：焦点卡片在 1824 设计 px 视口内两侧保留 56px，末张卡片右侧保留 56px；
  发生滚动后左侧 96px 出现渐隐，右侧 40px 渐隐常驻。

## 5. 单测

- `DetailPrototypeModelsTest`：焦点区域顺序/移动/不循环、横向滚动 shift 与 56px 留白、滚动偏移（行头 y=168、底部 140）、
  评分顺序与过滤、Hero 数据合并/降级、播放按钮三种状态与进度、默认集选择、季/集 TMDB 合并、媒体规格分组与缺失隐藏、
  文件大小/帧率/编码/声道格式化、复制文本拼装、演职人员合并。
- `TmdbRepositoryTest`：v3/v4 认证方式、Key 解析优先级、TMDB TV/Movie DTO 映射、缓存命中仅一次请求、ProviderIds
  跳过搜索、分集缓存、无 Key 零请求、失败不缓存；推荐映射过滤/去重/排除自身/上限 12、append 含 `recommendations`、空推荐触发一次 `/similar` 兜底并缓存、similar 失败不影响元数据。
- `RecommendationMatcherTest` + `DetailRepositoryRecommendationTest`：类型/标题/原名/年份 ±1 匹配、ProviderId 命中零搜索、异常或类型不符回退标题搜索、确认未找到短期缓存、失败不缓存且可恢复、按用户隔离缓存 key。
- `DetailViewModelTest` 新增：推荐解析中连点仅一轮请求、命中写一次性跳转目标并可消费、未找到/失败 Toast 文案与序号、切换条目后丢弃陈旧结果。
- `MdblistRepositoryTest`：`ratings` 数组四源独立映射（10 分制/百分制、value/score、无效值隐藏）、MDBList Key 解析与
  trim/空值清除、IMDb 端点失败回退 TMDB 端点、24h 缓存（含重启命中/边界过期）与 `invalidateCache`、无 Key 零请求、失败不缓存。
- `TmdbCacheStoreTest` / `MdblistCacheStoreTest` / `ImageCacheFreshnessIndexTest`：24h 边界、读取不续期、跨重启加载、
  时钟回拨、LRU 上限、损坏/旧版本文件容错、清空删除磁盘文件；图片策略首次/新鲜/过期判定与仅存 URL 哈希。
- 图片缓存：Coil 磁盘缓存位于 `filesDir/emby_image_cache`（256 MiB）；`ImageCacheFreshnessInterceptor` 依据
  `ImageCacheFreshnessIndex`（`filesDir/external_cache/image_freshness_v1.json`）对 24h 内 URL 走正常缓存、超过 24h
  强制网络刷新并在成功后重置时间戳；设置页「清除图片缓存」同时清空 memory/disk 与时间戳索引。
- `DetailPrototypeModelsTest`：新增评分合并优先级（MDBList > TMDB `vote_average` > Emby 最终回退、各源独立缺失隐藏）、
  行缺失时下方行布局/背景高度/`scrollOffset` 与末行 140px 规则、下方布局纯计算回归。
- `DetailViewModelTest`：原有 60s 缓存/季切换取消/本地更新与精确失效测试保留；新增 Trakt 详情加载与想看/收藏/已看/评分双写、未连接 Trakt 提示与 Emby 收藏仍可写、Emby MediaSources 规格映射、
  TMDB 元数据与分集补充、季切换复用缓存且详情 GET 仍为 1、TMDB 不可用时仍正常加载 Emby 详情、MDBList 并行加载且
  已看本地更新不重发请求、MDBList 未配置与 TMDB 未配置两条降级路径、缺失 ProviderIds 时用 TMDB 解析 id 回退。
- `SettingsTest` / `SettingsPureHelpersTest`：API Key 编辑弹窗严格校验（空/非法字符/长度）、trim 持久化、
  已配置时「清除」按钮直接清除、独立存储、取消不保存、缓存失效、Toast 不回显 Key、设置重置不清空 Key、
  焦点返回行键与参数/提示映射；`ApiKeyDialogModelsTest` 覆盖长度规格、校验顺序、计数/超长、焦点与光标边缘转移。
- 文案：新增 key 全部写入 `values/strings.xml`（仅简体中文资源，无多语言切换），占位符一致，
  `ResourceStringsCompletenessTest` 校验。
- 预告片：`TrailerRepositoryTest` / `TrailerPlaybackRepositoryTest` / `DetailViewModelTest` 覆盖免 Key 的 InnerTube 搜索/解析、
  Piped/Invidious 回退、流选择、一次性播放请求与错误文案；`DetailPrototypeModelsTest` 覆盖 ACTIONS 6 项焦点夹紧；规范见 `docs/trailer.md`。
