# AkDanmaku fork 说明（弹幕渲染阶段 1）

## 基线与许可

- 上游：`KwaiAppTeam/AkDanmaku`（MIT License，Copyright 2021 Kwai, Inc.）
- 源码迁入：`app/src/main/java/com/neko/tv/core/danmaku/engine/`
- 包名：`com.kuaishou.akdanmaku` → `com.neko.tv.core.danmaku.engine`
- 许可全文：`app/src/main/assets/licenses/AKDANMAKU_LICENSE.txt`
- 传递依赖：libGDX 1.10.0（Apache-2.0）、Ashley 1.7.3（Apache-2.0），许可全文位于
  `app/src/main/assets/licenses/LIBGDX_LICENSE.txt`、`ASHLEY_LICENSE.txt`

## 相对上游的修改

1. **移除 native libGDX 依赖**
   - 上游源码实际只使用 libGDX 纯 Java 类（`com.badlogic.gdx.utils.*`、`math.MathUtils`），
     不调用 `Gdx.*`、GL、文件或 Android backend。
   - 工程只依赖 `com.badlogicgames.gdx:gdx` 和 `ashley`，不引入 `gdx-backend-android` /
     `gdx-platform`；`app/build.gradle.kts` 的 `jniLibs.excludes` 额外排除 `**/libgdx.so`，
     避免上游 AAR 中 4KB 对齐的旧 `libgdx.so` 进入 APK。
2. **外部时钟接口**
   - 新增 `DanmakuClock`（`utils/DanmakuClock.kt`）与构造函数注入。
   - `DanmakuTimer` 注入外部时钟后，`currentTimeMs` 直接读取视频时间，`step` 使用相邻外部时间差并
     钳制最大前向步长（1s）；暂停/未建立基线时 delta 为 0；倍速由外部时间体现，内部 factor 固定 1.0。
   - `DanmakuPlayer` / `DanmakuEngine` / `DanmakuContext` 支持注入时钟；未注入时保留原自计时行为。
3. **seek 与暂停生命周期**
   - `DanmakuPlayer.seekTo` 通过 action handler 串行执行，`DanmakuEngine.seekTo` 调用
     `DataSystem.clearForSeek()` 清理当前活跃实体与切片并强制重建。
   - `DanmakuPlayer.pause()` 停止 Choreographer 帧循环并解除 draw 握手；
     `start()` 可重新恢复；`release()` 释放 waiting frame、移除回调并关闭线程。
4. **时间基准修正**
   - `DanmakuTimer` 的 `lastFrameTime` 使用 `System.nanoTime()/1_000_000` 毫秒；
     `ElapsedTimeFilter` 同步改为同一时间基准。
5. **TV 字号与密度过滤修正**
   - `SimpleRenderer` 字号按 `(displayer.density - 0.6)` 归一化到 1.2–2.0 并叠加视口宽度/1920（1.0–2.0），
     修复 1080p 低 density TV 盒子 25 号字只剩约 10px 的问题；手机高 density 保持原比例。
   - `QuantityFilter` 的 `filterFactor` 初始化改为 `1 / maxCount`（`Delegates.observable` 初始赋值不触发回调），
     弹幕密度百分比恢复生效。

## App 侧接入

- `core/danmaku/PlaybackDanmakuClock.kt`：以播放器上报位置为锚点，按单调时钟与倍速插值；
  暂停/缓冲/准备/重载/切轨/切集/切内核时冻结；seek 预览跟随目标；位置偏差超过 200ms 重锚。
- `feature/player/PlayerDanmakuOverlay.kt`：不可聚焦的 `DanmakuView` 覆盖层，放在视频/字幕层之上、
  暂停遮罩和 HUD 之下；通过 `uiState` 更新时钟状态，通过 `progressFlow` 更新位置/seek。
- 阶段 1 验证数据：`app/src/debug/java/.../DebugDanmakuSample.kt` 提供本地示例弹幕；
  `app/src/release/...` 返回空列表，Release 不包含示例数据。
- 不新增任何网络请求，不修改 `PlaybackInfo` / `Playing` / `Progress` / `Stopped` 契约。

## 单元测试

- `core/danmaku/PlaybackDanmakuClockTest.kt`：插值、暂停/忙碌冻结、倍速、seek 预览/提交、
  偏差重锚、timeline key 重置、无效倍速。
- `core/danmaku/engine/utils/DanmakuTimerTest.kt`：外部时钟、暂停零 delta、前后跳变钳制、
  seek 基线重置、暂停恢复、默认内部时钟。

## 验证

- 构建与单测只在 GitHub Actions 执行：`assembleDebug assembleRelease testDebugUnitTest`。
- Release APK 需确认不含 `libgdx.so`，且仍只包含 `libmpv.so` 的 arm64-v8a / armeabi-v7a。
- 真机验证 Media3/mpv 播放、暂停、缓冲、seek、倍速、长按快进/回退、切集、切内核，
  以及 HUD/面板层级和焦点不被弹幕覆盖层拦截。
