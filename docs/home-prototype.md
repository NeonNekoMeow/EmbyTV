# 首页 Apple TV 风格原型还原（feature/home）

依据 `emby-home.html`（1920×1080 画布、Apple TV 风格）重写 `HomeScreen`：顶栏（服务器胶囊 / 4 个页签 / 刷新与设置圆钮）、Hero 精选区（背景剧照交叉淡入、Logo/标题、元信息、简介、播放/详情 CTA、左右切换箭头）、横向 16:9 卡片行（行标题 + 项数、进度条、剩余时间徽标）与右上角 Toast。保留 `HomeViewModel` 的全部数据契约（首屏前 5 库、懒加载、60s TTL 缓存、Semaphore(4)、3s 刷新冷却、只清该用户 `home:` 缓存、失败不自动重试、隐藏已看与 LIBRARY_FIRST 本地偏好）。

## 1. 比例与安全区

- 根 `BoxWithConstraints` 按 `scale = min(maxWidth/1920, maxHeight/1080).coerceAtLeast(0.1)` 建立 `HomeMetrics`；所有设计 px 经 `metrics.d(px)` / `metrics.s(px)` 换算 dp/sp（1080p@xhdpi 960dp 宽时 scale = 0.5）。
- 左右安全边距 `safeX = max(48dp, 96px*scale)`，顶部 `topInset = max(32dp, 56px*scale)`。
- 色板：`#F5F5F7/#101014`（焦点白卡）、白 62%/38%/78%、`#36C95A`（进度/播放）、`#FFB020`（评分星标）、`#52B54B`（服务器圆点）、黑 38% 玻璃底 + 1px 白 10% 内描边；缓动 `cubic-bezier(0.22, 0.9, 0.26, 1)`；全部动画读取 `LocalTvMotionEnabled`（false 时 0ms）。
- 所有显式 `Text` 使用 `HarmonyOsFontFamily`；Compose 无 `backdrop-filter`，玻璃元素用半透明深色 + 1px 内描边近似；无蓝色/无水波纹。

## 2. 布局还原

- **顶栏**（top 56、高 72，左右 `safeX`，SpaceBetween；`zIndex=2` 恒在卡片与顶部遮罩之上）：
  - 左：服务器胶囊（高 64，圆角 999，padding 14/22，`#52B54B` 40 圆点 + Emby 双菱形 22 + 服务器名 26/600 + 向下箭头 20）。实际行为：OK 打开服务器切换页 `servers`（`onOpenServers`，列出已保存服务器；页内「关于服务器」按钮再进 `AboutRoute`）。
  - 中：页签 首页 / 媒体库 / 搜索 / 片单（高 64、padding 0/30、28/600、间距 10）。首页为当前页：焦点不在顶栏时白底黑字，焦点在顶栏且当前页未聚焦时降为白 16% 底 + 白字；焦点页签白底黑字 1.08 + 4px 白 42% 外环 + 投影。OK：首页 Toast「首页」；媒体库打开第一个库（`onOpenLibrary(first.id, first.name)`，无库时 Toast「暂无媒体库」）；搜索进入搜索页；片单打开片单页 `watch`（`onOpenRecent`）。
  - 右：刷新 / 设置圆形按钮（64，圆角 999，图标 30）。刷新：Toast「刷新首页内容」并调用 `onRefreshClick()`（沿用 3s 冷却与 in-flight 忽略）；设置：`onSettingsClick()`。
- **背景**：全屏 `Crossfade` 双层剧照（`EmbyImageUrlBuilder.backdrop(maxWidth=1920)`，0.6s 交叉淡入不闪黑），叠三层统一暗角（左→右 86%→62%@34%→0@66%、上→下 45%→0@30%→35%@70%→92%、上→下 60%→0@24%→0@52%→90%）。
- **Hero**（left 96、top 196、宽 860）：
  - 标题区：**TMDB Logo 为主**（`images.logos` 选中的 PNG，`w500`，高 150、Fit、左对齐；中文 → 英文 → 无语言 → 其他，同语言取 vote 最高，跳过 SVG），加载失败或无 TMDB Logo 时回退 Emby `Logo` 图（`EmbyImageUrlBuilder.logo(maxWidth=800)`）；有 Logo 图时下方 62/700 片名；无任何 Logo 时用片名（优先 `originalTitle`，全大写）按原型 132px Thin + 0.3em 字距自动等比缩小到 860 内（`fittedLogoFontSize`），与原片名不同时再显示 62/700 片名。
  - 元信息行（28/500，间距 20，分隔点 5px 白 40%）：评分（1 位小数 + `#FFB020` 星标 26，仅真实 `CommunityRating > 0`）、年份、前 2 个类型（` / ` 连接）、时长（`N小时M分钟` / `N小时` / `N分钟`，缺项整段隐藏）；**不显示 4K 等分辨率徽标**（首页接口没有 MediaSources 字段，不伪造）。
  - 简介（28、行高 1.5、白 78%、最大宽 780、最多 3 行省略），空则隐藏。
  - 按钮行（top 36，间距 22）：主按钮「播放 / 继续播放」（有进度时用「继续播放」）白底黑字 + Play 图标；次按钮「详情」白 16% 玻璃 + 白 14% 描边 + Info 图标；高 76、圆角 18、30/600、padding 0/40。焦点 1.06 + 深投影，主按钮额外 4px 白 40% 外环。
  - 精选切换：左右圆形箭头 60（贴边 14px、top 414、默认 62% 不透明、焦点白底黑字 1.1 + 100%）。Hero 候选优先使用 Trakt 个性化推荐混杂热门（`recommendations/{movies,shows}` 与 `{movies,shows}/trending` 各来源先电影/剧集交错，再按「个性化 → 热门」交错去重，最多 8 条，逐条解析为 Emby 媒体库的 Movie/Series 条目）；Trakt 未配置/未连接/无可用库内条目/请求失败时回退为所有行条目按行顺序按 id 去重；左右切换循环并发 Toast 新片名。
- **内容行**（top 772）：行距 302（行头 52 + 14 + 卡片 196 + 40）。行头 = 标题 36/700 + 项数 24/500 白 38%（仅焦点所在行显示，250ms 淡入淡出）。卡片 348×196、圆角 18、间距 24：
  - 卡面图：优先 `Thumb`（`EmbyImageUrlBuilder.thumb(maxWidth=720)`），无 Thumb tag 时回退 `Backdrop`（maxWidth 720），仍无则请求无 tag Thumb；请求前/失败时显示按条目 id 选定的深色渐变占位（无彩色占位）。
  - 顶部右徽标：`剩余时间`（`剩 N 分钟`，仅 `hasProgress` 且有剩余时长，向上取整，19/700 白 90%、黑 50% 底圆角 7）。
  - 底部文字：标题 28/700 + 副标题 22/500 白 72%（单行省略）。副标题：分集为 `第 S 季 · 第 E 集`；其它为 `首个类型 · 年份`（缺项省略）；`showItemTitles=false` 时隐藏文字。
  - 底部进度条 6px 白 26% 底 + `#36C95A` 进度（`PlaybackPositionTicks / RunTimeTicks`）。
  - 焦点态：1.08 + 4px 纯白描边 + 深投影 + zIndex 置顶（卡片不用白底，避免遮挡画面）。
  - 横向滚动（`rowShiftForFocus`）：焦点卡片两侧留 36px；最大位移 = 行总宽 − 1728（右侧 96 安全边距），焦点卡片放大后完整可见；仅聚焦行更新位移，离开后保持。
  - 占位行（第 6 个及以后媒体库）：单张 348×196 深色占位卡（加载中… / 该媒体库加载失败）；当前行 + 下一行的占位行会触发 `onLatestLibraryVisible(libraryId)` 懒加载，沿用 in-flight 去重/失败不自动重试。
- **焦点深入**：焦点进入第 2 行及以后（rows-deep）时 Hero 0.45s 淡出上移 30px、箭头隐藏、背景剧照随 deep 进度模糊（最大约 28 设计 px，0.5s；Android 12 以下 `Modifier.blur` 不生效，仅保留压暗）并整体压暗 50%（0.5s）；顶栏下方同时叠加顶部渐变遮罩，行容器按 `row × 302` 上移（0.5s），到末行不再下移。
- **Toast**：右上角（right 96、top 158）胶囊，`rgba(240,240,245,.94)` 底 `#101014` 字 26/600，18/34 padding，停留 1.6s，上移 1/3 高度淡入淡出；`HomeNotice.REFRESH_FAILED` 显示「刷新失败，已保留当前内容」。

## 3. 焦点模型与按键（`HomePrototypeModels.kt`）

- 三区域：`TOP`（服务器 0、首页 1、媒体库 2、搜索 3、片单 4、刷新 5、设置 6）→ `HERO`（左箭头 0、播放 1、详情 2、右箭头 3）→ `ROWS`（逐行卡片）。
- `moveHomeFocus`：UP：行内上移一行并夹紧列，首行 → Hero 播放；Hero → 顶栏恢复 `lastTopIndex`；顶栏不动。DOWN：顶栏 → Hero 播放；Hero → 行区域恢复上次记住的行/卡片（`rememberedRow` / `rememberedCardIndex`）；行内下移一行并夹紧列，末行不动。LEFT/RIGHT：区域内夹紧不循环（顶栏/箭头/卡片）。初始焦点第一行第一张卡，`lastTopIndex` 初始为首页页签。
- OK：顶栏各控件 / 左右箭头切换精选 / 播放 `onPlayHero(candidate)` / 详情 `onItemClick(itemId)` / 卡片 `onItemClick(itemId)` / 占位卡触发懒加载。
- 硬件 BACK 由 `BackHandler` 消费（仅内容态）：行 → Hero 播放；Hero → 顶栏上次索引；顶栏 → Toast「已在首页」不退出。物理键盘 Escape 同 BACK。加载/错误/空态不拦截 BACK（交系统退出）。
- 无内容状态焦点（`HomeStatusFocus`）：初始在消息按钮（错误=重试，空=刷新）；UP 进入顶栏（恢复上次顶栏索引，初始刷新 5），DOWN 回到消息按钮；顶栏内 LEFT/RIGHT 夹紧。加载中仅顶栏可用，消息按钮仅空/错误态响应。
- 焦点变化上报：聚焦顶栏调用 `onTopBarFocused()`，聚焦真实卡片调用 `onItemFocused(rowKey, itemId, index)`（沿用 `FocusMemoryStore` 记忆与恢复）；`dataVersionForFocus` 变化时若记住的卡片仍存在则回到它，否则夹紧到首行首卡。指针点击对应元素也触发同样动作。

## 4. 数据映射与接口

| 原型项 | 实现 |
|---|---|
| 继续观看 / 接下来看 / 最新添加 | `HomeViewModel` 原有三行（`resume` / `nextup` / `latest:{libId}`），展示顺序仍受 `HomeDisplayPreferences`（LIBRARY_FIRST / hideWatched / mergeContinueWatching）控制；`mergeContinueWatching=true` 时继续观看按 `seriesId` 合并同一剧集，保留最近一条（本地 0 网络） |
| 卡片画面 | `ImageTags.Thumb` → `Backdrop` → 无 tag Thumb，`EmbyImageUrlBuilder.thumb/backdrop(maxWidth=720)` |
| 背景剧照 | `BackdropImageTags[0]` → `EmbyImageUrlBuilder.backdrop(maxWidth=1920)` |
| Hero Logo | TMDB `images.logos` 选中的 PNG（`TmdbArtworkLoader` 的 `TmdbImagePaths.logoPath`，`w500`）为主；无/失败回退 Emby `ImageTags.Logo` → `EmbyImageUrlBuilder.logo(maxWidth=800)`；仍无则用标题文字（`HomePrototypeIcons`/文本按 860 自适应） |
| 评分 / 年份 / 类型 / 时长 / 简介 | `CommunityRating` / `ProductionYear` / `Genres` / `RunTimeTicks` / `Overview`（`HomeItem` 新增字段，来自 `HomeRepository.toHomeItem`） |
| Hero 候选 | Trakt 已连接且已配置时：`TraktDataSource.fetchRecommendedEntries()`（`recommendations/movies` + `recommendations/shows`，`extended=full&ignore_collected=true&ignore_watched=true`）与 `fetchTrendingEntries()` 经 `mixTraktHeroEntries` 交错去重（上限 8），再经 `DetailRepository.findLibraryItemForRecommendation`（TMDB/标题解析，10 分钟命中/2 分钟未命中缓存）与 `getItem`（60s 详情缓存，优先复用首页行内同 id 条目）解析为 Emby `HomeItem`；解析不到库内条目的条目静默跳过；空结果时回退为 `heroCandidates(rows)`。`HomeUiState.traktHeroCandidates` 仅在首页加载完成后异步填充，不阻塞行数据、不改变 `PlaybackInfo`/`Playing`/`Progress`/`Stopped` 次数，失败保持已有候选且不自动重试（手动刷新会重新请求） |
| 原始片名 | `OriginalTitle` → `HomeItem.originalTitle`（仅用于 Hero 标题区分） |
| 剩余时间 | `RunTimeTicks - PlaybackPositionTicks` 的分钟数向上取整（仅 Continue Watching 进度项） |
| 媒体库页签 | `HomeUiState.libraries`（Views 响应写入状态；`LibraryView.id/name`），OK 打开第一个库 |
| 刷新 | `HomeViewModel.refresh()` 既有冷却/失效/容错逻辑不变 |

- `EmbyApi` 三个首页接口统一 `Fields = PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear,CommunityRating,OriginalTitle` 与 `EnableImageTypes = Primary,Thumb,Backdrop,Logo`，`HomeViewModelTest` 精确 URL 断言同步更新。
- `HomeUiState` 增加 `libraries`（`HomeViewModel.applyLoadResult/applyRefreshSuccess` 同步写入）。
- **剧集 Hero 元信息补齐**：由分集（继续观看 / 接下来看）映射出的 Series Hero 没有真实剧集元信息（评分/年份/类型/时长/简介/OriginalTitle/TMDB 标识）。Hero 实际展示时由 `HomeViewModel.onHeroSeriesVisible(seriesId)` 懒加载 `DetailRepository.getItem(userId, seriesId)`（共享 60s 详情缓存，与详情页去重），每个剧集最多请求一次（in-flight 去重、失败记忆且不自动重试），成功后写入 `HomeUiState.heroSeriesMetadata` 并经 `withHeroSeriesMetadata` 合入 Hero 条目，保留原有 Parent 剧集图与播放进度；真实 Series 行条目（已有元信息）不触发该请求。`HomeHeroCandidate.derivedFromEpisode` 标记需要补齐的候选。

## 5. 状态与差异

- 加载中：顶栏 + Hero/行骨架占位（深灰 `#1D1D24/#15151B`）+「正在加载首页…」；错误/空态：左侧图标 64 + 48/700 标题 + 26 说明 + 主按钮（重试/刷新，焦点默认高亮），顶栏仍可操作。
- **与原型差异**：
  - 服务器胶囊在原型中仅 Toast「切换服务器」；本应用改为打开快速切换已保存服务器页 `servers`（只列出已保存服务器，选中后走现有登录流），页内提供「关于服务器」入口进入关于页（含服务器信息）。
  - 页签「媒体库」打开第一个媒体库（无库 Toast「暂无媒体库」）；「片单」进入片单页（`watch`：最近观看 / 收藏 / 想看 / 在看，见 `docs/watch-hub.md`）。
  - 分辨率徽标（4K 等）不显示：首页接口不返回 `MediaSources`，保持诚实隐藏。
  - 原型 Hero 候选为演示数据；真实实现优先使用 Trakt 个性化推荐混杂热门（解析为库内条目），未连接 Trakt 或没有可用条目时回退为所有行条目按 id 去重；刷新后保留当前索引并夹紧。
  - 原型主按钮点击「开始播放」只弹 Toast；本应用 Hero 播放拉起播放器（`PlayerActivity.newIntent`，无 mediaSourceId，由播放器解析默认版本），详情与卡片进入详情页。电影与分集映射出的剧集候选直接以 `playItemId` 起播；`needsEpisodeResolution` 为真（Series 且 `playItemId` 仍是剧集自身 id）时由 `HomeViewModel.playHero` 经 `DetailRepository.getSeriesEpisodes`（共享 60s 分集缓存）按 `pickHeroPlayEpisode`（进行中 → 首个未看 → 首集，正片季优先于特别篇）解析出分集 id 再起播；解析失败/无分集时回退打开详情页。解析中防连点（atomic in-flight 锁）。
  - 顶栏「关于」入口不在首页顶栏；打开服务器胶囊进入服务器切换页 `servers` 后，经页内「关于服务器」按钮进入 `AboutRoute`（见上）；「退出登录」继续在设置页「账户」分组中提供。
  - 原型 `backdrop-filter` 用半透明深色近似；无 `mask-image` 行边缘淡出；无按键提示条。
- 旧首页的「查看全部」卡片随原型移除（行尾不再追加）；媒体库入口改由顶栏「媒体库」承担。

## 6. 测试

- `HomePrototypeModelsTest`：初始焦点、上下跨区域与记忆、左右夹紧、行记忆恢复、BACK 逐级、Hero 候选去重/循环、Trakt 候选优先与行回退、行位移与 rows-deep、横向滚动焦点留白与右侧安全边距、时长/剩余时间/评分格式、类型与分集副标题、Logo 字号自适应、无内容状态焦点、Hero 播放目标判断（`needsEpisodeResolution`）与分集选择（`pickHeroPlayEpisode`）。
- `HomeViewModelTest`：精确 URL 更新 + 新增 `loadHome_exposesLibraries_andHeroMetadataFields`；新增 Trakt Hero 混合解析（交错顺序/TMDB 与媒体类型/重复加载不重发/刷新重发）、未连接零请求、库内无匹配静默跳过；`playHero` 电影零请求直接起播、剧集解析分集并复用 60s 缓存、失败回退详情页、解析中防连点。
- `TraktHeroMixTest`：个性化与热门交错、共享 provider id 去重、单源耗尽/缺失继续、上限截断与忽略分集/空条目。
- `EmbyImageUrlBuilderTest`：新增 `logo` URL 用例；`AuthRepositoryErrorMappingTest` 的 `FakeEmbyApi` 补齐新增默认参数。
