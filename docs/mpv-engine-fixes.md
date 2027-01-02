# mpv 引擎鉴权、状态机、线程、轨道与 gpu-next 修复

本文档记录 `core/player` 中 mpv 实现的 P0/P1 修复、固定 `vo=gpu-next` 的迁移策略以及仍需真机验证的项目。

## 1. 鉴权头（P0）

- 旧实现用 `setPropertyString("http-header-fields", "X-Emby-Token: ...\r\nAuthorization: ...")`，属性名不生效且 mpv string-list 以逗号分割，`Authorization` 里的多个逗号会被拆成畸形头项。
- 新实现由纯函数 `MpvHeaderFormatter` 生成：
  - `format(token, deviceId)` 返回 `entries: List<String>`（`X-Emby-Token: <token>` 仅在 token 非空时出现，始终包含 `Authorization`）和 mpv string-list 编码值 `encoded`。
  - 每个条目转义 `\` → `\\`、`,` → `\,`；CR/LF 折叠为空格，避免头注入；不再使用 CRLF 拼接。
- 设置路径：
  - 首次 prepare 在 `bridge.init()` 之前用 `setOptionString("http-header-fields", encoded)` 设置并检查返回码（失败 → `PlayerEngineErrorReason.AUTH_HEADERS`，不 init/不 loadfile）。
  - 之后每次 re-prepare 在 `loadfile` 前通过 `setRuntimeOptionString("http-header-fields", encoded)`（内部走 mpv `options/http-header-fields` 并回读验证）刷新最新 session snapshot；失败同样报 `AUTH_HEADERS`，绝不静默继续。
- `DiagnosticLog` 仅记录 `Auth headers preInit ok=true/false`、`Auth headers runtime ok=true/false`，不记录 header/token 值；错误 message 不含 URL/headers/token。
- 测试：`MpvEngineSupportTest.headerFormatter_*`（含逗号/反斜杠/特殊字符/无 token）、`MpvPlayerEngineTest.authHeaders_*`（pre-init 编码、re-prepare 刷新、失败路径不 loadfile）。

## 2. mpv 视频输出固定 gpu-next（无 gpu / sdl 回退）

- `MpvVideoOutputMode` 仅保留 `GPU_NEXT("gpu_next", "gpu-next")`；`fromPreference("gpu"/""/未知/null)` 一律返回 `GPU_NEXT`，旧 DataStore 值不会失败或回落 `gpu`。
- `AppSettings.mpvVideoOutput` 与 `EnginePlaybackConfig.mpvVideoOutput` 默认值改为 `GPU_NEXT`。
- 设置页 `video/mpv_vo` 从 Select 改为只读 `SettingsRow.Info`（显示 `gpu-next`），不再提供 gpu/gpu-next 切换；简体中文删除 `settings_mpv_vo_gpu`，`settings_hint_mpv_vo` 说明固定 gpu-next 且失败明确报错不回退 gpu。播放器“更多”面板不添加 vo 切换项。
- 初始化选项由纯函数 `MpvInitOptions.build(config)` 生成：`vo=gpu-next`（critical，无 fallback）、`gpu-context=android`（critical）、`keep-open=yes`、`idle=yes`、`force-window=no`、`ao=audiotrack`、`hwdec`/`gpu-api`/`scale`/`tone-mapping` 等带安全 fallback（失败记日志并降级，不卡死）。`vo`/`gpu-context`/`init()` 失败直接 emit `VO_INIT` 错误，不调用 loadfile。
- 运行期验证：
  - 观察 `vo-configured`、`current-vo`、`paused-for-cache`、`core-idle`、`eof-reached` 等属性（检查 `observeProperty` 返回码）。
  - `current-vo` 非空且不是 `gpu-next` → 立即 `VO_INIT` 错误；`FILE_LOADED` 后 10s 内视频文件（track-list 有 video 轨）仍无 `vo-configured` → `VO_INIT` 错误；音频文件跳过该检查。
  - 加载超时 15s（无 FILE_LOADED）→ 若 mpv 日志已分类出 error 原因则使用该原因，否则 `LOAD_TIMEOUT`；错误 message 带 `started=true/false` 以区分“loadfile 未被 mpv 接受/未开始加载”与“已收到 START_FILE 但流未打开”；不会静默无限缓冲。

## 3. 初始化/选项/日志与事件检查

- `MpvBridge` 的可检查方法改为返回 `Int`（0 成功）：`init()`、`setOptionString`、`setRuntimeOptionString`（`options/<name>` + 回读）、`command`、`setProperty*`、`observeProperty`。`MpvLibBridge` 对 binding 的 void API 做 try/catch 包装，`init()` 通过 `mpv-version` 可读验证；`command`/`setProperty*` 受第三方绑定限制只能捕获异常，无法取得 native 细分返回码（已知限制）。
- 所有关键选项/属性设置检查返回码，失败只记录选项/属性名与返回码，绝不记录值（header/token 尤其禁止）。
- 接入 `MPVLib.LogObserver`（`MpvBridge.LogObserver`）：记录 `level >= warn` 的脱敏日志（URL → `<url>`、`LogRedactor` 二次脱敏、截断 180 字符）；另放行 `stream`/`ffmpeg`/`ytdl_hook`/`demux_lavf`/`tls`/`http` 模块的 info 级日志（`MpvLogClassifier.isStreamDiagnosticPrefix`），用于定位加载挂起且不放大其它模块噪音；`MpvInitOptions` 相应设置 `msg-level=all=warn,stream=info,ffmpeg=info,ytdl_hook=info,demux_lavf=info,tls=info,http=info`。error 日志用于粗粒度原因分类（`MpvLogClassifier`：audio output / vo-gpu-libplacebo / http-auth）。
- 处理 `MPV_EVENT_SHUTDOWN(1)`：未主动 release 时 emit `SHUTDOWN` 错误并清理 `isPlaying/isBuffering/isReady/ended` 与加载代次。

## 4. 加载代次状态机与结束判定

- 单调递增 `loadGeneration`：每次 prepare/loadfile 递增；prepare 重置 `fileStartedGeneration/fileLoadedGeneration/voValidatedGeneration/phase`。
- 事件处理（全部投递到串行执行器）：
  - `START_FILE(6)`：仅 `phase == LOADING` 时记录 `fileStartedGeneration = loadGeneration`。
  - `FILE_LOADED(8)`：仅当前代次且已收到 START_FILE 时接收；标记 loaded、取消加载超时、重放运行时属性、`sub-add` 外挂字幕、读取 track-list、校验 vo、按需启动 10s vo 超时。
  - `PLAYBACK_RESTART(21)`：仅当前代次且已 FILE_LOADED、无错误/未结束时处理；旧代次 restart 一律忽略（修复旧文件提前清 `isReloadingStream`/`isReady`）。只有 `!mpvPaused` 时清缓冲；暂停时按缓冲策略更新。
  - `END_FILE(7)`：仅当前代次已 START_FILE 时处理，且不再依赖缓存 `eofReached`/`suppressEndFileError`；同步读取 `getPropertyBoolean("eof-reached")`：`true` → `ended=true, isPlaying=false, isBuffering=false`；`false` → 按 `lastLogErrorHint` 或 DECODE/GENERIC emit Playback 错误并清理状态。
  - `MPV_EVENT_SHUTDOWN(1)` 见上。
- `loadfile` 始终使用 `loadfile <url> replace`；带起始位置时为 `loadfile <url> replace -1 start=<sec>`。mpv 0.38 起第 3 个参数是播放列表插入索引（必须是整数），per-file options 是第 4 个参数且必须配 `-1`；旧写法 `replace start=<sec>` 会被 mpv 拒绝（`The loadfile option must be an integer` / `argument index can't be parsed`）。start=0 不带索引与 options。
- 删除 `suppressEndFileError`/`fileLoadedOnce` 单标志；旧文件 END_FILE 靠代次丢弃，不再吞掉新文件失败。
- 失败清理：`failLoad` 取消计时器，清 `fileStarted/fileLoaded/voValidated`，设 `isBuffering=false/isReady=false/isPlaying=false/ended=false`，按代次只 emit 一次错误；同一引擎后续 re-prepare 递增代次可再次加载成功（retry/回退/AUTO 切 mpv）。
- 暂停语义：`MpvPlayerEngine.prepare` 在 loadfile 前设 `pause=1`，不再预写 `isPlaying=true`；`play()/pause()` 通过 mpv `pause` 属性与观察回调驱动 `isPlaying`。`PlaybackController` 在 prepare 后按 `wasPlaying` 调用 `play()` 或 `pause()`（reload/track reload/switch engine 保留暂停态；新会话/新集仍自动播放）。

## 5. 缓冲与播放状态真实性

- `MpvBufferingPolicy.isBuffering(loaded, pausedForCache, coreIdle, paused, ended, hasError)`：
  - 加载中（未 FILE_LOADED）为 true；
  - 已加载：`pausedForCache || (coreIdle && !paused)`；
  - `ended` 或 `hasError` 永远 false（即使 core-idle=true）。
- 观察 `paused-for-cache` 与 `core-idle`，两者变化及 `pause` 属性变化都会重算缓冲；`PLAYBACK_RESTART` 仅当前代次且真实播放（`!mpvPaused`）时清 `pausedForCache`/`isBuffering`。
- `time-pos`/`duration`/`container-fps` 属性与 `track-list/count` 仅在当前代次已加载时生效，旧文件属性不会覆盖新状态。

## 6. 线程安全与生命周期

- 默认构造使用单线程 daemon `mpv-engine` Executor + 单线程 `mpv-timeout` Scheduler；所有 bridge 调用（init/options/loadfile/property/seek/track/surface/destroy）与所有引擎可变状态都只在串行执行器上执行。
- mpv 事件/属性/日志回调只把任务投递到执行器；执行器任务入口检查 `released` 原子标志，release 后回调与排队任务全部忽略。
- `release()` 幂等：设置原子标志后将清理任务投递到执行器，取消超时、移除 Event/Log observer、detachSurface、无条件 `destroy()`（即使从未 init 也会销毁 factory 创建的 native handle），abandon audio focus，关闭默认 scheduler/executor。外部主线程不会阻塞在初始化/loadfile 上。
- 构造时 bridge factory 抛出 `UnsatisfiedLinkError` 等 Throwable 会被捕获并在 prepare 时转为 `VO_INIT` 错误；Controller 的 prepare/switch/episode/retry 路径捕获 `Throwable`（保留 CancellationException 重抛）转为错误态，不崩溃。
- JVM 测试使用直接执行的 Executor 与手动 Scheduler，不加载 native。

## 7. 轨道映射、外挂字幕与选中态

- `MpvTrackMapper`：
  - `urlBasename` 先去掉 `?query`/`#fragment` 再 URL-decode 取 basename，修复 `?MediaSourceId=...` 导致外挂文件名永不匹配；保留语言/标题/编码/顺序评分。
  - `defaultMpvIds` 不再用 `firstOrNull()` 兜底音轨；默认音轨/字幕仅当 plan 明确指定且映射命中时返回。
- 引擎 `readTrackList`：
  - 仅当前代次 `phase == LOADED` 更新轨道/选中状态；旧代次 `track-list/count` 忽略。
  - 选中轨完全由 mpv `aid`/`sid` 属性与映射匹配，无匹配或 `no` 时 `selectedAudioTrack/selectedSubtitleTrack = null`，不回落第一轨（关闭字幕 UI 不会勾选第一轨）。
  - 默认轨应用不再以 `audioTracks.isNotEmpty()` 为条件：无音轨文件仍应用默认字幕；`defaultTracksApplied` 在外挂字幕加入前不锁定，`track-list/count` 变化（sub-add 完成）后重新应用 pending 默认音轨/字幕；pending 目标尚未映射时保持不动，绝不强制 `sid=no`；显式 pending 为空（关闭字幕/无默认）才设 `sid=no`。
- 外挂字幕 `sub-add <url> auto` 仍在 FILE_LOADED 后发出，命令失败仅记录 index+rc，不记录 URL；随后依赖 `track-list/count` 变化加入映射。
- `addExternalSubtitle` 仅在 `subtitleAddReady == true`（FILE_LOADED 后置位，prepare/END_FILE/failLoad/shutdown/release 清零）时返回 `true`；加载前/结束后返回 `false`，避免上层把未执行的 `sub-add` 误判为 `APPLIED`。

## 8. 音频焦点与前后台

- 使用 `AudioManager.OnAudioFocusChangeListener`，回调切到串行执行器：
  - `AUDIOFOCUS_LOSS` / `LOSS_TRANSIENT`：若当前确实在播放且已加载，则 `audioFocusLost=true`、`resumePending=true`、`focusPausedByLoss=true` 并设 `pause=1`；若本已暂停则不记待恢复。
  - `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK`：降低 mpv `volume` 到 30%，GAIN 时恢复。
  - `AUDIOFOCUS_GAIN`：仅当 `resumePending && focusPausedByLoss` 时设 `pause=0` 恢复一次；焦点导致的暂停期间的 controller `play()`（如 onStart/surface 重建）只记录待恢复，不立即穿透播放，GAIN 后只恢复一次。
  - 用户/controller 主动 `pause()` 清除待恢复标志，避免焦点丢失与后台暂停冲突；显式 `play()` 在焦点丢失时延后到 GAIN。
- `requestAudioFocus` 结果记录 `granted=true/false`（仅布尔，无敏感值）。
- `PlaybackController.onStop` 以 `_state.value.isPlaying || playingRequested` 记录后台前播放意图，避免焦点暂停已把 isPlaying 置 false 导致 onStart 不恢复；`onStart` 仍只在原本播放时恢复一次。

## 9. 错误模型与资源

- `PlayerEngineError.Playback` 追加 `reason: PlayerEngineErrorReason`（默认 GENERIC）：GENERIC、AUTH_HEADERS、VO_INIT、LOAD_TIMEOUT、DECODE、AUDIO_OUTPUT、HTTP_ERROR、SHUTDOWN。
- `PlayerErrorKind` 追加 AUTH_HEADERS、MPV_VO_INIT、MPV_LOAD_TIMEOUT、MPV_DECODE、MPV_AUDIO_OUTPUT、MPV_HTTP；`PlaybackController` 在最终错误态按 reason 映射；`PlayerErrorState` 通过 `textRes()` 展示对应简体中文资源 `player_error_mpv_*`。只保留 AUTO 内核 MEDIA3→mpv 本地单次兜底；DirectPlay 失败不再请求服务端转码。
- `DiagnosticLog` 记录：mpv 版本、实际 vo 目标/current-vo/`gpu-api`/`hwdec`、init 与关键选项成败（只记名字与返回码）、auth 头设置布尔结果、loadfile 代次/replace/startMs/ok、START_FILE/FILE_LOADED/END_FILE 代次与 eof、加载超时 `started=true/false`、流诊断 info 日志、轨道映射数量；绝不记录 URL、header、token、密码、完整异常 message。

## 10. 单测与仍需真机验证

新增/更新 JVM 单测（不加载 native，fake `MpvBridge` + direct Executor + manual Scheduler）：
- `MpvEngineSupportTest`：header 格式化（逗号/反斜杠/特殊字符/无 token）、gpu-next init 选项与旧值迁移、msg-level 流模块 info 放行、hwdec/gpu-api/tone-mapping/scale fallback、缓冲策略、日志分类与脱敏、流诊断模块前缀判定。
- `MpvTrackMapperTest`：查询串剥离与 percent 解码 basename、相似多轨匹配、外挂 srt/ass 区分、无默认时不回落第一轨。
- `MpvPlayerEngineTest`：鉴权 pre-init/runtime 成功与失败、`loadfile` 参数顺序（start>0 时为 `-1 start=<sec>`，start=0 无索引/无 options）、vo/init 失败、初始化 fallback、暂停态 prepare/play/pause、代次状态机（旧 END_FILE/PLAYBACK_RESTART 忽略、EOF/失败区分、suppress 移除）、加载超时（`started=false/true`）与重试、vo mismatch/vo 超时、paused-for-cache/core-idle/ended 缓冲、SHUTDOWN、日志级别过滤（warn+ 与流模块 info）、日志分类到原因、默认字幕无音轨/外挂延迟应用、关闭字幕 null、加载前 `addExternalSubtitle` 返回 false / FILE_LOADED 后成功、release 前后行为、bridge 创建 Error 转错误、串行执行器不阻塞调用线程。
- 既有 `PlaybackProtectionTest`、`PlaybackEnhancementsTest`、`PlayerAutoHideTest`、`DeviceProfilesTest`、`EnginePlaybackConfigTest` 保持通过。

**仍需真机/模拟器验证（本地未执行）**：
- 真实 Emby 服务器鉴权 200（DirectPlay MKV H.264/HEVC + DTS/TrueHD、外挂 SRT/ASS），确认 `options/http-header-fields` 运行时路径与 `sub-add` 均携带鉴权。
- ASS 自动切 mpv（带起播位置）能在 15s 内到达 `FileLoaded`；若仍 `LOAD_TIMEOUT started=true`，按新增的 `stream`/`ffmpeg`/`ytdl_hook` info 日志定位 mpv 打开自定义流 URL 时的挂起点。
- gpu-next 在目标 Amlogic 盒子实际出画面、`current-vo`/`vo-configured` 属性值；gpu-next 不可用时的错误页与日志（非无限缓冲）。
- 暂停中切内核/重载保持暂停；EOF 自动下一集；弱网 `paused-for-cache` 缓冲圈；401/404/网络错误分类；音频焦点丢失/恢复/duck 实机行为；release/切集/自动 mpv 兜底无泄漏或崩溃。
- logcat 过滤 `Mpv`/`PlayerActivity`/`Playback` 确认无 token/URL 泄露并核对实际生效选项。
