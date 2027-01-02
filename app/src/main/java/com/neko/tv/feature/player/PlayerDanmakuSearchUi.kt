package com.neko.tv.feature.player

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.danmaku.DanmakuManualSearchState
import com.neko.tv.core.danmaku.DanmakuMatchCandidate
import com.neko.tv.core.danmaku.DanmakuSessionController
import com.neko.tv.core.designsystem.icon.PhosphorBoldIcons
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled

private object DanmakuSearchColors {
    val FocusBg = PlayerProtoColors.FocusBg
    val FocusText = PlayerProtoColors.FocusText
    val Text2 = Color(0x9EFFFFFF)
    val Text3 = Color(0x61FFFFFF)
    val Danger = Color(0xFFFF5A52)
    val Sheet = Color(0xFF26262B)
    val SheetLine = Color(0x1AFFFFFF)
    val ResultBg = Color(0xFF2A2A2F)
    val ResultLine = Color(0x0FFFFFFF)
    val FocusRing = Color(0x6BFFFFFF)
    val Hairline = Color(0x1AFFFFFF)
}

private val DanmakuSearchTnum = TextStyle(
    fontFamily = HarmonyOsFontFamily,
    fontFeatureSettings = "tnum",
)

private val DanmakuSearchDialogProperties = DialogProperties(
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
)

@Composable
private fun ConfigureDanmakuDialogWindow() {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(dialogWindow) {
        if (dialogWindow != null) {
            runCatching {
                dialogWindow.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                dialogWindow.decorView.setPadding(0, 0, 0, 0)
                dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                dialogWindow.setDimAmount(0f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    dialogWindow.setDecorFitsSystemWindows(false)
                } else {
                    @Suppress("DEPRECATION")
                    dialogWindow.decorView.systemUiVisibility =
                        dialogWindow.decorView.systemUiVisibility or
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                }
                dialogWindow.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        }
        onDispose { }
    }
}

@Composable
internal fun PlayerDanmakuSearchDialog(
    state: DanmakuManualSearchState,
    loadedCandidateId: String?,
    onQueryChange: (String) -> Unit,
    onSeasonChange: (String) -> Unit,
    onEpisodeChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelect: (DanmakuMatchCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!state.open) return
    val motion = LocalTvMotionEnabled.current
    val mode = danmakuSearchMode(state)
    val isMovie = state.isMovie
    val results = if (mode == DanmakuSearchMode.RESULTS) state.results else emptyList()
    val resultCount = results.size
    val resultRowCount = if (mode == DanmakuSearchMode.RESULTS) resultCount else 0
    val summaryText = danmakuSummaryText(state, mode, resultCount)
    val placeholder = stringResource(R.string.player_danmaku_search_placeholder)
    val seasonLabel = stringResource(R.string.player_danmaku_stepper_season)
    val episodeLabel = stringResource(R.string.player_danmaku_stepper_episode)
    val searchLabel = stringResource(R.string.player_danmaku_search_action)
    val cancelLabel = stringResource(R.string.action_cancel)
    val seasonValue = danmakuStepperDisplay(state.season, DANMAKU_SEASON_MAX)
    val episodeValue = danmakuStepperDisplay(state.episode, DANMAKU_EPISODE_MAX)

    val fieldFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val seasonMinusFocus = remember { FocusRequester() }
    val seasonPlusFocus = remember { FocusRequester() }
    val episodeMinusFocus = remember { FocusRequester() }
    val episodePlusFocus = remember { FocusRequester() }
    val resultFocusRequesters = remember(resultCount) { List(resultCount) { FocusRequester() } }

    var rawFocus by remember { mutableStateOf(DanmakuSearchFocusState()) }
    val focus = normalizeDanmakuSearchFocus(rawFocus, isMovie, resultRowCount)

    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = state.query, selection = TextRange(state.query.length)))
    }
    LaunchedEffect(state.query) {
        if (state.query != textFieldValue.text) {
            textFieldValue = TextFieldValue(
                text = state.query,
                selection = TextRange(state.query.length),
            )
        }
    }

    fun focusTo(target: DanmakuSearchFocusState) {
        val previous = normalizeDanmakuSearchFocus(rawFocus, isMovie, resultRowCount)
        val clamped = normalizeDanmakuSearchFocus(target, isMovie, resultRowCount)
        if (clamped != rawFocus) rawFocus = clamped
        val enteringField = clamped.row == DanmakuSearchRow.PRIMARY && clamped.index == 0 &&
            !(previous.row == DanmakuSearchRow.PRIMARY && previous.index == 0)
        if (enteringField) {
            val end = textFieldValue.text.length
            textFieldValue = textFieldValue.copy(selection = TextRange(end))
        }
    }

    fun focusResult(index: Int) {
        focusTo(rawFocus.copy(row = DanmakuSearchRow.RESULTS, index = index))
    }

    fun submitSearch() {
        if (!state.isSearching) onSearch()
    }

    fun stepSeason(direction: Int) {
        val next = stepDanmakuStepper(state.season, direction, DANMAKU_SEASON_MAX) ?: return
        onSeasonChange(next.toString())
    }

    fun stepEpisode(direction: Int) {
        val next = stepDanmakuStepper(state.episode, direction, DANMAKU_EPISODE_MAX) ?: return
        onEpisodeChange(next.toString())
    }

    var previousMode by remember { mutableStateOf(mode) }
    LaunchedEffect(mode) {
        if (mode != previousMode) {
            val previous = previousMode
            previousMode = mode
            if (previous == DanmakuSearchMode.LOADING) {
                when (mode) {
                    DanmakuSearchMode.RESULTS ->
                        rawFocus = danmakuFocusAfterSearchOutcome(rawFocus, hasResults = true)
                    DanmakuSearchMode.EMPTY, DanmakuSearchMode.ERROR ->
                        rawFocus = danmakuFocusAfterSearchOutcome(rawFocus, hasResults = false)
                    else -> Unit
                }
            }
        }
    }

    LaunchedEffect(focus, resultCount) {
        val requester = when (focus.row) {
            DanmakuSearchRow.PRIMARY -> when (focus.index) {
                0 -> fieldFocus
                1 -> searchFocus
                else -> cancelFocus
            }
            DanmakuSearchRow.SECONDARY -> when (focus.index) {
                0 -> seasonMinusFocus
                1 -> seasonPlusFocus
                2 -> episodeMinusFocus
                3 -> episodePlusFocus
                else -> cancelFocus
            }
            DanmakuSearchRow.RESULTS -> resultFocusRequesters.getOrNull(focus.index)
        }
        if (requester != null) {
            var attempts = 0
            while (attempts < 10) {
                if (runCatching { requester.requestFocus() }.isSuccess) break
                withFrameNanos { }
                attempts++
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DanmakuSearchDialogProperties,
    ) {
        TrackModalDialog()
        ConfigureDanmakuDialogWindow()
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val enterProgress by animateFloatAsState(
            targetValue = if (appeared) 1f else 0f,
            animationSpec = tween(
                durationMillis = if (motion) 240 else 0,
                easing = PlayerProtoEase,
            ),
            label = "danmakuDialogEnter",
        )
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val scale = minOf(maxWidth.value / 1920f, maxHeight.value / 1080f).coerceAtLeast(0.1f)
            val metrics = PlayerMetrics(scale)
            val sheetShape = RoundedCornerShape(metrics.d(44f))
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f * enterProgress))
                    .onPreviewKeyEvent { event ->
                        val key = event.key
                        val down = event.type == KeyEventType.KeyDown
                        val repeat = event.nativeKeyEvent.repeatCount > 0
                        when (key) {
                            Key.Escape -> {
                                if (down) onDismiss()
                                true
                            }
                            Key.Backspace, Key.Delete -> {
                                if (focus.row == DanmakuSearchRow.PRIMARY && focus.index == 0) {
                                    false
                                } else {
                                    if (down) onDismiss()
                                    true
                                }
                            }
                            Key.DirectionUp -> {
                                if (down) {
                                    focusTo(
                                        moveDanmakuSearchFocus(
                                            focus,
                                            DanmakuSearchDirection.UP,
                                            isMovie,
                                            resultRowCount,
                                        ),
                                    )
                                }
                                true
                            }
                            Key.DirectionDown -> {
                                if (down) {
                                    focusTo(
                                        moveDanmakuSearchFocus(
                                            focus,
                                            DanmakuSearchDirection.DOWN,
                                            isMovie,
                                            resultRowCount,
                                        ),
                                    )
                                }
                                true
                            }
                            Key.DirectionLeft -> {
                                if (focus.row == DanmakuSearchRow.PRIMARY && focus.index == 0) {
                                    val selection = textFieldValue.selection
                                    when (
                                        danmakuFieldHorizontalAction(
                                            DanmakuSearchDirection.LEFT,
                                            selection.start,
                                            selection.end,
                                            textFieldValue.text.length,
                                        )
                                    ) {
                                        DanmakuFieldHorizontal.CURSOR -> false
                                        DanmakuFieldHorizontal.STAY -> true
                                        DanmakuFieldHorizontal.MOVE_RIGHT -> {
                                            if (down) {
                                                focusTo(
                                                    moveDanmakuSearchFocus(
                                                        focus,
                                                        DanmakuSearchDirection.LEFT,
                                                        isMovie,
                                                        resultRowCount,
                                                    ),
                                                )
                                            }
                                            true
                                        }
                                    }
                                } else {
                                    if (down) {
                                        focusTo(
                                            moveDanmakuSearchFocus(
                                                focus,
                                                DanmakuSearchDirection.LEFT,
                                                isMovie,
                                                resultRowCount,
                                            ),
                                        )
                                    }
                                    true
                                }
                            }
                            Key.DirectionRight -> {
                                if (focus.row == DanmakuSearchRow.PRIMARY && focus.index == 0) {
                                    val selection = textFieldValue.selection
                                    when (
                                        danmakuFieldHorizontalAction(
                                            DanmakuSearchDirection.RIGHT,
                                            selection.start,
                                            selection.end,
                                            textFieldValue.text.length,
                                        )
                                    ) {
                                        DanmakuFieldHorizontal.CURSOR -> false
                                        DanmakuFieldHorizontal.STAY -> true
                                        DanmakuFieldHorizontal.MOVE_RIGHT -> {
                                            if (down) {
                                                focusTo(
                                                    moveDanmakuSearchFocus(
                                                        focus,
                                                        DanmakuSearchDirection.RIGHT,
                                                        isMovie,
                                                        resultRowCount,
                                                    ),
                                                )
                                            }
                                            true
                                        }
                                    }
                                } else {
                                    if (down) {
                                        focusTo(
                                            moveDanmakuSearchFocus(
                                                focus,
                                                DanmakuSearchDirection.RIGHT,
                                                isMovie,
                                                resultRowCount,
                                            ),
                                        )
                                    }
                                    true
                                }
                            }
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                if (down) {
                                    val repeatable = focus.row == DanmakuSearchRow.SECONDARY &&
                                        focus.index in 0..3
                                    if (!repeat || repeatable) {
                                        activateDanmakuSearchFocus(
                                            focus = focus,
                                            results = results,
                                            onSearch = { submitSearch() },
                                            onDismiss = onDismiss,
                                            onSelect = onSelect,
                                            onSeasonStep = { stepSeason(it) },
                                            onEpisodeStep = { stepEpisode(it) },
                                        )
                                    }
                                }
                                true
                            }
                            else -> false
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
                )
                Column(
                    modifier = Modifier
                        .width(metrics.d(1400f))
                        .pointerInput(Unit) { detectTapGestures(onTap = { }) }
                        .graphicsLayer {
                            alpha = enterProgress
                            val sc = 0.96f + 0.04f * enterProgress
                            scaleX = sc
                            scaleY = sc
                        }
                        .shadow(
                            elevation = metrics.d(56f),
                            shape = sheetShape,
                            clip = false,
                            ambientColor = Color.Black,
                            spotColor = Color.Black,
                        )
                        .background(DanmakuSearchColors.Sheet, sheetShape)
                        .border(metrics.d(1f), DanmakuSearchColors.SheetLine, sheetShape)
                        .padding(horizontal = metrics.d(56f), vertical = metrics.d(48f)),
                ) {
                    Text(
                        text = stringResource(R.string.player_danmaku_search_title),
                        color = Color.White,
                        fontSize = metrics.s(44f),
                        fontWeight = FontWeight.Bold,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(metrics.d(14f)))
                    Text(
                        text = stringResource(R.string.player_danmaku_search_hint),
                        color = DanmakuSearchColors.Text2,
                        fontSize = metrics.s(26f),
                        lineHeight = metrics.s(39f),
                        fontWeight = FontWeight.Medium,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(metrics.d(32f)))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DanmakuSearchField(
                            metrics = metrics,
                            value = textFieldValue,
                            onValueChange = { raw ->
                                val rawText = raw.text
                                val text = rawText.take(DanmakuSessionController.MAX_QUERY_LENGTH)
                                val start = raw.selection.start.coerceIn(0, text.length)
                                val end = raw.selection.end.coerceIn(start, text.length)
                                val next = TextFieldValue(text = text, selection = TextRange(start, end))
                                val oldText = textFieldValue.text
                                textFieldValue = next
                                if (next.text != oldText) onQueryChange(next.text)
                            },
                            placeholder = placeholder,
                            focused = focus.row == DanmakuSearchRow.PRIMARY && focus.index == 0,
                            focusRequester = fieldFocus,
                            onImeSearch = { submitSearch() },
                            modifier = Modifier
                                .weight(1f)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = {
                                            focusTo(
                                                rawFocus.copy(
                                                    row = DanmakuSearchRow.PRIMARY,
                                                    index = 0,
                                                ),
                                            )
                                        },
                                    )
                                },
                        )
                        DanmakuFormButton(
                            metrics = metrics,
                            text = searchLabel,
                            primary = true,
                            focused = focus.row == DanmakuSearchRow.PRIMARY && focus.index == 1,
                            focusRequester = searchFocus,
                            onClick = {
                                focusTo(rawFocus.copy(row = DanmakuSearchRow.PRIMARY, index = 1))
                                submitSearch()
                            },
                            modifier = Modifier.widthIn(min = metrics.d(220f)),
                        )
                        if (isMovie) {
                            DanmakuFormButton(
                                metrics = metrics,
                                text = cancelLabel,
                                primary = false,
                                focused = focus.row == DanmakuSearchRow.PRIMARY && focus.index == 2,
                                focusRequester = cancelFocus,
                                onClick = {
                                    focusTo(rawFocus.copy(row = DanmakuSearchRow.PRIMARY, index = 2))
                                    onDismiss()
                                },
                                modifier = Modifier.widthIn(min = metrics.d(220f)),
                            )
                        }
                    }
                    if (!isMovie) {
                        Spacer(Modifier.height(metrics.d(16f)))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DanmakuStepper(
                                metrics = metrics,
                                label = seasonLabel,
                                value = seasonValue,
                                canDecrease = seasonValue > DANMAKU_SEASON_MIN,
                                canIncrease = seasonValue < DANMAKU_SEASON_MAX,
                                decreaseDescription = stringResource(R.string.player_danmaku_season_minus),
                                increaseDescription = stringResource(R.string.player_danmaku_season_plus),
                                decreaseFocused = focus.row == DanmakuSearchRow.SECONDARY && focus.index == 0,
                                increaseFocused = focus.row == DanmakuSearchRow.SECONDARY && focus.index == 1,
                                decreaseFocusRequester = seasonMinusFocus,
                                increaseFocusRequester = seasonPlusFocus,
                                onDecrease = {
                                    focusTo(rawFocus.copy(row = DanmakuSearchRow.SECONDARY, index = 0))
                                    stepSeason(-1)
                                },
                                onIncrease = {
                                    focusTo(rawFocus.copy(row = DanmakuSearchRow.SECONDARY, index = 1))
                                    stepSeason(1)
                                },
                            )
                            DanmakuStepper(
                                metrics = metrics,
                                label = episodeLabel,
                                value = episodeValue,
                                canDecrease = episodeValue > DANMAKU_EPISODE_MIN,
                                canIncrease = episodeValue < DANMAKU_EPISODE_MAX,
                                decreaseDescription = stringResource(R.string.player_danmaku_episode_minus),
                                increaseDescription = stringResource(R.string.player_danmaku_episode_plus),
                                decreaseFocused = focus.row == DanmakuSearchRow.SECONDARY && focus.index == 2,
                                increaseFocused = focus.row == DanmakuSearchRow.SECONDARY && focus.index == 3,
                                decreaseFocusRequester = episodeMinusFocus,
                                increaseFocusRequester = episodePlusFocus,
                                onDecrease = {
                                    focusTo(rawFocus.copy(row = DanmakuSearchRow.SECONDARY, index = 2))
                                    stepEpisode(-1)
                                },
                                onIncrease = {
                                    focusTo(rawFocus.copy(row = DanmakuSearchRow.SECONDARY, index = 3))
                                    stepEpisode(1)
                                },
                                modifier = Modifier.padding(start = metrics.d(24f)),
                            )
                            Spacer(Modifier.weight(1f))
                            DanmakuFormButton(
                                metrics = metrics,
                                text = cancelLabel,
                                primary = false,
                                focused = focus.row == DanmakuSearchRow.SECONDARY && focus.index == 4,
                                focusRequester = cancelFocus,
                                onClick = {
                                    focusTo(rawFocus.copy(row = DanmakuSearchRow.SECONDARY, index = 4))
                                    onDismiss()
                                },
                                modifier = Modifier.widthIn(min = metrics.d(220f)),
                            )
                        }
                    }
                    Spacer(Modifier.height(metrics.d(28f)))
                    Box(
                        modifier = Modifier.height(metrics.d(30f)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = summaryText,
                            color = DanmakuSearchColors.Text3,
                            fontSize = metrics.s(22f),
                            lineHeight = metrics.s(24f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            style = DanmakuSearchTnum,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(metrics.d(12f)))
                    DanmakuResultsPanel(
                        metrics = metrics,
                        mode = mode,
                        results = results,
                        focus = focus,
                        loadedCandidateId = loadedCandidateId,
                        resultFocusRequesters = resultFocusRequesters,
                        onFocusResult = { focusResult(it) },
                        onSelect = onSelect,
                    )
                }
            }
        }
    }
}

private fun activateDanmakuSearchFocus(
    focus: DanmakuSearchFocusState,
    results: List<DanmakuMatchCandidate>,
    onSearch: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (DanmakuMatchCandidate) -> Unit,
    onSeasonStep: (Int) -> Unit,
    onEpisodeStep: (Int) -> Unit,
) {
    when (focus.row) {
        DanmakuSearchRow.RESULTS -> results.getOrNull(focus.index)?.let(onSelect)
        DanmakuSearchRow.PRIMARY -> when (focus.index) {
            0, 1 -> onSearch()
            2 -> onDismiss()
            else -> Unit
        }
        DanmakuSearchRow.SECONDARY -> when (focus.index) {
            0 -> onSeasonStep(-1)
            1 -> onSeasonStep(1)
            2 -> onEpisodeStep(-1)
            3 -> onEpisodeStep(1)
            4 -> onDismiss()
            else -> Unit
        }
    }
}

@Composable
private fun danmakuSummaryText(
    state: DanmakuManualSearchState,
    mode: DanmakuSearchMode,
    resultCount: Int,
): String {
    if (mode == DanmakuSearchMode.IDLE) {
        return stringResource(R.string.player_danmaku_search_summary_idle)
    }
    val snapshot = state.searched
        ?: return stringResource(R.string.player_danmaku_search_summary_idle)
    val detail = when (mode) {
        DanmakuSearchMode.LOADING -> stringResource(R.string.player_danmaku_search_summary_loading)
        DanmakuSearchMode.ERROR -> stringResource(R.string.player_danmaku_search_summary_error)
        DanmakuSearchMode.RESULTS, DanmakuSearchMode.EMPTY ->
            stringResource(R.string.player_danmaku_search_result_count, resultCount)
        DanmakuSearchMode.IDLE -> ""
    }
    return if (snapshot.isMovie) {
        stringResource(
            R.string.player_danmaku_search_summary_movie,
            snapshot.query,
            detail,
        )
    } else {
        stringResource(
            R.string.player_danmaku_search_summary_season_episode,
            snapshot.query,
            snapshot.season.ifBlank { DANMAKU_SEASON_MIN.toString() },
            snapshot.episode.ifBlank { DANMAKU_EPISODE_MIN.toString() },
            detail,
        )
    }
}

@Composable
private fun DanmakuSearchField(
    metrics: PlayerMetrics,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    focused: Boolean,
    focusRequester: FocusRequester,
    onImeSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconTint = playerAnimatedColor(Color(0x66FFFFFF), Color(0xB8FFFFFF), focused)
    val textStyle = TextStyle(
        color = Color.White,
        fontSize = metrics.s(30f),
        lineHeight = metrics.s(38f),
        fontWeight = FontWeight.Medium,
        fontFamily = HarmonyOsFontFamily,
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .height(metrics.d(96f))
            .danmakuFocusChrome(
                focused = focused,
                cornerRadius = metrics.d(26f),
                focusedScale = 1.01f,
                focusedElevation = metrics.d(26f),
                baseColor = Color(0x14FFFFFF),
                focusedColor = Color(0x24FFFFFF),
                ringColor = Color.White,
                ringWidth = metrics.d(4f),
                insetColor = DanmakuSearchColors.Hairline,
                insetWidth = metrics.d(1f),
            )
            .focusRequester(focusRequester),
        enabled = true,
        textStyle = textStyle,
        singleLine = true,
        cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = { onImeSearch() },
            onDone = { onImeSearch() },
        ),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = metrics.d(28f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
            ) {
                Icon(
                    imageVector = PhosphorBoldIcons.MagnifyingGlass,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(metrics.d(30f)),
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.text.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = Color(0x4DFFFFFF),
                            fontSize = metrics.s(30f),
                            lineHeight = metrics.s(38f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

@Composable
private fun DanmakuFormButton(
    metrics: PlayerMetrics,
    text: String,
    primary: Boolean,
    focused: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val textColor = playerAnimatedColor(Color.White, DanmakuSearchColors.FocusText, focused)
    Box(
        modifier = modifier
            .height(metrics.d(96f))
            .danmakuFocusChrome(
                focused = focused,
                cornerRadius = metrics.d(26f),
                focusedScale = 1.03f,
                focusedElevation = metrics.d(26f),
                baseColor = if (primary) Color(0x3DFFFFFF) else Color(0x24FFFFFF),
                focusedColor = DanmakuSearchColors.FocusBg,
                ringColor = DanmakuSearchColors.FocusRing,
                ringWidth = metrics.d(4f),
                insetColor = DanmakuSearchColors.Hairline,
                insetWidth = metrics.d(1f),
            )
            .focusRequester(focusRequester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = metrics.d(40f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
private fun DanmakuStepper(
    metrics: PlayerMetrics,
    label: String,
    value: Int,
    canDecrease: Boolean,
    canIncrease: Boolean,
    decreaseDescription: String,
    increaseDescription: String,
    decreaseFocused: Boolean,
    increaseFocused: Boolean,
    decreaseFocusRequester: FocusRequester,
    increaseFocusRequester: FocusRequester,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(12f)),
    ) {
        Text(
            text = label,
            color = DanmakuSearchColors.Text2,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
        DanmakuStepButton(
            metrics = metrics,
            icon = PhosphorBoldIcons.Minus,
            contentDescription = decreaseDescription,
            enabled = canDecrease,
            focused = decreaseFocused,
            focusRequester = decreaseFocusRequester,
            onClick = onDecrease,
        )
        Text(
            text = value.toString(),
            color = Color.White,
            fontSize = metrics.s(32f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            style = DanmakuSearchTnum,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.widthIn(min = metrics.d(72f)),
        )
        DanmakuStepButton(
            metrics = metrics,
            icon = PhosphorBoldIcons.Plus,
            contentDescription = increaseDescription,
            enabled = canIncrease,
            focused = increaseFocused,
            focusRequester = increaseFocusRequester,
            onClick = onIncrease,
        )
    }
}

@Composable
private fun DanmakuStepButton(
    metrics: PlayerMetrics,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    focused: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = playerAnimatedColor(Color(0xD1FFFFFF), DanmakuSearchColors.FocusText, focused)
    Box(
        modifier = Modifier
            .size(metrics.d(88f))
            .alpha(if (enabled) 1f else 0.3f)
            .danmakuFocusChrome(
                focused = focused,
                cornerRadius = metrics.d(44f),
                focusedScale = 1.06f,
                focusedElevation = metrics.d(22f),
                baseColor = Color(0x1AFFFFFF),
                focusedColor = DanmakuSearchColors.FocusBg,
                ringColor = DanmakuSearchColors.FocusRing,
                ringWidth = metrics.d(4f),
                insetColor = DanmakuSearchColors.Hairline,
                insetWidth = metrics.d(1f),
            )
            .focusRequester(focusRequester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(metrics.d(30f)),
        )
    }
}

@Composable
private fun DanmakuResultsPanel(
    metrics: PlayerMetrics,
    mode: DanmakuSearchMode,
    results: List<DanmakuMatchCandidate>,
    focus: DanmakuSearchFocusState,
    loadedCandidateId: String?,
    resultFocusRequesters: List<FocusRequester>,
    onFocusResult: (Int) -> Unit,
    onSelect: (DanmakuMatchCandidate) -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val resultCount = if (mode == DanmakuSearchMode.RESULTS) results.size else 0
    val focusIndex = if (focus.row == DanmakuSearchRow.RESULTS) focus.index else 0
    val shape = RoundedCornerShape(metrics.d(26f))
    val unitPx = with(density) { metrics.d(1f).toPx() }

    var scrollTarget by remember { mutableStateOf(0f) }
    val scroll = computeDanmakuResultScroll(focusIndex, resultCount, scrollTarget)
    val animatedShift = remember { Animatable(0f) }
    var lastMode by remember { mutableStateOf(mode) }
    var lastResultCount by remember { mutableStateOf(resultCount) }
    LaunchedEffect(mode, resultCount, focusIndex, motion) {
        val target = computeDanmakuResultScroll(focusIndex, resultCount, scrollTarget).shift
        val instant = mode != lastMode || resultCount != lastResultCount
        scrollTarget = target
        lastMode = mode
        lastResultCount = resultCount
        if (instant || !motion) {
            animatedShift.snapTo(target)
        } else {
            animatedShift.animateTo(target, tween(280, easing = PlayerProtoEase))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(DANMAKU_RESULT_VIEW_HEIGHT))
            .clip(shape)
            .background(DanmakuSearchColors.ResultBg)
            .border(metrics.d(1f), DanmakuSearchColors.ResultLine, shape),
    ) {
        if (mode == DanmakuSearchMode.RESULTS && results.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = metrics.d(14f),
                        vertical = metrics.d(DANMAKU_RESULT_VIEW_PADDING_V),
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            translationY = -animatedShift.value * unitPx
                        },
                    verticalArrangement = Arrangement.spacedBy(metrics.d(DANMAKU_RESULT_GAP)),
                ) {
                    results.forEachIndexed { index, candidate ->
                        DanmakuCandidateRow(
                            metrics = metrics,
                            candidate = candidate,
                            focused = focus.row == DanmakuSearchRow.RESULTS && focus.index == index,
                            loaded = loadedCandidateId != null && candidate.id == loadedCandidateId,
                            focusRequester = resultFocusRequesters.getOrNull(index),
                            onClick = {
                                onFocusResult(index)
                                onSelect(candidate)
                            },
                        )
                    }
                }
            }
            if (scroll.fadeTop) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(metrics.d(22f))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    DanmakuSearchColors.ResultBg,
                                    DanmakuSearchColors.ResultBg.copy(alpha = 0f),
                                ),
                            ),
                        ),
                )
            }
            if (scroll.fadeBottom) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(metrics.d(22f))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    DanmakuSearchColors.ResultBg.copy(alpha = 0f),
                                    DanmakuSearchColors.ResultBg,
                                ),
                            ),
                        ),
                )
            }
        } else {
            DanmakuStateBlock(metrics = metrics, mode = mode)
        }
    }
}

@Composable
private fun DanmakuStateBlock(
    metrics: PlayerMetrics,
    mode: DanmakuSearchMode,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = metrics.d(40f)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            metrics.d(14f),
            Alignment.CenterVertically,
        ),
    ) {
        when (mode) {
            DanmakuSearchMode.LOADING -> {
                DanmakuSearchSpinner(metrics)
                Text(
                    text = stringResource(R.string.player_danmaku_search_loading),
                    color = DanmakuSearchColors.Text2,
                    fontSize = metrics.s(30f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            DanmakuSearchMode.IDLE -> {
                Icon(
                    imageVector = PhosphorBoldIcons.Danmaku,
                    contentDescription = null,
                    tint = Color(0x4DFFFFFF),
                    modifier = Modifier.size(metrics.d(56f)),
                )
                Text(
                    text = stringResource(R.string.player_danmaku_search_idle),
                    color = DanmakuSearchColors.Text2,
                    fontSize = metrics.s(30f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DanmakuSearchMode.EMPTY -> {
                Icon(
                    imageVector = PhosphorBoldIcons.Danmaku,
                    contentDescription = null,
                    tint = Color(0x4DFFFFFF),
                    modifier = Modifier.size(metrics.d(56f)),
                )
                Text(
                    text = stringResource(R.string.player_danmaku_search_empty),
                    color = DanmakuSearchColors.Text2,
                    fontSize = metrics.s(30f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(R.string.player_danmaku_search_empty_hint),
                    color = DanmakuSearchColors.Text3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            DanmakuSearchMode.ERROR -> {
                Icon(
                    imageVector = PhosphorBoldIcons.WarningCircle,
                    contentDescription = null,
                    tint = DanmakuSearchColors.Danger,
                    modifier = Modifier.size(metrics.d(56f)),
                )
                Text(
                    text = stringResource(R.string.player_danmaku_search_error_title),
                    color = DanmakuSearchColors.Text2,
                    fontSize = metrics.s(30f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(R.string.player_danmaku_search_error_hint),
                    color = DanmakuSearchColors.Text3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            DanmakuSearchMode.RESULTS -> Unit
        }
    }
}

@Composable
private fun DanmakuSearchSpinner(metrics: PlayerMetrics) {
    val transition = rememberInfiniteTransition(label = "danmakuSearchSpinner")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "danmakuSearchSpinnerRotation",
    )
    Canvas(modifier = Modifier.size(metrics.d(56f))) {
        val stroke = metrics.d(5f).toPx()
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(
            color = Color(0x24FFFFFF),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke),
        )
        rotate(rotation) {
            drawArc(
                color = Color(0xCCFFFFFF),
                startAngle = -90f,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke),
            )
        }
    }
}

@Composable
private fun DanmakuCandidateRow(
    metrics: PlayerMetrics,
    candidate: DanmakuMatchCandidate,
    focused: Boolean,
    loaded: Boolean,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val shape = RoundedCornerShape(metrics.d(20f))
    val bg by animateColorAsState(
        targetValue = if (focused) DanmakuSearchColors.FocusBg else Color(0x0FFFFFFF),
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowBg",
    )
    val mainColor by animateColorAsState(
        targetValue = if (focused) DanmakuSearchColors.FocusText else Color.White,
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowMain",
    )
    val descColor by animateColorAsState(
        targetValue = if (focused) DanmakuSearchColors.FocusText.copy(alpha = 0.6f) else Color(0x99FFFFFF),
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowDesc",
    )
    val countColor by animateColorAsState(
        targetValue = if (focused) DanmakuSearchColors.FocusText else Color(0xD1FFFFFF),
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowCount",
    )
    val matchColor by animateColorAsState(
        targetValue = if (focused) {
            DanmakuSearchColors.FocusText.copy(alpha = 0.7f)
        } else {
            DanmakuSearchColors.Text2
        },
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowMatch",
    )
    val pillBg by animateColorAsState(
        targetValue = if (focused) Color(0x1F101014) else Color(0x29FFFFFF),
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowPillBg",
    )
    val pillContent by animateColorAsState(
        targetValue = if (focused) DanmakuSearchColors.FocusText else Color.White,
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowPillContent",
    )
    val borderColor by animateColorAsState(
        targetValue = if (focused) Color.Transparent else Color(0x0FFFFFFF),
        animationSpec = tween(if (motion) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowBorder",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.01f else 1f,
        animationSpec = tween(if (motion) 220 else 0, easing = PlayerProtoEase),
        label = "danmakuRowScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(18f) else 0.dp,
        animationSpec = if (focused && motion) {
            tween(240, easing = PlayerProtoEase)
        } else {
            snap()
        },
        label = "danmakuRowElev",
    )
    val interaction = remember(candidate.id) { MutableInteractionSource() }

    val episodeTitle = candidate.episodeTitle?.trim()?.takeIf { it.isNotEmpty() } ?: candidate.title
    val source = candidate.source?.trim()?.takeIf { it.isNotEmpty() }
    val mainText = if (source != null) "$source · $episodeTitle" else episodeTitle
    val agoText = danmakuUpdatedAgoText(candidate.updatedAtMillis)
    val commentCount = candidate.commentCount
    val countText = if (commentCount != null) {
        stringResource(R.string.player_danmaku_candidate_count, formatDanmakuCount(commentCount))
    } else {
        null
    }
    val hasSub = countText != null || agoText != null
    val subText = buildAnnotatedString {
        if (countText != null) {
            withStyle(SpanStyle(color = countColor, fontWeight = FontWeight.SemiBold)) {
                append(countText)
            }
        }
        if (agoText != null) {
            if (countText != null) append(" · ")
            append(agoText)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = metrics.d(DANMAKU_RESULT_ROW_HEIGHT))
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
            .border(metrics.d(1f), borderColor, shape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = metrics.d(28f), vertical = metrics.d(16f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = mainText,
                color = mainColor,
                fontSize = metrics.s(28f),
                lineHeight = metrics.s(34f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasSub) {
                Text(
                    text = subText,
                    color = descColor,
                    fontSize = metrics.s(22f),
                    lineHeight = metrics.s(26f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    style = DanmakuSearchTnum,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(4f)),
                )
            }
        }
        if (loaded) {
            Row(
                modifier = Modifier
                    .height(metrics.d(40f))
                    .background(pillBg, RoundedCornerShape(50))
                    .padding(horizontal = metrics.d(16f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(8f)),
            ) {
                Icon(
                    imageVector = PhosphorBoldIcons.Check,
                    contentDescription = null,
                    tint = pillContent,
                    modifier = Modifier.size(metrics.d(20f)),
                )
                Text(
                    text = stringResource(R.string.player_danmaku_loaded_pill),
                    color = pillContent,
                    fontSize = metrics.s(22f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
            }
        }
        candidate.matchScore?.let { score ->
            Text(
                text = stringResource(R.string.player_value_percent, score),
                color = matchColor,
                fontSize = metrics.s(24f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                style = DanmakuSearchTnum,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun danmakuUpdatedAgoText(updatedAtMillis: Long?): String? {
    val ago = danmakuUpdatedAgo(updatedAtMillis, System.currentTimeMillis()) ?: return null
    return when (ago.unit) {
        DanmakuUpdatedAgoUnit.JUST_NOW -> stringResource(R.string.player_danmaku_updated_just_now)
        DanmakuUpdatedAgoUnit.MINUTES -> stringResource(R.string.player_danmaku_updated_minutes, ago.amount)
        DanmakuUpdatedAgoUnit.HOURS -> stringResource(R.string.player_danmaku_updated_hours, ago.amount)
        DanmakuUpdatedAgoUnit.DAYS -> stringResource(R.string.player_danmaku_updated_days, ago.amount)
        DanmakuUpdatedAgoUnit.WEEKS -> stringResource(R.string.player_danmaku_updated_weeks, ago.amount)
        DanmakuUpdatedAgoUnit.MONTHS -> stringResource(R.string.player_danmaku_updated_months, ago.amount)
        DanmakuUpdatedAgoUnit.YEARS -> stringResource(R.string.player_danmaku_updated_years, ago.amount)
    }
}

@Composable
private fun Modifier.danmakuFocusChrome(
    focused: Boolean,
    cornerRadius: Dp,
    focusedScale: Float,
    focusedElevation: Dp,
    baseColor: Color,
    focusedColor: Color,
    ringColor: Color,
    ringWidth: Dp,
    insetColor: Color?,
    insetWidth: Dp,
): Modifier {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = PlayerProtoEase),
        label = "danmakuChromeScale",
    )
    val bg by animateColorAsState(
        targetValue = if (focused) focusedColor else baseColor,
        animationSpec = tween(if (motion) 200 else 0, easing = PlayerProtoEase),
        label = "danmakuChromeBg",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) focusedElevation else 0.dp,
        animationSpec = if (focused && motion) {
            tween(240, easing = PlayerProtoEase)
        } else {
            snap()
        },
        label = "danmakuChromeElev",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(if (motion) 200 else 0, easing = PlayerProtoEase),
        label = "danmakuChromeRing",
    )
    val insetAlpha by animateFloatAsState(
        targetValue = if (focused) 0f else 1f,
        animationSpec = tween(if (motion) 200 else 0, easing = PlayerProtoEase),
        label = "danmakuChromeInset",
    )
    val density = LocalDensity.current
    val ringPx = with(density) { ringWidth.toPx() }
    val insetPx = with(density) { insetWidth.toPx() }
    val radiusPx = with(density) { cornerRadius.toPx() }
    val shape = RoundedCornerShape(cornerRadius)
    return this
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
        .drawBehind {
            if (insetColor != null && insetAlpha > 0f && insetPx > 0f) {
                drawRoundRect(
                    color = insetColor.copy(alpha = insetColor.alpha * insetAlpha),
                    topLeft = Offset(insetPx / 2f, insetPx / 2f),
                    size = Size(size.width - insetPx, size.height - insetPx),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = insetPx),
                )
            }
            if (ringAlpha > 0f && ringPx > 0f) {
                val expand = ringPx / 2f
                drawRoundRect(
                    color = ringColor.copy(alpha = ringColor.alpha * ringAlpha),
                    topLeft = Offset(-expand, -expand),
                    size = Size(size.width + ringPx, size.height + ringPx),
                    cornerRadius = CornerRadius(radiusPx + expand, radiusPx + expand),
                    style = Stroke(width = ringPx),
                )
            }
        }
}
