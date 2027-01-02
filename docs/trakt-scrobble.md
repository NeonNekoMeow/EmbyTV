# Trakt 播放 Scrobble 接入

本阶段只做 **Emby → Trakt 的单向播放 Scrobble**：开始、暂停（含切后台）与停止/播完时上报进度；
不拉取 Trakt 历史/评分/Watchlist，`stop` 进度达到 80% 时由 Trakt 自动记为已看。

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

- 入口：设置 → 账户 → Trakt 分组：`trakt/account`（账户状态/连接/断开）与
  `trakt/scrobble_enabled`（播放时同步，仅在已连接时可操作）。
- 网络使用独立 OkHttp/Retrofit 栈（`auth.trakt.tv` 与 `api.trakt.tv` 两个 base URL），
  不继承 Emby 拦截器，不发送 Emby token；日志仅记录 tag/方法/host/状态码/耗时/异常类名，
  绝不记录 token、refresh token、device code、请求体或完整 URL。
- Token 存在独立 DataStore `emby_trakt_config`，不随「重置设置」或 Emby 退出登录清除，
  只有用户在 Trakt 弹窗中「断开连接」才清除；`allowBackup=false` 已禁用备份。
- 应用启动/进入设置页不会发起任何 Trakt HTTP；只读取本地 DataStore 状态。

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
