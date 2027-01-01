package com.neko.tv.feature.settings

import com.neko.tv.BuildConfig
import java.util.Locale

/** Three focus regions of the About prototype: top bar, left actions, right info rows. */
enum class AboutFocusArea {
    TOP,
    LEFT,
    RIGHT,
}

enum class AboutDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

data class AboutFocusPosition(
    val area: AboutFocusArea = AboutFocusArea.TOP,
    val index: Int = 0,
)

/** Focus state + remembered last index per region (prototype `lastIndex` map). */
data class AboutFocusState(
    val position: AboutFocusPosition = AboutFocusPosition(),
    val lastTop: Int = 0,
    val lastLeft: Int = 0,
    val lastRight: Int = 0,
)

fun initialAboutFocusState(): AboutFocusState = AboutFocusState()

fun aboutAreaCount(area: AboutFocusArea, rightCount: Int, leftCount: Int = 3): Int = when (area) {
    AboutFocusArea.TOP -> 1
    AboutFocusArea.LEFT -> leftCount.coerceAtLeast(1)
    AboutFocusArea.RIGHT -> rightCount.coerceAtLeast(0)
}

/**
 * Pure D-pad transition matching the About prototype:
 * - UP/DOWN move inside the area; at the edges they move to the adjacent area's remembered index.
 * - LEFT only moves RIGHT -> LEFT; RIGHT moves TOP -> LEFT and LEFT -> RIGHT.
 * - Horizontal moves clamp (never wrap); RIGHT is skipped when there are no info rows.
 */
fun moveAboutFocus(
    state: AboutFocusState,
    direction: AboutDirection,
    rightCount: Int,
    leftCount: Int = 3,
): AboutFocusState {
    val order = buildList {
        add(AboutFocusArea.TOP)
        add(AboutFocusArea.LEFT)
        if (rightCount > 0) add(AboutFocusArea.RIGHT)
    }
    val areas = order
    val currentArea = state.position.area.takeIf { it in areas } ?: AboutFocusArea.TOP
    val currentPos = areas.indexOf(currentArea).coerceAtLeast(0)
    val currentCount = aboutAreaCount(currentArea, rightCount, leftCount).coerceAtLeast(1)
    val currentIndex = state.position.index.coerceIn(0, currentCount - 1)

    fun remembered(area: AboutFocusArea): Int = when (area) {
        AboutFocusArea.TOP -> state.lastTop.coerceIn(0, 0)
        AboutFocusArea.LEFT -> state.lastLeft.coerceIn(0, leftCount.coerceAtLeast(1) - 1)
        AboutFocusArea.RIGHT -> state.lastRight.coerceIn(0, (rightCount - 1).coerceAtLeast(0))
    }

    fun result(area: AboutFocusArea, index: Int): AboutFocusState {
        val safeIndex = index.coerceIn(0, (aboutAreaCount(area, rightCount, leftCount) - 1).coerceAtLeast(0))
        return state.copy(
            position = AboutFocusPosition(area, safeIndex),
            lastTop = if (area == AboutFocusArea.TOP) safeIndex else state.lastTop,
            lastLeft = if (area == AboutFocusArea.LEFT) safeIndex else state.lastLeft,
            lastRight = if (area == AboutFocusArea.RIGHT) safeIndex else state.lastRight,
        )
    }

    return when (direction) {
        AboutDirection.UP -> {
            if (currentIndex > 0) {
                result(currentArea, currentIndex - 1)
            } else if (currentPos > 0) {
                val target = areas[currentPos - 1]
                result(target, remembered(target))
            } else {
                result(currentArea, currentIndex)
            }
        }
        AboutDirection.DOWN -> {
            if (currentIndex < currentCount - 1) {
                result(currentArea, currentIndex + 1)
            } else if (currentPos < areas.lastIndex) {
                val target = areas[currentPos + 1]
                result(target, remembered(target))
            } else {
                result(currentArea, currentIndex)
            }
        }
        AboutDirection.LEFT -> when (currentArea) {
            AboutFocusArea.RIGHT -> result(AboutFocusArea.LEFT, remembered(AboutFocusArea.LEFT))
            else -> result(currentArea, currentIndex)
        }
        AboutDirection.RIGHT -> when (currentArea) {
            AboutFocusArea.TOP -> result(AboutFocusArea.LEFT, remembered(AboutFocusArea.LEFT))
            AboutFocusArea.LEFT -> if (rightCount > 0) {
                result(AboutFocusArea.RIGHT, remembered(AboutFocusArea.RIGHT))
            } else {
                result(currentArea, currentIndex)
            }
            AboutFocusArea.RIGHT -> result(currentArea, currentIndex)
        }
    }
}

fun moveAboutLicenseFocusIndex(currentIndex: Int, delta: Int, itemCount: Int): Int {
    if (itemCount <= 0) return 0
    return (currentIndex + delta).coerceIn(0, itemCount - 1)
}

const val ABOUT_MIN_SDK: Int = 26
const val ABOUT_ROW_HEIGHT_PX: Float = 84f
const val ABOUT_VIEW_HEIGHT_PX: Float = 800f
const val ABOUT_SCROLL_PAD_PX: Float = 120f

/** Maximum right-column scroll offset; the last row keeps a 120px bottom pad. */
fun aboutMaxScrollOffset(
    contentHeight: Float,
    viewportHeight: Float = ABOUT_VIEW_HEIGHT_PX,
    pad: Float = ABOUT_SCROLL_PAD_PX,
): Float = (contentHeight - viewportHeight + pad).coerceAtLeast(0f)

/**
 * Scroll offset that keeps the focused right-column row fully inside the viewport with at least
 * [pad] clearance on both edges; leaving the right column resets the offset to 0.
 */
fun computeAboutScrollOffset(
    currentOffset: Float,
    focusArea: AboutFocusArea,
    focusTop: Float,
    focusHeight: Float,
    contentHeight: Float,
    viewportHeight: Float = ABOUT_VIEW_HEIGHT_PX,
    pad: Float = ABOUT_SCROLL_PAD_PX,
): Float {
    val maxOffset = aboutMaxScrollOffset(contentHeight, viewportHeight, pad)
    if (focusArea != AboutFocusArea.RIGHT) return 0f
    var offset = currentOffset.coerceIn(0f, maxOffset)
    val bottom = focusTop + focusHeight
    if (focusTop - offset < pad) {
        offset = focusTop - pad
    } else if (bottom - offset > viewportHeight - pad) {
        offset = bottom - (viewportHeight - pad)
    }
    return offset.coerceIn(0f, maxOffset)
}

/** Real device facts loaded locally (no network); blank/0 values are omitted by the UI. */
data class AboutDeviceInfo(
    val buildDate: String = "",
    val displayResolution: String = "",
    val displayRefreshRate: String = "",
    val availableStorageBytes: Long = 0L,
)

/** Formats available bytes as GB with one decimal; null when unknown. */
fun formatStorageAvailable(bytes: Long): String? {
    if (bytes <= 0L) return null
    val gib = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f GB", gib)
}

/** Formats a refresh rate without trailing zeros (60 -> "60 Hz", 59.94 -> "59.94 Hz"). */
fun formatRefreshRate(hz: Float): String? {
    if (!hz.isFinite() || hz <= 0f) return null
    val text = if (hz == hz.toInt().toFloat()) {
        hz.toInt().toString()
    } else {
        String.format(Locale.US, "%.2f", hz).trimEnd('0').trimEnd('.')
    }
    return "$text Hz"
}

enum class AboutRowAction {
    COPY,
    RETRY,
}

data class AboutRowInput(
    val key: String,
    val label: String,
    val value: String?,
    val action: AboutRowAction = AboutRowAction.COPY,
)

data class AboutRowData(
    val key: String,
    val label: String,
    val value: String,
    val action: AboutRowAction,
)

/**
 * Builds one group's rows: blank values are omitted (never fabricate missing data), while
 * retry action rows stay visible even without a value.
 */
fun buildAboutRows(inputs: List<AboutRowInput>): List<AboutRowData> = inputs.mapNotNull { input ->
    val value = input.value?.trim().orEmpty()
    when {
        input.action == AboutRowAction.RETRY -> AboutRowData(input.key, input.label, value, input.action)
        value.isNotEmpty() -> AboutRowData(input.key, input.label, value, input.action)
        else -> null
    }
}

data class AboutLicenseItem(
    val name: String,
    val version: String?,
    val license: String,
) {
    val meta: String get() = listOfNotNull(version?.takeIf { it.isNotBlank() }, license).joinToString(" · ")
}

/** Real third-party dependencies shown in the license sheet; versions come from the build. */
fun aboutLicenseItems(
    composeBomVersion: String = BuildConfig.COMPOSE_BOM_VERSION,
    media3Version: String = BuildConfig.MEDIA3_VERSION,
    jellyfinMedia3Version: String = BuildConfig.JELLYFIN_MEDIA3_FFMPEG_VERSION,
    mpvVersion: String = BuildConfig.MPV_LIB_VERSION,
    coilVersion: String = BuildConfig.COIL_VERSION,
    okhttpVersion: String = BuildConfig.OKHTTP_VERSION,
    retrofitVersion: String = BuildConfig.RETROFIT_VERSION,
    hiltVersion: String = BuildConfig.HILT_VERSION,
    serializationVersion: String = BuildConfig.KOTLINX_SERIALIZATION_VERSION,
    datastoreVersion: String = BuildConfig.DATASTORE_VERSION,
): List<AboutLicenseItem> = listOf(
    AboutLicenseItem("Compose for TV", composeBomVersion, "Apache-2.0"),
    AboutLicenseItem("Media3 (ExoPlayer)", media3Version, "Apache-2.0"),
    AboutLicenseItem("Jellyfin Media3 FFmpeg Decoder", jellyfinMedia3Version, "GPL-3.0"),
    AboutLicenseItem("libmpv-android / mpv", mpvVersion, "GPL-2.0+"),
    AboutLicenseItem("Coil", coilVersion, "Apache-2.0"),
    AboutLicenseItem("OkHttp", okhttpVersion, "Apache-2.0"),
    AboutLicenseItem("Retrofit", retrofitVersion, "Apache-2.0"),
    AboutLicenseItem("Hilt", hiltVersion, "Apache-2.0"),
    AboutLicenseItem("kotlinx.serialization", serializationVersion, "Apache-2.0"),
    AboutLicenseItem("DataStore", datastoreVersion, "Apache-2.0"),
    AboutLicenseItem("AkDanmaku (fork)", "1.0.3", "MIT"),
    AboutLicenseItem("libGDX", "1.10.0", "Apache-2.0"),
    AboutLicenseItem("Ashley", "1.7.3", "Apache-2.0"),
    AboutLicenseItem("HarmonyOS Sans", null, "HarmonyOS Sans Fonts License Agreement"),
    AboutLicenseItem("Lucide Icons", null, "ISC"),
    AboutLicenseItem("Phosphor Bold Icons", null, "MIT"),
)
