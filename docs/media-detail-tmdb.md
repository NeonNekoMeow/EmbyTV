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
| 评分（IMDb / TMDB / 烂番茄 / M站，固定顺序） | 见下方说明 | 取不到的来源整项隐藏，不显示“暂无”、绝不编造 |
| 分级 | TMDB `content_ratings`（剧集，CN → US → 第一项）或 `release_dates`（电影，CN → US → 其他，优先 type=3 院线） | 缺失回退 Emby `OfficialRating` |
| 首播/上映日期、国家地区、语言 | TMDB `first_air_date` / `release_date`、`production_countries`、`spoken_languages` | 缺失隐藏对应行 |
| 播放版本 / 媒体规格 | Emby `MediaSources` + `MediaStreams` | 版本名、分辨率、帧率、编码、HDR、色彩空间/范围、音频编码/声道/采样率、大小、容器、字幕（内封/外挂计数） |
| 已看、播放进度、收藏 | Emby `UserData` | 播放按钮文案/绿色进度条、已看完对勾；收藏切换走 `DetailRepository.setFavorite` |
| 播放流与播放/收藏写操作 | Emby | `onPlay(itemId, mediaSourceId)` 打开现有 `PlayerActivity` |

### 评分来源说明（诚实降级）

TMDB v3 详情接口真实提供的是 `vote_average`（TMDB 评分）；标准 TMDB 响应不包含 IMDb 分数、烂番茄新鲜度与
Metacritic 分数。实现因此：

- **TMDB**：`vote_average`；
- **IMDb**：若服务端聚合响应提供可选的 `imdb_rating` 字段则使用，否则回退 Emby `CommunityRating`；
- **烂番茄**：可选 `rotten_tomatoes` 字段或回退 Emby `CriticRating`（0–100）；
- **M站**：仅当响应包含可选 `metacritic` 字段时显示，否则整项隐藏。

`buildRatings()` 是纯函数（固定顺序、缺失过滤、格式 `8.6/10`、`94%`、`78/100`），单测见
`DetailPrototypeModelsTest.ratings_fixedOrderAndMissingSourcesOmitted`。

## 2. TMDB API Key 配置（不硬编码、不提交真实密钥）

Key 解析优先级（`core/tmdb/TmdbConfig.kt` 的 `TmdbKeyResolver`）：

1. **运行时 DataStore 覆盖**（独立文件 `emby_tmdb_config`，key `tmdb_api_key`）：
   `DataStoreTmdbApiKeyProvider.setApiKey("...")` 写入。设置重置（`emby_settings`）不会清除它。
2. **构建期 Gradle 属性 / 环境变量**：在 `~/.gradle/gradle.properties` 或 CI Secret 中设置

   ```properties
   TMDB_API_KEY=<your key>
   ```

   或设置环境变量 `TMDB_API_KEY`（`-PTMDB_API_KEY=...` 同样生效）。
   `app/build.gradle.kts` 把该值写入 `BuildConfig.TMDB_API_KEY`；未配置时为空字符串，默认不会提交任何真实密钥。
3. 两者都为空 → `TmdbDataSource.isConfigured() == false`：详情页**不发出任何 TMDB HTTP 请求**，只使用 Emby 已有字段；
   缺失的评分/国家/语言/职称等整项隐藏。

认证方式：

- v3 API Key（普通字符串）：作为 `api_key` 查询参数（仅发往独立 TMDB OkHttp 客户端，绝不经过 Emby 日志/鉴权拦截器）；
- v4 API Read Access Token（JWT 形式，如 `eyJ...`）：只放在 `Authorization: Bearer` 请求头，不进入 URL。

TMDB 客户端（`NetworkModule.provideTmdbApi`）使用独立 OkHttp/Retrofit 栈：不带 Emby 的 base URL/auth/logging
拦截器，不复用 Emby token；`retryOnConnectionFailure(false)`，失败不自动重试。

## 3. 匹配与缓存

- 匹配：优先 Emby `ProviderIds["Tmdb"]`；缺失时用片名 + 年份（`productionYear`）调用
  `/3/search/tv` 或 `/3/search/movie`（`language=zh-CN`）。剧集分集页会读取已缓存的父剧集详情后匹配 TMDB 剧集。
- 详情：`/3/tv|movie/{id}?append_to_response=credits,external_ids,content_ratings|release_dates,images&language=zh-CN`。
- 分集：`/3/tv/{id}/season/{n}?language=zh-CN`；仅在当前季变化时读取一次。
- 缓存：复用全局有界 `TtlCache`（`tmdb:` 前缀）与 `NetworkRequestLimiter`（Semaphore 4）：
  - `tmdb:config` 24h；
  - `tmdb:detail:{type}:{id}` / `tmdb:search:{type}:{title}:{year}` / `tmdb:season:{id}:{n}` 各 10 分钟；
  - 失败不缓存；焦点移动、版本切换、演职人员聚焦、复制详情均不触发任何网络请求。
- TMDB 失败只降级隐藏对应字段，不会把详情页切到错误态；Emby 详情/季/集失败仍沿用原错误页与手动重试（不自动重试）。

## 4. 视觉 / 焦点实现要点

- 舞台以 `BoxWithConstraints` 计算 `scale = min(w/1920, h/1080)`，全部尺寸/字号按设计 px × scale 换算 dp/sp；
  字体统一 HarmonyOS Sans SC，数值使用 `tnum` 的 `TextStyle(fontFamily = HarmonyOsFontFamily, ...)`。
- 全幅 TMDB 剧照/Emby 背景 + 左侧与底部双层渐变压暗；无蓝色、无彩色渐变占位。
- 固定顶栏（返回胶囊 / 收藏 / 分享 / 设置）、首屏标题区、右侧只读署名、下方可滚动内容（top 852）：
  - 剧集：选集行（季下拉胶囊、420×236 缩略图 + 标题 + 两行简介 + 左上集号 + 右下时长 + 底部进度 + 已看绿勾）；
  - 电影：播放版本行（460×150 信息卡、当前徽标按真实 `MediaSource.id`）；
  - 演职人员行（176 圆形头像 + 居中姓名 + 角色/职能）；
  - 详情信息面板（1728 宽、圆角 28、单一焦点项）：左侧关于 + 评分两列，右侧媒体信息四组；OK 复制
    `buildDetailCopyText()` 拼装的文本并弹出“已复制详情信息”；剧集“当集大小”随选集行焦点移动刷新，离开保持最后选中集。
- 区域顺序：`TOP → ACTIONS → [SEASON] → 选集/播放版本 → CAST → INFO`，上下不循环、左右夹紧、顶栏/按钮行恢复上次索引；
  初始焦点“播放”；回退（BACK）逐级回上一区域，在顶栏时返回上一页。季下拉打开时焦点锁定弹层、底层焦点态清除、背景模糊。
- 焦点态仅白/中性色：顶栏胶囊与圆形按钮 1.08 白卡黑字 + 4px 外环；主按钮/更多 1.06；图片类卡片 1.06 + 4px 白环 +
  投影 + 文字提亮（不用白底）；版本信息卡 1.05 白底黑字；详情信息面板 1.004 白色外环。`LocalTvMotionEnabled=false` 时
  所有过渡 0ms。
- 跳过原型的“每集约 X GB”/假评分/假 4K 等占位：只有真实数据才显示；界面不出现按键提示条；Toast 位于右下角
  （right 96 / bottom 64 设计 px）停留 1.6s。
- 行内横向滚动按纯函数 `updateRowShiftPx()`：焦点卡片在 1824 设计 px 视口内两侧保留 56px，末张卡片右侧保留 56px；
  发生滚动后左侧 96px 出现渐隐，右侧 40px 渐隐常驻。

## 5. 单测

- `DetailPrototypeModelsTest`：焦点区域顺序/移动/不循环、横向滚动 shift 与 56px 留白、滚动偏移（行头 y=168、底部 140）、
  评分顺序与过滤、Hero 数据合并/降级、播放按钮三种状态与进度、默认集选择、季/集 TMDB 合并、媒体规格分组与缺失隐藏、
  文件大小/帧率/编码/声道格式化、复制文本拼装、演职人员合并。
- `TmdbRepositoryTest`：v3/v4 认证方式、Key 解析优先级、TMDB TV/Movie DTO 映射、缓存命中仅一次请求、ProviderIds
  跳过搜索、分集缓存、无 Key 零请求、失败不缓存。
- `DetailViewModelTest`：原有 60s 缓存/季切换取消/本地更新与精确失效测试全部保留；新增 Emby MediaSources 规格映射、
  TMDB 元数据与分集补充、季切换复用缓存且详情 GET 仍为 1、TMDB 不可用时仍正常加载 Emby 详情。
- 文案：新增 key 全部同步 `values/`、`values-en/`、`values-zh-rTW/`、`values-ja/`，占位符一致，
  `ResourceStringsCompletenessTest` 校验。
