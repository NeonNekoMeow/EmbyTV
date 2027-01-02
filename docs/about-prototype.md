# 关于页原型还原（emby-about.html）

依据 `emby-about.html`（1920×1080 设计 px，Apple TV 风格）原生实现全屏「关于」页：
`feature/settings/AboutScreen.kt`、`AboutPrototypeModels.kt`、`AboutDeviceInfoProvider.kt`。

## 入口与结构

- 关于页已移出设置中心：设置侧栏为 7 分区（播放/视频/音频/字幕/界面/网络/账户），不再包含「关于」；首页/媒体库/搜索/片单顶栏均无「关于」按钮。
- 入口：顶栏服务器胶囊打开服务器切换页 `servers`，页内「关于服务器」按钮经独立 `AppRoutes.ABOUT` 路由进入 `AboutRoute` → 全屏 `AboutScreen`（使用 `SettingsViewModel`，`/System/Info` 仍走 120s 缓存）；返回回到 `servers`。
- 关于页自带返回圆钮（TOP 区），BACK/OK 返回上一页（回到 `servers`）。
- 布局：`BoxWithConstraints` 按 `min(w/1920, h/1080)` 建立 `AboutMetrics`，固定 1920×1080 舞台：
  - 背景：`#0A0A0E` + 右上暖橙/左侧冷蓝紫双层径向渐变 + 水平/垂直压暗遮罩（无蓝色焦点）。
  - 顶栏：top 56、高 76、左右 96；76px 返回圆钮毛玻璃（聚焦白卡黑字 scale 1.08）+ 64px/700「关于」。
  - 左栏 480px：200px 圆角 48 应用图标（`#0F1115` 底 + 启动图标前景 `ic_launcher_foreground.png`，
    按自适应图标 108dp 画布取 72dp 可见区，以 300 设计 px 居中裁切，与桌面启动图标外观一致）、
    应用名 40/700、版本行「版本 x · 构建 y」、简介、三个 480×84 按钮（检查更新 / 开源许可 / 导出日志，`about/check_update`、`about/licenses`、`about/export_logs`）；
    检查更新 busy 显示 26px 旋转环 + 「正在检查…」并锁定方向键/OK/返回（导出日志 busy 时显示「正在导出日志…」且不可重复触发）。
  - 右栏自适应：组标题 22/600、组间距 30；行高 84、圆角 20、行间距 8、白 7% 底 + 1px 内描边；
    标签 26/500 62% 白、值 26/600 白右对齐单行省略 tabular；聚焦白卡反色 scale 1.02 + 投影。
  - 滚动：视口高 800 设计 px，焦点行保持在上下 120px 内；上下 120px 固定渐隐遮罩（纯黑渐隐，
    与暗底衔接无硬边）；视口左右各留 24 设计 px 内边距，焦点 1.02 缩放与投影不被视口裁切；
    焦点离开右栏回到顶部；纯函数 `computeAboutScrollOffset` / `aboutMaxScrollOffset`。
    右栏内容 `Column` 以 `wrapContentHeight(unbounded = true)` 测量，内容总高取末行 top + 84
    （设计 px），不受 800px 视口高度约束；否则固定行高会被压缩、最大滚动偏移只有 120px。
  - 页脚 bottom 32 居中「© 2026 {appName}」；Toast 右上 right 96 / top 158、26/600 奶白胶囊 1.6s。

## 焦点与按键（AboutPrototypeModels.kt）

- `AboutFocusArea { TOP, LEFT, RIGHT }`、`moveAboutFocus`：
  - UP/DOWN 区域内移动，到首尾切相邻区域并记住各区域上次 index；
  - LEFT 仅 RIGHT→LEFT；RIGHT TOP→LEFT、LEFT→RIGHT；左右夹紧不循环；右栏为空时跳过 RIGHT。
- OK：TOP=返回上一页（服务器切换页）；LEFT=检查更新 / 打开开源许可弹层 / 导出日志；RIGHT=复制该行真实值到剪贴板并 Toast
  「已复制：{标签}」（失败提示「复制失败」）。
- 许可弹层：`SettingsDialog.Licenses` + 全屏透明 Dialog，遮罩 rgba(0,0,0,.55)；面板 900 宽、
  圆角 46、padding 40、标题 42/700 + 「N 个第三方库」；选项高 88、圆角 24、名称 30/500 +
  右侧 meta 24/500；UP/DOWN 夹紧，OK 关闭并 Toast「{name} · {license}」，BACK 关闭后焦点回左栏。
  列表由 `aboutLicenseItems()` 生成，版本来自 `app/build.gradle.kts` 注入的 BuildConfig（与
  `gradle/libs.versions.toml` 同步），协议与 `settings_licenses_body` 事实一致。

## 数据来源（全部真实，缺失即隐藏）

| 分组 | 行 | 来源 |
|---|---|---|
| 应用 | 版本 / 构建日期 / 发布渠道 / 最低系统 | `BuildConfig.VERSION_NAME/VERSION_CODE`、`PackageManager.lastUpdateTime`、`BuildConfig.DEBUG`、`minSdk=26` |
| 播放内核 | 当前内核 / Media3 / FFmpeg 音频扩展 / libmpv | `AppSettings.kernel`（与设置页一致）、`BuildConfig.MEDIA3_VERSION`、`BuildConfig.JELLYFIN_MEDIA3_FFMPEG_VERSION`、`BuildConfig.MPV_LIB_VERSION` |
| 设备 | 设备型号 / 系统版本 / 显示 / IP 地址 / 可用存储 | `Build.MODEL`、`Build.VERSION.RELEASE`、`DisplayMetrics + refreshRate`、`NetworkInterface`（现有 `localIp`）、`StatFs(filesDir).availableBytes` |

`AboutDeviceInfoProvider` 纯本地系统 API（默认 `EMPTY` 供 JVM 测试），`start()` 异步加载，0 HTTP。

## 与原型/旧实现的差异

- 关于页应用图标不再使用原型的绿色渐变 Emby 菱形（手写 `ImageVector`），改为展示应用真实的启动图标
  （与 `mipmap-anydpi-v26/ic_launcher.xml` 的 `#0F1115` 背景 + 白猫前景一致）。
- **检查更新不伪造结果**：原型固定 1.2s 后提示「已是最新版本」；本项目无在线更新源，按规范
  1.2s busy 后 Toast「当前版本 {x} · 未配置在线更新源」（`SettingsViewModel.startAboutUpdateCheck`），
  绝不出现「已是最新版本」。
- 关于页左栏在原型「检查更新 / 开源许可」两按钮之外新增「导出日志」按钮（key `about/export_logs`，
  busy 显示「正在导出日志…」，事件与结果 Dialog 复用 `SettingsViewModel.exportLogs()` /
  `LogExportResultDialog`，关闭后焦点回到关于页根）。「上传日志」按钮（`about/upload_logs`）位于设置中心「账户 → 数据」分组，确认后上传脱敏日志并显示上传 ID。
- 「清除图片缓存 / 退出当前账号」仍在设置中心「账户」分区数据分组（`about/clear_image_cache`、
  `about/logout`），继续复用原有对话框/二次确认/焦点与 ViewModel 逻辑。
- 关于页已移除「服务器」分组（名称 / 地址 / 服务器版本 / 操作系统 / 加载中 / 失败重试行）；
  右栏仅保留 应用 / 播放内核 / 设备 三组，`AboutRoute` 不再转发 `network/retry_info`。服务器信息与
  `/System/Info` 120s 缓存、手动重试仍保留在设置中心「网络 / 账户」分区与 `SettingsViewModel`；
  关于页入口在服务器切换页 `servers`（`onOpenAbout`），而不是首页顶栏。
- 缺失字段（构建日期、显示、IP、存储等）隐藏对应行，不展示占位假数据。
- 文案仅维护 `values/strings.xml`（仓库单语言约定，`ResourceStringsCompletenessTest` 校验）。

## 测试

- `AboutPrototypeModelsTest`：三区域焦点移动/记忆/夹紧/空右栏（左栏 3 个动作）、许可焦点夹紧、滚动偏移
  （上下 120px/末行 120px/离栏归零/短内容不滚动）、存储与刷新率格式化、空值隐藏与重试行保留、
  许可列表真实版本与协议（含 Jellyfin FFmpeg Decoder 1.8.0+1 / GPL-3.0、AkDanmaku/libGDX/Ashley）。
- `SettingsTest`：`aboutUpdateCheck_isHonestAndGuardsReentry`、`postToast_incrementsStableId`、
  `aboutDeviceInfo_loadsLocallyOnStart_withoutExtraHttp`；既有更新弹窗/许可弹窗测试保持通过。
