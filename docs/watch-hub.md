# 片单页（feature/library · watch 路由）

首页/媒体库/搜索顶栏第 4 个页签「片单」打开 `AppRoutes.WATCH_HUB = "watch"`。页面复用媒体库原型舞台（1920×1080、`LibraryBackdrop`、`LibraryTopBar`、`LibraryPosterCard`/`LibraryStatusLayer`、右上角 Toast），在标题「片单」下方增加一行分段 tab：**最近观看 / 收藏 / 想看 / 在看**，下方为 6 列海报网格。Trakt 未连接时只显示 最近观看 / 收藏 两个 tab，「想看」「在看」整个隐藏。

## Tab 与数据源

| Tab | 来源 | 请求/处理 |
|---|---|---|
| 最近观看 | Emby | `getHistoryPage`：`Users/{userId}/Items?Recursive=true&IncludeItemTypes=Movie,Episode&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&StartIndex={start}&Limit=50`，客户端再按 `UserData.Played == true` 过滤；30s 页缓存 `history:page:{userId}:{start}` |
| 收藏 | Emby | `getFavoritePage`：`Users/{userId}/Items?Recursive=true&IncludeItemTypes=Movie,Series&Filters=IsFavorite&SortBy=SortName&SortOrder=Ascending&StartIndex={start}&Limit=50&...&EnableUserData=true`，客户端再按 `UserData.IsFavorite == true` 过滤；30s 页缓存 `favorites:page:{userId}:{start}`（`LibraryCacheKeys.favoritePage/favoritePrefix`） |
| 想看 | Trakt | `TraktDataSource.fetchWatchlistEntries()`（独立外部栈 + `ExternalRequestLimiter`） |
| 在看 | Trakt | `TraktDataSource.fetchPlaybackEntries()`（独立外部栈 + `ExternalRequestLimiter`），卡片副标题显示进度（`trakt_hub_progress`） |

- 两个 Emby tab 共用 `WatchHubViewModel` 的翻页守卫（每 tab 独立 已加载 StartIndex 集合 / `nextStartIndex` / `canLoadMore` / 序列号；单一在途 `pageJob`；空页、`<50`、`TotalRecordCount` 停页）、30s 缓存、失败不缓存不自动重试；`retry()` 只对当前 tab 生效。
- 两个 Trakt tab 只在选中且未加载过时请求一次；返回当前 tab 用内存结果不再请求；失败进入可重试错误态（`traktFailed`），`retry()`/`refresh()` 重新拉取。Trakt 未连接时 tab 不可见且不发起任何 Trakt 请求。
- 切 tab：取消在途 Job、递增全部序列号丢弃过期结果，并回滚被取消请求的已加载 StartIndex 标记与 `isLoading`/`isLoadingMore`（切回该 tab 会重新请求，不会卡在加载态）；每个 Emby tab 独立 `FocusMemoryStore` key（`recent` / `favorites`）、独立 `focusRestoreToken`。
- 刷新按钮：3s 冷却（`MonotonicClock`）；Emby tab 只清当前 tab 缓存前缀并重拉第 0 页，Trakt tab 直接重拉。
- 收藏/已看变更：`DetailRepository.invalidateAfterUserDataChange` 额外失效 `history:` 与 `favorites:` 前缀（仍只清精确前缀）。

## Trakt 卡片与解析

- 卡片展示 TMDB 海报与标题（`TraktPosterCard`）：按 `tmdbArtworkKey(mediaType, tmdbId)` 仅对可视卡片调用 `TmdbArtworkLoader`（`WatchHubViewModel.onTraktCardVisible`），无海报时显示占位渐变；单集取所属剧集 TMDB id，副标题含 `SxxEyy`、单集名/年份类型与（在看）进度。
- 点击卡片经 `DetailRepository.findLibraryItemForRecommendation` 按 TMDB id/标题解析 Emby 条目，成功后写入 `openItemId` 由路由跳详情并 `consumeOpenItem()`；解析中 `resolvingEntry` 防连点；不在媒体库 → 页内 Toast `watch_hub_not_in_library`，查找失败 → `watch_hub_lookup_failed`。预解析不做，避免 N 次查询。

## 布局与焦点（`WatchHubPrototypeModels.kt`）

- 常量：`WATCH_TABS_TOP_OFFSET = 64 + 24`、`WATCH_TABS_HEIGHT = 60`、`WATCH_GRID_TOP_OFFSET = 88 + 60 + 40 = 188`、`WATCH_GRID_TOP = 152 + 188 = 340`；网格 6 列 268×372、间距 24（行距 396），卡片复用 `LibraryPosterCard`（Emby tab）/ `TraktPosterCard`（Trakt tab）。
- 分段 tab 视觉复用媒体库类型页签：胶囊高 60、聚焦白底黑字 1.08 + 4px 白环，当前 tab 白底黑字（焦点不在 tab 行时）或白 20% 底白字。
- 滚动：与媒体库/旧最近播放一致（焦点行 >0 时整列上移使该行顶边到 y=200；最大偏移 `340 + 内容高 − 1080 + 140`）；顶部 138px 遮罩 + 330px 渐隐与底部 130px 渐隐沿用；卡片只组合可视行 ±1 行。
- 焦点：`WatchArea.TOP / TABS / GRID` 单一根 `focusable + onPreviewKeyEvent`：
  - UP：网格首行 → tab 行（恢复 `lastTabIndex`），tab 行 → 顶栏（恢复 `lastTopIndex`），顶栏不动；网格行内逐行上移。
  - DOWN：顶栏 → tab 行，tab 行 → 网格（恢复 `lastGridIndex`，无内容不动）；网格逐行下移末行不动。
  - LEFT/RIGHT：区域内夹紧移动（网格跨行连续）；tab 行移动焦点不切换。
  - OK：顶栏执行动作；tab 行确认切换（`onSelectTab`），焦点留在 tab 行并把 `lastGridIndex` 归零，内容区进入加载/空态；网格打开详情或解析 Trakt 条目；加载/空态/错误态下 GRID 槽位即状态按钮（重试/刷新）。
  - BACK 链：网格 → tab 行 → 顶栏 → `onBack()`；加载/空态/错误共用同一套区域顺序。
- 顶栏：`LibraryTopBar(currentTabElementIndex = LIBRARY_TOP_TAB_RECENT)`；服务器胶囊 → `servers`；首页 → `onOpenHome`；媒体库 → 第一个库或 Toast「暂无媒体库」；搜索 → 搜索页；片单 → Toast「已在片单」；刷新 → Toast「刷新片单」+ `refresh()`；设置 → 设置页。
- 状态层复用 `LibraryStatusLayer`（标题恒显；`showChipsSkeleton=false`，网格骨架与空/错/态内容顶部下移到 `WATCH_GRID_TOP`，Tab 行在非内容态仍可切换；Trakt 失败用 `overrideMessageRes = watch_hub_error_trakt`）；空/错误/加载/刷新按钮文案按当前 tab 取对应 `watch_hub_*` 字符串。
- 焦点恢复：页-0 加载完成 `focusRestoreToken` 递增，当前 tab 一次性恢复记住的卡片（Emby tab）或第 0 张（Trakt tab）；焦点在 tab 行时只更新 `lastGridIndex`。

## 路由与 UI 状态

- `WatchHubUiState`：`userId / serverUrl / serverName / tab / visibleTabs / tabStates[WatchTab -> WatchTabUiState] / traktConnected / libraries / tmdbArtworkBaseUrl / tmdbImages / resolvingEntry / openItemId / messageRes / messageSeq`。
- `WatchTabUiState`：`items / traktEntries / focusedItemId / isLoading / isLoadingMore / canLoadMore / error / loadMoreError / traktFailed / hasLoaded / focusRestoreToken`。
- `WatchHubRoute` 收集 `uiState`，`LaunchedEffect(Unit) { loadInitial() }`（每次回到页面重新确认 Trakt 连接状态，未加载的当前 tab 才请求），观察 `openItemId` 跳详情并消费。
