package com.neko.tv.feature.player

import kotlin.math.abs
import kotlin.math.roundToInt

/** Continuous player values adjusted through the bottom-HUD stepper (emby-stepper.html). */
enum class PlayerStepperKind {
    SUBTITLE_DELAY,
    SUBTITLE_SIZE,
    VOLUME,
    AUDIO_DELAY,
    ZOOM,
    SPEED,
    PICTURE_BRIGHTNESS,
    PICTURE_CONTRAST,
    PICTURE_SATURATION,
    PICTURE_GAMMA,
}

enum class PlayerStepperFocus {
    ADJUST,
    BUTTONS,
}

/**
 * Integer-indexed adjustment spec. Values are stored as raw integers (tenths of a second, percent,
 * milliseconds or hundredths of a playback speed) so stepping never accumulates float error.
 * [digits] is also the decimal scale used to render raw values (raw / 10^digits).
 */
data class PlayerStepperSpec(
    val kind: PlayerStepperKind,
    val min: Int,
    val max: Int,
    val step: Int,
    val default: Int,
    val digits: Int,
    val signed: Boolean,
    val unit: String,
    val unitSpace: Boolean,
    val labelEvery: Int,
    val accel: List<Int>,
) {
    init {
        require(step > 0) { "step must be positive" }
        require(max > min) { "max must be greater than min" }
        require((max - min) % step == 0) { "range must be divisible by step" }
        require(default in min..max) { "default must be inside [min, max]" }
        require(digits in 0..3) { "digits out of range" }
        require(labelEvery > 0) { "labelEvery must be positive" }
        require(accel.size == 3) { "accel must have 3 tiers" }
    }

    val steps: Int get() = (max - min) / step

    val defaultIndex: Int get() = indexOf(default)

    /** Nearest step index for a persisted raw value; clamped into [0, steps]. */
    fun indexOf(raw: Int): Int {
        val clamped = raw.coerceIn(min, max)
        return ((clamped - min) + step / 2) / step
    }
}

val PLAYER_STEPPER_ACCEL_STANDARD: List<Int> = listOf(1, 5, 10)
val PLAYER_STEPPER_ACCEL_SPEED: List<Int> = listOf(1, 3, 6)

const val PLAYER_STEPPER_RESET_COLUMN: Int = 0
const val PLAYER_STEPPER_DONE_COLUMN: Int = 1
const val PLAYER_STEPPER_BUTTON_COUNT: Int = 2

fun playerStepperSpec(kind: PlayerStepperKind): PlayerStepperSpec = when (kind) {
    PlayerStepperKind.SUBTITLE_DELAY -> PlayerStepperSpec(
        kind = kind,
        min = -50,
        max = 50,
        step = 1,
        default = 0,
        digits = 1,
        signed = true,
        unit = "s",
        unitSpace = true,
        labelEvery = 10,
        accel = PLAYER_STEPPER_ACCEL_STANDARD,
    )
    PlayerStepperKind.SUBTITLE_SIZE -> PlayerStepperSpec(
        kind = kind,
        min = 80,
        max = 200,
        step = 10,
        default = 100,
        digits = 0,
        signed = false,
        unit = "%",
        unitSpace = false,
        labelEvery = 2,
        accel = PLAYER_STEPPER_ACCEL_STANDARD,
    )
    PlayerStepperKind.VOLUME -> PlayerStepperSpec(
        kind = kind,
        min = 0,
        max = 100,
        step = 5,
        default = 80,
        digits = 0,
        signed = false,
        unit = "%",
        unitSpace = false,
        labelEvery = 2,
        accel = PLAYER_STEPPER_ACCEL_STANDARD,
    )
    PlayerStepperKind.AUDIO_DELAY -> PlayerStepperSpec(
        kind = kind,
        min = -500,
        max = 500,
        step = 50,
        default = 0,
        digits = 0,
        signed = true,
        unit = "ms",
        unitSpace = true,
        labelEvery = 2,
        accel = PLAYER_STEPPER_ACCEL_STANDARD,
    )
    PlayerStepperKind.ZOOM -> PlayerStepperSpec(
        kind = kind,
        min = 50,
        max = 200,
        step = 5,
        default = 100,
        digits = 0,
        signed = false,
        unit = "%",
        unitSpace = false,
        labelEvery = 2,
        accel = PLAYER_STEPPER_ACCEL_STANDARD,
    )
    PlayerStepperKind.SPEED -> PlayerStepperSpec(
        kind = kind,
        min = 25,
        max = 400,
        step = 5,
        default = 100,
        digits = 2,
        signed = false,
        unit = "×",
        unitSpace = false,
        labelEvery = 5,
        accel = PLAYER_STEPPER_ACCEL_SPEED,
    )
    PlayerStepperKind.PICTURE_BRIGHTNESS,
    PlayerStepperKind.PICTURE_CONTRAST,
    PlayerStepperKind.PICTURE_SATURATION,
    PlayerStepperKind.PICTURE_GAMMA,
    -> PlayerStepperSpec(
        kind = kind,
        min = -50,
        max = 50,
        step = 5,
        default = 0,
        digits = 0,
        signed = true,
        unit = "",
        unitSpace = false,
        labelEvery = 4,
        accel = PLAYER_STEPPER_ACCEL_STANDARD,
    )
}

fun stepperClampIndex(spec: PlayerStepperSpec, index: Int): Int = index.coerceIn(0, spec.steps)

fun stepperRawAt(spec: PlayerStepperSpec, index: Int): Int =
    spec.min + stepperClampIndex(spec, index) * spec.step

/** Applies one direction event with an already accelerated step count; stops at boundaries. */
fun stepperApplyStep(spec: PlayerStepperSpec, index: Int, direction: Int, multiplier: Int): Int {
    if (direction == 0 || multiplier <= 0) return stepperClampIndex(spec, index)
    val delta = if (direction > 0) multiplier else -multiplier
    return stepperClampIndex(spec, index + delta)
}

/** Long-press tiers: < 500ms normal, 500-1400ms first acceleration, after 1400ms max tier. */
fun stepperAccelMultiplier(elapsedMs: Long, accel: List<Int>): Int = when {
    elapsedMs < 500L -> accel[0]
    elapsedMs <= 1_400L -> accel[1]
    else -> accel[2]
}

fun stepperIsChanged(openIndex: Int, currentIndex: Int): Boolean = openIndex != currentIndex

fun stepperSpeedRaw(speed: Float): Int = (speed * 100f).roundToInt()

fun stepperSpeedValue(raw: Int): Float = raw / 100f

fun stepperRawNumber(spec: PlayerStepperSpec, raw: Int): String {
    val scale = when (spec.digits) {
        0 -> 1
        1 -> 10
        2 -> 100
        else -> 1000
    }
    val absolute = abs(raw)
    val whole = absolute / scale
    val fraction = absolute % scale
    return buildString {
        when {
            raw < 0 -> append('-')
            raw > 0 && spec.signed -> append('+')
        }
        append(whole)
        if (spec.digits > 0) {
            append('.')
            append(fraction.toString().padStart(spec.digits, '0'))
        }
    }
}

fun formatPlayerStepperNumber(spec: PlayerStepperSpec, index: Int): String =
    stepperRawNumber(spec, stepperRawAt(spec, index))

/** Unsigned ruler label for a tick index (never shows a leading "+"). */
fun stepperTickLabel(spec: PlayerStepperSpec, index: Int): String =
    stepperRawNumber(spec.copy(signed = false), stepperRawAt(spec, index))

/** Absolute scaled number without sign/unit (used by semantic wording). */
fun stepperAbsNumber(spec: PlayerStepperSpec, raw: Int): String =
    stepperRawNumber(spec.copy(signed = false, unit = "", unitSpace = false), abs(raw))

fun formatPlayerStepperValue(spec: PlayerStepperSpec, index: Int): String {
    val number = formatPlayerStepperNumber(spec, index)
    return if (spec.unitSpace) "$number ${spec.unit}" else "$number${spec.unit}"
}

/** Current raw value of a stepper kind from the player UI state. */
fun playerStepperRawValue(kind: PlayerStepperKind, uiState: PlayerUiState): Int = when (kind) {
    PlayerStepperKind.SUBTITLE_DELAY -> uiState.subtitleDelayTenths
    PlayerStepperKind.SUBTITLE_SIZE -> uiState.subtitleSizePercent
    PlayerStepperKind.VOLUME -> uiState.volumePercent
    PlayerStepperKind.AUDIO_DELAY -> uiState.audioDelayMs
    PlayerStepperKind.ZOOM -> uiState.videoZoomPercent
    PlayerStepperKind.SPEED -> stepperSpeedRaw(uiState.playbackSpeed)
    PlayerStepperKind.PICTURE_BRIGHTNESS -> uiState.videoBrightness
    PlayerStepperKind.PICTURE_CONTRAST -> uiState.videoContrast
    PlayerStepperKind.PICTURE_SATURATION -> uiState.videoSaturation
    PlayerStepperKind.PICTURE_GAMMA -> uiState.videoGamma
}

fun playerStepperIndexOfState(kind: PlayerStepperKind, uiState: PlayerUiState): Int =
    playerStepperSpec(kind).indexOf(playerStepperRawValue(kind, uiState))

const val PLAYER_STEPPER_SUB_DELAY_KEY: String = "sub:delay"
const val PLAYER_STEPPER_SUB_SIZE_KEY: String = "sub:size"
const val PLAYER_STEPPER_AUDIO_VOLUME_KEY: String = "audio:volume"
const val PLAYER_STEPPER_AUDIO_DELAY_KEY: String = "audio:delay"
const val PLAYER_STEPPER_AV_ZOOM_KEY: String = "av:zoom"
const val PLAYER_STEPPER_AV_SPEED_KEY: String = "av:speed"
const val PLAYER_STEPPER_PICTURE_BRIGHTNESS_KEY: String = "picture:brightness"
const val PLAYER_STEPPER_PICTURE_CONTRAST_KEY: String = "picture:contrast"
const val PLAYER_STEPPER_PICTURE_SATURATION_KEY: String = "picture:saturation"
const val PLAYER_STEPPER_PICTURE_GAMMA_KEY: String = "picture:gamma"

/** Maps a side-panel row key to the stepper it opens; null for regular rows. */
fun playerStepperKindForRowKey(key: String): PlayerStepperKind? = when (key) {
    PLAYER_STEPPER_SUB_DELAY_KEY -> PlayerStepperKind.SUBTITLE_DELAY
    PLAYER_STEPPER_SUB_SIZE_KEY -> PlayerStepperKind.SUBTITLE_SIZE
    PLAYER_STEPPER_AUDIO_VOLUME_KEY -> PlayerStepperKind.VOLUME
    PLAYER_STEPPER_AUDIO_DELAY_KEY -> PlayerStepperKind.AUDIO_DELAY
    PLAYER_STEPPER_AV_ZOOM_KEY -> PlayerStepperKind.ZOOM
    PLAYER_STEPPER_AV_SPEED_KEY -> PlayerStepperKind.SPEED
    PLAYER_STEPPER_PICTURE_BRIGHTNESS_KEY -> PlayerStepperKind.PICTURE_BRIGHTNESS
    PLAYER_STEPPER_PICTURE_CONTRAST_KEY -> PlayerStepperKind.PICTURE_CONTRAST
    PLAYER_STEPPER_PICTURE_SATURATION_KEY -> PlayerStepperKind.PICTURE_SATURATION
    PLAYER_STEPPER_PICTURE_GAMMA_KEY -> PlayerStepperKind.PICTURE_GAMMA
    else -> null
}

/** Clamped horizontal navigation in the stepper button row (RESET / DONE, no wrap). */
fun stepperMoveButtonColumn(
    currentColumn: Int,
    direction: Int,
    count: Int = PLAYER_STEPPER_BUTTON_COUNT,
): Int {
    if (count <= 0) return 0
    return (currentColumn + direction).coerceIn(0, count - 1)
}

data class PlayerStepperFocusState(
    val focus: PlayerStepperFocus = PlayerStepperFocus.ADJUST,
    val buttonColumn: Int = PLAYER_STEPPER_DONE_COLUMN,
)

/**
 * UP/DOWN focus transitions inside the stepper: ADJUST -> BUTTONS lands on the last stayed
 * column; BUTTONS -> ADJUST via UP. Left/right button movement is handled by
 * [stepperMoveButtonColumn]; left/right in the adjust block adjusts the value.
 */
fun moveStepperFocus(
    state: PlayerStepperFocusState,
    direction: PlayerDirection,
): PlayerStepperFocusState = when (direction) {
    PlayerDirection.DOWN -> if (state.focus == PlayerStepperFocus.ADJUST) {
        state.copy(focus = PlayerStepperFocus.BUTTONS)
    } else {
        state
    }
    PlayerDirection.UP -> if (state.focus == PlayerStepperFocus.BUTTONS) {
        state.copy(focus = PlayerStepperFocus.ADJUST)
    } else {
        state
    }
    PlayerDirection.LEFT, PlayerDirection.RIGHT -> state
}
