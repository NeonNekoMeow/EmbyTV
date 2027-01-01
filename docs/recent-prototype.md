# 最近播放 / 观看历史页（feature/library · recent 路由）

首页与媒体库顶栏「最近播放」页签由 Toast 改为真实导航（`AppRoutes.RECENT = "recent"`）。页面复用媒体库原型舞台（1920×1080、`LibraryBackdrop`、`LibraryTopBar`、`LibraryPosterCard`、`LibraryStatusLayer`、右上角 Toast），只保留标题 + 6 列海报网格（无常驻类型页签与工具行）。

## 数据与接口

- `GET Users/{userId}/Items?Recursive=true&IncludeItemTypes=Movie,Episode&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&StartIndex={start}&Limit=50&Fields=PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear,CommunityRating,MediaSources&ImageTypeLimit=1&EnableImageTypes=Primary,Thumb&EnableUserData=true`
  （`EmbyApi.getHistoryItems`，`Fields` 复用 `LIBRARY_ITEM_FIELDS`，`EnableImageTypes` 复用 `LIBRARY_IMAGE_TYPES`；显式 `EnableUserData=true` 确保响应携带 `UserData.Played`）。
- `LibraryRepository.getHistoryPage(userId, startIndex, limit = 50)`：服务端 `Filters=IsPlayed` 之外再在客户端按 `UserData.Played == true` 过滤（防止忽略 Filters 的 Emby 兼容服务器把未看条目混入最近播放），按页缓存 30s（`EmbyCacheTtls.FIRST_PAGE_MILLIS`），key `history:page:{userId}:{startIndex}`（`LibraryCacheKeys.historyPage/historyPrefix`）；失败不缓存、不自动重试；`invalidateHistoryCache(userId)` 只清该用户历史前缀并用 epoch 阻止失效前的在途响应回写。
- `RecentViewModel`：与 `LibraryViewModel` 同款翻页守卫（单一 `pageJob`、已加载 StartIndex 集合、`loadSeq` 序列号守卫、空页/`<50`/`TotalRecordCount` 停页）、`refresh()` 3s 冷却（`MonotonicClock`）只失效历史缓存、`FocusMemoryStore` key `recent`、`focusRestoreToken` 恢复；`HomeRepository.getLibraryViews` 仅用于顶栏「媒体库」页签打开第一个库（失败则 Toast「暂无媒体库」）。
- `RecentUiState`：`items / isLoading / isLoadingMore / canLoadMore / error / loadMoreError / focusedItemId / focusRestoreToken / libraries / serverName / serverUrl / userId`。

## 布局与焦点（`RecentPrototypeModels.kt`）

- 内容列 top 152：标题「最近播放」64/700（`recent_title`）；网格 top = `RECENT_GRID_TOP`（152 + 64 + 40 = 256），6 列 268×372、间距 24（行距 396），卡片复用 `LibraryPosterCard`（Primary、4K/HDR、已看完/继续/评分状态、进度条、焦点 1.08 + 4px 白环）。
- 滚动：焦点行号 > 0 时整列上移，使该行顶边位于 y = 200（`offset = 256 + row*396 − 200`）；最大偏移 `256 + 内容高 − 1080 + 140`，两处夹紧；顶部 138px 遮罩 + 330px 渐隐与底部 130px 渐隐规则同媒体库；卡片只组合可视行 ±1 行。
- 焦点：`RecentArea.TOP / GRID` 单一根 `focusable + onPreviewKeyEvent`；UP 行首 → 顶栏恢复 `lastTopIndex`、网格逐行上移；DOWN 顶栏 → 网格恢复 `lastGridIndex`（无内容不动）、网格逐行下移末行不动；LEFT/RIGHT 夹紧不循环、网格跨行连续；BACK 网格 → 顶栏 → `onBack()`；加载/错误/空态复用 `LibraryStatusFocus`/`moveLibraryStatusFocus`（UP 进顶栏、DOWN 回消息按钮，消息按钮再 BACK 返回上一页）。
- 顶栏：`LibraryTopBar(currentTabElementIndex = LIBRARY_TOP_TAB_RECENT)`；服务器胶囊 → `servers` 页；首页 → `onOpenHome`；媒体库 → 第一个库或 Toast；搜索 → 搜索页；最近播放 → Toast「已在最近播放」；刷新 → Toast + `refresh()`；设置 → 设置页。
- 状态：加载中显示标题 + 网格骨架（不显示类型页签占位）+「正在加载最近播放…」；错误「最近播放加载失败」+ 重试；空态「暂无观看记录」+ 刷新；分页加载中/失败提示沿用媒体库底部提示位，不抢焦点。

## 差异

- 历史只包含已播放（`UserData.Played == true`）的电影与单集，按 `DatePlayed` 倒序；客户端会再次校验 `UserData.Played`，服务器返回的未播放条目一律丢弃；观看中未看完的条目仍只在首页「继续观看」行展示，本页不合并 Resume 数据。
- 原型的「类型/排序」工具行不适用于历史页，未提供；网格固定 6 列（不提供列表视图）。
- 服务器胶囊进入服务器切换页，而不是直接进关于页（关于页由切换页内按钮进入）。
