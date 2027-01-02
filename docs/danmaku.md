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
  - 候选字段：`id`（必填），可选 `title` / `name`、`season`、`episode`、`source`
- `GET {base}/danmaku/comments/{candidateId}`
  - JSON：数组，或对象内 `comments` / `danmaku` / `items` / `data` 数组
  - 评论字段：`text`/`content`/`message`、`timeMs`（毫秒）或 `time`/`position`（秒）、
    可选 `mode`（1/滚动、4/底部、5/顶部或字符串 top/bottom）、`color`、`size`、`userId`
  - XML 兜底：`<d p="秒,模式,字号,颜色,用户,...">文本</d>` 或
    `<comment timeMs="..." mode="..." color="...">文本</comment>`
- 认证：配置了 Token 时发送 `X-API-Token` 请求头；不发送任何 Emby 凭据
- 限制：响应体 ≤ 10MB，评论 ≤ 20000 条，单条文本 ≤ 500 字符；失败不缓存、不自动重试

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

## 匹配流程

1. 播放开始且弹幕启用、服务已配置时，按标题 + 季集自动搜索：
   - 电影：`title`
   - 剧集：优先 `seriesName`，为空回退 `title`，并携带季/集
2. 0 个结果 → 空状态，可重试或手动搜索
3. 1 个结果 → 自动采用并获取评论
4. 多个结果 → 自动打开手动选择弹窗，由用户选择
5. 任意时刻可通过弹幕面板「搜索 / 手动选择」打开手动搜索，修改关键词/季/集后重新搜索并选择候选

## 设置与面板

- 设置页「播放」分区新增弹幕分组：启用、弹幕服务（URL/Token/屏蔽词/屏蔽颜色/屏蔽用户/屏蔽正则，Token 默认掩码）、显示区域、
  不透明度、字号、弹幕速度、弹幕密度、弹幕类型（全部/仅滚动/仅顶部/仅底部）、时间偏移
- 播放器「更多」面板新增「弹幕」入口；面板支持开关、手动搜索、重试、显示区域、不透明度、字号、速度、密度、类型、时间偏移
- 屏蔽颜色/用户/正则与时间偏移全部在客户端本地过滤；正则最多 20 条、每条 ≤100 字符，非法正则静默忽略；密度通过同屏数量过滤器限制，不重新请求弹幕
- 显示设置实时作用于当前覆盖层，不触发 `PlaybackInfo` / 播放器重建 / 网络请求
- 屏蔽词在客户端过滤评论文本，大小写不敏感

## 缓存

- 目录 `filesDir/danmaku_cache`，key 为 `Emby itemId + 候选 ID` 的 SHA-256
- 最多 100 条 / 50MB，LRU 淘汰；原子写入；损坏文件静默删除
- 只存解析后的评论，不存 Token 或请求 URL；切换服务地址/Token 时清空

## 测试

- `DanmakuParserTest`、`DanmakuConfigMappingTest`、`DanmakuCacheStoreTest`、
  `HttpDanmakuProviderTest`、`DanmakuSessionControllerTest`
- `PlaybackDanmakuClockTest`、`DanmakuTimerTest`
- 构建/单测只在 GitHub Actions 执行；Release APK 不含示例弹幕与 `libgdx.so`
