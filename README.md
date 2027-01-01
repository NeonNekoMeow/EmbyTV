<div align="center">

# 🐱 Neko

### 为 Android TV 打造的 Emby 原生客户端

**Kotlin · Jetpack Compose for TV · Media3 + mpv 双内核 · 遥控器优先**

[![Android CI](https://github.com/NeonNekoMeow/EmbyTV/actions/workflows/ci.yml/badge.svg)](https://github.com/NeonNekoMeow/EmbyTV/actions/workflows/ci.yml)
[![Latest APK](https://img.shields.io/badge/APK-latest%20release-36C95A?style=flat-square&logo=android&logoColor=white)](https://github.com/NeonNekoMeow/EmbyTV/releases/tag/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=flat-square&logo=android&logoColor=white)](#-下载与安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#-技术栈)
[![Compose for TV](https://img.shields.io/badge/Compose%20for%20TV-1.0.1-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#-技术栈)
[![Version](https://img.shields.io/badge/version-0.1.0-F5F5F7?style=flat-square&labelColor=101014)](#)

[下载](#-下载与安装) · [功能特性](#-功能特性) · [配置](#-可选配置-api-key) · [技术栈](#-技术栈) · [文档](#-文档) · [已知限制](#-已知限制与设计取舍)

</div>

---

> **Neko** 是一个面向 **Android TV / 电视盒子** 的 Emby 原生客户端，使用 **Kotlin + Jetpack Compose for TV** 编写。全程支持遥控器 D-pad 操作，提供 Apple TV 风格界面、Media3 与 mpv 双播放内核、**从不请求服务器转码**的本地播放策略，以及 TMDB 元数据与 MDBList 聚合评分。

<p align="center">
  <a href="https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-release.apk">
    <img alt="Download APK" src="https://img.shields.io/badge/⬇%20下载%20Release%20APK-69%20MB-36C95A?style=for-the-badge&labelColor=101014">
  </a>
  &nbsp;
  <a href="https://gh-proxy.com/https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-release.apk">
    <img alt="Download APK via gh-proxy" src="https://img.shields.io/badge/⬇%20国内加速下载-gh--proxy-F5F5F7?style=for-the-badge&labelColor=101014">
  </a>
</p>

## ✨ 亮点一览

| | 特性 | 说明 |
|---|---|---|
| 🎮 | **遥控器优先** | 全界面 D-pad 焦点闭环、无蓝色高亮/水波纹、安全区适配，返回键逐级回退 |
| 🎬 | **双播放内核** | Media3（ExoPlayer）与 mpv（`gpu-next` + libass），AUTO 模式失败时本地单次切换 mpv 兜底 |
| 🚫 | **从不请求服务器转码** | 始终 DirectPlay / DirectStream，不触发服务端转码任务；缺失能力尽量本地解码/色调映射/降混 |
| 🎞️ | **Apple TV 风格界面** | 首页、详情、媒体库、搜索、播放页、设置、关于、启动页均按 1920×1080 原型本地重写 |
| 🐬 | **杜比与真实统计** | 识别 Dolby Vision / Atmos 元数据，播放信息浮层展示引擎真实动态范围、声道与直通状态 |
| 💬 | **在线字幕** | OpenSubtitles 搜索与下载，下载后本地加载；mpv 支持 ASS/SSA，Media3 支持 SRT/VTT |
| 🌐 | **增强元数据** | TMDB 标题/简介/演职人员/剧照 + MDBList 四源聚合评分，不可用时逐项降级到 Emby 数据 |
| ⚡ | **播放保护** | 单次 `PlaybackInfo`、10 秒串行进度上报、`Stopped` 幂等、500ms seek 防抖、切轨/调节零网络 |

## 🚀 下载与安装

`master` 每次通过 CI 后会自动更新 [latest 预发布页](https://github.com/NeonNekoMeow/EmbyTV/releases/tag/latest)。

| 产物 | GitHub | 国内加速（gh-proxy） |
|---|---|---|
| **Release APK**（推荐，R8 + 资源压缩） | [app-release.apk](https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-release.apk) | [下载](https://gh-proxy.com/https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-release.apk) |
| **Debug APK** | [app-debug.apk](https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-debug.apk) | [下载](https://gh-proxy.com/https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-debug.apk) |
| **Release 页面** | [releases/tag/latest](https://github.com/NeonNekoMeow/EmbyTV/releases/tag/latest) | — |

```bash
# 侧载安装（需开启 ADB 调试）
adb install -r app-release.apk
```

- 需要 **Android 8.0（API 26）及以上**，支持 `arm64-v8a` 与 `armeabi-v7a`（不包含 x86/x86_64）。
- Release 使用仓库内置的 debug keystore 签名，**仅用于侧载测试**，不包含生产签名密钥。
- 也可从 [GitHub Actions](https://github.com/NeonNekoMeow/EmbyTV/actions) 最新成功运行的 `apks` 构件下载。

## 🧩 功能特性

### 🔐 登录与会话

- Emby 服务器探测与地址规范化，支持自定义端口与子路径（如 `/emby`）。
- 公开用户头像选择、密码输入、手动账号登录；无密码公开用户可直接登录。
- 可选的“自动登录”开关；会话令牌持久化，**密码永不落盘**。
- 已保存服务器列表（最近优先、最多 8 条）；退出登录与运行中 401 自动清理会话与缓存。
- 应用界面仅提供**简体中文**。

### 🏠 首页、媒体库与搜索

- Apple TV 风格首页：Hero 推荐区 + **继续观看** / **接下来看** / 各媒体库**最新添加**；空行自动隐藏。
- 懒加载媒体库行、60 秒 TTL 缓存、全局并发上限 4 与手动刷新 3 秒冷却，减少服务器压力。
- 媒体库 6 列网格 / 列表双视图，支持类型页签、服务端 Genres 聚合、排序与分页。
- 搜索 500ms 防抖、电影/剧集筛选、屏幕软键盘、本地最近搜索历史（点击结果时记录），支持分页预取。

### 🎞️ 媒体详情

- 全屏背景剧照、标题区、四源评分行、最多 3 行简介、演职人员横滑行、选集 / 播放版本、媒体规格与可复制详情信息面板。
- **TMDB 元数据**（标题、原名、简介、季/集信息、演职人员、剧照、分级等）与 **MDBList 聚合评分**（IMDb / TMDB / 烂番茄 / Metacritic），不可用时逐项降级到 Emby 数据，**不伪造评分**。
- 剧集按季切换与选集播放；电影多播放版本（`MediaSources`）信息展示。
- 仅保留播放与已看状态写操作；收藏与分享功能已移除。

### ▶️ 播放器

- **双内核**：Media3（ExoPlayer）与 mpv（`vo=gpu-next` + libass）；AUTO 模式 Media3 失败时本地单次切 mpv 兜底，绝不请求服务器转码。
- **从不请求服务器转码**：`PlaybackInfo` 恒为 DirectPlay / DirectStream，忽略服务器返回的 `Transcode` / `TranscodingUrl`；音轨与字幕切换（含外挂字幕）全部本地生效，零新增 `PlaybackInfo`。
- **杜比与本地兼容**：识别 Dolby Vision / Atmos 元数据；mpv 支持 TrueHD / DTS / DTS-HD 本地解码/降混与可选直通（`ac3,eac3,dts,dts-hd,truehd`）；`AUDIO_OUTPUT` 失败时自动本地重建一次为立体声 PCM；Media3 无法处理 ASS/SSA 时明确提示切换 mpv。
- **真实状态展示**：播放信息浮层显示内核、解码方式、倍速、画面比例、音轨、字幕、帧率、真实分辨率、视频/音频编码、动态范围（引擎真实值优先，否则标注片源）、音频规格/声道/直通、进度、渲染表面、刷新率模式。
- **Apple TV 风格控制层**：进度气泡、5 个圆形主控按钮、右侧滑入面板、锚定轨道下拉弹层、Toast、缓冲圈、暂停遮罩、下一集倒计时提示。
- **本地实时调节（零网络）**：字幕延迟/字号/位置/样式与 mpv ASS 覆盖；音量/静音/mpv 音频延迟；10 档倍速（0.25×–4.0×）、画面比例、FIT/ZOOM、缩放；hard/soft 解码、Media3 分辨率上限、缓冲策略、mpv tone mapping/缩放算法、音频声道、直通、夜间压缩。
- **本地播放版本切换**：仅在同一次 `PlaybackInfo` 返回的可直放版本间切换，保留播放位置与轨道选择。
- **长按快进/快退**：长按右键临时 2× 播放、松开恢复原速；长按左键连续回退预览，松开后单次本地 seek。
- **在线字幕**：OpenSubtitles 搜索与下载，文件保存在本机缓存；下载链接仅允许与 API 同源/同域，重定向逐跳校验并收紧 `Api-Key` 转发。
- **偏好记忆**：按剧集/影片记住音轨、字幕、倍速与画质/画面偏好，下次起播与同剧集切集自动恢复。
- **进度与生命周期**：单一 10 秒串行进度上报循环、`Stopped` 每会话仅一次、切后台暂停并上报一次进度、500ms seek 防抖。

### ⚙️ 设置中心

- **7 个分区**：播放、视频、音频、字幕、界面、网络、账户；**关于页**独立入口位于首页顶栏。
- 设置通过 DataStore 持久化；播放类设置默认在下次起播生效，播放器内实时调节仅作用于当前会话。
- 三态主题（深色 / 跟随系统 / 浅色；中性色、无蓝色强调）、动态效果开关、首页布局与隐藏已看、标题显示、屏保（纯黑 + 时钟）。
- 诊断日志导出（自动脱敏 token / 密码 / Authorization，并掩码 DeviceId 与服务器主机）、崩溃日志自动保存到 `Download/EmbyTV/`、图片缓存清理。
- 网络测试（真实延迟）、清除观看历史、退出当前账号。
- **API Key 输入**：TMDB / MDBList / OpenSubtitles。

## 🔑 可选配置（API Key）

详情页的 TMDB 元数据、MDBList 评分与播放器在线字幕搜索分别需要各自的 API Key。**Key 完全可选**，留空时自动跳过对应功能。

配置方式（优先级从高到低）：

1. **应用内设置**：`设置 → 账户 → 元数据与评分`，分别编辑 TMDB Key、MDBList Key、OpenSubtitles Key。
   - 仅保存在本机独立 DataStore，不回显、不写日志、不随退出登录或重置设置清除。
   - 校验规则：十六进制 `0-9a-fA-F`，TMDB / MDBList 32 位、OpenSubtitles 16 位。
2. **构建期配置**：Gradle 属性或环境变量 `TMDB_API_KEY`、`MDBLIST_API_KEY`、`OPENSUBTITLES_API_KEY`（默认空，不提交真实密钥）。

```bash
./gradlew assembleRelease \
  -PTMDB_API_KEY=your_tmdb_v3_key \
  -PMDBLIST_API_KEY=your_mdblist_key \
  -POPENSUBTITLES_API_KEY=your_opensubtitles_api_key
```

| 服务 | 鉴权方式 | 说明 |
|---|---|---|
| TMDB | v3：`api_key` 查询参数 / v4 JWT：`Authorization: Bearer` | 独立 OkHttp/Retrofit 客户端，不携带 Emby 令牌 |
| MDBList | `apikey` 查询参数 | 独立客户端，绝不记录 Key 或完整 URL |
| OpenSubtitles | `Api-Key` 请求头 | Key 不进入 URL 或日志；下载链接同源/同域校验，跨域重定向不携带 `Api-Key` |

> 保存新 Key 后会清理对应 `tmdb:` / `mdblist:` 缓存，不影响正在播放的会话。

## 🛠️ 技术栈

| 领域 | 方案 |
|---|---|
| 语言与 UI | Kotlin 2.2.21、Jetpack Compose for TV（`androidx.tv:tv-material` 1.0.1 / `tv-foundation`） |
| 架构 | 单模块 `:app`，MVVM + StateFlow + Repository，Hilt 依赖注入 |
| 网络 | Retrofit + OkHttp + kotlinx.serialization；Emby 核心 `Semaphore(4)`，外部增强 `ExternalRequestLimiter(2)` |
| 缓存 | 有界线程安全 `TtlCache`（首页/详情/季集/TMDB/MDBList 等） |
| 持久化 | DataStore Preferences（会话、设置、搜索历史、已保存服务器、API Key、播放偏好） |
| 图片 | Coil 3（复用连接池与拦截器，独立 Dispatcher 限流 4 并发，内存/磁盘缓存，强制 `maxWidth`，第三方主机不带 Emby 凭据） |
| 播放内核 | Media3 1.8.0（ExoPlayer）、`dev.jdtech.mpv:libmpv:1.0.0`（仅打包 ARM ABI） |
| 字体与图标 | HarmonyOS Sans SC；Lucide 线性图标 + Phosphor Bold 播放图标（本地路径，无运行时下载） |
| 构建 | AGP 8.13.2、Gradle、JVM 17、`minSdk 26` / `compileSdk 36` / `targetSdk 36` |
| 测试 | JUnit 4、kotlinx-coroutines-test、MockWebServer |

## 🏗️ 项目结构

```text
app/src/main/java/com/neko/tv/
├── EmbyTvApplication.kt / MainActivity.kt
├── navigation/                 路由与 NavHost（受动态效果设置控制转场）
├── core/
│   ├── auth/                   会话管理、登录仓库、地址解析、已保存服务器
│   ├── datastore/              会话与设备 UUID 持久化
│   ├── network/                Emby API、拦截器、DTO、缓存、日志脱敏、错误分类
│   ├── detail/ home/ library/  详情、首页与媒体库数据层
│   ├── player/                 双内核、PlaybackController、进度上报、字幕/配置映射、杜比识别
│   ├── subtitles/              OpenSubtitles 搜索与下载
│   ├── tmdb/ mdblist/          独立增强元数据与评分客户端
│   ├── settings/               SettingsStore 与设置模型
│   ├── logging/                诊断日志与崩溃日志
│   └── designsystem/           主题、焦点组件、图标、字体
└── feature/
    ├── splash/ login/ home/ detail/ library/ search/
    ├── player/                 全屏播放页与原型控制层
    └── settings/               设置中心与关于页
```

## 🧪 构建与测试

构建与单元测试通过 GitHub Actions 执行（`.github/workflows/ci.yml`）：

```bash
./gradlew --no-daemon --stacktrace assembleDebug assembleRelease testDebugUnitTest
```

本地构建需要 **JDK 17** 与 **Android SDK 36**。Release 产物位于：

```text
app/build/outputs/apk/release/app-release.apk
```

> Release 使用仓库内置的 debug keystore 进行侧载签名，不包含生产签名密钥。

## 📚 文档

| 文档 | 内容 |
|---|---|
| [`AGENTS.md`](AGENTS.md) | 项目总规范：UI/焦点、网络、缓存、播放保护、各页面原型与验收清单 |
| [`docs/git-workflow.md`](docs/git-workflow.md) | Git 提交、GitHub Actions 验收、日志/报告查询与 APK 下载流程 |
| [`docs/player-prototype.md`](docs/player-prototype.md) | 播放页原型还原与实时控制说明 |
| [`docs/dolby-support.md`](docs/dolby-support.md) | 禁止服务器转码、杜比视界/全景声识别与本地兼容播放说明 |
| [`docs/mpv-engine-fixes.md`](docs/mpv-engine-fixes.md) | mpv 内核初始化、鉴权、轨道与事件状态机 |
| [`docs/media-detail-tmdb.md`](docs/media-detail-tmdb.md) | 媒体详情页、TMDB 与 MDBList 接入说明 |
| [`docs/home-prototype.md`](docs/home-prototype.md) | 首页 Apple TV 风格原型说明 |
| [`docs/library-prototype.md`](docs/library-prototype.md) | 媒体库原型说明 |
| [`docs/search-prototype.md`](docs/search-prototype.md) | 搜索页与屏幕软键盘说明 |
| [`docs/splash-prototype.md`](docs/splash-prototype.md) | 启动页六态与超时策略 |
| [`docs/about-prototype.md`](docs/about-prototype.md) | 关于页原型说明 |
| [`docs/api-key-dialog.md`](docs/api-key-dialog.md) | API Key 输入弹窗原型说明 |
| [`docs/stage6-2-fixes.md`](docs/stage6-2-fixes.md) | Stage 6 修复记录 |
| [`docs/icon-sources.md`](docs/icon-sources.md) | 图标来源与许可 |

## ⚠️ 已知限制与设计取舍

- **从不请求服务器转码**：DirectPlay / DirectStream 不可播放时，不提供服务器转码回退；Media3 失败时 AUTO 内核仅本地单次切换 mpv，仍失败进入错误页（可重试或切换内核）。
- **杜比视界**：能否正确显示取决于设备解码器与当前 libmpv / libplacebo 能力，不做服务端转码，也不做本地视频重编码；MPV 固定使用 `gpu-next`，初始化失败时明确报错而不回退 `gpu`。
- **Media3**：不支持 ASS/SSA 字幕，需切换 mpv；音频延迟、HDR 输出、隧道播放、非安全解码器等设置仅保存偏好并已在界面标注。
- **音频直通 / PCM**：直通效果依赖电视/功放与 AudioTrack 支持；解码为 PCM 后 Atmos 对象音效不会保留（格式限制）。
- **在线字幕**：需配置有效 OpenSubtitles API Key，并受其费率/限额约束。
- **不包含**：后台播放、本地文件播放、投屏、远程控制、多设备同步播放、下一集预加载、睡眠定时、本地视频重编码。
- **已移除**：DirectPlay 失败自动回退服务端转码、`MediaSegments` / 跳过片头、详情页收藏与分享功能。
- **ABI**：仅打包 ARM（`arm64-v8a`、`armeabi-v7a`），不包含 x86/x86_64。
- **界面语言**：仅简体中文。

## 📄 第三方组件与许可

- HarmonyOS Sans SC（许可见 [`app/src/main/assets/licenses/HARMONYOS_SANS_LICENSE.txt`](app/src/main/assets/licenses/HARMONYOS_SANS_LICENSE.txt)）
- Lucide Icons（[`LUCIDE_LICENSE.txt`](app/src/main/assets/licenses/LUCIDE_LICENSE.txt)）与 Phosphor Icons（[`PHOSPHOR_LICENSE.txt`](app/src/main/assets/licenses/PHOSPHOR_LICENSE.txt)）
- libmpv-android `dev.jdtech.mpv:libmpv:1.0.0` 与 mpv 本体（GPL-2.0+）
- Media3 / ExoPlayer、Jetpack Compose、AndroidX、Coil、Retrofit、OkHttp、Hilt、kotlinx.serialization、DataStore（Apache-2.0）

应用内 `设置 → 关于 → 开源许可` 可查看依赖许可说明。

---

<div align="center">

**Neko** 是第三方 Emby 客户端，与 Emby LLC 无关联，也未获其官方背书。“Emby” 为其各自权利人的商标。

</div>
