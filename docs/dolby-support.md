# 杜比支持与“从不请求服务器转码”说明

## 1. 全局规则：从不请求服务器转码

- `PlaybackInfo` 请求恒为 `EnableDirectPlay=true`、`EnableDirectStream=true`、`EnableTranscoding=false`、`MaxStreamingBitrate=1000000000`。
- `DeviceProfiles.forEngine` 对 Media3 / mpv 输出同一份最大化 DirectPlay Profile：容器含 `avi/mkv/...`，视频含 `hevc/av1/mpeg4/mpeg2video/...`，音频含 `ac3/eac3/dts/truehd/pcm/...`，字幕 `srt/vtt/sub/ass/ssa/txt` 全部 External；`TranscodingProfiles` 为空。
- `playbackQuality`、`preferDirectPlay`、`wifiOnlyHighDef` 不再影响 `PlaybackInfo` 请求（设置页已移除对应行，字段保留兼容旧 DataStore）。
- `PlaybackStreamResolver` 忽略服务器返回的 `PlayMethod=Transcode` 与 `TranscodingUrl`，始终构造本地静态直放 URL：
  - 优先使用 `MediaSource.DirectStreamUrl`；
  - 缺失时拼 `/Videos/{itemId}/stream.{container}?Static=true&MediaSourceId=…&PlaySessionId=…`（无容器时省略 `.container`）。
- 响应带 `ErrorCode` 且无 `MediaSources`，或空 `MediaSources`：抛 `PlaybackInfo returned no media sources` → 错误页 `NO_MEDIA_SOURCE`，绝不使用 `master.m3u8` HLS 转码。
- 控制器不再有转码重载分支：音轨/字幕（含 Media3 外挂字幕）切换一律本地引擎选轨，0 新增 `PlaybackInfo`；`PlayMethod` 上报恒为 `DirectPlay`。

## 2. 杜比格式识别与展示

- 纯函数 `core/player/DolbyFormats.kt`：
  - `classifyVideoDynamicRange`：`DOVI*` / `DOLBY` → Dolby Vision；`HDR10+` → HDR10+；`HLG` → HLG；`HDR10`/PQ → HDR10；`SDR` → SDR；未知返回 null。
  - `isDolbyAtmos`：仅当 Emby 的 `Profile` 或 `ChannelLayout` 明确包含 `Atmos` 时返回 true，不从 codec 猜测。
- `PlaybackSessionPlan` 末尾携带片源元数据：`videoRangeType / videoRange / colorTransfer / videoProfile / videoBitDepth / audioProfile / audioChannels / audioChannelLayout`，以及派生 `sourceDynamicRange / sourceIsDolbyVision / sourceIsDolbyAtmos`。
- 引擎真实上报（`PlayerEngineState` → `PlayerSessionState` → `PlayerUiState`）：
  - Media3：从 `videoFormat.sampleMimeType`（`video/dolby-vision`）、`codecs`（`dvhe/dvh1/dva1/dvav`）与 `colorInfo.colorTransfer`（ST2084/HLG）得到真实动态范围；`audioFormat.channelCount` 得到声道数。
  - mpv：读取 `video-params/dolby-vision-profile`、`video-codec`、`video-params/gamma` 与 `audio-params/channel-count`；属性不存在时返回 null/0，不猜测。
- 播放信息浮层新增真实字段行：`动态范围`（引擎真实值优先，否则片源元数据并标注“（片源）”）、`音频规格`（来自片源的 profile 与 Atmos 标记）、`音频声道`、`音频直通`（当前开关）。不新增顶部 Atmos / Dolby Vision 徽章。
- 顶部提示：`shouldShowDolbyVisionHint` 仅在 Media3 + 片源为 DV + 引擎尚未上报 DV 输出时显示“当前内核可能无法正确显示杜比视界，可切换为 mpv 本地处理（不会请求服务器转码）”；引擎上报 DV 后自动消失，mpv 不显示。

## 3. 本地兼容播放（不做本地视频重编码）

- **音频**：
  - mpv 自带 TrueHD / DTS / DTS-HD / EAC3 解码器，默认本地解码为 PCM 输出，`audio-channels` 支持 auto/stereo/5.1/7.1 降混/升混。
  - 开启直通时 `audio-spdif=ac3,eac3,dts,dts-hd,truehd`；设备 AudioTrack 不支持时由 mpv 退回本地解码，不请求服务器转码。
  - 若 mpv 仍报 `AUDIO_OUTPUT` 错误，控制器以同一 plan/位置本地重建 mpv 一次：立体声 PCM（`audioOutputChannels=STEREO`、`mpvAudioPassthrough=false`，仅内存设置，不落盘），0 新增 `PlaybackInfo/Playing/Stopped`；再次失败进入 `MPV_AUDIO_OUTPUT` 错误页。
  - Media3 依赖平台解码器；失败时 AUTO 内核本地切 mpv 一次，显式内核进入错误页（重试 / 切换内核）。
- **视频**：mpv 固定 `vo=gpu-next` 做 HDR10/HLG 本地 GPU 色调映射；杜比视界（尤其 Profile 5）能否正确显示取决于设备解码器与当前 libmpv/libplacebo 的 DV 处理能力，必须真机验证；本地**不做**视频重编码（改编码/降分辨率/降码率），失败只显示错误页/提示切换内核。
- Atmos 对象音效仅在原码直通时保留；解码为 PCM 后为普通多声道，无法在本地重建对象元数据。

## 4. 测试与验收

- 单测：`DolbyFormatsTest`（识别边界）、`PlaybackStreamResolverTest`（DV/Atmos 元数据、忽略 Transcode 响应、版本列表）、`PlaybackStreamResolverErrorCodeTest`（ErrorCode 无源抛错、忽略 TranscodingUrl）、`DeviceProfilesTest`（统一最大化直放、无转码 Profile）、`PlaybackApiContractTest` / `StoreIntegrationTest`（请求 JSON 恒直放）、`PlaybackEnhancementsTest`（音轨/字幕本地切换 0 新增 PlaybackInfo、mpv AUDIO_OUTPUT 一次本地立体声重建）、`EnginePlaybackConfigTest`（`audio-spdif` 列表）、`PlayerPrototypeModelsTest`（信息浮层真实字段与 DV 提示条件）。
- 真机清单：DV Profile 5/8 + TrueHD/EAC3 Atmos 片源在目标盒子上验证实际直放/本地解码/声道输出与信息浮层一致；确认 Emby 会话为 DirectPlay、无转码任务、无 `master.m3u8` 请求、无额外 `PlaybackInfo`。
