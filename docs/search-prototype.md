# 搜索页 Apple TV 风格原型还原（feature/search）

依据 `emby-search.html`（1920×1080 画布、Apple TV 风格）重做 `SearchScreen`：行式结果（最佳匹配 / 电影 / 电视剧）、最近搜索胶囊、顶部固定搜索栏与筛选、屏幕软键盘与页面 Toast。保留仓库既有的 500ms 防抖查询流、本地搜索历史与错误文案契约；**不提供人物搜索**（原型中的人物筛选、人物头像行与人物副行均未实现）。

## 1. 比例与安全区

- 根 `BoxWithConstraints` 按 `scale = min(maxWidth/1920, maxHeight/1080).coerceAtLeast(0.1)` 建立 `SearchMetrics`；所有设计 px 经 `metrics.d(px)` / `metrics.s(px)` 换算 dp/sp（1080p@xhdpi 960dp 宽时 scale = 0.5）。
- 左右安全边距 `safeX = max(48dp, 96px*scale)`，顶部 `topInset = max(32dp, 56px*scale)`（满足 `TvOverscan` 且不小于原型边距）。
- 背景 `#0A0A0D` + 顶部径向微光 `#171A22 → #0D0F14 → #0A0A0D`；色板 `#F5F5F7/#101014`、白 62%/38%、白 10% 玻璃底与 1px 内描边、`#36C95A` 不用于搜索页；缓动 `cubic-bezier(0.22, 0.9, 0.26, 1)`，全部动画读取 `LocalTvMotionEnabled`（false 时 0ms 立即到位）。
- 所有显式 `Text` 使用 `HarmonyOsFontFamily`；Compose 无 `backdrop-filter`，固定层与软键盘面板用半透明深色 + 1px 内描边近似（不使用 `RenderEffect`）。

## 2. 布局还原

- 搜索页为一级 Tab 页（不再使用返回胶囊/二级页独立顶栏）：舞台与媒体库/片单共用暖橙+蓝灰径向背景；顶部不加压暗渐变层（无硬边黑色顶栏）：
  - 一级顶栏（top 56/高 72，宽 1728）：左侧服务器胶囊（绿点 Emby 图标 + 服务器名 + `ChevronDown`，聚焦白底黑字 1.08），中间 `首页 / 媒体库 / 搜索 / 片单` 页签（当前「搜索」高亮，聚焦白底黑字 1.08 + 4px 白 42% 外环），右侧 64 圆形刷新/设置按钮。
  - 搜索栏（top 152/高 88）：搜索框 1200×88 圆角 24（Lucide `Search` 34 + 查询文字 30/500 或 34% 白占位符 + 聚焦时闪烁光标 + 有内容时显示 48 圆形清空图标）+ 语音圆按钮 88（Lucide `Mic` 40）。
  - 筛选行（top 268/高 60、间距 14）：全部 / 电影 / 电视剧（`SearchFilter` 三项）；当前项白底黑字，焦点在本行时当前项降为 `rgba(245,245,247,.46)` 白字；焦点胶囊白底黑字 1.06 + 4px 白 42% 外环 + 深投影。
- 内容区（top 368，整体按滚动偏移上移）：行块 = 行头（标题 38/700 + 24/500 计数，仅当前行激活时显示计数；行头与卡片间距 14）+ 行轨道（上下 16/48 预留焦点放大与投影）。首行无 56 间距，后续行块间距 56。
  - 无查询：`最近搜索` 行（最多 8 条，胶囊高 64/padding 28/26sp + 时钟 `History` 图标，行尾「清空历史」胶囊 + `X` 图标）；其下方依次为 `豆瓣电影`、`豆瓣剧集`、`Trakt 热门电影`、`Trakt 热门剧集` 四行榜单（见 §7），空行隐藏；最近搜索与四行榜单均为空时居中显示 `search_hint`。
  - 有结果：`最佳匹配`（560×315、圆角 20、30/600 + 22 副行，仅「全部」筛选）、`电影` / `电视剧`（380×214、圆角 16、26/600 + 21 副行）。卡片 1.06 缩放 + 4px 白描边 + 投影，文字提亮；缩略图 Coil `AsyncImage`（加载前渐变占位）。
  - 加载中（`search_loading`）、错误（图标 + `search_error_title` + 既有 `searchErrorTextRes` 文案 +「重试」按钮）、无结果（`SearchX` 96 圆 + 「没有找到与「{q}」相关的内容」 + 提示 +「清空搜索」按钮）。
  - 垂直滚动：`contentScrollOffset` 把焦点行标题固定到画布 y=420，底部保留 140；未进入内容行时偏移 0。内容列按真实高度测量（`wrapContentHeight(unbounded = true)`），总高超过画布时不挤压末行标题。
  - 横向滚动：`rowShift` 让焦点卡片两侧保留 56 设计 px；行两侧不加淡出渐变遮罩。

## 3. 焦点模型与按键（`SearchPrototypeModels.kt`）

- 区域顺序：`TOP`（7 项：服务器 0、首页 1、媒体库 2、搜索 3、片单 4、刷新 5、设置 6）→ `SEARCH`（搜索框 0、语音 1）→ `FILTER`（3 项）→ 内容区动态行（空查询：`RECENT` 含清空历史、`DOUBAN_MOVIE`、`DOUBAN_SERIES`、`TRAKT_MOVIE`、`TRAKT_SERIES`；有查询：`BEST`、`MOVIE`、`SHOW`）或 `MESSAGE`（错误重试 / 空态清空搜索）。`searchTopAction` 映射顶栏动作；从搜索框按 UP 默认落到当前「搜索」页签。
- `moveSearchFocus`：UP/DOWN 跨区域并夹紧不循环，恢复目标区域上次 index；LEFT/RIGHT 区域内夹紧；搜索栏左右只在搜索框/语音间切换，不移动文本光标（方向键由根 `onPreviewKeyEvent` 消费）。
- 初始焦点搜索框；筛选切换后焦点留在当前胶囊；查询/筛选变化重建内容区行但焦点保持（区域不存在或被夹紧时回退）。
- OK：顶栏服务器→`onOpenServers`；首页→`onOpenHome`；媒体库→首个媒体库（`SearchViewModel` 经 `HomeRepository.getLibraryViews` 120s 缓存加载，无库 Toast「暂无媒体库」）；搜索→Toast「已在搜索」；片单→`onOpenRecent`；刷新→Toast「已刷新搜索」+ `SearchViewModel.refresh()` 重发当前查询并刷新媒体库；设置→`onOpenSettings`；语音→Toast「语音搜索暂不可用」（不伪造语音识别）；筛选→切换；最近搜索→`onRecentSearchClick` + 回焦搜索框 + Toast「搜索：{词}」；清空历史→`viewModel.clearHistory` 并 Toast 真实清除条数；结果卡片→`onOpenItem`（由 `onResultItemClick` 记录历史）；错误→`onRetry`；空态→清空查询并回焦搜索框。
- 搜索框短按 OK 打开软件键盘；**长按 OK（≥500ms）调起系统 IME**（`LocalSoftwareKeyboardController.show()`），输入框用透明文字 `BasicTextField` 接收原生输入/粘贴/退格并沿用 500ms 防抖；指针点击搜索框只聚焦输入不弹软键盘。
- 硬件 BACK（`searchBackFocus`）：软键盘打开→关闭并回焦搜索框；焦点不在顶栏→回到顶栏当前「搜索」页签；顶栏再 BACK→回首页（`popBackStack(HOME, false)`，不再返回上一个二级页面）。物理键盘 Escape 按原型逐级回到上一个区域（软键盘打开时关闭）。
- 触底预取：焦点位于 BEST/MOVIE/SHOW 行末尾 4 项以内、`hasMore && !isSearching && !isLoadingMore` 时调用 `loadMore()`。

## 4. 屏幕软键盘

- 居中面板 1150 宽、padding 36/36/36/40、圆角 40、`rgba(38,38,43,.82)` + 1px 白 10% 内描边；全屏遮罩 `rgba(0,0,0,.55)`。
- 预览行高 64、圆角 18：查询内容 34/600 + 闪烁光标，空时占位符 `search_kb_placeholder`。
- 键 96×76、圆角 18、间距 10、30/600；`QWERTYUIOP / ASDFGHJKL / ZXCVBNM` 与 `12345 / 67890 / -.:/&` 两页，`123/ABC` 切换；功能行「123/ABC」「空格」「删除」「清空」「完成」（最小宽 150，26sp，完成键 `.2` 底）。
- 焦点白底黑字 1.06 + 4px 白 42% 外环 + 投影；焦点锁在键盘内，底层焦点态清除；`moveKbFocus` 左右夹紧、上下按比例映射列（`round(c/(n-1)*(m-1))`）；`pressKbKey` 逐键实时更新查询（预览与结果同在遮罩下）；「完成」/BACK 关闭并回焦搜索框。

## 5. 数据与真实能力映射

| 项 | 实现 |
|---|---|
| 搜索请求 | `GET Users/{userId}/Items?SearchTerm={q}&Recursive=true&IncludeItemTypes=…&StartIndex=&Limit=40&Fields=PrimaryImageAspectRatio,Genres,ProductionYear`；500ms 防抖 + `distinctUntilChanged` + `flatMapLatest`；空查询零请求 |
| 筛选 | 全部 `Movie,Series` / 电影 `Movie` / 电视剧 `Series`（无人物） |
| 分页预取 | `SearchViewModel.loadMore()`：仅 `hasMore`（`results.size < totalRecordCount`）且非进行中时按 `nextStartIndex` 请求下一页，按 `id` 去重追加；查询/筛选变化取消并丢弃旧页；空页终止预取 |
| 最佳匹配 | `bestSearchMatch`：名称完全匹配 > 前缀 > 其它，稳定取首位；仅「全部」显示且取电影+剧集结果 |
| 结果分组 | `groupSearchResults`：按 `Type` 分为 Movie / Series，未知类型丢弃 |
| 副行 | `ProductionYear · 首个 genre`（缺项省略，无内容隐藏） |
| 缩略图 | 优先 `ImageTags.Thumb`（`EmbyImageUrlBuilder.thumb`，maxWidth 640），无 Thumb tag 时回退 `ImageTags.Primary` 裁切（maxWidth 640）；两者皆无则仅渐变占位 |
| 最近搜索 | 本地 DataStore（每用户 12 条 MRU，去重、新在前，只在点击结果时记录）；UI 展示前 8 条，清空返回真实条数 |
| 状态提示 | 右下 Toast（right `safeX`、bottom 64）`#F0F0F5`/`#101014` 26/600，1.6s；不使用系统 Toast |

## 6. 与原型/旧实现的差异

- **人物搜索不做**：原型的「人物」筛选、人物头像行、人物副行与 `Person` 请求参数均不实现；筛选保持全部/电影/电视剧三项。
- 端点沿用仓库 `Users/{userId}/Items`（非原型注释的 `/Search/Items`），「全部」显式传 `Movie,Series` 而非不传。
- 语音按钮只弹诚实 Toast「语音搜索暂不可用」，不伪造识别结果。
- 原型用 `mask-image` 做行边缘淡出，Compose 端未实现；软键盘面板无真实背景模糊。
- 搜索页已改为一级 Tab 页：顶栏不再是返回胶囊+单项设置，而是与首页/媒体库/片单一致的 7 项一级导航（`LibraryTopBar` 风格在 search 包内独立实现，不跨 feature 依赖）；硬件 BACK 在顶栏时回首页；原型 JS 的「逐级回到上一个区域」由物理键盘 Escape 承担。
- 原型 Toast（打开设置/打开条目/筛选提示等）未逐条复刻，仅保留语音不可用、搜索词回填、历史清除真实计数反馈。
- 最近搜索展示 8 条（原型要求），存储仍为每用户 12 条（仓库既有契约不变）。

## 7. 最近搜索下方榜单

- 仅空查询时展示，位于 `RECENT` 之后，依次为 **豆瓣电影**、**豆瓣剧集**、**Trakt 热门电影**、**Trakt 热门剧集** 四行，最多 10 条/行，使用与结果卡片相同的 380×214 卡片与白底反色焦点样式，左上角显示名次角标，标题单行省略。
- **豆瓣电影**：`m.douban.com/rexxar/api/v2/subject_collection/movie_weekly_best/items`，请求必须带 `Referer: https://m.douban.com/movie/`；按列表顺序重排连续名次 1..n；副行 `电影 · 年份 · 豆瓣评分`；封面来自 `cover_url`，Coil 仅对 `*.doubanio.com` 逐请求附加豆瓣 `Referer`，失败走渐变占位。
- **豆瓣剧集**：`tv_chinese_best_weekly` + `tv_global_best_weekly` 两集合，请求同样带 `Referer`；按 rank 轮转合并（华语剧 → 全球剧）、按豆瓣 id 去重并重排连续名次；副行 `华语剧/全球剧 · 年份 · 豆瓣评分`。
- **Trakt 热门电影**：公开 `api.trakt.tv/movies/trending?limit=10`，只带 `trakt-api-key`（`BuildConfig.TRAKT_CLIENT_ID`）与 `trakt-api-version: 2`，不带 OAuth token；按 `watchers` 降序、去重并重排连续名次；副行 `年份 · 电影 · N 人在看`；封面复用 TMDB 海报加载（`tmdbId > 0`），无图走占位。
- **Trakt 热门剧集**：公开 `api.trakt.tv/shows/trending?limit=10`，规则同上，副行 `年份 · 电视剧 · N 人在看`；`TRAKT_CLIENT_ID` 为空时零请求且电影/剧集两行都隐藏。
- 网络：各自独立外部栈（5/10/10s + 15s callTimeout、无 Emby 拦截器、脱敏日志、`ExternalRequestLimiter` Semaphore(2)）；每行独立缓存：豆瓣电影请求成功即写 `douban_movies`，豆瓣剧集需华语+全球都成功才写 `douban_series`（单边成功仍展示已成功部分但不缓存），Trakt 电影/剧集各自请求成功分别写 `trakt_movies`/`trakt_series`；缓存文件 `external_cache/leaderboards_v1.json`（`version=2`，四 key，24h，读取不续期）。
- 点击：`SearchViewModel.onLeaderboardItemClick` 单飞解析（`DetailRepository.findLibraryItemForExternalItem`，provider id 优先、标题+年份回退，`detail:external-match:{userId}:{lookupKey}` 独立缓存），成功发 `pendingOpenItemId` 打开详情；未入库 Toast「媒体库中未找到该条目」，失败 Toast「打开失败，请重试」；不记录最近搜索历史。
- 刷新：顶栏刷新在原有逻辑外强制重拉四行榜单（绕过缓存、刷新中忽略重复触发、失败保留当前行）；任何行来源失败/为空/未配置时隐藏该行，不伪造数据。
