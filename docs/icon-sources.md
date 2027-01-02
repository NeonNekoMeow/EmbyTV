# 图标来源与使用说明

本应用不引入 `material-icons-extended`，也不在运行时下载任何图标资源。所有新增界面图标均从官方仓库离线转为本地 `ImageVector`（`app/src/main/java/com/neko/tv/core/designsystem/icon/`），体积仅为所需路径。

## 图标集与版本

| 图标集 | 版本 / 来源 | 许可 | 本地实现 | 用途 |
|---|---|---|---|---|
| Lucide | v0.468.0（tag `0.468.0`，commit `f12b0de177fbc2a6795e99be065887e72b237123`），<https://github.com/lucide-icons/lucide> / <https://lucide.dev> | ISC（`app/src/main/assets/licenses/LUCIDE_LICENSE.txt`） | `core/designsystem/icon/LucideIcons.kt` | 首页、详情、媒体库、搜索等非原型图标 |
| Phosphor Bold | `phosphor-icons/core`（commit `2b75f3ad12b420c9504ef05df8d2564a28f8500e`），<https://github.com/phosphor-icons/core> / <https://phosphoricons.com> | MIT（`app/src/main/assets/licenses/PHOSPHOR_LICENSE.txt`） | `core/designsystem/icon/PhosphorBoldIcons.kt` | 播放器控制层、菜单、底部数值调节器、跳过/下一集提示、弹幕搜索弹窗与播放器错误页 |
| HarmonyOS Sans SC | 见 `assets/licenses/HARMONYOS_SANS_LICENSE.txt` | HarmonyOS Sans Fonts License Agreement | `core/designsystem/theme/Type.kt` | 全应用字体（非图标） |

转换约定：

- Lucide 官方 SVG 为 24×24 viewport、`fill="none"`、`stroke="currentColor"`、`stroke-width="2"`、`stroke-linecap="round"`、`stroke-linejoin="round"`；转为 `ImageVector` 后保留 `fill = null`、`stroke = SolidColor(Color.White)`、`strokeLineWidth = 2f`、`StrokeCap.Round`、`StrokeJoin.Round`，由 `Icon(tint = ...)` 统一着色。
- Phosphor Bold 官方 SVG 为 256×256 viewport、`fill="currentColor"`；转为 `ImageVector` 后保留 256 viewport 与原 fill path，以 `SolidColor(Color.White)` 作为 fill 并通过 `Icon(tint = ...)` 着色。
- 未指定颜色的图标均继承 `LocalTvPalette.current` / `MaterialTheme.colorScheme`，不存在硬编码蓝色；所有图标尺寸控制在 16–24dp（状态/空态图形除外，为 40–56dp），不改变按钮最小高度、焦点框与 overscan。

## 盘点与替换清单

| 页面 : 控件 | 原来源 | 新图标集 / 名称 |
|---|---|---|
| 首页顶栏 : 刷新 | 纯文本 | Lucide `RefreshCw`（`refresh-cw`） |
| 首页顶栏 : 搜索 | 纯文本 | Lucide `Search`（`search`） |
| 首页顶栏 : 设置 | 纯文本 | Lucide `Settings`（`settings`） |
| 首页顶栏 : 退出登录 | 纯文本 | Lucide `LogOut`（`log-out`） |
| 首页错误 : 重试按钮 | 纯文本 | Lucide `RotateCcw`（`rotate-ccw`） |
| 首页错误 : 状态图标 | 无 | Lucide `WifiOff` / `Timer` / `ShieldAlert` / `ServerCrash` / `FileQuestion` / `CircleAlert`（按错误类型） |
| 首页空状态 | 纯文本 | Lucide `Film`（`film`） |
| 详情页 : 返回 | 纯文本 | Lucide `ArrowLeft`（`arrow-left`） |
| 详情页 : 播放 / 继续播放 | 纯文本 | Lucide `Play`（`play`） |
| 详情页 : 想看 / 取消想看 | 纯文本 | Lucide `Bookmark`（`bookmark`） / `BookmarkCheck`（`bookmark-check`） |
| 详情页 : 收藏 / 取消收藏 | 纯文本 | Lucide `Heart`（`heart`） |
| 详情页 : 标为已看 / 标为未看 | 纯文本 | Lucide `CircleCheck`（`circle-check`） / `Circle`（`circle`） |
| 详情页 : 评分 | 纯文本 | Lucide `Star`（`star`） |
| 详情页 : 预告片 | 纯文本 | Lucide `Film`（`film`） |
| 详情页 : 演职人员缺图头像 | 无 | Lucide `User`（`user`） |
| 详情页错误 : 重试 / 状态图标 | 纯文本 / 无 | Lucide `RotateCcw` / `errorIconFor(...)` |
| 媒体库 : 返回 | 纯文本 | Lucide `ArrowLeft` |
| 媒体库 : 搜索 | 纯文本 | Lucide `Search` |
| 媒体库空状态 / 错误 | 纯文本 / 无 | Lucide `Film` / `errorIconFor(...)` + `RotateCcw` |
| 搜索页 : 返回胶囊 | 已移除 | 搜索页改为一级 Tab 顶栏，无返回胶囊 |
| 搜索页 : 设置圆钮 | 纯文本 | Lucide `Settings`（`settings`） |
| 搜索页 : 搜索输入框前导图标 | 无 | Lucide `Search` |
| 搜索页 : 语音搜索圆钮 | 无 | Lucide `Mic`（`mic`，v0.468.0） |
| 搜索页 : 清空输入图标 / 清空历史胶囊 | 无 | Lucide `X`（`x`） |
| 搜索页 : 最近搜索胶囊图标 | 无 | Lucide `History`（`history`） |
| 搜索页 : 空结果状态图标 | 无 | Lucide `SearchX`（`search-x`） |
| 搜索页错误 : 状态图标 | 无 | Lucide `errorIconFor(...)` |
| 搜索页 : 软键盘 | 无 | 纯文本（无图标） |
| 启动页 : 品牌 logo | 无 | 本地手写 `SplashIcons.Emby`（`emby-splash.html` 双菱形：外层 35% + 内层实心，品牌绿 `#52B54B`） |
| 启动页 : 失败徽章图标 | 无 | 本地手写 `SplashIcons.Warning`（圆 + 叹号，`#FF5A52`） |
| 启动页 : 成功徽章图标 | 无 | 本地手写 `SplashIcons.Check`（对勾，`#36C95A`） |
| 会话恢复错误 : 状态图标 / 重试 | 已移除 | 旧 `SessionRestoreScreens` 已删除，由启动页 `fail` 状态替代 |
| 播放器 : 快退 15s / 快进 15s | 纯文本 | Phosphor Bold `Rewind` / `FastForward` |
| 播放器 : 播放 / 暂停 | 纯文本 | Phosphor Bold `Play` / `Pause` |
| 播放器 : 切换内核 | 纯文本 | Phosphor Bold `GearSix` |
| 播放器菜单 : 音轨 / 字幕 / 弹幕 | 纯文本 | Phosphor Bold `MusicNotes` / `Subtitles` / `Danmaku` |
| 播放器菜单 : 倍速 / 画面 | 纯文本 | Phosphor Bold `Gauge` / `FrameCorners` |
| 播放器菜单 : 选集 / 章节 | 纯文本 | Phosphor Bold `FilmStrip` / `Bookmarks` |
| 播放器菜单面板 : 标题 / 关闭 | 纯文本 | Phosphor Bold 对应标题图标 / `X` |
| 播放器轨道面板 : 音轨分组 / 字幕分组 | 纯文本 | Phosphor Bold `MusicNotes` / `Subtitles` |
| 播放器轨道面板 : 轨道下拉触发器箭头 | 纯文本 | Phosphor Bold `CaretDown`（256 viewport 本地离线路径） |
| 播放器倍速画面面板 : 倍速分组 / 画面分组 | 纯文本 | Phosphor Bold `Gauge` / `FrameCorners` |
| 播放器轨道/选集/章节列表 : 当前选中标记 | 文本符 `●` | Phosphor Bold `Check` |
| 播放器数值调节器 : 步进图标 | 无 | Phosphor Bold `Plus` / `Minus` |
| 播放器下一集提示 / 跳过卡片 : 立即播放/跳过、取消 | 纯文本 | Phosphor Bold `SkipForward` / `X` |
| 播放器底部按钮 : 上一集 / 下一集 | 纯文本 | Phosphor Bold `SkipBack` / `SkipForward` |
| 播放器错误页 : 重试 / 切换内核播放 / 返回 | 纯文本 | Phosphor Bold `ArrowsClockwise` / `GearSix` / `ArrowLeft` |
| 播放器搜索弹幕弹窗 : 关键词搜索图标 / 状态空态图标 / 失败警示图标 | 无 | Phosphor Bold `MagnifyingGlass` / `Danmaku` / `WarningCircle`（256 viewport 本地离线路径，样式对应 `emby-danmaku-search.html`） |

说明：播放器底部按钮区已提供“上一集/下一集”按钮，按同一官方 Phosphor Bold 图标集补充了 `SkipBack`；当前没有独立“停止”按钮，因此仍未引入未使用的 `Stop` 资源。

## 保持不变的原型图标

以下图标与 HTML 原型 1:1 对应，**未做任何替换**：

- 设置页侧栏线性 SVG（关于页入口在服务器切换页「关于服务器」，侧栏用 7 项；`About` 图标保留）：`SettingsHtmlIcons.Playback / Video / Audio / Subtitles / Ui / Network / Account / About`，以及选区箭头 `Chev`、对勾 `Check`、API Key 弹窗的 `Eye` / `EyeOff` / `Warn`（均按 `emby-input-dialog.html` 的 24 viewport 内联 SVG 路径本地手写，`feature/settings/SettingsHtmlComponents.kt`）。关于页左栏三个动作图标为 `AboutScreen.kt` 本地手写 `AboutIcons.Update / Doc / Export`。
- 登录页 `LoginIcons.kt`：`EmbyLogo`、`Server`、`User`、`Lock`、`Check`、`Warning`，以及登录页 HTML 原型中的全部手写图标/品牌渐变头像。
- 设置页 HTML 原型专用的本地 `ImageVector` 与头像品牌渐变。
- 首页 `HomePrototypeIcons`（`feature/home/HomePrototypeIcons.kt`）：按 `emby-home.html` 内联 SVG（24 viewport）本地手写 `Emby`、`Play`、`Info`、`Star`、`Refresh`、`Gear`、`ChevronLeft`、`ChevronRight`、`ChevronDown`；错误/空态/占位继续使用既有 Lucide `errorIconFor(...)`、`Film`、`RotateCcw`（首页顶栏旧图标表已由这些原型图标替代）。
- 媒体库 `LibraryPrototypeIcons`（`feature/library/LibraryPrototypeIcons.kt`）：按 `emby-library.html` 内联 SVG（24 viewport）本地手写 `Emby`、`ChevronDown`、`Refresh`、`Gear`、`Filter`、`Sort`、`Grid`、`List`、`Star`、`Check`；错误/空态继续使用既有 Lucide `errorIconFor(...)`、`Film`、`RotateCcw`。不跨 feature 复用首页图标对象。
- 启动图标 `ic_launcher_foreground.png`（`drawable-nodpi`，白猫图案）与 TV banner `tv_banner.png`（同为白猫主题，commit `24d493e` 起替换）；关于页左栏 200px 应用图标直接复用该前景（`#0F1115` 底，按自适应图标可见区居中裁切）。

## 删除/清理

- 播放器 `PanelRow` 的文本圆点 `●` 被 Phosphor Bold `Check` 取代，无残留旧文本符号。
- 未引入任何旧图标资源；`app/src/main/res/drawable/` 仅保留启动图标，无未引用的 drawable 文件。
