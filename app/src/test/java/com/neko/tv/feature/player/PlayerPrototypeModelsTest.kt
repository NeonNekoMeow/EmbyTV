package com.neko.tv.feature.player

import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.VideoDynamicRange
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
        assertEquals(PlayerEpisode("e2", "Two"), nextEpisodeChoiceOf(first))
        assertNull(previousEpisodeOf(first))

        val last = first.copy(currentEpisodeId = "e3")
        assertEquals(PlayerEpisode("e2", "Two"), previousEpisodeOf(last))
        assertNull(nextEpisodeChoiceOf(last))

        val singleState = first.copy(episodes = single, currentEpisodeId = "only")
        assertNull(previousEpisodeOf(singleState))
        assertNull(nextEpisodeChoiceOf(singleState))
    }

    @Test
    fun dockControls_episodePlacesPrevAndNextAroundPlay_andMovieKeepsFive() {
        assertEquals(
            listOf(
                PlayerDockControl.PREVIOUS_EPISODE,
                PlayerDockControl.PLAY_PAUSE,
                PlayerDockControl.NEXT_EPISODE,
                PlayerDockControl.SUBTITLES,
                PlayerDockControl.AUDIO,
                PlayerDockControl.AV,
                PlayerDockControl.MORE,
            ),
            playerDockControls(isEpisode = true),
        )
        assertEquals(
            listOf(
                PlayerDockControl.PLAY_PAUSE,
                PlayerDockControl.SUBTITLES,
                PlayerDockControl.AUDIO,
                PlayerDockControl.AV,
                PlayerDockControl.MORE,
            ),
            playerDockControls(isEpisode = false),
        )
        val controls = PlayerFocusPosition(PlayerFocusArea.CONTROLS, 0)
        val lastEpisodeControl = movePlayerFocus(
            PlayerFocusPosition(PlayerFocusArea.CONTROLS, 6),
            PlayerDirection.RIGHT,
            controlCount = playerDockControls(isEpisode = true).size,
        )
        assertEquals(PlayerFocusPosition(PlayerFocusArea.CONTROLS, 6), lastEpisodeControl)
        assertEquals(
            PlayerFocusPosition(PlayerFocusArea.CONTROLS, 1),
            movePlayerFocus(
                controls,
                PlayerDirection.RIGHT,
                controlCount = playerDockControls(isEpisode = true).size,
            ),
        )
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
                PlayerMoreKind.DANMAKU,
                PlayerMoreKind.QUALITY,
                PlayerMoreKind.EXIT,
            ),
            baseChoices.map { it.kind },
        )
        assertEquals(PlayerMoreRight.Kernel(PlayerEngineType.MPV), baseChoices[1].right)
        assertEquals(
            PlayerMoreRight.Danmaku(enabled = false, count = 0),
            baseChoices[2].right,
        )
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
                PlayerMoreKind.DANMAKU,
                PlayerMoreKind.VERSIONS,
                PlayerMoreKind.QUALITY,
                PlayerMoreKind.EPISODES,
                PlayerMoreKind.CHAPTERS,
                PlayerMoreKind.EXIT,
            ),
            choices.map { it.kind },
        )
        assertEquals(PlayerMoreRight.Version("1080p"), choices[3].right)
        assertEquals(PlayerMoreRight.CurrentEpisode, choices[5].right)
        assertEquals(PlayerMoreRight.ChapterCount(2), choices[6].right)
        assertTrue(choices.all { it.enabled })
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
                PlayerInfoField.PASSTHROUGH,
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
            videoDynamicRange = "HDR10",
            audioChannels = 6,
            sourceAudioProfile = "Dolby Digital Plus with Dolby Atmos",
            sourceIsDolbyAtmos = true,
            passthroughEnabled = true,
            videoDecoderName = "c2.android.avc.decoder",
            audioDecoderName = "c2.android.eac3.decoder",
            videoBitrateBps = 12_500_000L,
            audioBitrateBps = 640_000L,
            droppedVideoFrames = 3,
        )
        val entries = buildPlayerInfoEntries(full)
        assertEquals(PlayerInfoField.entries, entries.map { it.field })
        assertEquals(
            PlayerInfoValue.DynamicRange(VideoDynamicRange.HDR10, fromSource = false),
            entries.first { it.field == PlayerInfoField.DYNAMIC_RANGE }.value,
        )
        assertEquals(
            PlayerInfoValue.AudioProfile("Dolby Digital Plus with Dolby Atmos", isAtmos = true),
            entries.first { it.field == PlayerInfoField.AUDIO_PROFILE }.value,
        )
        assertEquals(PlayerInfoValue.Channels(6), entries.first { it.field == PlayerInfoField.AUDIO_CHANNELS }.value)
        assertEquals(PlayerInfoValue.Passthrough(true), entries.first { it.field == PlayerInfoField.PASSTHROUGH }.value)
        assertEquals(PlayerInfoValue.Decode(false), entries.first { it.field == PlayerInfoField.DECODE }.value)
        assertEquals(PlayerInfoValue.Speed(1.25f), entries.first { it.field == PlayerInfoField.SPEED }.value)
        assertEquals(PlayerInfoValue.Resize(VideoResizeMode.ZOOM), entries.first { it.field == PlayerInfoField.ASPECT }.value)
        assertEquals(PlayerInfoValue.FrameRate(23.976f), entries.first { it.field == PlayerInfoField.FPS }.value)
        assertEquals(PlayerInfoValue.Resolution(1920, 1080), entries.first { it.field == PlayerInfoField.RESOLUTION }.value)
        assertEquals(PlayerInfoValue.Codec("avc1"), entries.first { it.field == PlayerInfoField.VIDEO_CODEC }.value)
        assertEquals(PlayerInfoValue.Codec("eac3"), entries.first { it.field == PlayerInfoField.AUDIO_CODEC }.value)
        assertEquals(PlayerInfoValue.Surface("texture_view"), entries.first { it.field == PlayerInfoField.SURFACE }.value)
        assertEquals(PlayerInfoValue.Refresh("force_60"), entries.first { it.field == PlayerInfoField.REFRESH }.value)
        assertEquals(
            PlayerInfoValue.Decoder("c2.android.avc.decoder"),
            entries.first { it.field == PlayerInfoField.VIDEO_DECODER }.value,
        )
        assertEquals(
            PlayerInfoValue.Decoder("c2.android.eac3.decoder"),
            entries.first { it.field == PlayerInfoField.AUDIO_DECODER }.value,
        )
        assertEquals(
            PlayerInfoValue.Bitrate(12_500_000L),
            entries.first { it.field == PlayerInfoField.VIDEO_BITRATE }.value,
        )
        assertEquals(
            PlayerInfoValue.Bitrate(640_000L),
            entries.first { it.field == PlayerInfoField.AUDIO_BITRATE }.value,
        )
        assertEquals(
            PlayerInfoValue.DroppedFrames(3),
            entries.first { it.field == PlayerInfoField.DROPPED_FRAMES }.value,
        )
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
                PLAYER_SUBTITLE_SELECT_KEY,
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
        assertEquals(PLAYER_SUBTITLE_SELECT_KEY, initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.SUBTITLES, state))
        assertEquals(
            listOf(PLAYER_AUDIO_SELECT_KEY, "audio:volume:down", "audio:volume:up", "audio:mute"),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.AUDIO, state),
        )
        assertEquals(PLAYER_AUDIO_SELECT_KEY, initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.AUDIO, state))
        assertEquals(
            PLAYER_AV_SPEED_SELECT_KEY,
            initialPlayerPanelKey(com.neko.tv.core.player.PlayerMenu.AV, state),
        )
        assertEquals(
            listOf(
                PLAYER_AV_SPEED_SELECT_KEY,
                PLAYER_AV_ASPECT_SELECT_KEY,
                "resize:FIT",
                "resize:ZOOM",
                "av:zoom:minus",
                "av:zoom:plus",
            ),
            playerPanelKeys(com.neko.tv.core.player.PlayerMenu.AV, state),
        )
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
    fun dolbyVisionHint_onlyForMedia3WhenSourceIsDvAndEngineHasNotReportedDv() {
        val dvSource = PlayerUiState(
            engineType = PlayerEngineType.MEDIA3,
            sourceIsDolbyVision = true,
            sourceVideoRangeType = "DOVIWithHDR10",
        )
        assertTrue(shouldShowDolbyVisionHint(dvSource))
        assertFalse(
            shouldShowDolbyVisionHint(
                dvSource.copy(videoDynamicRange = VideoDynamicRange.DOLBY_VISION.name),
            ),
        )
        assertFalse(shouldShowDolbyVisionHint(dvSource.copy(engineType = PlayerEngineType.MPV)))
        assertFalse(shouldShowDolbyVisionHint(dvSource.copy(sourceIsDolbyVision = false)))
    }

    @Test
    fun infoDynamicRange_fallsBackToSourceMetadataLabeledAsSource() {
        val state = PlayerUiState(
            engineType = PlayerEngineType.MEDIA3,
            sourceIsDolbyVision = true,
            sourceVideoRangeType = "DOVIWithHDR10",
        )
        val entry = buildPlayerInfoEntries(state).first { it.field == PlayerInfoField.DYNAMIC_RANGE }
        assertEquals(
            PlayerInfoValue.DynamicRange(VideoDynamicRange.DOLBY_VISION, fromSource = true),
            entry.value,
        )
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

    @Test
    fun subtitleAndAudioSelectOptions_feedTheDropdownOnly() {
        val s1 = PlayerTrack(1, 3, "简体中文", "zh", isExternal = true)
        val s2 = PlayerTrack(2, 3, "English", "eng", isForced = true)
        val a1 = PlayerTrack(0, 1, "普通话", "zh")
        val a2 = PlayerTrack(1, 1, "English", "eng")
        val state = PlayerUiState(
            subtitleTracks = listOf(s1, s2),
            selectedSubtitleTrack = s2,
            audioTracks = listOf(a1, a2),
            selectedAudioTrack = a2,
        )

        val subtitleOptions = subtitleSelectOptions(state)
        assertEquals(listOf("subtitle:3:1", "subtitle:3:2"), subtitleOptions.map { it.key })
        assertFalse(subtitleOptions.any { it.track == null })
        assertTrue(subtitleOptions[1].selected)
        assertEquals(listOf(PlayerTrackTag.EXTERNAL), subtitleOptions[0].tags)
        assertEquals(listOf(PlayerTrackTag.FORCED), subtitleOptions[1].tags)
        // The panel list keeps the trailing "off" row for the non-dropdown panel row.
        assertEquals(3, buildSubtitleChoices(state).size)
        assertEquals("subtitle:off", buildSubtitleChoices(state).last().key)
        assertEquals(s2, subtitleSelectValue(state))
        assertNull(subtitleSelectValue(state.copy(selectedSubtitleTrack = null)))

        val audioOptions = audioSelectOptions(state)
        assertEquals(buildAudioChoices(state), audioOptions)
        assertEquals(a2, audioSelectValue(state))
    }

    @Test
    fun avSelectOptions_feedSpeedAndAspectDropdowns() {
        val state = PlayerUiState(playbackSpeed = 1.5f, videoAspect = "4_3")
        val speedOptions = avSpeedSelectOptions(state)
        assertEquals(
            PlayerViewModel.PLAYBACK_SPEEDS.map { "speed:$it" },
            speedOptions.map { it.key },
        )
        assertTrue(speedOptions.all { it.track == null })
        assertTrue(speedOptions.all { it.avChoice?.speed != null })
        assertTrue(speedOptions[5].selected)
        assertEquals(listOf(PlayerTrackTag.SPEED), speedOptions[5].tags)

        val aspectOptions = avAspectSelectOptions(state)
        assertEquals(
            listOf("aspect:auto", "aspect:16_9", "aspect:4_3", "aspect:original"),
            aspectOptions.map { it.key },
        )
        assertTrue(aspectOptions.all { it.avChoice?.aspect != null })
        assertTrue(aspectOptions[2].selected)
        assertEquals(listOf(PlayerTrackTag.PICTURE), aspectOptions[2].tags)
        assertEquals(2, initialSelectOptionIndex(aspectOptions, null))
    }

    @Test
    fun audioChoices_matchExactEngineAndEmbyIndex() {
        val a1 = PlayerTrack(1, 0, "普通话", "zh")
        val a2 = PlayerTrack(1, 1, "English", "eng")
        val state = PlayerUiState(
            audioTracks = listOf(a1, a2),
            selectedAudioTrack = PlayerTrack(1, 1, "English", "eng"),
        )
        val choices = buildAudioChoices(state)
        assertEquals(listOf("audio:0:1", "audio:1:1"), choices.map { it.key })
        assertFalse(choices[0].selected)
        assertTrue(choices[1].selected)
    }

    @Test
    fun initialSelectOptionIndex_prefersSelectedKeyThenSelectedThenFirst() {
        val track = PlayerTrack(2, 3, "English", "eng")
        val options = subtitleSelectOptions(
            PlayerUiState(subtitleTracks = listOf(track), selectedSubtitleTrack = track),
        )
        assertEquals(0, initialSelectOptionIndex(options, "subtitle:3:2"))
        assertEquals(0, initialSelectOptionIndex(options, "missing"))
        assertEquals(0, initialSelectOptionIndex(emptyList(), "subtitle:3:2"))
        val second = PlayerTrack(4, 3, "日本語", "jpn")
        val multi = subtitleSelectOptions(
            PlayerUiState(subtitleTracks = listOf(track, second), selectedSubtitleTrack = second),
        )
        assertEquals(1, initialSelectOptionIndex(multi, null))
        assertEquals(1, initialSelectOptionIndex(multi, "subtitle:3:4"))
        assertEquals(0, initialSelectOptionIndex(multi, "subtitle:3:2"))
        assertEquals(1, initialSelectOptionIndex(multi, "missing"))
    }

    @Test
    fun moveSelectIndexByDirection_clampsAndIgnoresHorizontal() {
        assertEquals(0, moveSelectIndexByDirection(0, PlayerDirection.UP, 3))
        assertEquals(2, moveSelectIndexByDirection(2, PlayerDirection.DOWN, 3))
        assertEquals(2, moveSelectIndexByDirection(1, PlayerDirection.DOWN, 3))
        assertEquals(0, moveSelectIndexByDirection(1, PlayerDirection.UP, 3))
        assertEquals(1, moveSelectIndexByDirection(1, PlayerDirection.LEFT, 3))
        assertEquals(1, moveSelectIndexByDirection(1, PlayerDirection.RIGHT, 3))
        assertEquals(0, moveSelectIndexByDirection(2, PlayerDirection.DOWN, 0))
        assertEquals(1, moveSelectIndexByDirection(9, PlayerDirection.UP, 3))
    }

    @Test
    fun selectOptionMetrics_followTagHeight() {
        assertEquals(88f, selectOptionHeight(hasDescription = false), 0.0001f)
        assertEquals(112f, selectOptionHeight(hasDescription = true), 0.0001f)
        val plain = PlayerTrackChoice("subtitle:0:1", PlayerTrack(1, 0, "A"), selected = true, tags = emptyList())
        val tagged = PlayerTrackChoice("subtitle:0:2", PlayerTrack(2, 0, "B"), selected = false, tags = listOf(PlayerTrackTag.EXTERNAL))
        assertEquals(88f, selectOptionHeight(plain), 0.0001f)
        assertEquals(112f, selectOptionHeight(tagged), 0.0001f)
        val options = listOf(plain, tagged, tagged)
        assertEquals(312f, selectContentHeight(options), 0.0001f)
        assertEquals(0f, selectOptionTop(options, 0), 0.0001f)
        assertEquals(88f, selectOptionTop(options, 1), 0.0001f)
        assertEquals(200f, selectOptionTop(options, 2), 0.0001f)
        assertEquals(0f, selectOptionTop(options, -1), 0.0001f)
        assertEquals(112f, selectOptionHeightAt(options, 1), 0.0001f)
        assertEquals(0f, selectOptionHeightAt(options, 3), 0.0001f)
        assertEquals(PlayerSelectLayout.EMPTY_CONTENT_HEIGHT, selectDropdownContentHeight(emptyList()), 0.0001f)
        assertEquals(312f, selectDropdownContentHeight(options), 0.0001f)
    }

    @Test
    fun dropdownGeometry_opensBelowAlignedToTriggerAndHonoursMaxHeight() {
        val anchor = SelectAnchor(left = 1180f, top = 200f, width = 680f, height = 96f)
        val fits = computeSelectDropdownGeometry(anchor, contentHeight = 312f)
        assertFalse(fits.opensUp)
        assertEquals(1180f, fits.left, 0.0001f)
        assertEquals(308f, fits.top, 0.0001f)
        assertEquals(680f, fits.width, 0.0001f)
        assertEquals(336f, fits.height, 0.0001f)
        assertEquals(312f, fits.viewportHeight, 0.0001f)

        val tall = computeSelectDropdownGeometry(anchor, contentHeight = 800f)
        assertFalse(tall.opensUp)
        assertEquals(PlayerSelectLayout.MAX_HEIGHT, tall.height, 0.0001f)
        assertEquals(PlayerSelectLayout.MAX_HEIGHT - 24f, tall.viewportHeight, 0.0001f)
        assertEquals(308f, tall.top, 0.0001f)

        val tiny = computeSelectDropdownGeometry(anchor, contentHeight = 0f)
        assertEquals(PlayerSelectLayout.EMPTY_CONTENT_HEIGHT, selectDropdownContentHeight(emptyList()), 0.0001f)
        assertEquals(24f, tiny.height, 0.0001f)
        assertEquals(0f, tiny.viewportHeight, 0.0001f)
    }

    @Test
    fun dropdownGeometry_flipsAboveAndFallsBackToTheLargerSide() {
        val low = SelectAnchor(left = 1180f, top = 700f, width = 680f, height = 96f)
        val flipped = computeSelectDropdownGeometry(low, contentHeight = 312f)
        assertTrue(flipped.opensUp)
        assertEquals(352f, flipped.top, 0.0001f)
        assertEquals(336f, flipped.height, 0.0001f)
        assertEquals(312f, flipped.viewportHeight, 0.0001f)

        val hugeUp = computeSelectDropdownGeometry(low, contentHeight = 800f)
        assertTrue(hugeUp.opensUp)
        assertEquals(PlayerSelectLayout.MAX_HEIGHT, hugeUp.height, 0.0001f)
        assertEquals(700f - 12f - 560f, hugeUp.top, 0.0001f)

        // Neither side fits: pick the larger side (below: 556, above: 292) and scroll inside.
        val middle = SelectAnchor(left = 1180f, top = 360f, width = 680f, height = 96f)
        val downSide = computeSelectDropdownGeometry(middle, contentHeight = 800f)
        assertFalse(downSide.opensUp)
        assertEquals(556f, downSide.height, 0.0001f)
        assertEquals(556f - 24f, downSide.viewportHeight, 0.0001f)
        assertEquals(468f, downSide.top, 0.0001f)

        // Neither side fits: pick the larger side (above: 532, below: 316) and scroll inside.
        val upper = SelectAnchor(left = 1180f, top = 600f, width = 680f, height = 96f)
        val upSide = computeSelectDropdownGeometry(upper, contentHeight = 800f)
        assertTrue(upSide.opensUp)
        assertEquals(532f, upSide.height, 0.0001f)
        assertEquals(532f - 24f, upSide.viewportHeight, 0.0001f)
        assertEquals(56f, upSide.top, 0.0001f)
    }

    @Test
    fun selectScroll_keepsFocusVisibleWithPaddingAndFadesOnlyHiddenEdges() {
        val top = computeSelectScroll(
            focusTop = 0f,
            focusHeight = 88f,
            currentShift = 0f,
            viewportHeight = 400f,
            contentHeight = 1000f,
        )
        assertEquals(0f, top.shift, 0.0001f)
        assertEquals(600f, top.maxShift, 0.0001f)
        assertFalse(top.fadeTop)
        assertTrue(top.fadeBottom)

        val middle = computeSelectScroll(
            focusTop = 400f,
            focusHeight = 112f,
            currentShift = 0f,
            viewportHeight = 400f,
            contentHeight = 1000f,
        )
        // 400 + 112 + 24 - 400 = 136
        assertEquals(136f, middle.shift, 0.0001f)
        assertTrue(middle.fadeTop)
        assertTrue(middle.fadeBottom)

        val second = computeSelectScroll(
            focusTop = 500f,
            focusHeight = 88f,
            currentShift = 136f,
            viewportHeight = 400f,
            contentHeight = 1000f,
        )
        assertEquals(212f, second.shift, 0.0001f)

        val movedUp = computeSelectScroll(
            focusTop = 100f,
            focusHeight = 88f,
            currentShift = 212f,
            viewportHeight = 400f,
            contentHeight = 1000f,
        )
        assertEquals(76f, movedUp.shift, 0.0001f)

        val bottom = computeSelectScroll(
            focusTop = 900f,
            focusHeight = 88f,
            currentShift = 0f,
            viewportHeight = 400f,
            contentHeight = 1000f,
        )
        assertEquals(600f, bottom.shift, 0.0001f)
        assertTrue(bottom.fadeTop)
        assertFalse(bottom.fadeBottom)

        val noScroll = computeSelectScroll(
            focusTop = 80f,
            focusHeight = 88f,
            currentShift = 0f,
            viewportHeight = 312f,
            contentHeight = 312f,
        )
        assertEquals(0f, noScroll.shift, 0.0001f)
        assertEquals(0f, noScroll.maxShift, 0.0001f)
        assertFalse(noScroll.fadeTop)
        assertFalse(noScroll.fadeBottom)

        val zero = computeSelectScroll(
            focusTop = 100f,
            focusHeight = 88f,
            currentShift = 40f,
            viewportHeight = 0f,
            contentHeight = 312f,
        )
        assertEquals(0f, zero.shift, 0.0001f)
        assertFalse(zero.fadeTop)
        assertFalse(zero.fadeBottom)
    }
}
