# 弹幕功能说明

## 架构

- 渲染：`core/danmaku/engine`（AkDanmaku fork，外部时钟接入见 `docs/akdanmaku-fork.md`）
- 播放时钟：`core/danmaku/PlaybackDanmakuClock.kt`
- 覆盖层：`feature/player/PlayerDanmakuOverlay.kt`（视频/字幕之上、暂停遮罩/HUD 之下，不可聚焦）
- 配置：`core/danmaku/DanmakuConfigStore.kt`（独立 DataStore `emby_danmaku_config`）
- 数据：`DanmakuParser`、`DanmakuProvider` / `HttpDanmakuProvider`、`DanmakuCacheStore`、`DanmakuRepository`
- 会话：`DanmakuSessionController`（自动搜索、单结果自动、多结果手动、随时手动搜索）

## 通用弹幕 HTTP 契约

服务地址和可选 Token 在设置页「播放 → 弹幕 → 弹幕服务」中配置。App 不绑定任何特定服务实现。

- `GET {base}/danmaku/search?keyword={标题}&season={季}&episode={集}`
  - `season` / `episode` 仅在剧集场景携带，均可缺省
  - 响应 JSON：数组，或对象内 `candidates` / `results` / `items` / `data` 数组
  - 候选字段：`id`（必填），可选 `title` / `name`、`season`、`episode`、`source`、
    `episodeTitle`（集标题）、`commentCount`（弹幕条数）、`updatedAt`（Unix 秒/毫秒或 ISO-8601）、
    `match` / `matchScore`（0–100 或 0–1 匹配度）；`episodeTitle` / 条数 / 更新时间 / 匹配度缺省时 UI 诚实隐藏，
    不猜测、不补造；含匹配度时默认按匹配度降序（弹幕条数只展示、不参与排序）
- `GET {base}/danmaku/comments/{candidateId}`
  - JSON：数组，或对象内 `comments` / `danmaku` / `items` / `data` 数组
  - 评论字段：`text`/`content`/`message`、`timeMs`（毫秒）或 `time`/`position`（秒）、
    可选 `mode`（1/滚动、4/底部、5/顶部或字符串 top/bottom）、`color`、`size`、`userId`
  - XML 兜底：`<d p="秒,模式,字号,颜色,用户,...">文本</d>` 或
    `<comment timeMs="..." mode="..." color="...">文本</comment>`
- 认证：配置了 Token 时发送 `X-API-Token` 请求头；不发送任何 Emby 凭据
- 限制：响应体 ≤ 10MB，评论 ≤ 20000 条，单条文本 ≤ 500 字符；失败不缓存、不自动重试
- 总超时：搜索/匹配链（通用契约 + danmu_api 回退）共用 15 秒总预算；取评论整体 60 秒预算
  （服务端生成可能约 5 秒，响应体可达数百 KB，慢速链路上需完整读取）；超时按 `DanmakuError.TIMEOUT`
  失败返回，不重试；子请求仍逐个经过 `ExternalRequestLimiter`。弹幕专用 OkHttp 客户端 `callTimeout=60s`，
  搜索仍由 15 秒协程总预算取消在途 Call
- 诊断日志：搜索/评论结果（候选数/评论数、错误枚举、耗时）、响应体读取（字节数/状态/耗时）与加载状态
  写入 `DiagnosticLog`（tag `Danmaku` / `DanmakuOverlay`），不记录 URL、Token 或正文；
  响应体解析失败时额外记录 `{search|comments} parse failed branch={xml|json} firstByte=0x… error={异常类名}`
  （分支判定与 `DanmakuParser.parseComments` 一致，仅首字节十六进制与异常类名，不含正文）

### danmu_api（DanDanPlay 兼容）自动适配

当通用契约搜索返回 404（或自定义 Token 时返回 401）时，Provider 自动切换到 `huangxd-/danmu_api` 的真实接口：

- 搜索/匹配：`POST {base}/api/v2/match`（body `{"fileName":"标题 S01E01"}`）；未命中时回退
  `GET {base}/api/v2/search/anime?keyword=&season=&episode=` + `GET {base}/api/v2/bangumi/{animeId}`，
  并按请求的集号过滤候选（候选 `id` = `episodeId`）
- 弹幕：`GET {base}/api/v2/comment/{episodeId}?format=xml`，复用 B 站 XML 解析；
  JSON 的 `comments[].p/m/cid` 字段也支持解析
- 鉴权：自定义 `TOKEN` 作为 URL 路径段 `/{TOKEN}/api/...` 拼接（默认 `87654321` 可省略），
  自动去掉 serverUrl 末尾的 `/api/v2` 并避免重复 token 段
- 路径解析集中在 `DanmuApiUrlResolver`，流程单测见 `HttpDanmakuProviderTest`
- 负缓存：通用契约返回 404/405 后按「endpoint（serverUrl + Token）+ 操作」记住 10 分钟
  （内存有界 LRU，最多 64 条），后续直接走 danmu_api 不再重复请求 404 接口；清缓存/切换服务地址或 Token 时失效

## 匹配流程

1. 播放开始且弹幕启用、服务已配置时，按标题 + 季集自动搜索：
   - 电影：`title`
   - 剧集：优先 `seriesName`，为空回退 `title`，并携带季/集
2. 0 个结果 → 空状态，可重试或手动搜索
3. 1 个结果 → 自动采用并获取评论
4. 多个结果 → 自动打开手动选择弹窗，由用户选择
5. 任意时刻可通过弹幕面板「搜索 / 手动选择」打开手动搜索，修改关键词/季/集后重新搜索并选择候选；
   面板触发行的右侧状态按话术显示「未加载」（38% 白）或「已加载 · {来源} · {N} 条」（62% 白）

## 搜索弹幕弹窗（emby-danmaku-search.html）

`feature/player/PlayerDanmakuSearchUi.kt` 按 `emby-danmaku-search.html` 重做，纯模型在
`feature/player/PlayerDanmakuSearchModels.kt`（JVM 单测 `PlayerDanmakuSearchModelsTest`）。

- 弹窗外壳：1400×按 `PlayerMetrics` 换算的设计宽（1080p 为 700dp），圆角 44、padding 48/56；不透明 `#26262B`
  近似原型半透明+模糊底板（Compose 无 backdrop-filter），50% 黑遮罩；打开 opacity 0→1 + scale .96→1 240ms
  （`LocalTvMotionEnabled=false` 0ms）；全屏透明 Dialog 窗口（无平台 dim、无 decor padding）。
- 标题左对齐「搜索弹幕」44/700 + 说明 26/500（62% 白，行高 1.5，距标题 14）；表单两行：
  第 1 行关键词输入框（Search 图标 + 真实 `BasicTextField`，聚焦白色 4px 外环 + scale 1.01）+「搜索」按钮；
  第 2 行「季 / 集」步进器（圆形 −/+ 按钮 88、数值 32/600 tabular-nums，季 1–99、集 1–9999，到边界 30% 透明度
  且按 OK 无响应，按住 OK 连续步进）+「取消」按钮。电影（`isMovie`）隐藏第 2 行并把「取消」并入第 1 行。
  `搜索`/`取消` 按钮 96 高、最小宽 220、圆角 26，主/次底分别为白 24%/14%，聚焦白卡黑字 + scale 1.03 + 白 42% 外环。
- 焦点模型（`moveDanmakuSearchFocus` / `normalizeDanmakuSearchFocus` / `danmakuFieldHorizontalAction`）：
  打开焦点落关键词框并请求真实输入焦点、光标置末尾；上下在行间移动（跳过空结果行），结果行内逐条移动，
  移出首/尾才换行（从上进落第一条、从下进落最后一条）；左右在表单行内夹紧移动（结果行不响应）；
  输入框内左右先移光标，光标已在首/尾（或为空）再按才切到相邻元素（输入框 ↔ 搜索）。
  OK：输入框/搜索 = 发起搜索；−/+=步进（可连按）；候选 = 加载该弹幕集并关闭弹窗（Toast「已加载 N 条弹幕」）；
  取消=关闭。BACK/Esc 关闭；退格在输入框内只删字符，不在输入框时等同关闭；点击遮罩关闭。
- 搜索时序：搜索为显式动作（改关键词/季/集不自动请求，打开弹窗不自动发请求；从多候选自动搜索进入时直接展示
  已得结果）；发起搜索立即清空旧结果进入「搜索中」；搜索中再次触发忽略；关键词为空切回「未搜索」态且不发请求；
  成功后自动聚焦第一条候选，无结果/失败聚焦「搜索」按钮。手动搜索状态记录 `searched` 快照，摘要行始终显示
  该次搜索的关键词·季集/电影·结果数（正在搜索…/搜索失败/0 个结果），改动条件但未重搜时列表与摘要仍保持旧搜索。
- 结果区：固定高 400 设计 px（圆角 26，白 4% 底近似 `#2A2A2F` + 1px 白 6% 描边）；摘要行 30 高 22/500 38% 白
  tabular-nums。五种状态：未搜索（图标+「输入片名或剧集名开始搜索」）、搜索中（环形 spinner+「正在搜索弹幕…」）、
  无结果（图标+「没有找到匹配的弹幕」+「试试换个关键词，或检查季 / 集」）、失败（警示图标+「弹幕服务暂时不可用」
  +「请稍后重新搜索」）；非结果态不可聚焦。候选行最小高 96、圆角 20、padding 16/28、行距 12：主行
  「来源 · 集标题」28/600；副行「N 条弹幕」（加粗 82% 白）· 相对更新时间 22/500 60% 白；右侧匹配度
  24/600 tabular-nums 62% 白；当前已加载候选追加「已加载」胶囊 + 对勾；聚焦白卡黑字 + scale 1.01 + 深投影。
  列表在容器内平滑滚动（焦点行上下各留 24 留白、首尾停住不循环），仅在有隐藏内容的一端做 22 渐隐。
- 会话：`DanmakuSessionController` 记录 `DanmakuManualSearchState.isMovie` / `searched` 快照；编辑字段不再清空
  上一轮结果/错误；空关键词复位为未搜索；搜索完成按匹配度降序排序。加载候选仍走既有 `fetchComments`→
  `DanmakuOverlay`（不塞入内核字幕轨），当前加载候选 id 仅存在于播放会话，换片/退出清空，不写全局设置。

## 设置与面板

- 设置页「播放」分区新增弹幕分组：启用、弹幕服务（URL/Token/屏蔽词/屏蔽颜色/屏蔽用户/屏蔽正则，Token 默认掩码）、显示区域、
  不透明度、字号、弹幕速度、弹幕密度、弹幕类型（全部/仅滚动/仅顶部/仅底部）、时间偏移
- 播放器「更多」面板新增「弹幕」入口；面板支持开关、手动搜索、重试、显示区域、不透明度、字号、速度、密度、类型、时间偏移
- 屏蔽颜色/用户/正则与时间偏移全部在客户端本地过滤；正则最多 20 条、每条 ≤100 字符，非法正则静默忽略；密度通过同屏数量过滤器限制，不重新请求弹幕
- 显示设置实时作用于当前覆盖层，不触发 `PlaybackInfo` / 播放器重建 / 网络请求
- 屏蔽词在客户端过滤评论文本，大小写不敏感
- 同屏数量过滤 `QuantityFilter` 的 filterFactor 按 `1 / maxCount` 初始化（密度百分比真实生效）；
  `SimpleRenderer` 字号按 `(density - 0.6)`（下限 1.2、上限 2.0）与视口宽度/1920（上限 2.0）归一化，
  避免 1080p 低 density TV 盒子字号退化到无法辨认

## 缓存

- 目录 `filesDir/danmaku_cache`，key 为 `serverUrl + candidate.source + Emby itemId + 候选 ID` 的 SHA-256，
  文件名带 `_v1` 版本后缀（旧文件不兼容时静默失效/重建）
- 最多 100 条 / 50MB，LRU 淘汰；原子写入；损坏文件静默删除；失败不缓存
- 只存解析后的评论，不存 Token 或请求 URL；切换服务地址/Token 时清空
- `DanmakuRepository.clearCache()` 与缓存读写串行化且可等待：设置页保存新配置前 await 清理完成，
  `DanmakuSessionController` 在服务端配置变化时先清缓存再发布新配置/发起搜索，避免新请求命中旧缓存

## 测试

- `DanmakuParserTest`、`DanmakuConfigMappingTest`、`DanmakuCacheStoreTest`、
  `DanmakuRepositoryTest`、`HttpDanmakuProviderTest`、`DanmakuSessionControllerTest`
- `QuantityFilterTest`、`SimpleRendererTextSizeTest`、`PlayerDanmakuDataKeyTest`、`PlayerDanmakuSearchModelsTest`
- `PlaybackDanmakuClockTest`、`DanmakuTimerTest`
- 构建/单测只在 GitHub Actions 执行；Release APK 不含示例弹幕与 `libgdx.so`
