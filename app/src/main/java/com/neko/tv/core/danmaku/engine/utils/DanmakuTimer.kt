/*
 * The MIT License (MIT)
 *
 * Copyright 2021 Kwai, Inc. All rights reserved.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.neko.tv.core.danmaku.engine.utils

/**
 * ECS 框架的计时器。
 *
 * Fork 变更：支持注入 [DanmakuClock] 外部时间源。注入后当前时间完全由外部视频时间决定，
 * 帧增量由相邻两次外部时间差计算并钳制；暂停时增量为 0，seek 由 seekTo 重设基线；
 * 倍速由外部时间体现，内部 factor 固定为 1.0 避免双重倍速。未注入时保留原有自计时行为。
 */
class DanmakuTimer(externalClock: DanmakuClock? = null) {

  companion object {
    private fun systemTimeMs(): Long = System.nanoTime() / 1_000_000L

    /** Maximum forward jump accepted in a single frame to avoid a huge animation step. */
    const val MAX_FORWARD_STEP_MS: Long = 1_000L
  }

  private val clock: DanmakuClock? = externalClock
  private var lastExternalTimeMs = 0L
  private var hasExternalBaseline = false
  private var currentNanoTime = 0L

  val usesExternalClock: Boolean
    get() = clock != null

  var lastFrameTime = 0L
    private set

  /**
   * 时间倍速。使用外部时钟时倍速由外部时间体现，此值固定为 1.0。
   */
  var factor = 1.0f

  /**
   * 是否已暂停
   */
  var paused = true

  /**
   * 距上一次有效 update 的 deltaTime，单位：秒
   */
  var deltaTimeSeconds = 0f

  /**
   * 当前时间戳（毫秒）
   */
  val currentTimeMs: Long
    get() = clock?.let { it.currentTimeMs().coerceAtLeast(0L) } ?: (currentNanoTime / 1_000_000L)

  fun start(startTimeMs: Long = currentTimeMs, factor: Float = this.factor) {
    paused = false
    this.factor = if (clock != null) 1.0f else factor
    if (clock != null) {
      lastExternalTimeMs = clock.currentTimeMs().coerceAtLeast(0L)
      hasExternalBaseline = false
    } else {
      currentNanoTime = startTimeMs * 1_000_000L
    }
    lastFrameTime = systemTimeMs()
  }

  fun resume() {
    if (paused) {
      paused = false
      if (clock != null) {
        lastExternalTimeMs = clock.currentTimeMs().coerceAtLeast(0L)
        hasExternalBaseline = true
      } else {
        lastFrameTime = systemTimeMs()
      }
    }
  }

  fun step(deltaTimeSeconds: Float? = null) {
    val external = clock
    if (external != null) {
      val now = external.currentTimeMs().coerceAtLeast(0L)
      val deltaMs = if (paused || !hasExternalBaseline) {
        0L
      } else {
        (now - lastExternalTimeMs).coerceIn(0L, MAX_FORWARD_STEP_MS)
      }
      hasExternalBaseline = true
      lastExternalTimeMs = now
      currentNanoTime = now * 1_000_000L
      this.deltaTimeSeconds = deltaMs / 1_000f
      lastFrameTime = systemTimeMs()
      return
    }
    val time = systemTimeMs()
    var deltaMs = if (paused) {
      0L
    } else {
      deltaTimeSeconds?.times(1_000f)?.toLong() ?: (time - lastFrameTime)
    }
    deltaMs = (deltaMs * factor).toLong()
    currentNanoTime += deltaMs * 1_000_000L
    this.deltaTimeSeconds = deltaMs / 1_000f
    lastFrameTime = time
  }
}
