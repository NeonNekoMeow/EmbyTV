package com.neko.tv.feature.player

import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.VideoResizeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPrototypeModelsTest {

    @Test
    fun focusMovement_matchesPrototypeRules() {
        val bar = PlayerFocusPosition(PlayerFocusArea.BAR, 0)

        assertEquals(PlayerFocusPosition(PlayerFocusArea.TOP, 0), movePlayerFocus(bar, PlayerDirection.UP))
        assertEquals(PlayerFocusPosition(PlayerFocusArea.CONTROLS, 0), movePlayerFocus(bar, PlayerDirection.DOWN))
        assertEquals(bar, movePlayerFocus(bar, PlayerDirection.LEFT))
        assertEquals(bar, movePlayerFocus(bar, PlayerDirection.RIGHT))

        val top = movePlayerFocus(bar, PlayerDirection.UP)
        assertEquals(top, movePlayerFocus(top, PlayerDirection.UP))
        assertEquals(PlayerFocusPosition(PlayerFocusArea.TOP, 1), movePlayerFocus(top, PlayerDirection.RIGHT))
        assertEquals(PlayerFocusPosition(PlayerFocusArea.TOP, 1), movePlayerFocus(
            PlayerFocusPosition(PlayerFocusArea.TOP, 1), PlayerDirection.RIGHT))
        assertEquals(bar, movePlayerFocus(top, PlayerDirection.DOWN))

        val controls = movePlayerFocus(bar, PlayerDirection.DOWN)
        assertEquals(controls, movePlayerFocus(controls, PlayerDirection.DOWN))
        assertEquals(PlayerFocusPosition(PlayerFocusArea.CONTROLS, 1), movePlayerFocus(controls, PlayerDirection.RIGHT))
        assertEquals(PlayerFocusPosition(PlayerFocusArea.CONTROLS, 4), movePlayerFocus(
            PlayerFocusPosition(PlayerFocusArea.CONTROLS, 4), PlayerDirection.RIGHT))
        assertEquals(PlayerFocusPosition(PlayerFocusArea.CONTROLS, 0), movePlayerFocus(
            PlayerFocusPosition(PlayerFocusArea.CONTROLS, 0), PlayerDirection.LEFT))
        assertEquals(bar, movePlayerFocus(controls, PlayerDirection.UP))
    }

    @Test
    fun panelFocus_clampsAndStartsAtCurrentItem() {
        assertEquals(0, movePanelFocusIndex(0, -1, 5))
        assertEquals(4, movePanelFocusIndex(4, 1, 5))
        assertEquals(3, movePanelFocusIndex(2, 1, 5))
        assertEquals(0, initialPanelFocusIndex(5, -1))
        assertEquals(0, initialPanelFocusIndex(0, 2))
        assertEquals(3, initialPanelFocusIndex(5, 3))
    }

    @Test
    fun subtitleChoices_tracksThenOff_withRealTagsAndCurrentSelection() {
        val track1 = PlayerTrack(1, 10, "简体中文", "chi", isExternal = true)
        val track2 = PlayerTrack(2, 11, "English", "eng", isForced = true)
        val state = PlayerUiState(
            subtitleTracks = listOf(track1, track2),
            selectedSubtitleTrack = track2,
        )
        val choices = buildSubtitleChoices(state)

        assertEquals(3, choices.size)
        assertEquals(track1, choices[0].track)
        assertFalse(choices[0].selected)
        assertEquals(listOf(PlayerTrackTag.EXTERNAL), choices[0].tags)
        assertEquals(track2, choices[1].track)
        assertTrue(choices[1].selected)
        assertEquals(listOf(PlayerTrackTag.FORCED), choices[1].tags)
        assertNull(choices[2].track)
        assertEquals("subtitle:off", choices[2].key)
        assertFalse(choices[2].selected)

        val offSelected = buildSubtitleChoices(state.copy(selectedSubtitleTrack = null))
        assertTrue(offSelected.last().selected)
    }

    @Test
    fun subtitleChoices_fourTracks_strictSingleSelection_andOffWhenClosed() {
        val tracks = listOf(
            PlayerTrack(1, 10, "CASO-SC", "chi", isExternal = true),
            PlayerTrack(2, 11, "CASO-TC", "chi", isExternal = true),
            PlayerTrack(3, 12, "FLsnow-SC", "chi", isExternal = true),
            PlayerTrack(4, 13, "FLsnow-TC", "chi", isExternal = true),
        )
        tracks.forEachIndexed { selectedIndex, selected ->
            val choices = buildSubtitleTrackChoices(tracks, selected)
            assertEquals(5, choices.size)
            val selectedChoices = choices.filter { it.selected }
            assertEquals(1, selectedChoices.size)
            assertEquals(selected, selectedChoices.single().track)
            assertEquals(selectedIndex, choices.indexOfFirst { it.selected })
            assertFalse(choices.last().selected)
        }
        // Closed subtitles: only the trailing off row is checked.
        val offChoices = buildSubtitleTrackChoices(tracks, null)
        assertEquals(1, offChoices.count { it.selected })
        assertTrue(offChoices.last().selected)
        assertTrue(offChoices.dropLast(1).none { it.selected })
        // Empty track list still offers the selected off row.
        val emptyChoices = buildSubtitleTrackChoices(emptyList(), null)
        assertEquals(listOf("subtitle:off"), emptyChoices.map { it.key })
        assertTrue(emptyChoices.single().selected)
        // Legacy duplicate Emby indexes still never check more than one row.
        val duplicateIndexes = listOf(
            PlayerTrack(0, 10, "A", isExternal = true),
            PlayerTrack(0, 11, "B", isExternal = true),
        )
        val dupChoices = buildSubtitleTrackChoices(duplicateIndexes, duplicateIndexes[1])
        assertEquals(1, dupChoices.count { it.selected })
        assertEquals("subtitle:11:0", dupChoices.first { it.selected }.key)
    }

    @Test
    fun episodeNeighbors_firstLastAndSingleEpisodeAvailability() {
        val episodes = listOf(
            PlayerEpisode("e1", "One"),
            PlayerEpisode("e2", "Two"),
            PlayerEpisode("e3", "Three"),
        )
        assertEquals(EpisodeNeighborAvailability(false, true), episodeNeighborAvailability(episodes, "e1"))
        assertEquals(EpisodeNeighborAvailability(true, true), episodeNeighborAvailability(episodes, "e2"))
        assertEquals(EpisodeNeighborAvailability(true, false), episodeNeighborAvailability(episodes, "e3"))
        val single = listOf(PlayerEpisode("only", "Only"))
        assertEquals(EpisodeNeighborAvailability(false, false), episodeNeighborAvailability(single, "only"))
        assertEquals(EpisodeNeighborAvailability(false, false), episodeNeighborAvailability(emptyList(), "x"))

        val first = PlayerUiState(
            isEpisode = true,
            episodes = episodes,
            currentEpisodeId = "e1",
        )
        val firstMore = buildMoreChoices(first)
        val prev = firstMore.first { it.kind == PlayerMoreKind.PREVIOUS_EPISODE }
        val next = firstMore.first { it.kind == PlayerMoreKind.NEXT_EPISODE }
        assertFalse(prev.enabled)
        assertTrue(next.enabled)

        val lastMore = buildMoreChoices(first.copy(currentEpisodeId = "e3"))
        assertTrue(lastMore.first { it.kind == PlayerMoreKind.PREVIOUS_EPISODE }.enabled)
        assertFalse(lastMore.first { it.kind == PlayerMoreKind.NEXT_EPISODE }.enabled)

        val singleMore = buildMoreChoices(
            first.copy(episodes = single, currentEpisodeId = "only"),
        )
        assertFalse(singleMore.first { it.kind == PlayerMoreKind.PREVIOUS_EPISODE }.enabled)
        assertFalse(singleMore.first { it.kind == PlayerMoreKind.NEXT_EPISODE }.enabled)
    }

    @Test
    fun subtitleBottomPadding_liftsOnlyWhileControlsVisible() {
        assertEquals(
            0.40f,
            com.neko.tv.core.player.EngineConfigMappers.media3SubtitleBottomPadding(
                com.neko.tv.core.settings.SubtitlePositionMode.BOTTOM,
                controlsVisible = true,
            ),
            0.0001f,
        )
        assertEquals(
            0.08f,
            com.neko.tv.core.player.EngineConfigMappers.media3SubtitleBottomPadding(
                com.neko.tv.core.settings.SubtitlePositionMode.BOTTOM,
                controlsVisible = false,
            ),
            0.0001f,
        )
        assertEquals(
            0.80f,
            com.neko.tv.core.player.EngineConfigMappers.media3SubtitleBottomPadding(
                com.neko.tv.core.settings.SubtitlePositionMode.TOP,
                controlsVisible = true,
            ),
            0.0001f,
        )
    }

    @Test
    fun audioChoices_mapEveryTrackAndSelection() {
        val a1 = PlayerTrack(0, 1, "English", "eng")
        val a2 = PlayerTrack(1, 2, "普通话")
        val state = PlayerUiState(audioTracks = listOf(a1, a2), selectedAudioTrack = a1)
        val choices = buildAudioChoices(state)

        assertEquals(2, choices.size)
        assertTrue(choices[0].selected)
        assertEquals("audio:1:0", choices[0].key)
        assertFalse(choices[1].selected)
        assertTrue(choices[1].tags.isEmpty())
    }

    @Test
    fun avChoices_expandedSpeedsAspectsAndResizeModes_withTags() {
        val state = PlayerUiState(playbackSpeed = 1.5f, resizeMode = VideoResizeMode.ZOOM, videoAspect = "4_3")
        val choices = buildAvChoices(state)

        assertEquals(16, choices.size)
        assertEquals(
            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f),
            choices.take(10).map { it.speed },
        )
        assertTrue(choices[5].selected)
        assertTrue(choices.take(10).all { it.tag == PlayerTrackTag.SPEED })
        assertEquals(listOf("auto", "16_9", "4_3", "original"), choices.drop(10).take(4).map { it.aspect })
        assertTrue(choices[12].selected)
        assertTrue(choices.drop(10).take(4).all { it.tag == PlayerTrackTag.PICTURE })
        assertEquals(VideoResizeMode.FIT, choices[14].resizeMode)
        assertFalse(choices[14].selected)
        assertEquals(VideoResizeMode.ZOOM, choices[15].resizeMode)
        assertTrue(choices[15].selected)
        assertTrue(choices.drop(14).all { it.tag == PlayerTrackTag.PICTURE })
    }

    @Test
    fun moreChoices_includeOnlyRealCapabilities_andReflectInfoState() {
        val base = PlayerUiState(engineType = PlayerEngineType.MPV, isEpisode = false, chapters = emptyList())
        val baseChoices = buildMoreChoices(base)
        assertEquals(
            listOf(
                PlayerMoreKind.INFO,
                PlayerMoreKind.KERNEL,
                PlayerMoreKind.QUALITY,
                PlayerMoreKind.EXIT,
            ),
            baseChoices.map { it.kind },
        )
        assertEquals(PlayerMoreRight.Kernel(PlayerEngineType.MPV), baseChoices[1].right)
        assertTrue(baseChoices.last().danger)

        val versions = listOf(
            com.neko.tv.core.player.PlaybackMediaVersion("v1", "1080p", "mkv", "http://x/v1.mkv"),
            com.neko.tv.core.player.PlaybackMediaVersion("v2", "720p", "mp4", "http://x/v2.mp4"),
        )
        val rich = base.copy(
            isEpisode = true,
            availableVersions = versions,
            currentMediaSourceId = "v1",
            episodes = listOf(
                PlayerEpisode("e1", "One", seasonNumber = 1, episodeNumber = 1),
                PlayerEpisode("e2", "Two", seasonNumber = 1, episodeNumber = 2),
                PlayerEpisode("e3", "Three", seasonNumber = 1, episodeNumber = 3),
            ),
            currentEpisodeId = "e2",
            chapters = listOf(
                com.neko.tv.core.detail.ChapterInfo(0L, "Chapter 1"),
                com.neko.tv.core.detail.ChapterInfo(600_000_000L, "Chapter 2"),
            ),
        )
        val choices = buildMoreChoices(rich)
        assertEquals(
            listOf(
                PlayerMoreKind.INFO,
                PlayerMoreKind.KERNEL,
                PlayerMoreKind.VERSIONS,
                PlayerMoreKind.QUALITY,
                PlayerMoreKind.PREVIOUS_EPISODE,
                PlayerMoreKind.NEXT_EPISODE,
                PlayerMoreKind.EPISODES,
                PlayerMoreKind.CHAPTERS,
                PlayerMoreKind.EXIT,
            ),
            choices.map { it.kind },
        )
        assertEquals(PlayerMoreRight.Version("1080p"), choices[2].right)
        assertEquals(PlayerMoreRight.CurrentEpisode, choices[6].right)
        assertEquals(PlayerMoreRight.ChapterCount(2), choices[7].right)
        assertTrue(choices[4].enabled)
        assertTrue(choices[5].enabled)
        assertEquals(
            PlayerEpisode("e1", "One", seasonNumber = 1, episodeNumber = 1),
            previousEpisodeOf(rich),
        )
        assertEquals(
            PlayerEpisode("e3", "Three", seasonNumber = 1, episodeNumber = 3),
            nextEpisodeChoiceOf(rich),
        )
        val shown = moreChoiceWithInfoState(choices, infoOpen = true)
        assertEquals(PlayerMoreRight.InfoVisible(true), shown.first().right)
        assertEquals(PlayerMoreRight.InfoVisible(false), moreChoiceWithInfoState(choices, false).first().right)
    }

    @Test
    fun infoEntries_useOnlyRealData_andOmitUnknownFields() {
        val minimal = PlayerUiState(engineType = PlayerEngineType.MEDIA3, isDirectPlay = null)
        val minimalFields = buildPlayerInfoEntries(minimal).map { it.field }
        assertEquals(
            listOf(
                PlayerInfoField.KERNEL,
                PlayerInfoField.SPEED,
                PlayerInfoField.ASPECT,
                PlayerInfoField.SUBTITLE,
                PlayerInfoField.SURFACE,
                PlayerInfoField.REFRESH,
            ),
            minimalFields,
        )

        val full = minimal.copy(
            isDirectPlay = false,
            playbackSpeed = 1.25f,
            resizeMode = VideoResizeMode.ZOOM,
            selectedAudioTrack = PlayerTrack(0, 1, "English"),
            selectedSubtitleTrack = PlayerTrack(1, 2, "简体中文", "chi", isExternal = true),
            videoFrameRate = 23.976f,
            videoWidth = 1920,
            videoHeight = 1080,
            videoCodec = "avc1",
            audioCodec = "eac3",
            positionMs = 65_000L,
            durationMs = 3_480_000L,
            videoSurfaceType = "texture_view",
            refreshRateMode = "force_60",
        )
        val entries = buildPlayerInfoEntries(full)
        assertEquals(PlayerInfoField.entries, entries.map { it.field })
        assertEquals(PlayerInfoValue.Decode(false), entries.first { it.field == PlayerInfoField.DECODE }.value)
        assertEquals(PlayerInfoValue.Speed(1.25f), entries.first { it.field == PlayerInfoField.SPEED }.value)
        assertEquals(PlayerInfoValue.Resize(VideoResizeMode.ZOOM), entries.first { it.field == PlayerInfoField.ASPECT }.value)
        assertEquals(PlayerInfoValue.FrameRate(23.976f), entries.first { it.field == PlayerInfoField.FPS }.value)
        assertEquals(PlayerInfoValue.Resolution(1920, 1080), entries.first { it.field == PlayerInfoField.RESOLUTION }.value)
        assertEquals(PlayerInfoValue.Codec("avc1"), entries.first { it.field == PlayerInfoField.VIDEO_CODEC }.value)
        assertEquals(PlayerInfoValue.Codec("eac3"), entries.first { it.field == PlayerInfoField.AUDIO_CODEC }.value)
        assertEquals(PlayerInfoValue.Surface("texture_view"), entries.first { it.field == PlayerInfoField.SURFACE }.value)
        assertEquals(PlayerInfoValue.Refresh("force_60"), entries.first { it.field == PlayerInfoField.REFRESH }.value)
    }

    @Test
    fun formattingHelpers_produceRealisticValues() {
        assertEquals("1", formatPlayerSpeedNumber(1.0f))
        assertEquals("0.5", formatPlayerSpeedNumber(0.5f))
        assertEquals("1.25", formatPlayerSpeedNumber(1.25f))
        assertEquals("2", formatPlayerSpeedNumber(2.0f))
        assertEquals("23.976", formatPlayerFrameRate(23.976f))
        assertEquals("60", formatPlayerFrameRate(60f))
    }

    @Test
    fun seekDelta_clampsAndHidesZeroMovement() {
        assertEquals(20_000L, computeSeekTargetMs(10_000L, 10_000L, 0L))
        assertEquals(0L, computeSeekTargetMs(5_000L, -10_000L, 100_000L))
        assertEquals(100_000L, computeSeekTargetMs(95_000L, 10_000L, 100_000L))
        assertEquals(10, computeSeekDeltaSeconds(10_000L, 20_000L))
        assertEquals(-10, computeSeekDeltaSeconds(10_000L, 0L))
        assertNull(computeSeekDeltaSeconds(5_000L, 5_000L))
        assertNull(computeSeekDeltaSeconds(0L, 0L))
    }

    @Test
    fun panelKeys_andInitialSelection_mapAllPanels() {
        val track = PlayerTrack(2, 3, "English", "eng")
        val state = PlayerUiState(
            subtitleTracks = listOf(track),
            selectedSubtitleTrack = track,
            audioTracks = listOf(PlayerTrack(0, 1, "Audio")),
            selectedAudioTrack = PlayerTrack(0, 1, "Audio"),
            playbackSpeed = 0.75f,
            resizeMode = VideoResizeMode.ZOOM,
            isEpisode = true,
            episodes = listOf(
                PlayerEpisode("e1", "One", seasonNumber = 1, episodeNumber = 1),
                PlayerEpisode("e2", "Two", seasonNumber = 1, episodeNumber = 2),
            ),
            currentEpisodeId = "e2",
            chapters = listOf(
                com.neko.tv.core.detail.ChapterInfo(0L, "C1"),
                com.neko.tv.core.detail.ChapterInfo(600_000_000L, "C2"),
            ),
        )
        assertEquals(
            listOf(
                "subtitle:3:2",
                "subtitle:off",
                "sub:delay:minus",
                "sub:delay:plus",
                "sub:size:minus",
                "sub:size:plus",
                "sub:position",
                "sub:style",
                "sub:online",
            ),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.SUBTITLES, state),
        )
        assertEquals("subtitle:3:2", initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.SUBTITLES, state))
        assertEquals(
            listOf("audio:1:0", "audio:volume:down", "audio:volume:up", "audio:mute"),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.AUDIO, state),
        )
        assertEquals("speed:0.75", initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.AV, state))
        assertEquals(
            listOf("av:zoom:minus", "av:zoom:plus"),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.AV, state).takeLast(2),
        )
        assertEquals(18, playerPanelKeys(com.neko.tv.core.player.PlayerMenu.AV, state).size)
        assertEquals("more:info", initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.MORE, state))
        assertEquals(
            listOf("episode:e1", "episode:e2"),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.EPISODES, state),
        )
        assertEquals("episode:e2", initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.EPISODES, state))
        assertEquals(
            listOf("chapter:0", "chapter:600000000"),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.CHAPTERS, state),
        )
        assertEquals("chapter:0", initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.CHAPTERS, state))
        assertTrue(playerPanelKeys(com.neko.tv.core.player.PlayerMenu.NONE, state).isEmpty())
        val withVersion = state.copy(
            availableVersions = listOf(
                com.neko.tv.core.player.PlaybackMediaVersion("v1", "1080p", "mkv", "http://x/v1.mkv"),
                com.neko.tv.core.player.PlaybackMediaVersion("v2", "720p", "mp4", "http://x/v2.mp4"),
            ),
            currentMediaSourceId = "v2",
        )
        assertEquals(
            listOf("version:v1", "version:v2"),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.VERSIONS, withVersion),
        )
        assertEquals(
            "version:v2",
            initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.VERSIONS, withVersion),
        )
        assertEquals(
            listOf(
                "quality:hwdec",
                "quality:resolution",
                "quality:buffer",
                "quality:channels",
                "quality:passthrough",
                "quality:night",
            ),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.QUALITY, state),
        )
        val mpv = state.copy(engineType = PlayerEngineType.MPV)
        assertTrue("sub:ass" in playerPanelKeys(com.neko.tv.core.player.PlayerMenu.SUBTITLES, mpv))
        assertTrue("audio:delay:minus" in playerPanelKeys(com.neko.tv.core.player.PlayerMenu.AUDIO, mpv))
        assertTrue("quality:tonemap" in playerPanelKeys(com.neko.tv.core.player.PlayerMenu.QUALITY, mpv))
        assertFalse("quality:resolution" in playerPanelKeys(com.neko.tv.core.player.PlayerMenu.QUALITY, mpv))
    }

    @Test
    fun subtitleParts_deriveSeasonEpisodeAndSeriesFallback() {
        assertNull(playerSubtitleParts(PlayerUiState(title = "Movie")))
        val episode = playerSubtitleParts(
            PlayerUiState(
                title = "雾中渡口",
                isEpisode = true,
                seriesName = "长夜行",
                seasonNumber = 2,
                episodeNumber = 7,
            ),
        )
        assertEquals(2, episode!!.seasonNumber)
        assertEquals(7, episode.episodeNumber)
        assertEquals("雾中渡口", episode.episodeName)
        assertEquals("长夜行", episode.seriesName)
    }

    @Test
    fun assOverrideHint_requiresMedia3AssPlanAndNonNoOverride() {
        val base = PlayerUiState(
            engineType = PlayerEngineType.MEDIA3,
            unsupportedSubtitleHint = true,
            assOverride = "force",
        )
        assertTrue(shouldShowAssOverrideHint(base))
        assertTrue(shouldShowAssOverrideHint(base.copy(assOverride = "scale")))
        assertFalse(shouldShowAssOverrideHint(base.copy(assOverride = "no")))
        assertFalse(shouldShowAssOverrideHint(base.copy(assOverride = "unknown")))
        // Media3 with only srt/vtt (no ass/ssa in plan) must not show the ASS override hint,
        // even if an external SRT track is selected.
        assertFalse(
            shouldShowAssOverrideHint(
                base.copy(
                    unsupportedSubtitleHint = false,
                    selectedSubtitleTrack = PlayerTrack(1, 2, "English", "eng", isExternal = true),
                ),
            ),
        )
        // mpv renders ASS/SSA itself; the override hint is Media3-only.
        assertFalse(shouldShowAssOverrideHint(base.copy(engineType = PlayerEngineType.MPV)))
        // Both hint flags can be true simultaneously (unsupported + override hint); no merging.
        assertTrue(base.unsupportedSubtitleHint && shouldShowAssOverrideHint(base))
    }

    @Test
    fun currentEpisodeRightLabel_prefersEpisodeBadgeThenTitle() {
        val episodes = listOf(
            PlayerEpisode("e1", "第一集", seasonNumber = 2, episodeNumber = 6),
            PlayerEpisode("e2", "雾中渡口", seasonNumber = 2, episodeNumber = 7),
        )
        val state = PlayerUiState(
            title = "雾中渡口",
            episodes = episodes,
            currentEpisodeId = "e2",
        )
        assertEquals("S2 E7 · 雾中渡口", currentEpisodeRightLabel(state))
        assertEquals("单集标题", currentEpisodeRightLabel(PlayerUiState(title = "单集标题")))
    }
}
