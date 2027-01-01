# Neko — Emby Android TV 客户端

Neko 是一个面向 **Android TV / 电视盒子** 的 Emby 原生客户端，使用 **Kotlin + Jetpack Compose for TV** 编写，支持遥控器 D-pad 全流程操作、双播放内核（Media3 与 mpv），以及 TMDB 元数据与 MDBList 聚合评分。

> 当前版本：`0.1.0`（`applicationId: com.neko.tv`）  
> 仓库：<https://github.com/NeonNekoMeow/EmbyTV>

[![Android CI](https://github.com/NeonNekoMeow/EmbyTV/actions/workflows/ci.yml/badge.svg)](https://github.com/NeonNekoMeow/EmbyTV/actions/workflows/ci.yml)
[![Latest APK](https://img.shields.io/badge/APK-latest%20release-36C95A)](https://github.com/NeonNekoMeow/EmbyTV/releases/tag/latest)

---

## 功能特性

### 登录与会话
- Emby 服务器探测与规范化地址（支持自定义端口与子路径，如 `/emby`）。
- 公开用户头像选择、密码输入、手动账号登录；无密码公开用户可直接登录。
- 可选的“自动登录”开关；会话令牌持久化，密码永不落盘。
- 已保存服务器列表（最近优先）、退出登录与 401 自动清理会话。
- 应用内语言：简体中文、繁體中文、English、日本語。

### 首页、媒体库与搜索
- 首页行：**继续观看**、**接下来看**、各媒体库**最新添加**；空行自动隐藏。
- 懒加载媒体库行、60 秒 TTL 缓存、请求并发限制与手动刷新冷却，减少服务器压力。
- 媒体库分页网格与类型筛选。
- 搜索支持 500ms 防抖、电影/剧集筛选、本地最近搜索历史（点击结果时记录）。

### 媒体详情
- Apple TV 风格全屏详情页：背景剧照、评分行、简介、演职人员、选集/播放版本、媒体规格、详情信息面板（OK 复制）。
- **TMDB 元数据**（标题、原名、简介、剧集/分集信息、演职人员、剧照、分级等）与 **MDBList 聚合评分**（IMDb / TMDB / 烂番茄 / Metacritic），不可用时逐项降级到 Emby 数据，不伪造评分。
- 剧集按季切换、选集播放；电影多播放版本（`MediaSources`）信息展示。
- 仅保留播放与已看状态写操作（收藏与分享功能已移除）。

### 播放器
- **双内核**：Media3（ExoPlayer）与 mpv（`vo=gpu-next` + libass）；`AUTO` 模式下 Media3 失败会在本地单次切换到 mpv。
- 独立全屏 `PlayerActivity`，支持遥控器 D-pad / OK / BACK / `MEDIA_PLAY_PAUSE` / 上一集下一集媒体键。
- **播放保护**：
  - DirectPlay 播放会话只请求一次 `PlaybackInfo`；DirectPlay 失败不再自动请求服务端转码，直接进入错误态（可手动重试或切换内核）。转码会话切换音轨/外挂字幕时按协议最多重载一次 `PlaybackInfo`。
  - 进度上报单一 10 秒串行循环，`Stopped` 每个会话仅发送一次；切后台暂停并上报一次进度。
  - 500ms seek 防抖，快速连按不产生额外 `PlaybackInfo`。
- **本地实时调节（DirectPlay 零新增网络请求）**：
  - 字幕延迟、字号、位置、样式，以及 mpv 的 ASS 样式覆盖。
  - 音量、静音、mpv 音频延迟。
  - 10 档倍速（0.25×–4.0×）、画面比例（自动 / 16:9 / 4:3 / 原始）、FIT/ZOOM 与缩放。
- **本地播放版本切换**：仅在同一次 `PlaybackInfo` 返回的可直放版本间切换，不触发服务端转码，保留播放位置与轨道选择。
- **在线字幕搜索与下载**：播放器字幕面板可搜索 OpenSubtitles 字幕并下载到本地（下载链接仅允许与 API 同源/同域的 https 主机，重定向逐跳校验并收紧 `Api-Key` 转发），mpv 支持 ASS/SSA、Media3 支持 SRT/VTT；需在设置中配置 OpenSubtitles API Key。
- **剧集/影片偏好记忆**：按剧集或影片记住音轨、字幕、倍速与画质/画面偏好，下次起播与同剧集切集自动恢复。
- **长按快进/快退**：播放器进度条焦点下长按右键临时 2× 播放、松开恢复原速；长按左键连续回退预览，松开后单次本地 seek。
- **本地画质与解码**：硬解/自动/软解、Media3 分辨率上限、缓冲策略、mpv tone mapping / 缩放算法、音频声道、音频直通、夜间压缩。
- 剧集自动连播下一集提示（10 秒倒计时，可取消）、章节列表、上一集/下一集快捷入口。
- 播放信息浮层仅展示真实统计字段：内核、解码方式、倍速、画面比例、音轨、字幕、帧率、分辨率、视频/音频编码、进度、渲染表面、刷新率模式。
- 字幕：mpv 由 libass 直接渲染 ASS/SSA；Media3 支持 SRT/VTT，ASS/SSA 会给出明确提示。

### 设置中心
- 8 个分区：播放、视频、音频、字幕、界面、网络、账户、关于。
- 设置通过 DataStore 持久化；播放类设置默认在下次起播生效，播放器内实时调节仅作用于当前会话。
- 三态主题（深色 / 跟随系统 / 浅色；中性色、无蓝色强调）、动态效果开关、首页布局与隐藏已看、标题显示、屏保（纯黑 + 时钟）。
- 诊断日志导出（自动脱敏 token/密码/Authorization，并掩码导出头中的 DeviceId 与服务器主机）、崩溃日志保存到 `Download/EmbyTV/`、图片缓存清理。
- 网络测试（真实延迟）、清除观看历史、退出当前账号。
- **TMDB / MDBList API Key 输入**（仅用于详情页元数据与评分）。

---

## 下载与安装

### GitHub Release（推荐）
`master` 每次通过 CI 后会自动更新 [latest 预发布页](https://github.com/NeonNekoMeow/EmbyTV/releases/tag/latest)：

- `app-release.apk`：Release 构建（R8 混淆 + 资源压缩，使用本地 debug keystore 签名，仅用于侧载测试）
- `app-debug.apk`：Debug 构建

安装到已开启 ADB 调试的 Android TV / 电视盒子：

```bash
adb install -r app-release.apk
```

需要 Android 8.0（API 26）及以上，支持 `arm64-v8a` 与 `armeabi-v7a`；暂不包含 x86/x86_64 ABI。

也可以从 [GitHub Actions](https://github.com/NeonNekoMeow/EmbyTV/actions) 最新成功运行的 `apks` 构件下载。

---

## 配置 TMDB / MDBList / OpenSubtitles（可选）

详情页的 TMDB 元数据、MDBList 评分与播放器在线字幕搜索分别需要各自的 API Key。Key 完全可选，留空时自动跳过对应功能。

配置方式（优先级从高到低）：

1. **应用内设置**：`设置 → 账户 → 元数据与评分`，分别编辑 TMDB Key、MDBList Key、OpenSubtitles Key（仅保存在本机独立 DataStore，不回显、不写日志、不随退出登录或重置设置清除）。
2. **构建期配置**：Gradle 属性或环境变量 `TMDB_API_KEY`、`MDBLIST_API_KEY`、`OPENSUBTITLES_API_KEY`（默认空，不提交真实密钥）。

```bash
./gradlew assembleRelease \
  -PTMDB_API_KEY=your_tmdb_v3_key \
  -PMDBLIST_API_KEY=your_mdblist_key \
  -POPENSUBTITLES_API_KEY=your_opensubtitles_api_key
```

- TMDB v3 Key 通过 `api_key` 查询参数传递；v4 JWT 仅通过 `Authorization: Bearer` 传递。
- MDBList Key 仅通过官方 `apikey` 查询参数传递。
- OpenSubtitles Key 仅通过 `Api-Key` 请求头发送给 OpenSubtitles REST API，不进入 URL 或日志；下载响应链接只允许与 API 基地址同源（相同 scheme/端口与同域/子域），跨域重定向不会携带 `Api-Key`。
- TMDB 与 MDBList 使用独立 OkHttp/Retrofit 客户端，不会携带 Emby 令牌，也不记录 Key 或完整 URL。
- 保存新 Key 后会清理对应 `tmdb:` / `mdblist:` 缓存，不影响正在播放的会话。

---

## 技术栈

| 领域 | 方案 |
|---|---|
| 语言与 UI | Kotlin 2.2.21、Jetpack Compose for TV（`androidx.tv:tv-material` / `tv-foundation`） |
| 架构 | 单模块 `:app`，MVVM + StateFlow + Repository，Hilt 依赖注入 |
| 网络 | Retrofit + OkHttp + kotlinx.serialization，共享 `Semaphore(4)` 并发限制 |
| 缓存 | 有界线程安全 `TtlCache`（首页/详情/季集/TMDB/MDBList 等） |
| 持久化 | DataStore Preferences（会话、设置、搜索历史、已保存服务器、API Key） |
| 图片 | Coil 3（复用 OkHttp 连接池与拦截器，独立 Dispatcher 限流 4 并发，内存/磁盘缓存，图片 URL 强制 `maxWidth`；第三方图片主机不携带 Emby 凭据） |
| 播放内核 | Media3 1.8.0（ExoPlayer）、libmpv `dev.jdtech.mpv:libmpv:1.0.0` |
| 字体与图标 | HarmonyOS Sans SC；Lucide 线性图标 + Phosphor Bold 播放图标（本地路径，无运行时下载） |
| 构建 | AGP 8.13.2、Gradle、JVM 17、`minSdk 26` / `compileSdk 36` / `targetSdk 36` |
| 测试 | JUnit4、kotlinx-coroutines-test、MockWebServer |

---

## 构建与测试

构建与单元测试通过 GitHub Actions 执行（`.github/workflows/ci.yml`）：

```bash
./gradlew --no-daemon --stacktrace assembleDebug assembleRelease testDebugUnitTest
```

本地构建需要 JDK 17 与 Android SDK 36。Release 产物位于：

```
app/build/outputs/apk/release/app-release.apk
```

> Release 使用仓库内置的 debug keystore 进行侧载签名，不包含生产签名密钥。

---

## 项目结构

```
app/src/main/java/com/neko/tv/
├── EmbyTvApplication.kt / MainActivity.kt
├── navigation/                 路由与 NavHost
├── core/
│   ├── auth/                   会话管理、登录仓库、地址解析、已保存服务器
│   ├── datastore/              会话与设备 UUID 持久化
│   ├── network/                Emby API、拦截器、DTO、缓存、日志脱敏
│   ├── detail/                 详情/季/集仓库与缓存
│   ├── home/ library/          首页与媒体库数据层
│   ├── player/                 播放内核、控制器、进度上报、字幕/配置映射
│   ├── settings/               SettingsStore 与设置模型
│   ├── tmdb/                   TMDB 独立客户端
│   ├── mdblist/                MDBList 独立客户端
│   ├── logging/                诊断日志与崩溃日志
│   └── designsystem/           主题、焦点组件、图标、字体
└── feature/
    ├── login/ home/ detail/ library/ search/ player/ settings/
```

---

## 文档

- [`AGENTS.md`](AGENTS.md)：项目总规范、播放保护/登录/缓存/焦点规则与验收清单
- [`docs/git-workflow.md`](docs/git-workflow.md)：Git 提交、GitHub Actions 验收、日志/报告查询与 APK 下载流程
- [`docs/player-prototype.md`](docs/player-prototype.md)：播放页原型还原与实时控制说明
- [`docs/media-detail-tmdb.md`](docs/media-detail-tmdb.md)：媒体详情页、TMDB 与 MDBList 接入说明
- [`docs/mpv-engine-fixes.md`](docs/mpv-engine-fixes.md)：mpv 内核初始化、鉴权、轨道与事件状态机
- [`docs/stage6-2-fixes.md`](docs/stage6-2-fixes.md)：Stage 6 修复记录
- [`docs/icon-sources.md`](docs/icon-sources.md)：图标来源与许可

---

## 已知限制与未实现

- 在线字幕搜索当前接入 OpenSubtitles REST API，需要有效 API Key 并受其费率/限额约束。
- Media3 不支持 ASS/SSA 字幕样式，需切换 mpv 内核播放（mpv 使用 libass）。
- 不包含：后台播放、本地文件播放、投屏、远程控制、多设备同步播放、下一集预加载、本地外挂字幕加载、假睡眠定时。
- 已移除：DirectPlay 失败自动回退服务端转码、`MediaSegments` / 跳过片头、详情页收藏与分享功能。
- 仅打包 ARM ABI（`arm64-v8a`、`armeabi-v7a`）。

---

## 第三方组件与许可

- HarmonyOS Sans SC（字体许可见 `app/src/main/assets/licenses/HARMONYOS_SANS_LICENSE.txt`）
- Lucide Icons（`LUCIDE_LICENSE.txt`）与 Phosphor Icons（`PHOSPHOR_LICENSE.txt`）
- libmpv-android `dev.jdtech.mpv:libmpv:1.0.0` 与 mpv 本体（GPL-2.0+）
- Media3 / ExoPlayer、Jetpack Compose、AndroidX、Coil、Retrofit、OkHttp、Hilt、kotlinx.serialization、DataStore（Apache-2.0）

应用内 `设置 → 关于 → 开源许可` 可查看依赖许可说明。

---

## 免责声明

Neko 是第三方 Emby 客户端，与 Emby LLC 无关联，也未获其官方背书。“Emby” 为其各自权利人的商标。
