# Jellyfin Media3 FFmpeg 音频解码扩展

## 背景

`Media3PlayerEngine` 默认只使用系统 MediaCodec 解码音频。部分 Android TV / 盒子没有
DTS、DTS-HD、TrueHD 或 EAC3 的硬解/软解解码器，导致：

- `kernel=AUTO`：Media3 播放失败后走本地切 mpv 兜底（`AUTO` 单次兜底）；
- 显式 `kernel=MEDIA3`：直接进入错误页；
- 关闭直通时这些音轨基本无法播放。

Jellyfin 并没有维护替换整个 Media3 的内核：Jellyfin Android 自身使用标准 `androidx.media3`，
并额外发布了一个 Media3 扩展 `org.jellyfin.media3:media3-ffmpeg-decoder`。本应用接入同一扩展，
为 Media3 增加**音频软件解码兜底**。

## 依赖与版本

- 坐标：`org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1`（Maven Central）
- 版本后缀 `+1` 对齐 `androidx.media3` 1.8.0：其 POM 依赖 `media3-decoder:1.8.0` 与
  `media3-exoplayer:1.8.0`，与本项目现有 Media3 1.8.0 完全匹配；不要单独升级到 `1.9.0+1`
  （需要同时升级 Media3）。
- 与其它 Media3 依赖一样排除 `org.jetbrains.kotlin:kotlin-bom`，避免 Gradle 解析冲突。
- AAR 内含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 四个 ABI 的 `libffmpegJNI.so`；
  项目 `ndk.abiFilters` 只打包前两个 ARM ABI。
- 许可证：**GPL-3.0**。已在关于页开源许可列表（`Jellyfin Media3 FFmpeg Decoder`）、
  `app/src/main/assets/licenses/JELLYFIN_MEDIA3_FFMPEG_LICENSE.txt` 与关于页内核信息行中披露。

扩展内置的 FFmpeg 解码器（来自 jellyfin-androidx-media 的 `build.sh`）：

```
flac alac pcm_mulaw pcm_alaw mp3 aac ac3 eac3 dca mlp truehd
```

## 接线方式

`Media3PlayerEngine.buildPlayer` 中：

```kotlin
DefaultRenderersFactory(context)
    .setEnableDecoderFallback(true)
    .setExtensionRendererMode(EngineConfigMappers.media3ExtensionRendererMode())
```

- 使用 `EXTENSION_RENDERER_MODE_ON`，不采用 `PREFER`：
  - 正常可用的 MediaCodec 硬解/软解与直通仍然优先；
  - 只有平台无法提供可用解码器时，Media3 才选择扩展的 `FfmpegAudioRenderer`
    将 AC3/EAC3/DTS/TrueHD/FLAC/ALAC/AAC/MP3/PCM 解码为 PCM；
  - 直通（`media3AudioPassthrough`）与 passthrough MIME 偏好保持不变。
- 扩展只处理音频；视频仍由 MediaCodec 解码（`hwDec`/`setMediaCodecSelector` 过滤逻辑不变）。
- 不依赖实验性 `ExperimentalFfmpegVideoRenderer`（该 AAR 未启用视频解码器，且 Media3 1.8.0
  中它固定返回不支持）。

## 不变量

- 不增加也不减少任何网络请求：不改变 `PlaybackInfo`、`Playing`、`Progress`、`Stopped`
  的次数与时机，不请求服务端转码。
- `kernel=AUTO` 的 `MEDIA3 → MPV` 单次本地兜底保留；显式内核失败仍进入错误页。
- 不新增设置项；`hwDec` 语义（视频硬解偏好）不变，音频软解兜底仅在无可用平台解码器时生效。
- 诊断日志 `Engine ready kernel=Media3 ... ffmpegAudio=on` 只记录布尔状态，不含 URL/token。

## 验证

CI 构建与单测（GitHub Actions）通过后，真机重点检查：

1. DTS / DTS-HD MA / TrueHD / EAC3 MKV：显式 Media3 可播放，`kernel=AUTO` 不再因音频解码
   失败切到 mpv。
2. 关闭直通与开启直通两条路径均正常；支持直通的设备仍走直通。
3. 原有 H.264/HEVC/AAC MP4、MKV 播放、字幕（含外挂 srt/vtt）、音轨切换、切内核、进度与
   `Stopped` 行为无回归。
4. Release APK 只包含 `lib/arm64-v8a/libffmpegJNI.so` 与 `lib/armeabi-v7a/libffmpegJNI.so`，
   不含 x86/x86_64；R8 开启后仍能加载 FFmpeg 音频扩展。
