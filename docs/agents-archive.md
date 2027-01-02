> 本文件为 2027-01-02 裁剪前的 `AGENTS.md` 完整归档，仅作细节参考。若与仓库根目录 `AGENTS.md` 或 `docs/` 下各专题文档冲突，以根目录 `AGENTS.md` 与专题文档为准。归档中的旧描述（如关于页入口位于首页顶栏、多语言设置、旧播放器面板与跳过实现、未包含弹幕/Trakt 数据中心/榜单/预告片/日志上传等）均已被后续版本取代。

# AGENTS.md — Emby Android TV 客户端

本文件是所有后续阶段必须遵守的总规范。任何改动前先读完本文件；若需求变更，先更新本文件与验收命令，再写代码。

## 1. 项目定位与当前阶段

- 目标：使用 Kotlin + Jetpack Compose for TV 构建名为 Neko 的 Emby Android TV 客户端。
- **当前阶段（Stage 6：设置中心、播放体验增强与发布收尾）在 Stage 5 基础上完成收尾交付。**
  - 登录/会话、首页、详情、媒体库网格、搜索、双内核播放全屏与播放保护逻辑保持 Stage 5 行为；本阶段增量加入：播放控制菜单（音轨/字幕/倍速/画面比例/选集/章节/播放版本/画质与解码/实时本地调节/上一集下一集）、自动连播下一集提示、真实统计浮层、设置中心（**7 分区侧栏 + 双内核分支设置：播放/视频/音频/字幕/界面/网络/账户**，关于页入口移至首页顶部栏「设置」旁，DataStore 持久化码率/DirectPlay/自动连播/字幕偏好/内核/硬解/缓冲/分辨率/音轨/字幕样式/主题/语言/首页布局/搜索历史/关于/脱敏日志导出/清图片缓存/退出确认等）、首页顶部栏搜索/设置入口与上下焦点往返、全局焦点与负载审计、release 构建（R8 + 资源压缩 + 本地 debug 签名）。
  - 播放器最终收敛规则：DirectPlay 失败不再自动回退服务端转码（保留 AUTO 内核 MEDIA3→MPV 单次本地兜底）；彻底移除 Emby `MediaSegments`/Intro 服务端接口与旧 `skipIntroThresholdSeconds` 设置；在线片头/片尾跳过改为客户端可选的 TheIntroDB v4 查询 + 本地 seek（§27，默认关闭，0 新增 `PlaybackInfo`）；DirectPlay 播放中字幕/音频/画面调节、播放版本切换、本地解码/画质控制全部本地生效，不额外请求 `PlaybackInfo`、不触发服务端转码；转码会话切换音轨/外挂字幕按 §19b 协议最多重载一次 `PlaybackInfo`。
  - 播放类设置变更仅对下一次起播生效（起播时一次性读 `SettingsStore.snapshot()` 快照），不在设置页触发任何 PlaybackInfo 或重启当前播放；纯本地 UI 项（主题/语言/动态效果/标题显示/首页布局/隐藏已看）立即本地生效。默认内核唯一来源是 `SettingsStore.kernel`（`PlayerPreferences` 仅为旧代码兼容保留，`kernel=AUTO` 时回落 `PlayerPreferences.defaultEngine()`，默认 MEDIA3）。
  - 关键新增模块：`core/settings/`（SettingsModels/SettingsStore/SettingsRepository）、`feature/settings/`（SettingsViewModel/SettingsUiState/SettingsScreen）、`core/player/` 中 `PlayerExtrasSource`/`DefaultPlayerExtrasSource` 及增强后的 `PlaybackController`/`ProgressReporter`。
- 应用显示名称为 **Neko**（`@string/app_name`）；单模块 `:app`，`namespace` / `applicationId` 为 `com.neko.tv`，源码根包 `com.neko.tv`，按功能/核心域分包隔离。内部类名（`EmbyTvApplication`、`EmbyTvTheme` 等）、Authorization `Client="EmbyTV"`、DataStore/日志文件名前缀与 `Download/EmbyTV/` 目录保持不变。
- SDK：`minSdk = 26`，`compileSdk = 36`，`targetSdk = 36`，JVM 17。
- 工具链版本集中在 `gradle/libs.versions.toml`（AGP 8.13.2、Kotlin 2.2.21、KSP、Hilt 2.57.2、Compose BOM、`androidx.tv:tv-material:1.0.1`、`androidx.tv:tv-foundation:1.0.0-alpha11`、Coil 3、Media3 1.8.0、`org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1`、`dev.jdtech.mpv:libmpv:1.0.0`、Retrofit、OkHttp、DataStore、JUnit4、coroutines-test、MockWebServer）。

### 验收命令（每一阶段都必须通过）

**构建与单元测试只在 GitHub Actions 上运行，禁止在本地执行 Gradle 或修改本地工具链。** 工作流为 `.github/workflows/ci.yml`（`ubuntu-latest`、JDK 17 Temurin、Android SDK），等价命令：

```bash
./gradlew --no-daemon --stacktrace assembleDebug assembleRelease testDebugUnitTest
```

- 推送后通过 `GET https://tmdbneko.dpdns.org/gh/api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs?per_page=1` 核对最新一次运行：`head_sha` 必须等于当前提交、`status=completed`，且只有 `conclusion=success` 才算通过；失败时读取日志修复并重新推送，直到成功。完整 Git/CI 操作、备用 `gh-proxy.com` 代理、日志/测试报告/APK 下载命令见 `docs/git-workflow.md`。
- 若该代理接口返回 API `error`（例如白名单仅允许 NeonNekoMeow/Tapir），必须原样报告错误文本并暂停，不得回退本地 Gradle 或伪造结果。
- 交付报告必须包含最新运行 `head_sha`、`conclusion`、`html_url`；本地静态检查只能描述为静态检查，不能写成“已验证通过”。

### Stage 6 P0/P1 修复补充（强制）

- **Media3 字幕真实渲染**：`Media3PlayerEngine.onCues` 将每条 cue 的原始 `CharSequence`（保留 `Spanned` 内嵌样式，禁止 `toString()` 扁平化）与 line/lineType/lineAnchor/position/positionAnchor/size/textSize/textSizeType/windowColor/textAlignment/multiRowAlignment 复制为纯 Kotlin `SubtitleCue`，并连同 `presentationTimeUs/1000` 写入 `PlayerEngineState.subtitleCues: List<SubtitleCue>`/`subtitleCuePresentationMs`（`PlayerSessionState`/`PlayerUiState` 同步）；`PlayerScreen` 在视频层之上、控制层之下用不可聚焦的 `androidx.media3.ui.SubtitleView` 渲染，`Cue.Builder().setText(cue.text)` 传 CharSequence 并按非空字段调用对应 Builder setter（Media3 1.8 Cue 无独立背景/前景色字段，颜色由 span 携带）；全部参数来自起播 `SettingsStore.snapshot()`（`subtitleStyle/subtitleSizePercent/subtitlePosition/subtitleDelayTenths/assOverride`），使用 `CaptionStyleCompat`、`setFractionalTextSize(DEFAULT_TEXT_SIZE_FRACTION * size%)`、`setBottomPaddingFraction(0.08 底 / 0.80 顶)`、`setApplyEmbeddedStyles`；正字幕延迟延迟显示与清除 cue，负延迟即时显示。Media3 不支持 ASS/SSA（含内嵌与外挂）提示由 `SubtitleSupportPolicy.shouldShowUnsupportedAssHint(engineType, subtitleStreams)` 纯函数判定并写入 `unsupportedSubtitleHint`（简体中文 `player_unsupported_ass_hint` 文案为“ass/ssa 字幕”不带“外挂”限定）；`shouldShowAssOverrideHint(uiState)` 纯函数条件为 Media3 && plan 含 ass/ssa（`unsupportedSubtitleHint`，引擎切换时重算）&& `AssOverrideMode.fromPreference(assOverride) != NO_OVERRIDE`，不再以 `selectedSubtitleTrack.isExternal` 误触发（外挂 srt/vtt 不显示，mpv 不显示），两条提示可同时显示；mpv 继续由 libass 直绘。轨道名称（含“外挂”与未命名音轨）全部来自 `strings.xml`。
- **首页显示偏好**：`applyHomeDisplayPreferences(rows, layout, hideWatched)` 为纯函数；`LIBRARY_FIRST` 仅把非空 `latest:*` 行移到继续观看/接下来看之前并保留未知行相对顺序，行 key 与 `HomeItem.id` 不变；`hideWatched` 本地过滤 `isPlayed` 并隐藏过滤后为空的行（占位行保留）。
- **设置弹窗与焦点**：`UpdateCheckDialog`/`LicenseDialog` 的 Close、BACK 与外部点击均调用 `SettingsViewModel.dismissUpdateCheck()`/`dismissLicenses()`；弹窗关闭后焦点回到触发它的行（`dialogReturnRowKey`），`lastRowKeyBySection` 同步更新。设置页无 `android.widget.Toast`，清除图片缓存成功走页内 `SettingsToastPill`（`SettingsEvent.IMAGE_CACHE_CLEARED` 仍单次发出以兼容测试）。
- **界面语言（仅简体中文）**：应用仅提供简体中文界面，唯一字符串资源为 `values/strings.xml`；不再提供应用内语言切换/设置项，也不保留 `values-en/`、`values-zh-rTW/`、`values-ja/` 翻译资源。`AppLocale`、`AppLanguage` 与 `AppSettings.appLanguage` 已移除，`EmbyTvApplication`/`MainActivity`/`PlayerActivity` 不再包裹 Locale，`MainActivity` 不因语言 `recreate()`。`ResourceStringsCompletenessTest` 静态校验仅存在简体中文资源且无语言切换设置项/文案 key；设置页 toast 文案经 `SettingsTextProvider` 从资源解析，不保留硬编码中文。
- **死设置处置（如实生效或明确标注仅保存偏好）**：
  - 真实生效：`videoRenderSurface` → `PlayerScreen` 按起播快照切换 `SurfaceView`/`TextureView`；`aspect`/`zoomPercent` → Media3 画面容器尺寸 + mpv `video-aspect-override`/`video-zoom`；`refreshRateMode` → `PlayerScreen` 按 `videoFrameRate` 调用 `Display.Mode.preferredDisplayModeId` 并在离开时恢复，mpv `video-sync`；`audioDelayMs` → mpv `--audio-delay`；`nightMode` → Media3 `DynamicsProcessing`（MBC）/mpv `loudnorm`；`media3AudioPassthrough`/`mpvAudioPassthrough`/`audioOffload`/`subtitle*`/`showForcedSubtitles`/`preferEmbeddedSubtitles`/`assOverride`/`screenSaverMinutes` 均已接入对应内核或 `IdleSaverController` 屏保。
  - 明确标注仅保存偏好（系统/Media3 无公开接口，绝不伪造生效）：Media3 下 `audioDelayMs`、`hdrOutput`、`tunnelEnabled`、`allowNonSecureDecoder`；对应标题/`settingsRowHintRes`/`settingsRowParam` 均写明“仅保存偏好/仅 mpv 生效/系统限制”，`AGENTS.md` 与 `docs/stage6-2-fixes.md` 同步记录。`mpvVideoOutput` 固定 `gpu-next`（不提供 `sdl`/`gpu` 选择或回退，旧值统一迁移 `GPU_NEXT`）。
  - `EnginePlaybackConfig` 是起播一次性快照契约；`PlayerEngine.applyPlaybackSettings` 已删除（无运行时重下发调用方），`selectDisplayMode`/`keepDecoderList` 均已接线并通过纯 JVM 测试覆盖。
- **P1 设置项**：切换/聚焦“账户”页签触发 `account/load_user` → `SettingsViewModel.loadCurrentUserIfNeeded()`（使用当前会话 userId，120s 缓存内最多一次 `GET Users/{id}`）；网络/账户分区展示加载中与失败行及可聚焦 `network/retry_info`/`network/retry_user` 重试行；`audio/delay_slider` 补齐 `applySliderDelta` 与步长（音量/缩放/字幕大小/字幕延迟 5，音频延迟 50ms），`SettingsRow.Slider.step` 驱动 LEFT/RIGHT 单次增量并保持区间夹紧。
- **屏保**：`core/settings/IdleSaverController` 使用注入时钟与单协程 Job，`0` 分钟永不启动，`notifyInteraction()` 重置，`onStop` 暂停隐藏、`onStart` 重置；`MainActivity` 根层 `dispatchKeyEvent` 刷新交互并在屏保显示时消费按键；屏保为纯黑全屏 + 本地 `HH:mm` 时钟（每分钟刷新，无网络、无蓝色），`PlayerActivity` 不启用。
- **已保存服务器时间文案**：`lastConnectedLabelRes` 区分今天/1 天前/N 天前（`login_saved_server_last_yesterday`），`SavedServerRow` 按 `%1$d` 传入真实天数，不再显示原始占位符。
- 完成标准（Stage 6）：CI 三条命令全部通过；release 使用 `minifyEnabled=true` / `shrinkResources=true` 与 `app/proguard-rules.pro`，由本地 debug keystore 签名（不提交生产密钥），APK 位于 `app/build/outputs/apk/release/app-release.apk`，可用 `adb install -r` 侧载。

- 环境：Windows 仅用于编辑源码；`JAVA_HOME=C:\Android\jdk\temurin-17`，`ANDROID_HOME=C:\Android\sdk` 仅作参考，不触发本地 Gradle。
- 每完成一个阶段都要以 GitHub Actions 的实际结果为准并修复所有编译/测试失败，不能只凭“看起来能编译”就宣称完成。

- **代码审查 P1/P2 修复补充**：`PlayerViewModel` 控制层自动隐藏只由播放开始/唤醒状态变化触发，位置更新不重置 5 秒计时；`PlayerScreen` 进度条左右键仅在 KeyDown 预览；mpv `MPV_EVENT_PLAYBACK_RESTART=21`（已被 2026 mpv 修复升级为加载代次状态机：旧代次事件忽略，END_FILE 同步读 eof-reached 判定 EOF/错误，不再使用单标志 suppress；`loadfile <url> replace`，`FILE_LOADED` 后 `sub-add` 并依赖 `track-list/count` 变化应用 pending 默认轨），`interpolation=yes/no` 生效；`PlaybackController.onEngineError` 忽略 `isReloadingStream/isTrackSwitching`，下一集倒计时在暂停/后台冻结并在恢复播放后继续，`onSurfaceDestroyed` 记录播放态并在 `attachSurface` 后恢复 `play()`，起播 settings 快照由 `PlayerViewModel.start()` 一次读取后传入并全程复用，字幕 pending 目标未映射时不强制关闭，retry 取消 seekDebouncer；正字幕延迟按 cue presentationTimeUs 与 `subtitleCueDisplayDelayMs/subtitleCueClearDelayMs` 调度。设置页滑块与侧栏方向键在 KeyDown 处理并消费 KeyUp；侧栏每个页签各自持有独立 `FocusRequester` 映射（`focusRequesters[selectedSection]`），页签获得焦点只驱动 `selectedSection`（不得递增 `focusReturnTick` 或反向请求焦点，避免焦点互抢狂闪），`focusReturnTick` 仅用于内容 LEFT 返回侧栏与 BACK 重置分区；分区焦点 key 按 section 隔离并在行销毁时清理 requester；参数胶囊全部改为 `strings.xml` 简体中文资源（`settings_param_*`），网络胶囊含离线态 `settings_network_tag_offline`，日志大小单位与头像 fallback 资源化，日志导出/清缓存行复用 isExportingLogs/isClearingImageCache busy 文案。登录页：无密码公开用户失败保留 selectedUser 可重试，`loginEpoch` 重置保留 savedServers，`ServerAddressPortParser` 正确保留 host:port/path 与 IPv6 空端口回退；USERS 步骤超过 5 个用户使用可滚动 `TvLazyRow`。浅色主题：`TvScreen/TvButton/TvTextField/TvPosterCard/Home/Detail/Library/Search/SessionRestore` 统一读取 `LocalTvPalette.current`，`tvFocusable` 默认焦点边框取 `LocalTvPalette.current.focusBorder`（深色 0xFFFFFFFF / 浅色 0xFF101014）；`SearchViewModel` 的 retry/history 同词经 retryToken 强制重发；`HomeDisplayPreferences.LIBRARY_FIRST` 仅移动非占位且非空的 LATEST 行；Library 路由可携带可选 `libraryName` 避免额外 Views GET；PlayerActivity 任意键唤醒控制层且 disabled 按钮保持 onClick=null 可聚焦。
## 2. 依赖与技术栈约束

- UI 只能是 **Compose for TV**：
  - 使用 `androidx.tv:tv-material`（1.0.x，当前 1.0.1），组件来自 `androidx.tv.material3`（`Surface`、`MaterialTheme`、`Text` 等）。
  - **禁止**在 TV 界面中使用手机端的 `androidx.compose.material3.Button`、`Card` 等 Material3 组件或主题。
  - 应用统一字体为 **HarmonyOS Sans SC**（Regular/Medium/Bold 三档内置 `res/font/harmonyos_sans_sc_*.ttf`，`core/designsystem/theme/Type.kt` 的 `HarmonyOsFontFamily` 注入 `EmbyTvTypography` 全部 15 个角色及 `Theme.kt` 的 `LocalTextStyle`）；任何显式构造 `TextStyle(...)` 覆盖文字样式的位置必须带 `fontFamily = HarmonyOsFontFamily`，不得回退系统默认字体。许可声明保存在 `app/src/main/assets/licenses/HARMONYOS_SANS_LICENSE.txt` 并在设置“开源许可”弹窗列明。
  - 图标规范：非原型界面图标（首页/详情/媒体库/搜索/会话恢复错误与重试等）统一使用本地 **Lucide 线性图标**（`core/designsystem/icon/LucideIcons.kt`，24 viewport、2dp stroke、round cap/join、`fill = null`，由 `Icon(tint)` 继承主题色）；播放器控制层与菜单统一使用本地 **Phosphor Bold**（`PhosphorBoldIcons.kt`，256 viewport、实心粗线路径），两者均不得写死蓝色或引入 `material-icons-extended`/运行时网络请求。设置页侧栏线性 SVG（原 HTML 8 个，侧栏现用 7 个）+ `Chev`/`Check`、`LoginIcons.kt` 与登录页 HTML 原型手写图标、启动图标/banner 必须保持原样，禁止替换。图标来源与许可见 `docs/icon-sources.md`、`app/src/main/assets/licenses/LUCIDE_LICENSE.txt`、`PHOSPHOR_LICENSE.txt`。
  - 默认主题为中性暗色（背景 `#0F1115`），无蓝色强调色/蓝色焦点；Stage 6 设置页三态主题允许中性浅色（见 §4.3）。
- DI：Hilt（`@HiltAndroidApp`、`@AndroidEntryPoint`、`@HiltViewModel`、`@InstallIn`）。Compose 导航使用 Navigation Compose + `hilt-navigation-compose`。
- 网络：Retrofit + OkHttp + kotlinx.serialization（`Json { ignoreUnknownKeys = true }`，当前还开启 `coerceInputValues = true`、`encodeDefaults = true`，确保 Emby DeviceProfile 的默认值也显式写入 JSON）。
- 持久化：DataStore Preferences（会话元数据、稳定的随机设备 UUID 与播放器默认内核偏好；**永远不持久化密码**；`allowBackup=false`）。
- 图片：Coil 3（`coil-compose`）+ `coil-network-okhttp`，由 Hilt 单例 `OkHttpClient` 派生独立 `Dispatcher(maxRequests=4, maxRequestsPerHost=4)` 的图片客户端（复用连接池与拦截器，Emby 鉴权仅限当前服务器 origin，第三方图片主机不带 Emby 凭据），并配置有界内存缓存与磁盘缓存。
- 播放器依赖：Media3 `media3-exoplayer`、`media3-exoplayer-hls`、`media3-datasource-okhttp`、`media3-ui` 实际用于 `Media3PlayerEngine`；Media3 音频软解兜底使用 Jellyfin 维护的扩展 `org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1`（Maven Central，版本 `+1` 对齐 `androidx.media3` 1.8.0；AAR 含 `arm64-v8a`/`armeabi-v7a`/`x86`/`x86_64` 的 `libffmpegJNI.so`，项目只打包两个 ARM ABI；许可证 **GPL-3.0**，已在关于页许可列表与 `assets/licenses/JELLYFIN_MEDIA3_FFMPEG_LICENSE.txt` 披露；内置音频解码器 `flac alac pcm_mulaw pcm_alaw mp3 aac ac3 eac3 dca mlp truehd`，仅音频、视频仍走 MediaCodec）；mpv 使用 Maven Central 坐标 `dev.jdtech.mpv:libmpv:1.0.0`（AAR SHA-256 `df146592480fc8418415a06b1f1a1d6318b0088e21f52254b0e9a82b61ca8fa2`，来自 `jarnedemeulemeester/libmpv-android` v1.0.0；`minCompileSdk=36`，与本项目 compileSdk 36 一致；1.1.0 要求 compileSdk 37 故不采用；AAR 含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 且 `PT_LOAD Align=0x4000` 支持 16KB 页对齐；项目通过 `ndk.abiFilters` 仅打包 `arm64-v8a` 与 `armeabi-v7a`（裁剪模拟器用 x86/x86_64 以减小 APK）；严禁运行时下载 so）。`MpvBridge` 隔离第三方绑定，JVM 单测不加载 native so。
  - 四个 Media3 1.8.0 依赖与 `org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1` 都必须保留 `exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")`：`media3-common:1.8.0` 传递引入过时的 `kotlin-bom:1.8.0` 平台约束，与 Kotlin 2.2.21 stdlib 组合会在 Gradle 8.14.9 触发 `Corrupt serialized resolution result`，导致 `processDebugResources`/`dependencies` 失败。Kotlin stdlib 由 Kotlin 插件统一提供，排除该 BOM 不影响 Media3 功能；移除该排除前必须重新验证构建。
  - `Media3PlayerEngine.buildPlayer` 通过 `DefaultRenderersFactory.setExtensionRendererMode(EngineConfigMappers.media3ExtensionRendererMode())` 启用扩展渲染器，模式固定 `EXTENSION_RENDERER_MODE_ON`（不用 `PREFER`）：平台 MediaCodec 可用的硬解/软解与直通仍优先，仅当平台无可用解码器时由 Jellyfin FFmpeg 扩展软解音频为 PCM。不接入 `ExperimentalFfmpegVideoRenderer`；`proguard-rules.pro` 保留 `androidx.media3.decoder.ffmpeg.**` 与 native 方法。详见 `docs/jellyfin-media3-ffmpeg.md`。
- 测试依赖：JUnit 4、`kotlinx-coroutines-test`、`com.squareup.okhttp3:mockwebserver`。
- 本地 HTTP：自建 Emby 服务器常用局域网明文 HTTP，因此 manifest 开启 `usesCleartextTraffic=true`；不要在任何地方记录密码/令牌。

## 3. Android TV 清单要求

`app/src/main/AndroidManifest.xml` 必须保持：

- `android.software.leanback`：`android:required="true"`
- `android.hardware.touchscreen`：`android:required="false"`
- 启动 Activity：
  - `android:exported="true"`
  - intent-filter `MAIN` + `LEANBACK_LAUNCHER` + `LAUNCHER`（`LAUNCHER` 保证非 Leanback / 第三方 TV 桌面也能显示图标启动应用）
  - Activity 与 `<application>` 都带 `android:banner="@drawable/tv_banner"`（资源为 640×360 横版 PNG，位于 `drawable-nodpi`）
  - 横屏 `screenOrientation="landscape"`（当前阶段）
  - 无 ActionBar 暗色主题 `@style/Theme.EmbyTv`
- 权限：`INTERNET`、`ACCESS_NETWORK_STATE`。
- 自适应启动图标位于 `mipmap-anydpi-v26/`。
- 独立全屏播放 Activity：`android:name=".feature.player.PlayerActivity"`、`android:exported="false"`、`android:screenOrientation="sensorLandscape"`、`@style/Theme.EmbyTv`；播放时设置 `FLAG_KEEP_SCREEN_ON`。Intent extras 仅传 `itemId` 与可选 `mediaSourceId`，不传 token/serverUrl。

## 4. UI / 焦点 / 安全区规范（全局强制）

1. **仅支持遥控器 D-pad**：所有可点击元素必须可被 D-pad 聚焦（不能有只能触摸点击的控件）；按 OK / DPAD_CENTER / Enter 触发。
2. **统一 TV 焦点效果**（只允许通过 `core/designsystem/modifier/TvFocusable.kt` 的 `Modifier.tvFocusable(...)` 或基于它封装的组件，例如 `TvButton`）：
   - 聚焦时：缩放 **1.04f–1.06f**（实现为 `1.05f`，`TvFocusDefaults.FOCUSED_SCALE`），**2dp 纯白 `0xFFFFFFFF` 边框**，圆角形状与控件一致，带轻微阴影。
   - 未聚焦时：1.0 缩放、**无可见边框**、无阴影。
   - **任何地方都不得出现蓝色焦点边框/高亮**或默认 Material 水波纹/indication；焦点状态通过 `indication = null` 且自定义边框实现。
   - 焦点动画约 120ms；边框、背景、裁剪共享同一 `shape`。
   - **浅色主题适配例外（Stage 6 设置中心）**：允许新增中性浅色主题（背景 `#F4F5F7` / 卡片 `#FFFFFF` / 主文案 `#17191D` / 次文案 `#5A606B`，绝不蓝色）。浅色页面下 `tvFocusable` 的 `focusedBorderColor` 默认参数仍保持纯白 `0xFFFFFFFF` 不变，浅色页面/组件须显式传 `0xFF101014` 的 2dp 深灰边框（经 `LocalTvDarkTheme` CompositionLocal 自动切换或页面层显式覆盖）；深色主题永远 2dp 纯白边框。绝不白底黑字反色焦点（HTML 的 `--focus-bg` 反色样式不采用）。`LocalTvMotionEnabled=false` 时焦点动画时长为 0（立即到位），未聚焦无框规则不变。绿色 `#36C95A` 仅用于开关开启态、选中勾、在线状态点；危险操作文字用 `#FF5A52`。
3. **页面背景** `#0F1115`（`EmbyTvColors.Background` / `tv_background`）。配色只使用 `core/designsystem/theme` 的中性暗色，不引入蓝色。Stage 6 允许用户在设置页选择浅色主题（`UiThemeSetting`：深色/跟随系统/浅色，默认深色）：浅色用 `core/designsystem/theme` 的 `LocalTvPalette` 中性浅灰白 token（`#F4F5F7` 背景 / `#FFFFFF` 卡片 / `#17191D` 主文案 / `#5A606B` 次文案），默认深色时 `LocalTvPalette` 各值与 `EmbyTvColors` 常量逐字节相同；播放器内部遮罩恒定暗色。移除 HTML 原型的蓝/紫彩色环境光团（`#123a6b`、`#3a1466` 等）。
4. **每页必须有 overscan 安全区**：水平 `48.dp`、垂直 `32.dp`，统一由 `core/designsystem/TvScreen.kt` 的 `TvScreen` 提供；功能页面不得绕过它。
   - **播放器例外（Stage 5）**：视频画面允许全屏铺满（`#0F1115` 背景），overscan 安全区只作用于控制层、顶部提示、Toast 与对话框/错误页；控制层通过同一文件提供的 `TvOverscan`（48dp/32dp）叠加透明遮罩实现，错误页直接用 `TvScreen`。
5. 当前首页 `HomeScreen`（仅 `Authenticated` 时显示）：
   - 顶部显示首页标题、“已连接 {serverName} - 用户 {userName}”、可 D-pad 聚焦的“刷新”“设置”“退出登录”按钮；保留应用设置占位入口；刷新中显示“刷新中…”并禁用。
   - 使用 `androidx.tv.foundation.lazy` 的 `TvLazyColumn` + 每行 `TvLazyRow`；行顺序为继续观看（非空才显示）、接下来看（非空才显示）、最新添加 - {库名}（非空才显示）。
   - 卡片 `PosterCard` 的 2:3 海报必须用 `EmbyImageUrlBuilder.primary(maxWidth=350)` + Coil `AsyncImage`，加载中/失败显示深灰占位 + 标题首字；显示标题、副标题（剧集为“S1 E3 · 第3集”或 SeriesName）；`PlaybackPositionTicks > 0` 时底部显示细进度条（`PlaybackPositionTicks / RunTimeTicks`），只用白色/中性色、禁蓝色。
   - **首页显示偏好（Stage 6 设置中心，全部纯本地立即生效、0 网络）**：`homeLayout`（`STANDARD` 标准=原行序与卡片规格不变 / `COMPACT` 精简=行序不变、海报宽度缩小约 128→104dp、间距紧凑 / `LIBRARY_FIRST` 媒体库优先=把非空“最新添加 - {库名}”行排到继续观看/接下来看之前，非空才显示规则不变，不重发请求）；`hideWatched=true` 时本地过滤各行 `isPlayed == true` 的条目（`HomeItem.isPlayed` 来自 `UserData.Played`），过滤后变空的行整行隐藏；`showItemTitles=false` 时隐藏海报下方标题/副标题文本块（保留海报与进度条，卡片宽度与焦点框不变）。行重排/过滤由纯函数 `applyHomeDisplayPreferences(rows, layout, hideWatched)` 完成，行 key 与焦点恢复必须按稳定 `rowKey`/`itemId`，不能依赖列表下标；`HomeViewModel` 的 settings combine 必须放在网络加载 flow 的下游，`homeLayout`/`hideWatched` 变化绝不触发 `loadHome()` 或清缓存发 HTTP。
   - 卡片可 D-pad 聚焦、OK 触发 `onItemClick(itemId)` 导航至 `detail/{itemId}`；记住首页/每行最后聚焦 itemId 与索引，首次加载完成或从其他页返回首页时用 `FocusRequester` + `LaunchedEffect(loadedDataStableFlag)` 仅恢复一次，之后局部刷新不得抢回焦点。
   - `Loading`（骨架/居中加载圈 + 文字）、`Error`（错误说明 + 可聚焦“重试”按钮，仅手动点击才重试）、空内容状态齐全；首页按返回键正常退出 Activity。
   - 全部可操作项必须可被 D-pad 聚焦并可用 OK 触发，初始焦点明确；按钮文案全部来自 `strings.xml`；首页只在已登录导航图内按需请求媒体库数据。
   - 退出登录：保留 Stage 2 规则（点击后立即加进行中锁，按钮显示“退出中…”且禁用，调用 `POST /Sessions/Logout`；即使请求失败也必须继续本地清理：清空 DataStore 会话、保留设备 UUID、`TtlCache.clear()` 全清，随后回到登录步骤 A）。
6. 登录页（`feature/login`，Apple-TV 风格单页五步流）必须使用 `TvScreen` 安全区与 `#0F1115` 背景，并提供：
   - 五个步骤状态 `LoginStep`：`SERVER`（地址+端口）、`USERS`（公开用户选择）、`MANUAL`（手动输入账号）、`PASSWORD`（选中用户输密码）、`SUCCESS`（欢迎过渡页）。一次只显示一个步骤面板；品牌行（28dp Emby 菱形 logo + "Emby" 22sp）固定在顶部，页脚显示版本号。
   - `SERVER` 步骤：地址输入框（`weight(1f)`）+ 独立端口输入框（固定 160dp、数字键盘、最多 5 位数字、标签"端口"）；带协议的整段地址粘贴时自动把尾部 `:port` 拆分到端口字段（`ServerAddressPortParser.splitPortFromPastedValue`），纯键盘输入的冒号在失焦时拆分；端口字段优先、为空时回退地址内嵌端口、再回退方案默认端口（http 或未填协议 8096 / https 443）；端口非法（非 1–65535 数字）只显示错误绝不发请求。"连接"进行中显示"连接中…"但**保持可聚焦**（busy 时 `onClick=null`，不得 `enabled=false` 抢焦点）。已保存服务器列表（`SavedServerStore`，最多 8 条、最近优先）每行 64dp 高、状态点（仅本次会话成功连接显示绿色 `#36C95A`，**不得批量探测已存服务器**）、名称+地址+相对时间；点击行回填两字段并直接走连接流程。只有探测成功才写入已保存列表。
   - `connect()` 是单一串行任务：探测 `/System/Info/Public` 成功后同一流内拉取 `/Users/Public` 并进入 `USERS`；用户列表失败**不阻塞**进入 `USERS`，显示错误行 + "重试" + "手动输入账号" + "返回"。连接成功 Toast"已连接：{serverName}"。
   - `USERS` 步骤：公开用户卡片（136dp 宽、96dp 圆形头像、姓名 18sp），头像 `PrimaryImageTag` 存在时用 `EmbyImageUrlBuilder.userAvatar(maxWidth=300)` + Coil，缺失时渐变底+首字占位；卡片是单一焦点目标（`RoundedCornerShape(20.dp)`）。下方"手动输入账号"/"返回"按钮行。初始焦点按纯函数 `loginInitialFocus(step, uiState)` 决定（错误→重试按钮、空列表→手动输入、有用户→首张卡片）。
   - `HasPassword=false` 的用户点击后**直接**以空密码登录（`allowEmptyPassword=true`）；失败则进入 `PASSWORD` 步骤并显示错误。
   - `MANUAL` 步骤：账号+密码输入框、显示/隐藏密码按钮、"登录"/"返回"；手动模式禁止空密码。
   - `PASSWORD` 步骤：大头像 88dp + 姓名 22sp、密码行 + 显隐按钮、自动登录行（52dp 高，**整行是唯一焦点目标**，OK 切换本地标志 + Toast，标题 17sp + 描述 14sp，开关胶囊 48×26dp、开启 `#36C95A`）、"登录"、"忘记密码？"（Toast 1600ms"请联系服务器管理员重置密码"）。同一会话内切换目标用户时重置为开启。
   - `SUCCESS` 步骤：凭据在 `beforeAuthenticatedPublish` 回调中先行清空内存密码，显示 96dp 绿色对勾徽章 + "欢迎回来，{name}" 28sp + "正在进入首页…"，保持约 900ms（测试可注入）后由 `SessionManager` 发布 `Authenticated`；BACK 忽略。
   - 返回键逐级导航（`BackHandler`）：`PASSWORD→USERS 或 MANUAL`（按 `passwordReturnStep`）、`MANUAL→USERS`、`USERS→SERVER`、`SUCCESS` 忽略、`SERVER` 仅 Toast"已在登录首页"不退出 Activity；连接/登录进行中按 BACK 取消在途 Job 并恢复步骤 UI。
   - 密码只存在于 `LoginUiState` 内存中，成功/切步骤/返回/epoch 重置时立即清空；`loginEpoch` 变化重置回 `SERVER` 步骤并清空全部输入，同一 epoch 的配置变化保留输入。
   - 所有 TV 输入框必须基于 `TvFocusable.kt` 的统一焦点视觉：聚焦时清晰 2dp 纯白边框 + 1.05 倍缩放 + 轻微阴影，未聚焦无边框；点击/按 OK 弹系统 IME，D-pad 可在输入框与按钮间顺畅移动；错误行预留固定 22dp 高度防止布局跳动。
   - 退出登录：保留 Stage 2 规则（点击后立即加进行中锁，按钮显示"退出中…"且禁用，调用 `POST /Sessions/Logout`；即使请求失败也必须继续本地清理：清空 DataStore 会话、保留设备 UUID、`TtlCache.clear()` 全清，随后回到登录首页）。
6b. **登录页 HTML 原型视觉例外（外观 100% 还原）**——仅对 `LoginScreen`（含五个步骤、字段、按钮、用户卡、自动登录行、页内 Toast、背景）生效：
   - 舞台底色固定 `#000000` 并带暖橙（左上）/冷蓝紫（右下）/中心深蓝灰三层径向渐变环境光与上下压暗遮罩（本小节覆盖上文第 2/3 条对登录页的限制，该页允许彩色环境光背景）；登录页固定深色外观，不应用浅色主题。
   - 焦点样式按 HTML 组件分别使用：白卡黑字（`#F5F5F7`/`#101014`）反色焦点——按钮 1.06、链接 1.04、服务器行/自动登录行 1.02（均无外环）、输入框 `.14` 提亮底 + 外侧 2dp 实白环 + 1.02、用户卡整体 1.08 且仅头像带 2dp 外白环；这些页面内焦点规则替代该页默认 `tvFocusable` 的 1.05 + 2dp 白边框样式（不改全局 `tvFocusable`/`TvTextField`/`TvScreen`）。缓动统一 `cubic-bezier(0.22, 0.9, 0.26, 1)`，时长 200–340ms，`LocalTvMotionEnabled=false` 时动画时长为 0（样式不变）。
   - 内容列固定宽 500dp 垂直居中（`LoginHtmlStyle.kt` 的 `LoginHtmlMetrics`：CSS px × 0.5 = dp）；组件 42dp 输入框/按钮、43dp 服务器行、112dp/74dp 用户卡、38dp 自动登录行 + 36×19dp 开关、64dp 成功徽章、页脚 bottom 24dp 10sp。Manual 与 Password 步骤为全宽密码框，不渲染显示/隐藏密码按钮（`onTogglePasswordVisibility` 参数保留在签名中）；Password 步骤无大标题，`忘记密码？`用 `.link` 文本胶囊。
   - 页脚固定 bottom 24dp；页内 Toast 固定 top 30dp 奶白胶囊（`AnimatedVisibility`，ViewModel 1.6s 自动清空 `uiState.toast` 逻辑不变，不再调用系统 `android.widget.Toast`）。错误行固定 13dp 高占位防跳动。已存服务器行状态点仅 `saved.serverUrl == connectedThisSessionUrl` 时绿色，不批量探测、不伪造离线文案。
   - 实现集中在 `feature/login/LoginHtmlStyle.kt`（色板 token、`loginHtmlFocusCard` 焦点卡、`LoginHtmlField/Button/Link/SavedServerRow/UserCard/Avatar/AutoLoginRow/Switch/ErrorLine/Divider`）与 `LoginScreen.kt` 私有组件；焦点卡规则：调用方持有一个 `MutableInteractionSource`，`onClick != null` 用 `clickable(indication=null, role=Button)`、`onClick == null`（busy 按钮）用纯 `focusable` 保持可聚焦，绝不同时叠加；外环用 `drawBehind` 画在布局边界外侧，节点不得 `.clip`。
   - 其余规范（五步状态机、返回键、busy 取消、焦点 requester 与方向键关系、D-pad 可聚焦、无蓝色、无 ripple、安全/脱敏/网络规则、三条验收命令）保持原样。
7. **设置中心 HTML 原型视觉例外（外观 100% 还原）**——仅对 `SettingsScreen` 及其侧栏、内容行、选择弹层（sheet）、确认/日志/许可弹窗与页内 Toast 生效：
   - 舞台底色固定 `#07070A`（不随浅色主题设置变化），带 7 分区各自 tint 的三团彩色环境光（如 `#123a6b`、`#3a1466` 等）与顶部微光/上下压暗遮罩；本小节覆盖上文第 2/3 条中「绝不白底黑字反色焦点」「移除彩色环境光团」对设置页的限制，该页允许彩色环境光与白卡反色焦点。
   - 焦点视觉使用 HTML 白卡黑字反色（背景 `#F5F5F7`、主文字 `#101014`），无白色描边外框：侧栏项 scale `1.035`（选中未聚焦项 `.active` 用 `rgba(255,255,255,.1)` 底）、内容行 scale `1.014`、弹层选项 scale `1.02`，配深色柔和投影与 200–260ms `CubicBezierEasing(0.22f, 0.9f, 0.26f, 1f)` 过渡；这些规则替代该页默认 `tvFocusable` 外观（不改全局 `tvFocusable`）。开关开启绿 `#36C95A`、白底行聚焦开启绿 `#1FAE44`、聚焦对勾深绿 `#16A13A`、危险文字 `#FF5A52`（白底聚焦上 `#D92A22`）为 HTML 指定色。
   - **焦点前景/背景同步（禁止瞬切）**：所有随 `focused` 变化的前景色（侧栏文字与图标 tint、内容行标题、危险标题、行内 hint/值/箭头/开关轨道、弹层选项文字、弹窗按钮文字等）必须与 `settingsHtmlFocusCard` 背景走同一 `200ms` + `SettingsHtmlEase` 动画（统一 `htmlAnimatedColor`/同规格 `animateColorAsState`；`LocalTvMotionEnabled=false` 为 0ms），侧栏图标 alpha 也用同规格 `animateFloatAsState(200ms)`；不得在 `when { focused -> ... }` 中直接瞬切颜色，否则聚焦切换瞬间会出现白底白字/黑底黑字。
   - 页面外边距由 HTML `.layout` 自带（左右 48dp、顶部 38dp，满足安全区；内容区自带底部 60dp 内边距）；Toast 与弹层按 HTML 指定位置叠加。实现集中在 `feature/settings/` 私有组件（`SettingsHtmlComponents.kt` 等），不改动 `TvFocusable.kt`、`TvScreen.kt` 与全局主题默认值。
   - 内容列表**不使用任何不透明 `STAGE_BG` 边缘遮罩/`drawWithContent` 渐变**（会覆盖环境渐变形成硬边黑色矩形带），也**禁止** `graphicsLayer { compositingStrategy = Offscreen } + DstIn`（TV GPU 上会在弹窗开关后留下硬边深色矩形并切掉末行卡片圆角）；依靠 `TvLazyColumn` 自身裁剪与 `SettingsTopBar` 分隔，保留 `contentPadding = PaddingValues(top = 13.dp, end = 5.dp, bottom = 30.dp)`。
   - 多行组卡片在每行 `drawBehind` 中分别计算 `topRadii = if (isFirst) 15dp else 0` 与 `bottomRadii = if (isLast) 15dp else 0`（1px 内描边同步拆分 `ringTopRadii`/`ringBottomRadii`）；禁止复用同一 `radii` 导致多行组末行底部变成直角。单行组（first 且 last）四角均为 15dp。
   - 行标题优先完整显示：`SettingsActionRowBase`/`SliderRowInternal` 的标题不加 weight 先按固有宽度测量，辅助 `SettingsParamChip` 使用 `Modifier.weight(1f, fill = false)` + `maxLines=1` + `TextOverflow.Ellipsis`，空间不足时只截断参数胶囊，不挤占主标题（如“画面缩放”）；行最小高度 49dp/焦点视觉/参数文案不变。
   - 所有设置弹窗（Select sheet 与确认/日志/更新/许可弹窗）使用 `DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)` 与统一 `ConfigureSettingsDialogWindow()`：透明 `windowBackground`、清除 `FLAG_DIM_BEHIND` 且 `dimAmount=0`、decor 零 padding、`MATCH_PARENT` 布局，遮罩由 Compose 全屏 `MASK_BG` Box 绘制；关闭后无残留窗口/遮罩层。列表末行（如 `video/motion`）底部圆角保持 15dp（含 1px 内描边）。
   - 侧栏图标为本地 `ImageVector.Builder` 重建的 HTML 线性 SVG（现用 7 项，18dp、stroke 1.7、播放为实心三角），选区箭头 CHEV `M9 5l7 7-7 7`、对勾 CHECK `M4.5 12.5l5 5 10-11`；`settingsRowParam(key, isMpv)` 提供行内等宽参数胶囊、`settingsRowHintRes(key, isMpv)` 提供副说明行（文案见 `strings.xml` 的 `settings_hint_*`），全部为纯函数 UI 映射，不改 `SettingsRow` 模型。
   - 按键接线（纯 UI 层）：行/选项焦点卡用单个 `MutableInteractionSource` + `clickable(indication=null, role=Button)` 绑定 `onToggle`/`onSelect`/`onAction`/`onPick`（OK 生效），Slider 行走 `focusable` 且保留 LEFT/RIGHT→`onSliderDelta`、OK 消费；非 Slider 行 LEFT KeyUp 回侧栏、侧栏 RIGHT KeyUp 进右侧「上次聚焦行（`lastRowKeyBySection`）否则首条可聚焦行」（行 requester 注册在 `rowFocusRequesters`，未组合时用 `contentFocusTick` 重试）；4 个 `BackHandler` 优先级（关 sheet→弹窗 dismiss→非 PLAYBACK 回 PLAYBACK→PLAYBACK 退出）与弹层初始焦点（选中项）/确认弹窗焦点（取消）语义保持不变。
   - `settings.theme`（浅色主题）设置项仍正常持久化并作用于首页等其他页面，仅设置页自身固定深色以匹配 HTML。
   - 其余规范（D-pad 可聚焦与 OK 触发、禁水波纹、安全/脱敏/网络规则、三条验收命令）保持原样。

## 5. 架构与包结构

```
com.neko.tv
├── EmbyTvApplication.kt        @HiltAndroidApp + Coil SingletonImageLoader
├── MainActivity.kt             edge-to-edge + EmbyTvTheme + 根 Surface + NavHost
├── navigation/                 AppRoutes、EmbyTvNavHost
├── core/
│   ├── datastore/              AuthSession、SessionSnapshot、SessionStore、SessionSnapshotProvider、SessionPersistence
│   ├── auth/                   SessionManager、AuthState/SessionRestoreState、AuthRepository、AuthError、ServerUrlNormalizer
│   ├── common/                 MonotonicClock、FocusMemoryStore（跨页面焦点记忆）
│   ├── home/                   HomeRepository、HomeModels（LibraryView/HomeItem）、首页行缓存
│   ├── detail/                 DetailRepository、DetailModels（DetailItem/SeasonInfo/EpisodeInfo）、缓存 key
│   ├── library/                LibraryRepository、LibraryModels（GridItem/SearchFilter）、分页与搜索缓存 key
│   ├── player/                 PlayerEngineType、PlayerEngine、Media3PlayerEngine、MpvPlayerEngine、MpvBridge/MpvLibBridge、PlayerEngineFactory、PlaybackRepository、PlaybackSessionPlan、DeviceProfiles、PlaybackStreamResolver、MpvTrackMapper、SeekDebouncer、ProgressReporter、PlayerPreferences、PlaybackController
│   ├── network/                EmbyApi、拦截器、DTO、URL 构建、日志脱敏、NetworkRequestLimiter（Semaphore(4)）、Hilt NetworkModule
│   │   └── cache/              TtlCache、EmbyCacheTtls
│   └── designsystem/           TvLayoutDefaults、theme/、TvScreen、TvButton、TvTextField、TvPosterCard、TvFocusable
└── feature/
    ├── home/                   HomeViewModel + HomeUiState + HomeScreen/HomeRoute（含海报卡片与焦点恢复；媒体库海报行/继续观看/接下来看）
    ├── login/                  LoginViewModel + LoginUiState + LoginScreen/LoginRoute（两步登录流程）
    ├── detail/                 DetailViewModel + DetailUiState + DetailScreen/DetailRoute（电影/剧集/单集）
    ├── library/                LibraryViewModel + LibraryUiState + LibraryScreen/LibraryRoute（StartIndex 分页网格）
    ├── search/                 SearchViewModel + SearchUiState + SearchScreen/SearchRoute（500ms 防抖 + 类型筛选）
    ├── splash/                 SplashViewModel + SplashUiState + SplashScreen/SplashRoute（冷启动启动页：六态 + 屏幕状态面板）
    ├── player/                 PlayerActivity + PlayerViewModel + PlayerUiState + PlayerScreen（全屏控制层）
    └── settings/               SettingsScreen 占位
```

- **Composable 中禁止直接调用网络**。页面只消费 ViewModel / 全局 SessionManager 暴露的不可变 `StateFlow<UiState>`（`collectAsStateWithLifecycle()`），事件以方法调用交给 ViewModel；数据加载、缓存、请求去重全部在 ViewModel / SessionManager / repository / 数据层。
- `SessionManager` 位于 `core/auth`，是全局登录状态唯一来源；`MainActivity` 根层只根据 `SessionManager.restoreState` + `authState` 选择“恢复中 / 恢复失败重试 / 登录流程 / 已登录导航图”，页面不自行重复校验。
- `core` 不依赖 `feature`；功能包之间不直接互相依赖（导航由 `navigation` 层拼装回调）。
- 单例（OkHttp/Retrofit/EmbyApi/ImageLoader）只创建一次；服务器地址、令牌等运行时变化必须通过动态读取会话快照生效，**不得**为了切换服务器或登录/登出而重建 Hilt 单例。

## 6. Emby 会话、认证头与网络约束

### 6.1 认证头

- Authorization 头的**精确格式**：

  ```
  MediaBrowser Client="EmbyTV", Device="AndroidTV", DeviceId="<persisted random UUID>", Version="0.1.0"
  ```

  登录后（有 access token）追加：

  ```
  , Token="<accessToken>"
  ```

  即完整形式：`MediaBrowser Client="EmbyTV", Device="AndroidTV", DeviceId="<uuid>", Version="0.1.0", Token="<accessToken>"`。
- 同时发送 `X-Emby-Token: <accessToken>`（仅在已登录且 token 非空时；登出后必须移除，不能残留旧头）；移除遗留的 `X-Emby-Authorization` 头。
- `Authorizaton`/token 的生成集中在 `EmbyAuthorization`，请求头注入在 `EmbyAuthInterceptor`。
- `EmbyAuthInterceptor` 在存在会话快照时必须校验请求 origin（scheme/host/port）与 `session.serverUrl` 完全一致才附加 `Authorization` 与 `X-Emby-Token`；任何第三方主机（例如 Coil 通过共享拦截器加载的 TMDB 图片）一律不携带 Emby 凭据与客户端身份。登录前（无 session）仅发送不含 Token 的基础 `Authorization` 头。
- `DeviceId` 是由应用生成并持久化到 DataStore 的随机 UUID：
  - 生成一次后跨登录/登出保留（`clearSession` 清除 serverUrl/serverName/serverId/sessionId/userId/userName/accessToken，不清 `device_id`）。
  - 首次安装/首次请求时生成，不能使用 `ANDROID_ID` 或硬件标识。
  - 当前实现：`SessionStore.getOrCreateDeviceId()` 在 `SessionSnapshotProvider` 接口中，由 `EmbyAuthInterceptor` 在缺失时仅调用一次；多线程安全由 `Mutex` 保护。

### 6.2 会话快照（同步读取，动态生效）

- `SessionStore` 是 DataStore 的唯一入口，同时维护内存 `StateFlow<SessionSnapshot>` / `SessionSnapshot(session, deviceId)`：
  - `currentSnapshot()` 同步返回当前 token、serverUrl、userId、deviceId；供拦截器等非 suspend 调用方使用。
  - **拦截器不得每个请求用 `runBlocking { dataStore...first() }` 读盘**；已完成一次预热后每请求只读内存快照（首启仅首次可能同步等待 DataStore 加载一次）。
  - `saveSession()` / `clearSession()` 必须在返回前把新快照发布到 StateFlow，保证下一个 OkHttp 请求立即看到新服务器/新 token 或已登出。
  - 网络层通过 `SessionSnapshotProvider` 接口依赖快照，便于单元测试替换。
- 当前网络设计：
  - Retrofit baseUrl 固定为占位 `http://emby.invalid/`。
  - `EmbyBaseUrlInterceptor` 只重写 host 为 `emby.invalid` 的请求：用快照中的 `serverUrl` 替换 scheme/host/port，并拼接服务器可能带有的 base path（如 `/emby`）；保留请求路径与查询参数。
  - 带绝对 `@Url` 的登录前公共接口请求不经过重写（原样发送）。
  - 快照没有有效 `serverUrl` 而请求命中占位 host 时抛 `IOException`。
  - Coil 图片请求使用 `NetworkModule.buildImageHttpClient(okHttpClient)` 派生的独立 Dispatcher 客户端；不再安装阻塞式图片并发拦截器。
- 超时：`NetworkTimeouts` 可配置；默认 **connect 10s、read 20s、write 20s**，在 `NetworkModule.provideOkHttpClient` 中应用到共享 `OkHttpClient`。后续设置页可替换 Hilt 提供的 `NetworkTimeouts`，无需改拦截器/客户端构造代码。

### 6.3 日志与敏感信息

- **日志绝不能打印完整密码、access token、Authorization 头、X-Emby-Token 或请求/响应体**。
- **禁止把 token 放在明文 URL 查询参数中**发请求。
- 诊断日志与日志导出（`core/logging/`）：
  - `DiagnosticLog` 维护有界线程安全内存环形缓冲（默认 1200 条，单条最长 2000 字符，溢出丢弃最旧并记录 `droppedCount`）。所有构建都会写入缓冲以支持用户显式“导出日志”，但 logcat 输出仅 `BuildConfig.DEBUG` 生效（release 不写 logcat）。
  - 写入时先经 `LogRedactor.sanitizeText` 脱敏并折叠换行；Throwable 只保留类名，不保存 message/stacktrace（可能含 URL/凭据）。
  - `LogRedactor.sanitizeText` 在写入与导出时各执行一次（纵深防御）：脱敏 `Authorization`/`X-Emby-Token`/`X-Emby-Authorization`/`Proxy-Authorization` 头、Emby `Token="..."`、JSON `pw/password/token/access_token` 字段、`token=/pw=/api_key=/...` 键值参数（含带引号形式）与 URL user-info。
  - 导出仅由用户在设置页显式触发：`DiagnosticLogFormatter` 生成带应用版本、Android 版本/API、设备型号、脱敏 DeviceId（前 4 位…后 4 位，短值统一 `****`）、脱敏 serverUrl（仅保留 `scheme://<redacted-host>[:非默认端口]`）、条目数/丢弃数的 UTF-8 文本文件（`embytv-log-<时间戳>.txt`）。Android 10+ 通过 MediaStore 写入公共 `Download/EmbyTV/`（无需存储权限）；Android 8/9 写入应用专属外部 Downloads 目录。
  - **崩溃自动保存日志**：`EmbyTvApplication.onCreate` 在 Hilt 注入完成后立即通过 `AndroidCrashLogging.install` 安装 `CrashUncaughtExceptionHandler`（`CrashLogSaver.install` 幂等，仅包装一次当前默认 handler，不替换 Android 原有崩溃流程，保存失败绝不影响原崩溃）。崩溃时同步写入用户可访问目录 `Download/EmbyTV/embytv-crash-<时间戳>.txt`（Android 10+ 经 MediaStore 写入公共 Downloads，`MediaStoreCrashLogStore`，无存储权限；Android 8/9 写入应用专属外部 Downloads 的 `crash_logs/` 目录；写入失败时回退应用私有 `files/crash_logs/`，`FallbackCrashLogSink`；最多保留最近 5 份，`FileOutputStream` + `fd.sync()`），内容包括应用版本、Android 版本/API、设备型号、脱敏 DeviceId（仅用不阻塞的 `SessionSnapshotProvider.peekSnapshot()`，崩溃路径绝不等 DataStore）、脱敏 serverUrl、线程名、`throwable.stackTraceToString()` 的逐行脱敏栈（单行 ≤400 字符、最多 160 行）以及 `DiagnosticLog.snapshot()`；栈与日志再次经 `LogRedactor.sanitizeText` 脱敏，禁止出现 token/密码/Authorization。用户显式“导出日志”时 `AndroidLogExporter` 通过 `appendLatestCrashLog` 在导出文件末尾追加 `---- Last Crash (<文件名>) ----` 段（再次脱敏），无崩溃日志时输出保持不变。
- 网络日志拦截器 `EmbyNetworkLoggingInterceptor`：
  - 只记录：HTTP 方法、脱敏后的 URL（`LogRedactor.redactUrl`）、响应码/`IO_FAILURE`、异常类名、耗时（ms）；绝不记录请求/响应头或 body。记录进入 `DiagnosticLog` 缓冲（debug 同时镜像 logcat，release 不写 logcat）。
  - URL 脱敏由 `LogRedactor.redactUrl` 完成：对 `token`、`api_key`、`apikey`、`access_token`、`password`、`pw`、`X-Emby-Token` 等敏感查询参数值替换为 `REDACTED`，保留 `tag`、`maxWidth` 等无害参数。
  - `LogRedactor.maskSecret`：长秘密仅暴露前 4 位并加 `****`，短秘密统一 `****`，空值 `<empty>`。
- 认证/会话生命周期、播放起播/切内核/切轨/本地版本切换/本地画质重建/切集/错误/进度上报失败、设置缓存清理与日志导出等关键事件通过 `DiagnosticLog` 记录，日志中不得出现 token、密码、完整 Authorization 头或请求体。
- 新增日志必须沿用脱敏规则，不得绕过。

### 6.4 API 骨架与错误约定

- `EmbyApi` Stage 2 接口：
  - `GET @Url` `getPublicSystemInfo(url)`：连接服务器探测 `/System/Info/Public`，无需 token；成功结果按规范化服务器 URL 写入 `TtlCache`，TTL 120 秒（`EmbyCacheTtls.SYSTEM_INFO_MILLIS`）；失败不缓存。
  - `POST @Url` `authenticateByName(url, LoginRequestDto(Username, Pw))`：登录 `/Users/AuthenticateByName`，JSON body 精确字段 `Username`、`Pw`；解析 `AccessToken`、`User.Id`、`User.Name`、`ServerId`、`SessionId`。
  - `GET Users/{userId}` `getUserInfo()`：已登录冷启动验证 token；相对路径，经 `EmbyBaseUrlInterceptor` + `EmbyAuthInterceptor` 使用已保存会话。
  - `POST Sessions/Logout` `logout()`：登出；相对路径，携带当前 token。
  - `GET System/Info` `getSystemInfo()`：保留供后续使用，Stage 2 不调用。
  - Stage 3 首页接口（均为登录后相对路径，经 `EmbyBaseUrlInterceptor` + `EmbyAuthInterceptor`，统一由 `NetworkRequestLimiter` 的 `Semaphore(4)` 包裹）：
    - `GET Users/{userId}/Views`：顶层媒体库列表（TTL 120s，key `home:views:{userId}`）。
    - `GET Users/{userId}/Items/Resume?Recursive=true&Fields=PrimaryImageAspectRatio,Overview,RunTimeTicks&ImageTypeLimit=1&EnableImageTypes=Primary,Backdrop&MediaTypes=Video&Limit=20`（TTL 60s，key `home:resume:{userId}`）。
    - `GET Shows/NextUp?userId={userId}&Limit=20&Fields=Overview,RunTimeTicks`（TTL 60s，key `home:nextup:{userId}`）。
    - `GET Users/{userId}/Items?ParentId={libraryId}&SortBy=DateCreated&SortOrder=Descending&Recursive=true&IncludeItemTypes=Movie,Series&Limit=16&Fields=PrimaryImageAspectRatio`（TTL 60s，key `home:latest:{userId}:{libraryId}`）。
    - 进度取 `UserData.PlaybackPositionTicks / RunTimeTicks`；POST/失败不缓存，失败也绝不自动重试。
- DTO 使用 `@Serializable`，未知字段必须被忽略（`ignoreUnknownKeys = true`）。
- 错误分类：`InvalidServerUrl`、`Unreachable`（连接失败/未知主机/SSL 等，中文“地址不可达”）、`NotEmbyServer`（HTTP 404/非 JSON/缺少 Emby 公共信息字段，中文“非 Emby 服务”）、`Timeout`（连接/读取超时，中文“连接超时”）、`InvalidCredentials`、`ServerError`、`InvalidResponse`。错误不得泄露密码/token。
- 共享 `OkHttpClient` 设置 `retryOnConnectionFailure(false)`：禁用 OkHttp 传输层隐式重发，确保登录/登出 POST 永不自动重试；Stage 2 的公开信息探测与冷启动校验失败也一律由用户手动重试。
- 后续新增接口时：
  - 登录前/探测接口使用绝对 `@Url`；登录后接口使用相对路径。
  - 只对 **幂等 GET** 做自动重试，且最多 2 次，间隔 1s / 3s；**不得**无界 `while(true)`。
  - 401 / 403 / 404 / 400 **绝不自动重试**。
  - **POST（登录、上报播放进度等）绝不自动重试**。
  - WebSocket 重连仅在应用处于前台时进行，指数退避 **5s → 10s → 30s → 60s**（封顶 60s）。

### 6.5 网络稳定性修复（Stage 6 收尾，强制，覆盖上文旧表述）

- **传输层按方法分流**：Retrofit 使用按 HTTP 方法分发的 `Call.Factory`。只读客户端 `retryOnConnectionFailure(true)` 服务所有 GET（Emby API、公共探测、Coil 图片、Media3 播放），允许 OkHttp 路由回退（IPv6→IPv4）与陈旧连接恢复；变更客户端 `retryOnConnectionFailure(false)` 只服务 POST/DELETE（登录、登出、PlayedItems、PlaybackInfo、Sessions/Playing* 等）。两客户端共用同一组拦截器与连接池；不做应用层自动重试（GET 失败由用户手动重试），403/404/400 不重试，POST/DELETE 永不重试。
- **TLS 证书错误独立分类**：`TransportErrorClassifier` 将 `SSLHandshakeException`（cause 为 `CertificateException`）与 `SSLPeerUnverifiedException` 归为 `TlsCertificate`；`AuthError/HomeLoadError/DetailLoadError/LibraryLoadError` 增加该类别，登录/冷启动/首页/详情/媒体库/搜索/设置连接测试显示独立中文“服务器证书不受信任”文案；不默认信任用户 CA、不绕过证书校验。
- **运行中 401 统一失效**：`EmbyUnauthorizedInterceptor` 仅对实际携带 Emby token 且返回 401 的认证请求发出 `SessionExpiryEvents`（不含日志/URL）。`SessionManager` 仅当当前为 `Authenticated` 且当前快照 token 与事件 token 一致时幂等清理：清会话、`TtlCache.clear()`、`activeServerUrl=null`、`loginEpoch+1`、回 `Unauthenticated`；登录 401 仍映射 `InvalidCredentials`；并发 401 只清理一次；旧 token 的迟到 401 不影响新会话。
- **登出健壮性**：`SessionManager.loggingOut` 必须在 `finally` 复位；`POST Sessions/Logout` 整体 3 秒超时，超时/取消仍执行 `NonCancellable` 本地清理；再次登出可正常执行。
- **外部增强请求隔离**：`NetworkRequestLimiter(4)` 仅服务 Emby 核心请求；TMDB/MDBList 使用 `ExternalRequestLimiter`（2 许可）与独立 `TtlCache`；外部 Retrofit connect 5s/read 10s/write 10s；MDBList 仅在明确 404/无结果时回退 TMDB 端点。OpenSubtitles 也经 `ExternalRequestLimiter`，请求改为 `enqueue()` + `suspendCancellableCoroutine`，取消时取消 Call 并删除 `.part`，保留同源/逐跳重定向剥离 `Api-Key` 校验。
- **媒体流超时**：路径匹配不区分大小写；Media3 使用独立播放 `OkHttpClient`（读超时 120s，继承只读客户端拦截器与连接池），覆盖小写 `/videos/` 与站外 strm。
- **播放上报总超时**：`reportPlaying`/`reportProgress` 每次尝试整体 8 秒超时（包含取许可、连接、读写），`reportStopped` 仍 3 秒；超时静默丢弃、不重试、不阻塞下一轮。
- **外部数据源脱敏日志**：TMDB/MDBList/OpenSubtitles 的日志只记录标签、方法、host、状态码/异常类名、耗时；绝不记录完整 URL、查询串、Key、请求头、请求/响应体或异常 message。
- **设置页网络状态**：连接测试延迟从取得许可后开始计时；在线状态需同时具备 `NET_CAPABILITY_INTERNET` 与 `NET_CAPABILITY_VALIDATED`，区分“已连接（无互联网）”，仅展示不阻断请求。
- **竞态/取消细节**：`EmbyAuthInterceptor` origin 缓存使用单一不可变快照；`clearWatchHistory` 的 DELETE 循环不得吞掉 `CancellationException`。

### 6.6 禁止服务器转码与本地杜比/兼容播放（Stage 6 收尾，强制，覆盖旧表述）

- **从不请求服务器转码**：`PlaybackInfo` 请求恒定 `EnableDirectPlay=true`、`EnableDirectStream=true`、`EnableTranscoding=false`、`MaxStreamingBitrate=1000000000`；`DeviceProfiles.forEngine` 对 Media3/mpv 统一输出最大化 DirectPlay 列表（容器含 `avi` 等，视频含 `hevc/av1/mpeg4/mpeg2video` 等，音频含 `ac3/eac3/dts/truehd/pcm` 等，字幕 `srt,vtt,sub,ass,ssa,txt` 全部 External），`TranscodingProfiles` 恒为空；`enableDirectPlay=false` 参数与 `preferDirectPlay / playbackQuality / wifiOnlyHighDef` 不再影响请求（设置页已移除对应行，保留存储字段仅兼容旧数据）。
- **响应永不使用转码**：`PlaybackStreamResolver.resolve` 忽略 `PlayMethod=Transcode` 与 `TranscodingUrl`，始终用 `DirectStreamUrl` 或本地拼 `/Videos/{itemId}/stream.{container}?Static=true&MediaSourceId=…&PlaySessionId=…`；`PlaybackSessionPlan.isDirectPlay` 恒为 `true`、`transcodingUrl` 恒为 `null`、`playMethod` 恒为 `DirectPlay`；`ErrorCode`/无 `MediaSources` 直接抛 `PlaybackInfo returned no media sources` 进入 `NO_MEDIA_SOURCE` 错误页。删除 `resolveTranscodeUrl`/HLS `master.m3u8` 路径。
- **控制器无转码分支**：删除 `startTranscodeTrackReload` 与 `selectAudioTrack/selectSubtitleTrack` 的转码重载分支；音轨/字幕切换（含 Media3 外挂字幕）永远是本地引擎选轨，0 新增 `PlaybackInfo`。进度上报 `PlayMethod` 恒为 `DirectPlay`。
- **本地兼容播放阶梯（允许本地解码/色调映射/降混，不做本地视频重编码）**：
  - mpv 开启直通时 `audio-spdif=ac3,eac3,dts,dts-hd,truehd`（`EngineConfigMappers.mpvAudioSpdif`）；直通失败由 mpv 本地退回 PCM；`AUDIO_OUTPUT` 错误时控制器以同 plan/位置本地重建 mpv 一次为立体声 PCM（`audioOutputChannels=STEREO`、`mpvAudioPassthrough=false`，仅内存 settingsCache，不落盘、不额外 `PlaybackInfo/Playing/Stopped`），再次失败进入 `MPV_AUDIO_OUTPUT` 错误页。
  - Media3 启用 Jellyfin FFmpeg 音频解码扩展（`EXTENSION_RENDERER_MODE_ON`，仅音频）：MediaCodec 无可用解码器时本地解码 AC3/EAC3/DTS/DTS-HD/TrueHD/FLAC/ALAC/AAC/MP3/PCM 为 PCM，不覆盖正常硬解与直通、不新增网络请求。
  - Media3 失败沿用 AUTO 内核一次本地切 mpv 兜底；显式内核失败进入错误页（重试/切换内核），绝不回退服务器转码。
  - mpv 固定 `gpu-next` 承担 HDR/HLG 本地色调映射；杜比视界直放不保证所有设备可正确显示，不做服务端转码/本地视频重编码。
- **真实杜比/动态范围展示**：`DolbyFormats` 纯函数从 Emby `VideoRangeType/VideoRange/ColorTransfer` 识别 `DOLBY_VISION/HDR10/HDR10_PLUS/HLG/SDR`，仅当 `Profile/ChannelLayout` 明确含 Atmos 时标记 Atmos（不从 codec 猜测）；`PlaybackSessionPlan` 末尾携带 `videoRangeType/videoRange/colorTransfer/videoProfile/videoBitDepth/audioProfile/audioChannels/audioChannelLayout`；`PlayerEngineState/PlayerSessionState/PlayerUiState` 末尾追加 `videoDynamicRange/audioChannels` 及 `source*` 字段（仅真实值，未知为 null）；播放信息浮层追加真实字段行 `动态范围`（引擎真实值优先，否则片源元数据标注“（片源）”）、`音频规格`、`音频声道`、`音频直通`，不新增顶部 Atmos/DV 徽章。`shouldShowDolbyVisionHint` 仅在 Media3 + 片源为 DV + 引擎未上报 DV 时显示顶部小字提示“可切换为 mpv 本地处理（不会请求服务器转码）”。

## 7. 图片 URL 与 Coil 缓存

- `EmbyImageUrlBuilder` 是唯一构造 Emby 图片 URL 的入口，**禁止不带宽度加载原图**（`maxWidth` 必须 > 0）：
  - 主图/海报：`/Items/{id}/Images/Primary?tag={imageTags.Primary}&maxWidth={w}`，默认 `maxWidth = 350`。
  - 背景图：`/Items/{id}/Images/Backdrop/0?tag={tag}&maxWidth={w}`，默认 `maxWidth = 1280`。
  - 用户头像（登录页公开用户）：`/Users/{userId}/Images/Primary?tag={tag}&maxWidth={w}`，默认 `maxWidth = 300`（`userAvatar(serverUrl, userId, imageTag?, maxWidth)`）。
  - `tag` 缺失、为 null 或空白时**省略整个 `tag` 参数**；有 tag 时查询参数顺序为 `tag` 在前、`maxWidth` 在后。
  - 正确保留 `serverUrl` 的 base path（如 `https://host/emby`）并做 URL 编码；非法 URL / 空 itemId（或空 userId）/ 非正宽度抛 `IllegalArgumentException`。
- Coil `ImageLoader` 在 `NetworkModule.provideImageLoader` 中配置：
  - `OkHttpNetworkFetcherFactory(callFactory = buildImageHttpClient(okHttpClient))`：从单例 `OkHttpClient` 派生图片客户端，共享连接池与拦截器（Emby 图片主机仍自动带鉴权头，第三方图片主机不带凭据），并用独立 `Dispatcher(maxRequests=4, maxRequestsPerHost=4)` 限流，**禁止**在 OkHttp 拦截器内 `runBlocking` 等待协程信号量。`NetworkModule.MAX_CONCURRENT_IMAGE_REQUESTS = 4`。
  - 内存缓存 `MemoryCache.Builder().maxSizePercent(context, 0.15f)`（可用内存约 15%）。
  - 磁盘缓存 `DiskCache` 位于 `context.filesDir/emby_image_cache`（重启/系统清 cache 后仍保留），`maxSizeBytes = 256 MiB`（`NetworkModule.IMAGE_DISK_CACHE_BYTES`）。
  - **24 小时图片新鲜度（跨重启）**：`ImageCacheFreshnessIndex` 在 `filesDir/external_cache/image_freshness_v1.json` 持久化 `sha256(imageUrl) → fetchedAtEpochMs`（最多 5000 条 LRU、合并原子落盘、仅存哈希不存 URL/Key）；Coil `ImageCacheFreshnessInterceptor`（经 `components { add(...) }` 注册）对未过期 URL 走正常缓存（读取不续期，`now - fetchedAt < 24h`），对已过期 URL 将该请求设为 `memoryCachePolicy/diskCachePolicy = WRITE_ONLY` 强制走网络，成功后覆盖磁盘缓存并重置 24h，失败不更新时间戳；首次无时间戳记录按首次加载处理并在成功后记录。`clearImageCache`（`ImageCacheCleaner.clearAll`）同时清 Coil memory/disk 与时间戳索引；`clearMemory`（退出登录）只清内存；保存/清除 TMDB/MDBList Key 只清元数据缓存、不清图片缓存。
  - `crossfade(true)`。
- `EmbyTvApplication` 在 `onCreate` 中把 Hilt 注入的 `ImageLoader` 通过 `SingletonImageLoader.setSafe { imageLoader }` 注册为 Coil 进程单例。

## 8. 缓存（TtlCache）与服务器减负规则

### 8.1 `TtlCache<K : Any, V : Any>`（`core/network/cache/TtlCache.kt`）

- 线程安全（内部锁保护所有操作）；有界容量，默认上限 **100** 条，超限时按 LRU 淘汰（`LinkedHashMap(accessOrder = true)`）。
- `put(key, value, ttlMillis)`：`ttlMillis` 必须 > 0；覆盖旧值并重置 TTL；写入前清理过期条目，超容量再按 LRU 淘汰。
- `get(key)`：条目在 `now >= expiresAt` 时视为过期并移除；读取不延长 TTL；过期条目当作不存在。
- `invalidate(key)`：精确移除单个 key，返回是否存在。
- `invalidateByPrefix(prefix, keySelector)`：只移除字符串表示以 `prefix` 为前缀的 key，其他 key 原样保留；返回移除数量。默认 `keySelector = { it.toString() }`，非 String key 必须传入与写入 key 约定一致的 selector。前缀应带分隔符（如 `home:resume:`）以保证精确。
- 其他 API：`removeExpired()`、`clear()`、`size`；时钟可注入（`clock: () -> Long`，默认 `System.nanoTime() / 1_000_000L`）以便确定性测试。
- 单测 `TtlCacheTest` 覆盖：TTL 边界与过期、读取不续期、覆盖重置 TTL、LRU 容量淘汰、先清理过期再淘汰、精确单 key 失效、前缀失效不误伤同前缀族（`item:detail:` 不影响 `item:details:`）及无关 key、自定义 selector、`removeExpired`、`clear`、默认容量 100、非法参数、并发读写不超容量。

### 8.2 标准 TTL（`EmbyCacheTtls`）

| 数据 | 常量 | TTL |
|---|---|---|
| 首页行（继续观看 Resume / 接下来 NextUp / 最新 Latest） | `HOME_ROWS_SECONDS` / `HOME_ROWS_MILLIS` | 60s |
| 媒体库 Views（顶层库列表） | `LIBRARY_VIEWS_SECONDS` / `LIBRARY_VIEWS_MILLIS` | 120s |
| 详情 / 季列表 / 集列表 | `DETAIL_SECONDS` / `DETAIL_MILLIS` | 60s |
| 任意分页列表的第一页 | `FIRST_PAGE_SECONDS` / `FIRST_PAGE_MILLIS` | 30s |
| `/System/Info` | `SYSTEM_INFO_SECONDS` / `SYSTEM_INFO_MILLIS` | 120s |

### 8.3 缓存展示与刷新规则（后续业务阶段必须遵守）

- 屏幕恢复（resume）、从详情页返回首页、应用回到前台时：若缓存条目**未过期**，直接展示缓存内容，**不得**自动重新请求；`LaunchedEffect` 只能因稳定 key 变化或显式刷新触发。
- 仅在**用户手动刷新**或**缓存过期**时才重新拉取。
- 成功的写操作（例如标记已看/收藏/更新播放进度等）返回后：
  - 立即更新本地 `StateFlow` 中的对应数据以反映变化；
  - 仅按 key / 前缀**精确失效相关缓存条目**（如更新的单条 item、对应首页行），**禁止**为了省事清空全部缓存或重新加载所有首页行。

### 8.4 Stage 3 首页缓存与刷新（强制）

- 首页数据统一存单例 `TtlCache<String, Any>`，key 与 TTL：
  - `home:views:{userId}`（120s）
  - `home:resume:{userId}`（60s）
  - `home:nextup:{userId}`（60s）
  - `home:latest:{userId}:{libraryId}`（60s）
- 每次 `loadHome()` 先读 `TtlCache`；缓存命中直接展示，不重发请求。连续触发 `loadHome()`（加载中或 TTL 内）只允许一轮请求；缓存过期仅在 `loadHome()` 被调用时自然重拉缺失条目。
- `refresh()`：先检查 in-flight 锁与 3 秒冷却（可注入单调时钟），冷却内或刷新中重复点击直接忽略；接受后仅按精确 key/前缀清除该用户的 `home:` 缓存（不清无关详情等缓存），再重新加载首页。
- 缓存只写成功结果（含空列表），失败不缓存、不自动重试；401/403/404/400 绝不自动重试。刷新失败时若已有内容则保留旧行内容并显示小提示，不抢焦点。

## 9. 并发限制与懒加载

- 全局网络请求并发上限 **4**：通过 `kotlinx.coroutines.sync.Semaphore(4)`（或等价受限调度器）包裹实际网络调用；所有 repository/网络请求都必须经过该限制。
- 媒体库行、列表、扩展信息采用**懒加载**：仅当用户导航到可见区域/进入对应页面时再加载，不预取全部库或全部行。
- 首页首屏只并行加载 `resume`、`nextup` 与前 5 个顶层媒体库的 Latest Items；第 6 个及以后的库不得在首屏一次性发出，只有对应占位行/行即将进入屏幕可视区域时才触发加载（同 key 60s TTL）；单库失败只隐藏该行或显示小提示，不影响其他行。
- 首页可并行加载的多请求（Resume/NextUp/前 5 个库 Latest）同样在 `Semaphore(4)` 内调度，不能一次性无界并发。

## 10. 分页规则（防重复请求与空页穿透）

- 翻页请求以 `(列表标识, StartIndex, Limit)` 去重：
  - 正在加载中时忽略重复 `StartIndex`；
  - 已加载过的 `StartIndex` 不得再次请求（不能并发发起同一页）。
- 停止条件（任一满足立刻停止，置 `canLoadMore = false` / `nextKey = null`）：
  - 返回列表为空；
  - 返回条目数 < `Limit`；
  - 已加载条目数 >= `TotalRecordCount`。
- 到达停止条件后**绝不再请求下一页**，包括不能继续请求一个必然为空的页。
- 所有分页状态（loaded indices、in-flight 集合、canLoadMore/nextKey）由 ViewModel 内部串行化保护（如 `Mutex` / 单线程状态更新），避免 D-pad 连按/滚动触发的并发重复页请求。

## 11. Coroutines、Compose 与搜索规则

- `LaunchedEffect` / `collectAsStateWithLifecycle` / `flatMapLatest` 等只传**稳定原始值 key**（`userId`、`libraryId`、`itemId`、`searchQuery` 字符串等）；**禁止**把 lambda、每次重组新建的 data class、整个 Session 对象当 key。
- 新的加载开始前取消前一个 `Job`（`flatMapLatest` 或手动 `job?.cancel()`）；过期结果不得覆盖新结果。
- 点击触发的网络调用（刷新、重试、翻页、收藏等）必须有 in-flight / loading 锁，重复按 OK 不得重复发请求。
- 搜索：
  - 输入 `searchQuery` 经 **500ms debounce**；
  - 再 `flatMapLatest` 发起请求并 `distinctUntilChanged()`；
  - **trim 后为空字符串时不得发起任何请求**。
- ViewModel 协程使用 `viewModelScope`（或 `SupervisorJob` 作用域），禁止 `GlobalScope`。

## 12. 重试与 WebSocket（再强调）

- 无界重试循环一律禁止（`while(true)` 不带 `isActive`/上限均不可接受）。
- 仅幂等 GET 自动重试，最多 2 次，延迟 1s、3s；400/401/403/404 不重试；POST 不自动重试。
- WebSocket 仅前台重连，指数 5s → 10s → 30s → 60s，后台/离开页面必须取消。

## 13. 播放器与播放保护规则（Stage 5 强制）

- 双内核架构：`core/player` 定义内核无关 `PlayerEngine` 接口与 `PlayerEngineType(MEDIA3, MPV)`；UI 只调用 `PlaybackController`/`PlayerViewModel`，不直接调用 ExoPlayer 或 MPVLib。
  - 默认内核 `MEDIA3`，由 `PlayerPreferences`（DataStore）持久化，可切 `MPV`。
  - 手动切内核：取消旧 prepare 任务，复用当前 `PlaybackSessionPlan` 与 `PlaySessionId`（0 次新增 `PlaybackInfo`、0 次重复 `Playing`），保存 `positionMs` 与播放/暂停状态 → 释放旧引擎并清空其回调 → 创建/绑定新引擎并从该位置恢复；切换互斥锁防连点双发音；切换期间屏蔽 seek。
  - `MpvBridge` 隔离第三方绑定，`MpvPlayerEngine` 严格按 create/init → 设置 option → init 后监听事件/property → attach surface → `loadfile <url> replace [start=...]`；`surfaceDestroyed` 先暂停并 detach surface；`release()` 幂等同且释放后不再触碰 bridge/UI，未 init 也销毁原生 handle。
  - **mpv 线程/状态机（强制）**：所有 bridge 调用与引擎可变状态在单一串行 Executor；mpv 事件/属性/日志回调只投递到该执行器；`loadGeneration` 单调递增，旧代次 START_FILE/FILE_LOADED/PLAYBACK_RESTART/END_FILE/属性一律忽略；END_FILE 同步读取 `eof-reached` 判定 EOF 或错误（不依赖缓存/`suppressEndFileError`）；加载 15s 无 FILE_LOADED 或 vo 10s 未配置（视频文件）必须 emit 明确错误，不得无限缓冲；释放后无回调。`prepare` 先 `pause=1` 不预写 `isPlaying`，`play()/pause()` 以 mpv `pause` 属性为准；Controller 在 prepare 后按 `wasPlaying` 调 `play()` 或 `pause()`（暂停中切内核/重载保持暂停）。
  - **mpv 鉴权（强制）**：`MpvHeaderFormatter` 以 mpv string-list 编码多 header（反斜杠/逗号转义、CR/LF 折叠，不再 CRLF 拼接）；首次 init 前 `setOptionString("http-header-fields")`，每次 re-prepare 在 loadfile 前用 `options/http-header-fields` 运行时属性刷新最新 session snapshot；失败必须报 `AUTH_HEADERS` 不得静默继续；`DiagnosticLog` 只记 AUTH 头设置成功/失败布尔，不记值；token 绝不进 URL、日志、Toast 或异常 message；外挂字幕 `sub-add <URL>`；ass/ssa 在 mpv 可渲染，Media3 本阶段不支持并跳过。
  - **mpv 视频输出固定 `gpu-next`（强制）**：`MpvVideoOutputMode` 仅 `GPU_NEXT`，旧值 `gpu`/空/未知经 `fromPreference` 回落 `GPU_NEXT`；`AppSettings`/`EnginePlaybackConfig` 默认 `GPU_NEXT`；设置页 `video/mpv_vo` 为只读 Info 行，播放器更多面板无 vo 切换；init 前 `vo=gpu-next`、`gpu-context=android`（critical，失败/init 失败/current-vo 非 gpu-next/vo 超时均报 `VO_INIT`，绝不回退 gpu）；`keep-open=yes`、`idle=yes`、`force-window=no`、`ao=audiotrack`；`hwdec/gpu-api/scale/tone-mapping` 失败记日志并按 `MpvInitOptions` fallback 降级；`DiagnosticLog` 记录版本、vo/gpu-api/hwdec、选项成败、loadfile/轨道事件（不含 URL/token）。
  - **mpv 轨道/缓冲/焦点（强制）**：`MpvTrackMapper` 外部字幕匹配先剥离 query/fragment 并解码 URL basename；`aid`/`sid` 无选中必须为 null（禁止 firstOrNull 兜底）；默认轨不依赖 audioTracks 非空，外挂 `sub-add` 后依赖 `track-list/count` 变化再应用 pending 默认轨，未映射不强制 `sid=no`；缓冲由 `paused-for-cache || (core-idle && !paused)` 且 ended/error 不为 true；音频焦点 LOSS/TRANSIENT 暂停并仅在原播放且非用户暂停时 GAIN 恢复一次，CAN_DUCK 降音量，requestAudioFocus 记录布尔结果；`PlayerEngineErrorReason` 区分 AUTH_HEADERS/VO_INIT/LOAD_TIMEOUT/DECODE/AUDIO_OUTPUT/HTTP_ERROR/SHUTDOWN/GENERIC 并映射到 `PlayerErrorKind` 简体中文错误文案。详见 `docs/mpv-engine-fixes.md`。
- **`PlaybackInfo` 调用时机严格受限**：
  - 仅在**开始播放**时请求一次 `POST Items/{itemId}/PlaybackInfo?userId={userId}`（进行中 Job 保护，重复触发忽略）；
  - 或当服务器要求 remux/forced transcode（如 `preferDirectPlay=false` 或服务器策略）时；**DirectPlay 播放失败不再自动请求服务端转码**；
  - 仅在 `kernel=AUTO` 且当前为 MEDIA3 引擎失败时允许本地一次切换 MPV 兜底（复用同一 DirectPlay `PlaybackSessionPlan` 与 `PlaySessionId`，0 次新增 `PlaybackInfo`、0 次重复 `Playing`、不触发服务端转码）；MPV 再失败或显式内核失败直接进入终态错误，显示可聚焦“重试”“切换内核播放”，绝不自动循环；
  - **绝不在 seek（拖动/快进快退）、切内核、切轨、本地版本切换、本地画质/解码配置变更或重建、实时字幕/音频/画面调节、音频焦点恢复时重新请求 `PlaybackInfo`**。
- 进度上报：
  - `PositionTicks = positionMs * 10_000L`；公共字段 ItemId、MediaSourceId、PositionTicks、AudioStreamIndex、SubtitleStreamIndex、PlayMethod、PlaySessionId；`Progress` 额外带 `EventName="timeupdate"`；统一走 `EmbyApi` 与 `NetworkRequestLimiter`，POST 绝不自动重试、不打印 body/header。
  - `Playing` 每个播放会话只发 1 次（切内核不重复）；周期 `Progress` 由**唯一一个串行循环**负责：`while (isActive) { reportProgressSafely(); delay(10_000) }`，单次请求带 8 秒超时，失败静默丢弃、不重试、不阻塞下一轮；禁止 `fixedRateTimer`、多个并发上报协程或按帧回调逐帧上报。
  - pause/unpause/seek 额外 Progress 做 1 秒内合并节流；seek 完成后最多合并上报一次。
- 停止与生命周期：
  - `Stopped`（`POST /Sessions/Playing/Stopped`）每个播放会话**只发送一次**，用会话级 `AtomicBoolean` 保证幂等，`withContext(NonCancellable)` + `withTimeoutOrNull(3_000)`；Activity finish 与 ViewModel.onCleared 两条路径都调也只发一次。
  - 发送 `Stopped` 前必须先取消周期上报循环；**只有退出播放页/finish/onDestroy 才发送 `Stopped`**。
  - `onStop`（切后台）约定为“暂停 + 立即上报一次当前 Progress（防重复），**暂不结束播放会话、不发 Stopped**”；`onStart` 仅在切后台前处于播放状态时恢复（不重新请求 `PlaybackInfo`）。
- 控制与防按键风暴：
  - 底部控制层默认显示，任意遥控器按键唤醒；播放中无操作 5 秒自动隐藏（单个 Job 取消旧 delay 再重新计时）；隐藏时按 DPAD_CENTER 只唤出控制层，`MEDIA_PLAY_PAUSE` 直接切换暂停/播放；首次进入焦点落在“播放/暂停”。
  - seek 支持左/右方向键或聚焦进度条，连续按/长按只更新预览目标时间，经 **500ms debounce** 合并后只调用一次当前引擎 `seekTo(targetMs)`；禁止每次 onKeyEvent 直接 seekTo；切内核互斥期间屏蔽 seek。
  - Media3 设置 `AudioAttributes(USAGE_MEDIA, CONTENT_TYPE_MOVIE)` 并处理音频焦点丢失自动暂停；mpv 同样响应 `AUDIOFOCUS_LOSS` 自动暂停。

## 14. 后续阶段开发约定

- 新功能必须先确认属于哪个 `core` / `feature` 包；不要把业务逻辑塞进 Composable 或 `core/designsystem`。
- ViewModel 状态不可变（`data class UiState`），通过 `MutableStateFlow.update {}` 更新，`asStateFlow()` 暴露。
- 网络/缓存/分页/搜索/重试/播放保护改动必须新增或更新 JVM 单元测试（MockWebServer、可注入 Clock、coroutines-test）。
- 任何 UI 改动检查：仅 D-pad、可聚焦、白框+1.05 缩放聚焦、无蓝色、无默认 ripple、`#0F1115` 背景、`TvScreen` overscan `48dp/32dp`、页面全部中文文案在 `strings.xml`。
- 任何网络改动检查：Authorization 精确格式、`X-Emby-Token`、动态会话快照、无敏感日志、超时 10s/20s 可配置、图片 URL 必带 `maxWidth`、失效精确。
- 阶段完成定义：`.\gradlew.bat assembleDebug` 与 `.\gradlew.bat testDebugUnitTest` 全部通过，且无未提交的临时文件/调试输出。

## 15. Stage 2 登录、会话与登出规则（强制）

### 15.1 服务器地址、端口与连接

- `ServerUrlNormalizer` 是服务器地址规范化唯一入口：
  - `trim()`；未填协议时自动补 `http://`；仅允许 `http` / `https`；使用 OkHttp `HttpUrl` 校验并规范化 scheme/host（小写、默认端口省略）；去掉末尾所有 `/`（保留 base path，如 `https://host/emby/` → `https://host/emby`）。
  - 非法/空地址抛出 `IllegalArgumentException`；网络层不得自行拼接未校验地址。
- `ServerAddressPortParser`（`core/auth`）是"地址 + 独立端口"双字段表单的唯一解析入口（纯 Kotlin，可单测）：
  - `splitPortFromAddress`：失焦/回填时把地址尾部 `:port` 拆到端口字段；IPv6 仅支持 `[::1]:8096` 括号形式，裸 `host:port` 不误拆 IPv6。
  - `splitPortFromPastedValue`：粘贴即时拆分，仅当输入带协议（`http(s)://`）且以数字端口结尾；逐字输入不拆，避免打断输入。
  - `sanitizePortInput`：端口字段只保留数字、最多 5 位。
  - `compose(address, port)`：端口字段非空时优先，为空回退地址内嵌端口，再回退方案默认端口（`defaultPortFor`：https 443，其余 8096）；保留地址中的 scheme（http/https）；端口非法/地址缺失返回错误，**绝不发起网络请求**。已保存服务器回填时，无显式端口的规范化 URL 按 `savedServerDefaultPortFor` 还原 scheme 默认端口（http 80 / https 443），避免 https 反向代理被强制改成 8096。
- 连接（`SERVER` 步骤点"连接"）：`compose` 校验通过 → `SessionManager.connectServer` 规范化地址 → 若与已记录/已保存服务器地址不同，先清除旧会话与 `TtlCache` 全清 → 调用 `GET {serverUrl}/System/Info/Public`。
  - 连接中按钮文案"连接中…"、busy 时 `onClick=null`（按钮仍可聚焦，不得 `enabled=false`），逻辑层同时有进行中原子锁，重复按 OK 不得发第二个探测请求。
  - 成功展示服务器名称与版本并进入 `USERS`；结果在 `TtlCache` 内存缓存 120 秒（key `server:public:{url}`）；缓存命中不再请求。切换服务器清空缓存。
  - 失败留在 `SERVER` 并显示明确中文错误：地址不可达 / 非 Emby 服务 / 超时（以及非法地址等），失败不写入缓存。
- 公开用户列表：`GET {serverUrl}/Users/Public`（`EmbyApi.getPublicUsers(@Url)`，绝对 URL 由 `ServerUrlNormalizer.endpoint(serverUrl, "Users/Public")` 构造），经 `NetworkRequestLimiter`（Semaphore(4)）；结果 60s 缓存（key `login:publicUsers:{url}`），失败不缓存，手动重试绕过缓存。`PublicUserDto` 字段 `Id`/`Name`/`PrimaryImageTag`/`HasPassword`（默认 true 兜底），`ignoreUnknownKeys=true`。
- 登录：`POST {serverUrl}/Users/AuthenticateByName`，JSON body 为 `{"Username":"...","Pw":"..."}`（`HasPassword=false` 的公开用户允许 `Pw=""`，仅在 `allowEmptyPassword=true` 时放行）。
  - 登录进行中时 `AuthState = Authenticating`，按钮显示"登录中…"且 busy 时不可重复触发；`SessionManager.login()` 内部用原子锁保证**前一个 POST 未完成前连续触发多次 login() 只发出 1 次 POST**。
  - 登录 POST 失败绝不自动后台重试、不循环；仅显示错误（如用户名或密码错误、超时、地址不可达）由用户手动重试。
  - 成功解析 `AccessToken`、`User.Id`、`User.Name`、`ServerId`、`SessionId`。`SessionManager.login(...)` 新增参数：`autoLogin`（默认 true）、`allowEmptyPassword`（默认 false）、`beforeAuthenticatedPublish: suspend (userName: String) -> Unit`（认证成功后、发布 `Authenticated` 前调用；登录页用它显示 SUCCESS 过渡页；回调被取消则不落盘、状态回到 `Unauthenticated` 并重置锁）。
  - `autoLogin=true` 时连同规范化 `serverUrl`、`serverName`、持久化 `deviceId` 走 `saveSession()`（DataStore 落盘）；`autoLogin=false` 时**先清除旧持久化会话**再走 `saveSessionInMemory()`（token 只进内存快照，重启必须重新登录），并把 `auto_login_enabled=false` 写入 SavedServerStore。
  - 密码只存在于登录页内存状态中，**禁止写入 DataStore、缓存、日志或 Session**。
- 已保存服务器 `SavedServerStore`（DataStore `emby_saved_servers`，非敏感）：`SavedServer(serverUrl, name, lastConnectedAtEpochMs)` JSON 列表、最近优先、最多 8 条；**只有探测成功**（`connectServer` 成功）与**登录成功**才调用 `recordConnectedServer`；独立键 `auto_login_enabled` / `auto_login_user_id`；`clearSession()` 绝不清除已保存列表与设备 UUID；手动 `logout()` 与冷启动 401 都会 `setAutoLogin(enabled=false, userId="")`。

### 15.2 全局 SessionManager / AuthStateFlow

- `core/auth/SessionManager` 为 Hilt 单例，暴露：
  - `authState: StateFlow<AuthState>`：`Unauthenticated` / `Authenticating` / `Authenticated(session)`（精确三类）。
  - `restoreState: StateFlow<SessionRestoreState>`：`Checking` / `Idle` / `Failed(error)`；冷启动校验与错误页使用，不污染三类 `AuthState`。
  - `loginEpoch: StateFlow<Int>`：登出/401 清理时递增，登录页据此重置回 `SERVER` 步骤，但配置变化不得误清空输入。
- `EmbyTvApplication.onCreate` 调用 `SessionManager.start()` 且仅一次（`AtomicBoolean` 保护）；`start` 内完成首次读取与冷启动验证，Composable 重组/配置变化不得再次触发验证。

### 15.3 冷启动会话校验与自动登录开关

- 无保存的 accessToken：直接 `Unauthenticated`（`restoreState = Idle`），显示登录首页（`SERVER` 步骤）。
- 有保存会话：整个冷启动流程只调用一次 `GET /Users/{userId}` 验证 token（`restoreState = Checking`）。
  - 成功（2xx）：`Authenticated(savedSession)`，进入主页，不再请求。
  - HTTP 401：清除 DataStore 会话字段（保留 deviceId 与已保存服务器列表）、`SavedServerStore.setAutoLogin(false, "")`（被拒 token 下次启动也不得再自动尝试）、清空 `TtlCache`、`loginEpoch+1`、回到 `Unauthenticated` / 登录首页；不得自动登录或循环。
  - 超时 / 断网 / 其他网络失败：冷启动校验强制超时 `LaunchTimeouts(connectMillis=8_000, overallMillis=12_000)`，超时取消耗时请求并落 `restoreState = Failed(AuthError.Timeout)`，不产生迟到成功；启动页 `fail` 状态展示错误文案与“重试”“切换服务器”（原 `SessionRestoreErrorScreen` 已删除）；**绝不自动重连/自动重试**，仅用户选择“重试”时再验证一次（进行中锁防连点）。
  - 403/404/5xx 等其他失败同样进入启动页 `fail` 状态等待手动重试，不静默清空 token，不循环请求。

### 15.4 登出与跨服务器隔离

- 主页“退出登录”点击后先加防连点锁（`HomeViewModel` + `SessionManager` 双重进行中保护，按钮禁用并显示“退出中…”）。
- 调用 `POST /Sessions/Logout`；无论成功、HTTP 错误或网络异常，都必须继续本地清理：
  1. `SessionStore.clearSession()` 清除 serverUrl/serverName/serverId/sessionId/userId/userName/accessToken，保留随机 `device_id`；
  2. `TtlCache.clear()` 全清；
  3. `activeServerUrl` 清空，`AuthState = Unauthenticated`，`restoreState = Idle`；
  4. `SavedServerStore.setAutoLogin(false, "")`（已保存服务器列表与设备 UUID 保留）；
  5. 回到登录首页（`SERVER` 步骤），用户名/密码/连接信息重置。
- 切换服务器（连接不同的规范化 serverUrl）时同样必须清除旧会话与 `TtlCache` 全部条目，禁止旧服务器 token/缓存跨服务器复用；单例 OkHttp/Retrofit/EmbyApi/ImageLoader 不重建。

### 15.5 TV 输入框

- 统一使用 `core/designsystem/component/TvTextField`；复用 `TvFocusable.kt` 中的共享焦点视觉（1.05x 缩放、2dp 纯白边框、圆角同 shape、轻微阴影、120ms 动画；未聚焦无边框、无阴影、无蓝色、无 ripple）。
- 输入框必须是单一可编辑焦点目标：D-pad 可聚焦，OK/Enter 或指针点击聚焦并唤起系统 IME；编号 `imeAction=Next` 可移动到下一输入框，Done 收起 IME。
- 密码输入默认 `PasswordVisualTransformation()` 掩码；提供可 D-pad 聚焦的“显示密码/隐藏密码”按钮切换明文显示，绝不记录或持久化密码。

## 16. 当前仓库验证入口与关键测试

- 构建：`.\gradlew.bat assembleDebug`
- 单测：`.\gradlew.bat testDebugUnitTest`（报告位于 `app/build/reports/tests/testDebugUnitTest/index.html`）
- 当前测试类：
  - `core/network/cache/TtlCacheTest.kt`：TTL、LRU 容量、精确单 key 与前缀失效、并发安全。
  - `core/network/EmbyImageUrlBuilderTest.kt`：主图 350 / 背景 1280 / 头像 300、省略 tag、自定义宽度、base path、非法参数。
  - `core/network/EmbyNetworkContractTest.kt`：Authorization 格式、URL 解析、日志脱敏、超时默认值、全局 TTL 常量。
  - `core/network/EmbyNetworkStackTest.kt`：MockWebServer + 真实拦截器/Retrofit 栈验证未登录/已登录/登出/切换服务器与重新登录时无需重建客户端即可动态生效，缺失 DeviceId 仅生成一次；已登录第三方 origin 请求不携带 `Authorization`/`X-Emby-Token`；图片客户端由 `buildImageHttpClient` 派生并限制 ≤4 并发且 Emby 图片仍带鉴权头。
  - `core/auth/ServerUrlNormalizerTest.kt`：协议补全、尾部斜杠、IP:8096、https 域名、base path、快捷 `:8096` 与非法地址。
  - `core/auth/ServerAddressPortParserTest.kt`：粘贴/失焦拆分 `host:port`、IPv6 括号、端口净化（5 位数字）、compose 端口优先级（端口字段 > 地址内嵌 > 方案默认端口 http 8096 / https 443）、https 保留、已保存服务器默认端口还原、非法端口/缺地址不发请求。
  - `core/auth/SessionManagerTest.kt`：MockWebServer 上 3 次并发/连续登录仅 1 次 POST、公开信息 120s 缓存、冷启动 401 清理并关闭自动登录、断网错误页手动重试、登出失败也清会话与缓存（保留已保存服务器）、切换服务器清会话与缓存。
  - `core/auth/AuthRepositoryErrorMappingTest.kt`：用假 `EmbyApi` 覆盖探测/公开用户/登录/校验的超时、不可达、非 Emby、401、5xx、序列化与缺失字段错误分类，并确认失败不写缓存、登录请求字段精确。
  - `feature/login/LoginViewModelTest.kt`：连接进行中连点仅 1 次探测、非法端口/缺地址零请求、保存服务器点击拆分端口并连接、登录进行中连点仅 1 次 POST、`HasPassword=false` 直接空密码登录、PASSWORD 步骤 SUCCESS 过渡（密码先清空、Authenticated 后发布）、逐级返回与 `SERVER` 步骤 Toast、同一 loginEpoch 配置变化保留输入而 epoch 变化重置回 `SERVER`、`autoLogin=false` 仅内存会话不落盘、自动登录开关本地切换 + Toast、初始焦点纯函数 `loginInitialFocus` 稳定性。
  - `feature/home/HomeViewModelTest.kt`：MockWebServer 上验证连续 3 次 `loadHome()` 在 TTL 内各首页接口只请求 1 次、查询参数精确；超过 5 个媒体库时首屏只请求前 5 个库且最大并发 <=4，第 6 个库仅在可见触发后请求；`refresh()` 3 秒冷却内连点只触发一轮刷新且只清首页相关缓存；失败/重试与 TTL 过期行为。
  - `feature/detail/DetailViewModelTest.kt`：详情/季/集接口与 60s 缓存、快速切季取消旧请求、标记已看本地更新且不重拉详情 GET、精确失效 Resume 缓存。
  - `feature/library/LibraryViewModelTest.kt`：空数组与 `<50` 条时多次 `loadMore()` 零请求、StartIndex 去重、乱序响应序列号守卫、首屏 30s 缓存；精确 URL（新 Fields / ImageTypeLimit / EnableImageTypes / 默认 DateCreated 排序）；类型页签（Movie / Series / 命中 Genres 的动画）与类型下拉走服务端 `IncludeItemTypes` / `Genres` 并从 `StartIndex=0` 重拉；排序切换清空分页与缓存 scope 隔离；查询切换丢弃在途旧页；`refresh()` 只失效本库分页前缀与类型聚合 + 3s 冷却；Genres 聚合加载与 Filters 失败降级为空列表。`feature/library/LibraryPrototypeModelsTest.kt`：四区域焦点移动/记忆/夹紧、BACK 逐级与顶栏返回、弹层移动、网格 6 列 / 列表 1 列滚动偏移与夹紧、可视行窗口、卡状态优先级与百分比夹紧、副标题与时长、页签随 Genres 隐藏、排序映射、查询 genre 合并与 scope key。`core/library/LibraryModelsTest.kt`：`mediaSourceBadges`（4K/HDR 判定）与 `LibraryCacheKeys` scope/前缀。
  - `feature/library/RecentViewModelTest.kt` + `RecentPrototypeModelsTest.kt`：历史请求精确 URL（`Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending`）、分页停页守卫、失败仅手动重试、`refresh()` 只失效 `history:` 前缀 + 3s 冷却、首屏 30s 缓存复用、顶栏媒体库列表；近期页焦点/返回/滚动/可视行。
  - `core/auth/SessionManagerTest.kt`：`quickSwitchServer_publishesOneShotTargetAndPerformsLogoutCleanup`、`logout_clearsStalePendingSwitchTarget`；`feature/login/LoginViewModelTest.kt`：`pendingServerSwitch_consumesTargetOnceAndRunsSavedServerConnect`。
  - `feature/settings/SettingsPureHelpersTest.kt`：Media3/AUTO 下 4 个仅 mpv 生效设置行禁用并有说明，mpv 下保留原提示与参数胶囊。
  - `core/player/PlaybackProtectionTest.kt`：下一集预取复用（每集一次 PlaybackInfo、切集不再请求、旧集 Stopped 一次）、预取失败静默回退、自动连播关闭时不预取。
  - `feature/search/SearchViewModelTest.kt`：快速输入连续变化防抖后仅 1 次搜索请求、空白查询零请求、筛选 chip 走统一查询流并取消旧请求。
  - `core/player/DeviceProfilesTest.kt`：Media3 与 mpv DirectPlay/Subtitle 差异与相同 HLS ts h264 转码配置。
  - `core/player/PlaybackStreamResolverTest.kt`：DirectStreamUrl 绝对/相对与 `/emby` base path、无 DirectStreamUrl 拼流、TranscodingUrl、URL 无 token、默认音轨/中文字幕、Emby Index→mpv aid/sid 映射、Ticks 换算边界。
  - `core/player/PlaybackProtectionTest.kt`：500ms seek debounce（5 次方向键仅 1 次 seekTo 且 0 次 PlaybackInfo）、虚拟时间 25 秒 Progress ≤3 次、连续 5 次停止只发 1 次 Stopped、Media3/mpv 两种默认内核 DirectPlay 连续失败各最多 2 次 PlaybackInfo、播放中双向切内核 2 次仍 PlaybackInfo=1/Playing=1/单上报循环/Stopped≤1。
  - `core/logging/DiagnosticLogTest.kt`：环形缓冲容量/淘汰/截断、`LogRedactor.sanitizeText` 脱敏（Authorization/X-Emby-Token/Token 字段/JSON/查询参数/URL user-info/良性行不误伤）、`DiagnosticLog` 写入脱敏与异常仅保留类名、导出文件头/条目单行化/文件名/行数统计；`SettingsTest` 覆盖日志导出成功/失败 Dialog、导出进行中锁（连按只触发一次、期间不可关闭）及导出失败不泄露异常消息。
  - `core/logging/CrashLogTest.kt`：崩溃报告头/栈/线程/条目格式化与二次脱敏、栈截断、崩溃文件命名、`CrashLogStore` 同步写入与仅保留最近 N 份、`FallbackCrashLogSink` 主位置失败回退且读取两处最新报告、非法目录返回 null 不抛异常、`CrashUncaughtExceptionHandler` 写报告后委托前一 handler 且保存失败仍委托、导出追加最近崩溃段（再次脱敏）与无崩溃时原样返回、`CrashLogSaver.install` 幂等。
- 关键实现文件：
  - `core/network/cache/TtlCache.kt`、`EmbyCacheTtls.kt`
  - `core/network/EmbyImageUrlBuilder.kt`、`NetworkTimeouts.kt`、`NetworkModule.kt`、`EmbyApi.kt`、`EmbyDtos.kt`
  - `core/datastore/SessionStore.kt`、`AuthSession.kt`、`SessionSnapshot.kt`、`SessionSnapshotProvider.kt`、`SessionPersistence.kt`（含 `saveSessionInMemory`）、`SessionModule.kt`
  - `core/auth/SessionManager.kt`、`AuthRepository.kt`、`AuthState.kt`、`ServerUrlNormalizer.kt`、`ServerAddressPortParser.kt`、`SavedServerStore.kt`
  - `feature/login/LoginViewModel.kt`、`LoginUiState.kt`、`LoginScreen.kt`、`LoginIcons.kt`
  - `core/home/HomeRepository.kt`、`HomeModels.kt`
  - `feature/home/HomeViewModel.kt`、`HomeUiState.kt`、`HomeScreen.kt`（海报卡片与焦点恢复逻辑均在 `HomeScreen.kt` 内）
  - `core/detail/DetailRepository.kt`、`DetailModels.kt`；`core/library/LibraryRepository.kt`、`LibraryModels.kt`；`core/common/FocusMemoryStore.kt`
  - `feature/detail/`、`feature/library/`、`feature/search/`
  - `core/network/NetworkRequestLimiter.kt`、`core/common/MonotonicClock.kt`
  - `core/network/EmbyAuthInterceptor.kt`、`EmbyBaseUrlInterceptor.kt`、`EmbyAuthorization.kt`、`LogRedactor.kt`、`EmbyNetworkLoggingInterceptor.kt`
  - `core/logging/DiagnosticLog.kt`、`LogExportFormat.kt`、`AndroidLogExporter.kt`、`CrashLog.kt`、`AndroidCrashLogging.kt`；`core/logging/DiagnosticLogTest.kt`、`core/logging/CrashLogTest.kt`
  - `core/player/...`、`feature/player/...`
  - `core/designsystem/...`、`feature/home/...`、`feature/login/...`、`navigation/...`、`MainActivity.kt`、`EmbyTvApplication.kt`
- 真机手动验证步骤（写入交付说明并随阶段更新）：
  1. 登录页五步流：输入地址+端口点“连接”，确认 Toast“已连接：{serverName}”、进入用户选择；带协议粘贴 `http://host:port` 确认端口自动拆分到端口字段；非法端口（0/70000/字母）只报错不发请求。
  2. 公开用户：有公开用户时显示卡片（有头像加载头像、无头像渐变+首字）；`HasPassword=false` 点击直接进入主页；`HasPassword=true` 进入密码步骤；`/Users/Public` 失败显示错误行 + “重试” + “手动输入账号”，不阻塞流程；“忘记密码？”Toast 提示联系管理员。
  3. 自动登录开关：密码步骤整行 OK 切换并 Toast；开启登录后杀进程重开自动进入主页；关闭登录后杀进程重开回到登录页（token 不落盘）；手动退出登录后再杀进程重开不自动登录（已保存服务器列表保留）。
  4. 返回键：密码步骤→用户选择（或手动表单）、手动→用户选择、用户选择→服务器、服务器仅 Toast 不退出；连接/登录进行中按 BACK 取消请求且按钮恢复。
  5. 已保存服务器：成功连接过的服务器出现在列表（最近优先、最多 8 条），行内绿色状态点仅本次会话连接的服务器显示；点击行直接重新连接；失败探测不写入列表。
  6. 错误地址：输入不存在 IP / 非 Emby HTTP 服务 / 不可达地址，分别确认中文错误、按钮恢复、无缓存写入。
  7. 错误密码：输入错误密码确认页面报错且不自动重复请求；改对密码成功进入主页并显示“已连接 {serverName} - 用户 {userName}”。
  8. 连按登录键：请求未完成时连续按 OK，确认只发出一次 `POST /Users/AuthenticateByName`，按钮不可重复触发。
  9. 杀进程自动登录：登录成功后强制停止进程再启动，确认只发出一次 `GET /Users/{userId}` 并自动进入主页；旋转/配置变化不重复验证。
  10. 断网冷启动：登录后停服务器或断网，杀进程重开，确认出现带“重试”的错误页且不会自动循环请求；恢复网络点“重试”可进入主页；401 场景清 token 回登录页。
  11. 退出登录清缓存：主页点“退出登录”，确认发出 `POST /Sessions/Logout`（可验证失败时仍清理），DataStore 会话被清空、缓存全清、回到登录页，杀进程重开不再自动登录；切换服务器不串 token/缓存。
  12. 首页首屏：登录后确认顶部显示“已连接 {serverName} - 用户 {userName}”、“刷新”“设置”“退出登录”；行顺序为继续观看 → 接下来看 → 最新添加 - {库名}，空行隐藏；海报带 `maxWidth=350`，已有缓存时不重复发图片请求。
  13. 懒加载与并发：准备 >5 个媒体库，确认首屏只请求前 5 个库的 Items；向下滚动到第 6 个库的占位行时才发出它的 Items 请求；单库 500 只隐藏该行，其他行正常显示。
  14. 刷新冷却：首屏加载完成后记录服务端日志，3 秒内连续按“刷新”多次，确认只触发一轮首页请求且按钮显示“刷新中…”；3 秒后再次按可刷新；无关缓存不受影响。
  15. 卡片与焦点：D-pad 聚焦海报显示白色边框 + 1.05 缩放，OK 触发 `onItemClick(itemId)` 进入详情页；进度条只在 `PlaybackPositionTicks>0` 时显示；进入“设置”再返回首页，焦点恢复到上次卡片。

## 17. Stage 3 首页规则（强制）

- 行数据来源与顺序：继续观看（`Users/{userId}/Items/Resume`，非空才显示）→ 接下来看（`Shows/NextUp`，非空才显示）→ 最新添加 - {库名}（`Users/{userId}/Items` 按库，非空才显示）。首页 UI 已按 `emby-home.html` 原型重写（见 §24），下列数据/加载/焦点记忆契约保持不变。
- 首屏只加载前 5 个顶层媒体库的 Latest；第 6 个及以后仅当对应占位行进入可视区域（当前行或下一行）时由 `onLatestLibraryVisible(libraryId)` 触发，in-flight 去重，结果写入同一 60s TTL 缓存；失败隐藏该行/小提示，不阻塞其他行。
- 所有请求经 `NetworkRequestLimiter`（`Semaphore(4)`）与 `TtlCache`；`loadHome()` 加载中或 TTL 内重复调用不重发；`refresh()` 3 秒冷却 + in-flight 忽略，只清该用户 `home:` 缓存。
- 首页卡片与 Hero 图片统一使用 `EmbyImageUrlBuilder` 的带 `maxWidth` URL（卡片 Thumb/Backdrop 720、背景 Backdrop 1920、Logo 800）；卡片 16:9、点击进入详情，Hero 播放按钮直接拉起播放器。
- 焦点：记录 `focusedRowKey`、每行 `focusedItemId`/索引（`onItemFocused`）与顶栏状态（`onTopBarFocused`）；`HomeScreen` 单一根焦点手动管理（`HomePrototypeModels.kt`），`dataVersionForFocus` 变化时仅在快照可用时恢复记忆位置并夹紧；懒加载/刷新不得抢焦点；错误状态默认焦点在“重试”，空内容在“刷新”。
- 返回键：内容态按原型逐级返回（行 → Hero → 顶栏 → Toast「已在首页」不退出）；加载/错误/空态不拦截，按 BACK 退出 Activity。
- 卡片点击：`HomeRoute(onItemClick: (String) -> Unit, ...)`；导航层跳转 `detail/{itemId}`。保持“设置”可进入设置页、“关于”可由首页服务器胶囊进入，退出登录在设置页提供。

## 18. Stage 4 详情 / 媒体库网格 / 搜索规则（强制）

- 路由：`home`、`library/{libraryId}`、`detail/{itemId}`、`search`（另保留 `settings` 占位；播放走独立 `PlayerActivity`）。返回首页/库列表时若缓存未过期，直接展示缓存并恢复上次焦点，不闪 Loading、不重发请求；焦点记忆使用 `SavedStateHandle` 或 `core/common/FocusMemoryStore` 内存 Map。
- 详情接口（相对路径，经 `NetworkRequestLimiter` Semaphore(4)，TTL 60s）：
  - `GET Users/{userId}/Items/{itemId}?Fields=Overview,Genres,People,CommunityRating,OfficialRating,RunTimeTicks,MediaSources,ChildCount,SeriesName,SeasonName,ProductionYear,Studios`，key `detail:item:{userId}:{itemId}`。
  - `GET Shows/{seriesId}/Seasons?userId={userId}`，key `detail:seasons:{userId}:{seriesId}`；`GET Shows/{seriesId}/Episodes?userId={userId}&SeasonId={seasonId}&Fields=Overview,RunTimeTicks`，key `detail:episodes:{userId}:{seriesId}:{seasonId}`。
  - 默认选中第一集未看的季（season `UserData.Played == false`），否则第一季；快速切季用 `flatMapLatest` / Job 取消旧拉集请求，过期结果不得覆盖当前季。
  - 背景图用 `EmbyImageUrlBuilder.backdrop(maxWidth=1280)` 或 `primary(maxWidth=600)`，叠加从底部 0.95 alpha 到顶部 0.3 alpha 的深色渐变遮罩。
- 写操作：仅保留 `POST`/`DELETE Users/{userId}/PlayedItems/{itemId}`；进行中禁用按钮防连点、POST/DELETE 绝不自动重试。成功后立即本地更新 StateFlow 中 item/episode/season 的 `UserData.Played`、`PlayedPercentage`，仅精确失效相关 `detail:` 缓存与 `home:resume:{userId}`，绝不重新发起整页或全首页 GET。**收藏与分享功能已移除**：不再调用 `FavoriteItems` 端点，无收藏切换/分享入口与相关文案。
- 媒体库网格：UI 与请求参数已按 `emby-library.html` 原型重写（见 §25）；下列分页/守卫契约保持不变：`GET Users/{userId}/Items?ParentId={libraryId}&Recursive=true&IncludeItemTypes=...&SortBy=...&SortOrder=...&StartIndex={start}&Limit=50&Genres={...}&Fields=<LIBRARY_ITEM_FIELDS>&ImageTypeLimit=1&EnableImageTypes=Primary,Thumb`，按页缓存 30s（`FIRST_PAGE_MILLIS`，key 含查询 scope），剩余可见项 <=10 时触发 `loadMore()`；单一在途页任务 + 已加载 StartIndex 集合 + 序列号守卫（切换类型/排序时取消在途页并从 `StartIndex=0` 重拉）；空数组、`items.size < 50`、已加载总数 >= `TotalRecordCount` 任一满足即 `canLoadMore=false`，此后绝不再请求。
- 搜索：顶部 `TvTextField` + 类型 chips（全部/电影/剧集），统一查询流 `combine(query, filter)` → `debounce(500ms)` → `distinctUntilChanged()` → `flatMapLatest`（含空查询取消在途请求并清空结果）；trim 后空白绝不发 `SearchTerm` 为空的全库扫描；`GET Users/{userId}/Items?SearchTerm={encoded}&Recursive=true&IncludeItemTypes=Movie,Series&Limit=40&Fields=PrimaryImageAspectRatio`。
- **本地搜索历史（Stage 6 设置中心，`core/library/SearchHistoryStore`，全 DataStore 纯本地 0 网络）**：按 `userId` 隔离，`stringPreferencesKey("search_history_" + userId)` 存 kotlinx.serialization 编码的 `List<String>`；只存 trim 后非空、长度 ≤ 60 字符的查询词；同词去重移到最前；每用户最多 12 条 MRU；绝不记录 token/serverUrl。**在用户点击搜索结果进入详情时记录**（`SearchViewModel.onResultItemClick` 包装原 `onOpenItem` 回调），绝不在 500ms 防抖文本变化里写历史；`SearchUiState.recentSearches` 末尾追加默认空列表，独立 `viewModelScope.launch` 收集 `historyForUser(userId)` 只更新该字段。搜索页 query 为空时显示“最近搜索”可聚焦标签（`tvFocusable` 白框规格，高度 ≥44dp），点击把 query 填回搜索框并触发原搜索；`clearSearch` 清当前用户本地历史（账户分区），返回清空条数。原搜索防抖/过滤/分页逻辑与现有 `SearchViewModelTest` 全部照旧。
- 详情默认焦点在“播放”或“继续播放 xx:xx”；季横向列表、集卡片列表与操作按钮行之间上下左右可达、无焦点死区；单集详情展示 `SeriesName`、S/E、剧情与播放按钮；点击集进入 `detail/{episodeId}`。播放按钮通过 `onPlay(itemId, mediaSourceId?)` 启动独立 `PlayerActivity`（Stage 5 起）。

## 19b. Stage 6（播放体验增强 + 设置中心 + 发布收尾）规则

### 播放体验增强（PlaybackController / ProgressReporter 增量）

- **音轨切换**：
  - DirectPlay 模式：直接调用引擎本地选轨（Media3 `TrackSelectionOverride` / mpv `aid`），零 PlaybackInfo、不重启流。
  - Transcode 模式：取消上一个未完成的切轨协程 → 带新 `AudioStreamIndex` 重新 `POST PlaybackInfo` → 从当前 `positionMs` 续播；同一目标进行中重复点击忽略，最多 1 次新请求；不重复发 `Playing`。
- **字幕切换**：
  - “关闭字幕” + 所有 Subtitle 流；内嵌字幕与 mpv 外挂字幕走本地切换（零 PlaybackInfo）；仅 Media3 + Transcode 的外挂字幕允许 1 次带 `SubtitleStreamIndex` 的 PlaybackInfo 重载并回到原位置；切轨期间屏蔽 seek。
  - 本次会话同一剧集记忆用户选择（`preferredSubtitleEmbyIndex`）；新起播按 `SettingsStore.subtitlePreference`（跟随服务器默认/优先中文/默认关闭）读取一次。
- **倍速与画面比例**：`0.25/0.5/0.75/1.0/1.25/1.5/2.0/2.5/3.0/4.0` 共 10 档倍速、画面比例 `AUTO/16:9/4:3/ORIGINAL`、FIT/ZOOM 与缩放百分比全部本地生效，零网络。
- **实时本地调节（播放中零网络）**：
  - 字幕：延迟 ±0.1s、字号 ±10%、位置 上/下、样式四档、mpv ASS 样式覆盖；Media3 字幕覆盖层即时读取 `PlayerUiState`，mpv 运行时更新 `sub-*`/`sub-ass-override`。
  - 音频/画面：音量 ±5%/静音、mpv 音频延迟 ±50ms、画面比例、缩放 ±5%、倍速；全部只更新当前会话 `settingsCache` 与引擎实时接口，绝不写 `SettingsStore`、绝不发 `PlaybackInfo`。
- **本地播放版本切换**：`PlaybackStreamResolver` 仅从同一次 `PlaybackInfo` 响应的 `MediaSources` 收录可本地直放（`DirectStreamUrl` 非空或 `SupportsDirectPlay=true`）的版本为 `PlaybackSessionPlan.availableSources`，排除纯转码源；`selectMediaSource` 复用当前 plan/位置在当前引擎本地 prepare 新版本（保留音轨/字幕选择、播放/暂停状态），0 次新增 `PlaybackInfo`、0 次重复 `Playing`、0 次 `Stopped`，并更新 `ProgressReporter` 的 plan。
- **本地解码/画质控制**：画质与解码面板提供硬解/自动/软解、Media3 本地分辨率上限、缓冲策略、mpv tone mapping/缩放算法、音频声道、直通、夜间压缩；实时属性通过 `PlayerEngine.applyPlaybackConfig` 应用，硬解/缓冲等构造期参数复用 `PlaybackController.switchToEngineType` 同内核本地重建（同 plan/位置，0 新增 `PlaybackInfo`/`Playing`/`Stopped`），仅作用于当前会话，不改写持久化设置。
- **上一集/下一集**：`playPreviousEpisode()`/`playNextEpisode()` 从已缓存剧集列表解析相邻集并走既有切集流程（一次真实切集一次 `PlaybackInfo`/`Playing`/旧集 `Stopped` 仅一次）；播放器面板提供入口并响应 `KEYCODE_MEDIA_PREVIOUS/NEXT`。**下一集预加载（§26）**：片尾提示出现时（剩余 ≤30s 且 `autoPlayNextEnabled` 为真，`showNextEpisodePrompt`）为下一集提前执行一次 `fetchPlan`（每集仍至多一次 `PlaybackInfo`，不发送 `Playing`/`Progress`，失败静默；起播阶段不预取，既有“起播 1 次 PlaybackInfo”断言不受影响）；切集时复用预取 plan 不再请求 `PlaybackInfo`，预取在途/失败/自动连播关闭时回退为正常 `fetchPlan`。
- **按剧集/影片记忆播放偏好**：`core/player/PlaybackPreferences.kt`（独立 DataStore `emby_playback_preferences`，按 `userId|serverUrl|series:{seriesId}` 或 `item:{itemId}` 存储）保存音轨 Emby 索引、字幕选择（含明确关闭）、倍速、画面比例/缩放/FIT-ZOOM、分辨率/硬解/缓冲/mpv tone mapping/缩放算法/声道/直通/夜间压缩；起播与同剧集切集时合并到当前会话 `settingsCache` 并在引擎创建前应用（音轨/字幕通过 pending 映射，0 新增 `PlaybackInfo`），用户在播放器修改时原子保存；退出/设置重置/登出不清除该文件。不含音量/延迟等临时调节，不写回全局 `SettingsStore`。
- **长按快进/快退（播放器 HUD 进度条焦点）**：短按左右仍触发 ±`seekStepMs`（500ms 防抖，0 PlaybackInfo）；长按右键 350ms 后进入 2× 快进保持（保存当前倍速、仅临时设置 2.0×，松开恢复原速且不写入偏好）；长按左键每 180ms 通过本地 seek 预览累计回退，松开后由既有 debounce 提交单次本地 seek；长按期间不触发普通短按 seek，切换面板/错误/下一集/对话框/退出时取消并恢复速度。
- **在线字幕搜索与下载（OpenSubtitles REST v1）**：`core/subtitles/`（`SubtitleConfig` 独立 DataStore `emby_subtitles_config` 存 `opensubtitles_api_key`，亦支持 BuildConfig `OPENSUBTITLES_API_KEY`；`OpenSubtitlesRepository` 使用独立 OkHttp 栈，无 Emby 拦截器/日志/URL Key，`Api-Key`/`User-Agent` 头；`/subtitles` 搜索并解析语言/格式/下载数/发行名，`/download` 取链接下载到 `cacheDir/subtitles`，限制 10MB 并清洗文件名；下载响应 `link` 必须与 `baseUrl` 同 scheme/端口且同域（`isAllowedDownloadUrl`/`isAllowedDownloadHost`，主域仅限同后缀子域，localhost/IP 仅限完全相等），不可信链接直接失败不发请求；下载客户端网络拦截器逐跳复检重定向目标，不可信目标剥离 `Api-Key`；`MpvPlayerEngine.addExternalSubtitle` 仅在文件已加载（`subtitleAddReady`）时返回成功，避免加载前误报 APPLIED）；设置页 `账户 → 元数据与评分` 新增 `sources/opensubtitles_key`（`ApiKeyKind.OPENSUBTITLES`，掩码编辑/清空/不回显 Key）。播放器字幕面板新增 `sub:online` 行打开 `PlayerSubtitleSearchDialog`（`TvTextField` 查询、语言筛选循环、搜索/结果列表/下载状态/错误本地化、D-pad 可聚焦）。下载成功后 `PlaybackController.addExternalSubtitle` 仅本地把 `file://` 外挂流加入当前 plan：mpv `sub-add <path>` + `track-list/count` 重读，Media3 重建本地 MediaItem（`DefaultDataSource` 支持 `file://`）并从当前位置恢复，Media3 拒绝 ASS/SSA（提示切 mpv）；0 新增 `PlaybackInfo`/`Playing`/`Stopped`；本地下载字幕不写入剧集/影片偏好索引。
- **真实统计**：`PlayerEngineState` 追加真实 `videoWidth/videoHeight/videoCodec/audioCodec`（Media3 从 `videoFormat/audioFormat`，mpv 从 `width/height/video-codec/audio-codec`）；播放信息浮层只展示真实可获得字段，不伪造分辨率/HDR/码率。
- **选集与自动连播**：
  - 剧集条目元数据（SeriesId/章节）播放时仅查一次并走 `DetailRepository` 60s TtlCache；跨季剧集列表 `GET Shows/{seriesId}/Episodes?userId={userId}&Fields=Overview,RunTimeTicks` 按 `seriesId` 60s 缓存，每个 series 每会话最多请求一次，菜单重复打开不发请求。
  - 切集流程：切集锁（防连点）→ 取消旧周期上报协程 → 旧集 `Stopped` 仅一次 → 释放清空旧引擎/状态 → 新集 PlaybackInfo → 新 `Playing` → 单一年上报循环；旧集不再上报。
  - 下一集解析只读内存缓存的生命周期：`nextEpisode` 在 item/episodes 就绪后解析一次；进度回调仅做纯内存判断（`剩余 < 30s && nextEpisode != null && 未弹过 && 自动连播开启`），严禁在每次进度更新发网络请求；下一集预取仅在片尾提示 `showNextEpisodePrompt` 显示时触发一次（一次性、不在每次进度回调重复请求）。
  - 剩余 < 30 秒右下角“下一集：{title}”卡片：默认聚焦“立即播放”，含“取消”与 10 秒倒计时自动切集；取消后本次播放不再弹出；`autoPlayNextEnabled=false` 时不弹不切。
- **章节**：
  - `Item.Chapters` 非空时菜单提供章节列表（本地 seek，零网络），进度条上方渲染刻度。
  - **Emby MediaSegments / 旧 Intro 已移除；在线跳过见 §27**：不恢复 `EmbyApi.getMediaSegments`、`MediaSegmentDto/MediaSegmentsResponseDto`、`IntroSegment`、`PlayerExtrasSource.loadIntroSegment` 或 `skipIntroThresholdSeconds`；播放不请求 `GET MediaSegments/{itemId}`。可选在线片头/片尾时间戳由 `core/skip` 的 IntroDB v4 数据源提供，跳过仍只调用本地 `engine.seekTo`，不产生 `PlaybackInfo`/转码。
- **进度与体验**：
  - 缓冲/准备/重载/切轨/切集期间居中加载圈（纯 Canvas 动画，不可聚焦）；`ProgressReporter` 在非 READY 或 reload 期间跳过 timeupdate，避免把中间态 0 进度上报覆盖服务端记录。
  - 重载/本地配置重建复用同一 `PlaySessionId` 与 `Playing/Stopped` 一次性守卫；手动重试带 `isPreparing` + 原子锁，仅手动有效；DirectPlay 失败不请求服务端转码，直接错误态或 AUTO 内核本地一次 MPV 兜底。
  - 所有面板/Toast/错误页遵守白框 `tvFocusable`、无蓝色、`TvOverscan` 安全区；返回键优先关闭面板/下一集卡片，再退出播放器。
- **单测** `core/player/PlaybackEnhancementsTest.kt`：①位置从 60s 推进到结尾做 200+ 次判断仅读缓存、Episodes 请求 ≤1；②DirectPlay 连点音轨 5 次 0 PlaybackInfo，Transcode 连点被取消/去重限制在最小范围，切集连点 5 次只多 1 次 PlaybackInfo；③切集后旧集 Stopped 仅 1 次且旧循环不再上报；另覆盖章节、实时本地调节零网络、本地版本切换 0 新增 PlaybackInfo/Playing、本地画质变更实时/同内核重建、上一集/下一集、DirectPlay 失败无服务端转码、错误重试防连点。

### 设置中心（`core/settings` + `feature/settings`）：7 分区侧栏 + 双内核分支（关于页在首页顶栏）

- **`SettingsStore`**（DataStore `emby_settings` 单文件，`PlaybackQuality`：AUTO 120M / 40M / 20M / 10M / 8M → `MaxStreamingBitrate`；`preferDirectPlay=false` 时 `PlaybackInfo` 的 `DirectPlayProfiles=[]` 且 `EnableDirectPlay=false` 强制转码）：
  - `AppSettings` 旧 4 字段（`playbackQuality=AUTO`、`preferDirectPlay=true`、`autoPlayNext=true`、`subtitlePreference=SERVER_DEFAULT`）与默认语义不变；新字段一律**末尾追加带默认值**（kernel=AUTO、hwDec=AUTO、buffer=BALANCED、allowNonSecureDecoder=false、seekStepSeconds=10、defaultSpeed=1.0f、resolution=AUTO_4K、refreshRateMode=MATCH_SOURCE、aspect=AUTO、zoomPercent=100、videoRenderSurface=SURFACE_VIEW、hdrOutput=AUTO、tunnelEnabled=true、mpvVideoOutput=GPU_NEXT（**固定 `vo=gpu-next`（libplacebo），裁剪 HTML 的 `sdl`/`gpu` 选项**；旧值 `gpu`/空/未知经 `fromPreference` 一律回落 `GPU_NEXT`，无 gpu 回退）、mpvGpuApi=AUTO、mpvTonemap=AUTO、mpvScaleAlgorithm=LANCZOS、mpvMotionInterpolation=false、audioOutputChannels=AUTO、media3AudioPassthrough=true、mpvAudioPassthrough=false、audioOffload=true、nightMode=false、defaultVolumePercent=80、audioDelayMs=0、subtitleLangBackup=OFF、showForcedSubtitles=false、preferEmbeddedSubtitles=true、subtitleStyle=DEFAULT、subtitleSizePercent=100、subtitlePosition=BOTTOM、assOverride=NO_OVERRIDE、subtitleDelayTenths=0、theme=DARK、motionEnabled=true、showItemTitles=true、homeLayout=STANDARD、screenSaverMinutes=15、hideWatched=false、wifiOnlyHighDef=true、maxCacheMb=128、skipMode=OFF、skipIntro=true、skipOutro=true、skipCountdownSeconds=5）。每个新枚举带 `preferenceValue` 英文稳定标识与 `fromPreference(null/未知)→默认`，UI 中文文案经 `@StringRes` 映射，**绝不把中文 label 写进 DataStore**；`subDelay` 用十分之一秒 Int（`-50..50`）避免浮点尾差。`skipIntroThresholdSeconds` 已移除。
  - `SubtitlePreference` 追加 `PREFER_ZH_HANT`/`PREFER_ENGLISH`/`PREFER_JAPANESE`（默认仍 `SERVER_DEFAULT`）；字幕语言主下拉与 `setSubtitlePreference` 共用同一字段无同步副本。
  - 接口新增 `suspend fun update(transform: (AppSettings) -> AppSettings)`（`PreferencesSettingsStore` 重写为单次 `dataStore.edit` 原子块并在返回前发布内存快照；接口给默认实现 `{ save(transform(snapshot())) }` 供旧假实现兼容）与 `suspend fun resetToDefaults()`（`dataStore.edit { it.clear() }` 只清 `emby_settings`，绝不清 SessionStore 的 token/serverUrl/deviceId/登录态、不删 Coil 磁盘缓存与 SavedServer；搜索历史独立 DataStore 不受设置重置影响）。现有 `setPlaybackQuality` 等方法签名保持，内部可委托 `update`。
  - 反序列化收口纯函数 `SettingsPreferencesMapping.toAppSettings(prefs)`；按键类型分 `string/int/boolean/floatPreferencesKey` 存储防 R8 序列化问题。**默认内核唯一来源是 `SettingsStore.kernel`**（`PlayerPreferences` 保留旧兼容；`kernel=AUTO` 时 `PlayerViewModel` 回落 `preferences.defaultEngine()` 默认 MEDIA3）。
- **设置快照只在起播/切集建新会话时读取**：`PlayerViewModel.start()` 读一次 `settingsStore.snapshot()`；设置页改设置不重启引擎、不发 PlaybackInfo、不改当前播放参数（seek 步长等会话参数按起播快照值），纯本地 UI 项（主题/语言/动态效果/标题/首页布局）立即生效。**播放器内实时调节/画质面板**仅更新当前会话内存 `settingsCache` 并经 `PlayerEngine.setVolumePercent`/`applyPlaybackConfig` 实时应用，构造期参数（硬解/缓冲）走同内核本地重建；绝不写回 `SettingsStore`、绝不发 `PlaybackInfo`。引擎参数经不可变 `core/player/EnginePlaybackConfig.from(settings, engineType)`（含 passthrough 按引擎类型解析、`companion DEFAULT`），（`PlayerEngine.applyPlaybackSettings` 已移除，无运行时重下发调用方）；`PlayerEngineFactory.create(type, config)` 双参重载默认委托单参（旧 FakeFactory 零改动），两个引擎构造器末尾追加默认参数 `playbackConfig: EnginePlaybackConfig = EnginePlaybackConfig.DEFAULT`。
- **Media3 参数下发（已核实 API，黑名单禁调）**：`hwdec`→`DefaultRenderersFactory.setMediaCodecSelector` 纯函数过滤（FORCE_HW 用 `isHardwareAccelerated`/名称启发式、SOFTWARE 反之，过滤空回退原列表，尊重 `requiresSecureDecoder` 透传；`allowNonSecureDecoder` 仅保存偏好标记，**严禁调用不存在的 `setForceAllowNonSecureDecoder`/`setTunnelingEnabled`/`setAudioDelay`/`C.ROLE_FLAG_FORCED`**）；`buffer`+`maxCacheMb`→构造期 `DefaultLoadControl.Builder`（BALANCED 默认、SMOOTH `setBufferDurationsMs(30_000,90_000,2_500,5_000)`、LOW_MEMORY `(5_000,12_000,1_500,3_000)`；`maxCacheMb>0` 时统一 `setTargetBufferBytes`+`setPrioritizeTimeOverSizeThresholds(false)`，=0 完全内核默认）；`resolution`→非 AUTO 时 `TrackSelectionParameters.Builder.setMaxVideoSize(w,h)`；`out`→非 AUTO `setMaxAudioChannelCount(2/6/8)`；`offload`→`setAudioOffloadPreferences`；passthrough→`setPreferredAudioMimeTypes` 优先可透传编码；`night`→API 28+ `android.media.audiofx.DynamicsProcessing（MBC）`（try/catch 只记类名）；`volume`→`setVolumePercent(percent, muted)` 实时写入 `player.volume`（prepare 保留当前实时值）；分辨率/声道/直通/offload/night 可通过 `applyPlaybackConfig` 实时重建 `TrackSelectionParameters`（回到 AUTO 时 `clearVideoSizeConstraints`/`Int.MAX_VALUE`/清空 mime 列表）；`tunnel`/`hdr`/`delay`/`nonSecure` 为诚实保存项（hint 写明系统限制，绝不伪造生效）。
- **mpv 参数下发**：init 前由 `MpvInitOptions.build` 生成并检查 `setOptionString` 返回（`vo=gpu-next` critical、`gpu-context=android` critical、`keep-open=yes`、`idle=yes`、`force-window=no`、`ao=audiotrack`、`gpu-api`/`scale`/`tone-mapping` 带安全 fallback、`hwdec`：AUTO=`auto-safe`、FORCE_HW=`mediacodec` 回退 `auto-safe`/`no`、SOFTWARE=`no`；`cache-secs` 10/30/5；`demuxer-max-bytes`/`demuxer-max-back-bytes` 按 maxCacheMb；`sub-ass-override` no/scale/force；`interpolation`），运行时 `setPropertyString/Double` 检查返回 + file-loaded 重放（`tone-mapping` auto/bt.2390/clip/linear、`scale` bilinear/lanczos/spline36/nearest、`interpolation`、`video-sync` display-resample 收敛到 `applyMpvVideoSync()`、`audio-channels` auto/stereo/5.1/7.1、`audio-spdif` ac3,dts,eac3、`af` loudnorm、`volume`（实时 `volumePercent`/静音）、`audio-delay` 秒、`sub-scale`、`sub-pos` 90/12、`sub-delay`、样式色 `sub-border-size/-color`/`sub-back-color`/`sub-color`/`sub-shadow-offset`、`video-aspect-override` no/16:9/4:3、`video-zoom`=(zoom-100)/100）；`applyPlaybackConfig` 在当前配置上实时应用上述属性并支持 `sub-ass-override` 运行时选项；`PlayerEngineState` 从 `width/height/video-codec/audio-codec` 读取真实统计；新增单测 `MpvEngineSupportTest`、`MpvTrackMapperTest`、`MpvPlayerEngineTest`（fake `MpvBridge` + direct Executor + manual Scheduler），详细取舍见 `docs/mpv-engine-fixes.md`。
- **在线字幕本地加载**：`PlayerEngine.addExternalSubtitle` 为默认空实现；Media3 将 `DefaultDataSource.Factory(context, OkHttpDataSource.Factory(okHttpClient))` 作为媒体源工厂以支持本地 `file://` 字幕并重建当前 MediaItem（保持位置/播放态），mpv 运行 `sub-add <path> auto` 后等待 `track-list/count` 并重读轨道；`PlaybackController.addExternalSubtitle` 生成新的本地外挂 `PlaybackStream`（`file://` deliveryUrl、递增 Emby 索引）并更新 plan/进度上报 plan，不触发网络。
- **Media3 字幕 cue 渲染（补齐真实显示）**：`Media3PlayerEngine` 的 `Player.Listener` override `onCues(cueGroup: CueGroup)` 把非空 cue 文本写入 `PlayerEngineState.subtitleCues`（末尾追加默认字段 `videoFrameRate: Float = 0f`、`subtitleCues: List<String> = emptyList()`；`PlayerSessionState`/`PlayerUiState` 末尾追加 `videoFrameRate`/`subtitleCues`/`seekStepMs = 10_000L`/`videoSurfaceType`），经 `PlaybackController` bindEngine 收集流向 `PlayerScreen`；视频层之上控制层之下按 `key(surfaceType)` 挂载 `androidx.media3.ui.SubtitleView`（仅 Media3、不可聚焦不拦截按键），`setCues` 仅在 cue 变化时调用，样式用已核实的 `CaptionStyleCompat`/`setFractionalTextSize(DEFAULT * size%)`/`setBottomPaddingFraction(0.08 底 / 0.80 顶)`/`setApplyEmbeddedStyles` 纯参数映射；字幕样式/字号/位置/延迟起播取快照初值，播放中实时调节通过 `PlayerUiState` 字段立即驱动覆盖层重绘。mpv 由 libass 直绘不产出 cues。
- **内核 AUTO 单次 mpv 兜底**：初始内核 AUTO→MEDIA3（DeviceProfile 只请求一次 `/PlaybackInfo`）；Media3 引擎错误时**不再请求服务端转码**，直接在 `kernel==AUTO && MEDIA3 && 本集 autoMpvFallbackUsed==false` 时复用现有切内核内部方法自动切 MPV 一次（复用同一 DirectPlay plan，0 新增 PlaybackInfo、0 新增 Playing、复用单上报循环、Stopped 仅最终退出一次）；MPV 再失败或已用过兜底→错误态手动处理；显式指定内核不跨内核自动切换；防乒乓。
- **本地播放能力与实时调节**：`PlaybackController` 提供 `setVolumePercent/adjustVolume/toggleMute/adjustSubtitleDelay/adjustSubtitleSize/toggleSubtitlePosition/cycleSubtitleStyle/cycleAssOverride/adjustAudioDelay/setAspect/setZoomPercent/adjustZoomPercent/cycleHwDec/cycleResolution/cycleBufferStrategy/cycleMpvTonemap/cycleMpvScale/cycleAudioChannels/togglePassthrough/toggleNightMode/selectMediaSource/playPreviousEpisode/playNextEpisode`；全部纯本地，不改变 `PlaybackInfo`/`Playing`/`Stopped` 次数。`seekStepSeconds` 起播注入 `seekStepMs`（快进/快退按钮与 seek 条共用，保留 500ms SeekDebouncer，绝不发 PlaybackInfo）；`defaultSpeed` 起播初始化 `playbackSpeed` 并 ready 后 `engine.setPlaybackSpeed`。Emby `MediaSegments`/Intro 接口与 `skipIntroThresholdSeconds` 已移除；在线片头/片尾跳过见 §27。
- **Network / Account / About 新接口**（全部走 `NetworkRequestLimiter` Semaphore(4)、GET 失败不缓存不自动重试、POST/DELETE 绝不自动重试）：
  - `getCurrentUser()`：`api.getUserInfo(userId)` 120s TtlCache key `settings:user:{serverUrl}:{userId}`，`UserDto` 末尾追加 `@SerialName("Policy") policy: UserPolicyDto? = null`（`IsAdministrator` 默认 false）；仅切到账户页签时懒加载一次，失败降级 `session.userName` 并给“重试用户信息”action。
  - `testConnection()`：`EmbyApi` 新增 `@GET("System/Ping") suspend fun pingServer(): Response<ResponseBody>`，绕过缓存、每次手动点击只发 1 次、可注入 clock 返回真实延迟 ms（`连接正常 · 延迟 X ms`；不伪造 `412 Mbps` 带宽），失败映射中文原因不暴露 URL/token/message；in-flight 双重检查防连点，进行中行值“测试中…”且保持 enabled=true 不丢焦点。
  - `clearWatchHistory(userId, maxItems=2000, maxPages=20)`：先分页 GET（最多 20 页，超限标 `truncated=true`） `Users/{userId}/Items`（Filters=IsPlayed, IncludeItemTypes=Movie,Episode）把全部 id 收集进内存 List 再逐个串行 DELETE `markUnplayed`（并发 1、绝不自动重试、单个失败计数继续不中断、不记异常 message）；超 `maxItems` 标 `truncated=true` 如实告知；完成后 `cache.invalidateByPrefix("home:")` 精确失效首页缓存（不清 SystemInfo 缓存）；返回 `ClearHistoryResult(clearedCount, failedCount, truncated)`。UI 需危险二次确认（默认焦点“取消”），文案如实警示不可撤销，进行中锁防连点，结果 Toast 报真实数量/失败数，全失败绝不报成功。
- **界面分区真实生效**：三态主题（MainActivity 根层收集 `settingsStore.settings` 传 `EmbyTvTheme(darkTheme=...)`，浅色中性灰白 token、焦点框深灰 `0xFF101014`、永不蓝色；`LocalTvPalette` 默认深色与 `EmbyTvColors` 逐字节相同）；界面语言固定为简体中文（仅 `values/` 一套资源，无应用内语言切换，`AppLocale`/`AppLanguage`/`appLanguage` 已移除）；`LocalTvMotionEnabled`（`compositionLocalOf`）控制 `tvFocusable` 动画时长 0/120ms 与 NavHost 转场 None；`titles` 控制首页海报标题与详情简介显示；`homeLayout`/`hideWatched` 见 §4.5；`screenSaverMinutes` 经 `core/settings/IdleSaverController`（注入 clock+scope，单 Job `delay(剩余)` 检查，0=从不取消 Job；Activity 根层按键刷新 `notifyInteraction()` 并在屏保显示时消费按键；`onStop` 暂停隐藏、`onStart` 重置；屏保全屏纯黑遮罩+HH:mm 时钟每分钟刷新纯本地，无网络无蓝色，`PlayerActivity` 不接）。
- **设置页 UI**（`SettingsGroups.kt` 纯函数行构建器 + `SettingsScreenUi.kt` 7 分区双栏）：左侧 212dp 导航（仅标题“设置”并与右侧标题顶部对齐，已移除品牌行绿点+EMBY、7 项 42dp 高、图标用本地 `ImageVector.Builder` 转 HTML SVG path 成 `SettingsHtmlIcons` 不加依赖、网络项右侧“已连接/离线”胶囊、选中页签未聚焦浅中性底 `0x1AFFFFFF`）；右侧顶部栏（27sp 标题 + 内核胶囊按枚举映射文案 `内核 · 自动 → Media3`/`内核 · Media3`/`内核 · mpv` + 副标题 + 本地 HH:mm 时钟每 30s 刷新 + 用户名 + `Build.MODEL · Android {ver}` + 36dp 首字头像品牌渐变 `#5AD1FF→#6A5BFF→#B25BFF`（仅设置页 HTML 原型）；行模型密封类 `SettingsRow.Info/Toggle/Select/Slider/Action`（`displayValue` 预格式化文案如 `+0.3 秒`/`100%`/`30 秒`；info 行静态不可聚焦；危险行红 `#FF5A52`）；弹层用 `Dialog(usePlatformDefaultWidth=false)` 480dp 卡片、选项勾选 `#36C95A` 仅当前值显示、打开时焦点落当前选中项。焦点闭环：初始焦点左侧当前页签；左导航 OK 切页保持左侧、RIGHT 切页并进右侧上次聚焦行（`lastRowKeyBySection`）否则首条可聚焦行；右行 LEFT 回侧栏（滑块行 LEFT/RIGHT 拦截消费调值不跳侧栏、OK 弹提示、BACK 回侧栏）；select 行 OK/RIGHT 弹层；BACK 优先级=关弹层回原行→右行回侧栏→侧栏 `onBack()` 返回。Toast 用页面内自绘浅底深字胶囊（`#F0F0F5` 底 `#101014` 字、1600ms、`SettingsToast(id, text)` 稳定 key 计时）。**同时保留** `SettingsViewModel.events: SharedFlow<SettingsEvent>` 与 `IMAGE_CACHE_CLEARED` 单次发出语义（现有 `events.size` 断言），新增提示一律走 `uiState.toast` 不塞 events。
- **`SettingsViewModel` 契约**：`start()`/`retrySystemInfo()`/`setPlaybackQuality`/`setPreferDirectPlay`/`togglePreferDirectPlay`/`setAutoPlayNext`/`toggleAutoPlayNext`/`setSubtitlePreference`/`clearImageCache()`（3s 冷却+单次事件）/`exportLogs`/`dismissLogExportDialog`/`requestLogout`/`dismissLogoutConfirm`/`confirmLogout` 与 `SettingsUiState` 现有字段全部保留；`start()` 绝不额外发任何其它异步 HTTP（现有未等待的请求计数断言）。新依赖构造参数一律末尾追加纯 JVM 安全默认值（`networkTypeProvider: NetworkTypeProvider = NetworkTypeProvider.NONE`、`searchHistoryStore = InMemorySearchHistoryStore()`），Hilt 显式绑生产实现；`SettingsTest.newViewModel()` 原样编译。所有设置写入零网络零 PlaybackInfo；`requestUpdateCheck()` 纯本地弹窗（真实 VERSION_NAME、Debug/Release、说明未配置在线更新源提示 `adb install -r` 侧载，**绝不伪造“已是最新版本”**）；`openLicenseDialog` 纯本地依赖许可列表（Compose/Media3/Coil/OkHttp/Retrofit/Hilt/kotlinx/DataStore Apache-2.0 + Jellyfin Media3 FFmpeg Decoder GPL-3.0 + libmpv-android 绑定与 mpv 本体 GPL-2.0+ 注明）；切换用户走 `SessionManager.logout()`（失败也清本地、保 DeviceId），与 `signOut` 仅确认文案不同。
- 关于：`BuildConfig.VERSION_NAME`、DeviceId、当前 serverUrl（设置中心账户/网络仍展示服务器信息；关于页已移除服务器分组）；`GET System/Info` 经 `SettingsRepository` 缓存 120s（key `settings:system-info:{serverUrl}`），进入设置页不重复请求，失败仅手动重试。关于页真实值：客户端版本 `{BuildConfig.VERSION_NAME}`（不写死 HTML 的 2.4.1）、播放内核 `Media3 ${MediaLibraryInfo.VERSION} · libmpv-android 1.0.0`（不写死假版本；内核分组另列 `FFmpeg 音频扩展` 行显示 `BuildConfig.JELLYFIN_MEDIA3_FFMPEG_VERSION`）、设备 `${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${SDK_INT})`；导出日志 hint 声称“包含内核版本、轨道选择与解码器信息”由引擎侧补充脱敏 `DiagnosticLog`（Media3 ready 时记内核版本+硬解偏好枚举+当前轨道 codec/language/isExternal 不记 URL；mpv init 后记 `mpv-version` 与 hwdec 选项字符串；绝不输出 token/Authorization/完整头/流 URL）。
- **关于页 HTML 原型还原（emby-about.html）**：关于页已移出设置中心，设置侧栏为 7 分区（播放/视频/音频/字幕/界面/网络/账户），不再含 `SettingsSectionId.ABOUT`；首页顶部栏「设置」旁新增「关于」按钮（`home_action_about`、`LucideIcons.Info`），经独立 NavHost 路由 `AppRoutes.ABOUT` 进入 `feature/settings/AboutRoute.kt` → 全屏 `feature/settings/AboutScreen.kt`（`SettingsViewModel.start()`，`/System/Info` 走 120s 缓存；自带返回圆钮，BACK/OK `popBackStack()` 返回首页）。固定 1920×1080 舞台按 `min(w/1920,h/1080)` 缩放：径向暖橙/冷蓝紫背景 + 压暗遮罩、顶栏 top 56/高 76/标题 64、左栏 480（200 圆角 48 渐变 Emby 图标、应用名/版本行/简介、三个 480×84 按钮：检查更新/开源许可/导出日志）、右栏分组行高 84+上下 120px 固定渐隐遮罩+焦点保持上下 120px 留白+内容 `wrapContentHeight(align=Top, unbounded=true)` 按真实高度测量（内容高=末行 top+84，避免被 800px 视口压缩）、页脚 bottom 32、右上 Toast（right 96/top 158，1.6s）；焦点严格按 `AboutPrototypeModels.kt` 的 `moveAboutFocus`（TOP/LEFT/RIGHT，记忆各区域 index，夹紧不循环，右栏为空跳过）并遵循设置页白卡反色焦点/`LocalTvMotionEnabled=false` 0ms/无蓝色规范。数据全部真实（BuildConfig/版本目录注入、PackageManager 构建日期、`Build`/DisplayMetrics/NetworkInterface/StatFs 经 `AboutDeviceInfoProvider` 本地读取 0 HTTP；关于页右栏仅 应用/播放内核/设备 三组，不再展示服务器行），缺失隐藏；`values/strings.xml` 单语言。**检查更新**必须诚实：`startAboutUpdateCheck()` 1.2s busy 锁定方向键/OK/返回后 Toast 当前版本 + 未配置在线更新源，绝不伪造「已是最新版本」；关于页左栏提供「检查更新 / 开源许可 / 导出日志」三按钮（`about/export_logs` 结果复用 `LogExportResultDialog`）；「清除图片缓存/退出当前账号」行仍在设置「账户」分区（保留 `about/clear_image_cache`、`about/logout` 与既有确认/焦点逻辑）。实现与差异见 `docs/about-prototype.md`。
- **设置页新增负载清单**：普通进入设置页仅 `GET System/Info`（120s 缓存内 0 请求），切到“账户”页签时最多 1 次 `GET Users/{userId}`（120s 缓存内 0 请求）；**进入设置页本身绝不发 `/PlaybackInfo`**、绝不触发播放器重建；网络/连接信息（传输类型、本机 IPv4）来自 `ConnectivityManager`/`NetworkInterface` 纯系统 API 0 HTTP（`NetworkTypeProvider` 接口 `isCellular()/isConnected()/transportLabel()`，companion `NONE` 供 JVM 默认，生产实现包 `runCatching`）；本机 IP 在 `Dispatchers.IO` 查询并缓存。
- 操作：
  - “导出日志”：显式导出脱敏诊断日志（`LogExporter` → `AndroidLogExporter`），按钮进行中显示“正在导出日志…”并禁用 + 原子 in-flight 锁防连点；完成后弹出可 D-pad 聚焦的结果 Dialog（成功显示行数、大小、路径；失败显示中文错误），BACK 关闭 Dialog；导出文件写入 `Download/EmbyTV/embytv-log-<时间戳>.txt`（API 29+）或应用专属外部 Downloads 目录（API 26-28）。
  - “清除图片缓存”：清空 Coil memoryCache + diskCache，Toast 提示，单调时钟 3 秒冷却防连点。
  - “退出当前账号”：二次确认 Dialog（默认焦点在“取消”）→ `SessionManager.logout()`（清会话、清 TtlCache 全量）+ 清 Coil memoryCache → 返回登录页。
- 首页顶部栏：左侧 App 标题/连接状态，右侧“刷新”“搜索”“设置”“退出登录”；海报行按上可到顶栏，顶栏按下去回上次聚焦的海报行（`topBarFocus` 状态 + 记住的 row/item/index + DOWN 拦截）。搜索页确认 IME 关闭后结果网格可聚焦；返回首页恢复原海报焦点。

### 全局焦点、重组与负载终检

- 所有 `LaunchedEffect` 仅使用稳定原始值/ID（`userId`、`itemId`、`libraryId`、`dataVersionForFocus`、`focusRestoreToken`、`openMenu`、`episode.id`、设置页 `selectedSection.id`、`sheetRowKey`、`focusReturnTick` 等），不得把每次重组新建的 lambda/对象当 key；局部数据更新不重复滚动定位或抢焦点。
- 检查全仓库 `while`/`Timer`/`scheduleAtFixedRate`/`postDelayed`/`LaunchedEffect`：不存在的无退避网络重试循环；Media3 进度轮询仅在 release 前移除；mpv 事件驱动；`ProgressReporter` 单一 10s 串行循环，暂停/退出即停；播放器 `onStop` 取消控制层自动隐藏定时。
- `EmbyAuthInterceptor` 对媒体流设置长读超时（120s），对 `Sessions/Playing*` 上报设置 8s 读写超时（失败静默丢弃）。
- `StoreIntegrationTest`（MockWebServer）覆盖：首页↔详情↔首页反复 5 次 TTL 内 Views/Resume/NextUp 仍只请求 1 次；起播设置参数生效且改设置不产生网络；进度 ~10s 一次与 Stopped 单次在 `PlaybackProtectionTest`/`PlaybackEnhancementsTest` 中验证；空页/满页终止条件由 `LibraryViewModelTest` 覆盖；搜索防抖单请求由 `SearchViewModelTest` 覆盖。

### 发布构建配置

- `app/build.gradle.kts` release：`isMinifyEnabled = true`、`isShrinkResources = true`、`signingConfig = signingConfigs.getByName("debug")`（本地默认 keystore，仅侧载测试，不提交生产密钥）。
- `app/proguard-rules.pro`：覆盖 kotlinx.serialization、Retrofit/OkHttp、Media3、Hilt/Dagger、libmpv `dev.jdtech.mpv.MPVLib`、Coil、DataStore 与枚举 keep 规则。
- 安装：`.\gradlew.bat assembleRelease` 后 `adb install -r app/build/outputs/apk/release/app-release.apk`。
- 运行时查询/上报清单（自制 Emby）：
  - 首页冷启动：`GET Users/{id}`（冷启动校验 1 次）+ `Views` 1 + `Resume` 1 + `NextUp` 1 + 前 5 库 `Items` 各 1；共约 8 个 API 请求（+ 图片按 maxWidth=350/1280 懒加载）。
  - 打开详情：电影 1 次 `GET Users/{id}/Items/{itemId}`；剧集 +1 次 `Shows/{seriesId}/Seasons` +1 次 `Shows/{seriesId}/Episodes?SeasonId=...`（全部 60s 缓存）。
  - 起播：`POST Items/{itemId}/PlaybackInfo` 1 次（DirectPlay 失败不再自动请求服务端转码）+ `POST Sessions/Playing` 1 次 + 剧集 `Shows/{seriesId}/Episodes` 1 次（60s 复用）；不再请求 `MediaSegments`；不重复拉详情（走缓存）。
  - 播放 1 分钟：`POST Sessions/Playing/Progress` 约 6 次（每 10 秒 1 次；pause/unpause/seek 额外事件按 1 秒节流合并；失败静默丢弃不重试）；切轨/切集/倍速/画面/字幕/音量/版本切换/本地画质按上节规则（全部本地 0 新增请求）。

## 19. Stage 5 播放核心验收与真机清单（强制）

- 构建与单测：`.\gradlew.bat assembleDebug`、`.\gradlew.bat testDebugUnitTest`；同时确认 APK 内包含 `lib/arm64-v8a/libmpv.so` 与 `lib/armeabi-v7a/libmpv.so`，且不包含 `lib/x86/`、`lib/x86_64/`（`unzip`/`jar tf` 或 apkanalyzer）。
- 真机手动验证清单：
  1. Media3 与 mpv 各自播放 MKV/H.264、H.265、DTS/TrueHD 音轨差异（Media3 DTS/TrueHD 转码，mpv 直放）。
  2. 外挂 srt/ass 字幕：Media3 跳过 ass/ssa，mpv 可加载渲染。
  3. 遥控器长按左右 seek 防抖（500ms 合并一次 seekTo，无 PlaybackInfo）。
  4. 播放中 5 秒自动隐藏控制层；隐藏时按 OK 只唤出控制层；`MEDIA_PLAY_PAUSE` 直接暂停/播放。
  5. 播放中手动双向切换内核 2 次，位置连续、不双发音、PlaybackInfo 与 Playing 各仅 1 次。
  6. DirectPlay 失败不再请求服务端转码：显式内核直接进错误页（可聚焦“重试”“切换内核播放”）；`kernel=AUTO` 时优先本地一次切换 MPV（同 plan/位置，0 新增 PlaybackInfo/Playing），MPV 再失败进错误页。
  7. 切后台（`onStop` 暂停 + 1 次 Progress，不发 Stopped）、返回键/finish/onDestroy 发 Stopped 且释放 Surface 无 crash。
- logcat 过滤 tag：`PlayerActivity`、`PlayerViewModel`、`Media3PlayerEngine`、`MpvPlayerEngine`、`ProgressReporter`，确认日志无 token/密码泄露。

## 20. 播放页 Apple TV 风格原型还原（Stage 6 增量，强制）

- 依据 `emby-player.html`（1920×1080 画布）还原 `PlayerScreen` 控制层；实现集中在 `feature/player/PlayerPrototypeUi.kt`、`PlayerPrototypeModels.kt`、`PlayerScreen.kt`，详细说明与差异见 `docs/player-prototype.md`。视频层/Media3 字幕覆盖层/内核/设置快照一次性读取/播放保护/进度上报契约保持不变，不新增网络请求。
- 等比映射：根 `BoxWithConstraints` 计算 `scale = min(maxWidth/1920, maxHeight/1080)`，所有尺寸/字号按 `原型px × scale` 换算 dp/sp（1080p@xhdpi 宽 960dp → scale 0.5：46px→23sp、88px→44dp、800px→400dp）；HUD 边距取 `max(48dp, 88px*scale)` 左右、`max(32dp, 58px*scale)` 顶、`max(32dp, 56px*scale)` 底（TvOverscan 与原型边距取大）。根背景 `#000000`；令牌 `#F5F5F7`/`#101014`、白 62%/38%、黑 38%、`#36C95A`、`#FF5A52`/`#D92A22`、缓动 `cubic-bezier(0.22,0.9,0.26,1)`，严禁蓝色，不用 RenderEffect；半透明深色 + 1px 内描边近似毛玻璃。`LocalTvMotionEnabled=false` 全部动画 0ms；显式 `TextStyle` 必须带 `HarmonyOsFontFamily`，时间/数值 `fontFeatureSettings="tnum"`。
- 视觉：暂停遮罩（`!isPlaying && isReady && !isBuffering && !isPreparing && !isReloadingStream && error == null`，rgba(0,0,0,.28) 0.3s）；HUD 0↔1 0.3s 淡入淡出，隐藏时不绘制前景不参与焦点；顶部 360px/底部 560px scrim；顶部栏返回/信息圆形按钮 76px（图标 34px）+ 标题 46px/700 + 副标题 26px（由真实 season/episode/seriesName/title 派生）+ 仅真实音轨徽章（**禁止硬编码 4K HDR / Dolby Atmos / 假分辨率**）；底部 meta-row（正在播放/已暂停 · 粗体标题 + tabular 当前/总时长）、60px 进度条（10→14px 轨道、26px knob→1.3×+18% 光晕）、**原型 `.bubble top:76px` 进度气泡**（当前时间 + `+N 秒 / −N 秒`，900ms 后 0.25s 淡出，淡出结束后清空 `seekDeltaSeconds` 从布局移除增量文本与 14dp 间距使气泡收缩为仅当前时间宽度；`LocalTvMotionEnabled=false` 立即移除；新 seek 经 `seekDeltaToken` 取消旧清理）、底部圆形按钮统一 88/36px、间距 26px（剧集：上一集 / 播放暂停 / 下一集 / 字幕 / 音轨 / 画面 / 更多，上一集与下一集紧邻播放暂停左右两侧；非剧集：播放暂停 / 字幕 / 音轨 / 画面 / 更多；无相邻集或切集中时对应按钮置灰但仍可聚焦不触发；focus 1.08× + 白底深字 + zIndex 置顶）；缓冲圈 96px/8px 白 20% 底环 + 110° 旋转弧（1s linear，无文字，`contentDescription`，条件 `isBuffering||isPreparing||isReloadingStream||isTrackSwitching`）；Toast 顶部居中 1600ms（`values*` 简体中文资源）；已移除跳过片头胶囊（`PlayerSkipIntroButton` 与 `player_skip_intro`/`player_fallback_notice` 文案删除），下一集提示卡与错误页 `TvScreen` 保留。
- 右侧滑出面板：全屏 `rgba(0,0,0,.38)` 遮罩 + 贴右 800px 全高面板（padding 70/60/60、Opaque `#1A1A1F`、左 1px 白 10% 线、translateX 104%→0 0.38s）；头部 44px 标题 + 24px 副标题；行 min-height 92px / padding 14×28 / radius 24 / 间距 4 / 名称 32px / tag 19px / 右侧值 26px tabular + 30px 对勾（当前项常驻，否则占位透明）；danger `#FF5A52`（聚焦 `#D92A22`）；焦点背景/文字/desc/tag/对勾全部 200ms `PlayerProtoEase` 同步动画（禁止瞬切白底白字/黑底黑字）。**面板为模态层**：打开任一侧边面板（更多/音轨/字幕/选集/章节/版本/画质等）时不组合底层 `PlayerHud`（顶部返回/标题/JPBD 徽章/右上信息按钮、底部进度条/时间/dock 按钮、“...”按钮全部隐藏且不可聚焦），同时隐藏播放信息浮层与 Toast、面板背景不透明（不得透出底层文字/进度条），焦点仅在面板内；BACK/选择后关闭恢复原 HUD 与触发按钮焦点。**字幕避让**：`EngineConfigMappers.media3SubtitleBottomPadding(position, controlsVisible)` 在 HUD 可见且底部字幕时提高至 0.40（隐藏恢复 0.08、顶部保持 0.80）；面板打开时 Media3 字幕容器右侧收缩面板宽度，不与面板或残留控件重叠。**字幕面板严格单选**：纯函数 `buildSubtitleTrackChoices(tracks, selected)` 至多一个轨道选中，“关闭字幕”仅 `selectedSubtitleTrack == null` 选中；`Media3PlayerEngine.syncTracks` 必须为每条轨道分配唯一 Emby 索引（匹配 → 未消费流顺序 → 唯一合成负索引，禁止以组内 `trackIndex` 回退导致多条同为 0 而全勾）。**上一集/下一集**：入口仅位于底部圆形按钮区播放暂停两侧（剧集 7 键：上一集 / 播放暂停 / 下一集 / 字幕 / 音轨 / 画面 / 更多；非剧集 5 键无这两个按钮），使用纯函数 `episodeNeighborAvailability(episodes, currentEpisodeId)` 计算可用性；不可用或切集中时按钮保持可聚焦但置灰且 onClick 为空，不得触发切集；更多面板不再包含上一集/下一集行。底部 meta-row 不再重复显示“正在播放 · 片名”，仅保留进度条与时间；顶部标题/副标题不变。
- 播放信息浮层：右上 top 152px/right 88px/宽 640px（padding 30×34，radius 30，`rgba(26,26,31,.78)`，显隐 opacity 0.26s + translateY -12px→0 0.3s），头部“播放信息”+ 内核胶囊（Media3/mpv）；只展示真实字段：内核、解码方式（`isDirectPlay` null 隐藏）、倍速、画面比例（FIT/ZOOM）、音轨（无选中隐藏）、字幕（关闭/名称）、帧率（`videoFrameRate>0`）、真实分辨率（`videoWidth>0 && videoHeight>0`，来自引擎 `videoWidth/videoHeight`）、视频编码（`videoCodec` 非空）、音频编码（`audioCodec` 非空）、进度/时长（`durationMs>0`）、渲染表面（surface_view/texture_view）、刷新率模式；**不显示解码器名/HDR/码率/丢帧，不伪造 4K HDR、Dolby Atmos 徽章、假分辨率或睡眠定时**。
- 焦点与按键（三区域 `PlayerFocusArea.TOP/BAR/CONTROLS`，显式 `FocusRequester` + 根 `onPreviewKeyEvent`，纯逻辑见 `PlayerPrototypeModels.kt`）：HUD 显示/唤醒后初始焦点 BAR；UP：CONTROLS→BAR、BAR→TOP(0)、TOP 不动；DOWN：TOP→BAR、BAR→CONTROLS(0)、CONTROLS 不动；LEFT/RIGHT：TOP/CONTROLS 夹紧移动，BAR 仅 KeyDown 预览 seek ±`seekStepMs`（沿用 `SeekDebouncer` 500ms 与零 PlaybackInfo）；OK：TOP 返回=退出、信息=切换浮层，BAR=播放/暂停，CONTROLS=触发按钮；BACK 优先级：错误页退出→关闭信息浮层→关闭面板并恢复触发按钮焦点→取消下一集提示→焦点回 BAR→隐藏 HUD(`PlayerViewModel.hideControls()`)→退出播放。HUD 隐藏时 `PlayerActivity.onKeyDown` 对方向键/OK 只唤醒并消费（不穿透 seek/播放），`MEDIA_PLAY_PAUSE` 直接切换暂停/播放，BACK 交 BackHandler。**播放页焦点视觉为原型例外**：白卡反色背景/文字 + scale（圆形 1.08、面板行 1.015），无全局 2dp 白框/蓝框/水波纹，不改全局 `TvFocusable`/`TvScreen`/主题默认值。
- 自动隐藏保持 `PlayerViewModel.CONTROLS_AUTO_HIDE_MILLIS = 5_000L`（不改原型 4s，`PlayerAutoHideTest` 必须通过）；播放开始/唤醒重置，位置更新不重置；暂停、缓冲/准备/重载/切轨、面板、下一集提示期间取消计时，缓冲结束且仍播放时重新计时。
- 真实能力映射：主按钮 `togglePlayPause`+Toast；字幕面板 = 真实轨道（末尾“关闭字幕”）+ 实时调节行（延迟 ±0.1s、字号 ±10%、位置、样式、mpv ASS 覆盖）；音轨面板 = 真实轨道 + 实时调节行（音量 ±5%、静音、mpv 音频延迟 ±50ms）；画面与倍速面板 = 10 档真实 `PLAYBACK_SPEEDS`（0.25–4.0）+ 画面比例 AUTO/16:9/4:3/ORIGINAL + FIT/ZOOM + 缩放 ±5%（右侧显示当前 `videoZoomPercent`），全部本地零网络 + Toast；更多面板 = 播放信息（已显示/已隐藏）、播放内核（`switchEngine()`+Toast“已切换到 {内核}，正在重新加载”）、播放版本（`availableVersions.size > 1` 时显示当前版本名，进入 `PlayerMenu.VERSIONS`；仅列可本地直放版本，选中调 `selectMediaSource` + Toast，当前版本提示“当前已在使用”）、画质与解码（进入 `PlayerMenu.QUALITY`：硬解/自动/软解、Media3 分辨率上限、缓冲策略、mpv tone mapping/缩放算法、音频声道、直通、夜间压缩；实时或本地重建 + 面板内当前值）、选集、章节、退出播放（danger→`onBack`）；上一集/下一集入口仅在底部圆形按钮区（不放入更多面板），并响应遥控器 `KEYCODE_MEDIA_PREVIOUS/NEXT`；不实现假睡眠定时。`PlayerMenu` 末尾追加 `SUBTITLES/AUDIO/AV/MORE/VERSIONS/QUALITY` 并保留旧枚举值；`openMenu(EPISODES)` 仍触发加载；`PlayerSessionState/PlayerUiState` 追加 `seasonNumber/episodeNumber` 及实时调节/版本/统计字段；字幕面板新增“在线搜索字幕”（`sub:online`）入口与 `PlayerSubtitleSearchDialog`；设置页账户“元数据与评分”组新增 OpenSubtitles API Key 行；`PlayerScreen` 在进度条焦点长按右键 2×（松开恢复）、长按左键连续回退预览。
- 图标：播放页统一使用本地 `PhosphorBoldIcons`（新增 `CaretLeft`、`CaretDown`、`Info`、`SpeakerHigh`、`Monitor`、`DotsThree`，256 viewport 本地离线路径），禁止 `material-icons-extended` 与运行时下载；全部新增文案位于 `values/strings.xml`（仅简体中文资源；`ResourceStringsCompletenessTest` 通过）；`PlayerPrototypeModelsTest` 覆盖焦点移动、面板选项/当前项、播放信息真实行、seek 增量、副标题派生，`PlayerAutoHideTest` 等既有单测全绿。
- 轨道下拉弹层（`emby-dialog.html`）：字幕/音轨面板首行改为触发器行（key `subtitle:select` / `audio:select`，右侧 `CaretDown`，标题=当前选中轨道名或占位），画面与倍速面板的倍速/画面比例也改为同款触发器行（key `av:speed:select` / `av:aspect:select`，标题=当前倍速文案/当前画面比例文案，选项来自 `avSpeedSelectOptions` / `avAspectSelectOptions`，`PlayerTrackChoice.avChoice` 携带 `PlayerAvChoice`；选择后仅关闭弹层、面板保持打开并 Toast，FIT/ZOOM 与缩放行仍保留为普通行；AV 面板初始焦点为倍速触发器），原平铺轨道列表收进锚定下拉弹层（与触发器同宽、距触发器 12px、默认向下/下方不足向上翻转、两侧不足取大侧、限高 560px、内部按焦点 24px padding 平移滚动 + 仅隐藏侧 22px 渐隐）；弹层表面 `#26262B` + 1px 白 10% 描边 + 阴影近似模糊。纯函数 `subtitleSelectOptions`（不含“关闭字幕”）、`audioSelectOptions`、`initialSelectOptionIndex`、`moveSelectIndexByDirection`、`selectOptionHeight/selectContentHeight/selectOptionTop/selectDropdownContentHeight`、`computeSelectDropdownGeometry`、`computeSelectScroll` 位于 `PlayerPrototypeModels.kt`，测试在 `PlayerPrototypeModelsTest`；`buildAudioChoices` 按 `engineId+embyIndex` 精确选中。面板顺序：字幕 `subtitle:select` → `subtitle:off`（普通行，选中条件 `selectedSubtitleTrack == null`）→ 调节行；音轨 `audio:select` → 调节行；`initialPlayerPanelKey` 返回触发器。下拉打开时触发器原位变白卡激活态副本（不缩放），焦点经独立 `selectFocusRequesters` 进入弹层；UP/DOWN 夹紧、OK 选择（`selectSubtitleTrack`/`selectAudioTrack` + Toast，仅关弹层不关面板并回焦触发器）、LEFT/RIGHT 吞掉、BACK 最优先仅关弹层；无选项时显示 `player_track_select_empty` 空态。新文案 `player_audio_select_placeholder`（音轨占位，字幕占位沿用 `player_subtitle_off`）、`player_track_select_empty` 均已入 `values/strings.xml`。
- 验证：真机/模拟器按 `docs/player-prototype.md` 自检顶部栏/徽章/信息按钮、meta/进度条/气泡、底部统一 88px 圆形按钮（剧集 7 键含播放两侧上一集/下一集、非剧集 5 键）、右侧面板滑入遮罩/对勾/danger、信息浮层（含真实分辨率/编码统计）、Toast、暂停遮罩、缓冲圈、三区 D-pad+OK+BACK、HUD 自动隐藏/唤醒、实时字幕/音量/倍速/比例/缩放、本地版本切换、画质解码面板、上一集/下一集、下一集/错误页/横竖屏/切内核回归；构建单测仅 GitHub Actions，推送后经代理核对 `head_sha` 匹配且 `conclusion=success`，再经 gh-proxy.com 下载 APK。

## 21. 媒体详情页 Apple TV 原型重写与 TMDB 数据源（强制）

- 依据 `emby-media-detail.html`（1920×1080 设计 px × scale；1080p@xhdpi 960×540dp）原生重写 `feature/detail/`（`DetailScreen.kt`、`DetailPrototypeModels.kt`、`DetailViewModel.kt`、`DetailUiState.kt`），不嵌入 WebView、不照搬 DOM/CSS/JS；详细说明与 Key 配置见 `docs/media-detail-tmdb.md`。
- **元数据来源**：`core/tmdb/`（`TmdbModels.kt` / `TmdbRepository.kt` / `TmdbConfig.kt`）以独立 OkHttp/Retrofit 栈（无 Emby base/auth/logging 拦截器，绝不向 TMDB 发送 Emby token、绝不记录 key 或 URL）访问 TMDB v3：`ProviderIds.Tmdb` 优先，缺失时按片名+年份 `/3/search/tv|movie?language=zh-CN` 匹配；详情 `/3/tv|movie/{id}?append_to_response=credits,external_ids,content_ratings|release_dates,images&language=zh-CN`；分集 `/3/tv/{id}/season/{n}?language=zh-CN`；图片 base 来自 `/3/configuration` 的 `images.secure_base_url`（w1280/w500/w185），无图回退 Emby 带 maxWidth 图片或黑色/中性占位（不出现彩色渐变占位）。TMDB 请求全部走 `ExternalRequestLimiter` Semaphore(2) 与持久化 `TmdbCacheStore`（`filesDir/external_cache/tmdb_v1.json`，`version=1`，最多 500 条 LRU，写入使用墙钟 `WallClock` 计算 `storedAt/expiresAt`）；config/detail/search/season 全部 **24h 从写入时刻起算、读取不续期**，进程/设备重启后按剩余有效期命中，损坏/版本不匹配文件静默重建；失败不缓存不重试；`TmdbDataSource.invalidateCache()` 为 `suspend`，保存/清除 Key 时清空内存并删除磁盘文件；焦点移动/版本切换/复制不发请求。
- **Key 配置（设置页输入）**：设置页“账户”分区“元数据与评分”分组含 `sources/tmdb_key`、`sources/mdblist_key`、`sources/opensubtitles_key` 三个 Action 行（仅显示已配置/未配置，绝不回显 Key）。OK 打开按 `emby-input-dialog.html` 重做的 `ApiKeyEditorDialog`（见 `docs/api-key-dialog.md`）：`BasicTextField` 承接真实系统输入法/遥控 App 键盘/粘贴，默认掩码 + 眼睛按钮/OK 切换明文；打开即焦点落输入框且光标置末尾；TMDB 32 位严格校验十六进制 `0-9a-fA-F`，MDBList 25 位与 OpenSubtitles 16 位校验字母/数字/`_`/`-`（`[A-Za-z0-9_-]`），按空→非法字符→长度在保存（或在输入框按 OK）时报错，输入过程只更新计数并清除旧错；输入先 trim 首尾空白再套用长度上限（避免粘贴空白占满上限截断 Key），空值不再清除；已配置时按钮行有次级「清除」按钮，按下即清除并关闭+Toast；合法保存自动 trim、关闭弹窗并 Toast「已保存」；取消/BACK 不落盘；打开期间在 Dialog 窗口内自绘全屏 50% 黑遮罩、底板为不透明 `#26262B`（不依赖 `Modifier.blur`/Android 12+，同时清除底层设置页焦点避免残留白卡高亮）；纯逻辑与焦点模型在 `ApiKeyDialogModels.kt`（`ApiKeyDialogModelsTest`、`SettingsTest` 覆盖）。三个 Key 分别存独立 DataStore：`emby_tmdb_config`（`tmdb_api_key`）、`emby_mdblist_config`（`mdblist_api_key`）与字幕 Key；不由 `SettingsStore.resetToDefaults()` 或退出登录清除；解析顺序运行时 DataStore > `BuildConfig` 注入（Gradle 属性/环境变量，默认空、绝不硬编码或提交真实密钥）；空 key 时对应客户端 `isConfigured()==false` 不发请求。保存/清除时调用 `TmdbDataSource.invalidateCache()` / `MdblistDataSource.invalidateCache()` 清除 `tmdb:`/`mdblist:` 缓存，详情页下次进入/刷新读取新 Key，不影响正在播放会话。v3 TMDB key 走 `api_key` 查询参数，v4 JWT 只走 `Authorization: Bearer`；MDBList 仅走 `apikey` 查询参数。
- **评分（MDBList 聚合 + 诚实降级）**：`core/mdblist/` 独立客户端/仓储（独立 OkHttp/Retrofit，不带 Emby 拦截器/日志；Key 仅走 `apikey` 查询参数，绝不记录 Key/完整 URL/异常消息；`/imdb/{movie|show}/{id}` 优先、失败回退 `/tmdb/...`，缺 ProviderIds 时用 TMDB 搜索 id 回退；`app/build.gradle.kts` 可注入 `MDBLIST_API_KEY`，空值禁用；结果入持久化 `MdblistCacheStore`（`filesDir/external_cache/mdblist_v1.json`，`version=1`，最多 500 条 LRU，24h 从写入时刻起算、读取不续期、跨重启保留；仅 `ratings.hasAny` 写入，失败/404 不缓存；`MdblistDataSource.invalidateCache()` 为 `suspend`，保存/清除 Key 时清空内存并删除磁盘文件；与 TMDB 请求并行互不阻塞）。`mapMdblistRatings()` 解析 `ratings` 数组，固定顺序 IMDb(10)/TMDB(10)/烂番茄(%)/M站(/100)，各 source 独立、value 缺失回退 score、0/无效/缺失整项隐藏。`mergeDetailRatings()` 优先级 MDBList > TMDB `vote_average`（仅 tmdb 项缺失时）> Emby `CommunityRating`/`CriticRating` 最终回退（M站无 Emby 回退）；首屏评分行与详情面板评分网格共用同一份 `hero.ratings`，切版本/焦点移动不重发请求。
- **Emby 仍为源**：`MediaSources`（版本列表、分辨率/帧率/编码/HDR/色彩空间/色彩范围/音频/大小/容器/内封+外挂字幕计数；剧集每集 `MediaSources[0].Size` 为真实“当集大小”；`EmbyApi.getEpisodes` Fields 增加 `MediaSources`）、`UserData`（已看/进度）、播放写操作、详情/季/集 60s 缓存、`flatMapLatest` 季切换、seq 防陈旧、本地更新与精确失效、错误页手动重试均保留。TMDB 异步补充不阻塞 Emby 加载，失败只隐藏字段。**收藏与分享功能已移除**（`toggleFavorite`/`setFavorite`/`markFavorite`/`markUnfavorite` 及顶栏入口删除）。
- **下方布局修复（P0）**：下方内容不再以 `padding(top=852)` 直接放在受约束的舞台 `Box` 子项位置；由自定义 `Layout` 以 `Constraints(maxHeight = Infinity)` 测量完整内容高度并把内容放置到 `(852 - scrollOffset)`，通过 `onSizeChanged`/`onGloballyPositioned` 获取实际内容高度与每行顶部偏移用于滚动（当前行标题对齐 y=168，末行底部距屏幕下沿 140 设计 px，`BELOW_BOTTOM_PAD=0`）；深色渐变/底色由全舞台 `drawBehind` 层绘制，从下方内容顶部（随滚动）到屏幕底部始终覆盖 `#0A0A0D`；缺失的行不占位，后续行按顺序上移并用 56px 间隔；舞台根仍 `clipToBounds`。详情信息行在任何 Emby 关于/媒体规格/评分可用时均渲染（不因 TMDB 缺失消失），完全无数据项才隐藏。剧集详情页“媒体信息”的视频/音频/容器/字幕规格取自当集 `EpisodeInfo.mediaSource`（由集列表 `MediaSources[0]` 完整映射，含 fallback id），仅在当集缺失时回退到剧集自身 `mediaSources`；`当集大小` 仍取当集真实大小，避免仅显示文件大小而偶现缺少规格。
- **页面结构**：全幅背景（左+底双层压暗 + 右下署名局部暗化遮罩）；固定顶栏（返回胶囊 + 设置 64px 圆形毛玻璃，已移除收藏/分享入口）；首屏标题区（kicker、92/700 片名、原名、4K/HDR/分级徽标+元数据行、四源评分只读行、最多 3 行简介、仅“播放”主按钮（三点“更多”按钮暂时移除，无占位交互），播放文案按 UserData 为 播放/重新播放/继续播放·简短进度（或集号）：**主按钮绝不显示完整文件名/容器后缀/发布组**，`buildPlayButtonLabel(mode, progressMs, durationMs, versionName)` 纯函数生成，按钮宽度受限 `maxLines=1` 省略；观看中底部 6px 绿色 `#36C95A` 进度条）；右侧署名只读区（标签与值同字号同行高顶部对齐、值换行省略，局部渐变暗化保证亮背景可读）；下方内容 top 852（剧集：选集行 420×236 卡片 + 季下拉胶囊；电影：播放版本行 460×150 卡片，内部左右两列：左列标题占满宽度最多两行省略 + 第二行技术信息单行省略，右列纵排分辨率与“当前”徽标；演职人员 176 圆头像行：`buildCastUi` 按 TMDB person id（缺失规范姓名）去重并合并多职务为一条，TMDB crew profilePath 同样映射头像、缺图统一 Lucide User 剪影，“演职人员 N 人”恒等于去重卡片数且始终显示；详情信息面板 1728 宽圆角 28 单一焦点项，高度按 `detailInfoCardHeightPx` 自适应且不少于 220 设计 px 并同步 `detailBelowRows(..., infoCardHeightPx)` 滚动计算，OK 复制 `buildDetailCopyText` 文本并提示“已复制详情信息”，“按 OK 复制”提示仅由 `shouldShowDetailCopyHint(focus.area, sheetOpen)` 在 INFO 聚焦且无季弹层时显示，剧集当集大小随选集焦点刷新、离开保持；色彩空间经 `formatColorSpace` 统一为 `BT.709`/`BT.2020`/`SMPTE 2084`）。集/版本/演职人员行为自绘横向滚动（焦点卡片两侧 56px、右侧 40px 渐隐常驻、滚动后左侧 96px 渐隐）与白环图片焦点；版本信息卡白底黑字；顶栏/圆按钮/信息卡按原型白卡黑字；无蓝色/默认水波纹。
- **焦点与按键**：区域顺序 `TOP → ACTIONS → [SEASON] → 选集/播放版本 → CAST → INFO`（缺失区域跳过），上下不循环、左右夹紧、回到顶栏/按钮行恢复上次索引，返回键逐级回上一区域、顶栏时返回上一页；初始焦点“播放”；顶栏仅返回（索引 0）与设置（索引 1，跳转 settings 路由），`detailAreaItemCount(TOP) = 2`、`detailAreaItemCount(ACTIONS) = 1`（仅播放按钮，无更多按钮）；OK 执行返回/设置/播放（影视传 itemId + 选中集或选中版本 mediaSourceId）/打开季弹层（遮罩+模糊、焦点锁定、底层焦点清除、选中后回季胶囊并 Toast“已切换到：第 N 季”，默认定位有进度集否则第 1 集）/播放该集/切换版本（同步徽标与媒体信息过渡、Toast“已切换到/当前已在使用”）/演职人员 Toast/复制详情。**收藏与分享入口及逻辑已移除**（不发送 `FavoriteItems`、不调系统分享）。焦点移动零网络、不重建整页（唯一例外：当集大小文本刷新）。
- **视觉/动画**：`LocalTvMotionEnabled=false` 所有过渡 0ms；显式 TextStyle 必须带 `HarmonyOsFontFamily`；Toast 右下角 right 96 / bottom 64 设计 px 停留 1.6s；界面无按键提示条；本地 `LucideIcons` 中不再使用 Star/Share（收藏/分享已移除），保留 MoreHorizontal/ChevronDown/Check/User 等，不引入 material-icons-extended/运行时下载。
- **文案与测试**：所有新增文案进 `values/strings.xml`（仅简体中文资源）；纯逻辑（焦点顺序/移动、评分过滤格式、格式器、播放按钮状态、季集合并、媒体规格分组、复制文本、TMDB DTO 映射/Key 解析）均有 JVM 单测（`DetailPrototypeModelsTest`、`TmdbRepositoryTest`、扩充的 `DetailViewModelTest`），原有详情/其他页面测试保持通过。
- **相关推荐（TMDB，强制）**：详情页下方区域在演职人员之后、详情信息之前渲染横向「相关推荐」行（`DetailFocusArea.RECOMMENDATIONS`，420×380 横版剧照卡：`backdrop_path` 优先 `poster_path` 的 w500 图 + 中性占位首字、类型角标、片名、年份 · 类型 · 评分、两行简介）；单集详情复用所属剧集的 TMDB 推荐。TMDB 详情请求 `append_to_response` 附带 `recommendations`（`TmdbMetadata.recommendations`，过滤 adult/无效/无标题/自身，按 `mediaType:id` 去重，最多 12 条，随 `TmdbCacheStore` 详情缓存（24h）保存；为空时仅再请求一次 `/3/{type}/{id}/similar` 兜底并随元数据缓存）；未配置 Key 或失败整行隐藏、不阻塞页面。点击推荐卡时（防连点，Toast「正在媒体库中查找…」）由 `DetailRepository.findLibraryItemForRecommendation` 在 Emby 中查找：优先 `GET Users/{userId}/Items?AnyProviderIdEquals=tmdb.{id}`（`IncludeItemTypes=Movie|Series`），异常/为空/类型不符回退 `searchItems` 标题与原名搜索并用 `RecommendationMatcher` 按类型 + 年份 ±1 匹配；命中写 `recommendationOpenItemId` 经路由 `onOpenItem` 打开对应详情，确认未找到 Toast「媒体库中未找到该片」，失败 Toast「查找失败，请稍后重试」；命中缓存 10 分钟、确认未找到缓存 2 分钟（key `detail:recommendation-match:{userId}:{type}:{tmdbId}`），失败不缓存、不自动重试、不预取、不触发 `PlaybackInfo`；`detailBelowRowAreas`/`detailFocusAreas` 带 `hasRecommendations` 参数保持 `TOP → ACTIONS → [SEASON] → 选集/版本 → CAST → RECOMMENDATIONS → INFO`。

## 22. 搜索页 Apple TV 风格原型还原（emby-search.html，强制）

- 依据 `emby-search.html`（1920×1080 画布）原生重写 `feature/search/SearchScreen.kt`；纯逻辑集中在 `SearchPrototypeModels.kt`（`SearchPrototypeModelsTest`），详细说明与差异见 `docs/search-prototype.md`。视觉例外仅作用于 `SearchScreen` 及其同文件私有组件（不改全局 `TvFocusable/TvScreen/主题`）；**不做人物搜索**：筛选保持全部/电影/电视剧三项（`SearchFilter` 不变，`ALL=Movie,Series`），原型的「人物」筛选/头像行/副行不实现。
- 舞台与布局：搜索页为一级 Tab 页（无返回胶囊/无独立二级顶栏，不跨 feature 依赖）：`BoxWithConstraints` 按 `min(w/1920,h/1080)` 建立 `SearchMetrics`（安全边距 `max(48dp,96px*scale)`）；背景与媒体库/最近播放一致的暖橙+蓝灰径向舞台；固定层为顶部 390px 深色渐变压暗（无硬边不透明黑色板）：一级顶栏 56/72（服务器胶囊 + 首页/媒体库/搜索/最近播放页签，当前搜索 + 刷新/设置圆钮，7 项）、搜索栏 152/88（搜索框 1200×88 + 语音圆钮 88）、筛选行 268/60（当前项白底黑字，焦点在本行时当前项半透明白底）；90px 顶部渐隐遮罩仅当内容上移时出现。内容 top 368：最佳匹配 560×315（仅「全部」）、电影/电视剧 380×214、最近搜索胶囊（最多 8 条 + 清空历史）；行头 38/700 + 24/500 计数（仅当前行激活显示），焦点行标题固定 y=420，内容底部留 140，横向 `rowShift` 焦点卡片两侧留 56（右 40 / 左 96 渐隐）；`LocalTvMotionEnabled=false` 全部 0ms；显式 TextStyle 带 `HarmonyOsFontFamily`。
- 焦点/按键（`moveSearchFocus`/`searchTopAction`/`searchBackFocus`）：`TOP(7 项) → SEARCH → FILTER → RECENT/BEST/MOVIE/SHOW 或 MESSAGE`，上下跨区域夹紧不循环并记忆各区上次 index（UP 默认落当前搜索页签），左右夹紧；搜索框聚焦时左右只在「搜索框|语音」切换；OK：顶栏服务器/首页/媒体库（首个库，经 `SearchViewModel` + `HomeRepository.getLibraryViews` 120s 缓存；无库 Toast「暂无媒体库」）/搜索（Toast「已在搜索」）/最近播放/刷新（Toast「已刷新搜索」+ `SearchViewModel.refresh()` 重发当前查询并刷新媒体库）/设置、语音（Toast「语音搜索暂不可用」，不伪造识别）/筛选/最近搜索（回填并触发原查询）/清空历史（`clearHistory` 真实条数 Toast）/打开条目（`onResultItemClick` 记录历史）/重试/清空搜索；搜索框短按 OK 打开屏幕软键盘，**长按 OK（≥500ms）唤起系统 IME**；透明 `BasicTextField` 接收原生输入/粘贴/退格，500ms 防抖与空查询零请求契约不变；硬件 BACK：软键盘打开先关闭，否则 `searchBackFocus` 回到顶栏搜索页签，顶栏再回首页（`popBackStack(HOME,false)`）；物理键盘 Escape 逐级回退区域；`SearchUiState` 追加 `serverName/libraries`。
- 屏幕软键盘：居中面板 1150 宽/圆角 40/`rgba(38,38,43,.82)`，预览行 + QWERTY/ASDF/ZXCV 与数字两页 + 功能行（123/ABC、空格、删除、清空、完成）；`moveKbFocus` 左右夹紧、上下按比例映射列；`pressKbKey` 实时更新查询；焦点锁在键盘内、底层焦点清除；完成/BACK 关闭并回焦搜索框。
- 数据：`GET Users/{userId}/Items` 追加 `StartIndex` 与 `Fields=PrimaryImageAspectRatio,Genres,ProductionYear`（`EmbyApi.SEARCH_FIELDS`）；`LibraryRepository.search(...)` 返回 `SearchPage(items,totalRecordCount)`；`GridItem` 追加 `productionYear/genres/thumbTag`；`EmbyImageUrlBuilder.thumb(...)` 输出 `/Items/{id}/Images/Thumb`，无 Thumb tag 回退 Primary；`SearchViewModel.loadMore()` 在 `hasMore && !isSearching && !isLoadingMore` 时按 `nextStartIndex` 预取下一页、按 id 去重追加、单请求锁、查询/筛选变化丢弃旧页；焦点进入结果行末尾 4 项内触发预取。错误/空态/加载态沿用既有文案（`searchErrorTextRes` 等），结果卡片与空/错误/重试/清空按钮均 D-pad 可聚焦；`SearchRoute` 增加 `onOpenSettings` 接入 `AppRoutes.SETTINGS`；新增 `LucideIcons.Mic`，所有新文案进 `values/strings.xml`；`SearchViewModelTest` 更新精确 URL 断言并新增分页/去重/锁/陈旧页/空查询用例。

## 23. 启动页 Apple TV 风格原型还原（emby-splash.html，强制）

- 依据 `emby-splash.html`（1920×1080 画布）原生重建冷启动启动页；实现集中在 `feature/splash/`（`SplashScreen.kt`、`SplashViewModel.kt`、`SplashPrototypeModels.kt`），详细说明与差异见 `docs/splash-prototype.md`。视觉例外仅作用于此页（固定深色，不随浅色主题变化，不改全局 `TvFocusable/TvScreen/主题`）；原 `navigation/SessionRestoreScreens.kt` 与 `session_restore_*` 文案移除，`SessionManager.start()` 仍在 `EmbyTvApplication.onCreate` 仅调用一次。
- **六态（无 update）**：`boot`（固定 1.4s 品牌动画）→ `connect`（仅真实 token 校验 `restoreState=Checking` 时显示服务器名+地址；boot 期间已完成则直接 `ready`）→ `ready`（成功徽章 +「欢迎回来，{userName}」1.2s 自动进首页）/ `fail`（警示徽章 + 服务器名 · 地址 · 短错误 +「重试」「切换服务器」）/ `auth`（401 清会话后 spinner「登录已过期」1.4s 自动进登录）/ `first`（无会话且已保存服务器为空，56/700 标题 +「添加服务器」）；无会话但已保存服务器非空时 boot 后直接交给登录页（不显示 `first`）。**不实现 `update`/「前往更新」**：服务器无最低客户端版本字段且未配置在线更新源，不伪造版本或商店跳转；无演示数字键/`?state=` 参数。
- 布局/视觉：`BoxWithConstraints` 按 `min(w/1920,h/1080)` 建 `SplashMetrics`；黑底 + `rgba(82,181,75,.10)→rgba(34,44,66,.08)@42%→透明` 居中径向光晕（1.1s 淡入，圆形近似椭圆）；logo 176（本地手写原型双菱形 `#52B54B` + 绿色柔光近似 drop-shadow，150ms 延迟后 opacity/scale .92→1 700ms）、名称「Emby」44/600 `.04em`（+120ms 淡入上移 8→0 500ms）、面板固定 1000×300 距名称 48（900ms 后淡入上移 14→0 340ms，模式切换重放 340ms，其余部分不动）；spinner 56/5px/白 90° 弧 900ms linear；徽章 96（警示 `rgba(255,90,82,.14)` 底 + 2px `rgba(255,90,82,.5)` 环 + `#FF5A52` 图标；成功 `rgba(54,201,90,.16)` 底 + 2px `rgba(54,201,90,.55)` 环 + `#36C95A` 对勾，图标 48）；按钮高 84/最小宽 320/圆角 999/30·600/间距 20，primary 白 24%、secondary 白 14%；焦点白卡 `#F5F5F7`/`#101014`、1.06、4px 白 42% 外环 + 投影；页脚 bottom 56 居中 22/500 30% 白 `Emby for Android TV · {BuildConfig.VERSION_NAME}`；顶部居中 Toast（top 60、奶白胶囊 26/600、1.6s、上移淡入淡出）；`LocalTvMotionEnabled=false` 过渡 0ms（状态停留时序与 spinner 不停）；显式 TextStyle 带 `HarmonyOsFontFamily`。
- 焦点/按键（`SplashPrototypeModels.kt`）：仅 `first`（添加服务器）与 `fail`（重试、切换服务器）有按钮，左右夹紧、上下不动、初始焦点主按钮；自动状态无焦点且方向/OK 不响应不穿透；返回键 `first` 仅 Toast「已在启动首页」、`fail` 等同「切换服务器」、自动状态忽略，`BackHandler` 全状态消费不退出应用；单一根 `focusable()` + `onPreviewKeyEvent` 手动焦点，无 ripple/无蓝色；指针点击按钮聚焦并触发。
- 数据与超时：`SessionManager.launchSession: StateFlow<LaunchSessionState>`（`Loading/None/Saved(session)`，校验前发布，401 清会话后仍保留启动来源）与 `launchExpired: StateFlow<Boolean>`（401 标记，避免把校验成功但 auth 尚未发布的瞬态误报为登录过期）；`SessionManager` 构造追加默认参数 `LaunchTimeouts(connectMillis=8_000, overallMillis=12_000)`，冷启动校验用外层 `withTimeoutOrNull(overall)` + 内层 `withTimeoutOrNull(connect)`，超时取消请求并落 `Failed(AuthError.Timeout)`；`retrySessionVerification()` 仍只在 `Failed` 时工作并受同样超时约束。`SplashViewModel` 仅注入 `SessionManager`/`SavedServerStore`（0 网络直连），Activity 级 `hiltViewModel` 配置变化不重播、进程重建重走启动流程；`MainActivity` 在 `launchFinished=false` 时只渲染 `SplashScreen`，完成后按 `authState` 进 `EmbyTvNavHost` 或 `LoginRoute(loginEpoch)`（不再被 `restoreState` 阻塞）。
- 文案/图标/测试：所有新文案进 `values/strings.xml`（`splash_*`）；`SplashIcons` 本地手写原型 Emby 双菱形/警示/对勾并登记 `docs/icon-sources.md`；`SplashPrototypeModelsTest`、`SplashViewModelTest`（有效会话 connect/跳过 connect→ready、失败不自动重试+重试恢复、401→auth、first/直接登录、超时 fail+重试、焦点/返回/Toast）与 `SessionManagerTest`（connect/overall 超时 Failed(Timeout)、无迟到覆盖、重试、launchSession/launchExpired）覆盖。


## 24. 首页 Apple TV 风格原型还原（emby-home.html，强制）

- 依据 `emby-home.html`（1920×1080 画布）原生重写 `feature/home/HomeScreen.kt`；纯逻辑在 `HomePrototypeModels.kt`（`HomePrototypeModelsTest`），详细说明与差异见 `docs/home-prototype.md`。视觉例外仅作用于首页（不改全局 `TvFocusable/TvScreen/主题`）；`HomeRow`/`HomeRowType`/`HomeDisplayPreferences`/`HomeViewModel` 数据、缓存、懒加载、刷新冷却与焦点记忆契约保留，§17 中 `TvLazyColumn/TvLazyRow` 与 2:3 海报的要求由本节替代。
- 画布与视觉：`BoxWithConstraints` 按 `min(w/1920,h/1080)` 建 `HomeMetrics`，安全边距 `max(48dp,96px*scale)`；顶栏 top 56 高 72（服务器胶囊 / 首页·媒体库·搜索·最近播放页签 / 刷新·设置圆钮）；Hero left 96 top 196 宽 860（Backdrop `Crossfade` 0.6s + 三层暗角、Logo 图 `logo(maxWidth=800)` 或 132px Thin 0.3em 自适文本、62/700 片名、评分/年份/类型/时长 28 元信息、最多 3 行简介、播放/详情 CTA 高 76、左右 60 圆形箭头 top 414）；内容行 top 772、行距 302（行头 52 标题 36/700 + 项数 24/500 仅焦点行显示、卡片 348×196 圆角 18 间距 24、文字 28/700 + 22/500、进度条 6px `#36C95A`、剩余时间徽标 19/700）；焦点白卡 `#F5F5F7`/`#101014`、顶栏 1.08 + 4px 白 42% 外环、CTA 1.06、卡片 1.08 + 4px 白描边 + 深投影 + zIndex；缓动 `cubic-bezier(.22,.9,.26,1)`，`LocalTvMotionEnabled=false` 全部 0ms；显式 TextStyle 带 `HarmonyOsFontFamily`；无蓝色/无水波纹；**不显示 4K 等分辨率徽标**（首页接口无 MediaSources，不伪造）。
- 焦点与按键：`HomeArea.TOP/HERO/ROWS` 单一根 `focusable+onPreviewKeyEvent`（纯函数 `moveHomeFocus`/`homeBackFocus`/`moveHomeStatusFocus`）：UP 顶栏不动、Hero→顶栏上次索引、行首行→Hero 播放、行内逐行上移；DOWN 顶栏→Hero 播放、Hero→恢复记住的行/卡片、行内逐行下移末行不动；LEFT/RIGHT 夹紧不循环；OK 执行全部动作（服务器胶囊打开 `onOpenServers`（`servers` 页）；媒体库打开第一个库或 Toast「暂无媒体库」；搜索进搜索页；最近播放进 `recent` 页；刷新 Toast + `onRefreshClick`；设置进设置页；Hero 左/右切换精选并发 Toast 片名；播放调 `onPlayItem` 拉起播放器；详情/卡片调 `onItemClick`（`HomeItem.type=Episode` 且 `seriesId` 非空时经 `homeDetailTargetId` 跳所属剧集详情，播放按钮仍播放该集；`HomeRepository` 从 Emby `SeriesId` 映射 `HomeItem.seriesId`）；占位卡触发懒加载）；BACK 内容态逐级回退（行→Hero→顶栏→Toast「已在首页」不退出，`BackHandler` 消费），加载/错误/空态不拦截；无内容态焦点在消息按钮（错误=重试/空=刷新），UP 进顶栏、DOWN 回按钮；聚焦真实卡片上报 `onItemFocused`、聚焦顶栏上报 `onTopBarFocused`。焦点进入第 2 行及以后：Hero 淡出上移 30、箭头隐藏、背景压暗 50%，行容器按 `row×302` 上移；横向滚动 `rowShiftForFocus` 焦点卡片两侧留 36、最大位移=行总宽−1728；Toast 右上（right 96/top 158）26/600 1.6s。
- 数据：`HomeItem` 追加 `thumbTag/logoTag/communityRating/productionYear/genres/originalTitle`（`ImageTags.Logo`、`HomeRepository.toHomeItem`）；`EmbyApi` 三个首页接口统一 `Fields=PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear,CommunityRating,OriginalTitle` 与 `EnableImageTypes=Primary,Thumb,Backdrop,Logo`；`EmbyImageUrlBuilder.logo(maxWidth=800)`；`HomeUiState.libraries`（ViewModel 成功/刷新写入 `LibraryView` 列表）。卡片图优先 Thumb→Backdrop→无 tag Thumb（maxWidth 720），背景用 Backdrop 1920；剩余时间/时长/评分/副标题由纯函数派生，缺项诚实隐藏。
- 文案/图标/测试：新文案入 `values/strings.xml`（`home_tab_*`/`home_toast_*`/`home_hero_*`/`home_runtime_*`/`home_card_*`/`home_row_count`）；`HomePrototypeIcons` 按原型内联 SVG 本地手写（Emby/Play/Info/Star/Refresh/Gear/ChevronLeft/Right/Down），登记 `docs/icon-sources.md`；`HomeRoute` 追加 `onPlayItem`（NavHost 传 `PlayerActivity.newIntent`）；`HomeScreen` 重写为 1920×1080 舞台；加载/错误/空态视觉沿用原型舞台风格，旧 `home_top_bar_focus_hint`/`home_overscan_hint` 等文案不再渲染。

## 25. 媒体库 Apple TV 风格原型还原（emby-library.html，强制）

- 依据 `emby-library.html`（1920×1080 画布）原生重写 `feature/library/LibraryScreen.kt`；纯逻辑在 `LibraryPrototypeModels.kt`（`LibraryPrototypeModelsTest`），详细说明与差异见 `docs/library-prototype.md`。视觉例外仅作用于媒体库页（暖橙/蓝灰径向背景 + 白底黑字焦点，不改全局 `TvFocusable/TvScreen/主题`）；§18 中媒体库的 `TvLazyVerticalGrid` 与旧 URL 默认参数由本节替代，分页/缓存/守卫/焦点记忆/重试契约保留。
- 画布与视觉：`BoxWithConstraints` 按 `min(w/1920,h/1080)` 建 `LibraryMetrics`，安全边距 `max(48dp,96px*scale)`；顶栏 top 56 高 72（服务器胶囊 / 首页·媒体库·搜索·最近播放页签，当前页媒体库白底黑字 / 刷新·设置圆钮）；内容列 left 96 top 152 宽 1728：标题「媒体库」64/700、类型页签行（高 60 间距 14、26/600、焦点行当前项白 20%）、工具行（类型下拉/排序下拉高 60 圆角 16 文案「类型：X」「排序：X」/ 网格·列表切换 64×60）、网格 6 列 268×372 圆角 18 间距 24（Primary `maxWidth=536`、底部渐变、左上 4K/HDR 描边徽标 18/700、右上状态位 已看完绿勾（海报 `ColorMatrix.setToSaturation(.62)` + 黑 18% 叠加）/ 绿实底「继续」+ 6px 绿进度条 / 金星标+评分、片名 26/600 + 副行 20/500、焦点 1.08 + 4px 纯白描边 + 26px 设计投影 + zIndex）、列表行 1728×150 圆角 20（Thumb 240×135 圆角 12 `thumb(maxWidth=480)` 无 tag 回退 Primary、片名 30/600、副行 22/500 含分钟、右侧徽标/评分/状态，焦点白底黑字 1.014 且颜色与背景同 200ms 动画）；整列上移滚动（第 2 行起当前行顶边 y=200、末行留 140、最大位移夹紧）+ 138 顶栏遮罩 + 330 顶部渐隐 + 130 底部渐隐；弹层 780 宽圆角 46 居中（标题 42/700 + `N 个选项`、选项 88 高 32/500 焦点白底黑字 1.02、选中绿勾）、遮罩 55% 黑；Toast 右上（right 96/top 158）26/600 1.6s；缓动 `cubic-bezier(.22,.9,.26,1)`，`LocalTvMotionEnabled=false` 全部 0ms；显式 TextStyle 带 `HarmonyOsFontFamily`；无蓝色/无水波纹。卡片只组合可视行 ±1 行。
- 焦点与按键（`LibraryArea.TOP/CHIPS/TOOLS/GRID`，单一根 `focusable+onPreviewKeyEvent`，纯函数 `moveLibraryFocus`/`libraryBackFocus`/`moveLibraryStatusFocus`/`moveLibrarySheet`）：UP 顶栏不动、网格行首→工具行、工具→页签、页签→顶栏（各恢复上次索引）；DOWN 顶栏→页签→工具→网格（恢复 `lastGridIndex`，无内容不动）、网格内整行移动末行不动；LEFT/RIGHT 区域内夹紧不循环，网格跨行连续、列数随视图（网格 6 / 列表 1）；OK 执行全部动作（服务器胶囊 `onOpenServers`；首页页签 `onOpenHome`；媒体库 Toast「已在媒体库」；搜索 `onOpenSearch`；最近播放 `onOpenRecent`；刷新 Toast + `refresh()`；设置 `onSettingsClick`；类型页签切换 kind 或 Toast「当前类型：X」；工具打开类型/排序弹层或切视图并 Toast；卡片 `onOpenItem`）；弹层打开时焦点锁在弹层内（UP/DOWN 夹紧、OK 提交关闭回原按钮、BACK 关闭）；BACK 弹层→网格→工具行→页签→顶栏，顶栏再 BACK 调 `onBack()` 回首页；无内容态焦点在消息按钮（错误=重试/空=刷新），UP/DOWN 与顶栏往返；`queryVersion` 变化与切视图后网格焦点回第一张卡；焦点进入 `items.size-10` 触发 `onLoadMore()`；`focusRestoreToken` + `focusedItemId` 一次恢复并夹紧；聚焦真实卡片上报 `onItemFocused`。
- 数据：类型页签数据驱动（全部/电影/电视剧用 `IncludeItemTypes`=Movie,Series / Movie / Series；动画/综艺/纪录片仅当 `Items/Filters` 的 Genres 聚合命中中英文别名时显示，选中用命中的服务器 genre 值）；类型下拉来自 `GET Users/{userId}/Items/Filters?ParentId={libraryId}&IncludeItemTypes=Movie,Series` 的 `Genres`（`QueryFiltersDto`，缓存 120s，失败降级为空列表）；排序 `DateCreated/Descending`（默认）、`SortName/Ascending`、`CommunityRating/Descending`、`ProductionYear/Descending`；`getLibraryItems` 追加 `Genres / ImageTypeLimit=1 / EnableImageTypes=Primary,Thumb` 与 `Fields=PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear,CommunityRating,MediaSources`（`LIBRARY_ITEM_FIELDS`）；`GridItem` 追加 `played/communityRating/is4k/isHdr`，`mediaSourceBadges` 按首个 Video 流判定 4K（≥3840/≥2160）与 HDR（同 `VideoSpec.isHdr` 并额外识别 `DOVI` 变体），剧集无 MediaSources 不显示；评分仅 `> 0` 显示，缺项诚实隐藏。缓存 key `library:page:{userId}:{libraryId}:{scope}:{startIndex}`（`scope=kind:kindGenre:genre:sort`），`LibraryCacheKeys.genres`；`LibraryViewModel` 新增 `selectKind/selectGenre/selectSort`（清空分页、取消在途页、`loadSeq` 递增、`StartIndex=0` 重拉、`focusedItemId=null`、`queryVersion+1`）与 `refresh()`（3s 冷却 + `MonotonicClock`，仅 `invalidateLibraryCache(userId, libraryId)` 清本库分页前缀与类型聚合，epoch 防在途回写）；`LibraryUiState` 追加 `kind/kindGenre/genre/sort/genres/queryVersion/serverName` 与派生 `query`。
- 文案/图标/测试：新文案入 `values/strings.xml`（`library_tab_*`/`library_chip_*`/`library_tool_*`/`library_sort_*`/`library_sheet_*`/`library_status_*`/`library_badge_*`/`library_minutes`/`library_view_*`/`library_action_*`/`library_toast_*`）；`LibraryPrototypeIcons` 按原型内联 SVG 本地手写（Emby/ChevronDown/Refresh/Gear/Filter/Sort/Grid/List/Star/Check），登记 `docs/icon-sources.md`；`LibraryRoute` 追加 `onOpenHome/onOpenRecent/onOpenSettings/onOpenServers`（NavHost 接线）；加载/错误/空态沿用原型舞台风格，旧返回/搜索按钮与 `library_action_search` 文案不再渲染。

## 26. 增量功能：最近播放页 / 服务器快速切换 / Media3 假开关收尾 / 下一集预加载（强制）

- **最近播放 / 观看历史页（`recent` 路由）**：`AppRoutes.RECENT` + `RecentRoute`（`feature/library/RecentScreen.kt`、`RecentViewModel.kt`、`RecentUiState.kt`、`RecentPrototypeModels.kt`），详细说明见 `docs/recent-prototype.md`。首页与媒体库顶栏「最近播放」页签改为导航到该页（不再只 Toast）。数据 `GET Users/{userId}/Items?Recursive=true&IncludeItemTypes=Movie,Episode&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&StartIndex={start}&Limit=50&Fields=<LIBRARY_ITEM_FIELDS>&ImageTypeLimit=1&EnableImageTypes=Primary,Thumb`（`EmbyApi.getHistoryItems`）；`LibraryRepository.getHistoryPage` 显式请求 `EnableUserData=true` 并在客户端再按 `UserData.Played == true` 过滤（服务器忽略 `Filters=IsPlayed` 时未看条目也不会进入最近播放）、30s 页缓存（`history:page:{userId}:{start}`）、`hasCachedHistoryPage`、`invalidateHistoryCache(userId)`（仅历史前缀 + epoch）；`RecentViewModel` 复用 `LibraryViewModel` 同款翻页守卫、3s 刷新冷却、`FocusMemoryStore` key `recent`、`focusRestoreToken`；`HomeRepository.getLibraryViews` 仅供顶栏「媒体库」页签打开第一个库。舞台复用 `LibraryBackdrop/LibraryTopBar/LibraryPosterCard/LibraryStatusLayer`（`LibraryTopBar` 增加 `currentTabElementIndex`，`LibraryStatusLayer` 增加 `titleRes/emptyRes/errorTitleRes/refreshActionRes/loadingTextRes/gridTopDesignPx/showChipsSkeleton`）；标题「最近播放」64/700，网格 top 256、6 列 268×372、行距 396，滚动（行号>0 时焦点行顶边 y=200、末行留 140）与边缘遮罩/Toast 同媒体库；焦点 `RecentArea.TOP/GRID`（`moveRecentFocus/recentBackFocus/normalizeRecentFocus`），UP 行首→顶栏、DOWN 顶栏→网格恢复 `lastGridIndex`、LEFT/RIGHT 夹紧、BACK 网格→顶栏→`onBack()`；顶栏服务器胶囊→`servers`、首页→`onOpenHome`、媒体库→第一个库或 Toast、搜索→搜索页、最近播放→Toast「已在最近播放」、刷新→Toast+`refresh()`、设置→设置页；加载/错误/空态复用 `LibraryStatusFocus`。只包含已播放的 Movie/Episode（不合并 Resume），网格固定 6 列（无排序/类型/列表视图）。
- **快速切换已保存服务器（`servers` 路由）**：`AppRoutes.SERVERS` + `ServerSwitchRoute/Screen/ViewModel`（`feature/login/`）；首页与媒体库服务器胶囊改为打开该页（`onOpenServers`），关于页由页内「关于服务器」按钮进入（`AboutRoute` 返回回到 `servers`）。`SessionManager` 新增 `switchServer(serverUrl)`（复用单飞 logout：`POST /Sessions/Logout` 超时容错后清会话、清 `TtlCache`、留设备 UUID 与已保存服务器、`loginEpoch+1`、`AuthState.Unauthenticated`；在清空前把目标 URL 发布到 `pendingSwitchServerUrl`）与 `consumePendingSwitchServerUrl()` 一次性消费；普通 `logout()` 清空待切换目标。`MainActivity` 收集 `pendingSwitchServerUrl` 传给 `LoginRoute(loginEpoch, pendingServerUrl)`；`LoginRoute` 在 epoch 同步后调用 `LoginViewModel.connectPendingSwitchServer()`（消费目标并复用 `onSavedServerClicked` 填充地址+端口后走 `connect()` probe→公开用户流），无目标或连接中时无操作、不重复连接。页面列出 `SavedServerStore.savedServers`（当前服务器绿点 +「当前」标记，初始焦点在当前/第一条），选中当前仅 Toast「已是当前服务器」，选中其他即切换；空列表显示说明 +「返回」「关于服务器」按钮；Toast 顶部居中 1.6s。不重建 Hilt 单例、不持久化 token。
- **Media3 仅保存偏好项收尾**：`SettingsHtmlComponents` 新增 `MPV_ONLY_SETTING_KEYS = video/hdr、video/tunnel、video/non_secure、audio/delay_slider` 与纯函数 `settingsRowEnabled(key, kernel)`（仅 `KernelPreference.MPV` 为真；`AUTO`/`MEDIA3` 为假）；`SettingsRow.Toggle/Select/Slider` 增加 `isEnabled = true`；`SettingsGroups` 为这 4 行写 `isEnabled = settingsRowEnabled(key, settings.kernel)` 并把 `settings.kernel` 纳入 `remember` key。非 mpv 时行变灰（alpha 0.45）且不可聚焦/不可操作（`settingsHtmlFocusCard(enabled=false)`），参数胶囊统一为「仅 mpv 生效」（`settings_param_mpv_only`），说明替换为 `settings_hint_mpv_only_disabled`；mpv 下保持原参数（`settings_param_audio_delay_mpv` / `settings_param_saved_only_os_limit`）与原提示；`firstFocusableRowKey` 跳过禁用行；不新增网络、不改 DataStore 字段。
- **下一集预加载**：`PlaybackController` 在片尾提示 `showNextEpisodePrompt` 显示时（剩余 ≤30s 且 `autoPlayNextEnabled` 为真）调用 `prefetchNextEpisodePlan`：最多一个在途任务，为下一集执行一次 `repository.fetchPlan`（不发送 `Playing/Progress`，不写状态错误，失败仅日志）；起播/解析 `nextEpisode` 阶段不预取，保证既有“起播 1 次 PlaybackInfo”断言不变；完成且 `state.nextEpisode?.id` 仍匹配时缓存 `(id, plan)`，切集 `playEpisode` 顶部取消在途预取并优先复用缓存 plan（`takePrefetchedPlan`），否则回退正常 `fetchPlan`；`start()`/切集 `resetPerItemPlaybackState()`/`stopAndRelease()` 清空预取；`autoPlayNextEnabled=false` 不弹提示也不预取。**每集仍至多一次 PlaybackInfo**（预取即该集唯一一次），`playingRequests`/`Stopped`/进度的既有契约不变；`PlaybackTestHarness.RecordingPlaybackRepository` 增加 `fetchAttempts` 与 `failItems`，`PlaybackProtectionTest` 新增预取复用/失败回退/关闭不预取三用例（均通过片尾位置触发提示后再断言）。

## 27. 在线片头/片尾跳过（TheIntroDB v4，强制）

- **默认关闭的外部数据源**：`SettingsStore` 在 `AppSettings` 末尾追加 `skipMode=OFF`（`SkipModeSetting`: `off/prompt/countdown`）、`skipIntro=true`、`skipOutro=true`、`skipCountdownSeconds=5`（仅 3/5/10 合法，其余回落 5）。设置页「播放 → 片头片尾」提供总开关、片头/片尾开关与倒计时；未开启或模式不符的行禁用。设置仅在起播/切集时读取一次快照，修改不触发当前播放或 `PlaybackInfo`。总开关为 OFF 时不得解析剧集外部 ID、不得向 IntroDB 发请求。
- **只读 IntroDB v4**：`core/skip/IntroDbRepository` 访问 `https://api.theintrodb.org/v4/media`，无 API Key、不提交数据、不爬取。请求只带一个外部 ID（优先级 TVDB > TMDB > IMDb），剧集带所属剧集 ID + `season` + `episode` + `episode_name`，可靠时长 >0 时才带 `duration_ms`（0 表示未知版本，禁止用 0 代替）；解析 `intro` 与 `credits`，忽略 `recap`/`preview`；`credits.start_ms<=0`、`end_ms==0`、`end<=start` 均视为无片段；`credits.end_ms=null` 表示片尾到文件末尾。独立 `OkHttpClient`（无 Emby 拦截器/鉴权头）、`ExternalRequestLimiter`、5/10 秒超时、不自动重试；正向结果缓存 24h、确认无数据 1h（`filesDir/external_cache/introdb_v1.json`，最多 500 条），失败不缓存。日志只记录结果/条数/耗时，不记录 URL、媒体 ID、标题或响应体。
- **元数据**：`PlayerItemContext` 末尾追加 `providerIds`/`runTimeMs`；`PlayerExtrasSource` 增加默认返回空的 `loadSeriesProviderIds(userId, seriesId)`，由 `DetailRepository` 60s 缓存读取；电影用自身 ProviderIds，剧集仅在功能开启且需要时读取一次所属剧集 ProviderIds，缺失则不请求。查询在起播后异步执行，每个播放项最多一次（`skipLookupFor` 守卫），切内核/本地版本切换/重载/seek 不重查；失败或空数据静默，不阻塞播放。
- **纯规则与本地跳过**：`SkipSegmentPolicy` 负责清洗/裁剪（短片头片尾丢弃、越界 >15s 视为其他版本丢弃、按开始时间排序）、触发条件（位于区间内且剩余 ≥3s）、目标时间与近结尾判定（`END_GUARD_MS=500`）。触发前必须满足：播放中、已 READY、非缓冲/准备/重载/切轨/切集/切引擎/错误/结束、无面板/字幕搜索、无下一集提示、无 seek 预览。跳过仅调用 `engine.seekTo`，取消待提交 seek debounce，**0 新增 `PlaybackInfo`/`Playing`/`Stopped`**；`SkipPrompt` 弹出前将片段 id 记为 handled，seek 回旧位置不得再次弹出。
- **两种交互**：`prompt` 模式卡片默认焦点「立即跳过」，8 秒无操作自动收起（不跳过）；`countdown` 模式按设置秒数显示「N 秒后自动跳过」，仅在正常播放且焦点仍在「立即跳过」时递减（焦点移到「本次不跳过」即冻结自动跳过），到 0 提交本地 seek。暂停、缓冲、后台、错误、面板等场景冻结；BACK/「本次不跳过」/手动 seek 出区间均只结束并标记本片段不再提示。`SkipNotice` 单次提示「已跳过片头/片尾」。
- **与下一集协调**：`skipPrompt` 与 `nextEpisodePrompt` 互斥。片尾区间与最后 30 秒同时命中时跳过卡片优先；跳过卡片显示期间不创建下一集提示；已显示下一集提示时延迟跳过卡片。片尾跳到 EOF 附近（`endSeekTargetMs` 停在时长前最多 500ms）时设置 `skipSuppressNextPromptFor`，由既有 `onPlaybackEnded` 自动连播（开启时）且不弹第二个提示；片尾结束早于 EOF 时跳到结束点，不吞彩蛋。
- **UI/测试**：`PlayerSessionState`/`PlayerUiState` 末尾追加 `skipPrompt`、`skipNotice`；`hasBlockingOverlay`、HUD 可见、BACK 优先级、根按键放行与 `PlayerScreen` 弹窗卡片接入。`SkipSegmentPolicyTest`、`IntroDbIntegrationTest`、`PlaybackControllerSkipTest` 覆盖清洗、请求参数/缓存/不重试、关闭零请求、倒计时冻结、焦点冻结、一键跳过、片尾与下一集衔接及零额外 `PlaybackInfo`。详见 `docs/skip-segments.md`。

## 28. Trakt 播放 Scrobble 接入（强制）

- **范围**：仅 Emby → Trakt 单向播放 Scrobble（start/pause/stop；stop 进度 ≥80% 由 Trakt 自动记为已看），不拉取 Trakt 历史/评分/Watchlist，不调用 `/sync/history`。实现见 `core/trakt/` 与 `docs/trakt-scrobble.md`。
- **凭据与 OAuth**：Trakt 应用凭据仅通过 Gradle property / 环境变量 `TRAKT_CLIENT_ID` / `TRAKT_CLIENT_SECRET` 注入 BuildConfig，空值=未配置且零 Trakt 请求，绝不提交真实密钥。设备码 OAuth 使用 `auth.trakt.tv/oauth/device/code`、`/oauth/device/token`（按 interval 轮询，400 等待/404/409 无效/410 过期/418 拒绝/429 放慢）、`/oauth/token`（refresh token 单次使用，Mutex 单飞、原子写回）与 `/oauth/revoke`；access token 到期前 10 分钟主动刷新，scrobble 401 只刷新一次并重发一次；刷新被 400/401/403 拒绝时清本地会话。
- **独立网络栈**：`TraktAuthApi`（baseUrl `https://auth.trakt.tv/`）与 `TraktApi`（baseUrl `https://api.trakt.tv/`）使用独立 Retrofit/OkHttp，不继承 Emby 拦截器、不发送 Emby token，短超时 5/10/10s，挂 `SanitizedExternalLoggingInterceptor("TraktNetwork")` 并走 `ExternalRequestLimiter` Semaphore(2)；日志绝不记录 token/refresh token/device_code/请求体/完整 URL。
- **数据与隐私**：token 存独立 DataStore `emby_trakt_config`（access_token/refresh_token/created_at/expires_at/scrobble_enabled），不随设置重置或 Emby 登出清除，只有用户「断开连接」才 revoke+清除；进入设置页/启动只读本地 DataStore，零 Trakt HTTP。
- **Scrobble 协议**：`POST /scrobble/start|pause|stop`，请求头 `Authorization: Bearer`、`trakt-api-key: client_id`、`trakt-api-version: 2`；body `{"progress": 0..100, "movie"|"episode": {"ids": {...}}}`（`encodeDefaults=false` 省略空字段）。仅 Movie/Episode；ids 由 Emby `ProviderIds` 忽略大小写映射 Tmdb/TheMovieDb、Imdb、Tvdb/TheTVDB、Trakt，非法/空丢弃；剧集只用剧集自身 ProviderIds，缺失则跳过（不搜索 Trakt、不猜测）。进度=positionMs/durationMs×100 夹紧保留 1 位小数，duration≤0 跳过。
- **状态机与播放器接线**：纯逻辑 `TraktScrobbleSession` 去重（开始/恢复 START、暂停/切后台 PAUSE、退出/播完/切集/错误终止 STOP 且每会话最多一次；引擎切换、切轨、本地重载/版本/画质重建不产生事件）。`PlaybackController` 末尾追加 `traktScrobbleSink: TraktScrobbleSink = NoOpTraktScrobbleSink`，在起播/播放快照/applyItemContext/暂停/后台/恢复/切集/retry/onStop/onStart/自然结束/终态错误/stopAndRelease 处驱动状态机；`PlayerItemContext.providerIds` 由图已缓存的 DetailRepository 提供，不新增任何 Emby GET；不改变 PlaybackInfo/Playing/Progress/Stopped 次数与播放器错误 UI。`TraktScrobbler` 用应用级协程作用域 + 有序 Channel 串行发送，单次整体超时 8s，失败仅日志，无界重试禁止。
- **设置中心**：设置 → 账户新增「Trakt」分组：`trakt/account`（Action；显示 已连接/未连接/未配置，OK 打开 `TraktAuthDialog`）与 `trakt/scrobble_enabled`（Toggle，仅已连接时可操作，存 Trakt DataStore）。`SettingsDialog.TraktAuth` 弹窗展示 device code、授权网址、等待授权；未配置/过期/拒绝/无效/网络错误给出诚实中文提示并可重试；已连接时提供断开连接；`SettingsUiState` 追加 `traktConfigured/traktConnected/traktScrobbleEnabled/traktAuth` 默认字段，`SettingsViewModel` 末尾追加 `traktDataSource=NoOpTraktDataSource` 与 `wallClock` 默认参数，轮询循环可取消且只在用户打开弹窗后发起；所有文案进 `values/strings.xml`。
- **测试**：`TraktModelsTest`、`TraktScrobbleSessionTest`、`TraktRepositoryTest`（MockWebServer）、`TraktScrobblerTest`、`PlaybackTraktScrobbleTest` 与 `SettingsTest` 的 Trakt 用例必须全部通过。
