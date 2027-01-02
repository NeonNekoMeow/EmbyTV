# 媒体库 Apple TV 风格原型还原（feature/library）

依据 `emby-library.html`（1920×1080 画布、Apple TV 风格）重写 `LibraryScreen`：顶栏（服务器胶囊 / 首页·媒体库·搜索·片单页签 / 刷新与设置圆钮）、页标题「媒体库」、类型页签行、工具行（类型下拉 / 排序下拉 / 网格|列表切换）、6 列 2:3 海报网格与 1728×150 列表行、整列上移滚动、下拉弹层、右上角 Toast 与纯手动焦点模型。保留 `LibraryViewModel` 的分页契约（手写 StartIndex 分页、in-flight 锁、已加载 StartIndex 集合、序列号守卫、空页/`<50`/`TotalRecordCount` 停页、30s 首页缓存、失败不自动重试、只手动重试、焦点记忆）。

## 1. 比例与安全区

- 根 `BoxWithConstraints` 按 `scale = min(maxWidth/1920, maxHeight/1080).coerceAtLeast(0.1)` 建立 `LibraryMetrics`；所有设计 px 经 `metrics.d(px)` / `metrics.s(px)` 换算 dp/sp（1080p@xhdpi 960dp 宽时 scale = 0.5）。
- 左右安全边距 `safeX = max(48dp, 96px*scale)`，顶部 `topInset = max(32dp, 56px*scale)`。
- 色板：`#F5F5F7/#101014`（焦点白卡）、白 66%/62%/38%、`#36C95A`（进度/继续/对勾，白底上 `#16A13A`）、`#FFB020`（评分星标）、`#52B54B`（服务器圆点）、黑 38% 玻璃底 + 1px 白 10% 内描边；缓动 `cubic-bezier(0.22, 0.9, 0.26, 1)`；全部动画读取 `LocalTvMotionEnabled`（false 时 0ms）。
- 所有显式 `Text` 使用 `HarmonyOsFontFamily`；Compose 无 `backdrop-filter`，玻璃元素用半透明深色 + 1px 内描边近似；无蓝色/无水波纹。
- 背景按原型还原：`#060608` 底 + 两团径向渐变（左下蓝灰 `#3B3A4A→#1C1C26→#0A0A0E`、右上暖橙 `#E9A45C→#B5622A→#4A2414→透明`）+ 横向（黑 90%→20%）与纵向（黑 62%→20%@26%→42%@62%→90%）压暗（本页视觉例外，不改全局主题）。

## 2. 布局还原

- **顶栏**（top 56、高 72，左右 `safeX`，SpaceBetween）：
  - 左：服务器胶囊（高 64，圆角 999，padding 14/22，`#52B54B` 40 圆点 + Emby 双菱形 22 + 服务器名 26/600 + 向下箭头 20）。OK 打开快速切换已保存服务器页 `servers`（`onOpenServers`，页内可再进关于页）。
  - 中：页签 首页 / 媒体库 / 搜索 / 片单（高 64、padding 0/30、28/600、间距 10）。「媒体库」为当前页：焦点不在顶栏时白底黑字，焦点在顶栏且当前页未聚焦时降为白 16% 底 + 白字；焦点页签白底黑字 1.08 + 4px 白 42% 外环 + 投影。OK：首页回首页（`onOpenHome`）；媒体库 Toast「已在媒体库」；搜索进搜索页；片单进入片单页（`onOpenRecent`）。
  - 右：刷新 / 设置圆形按钮（64，圆角 999，图标 30）。刷新：Toast「刷新媒体库」并调用 `refresh()`（3s 冷却，只失效本库分页前缀 + 类型聚合）；设置：`onSettingsClick()`。
- **内容列**（left `safeX`、top 152、宽 1728，整体 `translateY(-scrollOffset)` 0.5s）：
  - 标题「媒体库」64/700（行高 64）。
  - 类型页签行（top 88 相对内容、高 60、间距 14）：高 60、padding 0/28、圆角 999、26/600；当前项白底黑字，焦点在本行时当前未聚焦项降为白 20%；焦点 1.08 + 4px 白 42% 外环 + 投影。
  - 工具行（top 164 相对内容、高 60、间距 16）：类型下拉 / 排序下拉（高 60、圆角 16、padding 18/22、图标 24 + 标签 25/600 + 下箭头 20，文案「类型：{值}」「排序：{值}」；焦点白底黑字 1.06 + 外环 + 投影）；视图切换（两枚 64×60、圆角 16、间距 6、左侧 8，图标 28；当前视图白底黑字，焦点在本行时当前未聚焦项降为白 20%；焦点白底 1.08 + 外环）。
  - 网格（top 264 相对内容）：6 列、卡片 268×372、间距 24（行距 396）。
  - 列表（同一 top）：单列 1728×150、行距 162。
- **滚动**：焦点在第 2 行及以后时整列上移，使当前行顶边落在屏幕 y = 200（`scrollOffset = 152 + 264 + row*pitch − 200`）；最大位移 = `152 + 264 + 内容高 − 1080 + 140`（末行底部留 140）；两处夹紧；不聚焦网格时不滚动。滚动后顶部出现 138px `#060608` 顶栏遮罩 + 330px 渐变边缘，内容下方还有行时可滚动则底部 130px 渐隐常驻。卡片只组合可视行 ±1 行（非 Lazy 的按行窗口化，避免几百张卡同时挂图片节点）。
- **网格卡片**（268×372，圆角 18）：
  - 海报：Primary 图 `EmbyImageUrlBuilder.primary(maxWidth=536)`，`ContentScale.Crop`；请求前/无 tag 失败时用深色渐变占位；底部纵向渐变（黑 18%→透明@26%→透明@50%→黑 86%）保证文字可读；1px 白 8% 内描边。
  - 左上角规格徽标：`4K` / `HDR`（真实 `MediaSources` 派生，描边胶囊 18/700、padding 2/9、圆角 7、黑 50% 底 + 白 22% 描边）。
  - 右上角状态位（`libraryCardStatus`）：已看完 → 绿勾 +「已看完」，海报 `ColorMatrix.setToSaturation(0.62)` + 黑 18% 叠加近似原型降饱和压暗；继续 → 绿实底 `#E636C95A`「继续」+ 底部 6px 绿进度条（白 26% 轨道）；未观看 → 金星标 + 评分（1 位小数，仅真实 `CommunityRating > 0`，否则无徽标）。
  - 底部文字：片名 26/600（行高 32.5，单行省略）+ 副行 20/500（`年 · 首类型`，缺项省略，空则整行隐藏）；焦点态副行由 72% 提亮到 100%。
  - 焦点态：1.08 + 4px 纯白描边（`Modifier.protoOuterRing(...)` 画在 `.shadow(...)` 之后与布局外侧）+ 深投影（26px 设计）+ `zIndex` 置顶（卡片是图片，不用白底）。
- **列表行**（1728×150，圆角 20，bg 白 7%，padding 18/30，间距 28）：
  - 缩略图 240×135（圆角 12）：优先 Thumb `EmbyImageUrlBuilder.thumb(maxWidth=480)`，无 Thumb tag 回退 Primary(maxWidth=480) 裁切；进行中底部 6px 绿进度条。
  - 片名 30/600 + 副行 22/500（`年 · 首类型 · N 分钟`，缺项省略）。
  - 右侧：4K/HDR 描边徽标（20/700、1.5px 描边）、评分（星 24 + 26/700，仅真实评分）、状态（最小宽 132 右对齐：已看完绿勾 / `继续 · N%` 绿 / 未观看白 72%）。
  - 焦点态：白底黑字（信息行）+ 1.014 + 深投影（30px 设计）+ zIndex；副行/徽标/状态/图标颜色与背景走同一 200ms 动画（禁止瞬切），白底上绿色用 `#16A13A`。
- **下拉弹层**（遮罩 `rgba(0,0,0,.55)`，面板 780 宽居中、圆角 46、padding 40、`rgba(38,38,43,.78)` 底 + 1px 白 12% 描边 + 50px 投影）：标题 42/700（「类型」/「排序」）+ 右侧 `N 个选项` 24/500 白 62%；选项高 88、padding 0/26、32/500，焦点白底黑字 1.02，当前已选项绿勾（焦点态用 `#16A13A`）；遮罩淡入 250ms、面板 .9→1 300ms。
- **Toast**：右上角（right `safeX`、top 158）胶囊，`rgba(240,240,245,.94)` 底 `#101014` 字 26/600，18/34 padding，停留 1.6s，上移 1/3 高度淡入淡出。
- **状态**：加载中显示标题 + 类型页签/网格骨架（深灰 `#1D1D24/#15151B`）+「正在加载媒体库…」；错误/空态：左侧 64 图标 + 48/700 标题 + 26 说明 + 主按钮（重试/刷新，焦点默认高亮），顶栏仍可操作；分页加载中/失败提示沿用既有 `library_loading_more` / `library_load_more_retry`，放底部提示层且不抢焦点。

## 3. 焦点模型与按键（`LibraryPrototypeModels.kt`）

- 四区域：`TOP`（服务器 0、首页 1、媒体库 2、搜索 3、片单 4、刷新 5、设置 6）→ `CHIPS`（类型页签）→ `TOOLS`（类型 0、排序 1、网格视图 2、列表视图 3）→ `GRID`（卡片，列数随视图：网格 6 / 列表 1）。
- `moveLibraryFocus`：UP：网格内上移一行（行号 > 0 时 `index - cols`）；首行 → 工具行恢复 `lastToolIndex`；工具行 → 页签恢复 `lastChipIndex`；页签 → 顶栏恢复 `lastTopIndex`；顶栏不动。DOWN：顶栏 → 页签；页签 → 工具行；工具行 → 网格恢复 `lastGridIndex`（无内容时不动）；网格内下移一行，末行不动。LEFT/RIGHT：区域内线性夹紧不循环，网格内跨行连续。
- OK：顶栏各控件 / 类型页签（当前项 Toast「当前类型：X」，否则切换并 Toast「类型：X」）/ 工具（打开弹层或切换视图并 Toast「网格视图」/「列表视图」）/ 卡片 `onOpenItem(item.id)`。
- 弹层打开时焦点锁定在弹层内（`moveLibrarySheet` UP/DOWN 夹紧、LEFT/RIGHT 不动），OK 提交并关闭（回到原工具按钮），BACK 关闭不修改。
- 切换类型页签 / 类型 / 排序：`queryVersion` 变化后网格焦点回到第一张卡（`lastGridIndex = 0`）；切换视图同样回到第一张卡；焦点停留在原控件所在区域。
- BACK（`BackHandler`）：弹层 → 关闭；内容态 网格 → 工具行 → 页签 → 顶栏；顶栏再 BACK 调用 `onBack()` 回首页（`onOpenHome` 亦回首页）；无内容态 顶栏 → 消息按钮，消息按钮 → `onBack()`。物理键盘 Escape 同 BACK。
- 无内容状态焦点（`LibraryStatusFocus`）：初始在消息按钮（错误=重试，空=刷新）；UP 进入顶栏（初始刷新 5），DOWN 回到消息按钮；顶栏内 LEFT/RIGHT 夹紧。
- 分页触发：焦点在网格且 `index >= items.size - 10` 且 `canLoadMore` 时调用 `onLoadMore()`（沿用既有阈值与守卫）；焦点记忆恢复按 `focusRestoreToken` + `focusedItemId` 仅恢复一次；聚焦真实卡片上报 `onItemFocused(itemId)`；指针点击对应元素也触发同样动作。

## 4. 数据映射与接口

| 原型项 | 实现 |
|---|---|
| 海报 / 缩略图 | `ImageTags.Primary` → `primary(maxWidth=536)`；列表优先 `ImageTags.Thumb` → `thumb(maxWidth=480)`，无 tag 回退 Primary |
| 规格徽标 4K / HDR | 请求 `Fields` 含 `MediaSources`，`mediaSourceBadges(mediaSources)`：首个 Video 流 `width≥3840 ‖ height≥2160` → 4K；HDR 判定与详情 `VideoSpec.isHdr` 同规格并额外识别 `DOVI`/`DOVIWithHDR10` 变体（`videoRange`/`videoRangeType` 含 HDR/DOLBY/DOVI/HLG/DV、`colorTransfer` 含 PQ/HLG/2084）；剧集无 MediaSources 不显示 |
| 已看完 / 观看中 / 评分 | `UserData.Played` → `GridItem.played`；`UserData.PlaybackPositionTicks / RunTimeTicks` → 进度（百分比四舍五入夹紧 1..99）；`CommunityRating` → `GridItem.communityRating`（`> 0` 才显示） |
| 副行（年 · 类型 · 时长） | `ProductionYear` / `Genres.first()` / `RunTimeTicks` 分钟数，缺项省略 |
| 类型页签 | 始终 全部/电影/电视剧（`IncludeItemTypes=Movie,Series / Movie / Series`）；动画/综艺/纪录片仅在当前库 Genres 聚合命中别名（动画|动漫|Animation|Anime、综艺|真人秀|脱口秀|Reality|Variety|Talk Show、纪录片|Documentary）时显示，选中时用命中的服务器 genre 值作为 `Genres` 参数（缺项隐藏，不做假空页） |
| 类型下拉 | `GET Users/{userId}/Items/Filters?ParentId={libraryId}&IncludeItemTypes=Movie,Series` 的 `Genres` 聚合（缓存 120s，失败降级为空列表，下拉只有「全部」） |
| 排序下拉 | 添加日期 `DateCreated/Descending`、片名 `SortName/Ascending`、评分 `CommunityRating/Descending`、年份 `ProductionYear/Descending` |
| 观看状态 | `UserData.Played / PlaybackPositionTicks` |
| 分页/缓存 | `GET Users/{userId}/Items` 新增 `Genres`、`ImageTypeLimit=1`、`EnableImageTypes=Primary,Thumb`，`Fields=PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear,CommunityRating,MediaSources`；缓存 key `library:page:{userId}:{libraryId}:{scope}:{startIndex}`（scope=kind:kindGenre:genre:sort），`pagePrefix` 保持用于刷新失效；类型/排序切换清空已加载分页、取消在途页任务、`loadSeq` 递增后从 `StartIndex=0` 重拉 |

- `GridItem` 追加默认字段 `played / communityRating / is4k / isHdr`（Search 调用点不受影响）；`LibrarySort` / `LibraryKind` / `LibraryQuery` / `mediaSourceBadges` / `LibraryCacheKeys.genres` 位于 `core/library/LibraryModels.kt`。
- `LibraryUiState` 追加 `kind / kindGenre / genre / sort / genres / queryVersion / serverName` 与派生 `query`。
- `LibraryViewModel`：新增 `selectKind / selectGenre / selectSort`（服务端重新分页）、`refresh()`（3s 冷却 + in-flight 忽略，仅 `invalidateLibraryCache(userId, libraryId)` 清本库分页前缀与类型聚合，`MonotonicClock` 可测）；`LibraryRepository.invalidateLibraryCache` 用 epoch 阻止刷新前发起的在途请求在失效后回写缓存；分页守卫改为单一 `pageJob` 活跃判断 + `loadedIndices` + `loadSeq`。
- `LibraryRoute` 追加 `onOpenHome / onOpenRecent / onOpenSettings / onOpenServers`（NavHost 接线：回首页 `popBackStack(HOME, false)`、片单页、设置页、服务器切换页）。
- **记住页签与筛选**：设置 `rememberLibraryTab=true`（默认）时，经独立 `emby_library_view_state` DataStore 按 `userId|serverUrl|libraryId` 保存 `kind/kindGenre/genre/sort`，下次进入媒体库在首个页请求前同步恢复；关闭后不读不写，0 网络。

## 5. 与原型的有意差异

- 类型页签「动画/综艺/纪录片」按真实 Genres 命中显示，未命中隐藏（Emby 无这些 ItemType，不伪造、不展示假空页）。
- 顶部服务器胶囊打开服务器切换页（与首页一致，关于页由该页进入）；「媒体库」是当前页只 Toast；「片单」进入片单页；顶栏再按 BACK 回首页（原型只 Toast，因为原型没有上级页面）。
- 卡片/列表切换后视图仅影响本地渲染（不重新请求）；类型/排序切换才重新请求服务器。
- 类型页签与类型下拉同时命中时合并成同一个 `Genres=`（逗号连接），结果以服务器为准。
- 4K/HDR 为真实 `MediaSources` 派生；评分仅真实 `CommunityRating > 0` 显示；无数据时对应徽标/副行诚实隐藏。
- 原型 `backdrop-filter` 用半透明深色近似；「已看完」降饱和用 `ColorMatrix` + 黑色叠加近似；无按键提示条。
- 原型演示数据 24 条；真实实现按页加载 50 条，滚动/焦点/分页规则不变。

## 6. 测试

- `LibraryPrototypeModelsTest`：初始焦点、四区域上下移动与各区位置记忆、网格整行移动（含末行短列夹紧）、左右夹紧与跨行连续、BACK 逐级与顶栏返回 null、无内容状态焦点、弹层夹紧/移动、滚动偏移（首行 0、第 2 行 200、末行夹紧、列表视图 162 行距）、可视行窗口、卡状态优先级（已看完 > 继续 > 评分 > 无）、百分比夹紧、副标题与时长格式化、列表缩略图回退判断、页签随 Genres 隐藏（中英文别名）、类型选项、排序映射、查询 genre 合并与 scope key。
- `LibraryModelsTest`：`mediaSourceBadges`（空/音频/4K/HDR10/DOVI/PQ/SDR）、`LibraryCacheKeys` scope 隔离与前缀失效。
- `LibraryViewModelTest`：更新精确 URL 断言（新 Fields / ImageTypeLimit / EnableImageTypes / 默认排序）；既有 5 个分页/缓存用例保持；新增类型/类型/排序切换重拉（IncludeItemTypes/Genres/SortBy/StartIndex=0）、排序切换清空分页与缓存隔离、查询切换丢弃在途旧页、`refresh()` 只清本库 + 3s 冷却、Genres 加载与 Filters 失败降级。
- `AuthRepositoryErrorMappingTest` 的 `FakeEmbyApi` 补齐新增参数与 `getLibraryFilters`。
