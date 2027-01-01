@file:Suppress("DEPRECATION")

package com.neko.tv.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.neko.tv.BuildConfig
import com.neko.tv.R
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import kotlin.math.roundToInt

private data class AboutMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp

    val safeX: Dp get() = maxOf(48.dp, d(96f))
    val topInset: Dp get() = maxOf(32.dp, d(56f))
}

private val AboutEase = CubicBezierEasing(0.22f, 0.9f, 0.26f, 1f)

private val AboutTnumStyle = TextStyle(
    fontFamily = HarmonyOsFontFamily,
    fontFeatureSettings = "tnum",
)

private object AboutColors {
    val TEXT_1 = Color.White
    val TEXT_2 = Color(0x9EFFFFFF)
    val TEXT_3 = Color(0x61FFFFFF)
    val FOCUS_BG = Color(0xFFF5F5F7)
    val FOCUS_TEXT = Color(0xFF101014)
    val FOCUS_LABEL = Color(0x99101014)
    val FOCUS_META = Color(0x99101014)
    val GLASS = Color(0x61000000)
    val GLASS_LINE = Color(0x1FFFFFFF)
    val ROW_BG = Color(0x12FFFFFF)
    val ROW_LINE = Color(0x12FFFFFF)
    val BUTTON_BG = Color(0x1AFFFFFF)
    val PRIMARY_BUTTON_BG = Color(0x33FFFFFF)
    val BUTTON_LINE = Color(0x14FFFFFF)
    val MASK = Color(0x8C000000)
    val SHEET_BG = Color(0xC726262B)
    val SHEET_LINE = Color(0x1FFFFFFF)
    val TOAST_BG = Color(0xF0F0F0F5)
    val TOAST_TEXT = Color(0xFF101014)
}

private object AboutIcons {
    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun ImageVector.Builder.strokePath(d: String, width: Float = 2.2f) {
        addPath(
            pathData = addPathNodes(d),
            fill = null,
            fillAlpha = 1f,
            stroke = SolidColor(Color.White),
            strokeAlpha = 1f,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    val Emby: ImageVector = builder("AboutEmby").apply {
        addPath(
            pathData = addPathNodes("M12 3l8.5 9-8.5 9L3.5 12z"),
            fill = SolidColor(Color.White),
            fillAlpha = 0.35f,
        )
        addPath(
            pathData = addPathNodes("M12 7.2l5.3 4.8-5.3 4.8L6.7 12z"),
            fill = SolidColor(Color.White),
            fillAlpha = 1f,
        )
    }.build()

    val Update: ImageVector = builder("AboutUpdate").apply {
        strokePath("M12 15.6V4.4")
        strokePath("M7.4 9l4.6-4.6L16.6 9")
        strokePath("M4.6 15v3.2a1.8 1.8 0 0 0 1.8 1.8h11.2a1.8 1.8 0 0 0 1.8-1.8V15")
    }.build()

    val Doc: ImageVector = builder("AboutDoc").apply {
        strokePath("M6 3.6h7.4l4.6 4.6v12.2H6z")
        strokePath("M13.4 3.6v4.6H18")
        strokePath("M9.2 12.6h5.6")
        strokePath("M9.2 16h5.6")
    }.build()

    val Export: ImageVector = builder("AboutExport").apply {
        strokePath("M12 3.4v11.2")
        strokePath("M7.4 10.2 12 14.8l4.6-4.6")
        strokePath("M4.6 19.4h14.8")
    }.build()
}

private data class AboutUiRow(
    val key: String,
    val label: String,
    val value: String,
    val action: AboutRowAction,
)

private data class AboutUiGroup(
    val title: String,
    val rows: List<AboutUiRow>,
)

/**
 * Full-screen About page restored from `emby-about.html`: fixed dark stage with warm/cool radial
 * backdrop, top back circle + title, 480px app card + actions, scrollable right groups and modal
 * license list. All data is real; missing values are omitted instead of fabricated.
 */
@Composable
internal fun AboutScreen(
    uiState: SettingsUiState,
    settings: AppSettings,
    onBack: () -> Unit,
    onRowAction: (String) -> Unit,
    onDismissLicenses: () -> Unit,
    onDismissLogExport: () -> Unit,
    onStartUpdateCheck: () -> Unit,
    onPostToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val licenseOpen = uiState.dialog == SettingsDialog.Licenses
    val updateBusy = uiState.aboutUpdateChecking
    val exportBusy = uiState.isExportingLogs
    val exportDialogOpen = uiState.logExportDialog != null
    val actionsLocked = updateBusy || licenseOpen || exportDialogOpen

    val appName = stringResource(R.string.app_name)
    val pageTitle = stringResource(R.string.settings_section_about)
    val appTagline = stringResource(R.string.about_app_tagline)
    val versionLine = stringResource(
        R.string.about_version_line,
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE,
    )
    val channelText = stringResource(
        if (BuildConfig.DEBUG) R.string.about_channel_debug else R.string.about_channel_release,
    )
    val kernelValue = when (settings.kernel) {
        KernelPreference.AUTO -> stringResource(R.string.settings_kernel_auto)
        KernelPreference.MEDIA3 -> stringResource(R.string.settings_kernel_media3_value)
        KernelPreference.MPV -> stringResource(R.string.settings_kernel_mpv_value)
    }
    val serverInfo = uiState.systemInfo
    val deviceInfo = uiState.aboutDeviceInfo
    val displayParts = listOf(deviceInfo.displayResolution, deviceInfo.displayRefreshRate)
        .filter { it.isNotBlank() }
    val displayValue = when (displayParts.size) {
        0 -> ""
        1 -> displayParts[0]
        else -> stringResource(R.string.about_display_value, displayParts[0], displayParts[1])
    }

    val appRows = buildAboutRows(
        listOf(
            AboutRowInput("app/version", context.getString(R.string.about_row_version), versionLine),
            AboutRowInput("app/build_date", context.getString(R.string.about_row_build_date), deviceInfo.buildDate),
            AboutRowInput("app/channel", context.getString(R.string.about_row_channel), channelText),
            AboutRowInput(
                "app/min_system",
                context.getString(R.string.about_row_min_system),
                context.getString(R.string.about_min_system_value, ABOUT_MIN_SDK),
            ),
        ),
    ).map { AboutUiRow(it.key, it.label, it.value, it.action) }
    val kernelRows = remember(kernelValue) {
        buildAboutRows(
            listOf(
                AboutRowInput("kernel/current", context.getString(R.string.about_row_current_kernel), kernelValue),
                AboutRowInput("kernel/media3", context.getString(R.string.about_row_media3), BuildConfig.MEDIA3_VERSION),
                AboutRowInput("kernel/libmpv", context.getString(R.string.about_row_libmpv), BuildConfig.MPV_LIB_VERSION),
            ),
        ).map { AboutUiRow(it.key, it.label, it.value, it.action) }
    }
    val serverRows = remember(
        uiState.serverUrl, serverInfo, uiState.isLoadingSystemInfo, uiState.systemInfoFailed,
    ) {
        val rows = buildList {
            add(
                AboutRowInput(
                    "server/address",
                    context.getString(R.string.about_row_address),
                    uiState.serverUrl,
                ),
            )
            if (serverInfo != null) {
                add(
                    AboutRowInput(
                        "server/name",
                        context.getString(R.string.about_row_server_name),
                        serverInfo.serverName,
                    ),
                )
                add(
                    AboutRowInput(
                        "server/version",
                        context.getString(R.string.settings_server_version_title),
                        serverInfo.version,
                    ),
                )
                add(
                    AboutRowInput(
                        "server/os",
                        context.getString(R.string.about_row_os),
                        serverInfo.operatingSystem,
                    ),
                )
            } else if (uiState.systemInfoFailed) {
                add(
                    AboutRowInput(
                        "network/retry_info",
                        context.getString(R.string.settings_about_server_failed),
                        context.getString(R.string.settings_about_retry),
                        AboutRowAction.RETRY,
                    ),
                )
            } else if (uiState.isLoadingSystemInfo) {
                add(
                    AboutRowInput(
                        "server/status",
                        context.getString(R.string.about_row_status),
                        context.getString(R.string.settings_about_server_loading),
                    ),
                )
            }
        }
        buildAboutRows(rows).map { AboutUiRow(it.key, it.label, it.value, it.action) }
    }
    val deviceRows = remember(
        deviceInfo, displayValue, uiState.localIp,
    ) {
        val rows = buildList {
            add(AboutRowInput("device/model", context.getString(R.string.about_row_device_model), Build.MODEL))
            add(
                AboutRowInput(
                    "device/system",
                    context.getString(R.string.about_row_system_version),
                    if (Build.VERSION.RELEASE.isNullOrBlank()) "" else {
                        context.getString(R.string.about_system_value, Build.VERSION.RELEASE)
                    },
                ),
            )
            add(AboutRowInput("device/display", context.getString(R.string.about_row_display), displayValue))
            add(AboutRowInput("device/ip", context.getString(R.string.about_row_ip), uiState.localIp))
            add(
                AboutRowInput(
                    "device/storage",
                    context.getString(R.string.about_row_storage),
                    formatStorageAvailable(deviceInfo.availableStorageBytes).orEmpty(),
                ),
            )
        }
        buildAboutRows(rows).map { AboutUiRow(it.key, it.label, it.value, it.action) }
    }

    val groups = buildList {
        if (appRows.isNotEmpty()) add(AboutUiGroup(context.getString(R.string.settings_group_about_app), appRows))
        if (kernelRows.isNotEmpty()) add(AboutUiGroup(context.getString(R.string.about_group_kernel), kernelRows))
        if (serverRows.isNotEmpty()) add(AboutUiGroup(context.getString(R.string.about_group_server), serverRows))
        if (deviceRows.isNotEmpty()) add(AboutUiGroup(context.getString(R.string.about_group_device), deviceRows))
    }
    val rightRows = groups.flatMap { it.rows }
    val rowIndexByKey = remember(rightRows) {
        rightRows.mapIndexed { index, row -> row.key to index }.toMap()
    }

    var focus by remember { mutableStateOf(initialAboutFocusState()) }
    var licenseIndex by remember { mutableStateOf(0) }
    val licenseItems = remember { aboutLicenseItems() }
    val rootFocus = remember { FocusRequester() }
    val rowTops = remember { mutableStateMapOf<String, Float>() }
    var contentHeightPx by remember { mutableStateOf(0f) }
    var scrollOffsetPx by remember { mutableStateOf(0f) }

    LaunchedEffect(rightRows.size) {
        if (focus.position.area == AboutFocusArea.RIGHT && rightRows.isNotEmpty() &&
            focus.position.index >= rightRows.size
        ) {
            focus = focus.copy(position = AboutFocusPosition(AboutFocusArea.RIGHT, rightRows.lastIndex))
        }
    }
    LaunchedEffect(licenseOpen) {
        if (!licenseOpen) {
            var attempts = 0
            while (!tryRequestFocus(rootFocus) && attempts < 10) {
                withFrameNanos { }
                attempts++
            }
        }
    }
    LaunchedEffect(exportDialogOpen) {
        if (!exportDialogOpen) {
            var attempts = 0
            while (!tryRequestFocus(rootFocus) && attempts < 10) {
                withFrameNanos { }
                attempts++
            }
        }
    }
    LaunchedEffect(licenseOpen) {
        if (licenseOpen) licenseIndex = 0
    }

    val focusedRightKey = if (focus.position.area == AboutFocusArea.RIGHT) {
        rightRows.getOrNull(focus.position.index)?.key
    } else {
        null
    }
    val focusedRowTop = focusedRightKey?.let { rowTops[it] } ?: 0f
    LaunchedEffect(
        focus.position.area,
        focusedRightKey,
        focusedRowTop,
        contentHeightPx,
        rightRows.size,
    ) {
        scrollOffsetPx = computeAboutScrollOffset(
            currentOffset = scrollOffsetPx,
            focusArea = focus.position.area,
            focusTop = focusedRowTop,
            focusHeight = ABOUT_ROW_HEIGHT_PX,
            contentHeight = contentHeightPx,
        )
    }

    fun copyRow(row: AboutUiRow) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val copied = runCatching {
            clipboard?.setPrimaryClip(ClipData.newPlainText(row.label, row.value))
        }.isSuccess
        onPostToast(
            if (copied) {
                context.getString(R.string.about_copied, row.label)
            } else {
                context.getString(R.string.about_copy_failed)
            },
        )
    }

    fun activateRow(row: AboutUiRow) {
        if (actionsLocked) return
        when (row.action) {
            AboutRowAction.COPY -> copyRow(row)
            AboutRowAction.RETRY -> onRowAction(row.key)
        }
    }

    fun activateCurrent() {
        if (actionsLocked) return
        when (focus.position.area) {
            AboutFocusArea.TOP -> onBack()
            AboutFocusArea.LEFT -> when (focus.position.index) {
                0 -> onStartUpdateCheck()
                1 -> onRowAction("about/licenses")
                2 -> if (!exportBusy) onRowAction("about/export_logs")
            }
            AboutFocusArea.RIGHT -> rightRows.getOrNull(focus.position.index)?.let { activateRow(it) }
        }
    }

    fun pickLicense(item: AboutLicenseItem) {
        onDismissLicenses()
        onPostToast(context.getString(R.string.about_license_toast, item.name, item.license))
    }

    BackHandler(enabled = true) {
        if (actionsLocked) return@BackHandler
        onBack()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val scale = minOf(
                maxWidth.value / 1920f,
                maxHeight.value / 1080f,
            ).coerceAtLeast(0.1f)
            val metrics = remember(scale) { AboutMetrics(scale) }
            Box(
                modifier = Modifier
                    .size(metrics.d(1920f), metrics.d(1080f))
                    .clipToBounds()
                    .background(Color.Black)
                    .onPreviewKeyEvent { event ->
                        val isKeyDown = event.type == KeyEventType.KeyDown
                        val key = event.key
                        val handled = key in setOf(
                            Key.DirectionUp,
                            Key.DirectionDown,
                            Key.DirectionLeft,
                            Key.DirectionRight,
                            Key.DirectionCenter,
                            Key.Enter,
                            Key.NumPadEnter,
                        )
                        if (!handled) return@onPreviewKeyEvent false
                        if (actionsLocked) return@onPreviewKeyEvent true
                        if (!isKeyDown) return@onPreviewKeyEvent true
                        when (key) {
                            Key.DirectionUp -> focus = moveAboutFocus(
                                focus, AboutDirection.UP, rightCount = rightRows.size, leftCount = 3,
                            )
                            Key.DirectionDown -> focus = moveAboutFocus(
                                focus, AboutDirection.DOWN, rightCount = rightRows.size, leftCount = 3,
                            )
                            Key.DirectionLeft -> focus = moveAboutFocus(
                                focus, AboutDirection.LEFT, rightCount = rightRows.size, leftCount = 3,
                            )
                            Key.DirectionRight -> focus = moveAboutFocus(
                                focus, AboutDirection.RIGHT, rightCount = rightRows.size, leftCount = 3,
                            )
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> activateCurrent()
                        }
                        true
                    }
                    .focusRequester(rootFocus)
                    .focusable(),
            ) {
                AboutBackdrop(modifier = Modifier.fillMaxSize())

                // Top bar: back circle + page title.
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = metrics.safeX, end = metrics.safeX, top = metrics.topInset)
                        .fillMaxWidth()
                        .height(metrics.d(76f)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(30f)),
                ) {
                    val backFocused = !actionsLocked &&
                        focus.position.area == AboutFocusArea.TOP && focus.position.index == 0
                    AboutRoundButton(
                        metrics = metrics,
                        focused = backFocused,
                        onClick = { if (!actionsLocked) onBack() },
                    )
                    Text(
                        text = pageTitle,
                        color = AboutColors.TEXT_1,
                        fontSize = metrics.s(64f),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = metrics.s(64f * 0.01f),
                        maxLines = 1,
                        modifier = Modifier.padding(top = metrics.d(2f)),
                    )
                }

                // Body: left app card/actions + right scrollable groups.
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxSize()
                        .padding(
                            start = metrics.safeX,
                            end = metrics.safeX,
                            top = metrics.d(200f),
                            bottom = metrics.d(80f),
                        ),
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(64f)),
                ) {
                    // Left column, fixed 480 design px.
                    Column(modifier = Modifier.width(metrics.d(480f))) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.Start,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(metrics.d(200f))
                                    .shadow(
                                        elevation = metrics.d(30f),
                                        shape = RoundedCornerShape(metrics.d(48f)),
                                        clip = false,
                                        ambientColor = Color.Black,
                                        spotColor = Color.Black,
                                    )
                                    .clip(RoundedCornerShape(metrics.d(48f)))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(
                                                Color(0xFF5CC24E),
                                                Color(0xFF3F9F38),
                                                Color(0xFF256F22),
                                            ),
                                        ),
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = Color(0x38FFFFFF),
                                        shape = RoundedCornerShape(metrics.d(48f)),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AboutIcons.Emby,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(metrics.d(112f)),
                                )
                            }
                            Text(
                                text = appName,
                                color = AboutColors.TEXT_1,
                                fontSize = metrics.s(40f),
                                fontWeight = FontWeight.Bold,
                                letterSpacing = metrics.s(40f * 0.01f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = metrics.d(30f)),
                            )
                            Text(
                                text = versionLine,
                                color = AboutColors.TEXT_2,
                                fontSize = metrics.s(26f),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = AboutTnumStyle,
                                modifier = Modifier.padding(top = metrics.d(10f)),
                            )
                            Text(
                                text = appTagline,
                                color = AboutColors.TEXT_3,
                                fontSize = metrics.s(22f),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = metrics.d(10f)),
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = metrics.d(40f)),
                            verticalArrangement = Arrangement.spacedBy(metrics.d(14f)),
                        ) {
                            AboutActionButton(
                                metrics = metrics,
                                text = if (updateBusy) {
                                    stringResource(R.string.about_checking)
                                } else {
                                    stringResource(R.string.settings_check_update_title)
                                },
                                icon = AboutIcons.Update,
                                primary = true,
                                busy = updateBusy,
                                focused = !actionsLocked &&
                                    focus.position.area == AboutFocusArea.LEFT &&
                                    focus.position.index == 0,
                                onClick = { activateCurrent() },
                            )
                            AboutActionButton(
                                metrics = metrics,
                                text = stringResource(R.string.settings_licenses_action_title),
                                icon = AboutIcons.Doc,
                                primary = false,
                                busy = false,
                                focused = !actionsLocked &&
                                    focus.position.area == AboutFocusArea.LEFT &&
                                    focus.position.index == 1,
                                onClick = {
                                    if (!actionsLocked) onRowAction("about/licenses")
                                },
                            )
                            AboutActionButton(
                                metrics = metrics,
                                text = if (exportBusy) {
                                    stringResource(R.string.settings_export_logs_busy)
                                } else {
                                    stringResource(R.string.settings_export_logs_title)
                                },
                                icon = AboutIcons.Export,
                                primary = false,
                                busy = exportBusy,
                                focused = !actionsLocked &&
                                    focus.position.area == AboutFocusArea.LEFT &&
                                    focus.position.index == 2,
                                onClick = {
                                    if (!actionsLocked && !exportBusy) onRowAction("about/export_logs")
                                },
                            )
                        }
                    }

                    // Right column: groups inside an 800px-high clipped viewport.
                    val density = LocalDensity.current
                    val topFadeAlphaState = animateFloatAsState(
                        targetValue = if (scrollOffsetPx > 0.5f) 1f else 0f,
                        animationSpec = tween(if (motion) 400 else 0, easing = AboutEase),
                        label = "aboutTopFade",
                    )
                    val bottomFadeAlphaState = animateFloatAsState(
                        targetValue = if (aboutMaxScrollOffset(contentHeightPx) > 0.5f) 1f else 0f,
                        animationSpec = tween(if (motion) 400 else 0, easing = AboutEase),
                        label = "aboutBottomFade",
                    )
                    val animatedOffsetState = androidx.compose.animation.core.animateDpAsState(
                        targetValue = metrics.d(scrollOffsetPx),
                        animationSpec = tween(if (motion) 450 else 0, easing = AboutEase),
                        label = "aboutScrollOffset",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clipToBounds(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset { IntOffset(0, -animatedOffsetState.value.roundToPx()) }
                                .onSizeChanged { size ->
                                    val heightDp = with(density) { size.height.toDp().value }
                                    if (metrics.scale > 0f) {
                                        contentHeightPx = heightDp / metrics.scale
                                    }
                                },
                        ) {
                            groups.forEachIndexed { groupIndex, group ->
                                if (groupIndex > 0) {
                                    Spacer(Modifier.height(metrics.d(30f)))
                                }
                                Text(
                                    text = group.title,
                                    color = AboutColors.TEXT_3,
                                    fontSize = metrics.s(22f),
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = metrics.s(22f * 0.08f),
                                    maxLines = 1,
                                    modifier = Modifier.padding(bottom = metrics.d(12f)),
                                )
                                group.rows.forEachIndexed { rowIndex, row ->
                                    if (rowIndex > 0) {
                                        Spacer(Modifier.height(metrics.d(8f)))
                                    }
                                    val flatIndex = rowIndexByKey[row.key] ?: 0
                                    val focused = !actionsLocked &&
                                        focus.position.area == AboutFocusArea.RIGHT &&
                                        focus.position.index == flatIndex
                                    AboutInfoRow(
                                        metrics = metrics,
                                        row = row,
                                        focused = focused,
                                        onClick = { activateRow(row) },
                                        modifier = Modifier.onGloballyPositioned { coordinates ->
                                            val topDp = with(density) {
                                                coordinates.positionInParent().y.toDp().value
                                            }
                                            if (metrics.scale > 0f) {
                                                rowTops[row.key] = topDp / metrics.scale
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        // Fixed 120px edge fades (not part of the scrolling content). Both stay
                        // composed and read their animated alpha inside graphicsLayer so fade
                        // frames do not recompose the right column.
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(metrics.d(120f))
                                .graphicsLayer { alpha = topFadeAlphaState.value }
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color(0xF50A0A0D),
                                        0.46f to Color(0xB30A0A0D),
                                        1f to Color(0x000A0A0D),
                                    ),
                                ),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(metrics.d(120f))
                                .graphicsLayer { alpha = bottomFadeAlphaState.value }
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color(0x000A0A0D),
                                        0.54f to Color(0xB30A0A0D),
                                        1f to Color(0xF50A0A0D),
                                    ),
                                ),
                        )
                    }
                }

                // Footer.
                Text(
                    text = stringResource(R.string.about_footer, appName),
                    color = Color(0x4DFFFFFF),
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = metrics.d(32f)),
                )

                // Toast: top-right capsule (right 96 / top 158 design px), 1.6s.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = metrics.safeX, top = metrics.d(158f)),
                ) {
                    AboutToastPill(metrics = metrics, toast = uiState.toast)
                }

                if (licenseOpen) {
                    AboutLicenseSheet(
                        metrics = metrics,
                        items = licenseItems,
                        selectedIndex = licenseIndex,
                        onMove = { delta ->
                            licenseIndex = moveAboutLicenseFocusIndex(
                                licenseIndex, delta, licenseItems.size,
                            )
                        },
                        onPick = { index ->
                            licenseItems.getOrNull(index)?.let(::pickLicense)
                        },
                        onDismiss = onDismissLicenses,
                    )
                }
            }
        }
    }

    uiState.logExportDialog?.let { state ->
        LogExportResultDialog(
            state = state,
            onDismiss = onDismissLogExport,
        )
    }
}

@Composable
private fun AboutBackdrop(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xFF0A0A0E))
            .drawBehind {
                // Warm upper-right radial glow (CSS 52% 66% at 78% 24%).
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFE9A45C),
                            Color(0xFFB5622A),
                            Color(0xFF4A2414),
                            Color(0x000C0705),
                        ),
                        center = Offset(size.width * 0.78f, size.height * 0.24f),
                        radius = size.width * 0.58f,
                    ),
                    size = size,
                )
                // Cool left radial glow (CSS 90% 80% at 22% 20%).
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF3B3A4A),
                            Color(0xFF1C1C26),
                            Color(0xFF0A0A0E),
                        ),
                        center = Offset(size.width * 0.22f, size.height * 0.20f),
                        radius = size.width * 0.85f,
                    ),
                    size = size,
                )
                // Horizontal + vertical darkening overlays.
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color(0xE6000000),
                        0.44f to Color(0xB8000000),
                        0.78f to Color(0x57000000),
                        1f to Color(0x33000000),
                    ),
                    size = size,
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0x9E000000),
                        0.26f to Color(0x33000000),
                        0.62f to Color(0x6B000000),
                        1f to Color(0xE6000000),
                    ),
                    size = size,
                )
            },
    )
}

@Composable
private fun AboutRoundButton(
    metrics: AboutMetrics,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val motion = LocalTvMotionEnabled.current
    val iconTint by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(if (motion) 200 else 0, easing = AboutEase),
        label = "aboutBackIcon",
    )
    Box(
        modifier = Modifier
            .size(metrics.d(76f))
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.08f,
                focusedElevation = metrics.d(20f),
                shape = CircleShape,
                baseColor = AboutColors.GLASS,
                focusedColor = AboutColors.FOCUS_BG,
                insetLineColor = AboutColors.GLASS_LINE,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val tint = androidx.compose.ui.graphics.lerp(Color.White, AboutColors.FOCUS_TEXT, iconTint)
        Icon(
            imageVector = LucideIcons.ArrowLeft,
            contentDescription = stringResource(R.string.settings_back),
            tint = tint,
            modifier = Modifier.size(metrics.d(34f)),
        )
    }
}

@Composable
private fun AboutActionButton(
    metrics: AboutMetrics,
    text: String,
    icon: ImageVector,
    primary: Boolean,
    busy: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val labelColor = htmlAnimatedColor(
        base = if (busy) Color(0xB3FFFFFF) else Color(0xE6FFFFFF),
        focusedColor = if (busy) Color(0xB3101014) else AboutColors.FOCUS_TEXT,
        focused = focused,
    )
    val iconColor = htmlAnimatedColor(
        base = Color(0xB3FFFFFF),
        focusedColor = if (busy) Color(0xB3101014) else AboutColors.FOCUS_TEXT,
        focused = focused,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(84f))
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.02f,
                focusedElevation = metrics.d(24f),
                shape = RoundedCornerShape(metrics.d(22f)),
                baseColor = if (primary) AboutColors.PRIMARY_BUTTON_BG else AboutColors.BUTTON_BG,
                focusedColor = AboutColors.FOCUS_BG,
                insetLineColor = AboutColors.BUTTON_LINE,
                onClick = { if (!busy) onClick() },
            )
            .padding(horizontal = metrics.d(28f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
    ) {
        if (busy) {
            AboutSpinner(
                metrics = metrics,
                color = iconColor,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(metrics.d(28f)),
            )
        }
        Text(
            text = text,
            color = labelColor,
            fontSize = metrics.s(28f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AboutSpinner(metrics: AboutMetrics, color: Color) {
    val transition = rememberInfiniteTransition(label = "aboutSpinner")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = LinearEasing),
        ),
        label = "aboutSpinnerRotation",
    )
    Canvas(modifier = Modifier.size(metrics.d(26f))) {
        val stroke = metrics.d(4f).toPx()
        drawCircle(
            color = color.copy(alpha = 0.3f),
            radius = (size.minDimension - stroke) / 2f,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
        )
        rotate(rotation) {
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = androidx.compose.ui.geometry.Size(
                    size.minDimension - stroke,
                    size.minDimension - stroke,
                ),
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = stroke,
                    cap = StrokeCap.Round,
                ),
            )
        }
    }
}

@Composable
private fun AboutInfoRow(
    metrics: AboutMetrics,
    row: AboutUiRow,
    focused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember(row.key) { MutableInteractionSource() }
    val labelColor = htmlAnimatedColor(
        base = AboutColors.TEXT_2,
        focusedColor = AboutColors.FOCUS_LABEL,
        focused = focused,
    )
    val valueColor = htmlAnimatedColor(
        base = Color.White,
        focusedColor = AboutColors.FOCUS_TEXT,
        focused = focused,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(metrics.d(84f))
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.02f,
                focusedElevation = metrics.d(26f),
                shape = RoundedCornerShape(metrics.d(20f)),
                baseColor = AboutColors.ROW_BG,
                focusedColor = AboutColors.FOCUS_BG,
                insetLineColor = AboutColors.ROW_LINE,
                onClick = onClick,
            )
            .padding(horizontal = metrics.d(28f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(28f)),
    ) {
        Text(
            text = row.label,
            color = labelColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = row.value,
            color = valueColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = AboutTnumStyle,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AboutToastPill(
    metrics: AboutMetrics,
    toast: SettingsToast?,
) {
    val motion = LocalTvMotionEnabled.current
    var lastToastText by remember { mutableStateOf("") }
    LaunchedEffect(toast?.text) {
        if (!toast?.text.isNullOrBlank()) lastToastText = toast!!.text
    }
    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn(tween(if (motion) 250 else 0, easing = AboutEase)) +
            slideInVertically(tween(if (motion) 300 else 0, easing = AboutEase)) { -(it * 0.45f).toInt() },
        exit = fadeOut(tween(if (motion) 250 else 0, easing = AboutEase)) +
            slideOutVertically(tween(if (motion) 300 else 0, easing = AboutEase)) { -(it * 0.45f).toInt() },
    ) {
        Row(
            modifier = Modifier
                .shadow(elevation = metrics.d(24f), shape = CircleShape, clip = false)
                .background(AboutColors.TOAST_BG, CircleShape)
                .padding(horizontal = metrics.d(34f), vertical = metrics.d(18f)),
        ) {
            Text(
                text = lastToastText,
                color = AboutColors.TOAST_TEXT,
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun AboutLicenseSheet(
    metrics: AboutMetrics,
    items: List<AboutLicenseItem>,
    selectedIndex: Int,
    onMove: (Int) -> Unit,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetFocus = remember { FocusRequester() }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(selectedIndex) {
        scrollState.scrollTo(
            with(density) { metrics.d(selectedIndex * 92f).roundToPx() },
        )
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = SettingsFullScreenDialogProperties,
    ) {
        TrackModalDialog()
        ConfigureSettingsDialogWindow()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AboutColors.MASK)
                .onPreviewKeyEvent { event ->
                    val isKeyDown = event.type == KeyEventType.KeyDown
                    val key = event.key
                    val handled = key in setOf(
                        Key.DirectionUp,
                        Key.DirectionDown,
                        Key.DirectionLeft,
                        Key.DirectionRight,
                        Key.DirectionCenter,
                        Key.Enter,
                        Key.NumPadEnter,
                    )
                    if (!handled) return@onPreviewKeyEvent false
                    if (!isKeyDown) return@onPreviewKeyEvent true
                    when (key) {
                        Key.DirectionUp -> onMove(-1)
                        Key.DirectionDown -> onMove(1)
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> onPick(selectedIndex)
                    }
                    true
                }
                .focusRequester(sheetFocus)
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            LaunchedEffect(Unit) {
                var attempts = 0
                while (!tryRequestFocus(sheetFocus) && attempts < 10) {
                    withFrameNanos { }
                    attempts++
                }
            }
            Column(
                modifier = Modifier
                    .width(metrics.d(900f))
                    .heightIn(max = metrics.d(800f))
                    .shadow(
                        elevation = metrics.d(50f),
                        shape = RoundedCornerShape(metrics.d(46f)),
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = Color.Black,
                    )
                    .background(AboutColors.SHEET_BG, RoundedCornerShape(metrics.d(46f)))
                    .border(
                        width = 1.dp,
                        color = AboutColors.SHEET_LINE,
                        shape = RoundedCornerShape(metrics.d(46f)),
                    )
                    .padding(metrics.d(40f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = metrics.d(22f)),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_licenses_action_title),
                        color = Color.White,
                        fontSize = metrics.s(42f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        text = stringResource(R.string.about_license_count, items.size),
                        color = AboutColors.TEXT_2,
                        fontSize = metrics.s(24f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = metrics.d(4f)),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = metrics.d(620f))
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(metrics.d(4f)),
                ) {
                    items.forEachIndexed { index, item ->
                        val focused = index == selectedIndex
                        AboutLicenseOption(
                            metrics = metrics,
                            item = item,
                            focused = focused,
                            onClick = { onPick(index) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutLicenseOption(
    metrics: AboutMetrics,
    item: AboutLicenseItem,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val nameColor = htmlAnimatedColor(
        base = AboutColors.TEXT_1,
        focusedColor = AboutColors.FOCUS_TEXT,
        focused = focused,
    )
    val metaColor = htmlAnimatedColor(
        base = AboutColors.TEXT_2,
        focusedColor = AboutColors.FOCUS_META,
        focused = focused,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(88f))
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.02f,
                focusedElevation = metrics.d(18f),
                shape = RoundedCornerShape(metrics.d(24f)),
                baseColor = Color.Transparent,
                focusedColor = AboutColors.FOCUS_BG,
                onClick = onClick,
            )
            .padding(horizontal = metrics.d(26f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(24f)),
    ) {
        Text(
            text = item.name,
            color = nameColor,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = item.meta,
            color = metaColor,
            fontSize = metrics.s(24f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
