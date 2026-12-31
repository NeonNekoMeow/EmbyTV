package com.neko.tv.feature.detail

import com.neko.tv.core.detail.AudioSpec
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailUserData
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.detail.MediaSourceInfo
import com.neko.tv.core.detail.PersonCredit
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.detail.VideoSpec
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.tmdb.TmdbCastMember
import com.neko.tv.core.tmdb.TmdbEpisode
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.tmdb.TmdbSeason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPrototypeModelsTest {

    private fun seriesItem(
        played: Boolean = false,
        pct: Double? = null,
        positionTicks: Long = 0L,
        favorite: Boolean = false,
    ) = DetailItem(
        id = "series-1",
        name = "长夜行",
        type = "Series",
        overview = "简介",
        genres = listOf("悬疑", "科幻"),
        communityRating = 8.6,
        criticRating = 94.0,
        runTimeTicks = 0L,
        productionYear = 2024,
        officialRating = "16+",
        userData = DetailUserData(played = played, playedPercentage = pct, playbackPositionTicks = positionTicks, isFavorite = favorite),
    )

    private fun episode(
        number: Int,
        title: String = "第 $number 集",
        played: Boolean = false,
        pct: Double? = null,
        positionTicks: Long = 0L,
        runtimeTicks: Long = 600_000_000L * 50,
    ) = EpisodeInfo(
        id = "ep-$number",
        name = title,
        overview = "emby overview",
        seasonNumber = 1,
        episodeNumber = number,
        runTimeTicks = runtimeTicks,
        imageTag = "tag-$number",
        userData = DetailUserData(played = played, playedPercentage = pct, playbackPositionTicks = positionTicks),
        sizeBytes = 8_000_000_000L,
        mediaSourceId = "src-$number",
    )

    @Test
    fun focusAreas_followSeriesAndMovieOrder() {
        assertEquals(
            listOf(
                DetailFocusArea.TOP,
                DetailFocusArea.ACTIONS,
                DetailFocusArea.SEASON,
                DetailFocusArea.EPISODES,
                DetailFocusArea.CAST,
                DetailFocusArea.INFO,
            ),
            detailFocusAreas(isSeries = true, hasEpisodes = true, hasVersions = false, hasCast = true, hasInfo = true),
        )
        assertEquals(
            listOf(
                DetailFocusArea.TOP,
                DetailFocusArea.ACTIONS,
                DetailFocusArea.VERSIONS,
                DetailFocusArea.INFO,
            ),
            detailFocusAreas(isSeries = false, hasEpisodes = false, hasVersions = true, hasCast = false, hasInfo = true),
        )
    }

    @Test
    fun focusMovement_doesNotWrapAndRestoresTopActionIndices() {
        val areas = detailFocusAreas(true, true, false, true, true)
        val counts = mapOf(DetailFocusArea.EPISODES to 10, DetailFocusArea.CAST to 8)
        // Up at TOP clamps.
        assertEquals(
            DetailFocusPosition(DetailFocusArea.TOP, 0),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.TOP, 0), DetailDirection.UP, areas, counts, 0, 0),
        )
        // Left at first item clamps; right at last clamps.
        assertEquals(
            DetailFocusPosition(DetailFocusArea.TOP, 0),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.TOP, 0), DetailDirection.LEFT, areas, counts, 0, 0),
        )
        assertEquals(
            DetailFocusPosition(DetailFocusArea.TOP, 3),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.TOP, 3), DetailDirection.RIGHT, areas, counts, 3, 0),
        )
        // Down restores last action index; up restores last top index.
        assertEquals(
            DetailFocusPosition(DetailFocusArea.ACTIONS, 1),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.TOP, 2), DetailDirection.DOWN, areas, counts, 2, 1),
        )
        assertEquals(
            DetailFocusPosition(DetailFocusArea.TOP, 2),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.ACTIONS, 0), DetailDirection.UP, areas, counts, 2, 1),
        )
        // Down from ACTIONS enters season 0; down from season enters episode row same index (clamped).
        assertEquals(
            DetailFocusPosition(DetailFocusArea.SEASON, 0),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.ACTIONS, 1), DetailDirection.DOWN, areas, counts, 0, 1),
        )
        assertEquals(
            DetailFocusPosition(DetailFocusArea.EPISODES, 0),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.SEASON, 0), DetailDirection.DOWN, areas, counts, 0, 0),
        )
        // Horizontal movement inside episodes moves linearly and clamps without wrapping.
        assertEquals(
            DetailFocusPosition(DetailFocusArea.EPISODES, 5),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.EPISODES, 4), DetailDirection.RIGHT, areas, counts, 0, 0),
        )
        assertEquals(
            DetailFocusPosition(DetailFocusArea.EPISODES, 9),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.EPISODES, 9), DetailDirection.RIGHT, areas, counts, 0, 0),
        )
        assertEquals(
            DetailFocusPosition(DetailFocusArea.EPISODES, 0),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.EPISODES, 0), DetailDirection.LEFT, areas, counts, 0, 0),
        )
        // Down at last area clamps.
        assertEquals(
            DetailFocusPosition(DetailFocusArea.INFO, 0),
            moveDetailFocus(DetailFocusPosition(DetailFocusArea.INFO, 0), DetailDirection.DOWN, areas, counts, 0, 0),
        )
    }

    @Test
    fun rowShift_keepsFocusPaddingAndClampsLastCard() {
        val spec = EpisodeRowScrollSpec
        // First card at index 0: no shift, no left fade.
        assertEquals(0f, updateRowShiftPx(0f, 0, 10, spec), 0.001f)
        // Focusing index 3 (cardLeft 1332): right edge = 1332+420+56=1808 <= 1824 -> no shift.
        assertEquals(0f, updateRowShiftPx(0f, 3, 10, spec), 0.001f)
        // Focusing index 4 (cardLeft 1776) requires shift so card right + 56 <= shift + 1824.
        val shifted = updateRowShiftPx(0f, 4, 10, spec)
        val cardLeft = 4 * (420f + 24f)
        assertEquals(cardLeft + 420f + 56f - 1824f, shifted, 0.01f)
        assertTrue(shifted > 0f)
        // Last card 9: maxShift = total - (view - focusPad), so its right side keeps 56px.
        val lastShift = updateRowShiftPx(shifted, 9, 10, spec)
        val total = 10 * 420f + 9 * 24f
        val maxShift = total - (1824f - 56f)
        assertEquals(maxShift, lastShift, 0.01f)
        // Moving back to index 0 shifts back to 0 (never negative).
        assertEquals(0f, updateRowShiftPx(lastShift, 0, 10, spec), 0.01f)
        // Few items never require shift.
        assertEquals(0f, updateRowShiftPx(0f, 1, 2, spec), 0.01f)
    }

    @Test
    fun scrollOffset_putsRowHeadAt168_andClampsBottomWith140Inset() {
        val rows = detailBelowRows(detailBelowRowAreas(isSeries = true, hasCast = true, hasInfo = true))
        val belowHeight = detailBelowHeightPx(rows)
        assertEquals(0f, detailScrollOffsetPx(DetailFocusArea.TOP, rows, belowHeight), 0.001f)
        assertEquals(0f, detailScrollOffsetPx(DetailFocusArea.ACTIONS, rows, belowHeight), 0.001f)
        val epOffset = detailScrollOffsetPx(DetailFocusArea.EPISODES, rows, belowHeight)
        assertEquals(DetailLayoutPx.BELOW_TOP - DetailLayoutPx.DEEP_ROW_TOP, epOffset, 0.001f)
        // SEASON maps to the episodes row like the prototype ROW_OF map.
        assertEquals(epOffset, detailScrollOffsetPx(DetailFocusArea.SEASON, rows, belowHeight), 0.001f)
        val infoRow = rows.first { it.area == DetailFocusArea.INFO }
        val infoOffset = detailScrollOffsetPx(DetailFocusArea.INFO, rows, belowHeight)
        val maxOffset = DetailLayoutPx.BELOW_TOP + belowHeight - DetailLayoutPx.STAGE_HEIGHT + 140f
        assertTrue(infoOffset <= maxOffset + 0.01f)
        // Last row bottom lands exactly 140px above the stage bottom at max scroll.
        val contentBottomAtMax = DetailLayoutPx.BELOW_TOP + (infoRow.topPx + infoRow.heightPx) - maxOffset
        assertEquals(DetailLayoutPx.STAGE_HEIGHT - 140f, contentBottomAtMax, 0.01f)
        // Sparse rows (cast missing) pack upward; scroll clamp still obeys the 140px rule.
        val sparseRows = detailBelowRows(detailBelowRowAreas(isSeries = true, hasCast = false, hasInfo = true))
        assertEquals(listOf(DetailFocusArea.EPISODES, DetailFocusArea.INFO), sparseRows.map { it.area })
        assertEquals(
            sparseRows[0].heightPx + DetailLayoutPx.BLOCK_GAP,
            sparseRows[1].topPx,
            0.01f,
        )
        val sparseHeight = detailBelowHeightPx(sparseRows)
        val sparseInfoOffset = detailScrollOffsetPx(DetailFocusArea.INFO, sparseRows, sparseHeight)
        val sparseMax = DetailLayoutPx.BELOW_TOP + sparseHeight - DetailLayoutPx.STAGE_HEIGHT + 140f
        assertTrue(sparseInfoOffset <= sparseMax + 0.01f)
        assertEquals(
            DetailLayoutPx.STAGE_HEIGHT - 140f,
            DetailLayoutPx.BELOW_TOP + sparseRows.last().let { it.topPx + it.heightPx } - sparseMax,
            0.01f,
        )
        // No rows -> zero height and zero scroll offset.
        assertTrue(detailBelowRows(emptyList()).isEmpty())
        assertEquals(0f, detailBelowHeightPx(emptyList()), 0.001f)
        assertEquals(0f, detailScrollOffsetPx(DetailFocusArea.INFO, emptyList(), 0f), 0.001f)
    }

    @Test
    fun ratings_fixedOrderAndMissingSourcesOmitted() {
        val all = buildRatings(imdb = 8.64, tmdb = 8.2, rottenTomatoes = 94.4, metacritic = 78.0)
        assertEquals(
            listOf(RatingSource.IMDB, RatingSource.TMDB, RatingSource.ROTTEN_TOMATOES, RatingSource.METACRITIC),
            all.map { it.source },
        )
        assertEquals("8.6", all[0].value)
        assertEquals("/10", all[0].max)
        assertEquals("8.2", all[1].value)
        assertEquals("94%", all[2].value)
        assertEquals("", all[2].max)
        assertEquals("78", all[3].value)
        assertEquals("/100", all[3].max)
        assertTrue(buildRatings(null, null, null, null).isEmpty())
        val partial = buildRatings(null, 7.0, null, 66.2)
        assertEquals(listOf(RatingSource.TMDB, RatingSource.METACRITIC), partial.map { it.source })
    }

    @Test
    fun ratingsMerge_mdblistWins_thenTmdbVoteAverage_thenEmbyFallback() {
        val item = seriesItem().copy(communityRating = 8.9, criticRating = 80.0)
        val tmdb = TmdbMetadata(tmdbRating = 7.5)
        val full = mergeDetailRatings(
            item = item,
            tmdb = tmdb,
            mdblist = MdblistRatings(
                imdb = 8.1,
                tmdb = null,
                rottenTomatoes = 92.0,
                metacritic = 77.0,
            ),
        )
        assertEquals(8.1, full.imdb!!, 0.0001) // MDBList beats Emby community rating
        assertEquals(7.5, full.tmdb!!, 0.0001) // missing MDBList tmdb falls back to TMDB vote_average
        assertEquals(92.0, full.rottenTomatoes!!, 0.0001)
        assertEquals(77.0, full.metacritic!!, 0.0001)

        // Hero ratings use the same merged data and fixed order/format.
        val hero = buildDetailHeroData(item, tmdb, 1, true, MdblistRatings(8.1, null, 92.0, 77.0))
        assertEquals(
            listOf(
                RatingSource.IMDB,
                RatingSource.TMDB,
                RatingSource.ROTTEN_TOMATOES,
                RatingSource.METACRITIC,
            ),
            hero.ratings.map { it.source },
        )
        assertEquals("8.1", hero.ratings[0].value)
        assertEquals("7.5", hero.ratings[1].value)
        assertEquals("92%", hero.ratings[2].value)
        assertEquals("77", hero.ratings[3].value)
        assertEquals("/100", hero.ratings[3].max)

        // MDBList missing (unconfigured/failed): TMDB + Emby fallbacks still show; meta hidden.
        val fallback = mergeDetailRatings(item, tmdb, mdblist = null)
        assertEquals(8.9, fallback.imdb!!, 0.0001)
        assertEquals(7.5, fallback.tmdb!!, 0.0001)
        assertEquals(80.0, fallback.rottenTomatoes!!, 0.0001)
        assertNull(fallback.metacritic)
        val fallbackHero = buildDetailHeroData(item, tmdb, 1, true, null)
        assertEquals(
            listOf(RatingSource.IMDB, RatingSource.TMDB, RatingSource.ROTTEN_TOMATOES),
            fallbackHero.ratings.map { it.source },
        )

        // MDBList configured but source missing -> Emby final fallback; invalid zeros dropped.
        val partial = mergeDetailRatings(
            item,
            tmdb = null,
            mdblist = MdblistRatings(imdb = 0.0, tmdb = null, rottenTomatoes = null, metacritic = null),
        )
        assertEquals(8.9, partial.imdb!!, 0.0001)
        assertNull(partial.tmdb)
        assertEquals(80.0, partial.rottenTomatoes!!, 0.0001)
        assertNull(partial.metacritic)

        // Both TMDB and MDBList unavailable -> only real Emby values remain (no fake placeholders).
        val embyOnly = buildDetailHeroData(item, null, 1, true, null)
        assertEquals(8.9, embyOnly.ratings.first { it.source == RatingSource.IMDB }.value.toDouble(), 0.0001)
        assertEquals("80%", embyOnly.ratings.first { it.source == RatingSource.ROTTEN_TOMATOES }.value)
        assertTrue(embyOnly.ratings.none { it.source == RatingSource.METACRITIC || it.source == RatingSource.TMDB })
    }

    @Test
    fun heroData_prefersTmdbAndHidesMissing() {
        val tmdb = TmdbMetadata(
            tmdbId = 100,
            mediaType = "tv",
            title = "长夜行",
            originalTitle = "The Long Night Walk",
            overview = "TMDB 简介",
            genres = listOf("悬疑", "科幻"),
            runtimeMinutes = 52,
            firstAirDate = "2024-09-13",
            certification = "TV-14",
            countries = listOf("China"),
            languages = listOf("Mandarin"),
            tmdbRating = 8.2,
            cast = listOf(TmdbCastMember("周予安", "灯塔看守人", "/a.jpg")),
            directors = listOf("许知远"),
            writers = listOf("苏白"),
        )
        val hero = buildDetailHeroData(seriesItem(), tmdb, seasonsCount = 2, isSeriesLike = true)
        assertEquals("长夜行", hero.title)
        assertEquals("The Long Night Walk", hero.originalTitle)
        assertEquals("TMDB 简介", hero.overview)
        assertEquals(2024, hero.year)
        assertEquals(2, hero.seasonCount)
        assertEquals(52, hero.runtimeMinutes)
        assertEquals("TV-14", hero.certification)
        assertEquals(listOf("China"), hero.countries)
        assertEquals(listOf("Mandarin"), hero.languages)
        assertEquals(listOf("许知远"), hero.directors)
        assertEquals(listOf("周予安"), hero.castNames)
        // TMDB score + Emby community/critic fallbacks, fixed order, no fabricated Metacritic.
        assertEquals(
            listOf(RatingSource.IMDB, RatingSource.TMDB, RatingSource.ROTTEN_TOMATOES),
            hero.ratings.map { it.source },
        )

        // Without TMDB only real Emby fields survive; missing metadata stays null/empty.
        val fallback = buildDetailHeroData(DetailItem(id = "m", name = "电影", type = "Movie"), null, 0, false)
        assertNull(fallback.originalTitle)
        assertNull(fallback.year)
        assertNull(fallback.certification)
        assertTrue(fallback.countries.isEmpty())
        assertTrue(fallback.languages.isEmpty())
        assertTrue(fallback.ratings.isEmpty())
    }

    private fun mergedEpisode(info: EpisodeInfo): DetailEpisodeUi =
        mergeEpisodes(listOf(info), emptyMap()).single()

    @Test
    fun playButton_stateFollowsWatchedStateAndProgress() {
        val unwatched = buildPlayButtonUi(seriesItem(), true, mergedEpisode(episode(1)), null)
        assertEquals(PlayButtonMode.PLAY, unwatched.mode)
        assertEquals(0f, unwatched.progressFraction, 0.001f)

        val inProgress = buildPlayButtonUi(
            seriesItem(),
            true,
            mergedEpisode(episode(7, pct = 62.0)),
            null,
        )
        assertEquals(PlayButtonMode.CONTINUE, inProgress.mode)
        assertEquals(0.62f, inProgress.progressFraction, 0.001f)
        assertEquals(1, inProgress.episodeSeasonNumber)
        assertEquals(7, inProgress.episodeNumber)

        val viaTicks = buildPlayButtonUi(
            seriesItem(),
            true,
            mergedEpisode(
                episode(4, positionTicks = 300_000_000_000L, runtimeTicks = 600_000_000_000L),
            ),
            null,
        )
        assertEquals(0.5f, viaTicks.progressFraction, 0.001f)

        val played = buildPlayButtonUi(
            seriesItem(played = true, pct = 62.0),
            true,
            mergedEpisode(episode(1, played = true)),
            null,
        )
        assertEquals(PlayButtonMode.REPLAY, played.mode)
        assertEquals(0f, played.progressFraction, 0.001f)

        val movie = DetailItem(
            id = "movie-1",
            name = "电影",
            type = "Movie",
            runTimeTicks = 600_000_000_000L,
            userData = DetailUserData(playbackPositionTicks = 120_000_000_000L),
        )
        val moviePlay = buildPlayButtonUi(
            movie,
            false,
            null,
            MediaSourceInfo(id = "src-1", name = "4K UHD 原盘"),
        )
        assertEquals(PlayButtonMode.CONTINUE, moviePlay.mode)
        assertEquals(0.2f, moviePlay.progressFraction, 0.001f)
        assertEquals("4K UHD 原盘", moviePlay.versionName)
    }

    @Test
    fun defaultEpisodeIndex_picksInProgressElseFirst() {
        val episodes = mergeEpisodes(
            listOf(
                episode(1, played = true),
                episode(2, pct = 0.0),
                episode(3, pct = 62.0),
                episode(4, positionTicks = 1L),
            ),
            emptyMap(),
        )
        assertEquals(2, defaultEpisodeIndex(episodes))
        val none = mergeEpisodes(listOf(episode(1, played = true), episode(2)), emptyMap())
        assertEquals(0, defaultEpisodeIndex(none))
        assertEquals(0, defaultEpisodeIndex(emptyList()))
    }

    @Test
    fun seasonsAndEpisodes_mergeTmdbFieldsOverEmby() {
        val seasons = mergeSeasons(
            listOf(
                SeasonInfo(id = "s1", name = "", seasonNumber = 1, episodeCount = 8),
                SeasonInfo(id = "s2", name = "第 2 季", seasonNumber = 2, episodeCount = 1),
            ),
            listOf(
                TmdbSeason(seasonNumber = 1, name = "第一季", airDate = "2024-09-13", episodeCount = 10),
                TmdbSeason(seasonNumber = 2, name = "第二季", airDate = "2025-01-01", episodeCount = 8),
            ),
        )
        assertEquals(10, seasons[0].episodeCount)
        assertEquals(2024, seasons[0].year)
        assertEquals("第一季", seasons[0].name)
        assertEquals(8, seasons[1].episodeCount)
        assertEquals(18, seasonTotalEpisodes(seasons))

        val episodes = mergeEpisodes(
            listOf(episode(2, title = "Emby title", runtimeTicks = 600_000_000L * 40)),
            mapOf(
                2 to TmdbEpisode(
                    episodeNumber = 2,
                    name = "渡口",
                    overview = "TMDB overview",
                    runtimeMinutes = 49,
                    stillPath = "/still.jpg",
                    airDate = "2024-09-14",
                ),
            ),
        )
        val merged = episodes.single()
        assertEquals("渡口", merged.title)
        assertEquals("TMDB overview", merged.overview)
        assertEquals(600_000_000L * 49, merged.runtimeTicks)
        assertEquals("/still.jpg", merged.stillPath)
        // Emby-sourced real size and play target remain intact.
        assertEquals(8_000_000_000L, merged.sizeBytes)
        assertEquals("src-2", merged.mediaSourceId)
        assertEquals("tag-2", merged.embyImageTag)
    }

    @Test
    fun mediaGroups_includeRealSpecsAndHideMissingRows() {
        val source = MediaSourceInfo(
            id = "src-1",
            name = "4K UHD 原盘",
            container = "mkv",
            sizeBytes = 58_640_000_000L,
            video = VideoSpec(
                width = 3840,
                height = 2160,
                frameRate = 23.976,
                codec = "hevc",
                videoRange = "HDR",
                videoRangeType = "HDR10",
                colorSpace = "bt2020nc",
                colorRange = "Limited",
            ),
            audio = AudioSpec(codec = "truehd", channels = 8, sampleRate = 48_000),
            embeddedSubtitleCount = 2,
            externalSubtitleCount = 1,
        )
        val groups = buildMediaGroups(source, episodeSizeBytes = null, isSeries = false)
        assertEquals(
            listOf(SpecGroup.VIDEO, SpecGroup.QUALITY, SpecGroup.AUDIO, SpecGroup.FILE),
            groups.map { it.group },
        )
        val rows = groups.flatMap { it.rows }.associate { it.label to it.value }
        assertEquals(SpecValue.Text("3840 × 2160"), rows[SpecLabel.RESOLUTION])
        assertEquals(SpecValue.Text("23.976 fps"), rows[SpecLabel.FRAME_RATE])
        assertEquals(SpecValue.Text("HEVC (H.265)"), rows[SpecLabel.VIDEO_CODEC])
        assertEquals(SpecValue.Text("HDR10"), rows[SpecLabel.HDR])
        assertEquals(SpecValue.Text("bt2020nc"), rows[SpecLabel.COLOR_SPACE])
        assertEquals(SpecValue.Text("Limited"), rows[SpecLabel.COLOR_RANGE])
        assertEquals(SpecValue.Text("TrueHD"), rows[SpecLabel.AUDIO_CODEC])
        assertEquals(SpecValue.Text("7.1"), rows[SpecLabel.AUDIO_CHANNELS])
        assertEquals(SpecValue.Text("48000 Hz"), rows[SpecLabel.SAMPLE_RATE])
        assertEquals(SpecValue.Text("54.6 GB"), rows[SpecLabel.SIZE])
        assertEquals(SpecValue.Text("MKV"), rows[SpecLabel.CONTAINER])
        assertEquals(SpecValue.Subtitles(2, 1), rows[SpecLabel.SUBTITLES])

        // Series uses the focused/current episode's real Emby size under "当集大小".
        val seriesGroups = buildMediaGroups(source, episodeSizeBytes = 9_000_000_000L, isSeries = true)
        val seriesRows = seriesGroups.flatMap { it.rows }.associate { it.label to it.value }
        assertEquals(SpecValue.Text("8.4 GB"), seriesRows[SpecLabel.EPISODE_SIZE])
        assertFalse(seriesRows.containsKey(SpecLabel.SIZE))

        // Missing values hide entire rows/groups instead of showing placeholders.
        val empty = buildMediaGroups(MediaSourceInfo(id = "blank"), null, false)
        assertTrue(empty.isEmpty())
        val videoOnly = buildMediaGroups(
            MediaSourceInfo(id = "v", video = VideoSpec(width = 1920, height = 1080, codec = "h264")),
            null,
            false,
        )
        assertEquals(listOf(SpecGroup.VIDEO), videoOnly.map { it.group })
        assertEquals(2, videoOnly.single().rows.size)
    }

    @Test
    fun formatters_coverUnitsCodecsAndCopyText() {
        assertEquals("54.6 GB", formatFileSize(58_640_000_000L))
        assertEquals("512 MB", formatFileSize(512L * 1024L * 1024L))
        assertNull(formatFileSize(0L))
        assertEquals("23.976 fps", formatFrameRate(23.976))
        assertEquals("60 fps", formatFrameRate(60.0))
        assertNull(formatFrameRate(0.0))
        assertEquals("HEVC (H.265)", codecLabel("hevc"))
        assertEquals("H.264", codecLabel("h264"))
        assertEquals("TrueHD", codecLabel("truehd"))
        assertEquals("7.1", channelsLabel(8, "7.1"))
        assertEquals("2.0", channelsLabel(2, "stereo"))
        assertEquals("custom", channelsLabel(null, "custom"))
        assertEquals(DateParts(2024, 9, 13), parseDateParts("2024-09-13"))
        assertEquals(DateParts(2024, 9, null), parseDateParts("2024-09"))
        assertNull(parseDateParts(null))
        assertNull(parseDateParts("bad"))
        assertEquals("https://image.tmdb.org/t/p/w1280/a.jpg", tmdbImageUrl("https://image.tmdb.org/t/p/", "w1280", "/a.jpg"))
        assertNull(tmdbImageUrl(null, "w500", "/a.jpg"))

        val copy = buildDetailCopyText(
            title = "长夜行",
            aboutRows = listOf("导演" to "许知远", "语言" to "汉语普通话"),
            ratings = listOf(DetailCopyRating("IMDb", "8.6/10"), DetailCopyRating("TMDB", "8.2/10")),
            mediaGroups = listOf(
                DetailCopyMediaGroup("视频", listOf("分辨率" to "3840 × 2160", "编码" to "HEVC (H.265)")),
                DetailCopyMediaGroup("文件", listOf("当集大小" to "8.4 GB")),
            ),
            ratingLabel = "评分",
        )
        assertEquals(
            "【长夜行】\n" +
                "导演：许知远\n" +
                "语言：汉语普通话\n" +
                "评分：IMDb 8.6/10　TMDB 8.2/10\n" +
                "\n" +
                "【视频】分辨率：3840 × 2160　编码：HEVC (H.265)\n" +
                "【文件】当集大小：8.4 GB",
            copy,
        )
    }

    @Test
    fun cast_combinesTmdbCastWithDirectorsAndWriters() {
        val tmdb = TmdbMetadata(
            cast = listOf(TmdbCastMember("周予安", "灯塔看守人", "/a.jpg")),
            directors = listOf("许知远"),
            writers = listOf("苏白"),
        )
        val cast = buildCastUi(tmdb, seriesItem())
        assertEquals(listOf("周予安", "许知远", "苏白"), cast.map { it.name })
        assertEquals(CastRoleKind.CHARACTER, cast[0].roleKind)
        assertEquals("灯塔看守人", cast[0].role)
        assertEquals(CastRoleKind.DIRECTOR, cast[1].roleKind)
        assertEquals(CastRoleKind.WRITER, cast[2].roleKind)

        val fallbackItem = DetailItem(
            id = "i",
            name = "n",
            type = "Movie",
            credits = listOf(
                PersonCredit("A", role = "Hero", type = "Actor", id = "p1", imageTag = "t1"),
                PersonCredit("B", type = "Director", id = "p2"),
            ),
        )
        val fallback = buildCastUi(null, fallbackItem)
        assertEquals(listOf("A", "B"), fallback.map { it.name })
        assertEquals(CastRoleKind.CHARACTER, fallback[0].roleKind)
        assertEquals("p1", fallback[0].embyId)
        assertEquals(CastRoleKind.DIRECTOR, fallback[1].roleKind)
    }
}
