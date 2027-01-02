@file:Suppress("DEPRECATION")

package com.neko.tv.feature.player

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.designsystem.icon.PhosphorBoldIcons
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.motion.protoMotionMillis
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.designsystem.theme.ProtoFocusColors
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.VideoRenderSurfaceMode
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/** Screen-space scale derived from the 1920x1080 prototype canvas (dp ratio: 960dp width -> 0.5). */
internal data class PlayerMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp
    fun letter(px: Float): TextUnit = (px * scale).sp

    val horizontalInset: Dp get() = maxOf(48.dp, d(88f))
    val topInset: Dp get() = maxOf(32.dp, d(58f))
    val bottomInset: Dp get() = maxOf(32.dp, d(56f))
}

internal object PlayerProtoColors {
    val FocusBg = ProtoFocusColors.FocusBackground
    val FocusText = ProtoFocusColors.FocusForeground
    val Text2 = Color(0x9EFFFFFF)       // white 62%
    val Text3 = Color(0x61FFFFFF)       // white 38%
    val Glass = Color(0x61000000)       // black 38%
    val GlassBorder = Color(0x1FFFFFFF) // white 12%
    val Green = Color(0xFF36C95A)
    val GreenFocus = Color(0xFF16A13A)
    val Red = Color(0xFFFF5A52)
    val RedOnFocus = Color(0xFFD92A22)
    val PanelBg = Color(0xFF1A1A1F)      // opaque content panel
    val InfoBg = Color(0xC71A1A1F)      // rgba(26,26,31,.78)
    val Mask = Color(0x8C000000)        // full-screen scrim while a side panel is open
    val ToastBg = ProtoFocusColors.ToastBackground
    val TagBg = Color(0x24FFFFFF)
    val TagText = Color(0xD1FFFFFF)
    val FocusDesc = Color(0x99101014)
    val FocusTagBg = Color(0x1A101014)
    val FocusTagText = Color(0xB8101014)
    val CheckIdle = Color(0x00FFFFFF)
    val SelectBg = Color(0xFF26262B)        // opaque dropdown surface (emby-dialog.html)
    val SelectBorder = Color(0x1AFFFFFF)   // white 10% hairline
    val SelectSelectedBg = Color(0x14FFFFFF) // white 8% subtle row highlight for the current option
}

private const val PLAYER_SIDE_PANEL_WIDTH: Float = 800f

/** Legacy alias for the shared prototype easing ([ProtoMotion.StandardEase]). */
internal val PlayerProtoEase = ProtoMotion.StandardEase

private val TnumTextStyle = TextStyle(
    fontFamily = HarmonyOsFontFamily,
    fontFeatureSettings = "tnum",
)

@Composable
internal fun playerMotionMillis(millis: Int): Int = protoMotionMillis(millis)

@Composable
internal fun playerAnimatedColor(
    base: Color,
    focusedColor: Color,
    focused: Boolean,
    durationMillis: Int = 200,
): Color = animateColorAsState(
    targetValue = if (focused) focusedColor else base,
    animationSpec = tween(
        durationMillis = if (LocalTvMotionEnabled.current) durationMillis else 0,
        easing = ProtoMotion.StandardEase,
    ),
    label = "playerProtoColor",
).value

/** Label for a track using the same external/unnamed resource rules as the legacy panel. */
internal fun playerTrackDisplayName(context: Context, track: PlayerTrack): String {
    val externalLabel = context.getString(R.string.player_track_external)
    val unnamedLabel = context.getString(R.string.player_track_unnamed, track.embyIndex)
    val title = track.title.ifBlank { track.language ?: "" }
    val suffix = buildList {
        if (track.language != null && !track.title.contains(track.language, ignoreCase = true)) {
            add(track.language)
        }
        if (track.isExternal) add(externalLabel)
    }.joinToString(" · ")
    return if (suffix.isBlank()) title.ifBlank { unnamedLabel } else "$title ($suffix)"
}

internal fun playerKernelLabelRes(engine: PlayerEngineType): Int = when (engine) {
    PlayerEngineType.MEDIA3 -> R.string.player_kernel_media3
    PlayerEngineType.MPV -> R.string.player_kernel_mpv
}

internal fun playerSpeedLabel(context: Context, speed: Float): String =
    if (speed == 1.0f) {
        context.getString(R.string.player_speed_normal)
    } else {
        context.getString(R.string.player_speed_option, formatPlayerSpeedNumber(speed))
    }

internal fun playerResizeLabelRes(mode: VideoResizeMode): Int = when (mode) {
    VideoResizeMode.FIT -> R.string.player_resize_fit
    VideoResizeMode.ZOOM -> R.string.player_resize_zoom
}

internal fun playerAspectLabelRes(aspect: String): Int = when (aspect) {
    "16_9" -> R.string.player_aspect_16_9
    "4_3" -> R.string.player_aspect_4_3
    "original" -> R.string.player_aspect_original
    else -> R.string.player_aspect_auto
}

internal fun playerAvChoiceLabel(context: Context, choice: PlayerAvChoice?): String? {
    if (choice == null) return null
    return choice.aspect?.let { context.getString(playerAspectLabelRes(it)) }
        ?: choice.resizeMode?.let { context.getString(playerResizeLabelRes(it)) }
}

internal fun playerSelectChoiceLabel(context: Context, choice: PlayerTrackChoice): String =
    choice.track?.let { playerTrackDisplayName(context, it) }
        ?: playerAvChoiceLabel(context, choice.avChoice)
        ?: ""

private fun playerHwDecLabelRes(pref: String): Int = when (pref) {
    "force_hw" -> R.string.settings_hwdec_force
    "software" -> R.string.settings_hwdec_software
    else -> R.string.settings_hwdec_auto
}

private fun playerResolutionLabelRes(pref: String): Int = when (pref) {
    "p1080" -> R.string.settings_resolution_1080
    "p720" -> R.string.settings_resolution_720
    "p480" -> R.string.settings_resolution_480
    else -> R.string.settings_resolution_auto
}

private fun playerBufferLabelRes(pref: String): Int = when (pref) {
    "smooth" -> R.string.settings_buffer_smooth
    "low_memory" -> R.string.settings_buffer_low
    else -> R.string.settings_buffer_balanced
}

private fun playerTonemapLabelRes(pref: String): Int = when (pref) {
    "bt_2390" -> R.string.settings_tonemap_bt2390
    "clip" -> R.string.settings_tonemap_clip
    "linear" -> R.string.settings_tonemap_linear
    else -> R.string.settings_tonemap_auto
}

private fun playerScaleLabelRes(pref: String): Int = when (pref) {
    "bilinear" -> R.string.settings_scale_bilinear
    "spline36" -> R.string.settings_scale_spline36
    "nearest" -> R.string.settings_scale_nearest
    else -> R.string.settings_scale_lanczos
}

private fun playerChannelsLabelRes(pref: String): Int = when (pref) {
    "stereo" -> R.string.settings_channels_stereo
    "5_1" -> R.string.settings_channels_5_1
    "7_1" -> R.string.settings_channels_7_1
    else -> R.string.settings_channels_auto
}

private fun playerDanmakuModeLabelRes(mode: com.neko.tv.core.danmaku.DanmakuModeFilter): Int = when (mode) {
    com.neko.tv.core.danmaku.DanmakuModeFilter.ALL -> R.string.settings_danmaku_mode_all
    com.neko.tv.core.danmaku.DanmakuModeFilter.ROLLING_ONLY -> R.string.settings_danmaku_mode_rolling
    com.neko.tv.core.danmaku.DanmakuModeFilter.TOP_ONLY -> R.string.settings_danmaku_mode_top
    com.neko.tv.core.danmaku.DanmakuModeFilter.BOTTOM_ONLY -> R.string.settings_danmaku_mode_bottom
}

private fun playerDanmakuOffsetLabel(offsetMs: Int): String =
    if (offsetMs == 0) {
        "0.0s"
    } else {
        String.format(java.util.Locale.US, "%+.1fs", offsetMs / 1000.0)
    }

private fun playerSubtitleStyleLabelRes(pref: String): Int = when (pref) {
    "outline" -> R.string.settings_style_outline
    "translucent_bg" -> R.string.settings_style_bg
    "pure_white" -> R.string.settings_style_white
    "custom" -> R.string.settings_style_custom
    else -> R.string.settings_style_default
}

private fun playerSubtitleColorLabelRes(pref: String): Int = when (pref) {
    "yellow" -> R.string.settings_sub_color_yellow
    "cyan" -> R.string.settings_sub_color_cyan
    "green" -> R.string.settings_sub_color_green
    else -> R.string.settings_sub_color_white
}

private fun playerSubtitleOutlineLabelRes(pref: String): Int = when (pref) {
    "none" -> R.string.settings_sub_outline_none
    "thin" -> R.string.settings_sub_outline_thin
    "thick" -> R.string.settings_sub_outline_thick
    else -> R.string.settings_sub_outline_medium
}

private fun playerAssOverrideLabelRes(pref: String): Int = when (pref) {
    "scale" -> R.string.settings_ass_scale
    "force" -> R.string.settings_ass_force
    else -> R.string.settings_ass_no
}

private fun playerSubtitlePositionLabelRes(pref: String): Int =
    if (pref == "top") R.string.settings_position_top else R.string.settings_position_bottom

internal fun playerRefreshLabelRes(preferenceValue: String): Int = when (RefreshRateMode.fromPreference(preferenceValue)) {
    RefreshRateMode.MATCH_SOURCE -> R.string.settings_refresh_match
    RefreshRateMode.FORCE_60 -> R.string.settings_refresh_60
    RefreshRateMode.FORCE_50 -> R.string.settings_refresh_50
}

internal fun playerSurfaceLabelRes(preferenceValue: String): Int =
    if (preferenceValue == VideoRenderSurfaceMode.TEXTURE_VIEW.preferenceValue) {
        R.string.player_surface_texture_view
    } else {
        R.string.player_surface_surface_view
    }

internal fun playerTagLabelRes(tag: PlayerTrackTag): Int = when (tag) {
    PlayerTrackTag.FORCED -> R.string.player_tag_forced
    PlayerTrackTag.EXTERNAL -> R.string.player_track_external
    PlayerTrackTag.PICTURE -> R.string.player_tag_picture
}

internal data class PlayerToast(val id: Long, val text: String)

@Composable
internal fun PlayerRoundButton(
    metrics: PlayerMetrics,
    icon: ImageVector,
    contentDescription: String,
    focusRequester: FocusRequester,
    interactive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && interactive
    val motion = LocalTvMotionEnabled.current
    val bg = playerAnimatedColor(PlayerProtoColors.Glass, PlayerProtoColors.FocusBg, focused)
    val tint = playerAnimatedColor(Color.White, PlayerProtoColors.FocusText, focused)
    val borderColor = playerAnimatedColor(PlayerProtoColors.GlassBorder, Color.Transparent, focused)
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "roundScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(24f) else 0.dp,
        // Shadow rises with the focus card, but drops to 0 in the same frame on blur so the
        // hardware shadow's dark fill never shows through the fading (transparent) background.
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "roundElev",
    )
    Box(
        modifier = modifier
            .size(metrics.d(76f))
            .zIndex(if (focused) 3f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = CircleShape,
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(bg, CircleShape)
            .border(1.dp, borderColor, CircleShape)
            .focusRequester(focusRequester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = interactive,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(metrics.d(34f)),
        )
    }
}

@Composable
internal fun PlayerControlButton(
    metrics: PlayerMetrics,
    icon: ImageVector,
    contentDescription: String,
    focusRequester: FocusRequester,
    interactive: Boolean,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && interactive
    val disabled = !enabled || onClick == null
    val motion = LocalTvMotionEnabled.current
    val buttonSize = metrics.d(88f)
    val iconSize = metrics.d(36f)
    val bg = playerAnimatedColor(PlayerProtoColors.Glass, PlayerProtoColors.FocusBg, focused)
    val tint = playerAnimatedColor(
        if (disabled) Color(0x61FFFFFF) else Color.White,
        if (disabled) Color(0x66101014) else PlayerProtoColors.FocusText,
        focused,
    )
    val borderColor = playerAnimatedColor(
        if (disabled) Color(0x14FFFFFF) else PlayerProtoColors.GlassBorder,
        Color.Transparent,
        focused,
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "controlScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(30f) else 0.dp,
        // Blur must snap elevation to 0 immediately (see roundElev): animating it alongside the
        // 200ms background fade exposes the hardware shadow fill as a dark rounded rectangle.
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "controlElev",
    )
    Box(
        modifier = modifier
            .size(buttonSize)
            .zIndex(if (focused) 3f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = CircleShape,
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(bg, CircleShape)
            .border(1.dp, borderColor, CircleShape)
            .focusRequester(focusRequester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = interactive,
                role = Role.Button,
                onClick = if (disabled) ({}) else onClick!!,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun PlayerHud(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlayerProgressState>,
    interactive: Boolean,
    seekDeltaSeconds: Int?,
    seekDeltaVisible: Boolean,
    topBackFocus: FocusRequester,
    topInfoFocus: FocusRequester,
    barFocus: FocusRequester,
    controlFocusers: List<FocusRequester>,
    onBack: () -> Unit,
    onToggleInfo: () -> Unit,
    onTogglePlay: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenPanel: (PlayerMenu) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(modifier = modifier.fillMaxSize()) {
        // Top scrim: 360px, linear-gradient(to bottom, rgba(0,0,0,.78), transparent).
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(metrics.d(360f))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xC7000000), Color.Transparent),
                    ),
                ),
        )
        // Bottom scrim: 560px, linear-gradient(to top, rgba(0,0,0,.9), transparent).
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(metrics.d(560f))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xE6000000)),
                    ),
                ),
        )

        PlayerTopBar(
            metrics = metrics,
            uiState = uiState,
            interactive = interactive,
            topBackFocus = topBackFocus,
            topInfoFocus = topInfoFocus,
            onBack = onBack,
            onToggleInfo = onToggleInfo,
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(
                    start = metrics.horizontalInset,
                    end = metrics.horizontalInset,
                    top = metrics.topInset,
                ),
        )

        PlayerBottomBar(
            metrics = metrics,
            uiState = uiState,
            progressFlow = progressFlow,
            interactive = interactive,
            seekDeltaSeconds = seekDeltaSeconds,
            seekDeltaVisible = seekDeltaVisible,
            barFocus = barFocus,
            controlFocusers = controlFocusers,
            onTogglePlay = onTogglePlay,
            onPreviousEpisode = onPreviousEpisode,
            onNextEpisode = onNextEpisode,
            onOpenPanel = onOpenPanel,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = metrics.horizontalInset,
                    end = metrics.horizontalInset,
                    bottom = metrics.bottomInset,
                ),
        )
    }
}

@Composable
private fun PlayerTopBar(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    interactive: Boolean,
    topBackFocus: FocusRequester,
    topInfoFocus: FocusRequester,
    onBack: () -> Unit,
    onToggleInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(30f)),
    ) {
        PlayerRoundButton(
            metrics = metrics,
            icon = PhosphorBoldIcons.CaretLeft,
            contentDescription = stringResource(R.string.player_back),
            focusRequester = topBackFocus,
            interactive = interactive,
            onClick = onBack,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = uiState.title.ifBlank { context.getString(R.string.player_title) },
                color = Color.White,
                fontSize = metrics.s(46f),
                fontWeight = FontWeight.Bold,
                letterSpacing = metrics.letter(-0.46f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            playerSubtitleText(metrics, uiState)?.let { subtitle ->
                Text(
                    text = subtitle,
                    color = PlayerProtoColors.Text2,
                    fontSize = metrics.s(26f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(7f)),
                )
            }
            if (uiState.unsupportedSubtitleHint) {
                PlayerTitleHint(metrics, context.getString(R.string.player_unsupported_ass_hint))
            }
            if (shouldShowDolbyVisionHint(uiState)) {
                PlayerTitleHint(metrics, context.getString(R.string.player_dolby_vision_hint))
            }
            if (shouldShowAssOverrideHint(uiState)) {
                PlayerTitleHint(metrics, context.getString(R.string.player_subtitle_ass_override_hint))
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(12f)),
        ) {
            val audioBadge = uiState.selectedAudioTrack
                ?.let { it.title.ifBlank { it.language.orEmpty() } }
                ?.takeIf { it.isNotBlank() }
            if (audioBadge != null) {
                Text(
                    text = audioBadge,
                    color = Color.White,
                    fontSize = metrics.s(22f),
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = metrics.letter(0.22f),
                    maxLines = 1,
                    modifier = Modifier
                        .widthIn(max = metrics.d(420f))
                        .background(Color(0x29FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = metrics.d(17f), vertical = metrics.d(8f)),
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PlayerRoundButton(
            metrics = metrics,
            icon = PhosphorBoldIcons.Info,
            contentDescription = stringResource(R.string.player_hud_info),
            focusRequester = topInfoFocus,
            interactive = interactive,
            onClick = onToggleInfo,
        )
    }
}

@Composable
private fun PlayerTitleHint(metrics: PlayerMetrics, text: String) {
    Text(
        text = text,
        color = Color(0xB8FFFFFF),
        fontSize = metrics.s(18f),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = metrics.d(4f)),
    )
}

@Composable
private fun playerSubtitleText(metrics: PlayerMetrics, uiState: PlayerUiState): String? {
    val parts = playerSubtitleParts(uiState) ?: return null
    val season = parts.seasonNumber
    val episode = parts.episodeNumber
    val name = parts.episodeName
    return when {
        season != null && episode != null && !name.isNullOrBlank() ->
            stringResource(R.string.player_episode_subtitle_format, season, episode, name)
        season != null && episode != null ->
            stringResource(R.string.player_episode_subtitle_no_name, season, episode)
        !parts.seriesName.isNullOrBlank() -> parts.seriesName
        else -> null
    }
}

@Composable
private fun PlayerBottomBar(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlayerProgressState>,
    interactive: Boolean,
    seekDeltaSeconds: Int?,
    seekDeltaVisible: Boolean,
    barFocus: FocusRequester,
    controlFocusers: List<FocusRequester>,
    onTogglePlay: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenPanel: (PlayerMenu) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dockControls = playerDockControls(uiState.isEpisode)
    val neighbors = episodeNeighborAvailability(uiState.episodes, uiState.currentEpisodeId)
    val episodeSwitchEnabled = canSwitchEpisode(uiState)
    Column(modifier = modifier) {
        PlayerProgressBlock(
            metrics = metrics,
            progressFlow = progressFlow,
            skipMarkers = uiState.skipBarMarkers,
            interactive = interactive,
            seekDeltaSeconds = seekDeltaSeconds,
            seekDeltaVisible = seekDeltaVisible,
            barFocus = barFocus,
        )

        Spacer(Modifier.height(metrics.d(100f)))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(
                space = metrics.d(26f),
                alignment = Alignment.CenterHorizontally,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dockControls.forEachIndexed { index, control ->
                when (control) {
                    PlayerDockControl.PREVIOUS_EPISODE -> PlayerControlButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.SkipBack,
                        contentDescription = stringResource(R.string.player_more_prev_episode),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        enabled = neighbors.hasPrevious && episodeSwitchEnabled,
                        onClick = onPreviousEpisode.takeIf { neighbors.hasPrevious && episodeSwitchEnabled },
                    )
                    PlayerDockControl.PLAY_PAUSE -> PlayerControlButton(
                        metrics = metrics,
                        icon = if (uiState.isPlaying) PhosphorBoldIcons.Pause else PhosphorBoldIcons.Play,
                        contentDescription = stringResource(
                            if (uiState.isPlaying) R.string.player_pause else R.string.player_play,
                        ),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        onClick = onTogglePlay,
                    )
                    PlayerDockControl.NEXT_EPISODE -> PlayerControlButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.SkipForward,
                        contentDescription = stringResource(R.string.player_more_next_episode),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        enabled = neighbors.hasNext && episodeSwitchEnabled,
                        onClick = onNextEpisode.takeIf { neighbors.hasNext && episodeSwitchEnabled },
                    )
                    PlayerDockControl.SUBTITLES -> PlayerControlButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.Subtitles,
                        contentDescription = stringResource(R.string.player_panel_subtitles_title),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        onClick = { onOpenPanel(PlayerMenu.SUBTITLES) },
                    )
                    PlayerDockControl.AUDIO -> PlayerControlButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.SpeakerHigh,
                        contentDescription = stringResource(R.string.player_panel_audio_title),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        onClick = { onOpenPanel(PlayerMenu.AUDIO) },
                    )
                    PlayerDockControl.AV -> PlayerControlButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.Monitor,
                        contentDescription = stringResource(R.string.player_panel_av_title),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        onClick = { onOpenPanel(PlayerMenu.AV) },
                    )
                    PlayerDockControl.MORE -> PlayerControlButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.DotsThree,
                        contentDescription = stringResource(R.string.player_panel_more_title),
                        focusRequester = controlFocusers[index],
                        interactive = interactive,
                        onClick = { onOpenPanel(PlayerMenu.MORE) },
                    )
                }
            }
        }
    }
}

/** Isolated progress leaf: only this small subtree recomposes on 500ms position updates. */
@Composable
private fun PlayerProgressBlock(
    metrics: PlayerMetrics,
    progressFlow: StateFlow<PlayerProgressState>,
    skipMarkers: List<com.neko.tv.core.player.SkipBarMarker>,
    interactive: Boolean,
    seekDeltaSeconds: Int?,
    seekDeltaVisible: Boolean,
    barFocus: FocusRequester,
) {
    val progress by progressFlow.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatPlaybackClock(progress.displayPositionMs),
                    color = Color.White,
                    fontSize = metrics.s(32f),
                    fontWeight = FontWeight.SemiBold,
                    style = TnumTextStyle,
                    maxLines = 1,
                )
                Text(
                    text = "/",
                    color = PlayerProtoColors.Text3,
                    fontSize = metrics.s(10f),
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = metrics.d(10f)),
                )
                Text(
                    text = formatPlaybackClock(progress.durationMs),
                    color = PlayerProtoColors.Text2,
                    fontSize = metrics.s(32f),
                    fontWeight = FontWeight.SemiBold,
                    style = TnumTextStyle,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(metrics.d(20f)))
        PlayerProgressBar(
            metrics = metrics,
            progress = progress,
            skipMarkers = skipMarkers,
            interactive = interactive,
            seekDeltaSeconds = seekDeltaSeconds,
            seekDeltaVisible = seekDeltaVisible,
            barFocus = barFocus,
        )
    }
}

@Composable
private fun PlayerProgressBar(
    metrics: PlayerMetrics,
    progress: PlayerProgressState,
    skipMarkers: List<com.neko.tv.core.player.SkipBarMarker>,
    interactive: Boolean,
    seekDeltaSeconds: Int?,
    seekDeltaVisible: Boolean,
    barFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && interactive
    val motion = LocalTvMotionEnabled.current
    val barShape = RoundedCornerShape(metrics.d(18f))

    val barBg = playerAnimatedColor(Color.Transparent, Color(0x14FFFFFF), focused)
    val trackColor = playerAnimatedColor(Color(0x3DFFFFFF), Color(0x57FFFFFF), focused)
    val trackHeight by animateDpAsState(
        targetValue = metrics.d(if (focused) 14f else 10f),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "seekTrackHeight",
    )
    val knobScale by animateFloatAsState(
        targetValue = if (focused) 1.3f else 1f,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "seekKnobScale",
    )
    val knobElevation by animateDpAsState(
        targetValue = metrics.d(if (focused) 8f else 4f),
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "seekKnobElev",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (focused) 0.18f else 0f,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "seekHalo",
    )
    val bubbleAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "seekBubbleAlpha",
    )
    val bubbleScale by animateFloatAsState(
        targetValue = if (focused) 1f else 0.85f,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "seekBubbleScale",
    )
    val deltaAlpha by animateFloatAsState(
        targetValue = if (seekDeltaVisible) 1f else 0f,
        animationSpec = tween(if (motion) 250 else 0, easing = ProtoMotion.StandardEase),
        label = "seekDeltaAlpha",
    )
    val displayPositionMs = progress.displayPositionMs
    val fraction = if (progress.durationMs > 0L) {
        (displayPositionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val knobSize = metrics.d(26f)
    val context = androidx.compose.ui.platform.LocalContext.current
    val barDescription = stringResource(R.string.player_seek_bar_label)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(metrics.d(60f))
            .focusRequester(barFocus)
            .background(barBg, barShape)
            .focusable(interactionSource = interaction, enabled = interactive)
            .semantics { contentDescription = barDescription },
    ) {
        val density = LocalDensity.current
        val barWidthPx = with(density) { maxWidth.toPx() }
        val bubbleTopPx = with(density) { metrics.d(76f).roundToPx() }
        var bubbleWidthPx by remember { mutableIntStateOf(0) }
        val bubbleAnchor = fraction.coerceIn(0.08f, 0.92f)
        val bubbleX = (barWidthPx * bubbleAnchor - bubbleWidthPx / 2f)
            .coerceIn(0f, (barWidthPx - bubbleWidthPx).coerceAtLeast(0f))
            .roundToInt()
        val thumbWidthDp = metrics.d(320f)
        val aspectRatio = progress.seekPreviewImageAspectRatio
            .takeIf { it.isFinite() && it > 0.1f } ?: (16f / 9f)
        val thumbHeightDp = thumbWidthDp / aspectRatio
        var thumbWidthPx by remember { mutableIntStateOf(0) }
        val thumbX = (barWidthPx * bubbleAnchor - thumbWidthPx / 2f)
            .coerceIn(0f, (barWidthPx - thumbWidthPx).coerceAtLeast(0f))
            .roundToInt()
        val thumbTopPx = with(density) {
            -(thumbHeightDp.toPx() + metrics.d(12f).toPx()).roundToInt()
        }
        val previewUrl = progress.seekPreviewImageUrl
        if (focused && progress.seekPreviewMs != null && previewUrl != null) {
            AsyncImage(
                model = previewUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(thumbX, thumbTopPx) }
                    .onSizeChanged { thumbWidthPx = it.width }
                    .size(width = thumbWidthDp, height = thumbHeightDp)
                    .graphicsLayer {
                        alpha = bubbleAlpha
                        scaleX = bubbleScale
                        scaleY = bubbleScale
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .shadow(
                        elevation = metrics.d(16f),
                        shape = RoundedCornerShape(metrics.d(16f)),
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = Color.Black,
                    )
                    .clip(RoundedCornerShape(metrics.d(16f)))
                    .background(Color(0xCC000000))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(metrics.d(16f))),
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.d(13f))
                .align(Alignment.CenterStart),
        ) {
            val trackWidth = maxWidth
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .height(trackHeight)
                    .background(trackColor, RoundedCornerShape(999.dp)),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(trackWidth * fraction)
                    .height(trackHeight)
                    .background(Color.White, RoundedCornerShape(999.dp)),
            )
            skipMarkers.forEach { marker ->
                val startX = trackWidth * marker.startFraction
                val markerWidth = (trackWidth * (marker.endFraction - marker.startFraction))
                    .coerceAtLeast(metrics.d(4f))
                val markerColor = if (marker.kind == com.neko.tv.core.skip.SkipSegmentKind.INTRO) {
                    Color(0x9936C95A)
                } else {
                    Color(0x73FFFFFF)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = startX)
                        .width(markerWidth)
                        .height(trackHeight)
                        .background(markerColor, RoundedCornerShape(999.dp)),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = (trackWidth - knobSize) * fraction)
                    .size(knobSize),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = knobScale * 2.05f
                            scaleY = knobScale * 2.05f
                        }
                        .background(Color.White.copy(alpha = haloAlpha), CircleShape),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = knobScale
                            scaleY = knobScale
                        }
                        .shadow(
                            elevation = knobElevation,
                            shape = CircleShape,
                            clip = false,
                            ambientColor = Color.Black,
                            spotColor = Color.Black,
                        )
                        .background(Color.White, CircleShape),
                )
            }
        }

        // Seek preview bubble: HTML `.bubble` sits at top:76px in the gap between the bar and
        // the controls row (top: 76px relative to the bar container).
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(bubbleX, bubbleTopPx) }
                .onSizeChanged { bubbleWidthPx = it.width }
                .graphicsLayer {
                    alpha = bubbleAlpha
                    scaleX = bubbleScale
                    scaleY = bubbleScale
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .shadow(
                    elevation = metrics.d(16f),
                    shape = RoundedCornerShape(999.dp),
                    clip = false,
                    ambientColor = Color.Black,
                    spotColor = Color.Black,
                )
                .background(PlayerProtoColors.FocusBg, RoundedCornerShape(999.dp))
                .padding(horizontal = metrics.d(22f), vertical = metrics.d(12f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
        ) {
            Text(
                text = formatPlaybackClock(displayPositionMs),
                color = PlayerProtoColors.FocusText,
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.SemiBold,
                style = TnumTextStyle,
                maxLines = 1,
            )
            val deltaText = seekDeltaSeconds?.let { seconds ->
                val count = kotlin.math.abs(seconds)
                if (seconds > 0) {
                    context.getString(R.string.player_seek_delta_plus, count)
                } else {
                    context.getString(R.string.player_seek_delta_minus, count)
                }
            }
            if (deltaText != null) {
                Text(
                    text = deltaText,
                    color = PlayerProtoColors.FocusText.copy(alpha = 0.55f),
                    fontSize = metrics.s(22f),
                    fontWeight = FontWeight.Bold,
                    style = TnumTextStyle,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer { alpha = deltaAlpha },
                )
            }
        }
    }
}

/** Full-screen mask + right-side sliding panel shell (+ anchored track dropdown). */
@Composable
internal fun PlayerSidePanelOverlay(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    menu: PlayerMenu,
    panelOpen: Boolean,
    infoOpen: Boolean,
    focusKey: String?,
    focusRequesters: MutableMap<String, FocusRequester>,
    onActivate: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectState: PlayerSelectUiState? = null,
    danmakuState: com.neko.tv.core.danmaku.DanmakuUiState = com.neko.tv.core.danmaku.DanmakuUiState(),
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val canvasWidth = maxWidth.value / metrics.scale
        val canvasHeight = maxHeight.value / metrics.scale
        // Trigger row anchor relative to the panel (left inside the panel width, top from panel top).
        var triggerAnchor by remember { mutableStateOf<SelectAnchor?>(null) }
        AnimatedVisibility(
            visible = panelOpen,
            enter = fadeIn(tween(playerMotionMillis(300), easing = ProtoMotion.StandardEase)),
            exit = fadeOut(tween(playerMotionMillis(300), easing = ProtoMotion.StandardEase)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PlayerProtoColors.Mask),
            )
        }
        AnimatedVisibility(
            visible = panelOpen,
            enter = slideInHorizontally(
                animationSpec = tween(playerMotionMillis(380), easing = ProtoMotion.StandardEase),
                initialOffsetX = { (it * 1.04f).toInt() },
            ),
            exit = slideOutHorizontally(
                animationSpec = tween(playerMotionMillis(380), easing = ProtoMotion.StandardEase),
                targetOffsetX = { (it * 1.04f).toInt() },
            ),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            PlayerSidePanelContent(
                metrics = metrics,
                uiState = uiState,
                menu = menu,
                panelOpen = panelOpen,
                infoOpen = infoOpen,
                focusKey = focusKey,
                focusRequesters = focusRequesters,
                onActivate = onActivate,
                selectState = selectState,
                danmakuState = danmakuState,
                onTriggerAnchor = { triggerAnchor = it },
            )
        }
        val active = selectState
        val anchor = triggerAnchor
        if (panelOpen && active != null && anchor != null) {
            // The panel is right-aligned and fills the height: its left edge in canvas units is
            // canvasWidth - panel width, and its top equals the stage top.
            val stageAnchor = anchor.copy(left = anchor.left + (canvasWidth - PLAYER_SIDE_PANEL_WIDTH))
            PlayerSelectDropdown(
                metrics = metrics,
                anchor = stageAnchor,
                canvasHeight = canvasHeight,
                openKey = active.openKey,
                options = active.options,
                focusIndex = active.focusIndex,
                focusRequesters = active.focusRequesters,
                onOptionActivate = active.onOptionActivate,
            )
        }
    }
}

@Composable
private fun PlayerSidePanelContent(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    menu: PlayerMenu,
    panelOpen: Boolean,
    infoOpen: Boolean,
    focusKey: String?,
    focusRequesters: MutableMap<String, FocusRequester>,
    onActivate: (String) -> Unit,
    selectState: PlayerSelectUiState?,
    danmakuState: com.neko.tv.core.danmaku.DanmakuUiState,
    onTriggerAnchor: (SelectAnchor) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    val (titleRes, subtitleText) = panelHeader(context, menu, uiState)
    var panelCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val reportTriggerAnchor: (LayoutCoordinates) -> Unit = { coords ->
        val panel = panelCoords
        if (panel != null && panel.isAttached && coords.isAttached) {
            val local = panel.localPositionOf(coords, Offset.Zero)
            val unit = metrics.scale * density.density
            if (unit > 0f) {
                onTriggerAnchor(
                    SelectAnchor(
                        left = local.x / unit,
                        top = local.y / unit,
                        width = coords.size.width / unit,
                        height = coords.size.height / unit,
                    ),
                )
            }
        }
    }
    Column(
        modifier = Modifier
            .width(metrics.d(PLAYER_SIDE_PANEL_WIDTH))
            .fillMaxHeight()
            .onGloballyPositioned { panelCoords = it }
            .shadow(
                elevation = metrics.d(30f),
                shape = RoundedCornerShape(0.dp),
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(PlayerProtoColors.PanelBg)
            .drawBehind {
                drawLine(
                    color = Color(0x1AFFFFFF),
                    start = Offset(0f, 0f),
                    end = Offset(0f, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(
                start = metrics.d(60f),
                end = metrics.d(60f),
                top = metrics.d(70f),
                bottom = metrics.d(60f),
            ),
    ) {
        Text(
            text = context.getString(titleRes),
            color = Color.White,
            fontSize = metrics.s(44f),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitleText,
            color = PlayerProtoColors.Text2,
            fontSize = metrics.s(24f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = metrics.d(8f), bottom = metrics.d(26f)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(metrics.d(4f)),
        ) {
            when (menu) {
                PlayerMenu.SUBTITLES -> {
                    val options = subtitleSelectOptions(uiState)
                    val selectedChoice = options.firstOrNull { it.selected }
                    val triggerTitle = selectedChoice?.track?.let { playerTrackDisplayName(context, it) }
                        ?: context.getString(R.string.player_subtitle_off)
                    PanelOptionRow(
                        metrics = metrics,
                        key = PLAYER_SUBTITLE_SELECT_KEY,
                        title = triggerTitle,
                        tags = selectedChoice?.tags
                            ?.map { context.getString(playerTagLabelRes(it)) }
                            .orEmpty(),
                        desc = null,
                        rightValue = null,
                        selected = false,
                        danger = false,
                        enabled = panelOpen && !uiState.isBusyReloading,
                        focusKey = focusKey,
                        focusRequesters = focusRequesters,
                        onClick = { onActivate(PLAYER_SUBTITLE_SELECT_KEY) },
                        trailingIcon = PhosphorBoldIcons.CaretDown,
                        forceActive = selectState?.openKey == PLAYER_SUBTITLE_SELECT_KEY,
                        onPositioned = reportTriggerAnchor,
                    )
                    PanelOptionRow(
                        metrics = metrics,
                        key = "subtitle:off",
                        title = context.getString(R.string.player_subtitle_off),
                        tags = emptyList(),
                        desc = null,
                        rightValue = null,
                        selected = uiState.selectedSubtitleTrack == null,
                        danger = false,
                        enabled = panelOpen && !uiState.isBusyReloading,
                        focusKey = focusKey,
                        focusRequesters = focusRequesters,
                        onClick = { onActivate("subtitle:off") },
                    )
                    subtitleAdjustmentKeys(uiState).forEach { key ->
                        val stepperKind = playerStepperKindForRowKey(key)
                        val labelRes = when {
                            stepperKind != null -> stepperTitleRes(stepperKind)
                            key == "sub:position" -> R.string.player_sub_position
                            key == "sub:style" -> R.string.player_sub_style
                            key == "sub:color" -> R.string.player_sub_color
                            key == "sub:bg_opacity" -> R.string.player_sub_bg_opacity
                            key == "sub:outline" -> R.string.player_sub_outline
                            key == "sub:mpv_switch" -> R.string.player_sub_mpv_switch
                            key == "sub:online" -> R.string.player_sub_online_search
                            else -> R.string.player_sub_ass
                        }
                        val rightValue = when {
                            stepperKind != null -> playerStepperPanelValue(context, stepperKind, uiState)
                            key == "sub:position" -> context.getString(
                                playerSubtitlePositionLabelRes(uiState.subtitlePosition),
                            )
                            key == "sub:style" -> context.getString(
                                playerSubtitleStyleLabelRes(uiState.subtitleStyle),
                            )
                            key == "sub:color" -> context.getString(
                                playerSubtitleColorLabelRes(uiState.subtitleColor),
                            )
                            key == "sub:bg_opacity" -> context.getString(
                                R.string.player_value_percent,
                                uiState.subtitleBackgroundOpacityPercent,
                            )
                            key == "sub:outline" -> context.getString(
                                playerSubtitleOutlineLabelRes(uiState.subtitleOutline),
                            )
                            key == "sub:mpv_switch" -> null
                            key == "sub:online" -> context.getString(R.string.player_sub_online_provider)
                            else -> context.getString(playerAssOverrideLabelRes(uiState.assOverride))
                        }
                        PanelOptionRow(
                            metrics = metrics,
                            key = key,
                            title = context.getString(labelRes),
                            tags = emptyList(),
                            desc = null,
                            rightValue = rightValue,
                            selected = false,
                            danger = false,
                            enabled = panelOpen,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(key) },
                        )
                    }
                }
                PlayerMenu.AUDIO -> {
                    val options = audioSelectOptions(uiState)
                    val selectedChoice = options.firstOrNull { it.selected }
                    val triggerTitle = selectedChoice?.track?.let { playerTrackDisplayName(context, it) }
                        ?: context.getString(R.string.player_audio_select_placeholder)
                    PanelOptionRow(
                        metrics = metrics,
                        key = PLAYER_AUDIO_SELECT_KEY,
                        title = triggerTitle,
                        tags = selectedChoice?.tags
                            ?.map { context.getString(playerTagLabelRes(it)) }
                            .orEmpty(),
                        desc = null,
                        rightValue = null,
                        selected = false,
                        danger = false,
                        enabled = panelOpen && !uiState.isBusyReloading,
                        focusKey = focusKey,
                        focusRequesters = focusRequesters,
                        onClick = { onActivate(PLAYER_AUDIO_SELECT_KEY) },
                        trailingIcon = PhosphorBoldIcons.CaretDown,
                        forceActive = selectState?.openKey == PLAYER_AUDIO_SELECT_KEY,
                        onPositioned = reportTriggerAnchor,
                    )
                    audioAdjustmentKeys(uiState).forEach { key ->
                        val stepperKind = playerStepperKindForRowKey(key)
                        val labelRes = when {
                            stepperKind != null -> stepperTitleRes(stepperKind)
                            else -> R.string.player_audio_mute
                        }
                        val rightValue = when {
                            stepperKind != null -> playerStepperPanelValue(context, stepperKind, uiState)
                            else -> context.getString(
                                if (uiState.muted) R.string.player_value_muted else R.string.settings_off,
                            )
                        }
                        PanelOptionRow(
                            metrics = metrics,
                            key = key,
                            title = context.getString(labelRes),
                            tags = emptyList(),
                            desc = null,
                            rightValue = rightValue,
                            selected = false,
                            danger = false,
                            enabled = panelOpen,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(key) },
                        )
                    }
                }
                PlayerMenu.AV -> {
                    PanelOptionRow(
                        metrics = metrics,
                        key = PLAYER_STEPPER_AV_SPEED_KEY,
                        title = context.getString(stepperTitleRes(PlayerStepperKind.SPEED)),
                        tags = emptyList(),
                        desc = null,
                        rightValue = playerStepperPanelValue(context, PlayerStepperKind.SPEED, uiState),
                        selected = false,
                        danger = false,
                        enabled = panelOpen,
                        focusKey = focusKey,
                        focusRequesters = focusRequesters,
                        onClick = { onActivate(PLAYER_STEPPER_AV_SPEED_KEY) },
                    )
                    val aspectOptions = avAspectSelectOptions(uiState)
                    val selectedAspect = aspectOptions.firstOrNull { it.selected }
                        ?: aspectOptions.firstOrNull { it.avChoice?.aspect == uiState.videoAspect }
                    PanelOptionRow(
                        metrics = metrics,
                        key = PLAYER_AV_ASPECT_SELECT_KEY,
                        title = playerAvChoiceLabel(context, selectedAspect?.avChoice)
                            ?: context.getString(playerAspectLabelRes(uiState.videoAspect)),
                        tags = selectedAspect?.tags
                            ?.map { context.getString(playerTagLabelRes(it)) }
                            .orEmpty(),
                        desc = null,
                        rightValue = null,
                        selected = false,
                        danger = false,
                        enabled = panelOpen,
                        focusKey = focusKey,
                        focusRequesters = focusRequesters,
                        onClick = { onActivate(PLAYER_AV_ASPECT_SELECT_KEY) },
                        trailingIcon = PhosphorBoldIcons.CaretDown,
                        forceActive = selectState?.openKey == PLAYER_AV_ASPECT_SELECT_KEY,
                        onPositioned = reportTriggerAnchor,
                    )
                    buildAvChoices(uiState).filter { it.resizeMode != null }.forEach { choice ->
                        val label = playerAvChoiceLabel(context, choice).orEmpty()
                        PanelOptionRow(
                            metrics = metrics,
                            key = choice.key,
                            title = label,
                            tags = listOf(context.getString(playerTagLabelRes(choice.tag))),
                            desc = null,
                            rightValue = null,
                            selected = choice.selected,
                            danger = false,
                            enabled = panelOpen,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(choice.key) },
                        )
                    }
                    avAdjustmentKeys().forEach { key ->
                        val stepperKind = playerStepperKindForRowKey(key) ?: return@forEach
                        PanelOptionRow(
                            metrics = metrics,
                            key = key,
                            title = context.getString(stepperTitleRes(stepperKind)),
                            tags = emptyList(),
                            desc = null,
                            rightValue = playerStepperPanelValue(context, stepperKind, uiState),
                            selected = false,
                            danger = false,
                            enabled = panelOpen,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(key) },
                        )
                    }
                }
                PlayerMenu.MORE -> {
                    val choices = moreChoiceWithInfoState(buildMoreChoices(uiState, danmakuState), infoOpen)
                    choices.forEach { choice ->
                        val labelRes = when (choice.kind) {
                            PlayerMoreKind.INFO -> R.string.player_hud_info
                            PlayerMoreKind.KERNEL -> R.string.player_more_kernel
                            PlayerMoreKind.DANMAKU -> R.string.player_more_danmaku
                            PlayerMoreKind.EPISODES -> R.string.player_panel_episodes_title
                            PlayerMoreKind.CHAPTERS -> R.string.player_panel_chapters_title
                            PlayerMoreKind.EXIT -> R.string.player_more_exit
                            PlayerMoreKind.VERSIONS -> R.string.player_panel_versions_title
                            PlayerMoreKind.QUALITY -> R.string.player_panel_quality_title
                        }
                        val right = when (val right = choice.right) {
                            is PlayerMoreRight.InfoVisible -> context.getString(
                                if (right.shown) R.string.player_info_shown else R.string.player_info_hidden,
                            )
                            is PlayerMoreRight.Kernel -> context.getString(playerKernelLabelRes(right.engine))
                            is PlayerMoreRight.Danmaku -> when {
                                !right.enabled -> context.getString(R.string.settings_off)
                                right.count > 0 -> context.getString(R.string.player_danmaku_count, right.count)
                                else -> context.getString(R.string.settings_on)
                            }
                            PlayerMoreRight.CurrentEpisode -> currentEpisodeRightLabel(uiState)
                            is PlayerMoreRight.ChapterCount ->
                                context.getString(R.string.player_panel_chapter_count, right.count)
                            is PlayerMoreRight.Version -> right.name
                            PlayerMoreRight.None -> null
                        }
                        PanelOptionRow(
                            metrics = metrics,
                            key = choice.key,
                            title = context.getString(labelRes),
                            tags = emptyList(),
                            desc = null,
                            rightValue = right,
                            selected = false,
                            danger = choice.danger,
                            enabled = panelOpen,
                            disabled = !choice.enabled,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(choice.key) },
                        )
                    }
                }
                PlayerMenu.EPISODES -> {
                    if (uiState.episodesLoading && uiState.episodes.isEmpty()) {
                        PanelMessage(metrics, stringResource(R.string.player_episodes_loading))
                    } else if (uiState.episodes.isEmpty()) {
                        PanelMessage(metrics, stringResource(R.string.player_episodes_empty))
                    } else {
                        uiState.episodes.forEachIndexed { index, episode ->
                            val key = "episode:${episode.id}"
                            val isCurrent = episode.id == uiState.currentEpisodeId
                            PanelOptionRow(
                                metrics = metrics,
                                key = key,
                                title = episodeLabel(context, episode, index),
                                tags = emptyList(),
                                desc = null,
                                rightValue = null,
                                selected = isCurrent,
                                danger = false,
                                enabled = panelOpen && canSwitchEpisode(uiState),
                                focusKey = focusKey,
                                focusRequesters = focusRequesters,
                                onClick = { onActivate(key) },
                            )
                        }
                    }
                }
                PlayerMenu.CHAPTERS -> {
                    if (uiState.chapters.isEmpty()) {
                        PanelMessage(metrics, stringResource(R.string.player_chapters_empty))
                    } else {
                        uiState.chapters.forEach { chapter ->
                            val key = "chapter:${chapter.startPositionTicks}"
                            val label = "${formatPlaybackClock(chapter.startMs)} · " +
                                chapter.name.ifBlank { stringResource(R.string.player_chapter_unnamed) }
                            PanelOptionRow(
                                metrics = metrics,
                                key = key,
                                title = label,
                                tags = emptyList(),
                                desc = null,
                                rightValue = null,
                                selected = false,
                                danger = false,
                                enabled = panelOpen && !uiState.isBusyReloading,
                                focusKey = focusKey,
                                focusRequesters = focusRequesters,
                                onClick = { onActivate(key) },
                            )
                        }
                    }
                }
                PlayerMenu.VERSIONS -> {
                    uiState.availableVersions.forEach { version ->
                        val key = "version:${version.mediaSourceId}"
                        PanelOptionRow(
                            metrics = metrics,
                            key = key,
                            title = version.name,
                            tags = emptyList(),
                            desc = null,
                            rightValue = if (version.container.isNotBlank()) {
                                version.container.uppercase(java.util.Locale.US)
                            } else {
                                null
                            },
                            selected = version.mediaSourceId == uiState.currentMediaSourceId,
                            danger = false,
                            enabled = panelOpen && !uiState.isBusyReloading,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(key) },
                        )
                    }
                }
                PlayerMenu.DANMAKU -> {
                    val config = danmakuState.config
                    val manualUnloaded = config.configured && config.enabled &&
                        danmakuState.loadState == com.neko.tv.core.danmaku.DanmakuLoadState.IDLE
                    playerDanmakuPanelKeys().forEach { key ->
                        val (labelRes, rightValue) = when (key) {
                            "danmaku:toggle" -> R.string.player_danmaku_toggle to context.getString(
                                if (config.enabled) R.string.settings_on else R.string.settings_off,
                            )
                            "danmaku:manual" -> R.string.player_danmaku_manual_search to
                                danmakuStatusText(context, danmakuState)
                            "danmaku:retry" -> R.string.player_danmaku_retry to null
                            "danmaku:area" -> R.string.player_danmaku_area to context.getString(
                                playerDanmakuAreaLabelRes(config.displayArea),
                            )
                            "danmaku:opacity" -> R.string.player_danmaku_opacity to
                                context.getString(R.string.player_value_percent, config.opacityPercent)
                            "danmaku:size" -> R.string.player_danmaku_size to
                                context.getString(R.string.player_value_percent, config.fontSizePercent)
                            "danmaku:speed" -> R.string.player_danmaku_speed to
                                context.getString(R.string.player_value_percent, config.speedPercent)
                            "danmaku:density" -> R.string.player_danmaku_density to
                                context.getString(R.string.player_value_percent, config.densityPercent)
                            "danmaku:mode" -> R.string.player_danmaku_mode to
                                context.getString(playerDanmakuModeLabelRes(config.modeFilter))
                            "danmaku:offset_minus" -> R.string.player_danmaku_offset_minus to
                                playerDanmakuOffsetLabel(config.timeOffsetMs)
                            else -> R.string.player_danmaku_offset_plus to
                                playerDanmakuOffsetLabel(config.timeOffsetMs)
                        }
                        PanelOptionRow(
                            metrics = metrics,
                            key = key,
                            title = context.getString(labelRes),
                            tags = emptyList(),
                            desc = null,
                            rightValue = rightValue,
                            selected = false,
                            danger = false,
                            enabled = panelOpen,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(key) },
                            rightValueMuted = key == "danmaku:manual" && manualUnloaded,
                        )
                    }
                }
                PlayerMenu.QUALITY -> {
                    qualityPanelKeys(uiState).forEach { key ->
                        val stepperKind = playerStepperKindForRowKey(key)
                        val labelRes = if (stepperKind != null) {
                            stepperTitleRes(stepperKind)
                        } else {
                            when (key) {
                                "quality:hwdec" -> R.string.settings_hwdec_title
                                "quality:resolution" -> R.string.settings_resolution_title
                                "quality:buffer" -> R.string.settings_buffer_title
                                "quality:tonemap" -> R.string.settings_mpv_tonemap_title
                                "quality:scale" -> R.string.settings_mpv_scale_title
                                "quality:channels" -> R.string.settings_channels_title
                                "quality:night" -> R.string.settings_night_title
                                else -> if (uiState.engineType == PlayerEngineType.MEDIA3) {
                                    R.string.settings_passthrough_media3_title
                                } else {
                                    R.string.settings_passthrough_mpv_title
                                }
                            }
                        }
                        val rightValue = if (stepperKind != null) {
                            playerStepperPanelValue(context, stepperKind, uiState)
                        } else {
                            when (key) {
                                "quality:hwdec" -> context.getString(playerHwDecLabelRes(uiState.hwDecPreference))
                                "quality:resolution" ->
                                    context.getString(playerResolutionLabelRes(uiState.resolutionPreference))
                                "quality:buffer" ->
                                    context.getString(playerBufferLabelRes(uiState.bufferStrategyPreference))
                                "quality:tonemap" ->
                                    context.getString(playerTonemapLabelRes(uiState.mpvTonemapPreference))
                                "quality:scale" ->
                                    context.getString(playerScaleLabelRes(uiState.mpvScalePreference))
                                "quality:channels" ->
                                    context.getString(playerChannelsLabelRes(uiState.audioChannelsPreference))
                                "quality:passthrough" -> context.getString(
                                    if (uiState.passthroughEnabled) R.string.settings_on else R.string.settings_off,
                                )
                                else -> context.getString(
                                    if (uiState.nightMode) R.string.settings_on else R.string.settings_off,
                                )
                            }
                        }
                        PanelOptionRow(
                            metrics = metrics,
                            key = key,
                            title = context.getString(labelRes),
                            tags = emptyList(),
                            desc = null,
                            rightValue = rightValue,
                            selected = false,
                            danger = false,
                            enabled = panelOpen && !uiState.isBusyReloading,
                            focusKey = focusKey,
                            focusRequesters = focusRequesters,
                            onClick = { onActivate(key) },
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}

private fun panelHeader(context: Context, menu: PlayerMenu, uiState: PlayerUiState): Pair<Int, String> =
    when (menu) {
        PlayerMenu.SUBTITLES -> R.string.player_panel_subtitles_title to
            context.getString(R.string.player_panel_track_count, uiState.subtitleTracks.size)
        PlayerMenu.AUDIO -> R.string.player_panel_audio_title to
            context.getString(R.string.player_panel_track_count, uiState.audioTracks.size)
        PlayerMenu.AV -> R.string.player_panel_av_title to
            context.getString(R.string.player_panel_av_subtitle)
        PlayerMenu.MORE -> R.string.player_panel_more_title to
            context.getString(R.string.player_panel_more_subtitle)
        PlayerMenu.EPISODES -> R.string.player_panel_episodes_title to
            context.getString(R.string.player_panel_episode_count, uiState.episodes.size)
        PlayerMenu.CHAPTERS -> R.string.player_panel_chapters_title to
            context.getString(R.string.player_panel_chapter_count, uiState.chapters.size)
        PlayerMenu.VERSIONS -> R.string.player_panel_versions_title to
            context.getString(R.string.player_panel_version_count, uiState.availableVersions.size)
        PlayerMenu.QUALITY -> R.string.player_panel_quality_title to
            context.getString(R.string.player_panel_quality_subtitle)
        PlayerMenu.DANMAKU -> R.string.player_panel_danmaku_title to
            context.getString(R.string.player_panel_danmaku_subtitle)
        else -> R.string.player_panel_more_title to ""
    }

private fun danmakuStatusText(
    context: Context,
    state: com.neko.tv.core.danmaku.DanmakuUiState,
): String? {
    if (!state.config.configured) return context.getString(R.string.player_danmaku_not_configured)
    if (!state.config.enabled) return context.getString(R.string.settings_off)
    return when (state.loadState) {
        com.neko.tv.core.danmaku.DanmakuLoadState.IDLE ->
            context.getString(R.string.player_danmaku_status_unloaded)
        com.neko.tv.core.danmaku.DanmakuLoadState.SEARCHING ->
            context.getString(R.string.player_danmaku_searching)
        com.neko.tv.core.danmaku.DanmakuLoadState.LOADING_COMMENTS ->
            context.getString(R.string.player_danmaku_loading)
        com.neko.tv.core.danmaku.DanmakuLoadState.READY -> {
            val count = formatDanmakuCount(state.comments.size)
            val source = state.selectedCandidate?.source?.trim()?.takeIf { it.isNotEmpty() }
            if (source != null) {
                context.getString(R.string.player_danmaku_status_loaded_source, source, count)
            } else {
                context.getString(R.string.player_danmaku_status_loaded, count)
            }
        }
        com.neko.tv.core.danmaku.DanmakuLoadState.NEEDS_SELECTION ->
            context.getString(R.string.player_danmaku_needs_selection)
        com.neko.tv.core.danmaku.DanmakuLoadState.EMPTY ->
            context.getString(R.string.player_danmaku_search_empty)
        com.neko.tv.core.danmaku.DanmakuLoadState.ERROR ->
            context.getString(R.string.player_danmaku_failed)
    }
}

private fun playerDanmakuAreaLabelRes(
    area: com.neko.tv.core.danmaku.DanmakuDisplayArea,
): Int = when (area) {
    com.neko.tv.core.danmaku.DanmakuDisplayArea.QUARTER -> R.string.player_danmaku_area_quarter
    com.neko.tv.core.danmaku.DanmakuDisplayArea.HALF -> R.string.player_danmaku_area_half
    com.neko.tv.core.danmaku.DanmakuDisplayArea.FULL -> R.string.player_danmaku_area_full
}

private fun episodeLabel(context: Context, episode: com.neko.tv.core.player.PlayerEpisode, ordinal: Int): String {
    val badge = buildString {
        episode.seasonNumber?.let { append("S$it") }
        episode.episodeNumber?.let { append(" E$it") }
    }.trim()
    val prefix = if (badge.isNotBlank()) "$badge · " else "${ordinal + 1}. "
    return prefix + episode.name
}

@Composable
private fun PanelMessage(metrics: PlayerMetrics, text: String) {
    Text(
        text = text,
        color = PlayerProtoColors.Text2,
        fontSize = metrics.s(26f),
        modifier = Modifier.padding(horizontal = metrics.d(28f), vertical = metrics.d(28f)),
    )
}

@Composable
private fun PanelOptionRow(
    metrics: PlayerMetrics,
    key: String,
    title: String,
    tags: List<String>,
    desc: String?,
    rightValue: String?,
    selected: Boolean,
    danger: Boolean,
    enabled: Boolean,
    focusKey: String?,
    focusRequesters: MutableMap<String, FocusRequester>,
    onClick: () -> Unit,
    disabled: Boolean = false,
    trailingIcon: ImageVector? = null,
    forceActive: Boolean = false,
    onPositioned: ((LayoutCoordinates) -> Unit)? = null,
    rightValueMuted: Boolean = false,
) {
    val interaction = remember(key) { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = if (forceActive) true else focusedRaw && enabled
    val interactive = enabled && !forceActive
    val motion = LocalTvMotionEnabled.current
    val requester = remember(key) { FocusRequester() }
    DisposableEffect(key, requester, forceActive) {
        if (!forceActive) {
            focusRequesters[key] = requester
        }
        onDispose {
            if (focusRequesters[key] === requester) focusRequesters.remove(key)
        }
    }
    val bg = playerAnimatedColor(Color.Transparent, PlayerProtoColors.FocusBg, focused)
    val baseText = when {
        disabled -> Color(0x61FFFFFF)
        danger -> PlayerProtoColors.Red
        else -> Color(0xE0FFFFFF)
    }
    val focusText = when {
        disabled -> Color(0x66101014)
        danger -> PlayerProtoColors.RedOnFocus
        else -> PlayerProtoColors.FocusText
    }
    val textColor = playerAnimatedColor(baseText, focusText, focused)
    val descColor = playerAnimatedColor(
        if (disabled) Color(0x47FFFFFF) else PlayerProtoColors.Text2,
        if (disabled) Color(0x4D101014) else PlayerProtoColors.FocusDesc,
        focused,
    )
    val rightValueColor = playerAnimatedColor(
        if (disabled) {
            Color(0x47FFFFFF)
        } else if (rightValueMuted) {
            PlayerProtoColors.Text3
        } else {
            PlayerProtoColors.Text2
        },
        if (disabled) Color(0x4D101014) else PlayerProtoColors.FocusDesc,
        focused,
    )
    val trailingTint = playerAnimatedColor(PlayerProtoColors.Text2, PlayerProtoColors.FocusText, focused)
    val tagBg = playerAnimatedColor(PlayerProtoColors.TagBg, PlayerProtoColors.FocusTagBg, focused)
    val tagText = playerAnimatedColor(
        if (disabled) Color(0x52FFFFFF) else PlayerProtoColors.TagText,
        if (disabled) Color(0x52101014) else PlayerProtoColors.FocusTagText,
        focused,
    )
    val checkColor = playerAnimatedColor(PlayerProtoColors.Green, PlayerProtoColors.GreenFocus, focused)
    val scale by animateFloatAsState(
        targetValue = if (focused && !forceActive) 1.015f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "panelOptScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(28f) else 0.dp,
        // Focused: elevate over 240ms. Blurred: elevation snaps to 0 immediately so the panel
        // row's fading white background cannot reveal the shadow's dark outline fill.
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "panelOptElev",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = metrics.d(92f))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (onPositioned != null) {
                    Modifier.onGloballyPositioned(onPositioned)
                } else {
                    Modifier
                },
            )
            .shadow(
                elevation = elevation,
                shape = RoundedCornerShape(metrics.d(24f)),
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(bg, RoundedCornerShape(metrics.d(24f)))
            .focusRequester(requester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = interactive,
                role = Role.Button,
                onClick = if (disabled) ({}) else onClick,
            )
            .padding(horizontal = metrics.d(28f), vertical = metrics.d(14f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
            ) {
                Text(
                    text = title,
                    color = textColor,
                    fontSize = metrics.s(32f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                tags.forEach { tag ->
                    Text(
                        text = tag,
                        color = tagText,
                        fontSize = metrics.s(19f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .background(tagBg, RoundedCornerShape(metrics.d(8f)))
                            .padding(horizontal = metrics.d(12f), vertical = metrics.d(4f)),
                    )
                }
            }
            if (!desc.isNullOrBlank()) {
                Text(
                    text = desc,
                    color = descColor,
                    fontSize = metrics.s(23f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(6f)),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
        ) {
            if (!rightValue.isNullOrBlank()) {
                Text(
                    text = rightValue,
                    color = rightValueColor,
                    fontSize = metrics.s(26f),
                    style = TnumTextStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.wrapContentWidth(align = Alignment.End),
                )
            }
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = trailingTint,
                    modifier = Modifier.size(metrics.d(28f)),
                )
            } else {
                Icon(
                    imageVector = PhosphorBoldIcons.Check,
                    contentDescription = null,
                    tint = checkColor,
                    modifier = Modifier
                        .size(metrics.d(30f))
                        .alpha(if (selected) 1f else 0f),
                )
            }
        }
    }
}

/** State handed to the side panel for the currently open track dropdown. */
internal data class PlayerSelectUiState(
    /** Trigger panel key that opened the dropdown ("subtitle:select" / "audio:select"). */
    val openKey: String,
    val options: List<PlayerTrackChoice>,
    val focusIndex: Int,
    val focusRequesters: MutableMap<String, FocusRequester>,
    val onOptionActivate: (PlayerTrackChoice) -> Unit,
)

/**
 * Anchored track dropdown rendered above the side panel (emby-dialog.html). The sheet is as wide
 * as the trigger row, opens 12px below it (or flips above when the space below is too small),
 * clips at 560px and scrolls to keep the focused option visible with 24px padding.
 */
@Composable
private fun PlayerSelectDropdown(
    metrics: PlayerMetrics,
    anchor: SelectAnchor,
    canvasHeight: Float,
    openKey: String,
    options: List<PlayerTrackChoice>,
    focusIndex: Int,
    focusRequesters: MutableMap<String, FocusRequester>,
    onOptionActivate: (PlayerTrackChoice) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val safeIndex = if (options.isEmpty()) 0 else focusIndex.coerceIn(0, options.lastIndex)
    val contentHeight = selectDropdownContentHeight(options)
    val geometry = computeSelectDropdownGeometry(
        anchor = anchor,
        contentHeight = contentHeight,
        canvasHeight = canvasHeight,
    )
    var shift by remember(openKey) { mutableStateOf(0f) }
    val scroll = if (options.isEmpty()) {
        SelectScrollState(0f, 0f, fadeTop = false, fadeBottom = false)
    } else {
        computeSelectScroll(
            focusTop = selectOptionTop(options, safeIndex),
            focusHeight = selectOptionHeightAt(options, safeIndex),
            currentShift = shift,
            viewportHeight = geometry.viewportHeight,
            contentHeight = contentHeight,
        )
    }
    LaunchedEffect(scroll.shift, geometry.viewportHeight, contentHeight) {
        if (shift != scroll.shift) shift = scroll.shift
    }
    val shiftPx = with(density) { metrics.d(scroll.shift).toPx() }
    val shape = RoundedCornerShape(metrics.d(24f))
    Box(
        modifier = Modifier
            .offset(x = metrics.d(geometry.left), y = metrics.d(geometry.top))
            .width(metrics.d(geometry.width))
            .height(metrics.d(geometry.height))
            .shadow(
                elevation = metrics.d(36f),
                shape = shape,
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(PlayerProtoColors.SelectBg, shape)
            .border(1.dp, PlayerProtoColors.SelectBorder, shape)
            .clip(shape),
    ) {
        if (options.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                PanelMessage(metrics, context.getString(R.string.player_track_select_empty))
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = metrics.d(PlayerSelectLayout.VIEW_PAD_H),
                        vertical = metrics.d(PlayerSelectLayout.VIEW_PAD_V),
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationY = -shiftPx },
                    ) {
                        options.forEachIndexed { index, choice ->
                            val label = playerSelectChoiceLabel(context, choice)
                            SelectOptionRow(
                                metrics = metrics,
                                key = choice.key,
                                title = label,
                                tags = choice.tags.map { context.getString(playerTagLabelRes(it)) },
                                selected = choice.selected,
                                highlighted = index == safeIndex,
                                enabled = true,
                                focusRequesters = focusRequesters,
                                onClick = { onOptionActivate(choice) },
                            )
                        }
                    }
                }
                if (scroll.fadeTop) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(metrics.d(PlayerSelectLayout.FADE_HEIGHT))
                            .background(
                                Brush.verticalGradient(
                                    listOf(PlayerProtoColors.SelectBg, Color.Transparent),
                                ),
                            ),
                    )
                }
                if (scroll.fadeBottom) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(metrics.d(PlayerSelectLayout.FADE_HEIGHT))
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, PlayerProtoColors.SelectBg),
                                ),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectOptionRow(
    metrics: PlayerMetrics,
    key: String,
    title: String,
    tags: List<String>,
    selected: Boolean,
    highlighted: Boolean,
    enabled: Boolean,
    focusRequesters: MutableMap<String, FocusRequester>,
    onClick: () -> Unit,
) {
    val interaction = remember(key) { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = enabled && (focusedRaw || highlighted)
    val motion = LocalTvMotionEnabled.current
    val requester = remember(key) { FocusRequester() }
    DisposableEffect(key, requester) {
        focusRequesters[key] = requester
        onDispose {
            if (focusRequesters[key] === requester) focusRequesters.remove(key)
        }
    }
    // Selected rows sit on a subtle 8% white plate; only the focused row turns into the white card.
    val bg = playerAnimatedColor(
        if (selected) PlayerProtoColors.SelectSelectedBg else Color.Transparent,
        PlayerProtoColors.FocusBg,
        focused,
    )
    val textColor = playerAnimatedColor(Color(0xE0FFFFFF), PlayerProtoColors.FocusText, focused)
    val tagBg = playerAnimatedColor(PlayerProtoColors.TagBg, PlayerProtoColors.FocusTagBg, focused)
    val tagText = playerAnimatedColor(PlayerProtoColors.TagText, PlayerProtoColors.FocusTagText, focused)
    val checkColor = playerAnimatedColor(PlayerProtoColors.Green, PlayerProtoColors.GreenFocus, focused)
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.015f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "selectOptScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(28f) else 0.dp,
        // Same rule as PanelOptionRow: unfocused elevation snaps to 0 so the fading plate never
        // reveals the shadow fill.
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "selectOptElev",
    )
    val shape = RoundedCornerShape(metrics.d(20f))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(selectOptionHeight(tags.isNotEmpty())))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(bg, shape)
            .focusRequester(requester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = metrics.d(28f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
        ) {
            Text(
                text = title,
                color = textColor,
                fontSize = metrics.s(32f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            tags.forEach { tag ->
                Text(
                    text = tag,
                    color = tagText,
                    fontSize = metrics.s(19f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .background(tagBg, RoundedCornerShape(metrics.d(8f)))
                        .padding(horizontal = metrics.d(12f), vertical = metrics.d(4f)),
                )
            }
        }
        Icon(
            imageVector = PhosphorBoldIcons.Check,
            contentDescription = null,
            tint = checkColor,
            modifier = Modifier
                .size(metrics.d(30f))
                .alpha(if (selected) 1f else 0f),
        )
    }
}

private fun formatPlayerBitrate(context: Context, bitsPerSecond: Long): String {
    if (bitsPerSecond >= 1_000_000L) {
        val mbps = String.format(java.util.Locale.US, "%.1f", bitsPerSecond / 1_000_000.0)
        return context.getString(R.string.player_info_bitrate_mbps_value, mbps)
    }
    val kbps = ((bitsPerSecond + 500L) / 1_000L).coerceAtLeast(1L)
    return context.getString(R.string.player_info_bitrate_kbps_value, kbps)
}

@Composable
internal fun PlayerInfoOverlay(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlayerProgressState>,
    infoOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val progress by progressFlow.collectAsStateWithLifecycle()
    val motion = LocalTvMotionEnabled.current
    val alpha by animateFloatAsState(
        targetValue = if (infoOpen) 1f else 0f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "infoAlpha",
    )
    val offsetY by animateDpAsState(
        targetValue = if (infoOpen) 0.dp else -metrics.d(12f),
        animationSpec = tween(if (motion) 300 else 0, easing = ProtoMotion.StandardEase),
        label = "infoOffset",
    )
    val entries = buildPlayerInfoEntries(uiState, progress)
    val density = LocalDensity.current
    val offsetYPx = with(density) { offsetY.toPx() }
    Box(
        modifier = modifier
            .padding(top = maxOf(32.dp, metrics.d(152f)), end = metrics.horizontalInset)
            .width(metrics.d(640f))
            .graphicsLayer {
                this.alpha = alpha
                translationY = offsetYPx
            }
            .shadow(
                elevation = metrics.d(28f),
                shape = RoundedCornerShape(metrics.d(30f)),
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .background(PlayerProtoColors.InfoBg, RoundedCornerShape(metrics.d(30f)))
            .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(metrics.d(30f)))
            .padding(horizontal = metrics.d(34f), vertical = metrics.d(30f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = metrics.d(18f)),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.player_hud_info),
                    color = Color.White,
                    fontSize = metrics.s(28f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(playerKernelLabelRes(uiState.engineType)),
                    color = Color.White,
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .background(Color(0x24FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = metrics.d(13f), vertical = metrics.d(5f)),
                )
            }
            entries.forEach { entry ->
                val labelRes = when (entry.field) {
                    PlayerInfoField.KERNEL -> R.string.player_info_kernel
                    PlayerInfoField.DECODE -> R.string.player_info_decode
                    PlayerInfoField.SPEED -> R.string.player_info_speed
                    PlayerInfoField.ASPECT -> R.string.player_info_aspect
                    PlayerInfoField.AUDIO -> R.string.player_info_audio
                    PlayerInfoField.SUBTITLE -> R.string.player_info_subtitle
                    PlayerInfoField.FPS -> R.string.player_info_fps
                    PlayerInfoField.RESOLUTION -> R.string.player_info_resolution
                    PlayerInfoField.VIDEO_CODEC -> R.string.player_info_video_codec
                    PlayerInfoField.AUDIO_CODEC -> R.string.player_info_audio_codec
                    PlayerInfoField.PROGRESS -> R.string.player_info_progress
                    PlayerInfoField.SURFACE -> R.string.player_info_surface
                    PlayerInfoField.REFRESH -> R.string.player_info_refresh
                    PlayerInfoField.DYNAMIC_RANGE -> R.string.player_info_dynamic_range
                    PlayerInfoField.AUDIO_PROFILE -> R.string.player_info_audio_profile
                    PlayerInfoField.AUDIO_CHANNELS -> R.string.player_info_audio_channels
                    PlayerInfoField.PASSTHROUGH -> R.string.player_info_passthrough
                    PlayerInfoField.VIDEO_DECODER -> R.string.player_info_decoder
                    PlayerInfoField.AUDIO_DECODER -> R.string.player_info_audio_decoder
                    PlayerInfoField.VIDEO_BITRATE -> R.string.player_info_video_bitrate
                    PlayerInfoField.AUDIO_BITRATE -> R.string.player_info_audio_bitrate
                    PlayerInfoField.DROPPED_FRAMES -> R.string.player_info_dropped_frames
                }
                val valueText = when (val value = entry.value) {
                    is PlayerInfoValue.Kernel -> context.getString(playerKernelLabelRes(value.engine))
                    is PlayerInfoValue.Decode -> context.getString(
                        if (value.directPlay) R.string.player_decode_direct
                        else R.string.player_decode_transcode,
                    )
                    is PlayerInfoValue.Speed -> context.getString(
                        R.string.player_speed_option,
                        formatPlayerSpeedNumber(value.speed),
                    )
                    is PlayerInfoValue.Resize -> context.getString(playerResizeLabelRes(value.mode))
                    is PlayerInfoValue.Audio -> playerTrackDisplayName(context, value.track)
                    is PlayerInfoValue.Subtitle -> value.track?.let { playerTrackDisplayName(context, it) }
                        ?: context.getString(R.string.player_subtitle_off)
                    is PlayerInfoValue.FrameRate ->
                        context.getString(R.string.player_info_fps_value, formatPlayerFrameRate(value.fps))
                    is PlayerInfoValue.Resolution ->
                        "${value.width} × ${value.height}"
                    is PlayerInfoValue.Codec -> value.value
                    is PlayerInfoValue.Progress ->
                        "${formatPlaybackClock(value.positionMs)} / ${formatPlaybackClock(value.durationMs)}"
                    is PlayerInfoValue.Surface -> context.getString(playerSurfaceLabelRes(value.preferenceValue))
                    is PlayerInfoValue.Refresh -> context.getString(playerRefreshLabelRes(value.preferenceValue))
                    is PlayerInfoValue.DynamicRange -> {
                        val rangeLabel = context.getString(
                            when (value.range) {
                                com.neko.tv.core.player.VideoDynamicRange.SDR -> R.string.player_info_range_sdr
                                com.neko.tv.core.player.VideoDynamicRange.HDR10 -> R.string.player_info_range_hdr10
                                com.neko.tv.core.player.VideoDynamicRange.HDR10_PLUS -> R.string.player_info_range_hdr10_plus
                                com.neko.tv.core.player.VideoDynamicRange.HLG -> R.string.player_info_range_hlg
                                com.neko.tv.core.player.VideoDynamicRange.DOLBY_VISION ->
                                    R.string.player_info_range_dolby_vision
                            },
                        )
                        if (value.fromSource) {
                            context.getString(R.string.player_info_from_source, rangeLabel)
                        } else {
                            rangeLabel
                        }
                    }
                    is PlayerInfoValue.AudioProfile -> {
                        val base = value.profile.orEmpty()
                        val atmos = context.getString(R.string.player_info_dolby_atmos)
                        if (value.isAtmos && !base.contains("atmos", ignoreCase = true)) {
                            if (base.isBlank()) atmos else "$base · $atmos"
                        } else {
                            base
                        }
                    }
                    is PlayerInfoValue.Channels ->
                        context.getString(R.string.player_info_audio_channels_value, value.count)
                    is PlayerInfoValue.Passthrough -> context.getString(
                        if (value.enabled) R.string.settings_on else R.string.settings_off,
                    )
                    is PlayerInfoValue.Decoder -> value.name
                    is PlayerInfoValue.Bitrate -> formatPlayerBitrate(context, value.bitsPerSecond)
                    is PlayerInfoValue.DroppedFrames -> context.getString(
                        R.string.player_info_dropped_frames_value,
                        value.count,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = metrics.d(8f)),
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(24f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = context.getString(labelRes),
                        color = PlayerProtoColors.Text2,
                        fontSize = metrics.s(23f),
                        maxLines = 1,
                    )
                    Text(
                        text = valueText,
                        color = Color.White,
                        fontSize = metrics.s(23f),
                        style = TnumTextStyle,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerBufferingRing(
    metrics: PlayerMetrics,
    visible: Boolean,
    label: String,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(playerMotionMillis(200), easing = ProtoMotion.StandardEase)),
        exit = fadeOut(tween(playerMotionMillis(200), easing = ProtoMotion.StandardEase)),
        modifier = modifier.fillMaxSize(),
    ) {
        val transition = rememberInfiniteTransition(label = "playerBuffering")
        val rotation by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "playerBufferingRotation",
        )
        Box(
            modifier = Modifier.fillMaxSize().semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(metrics.d(96f))) {
                val stroke = metrics.d(8f).toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = Color(0x33FFFFFF),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                rotate(rotation) {
                    drawArc(
                        color = Color.White,
                        startAngle = -90f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerToastHost(
    metrics: PlayerMetrics,
    toast: PlayerToast?,
    modifier: Modifier = Modifier,
) {
    var lastText by remember { mutableStateOf("") }
    LaunchedEffect(toast?.id) {
        if (!toast?.text.isNullOrBlank()) lastText = toast!!.text
    }
    val offsetPx = with(LocalDensity.current) { metrics.d(18f).roundToPx() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = maxOf(32.dp, metrics.d(60f))),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(tween(playerMotionMillis(250), easing = ProtoMotion.StandardEase)) +
                slideInVertically(
                    animationSpec = tween(playerMotionMillis(300), easing = ProtoMotion.StandardEase),
                    initialOffsetY = { -offsetPx },
                ),
            exit = fadeOut(tween(playerMotionMillis(250), easing = ProtoMotion.StandardEase)),
        ) {
            Row(
                modifier = Modifier
                    .shadow(
                        elevation = metrics.d(24f),
                        shape = RoundedCornerShape(999.dp),
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = Color.Black,
                    )
                    .background(PlayerProtoColors.ToastBg, RoundedCornerShape(999.dp))
                    .padding(horizontal = metrics.d(34f), vertical = metrics.d(18f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = lastText,
                    color = PlayerProtoColors.FocusText,
                    fontSize = metrics.s(26f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}


