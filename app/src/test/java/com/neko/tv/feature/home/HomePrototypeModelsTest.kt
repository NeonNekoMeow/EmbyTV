package com.neko.tv.feature.home

import com.neko.tv.core.detail.DetailUserData
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.home.HomeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePrototypeModelsTest {

    private fun item(
        id: String,
        name: String = "Title $id",
        type: String = "Movie",
        season: Int? = null,
        episode: Int? = null,
        runtime: Long = 0L,
        position: Long = 0L,
        genres: List<String> = emptyList(),
        year: Int? = null,
        seriesId: String? = null,
        seriesName: String? = null,
        seriesPrimaryTag: String? = null,
        seriesBackdropTag: String? = null,
        seriesLogoTag: String? = null,
        overview: String? = null,
        rating: Double? = null,
    ) = HomeItem(
        id = id,
        name = name,
        type = type,
        seriesName = seriesName,
        seasonNumber = season,
        episodeNumber = episode,
        runTimeTicks = runtime,
        playbackPositionTicks = position,
        genres = genres,
        productionYear = year,
        overview = overview,
        communityRating = rating,
        seriesId = seriesId,
        seriesPrimaryImageTag = seriesPrimaryTag,
        seriesBackdropImageTag = seriesBackdropTag,
        seriesLogoImageTag = seriesLogoTag,
    )

    @Test
    fun detailTarget_episodeUsesParentSeries_otherUsesOwnId() {
        val episode = item("ep-1", type = "Episode", season = 1, episode = 2)
            .copy(seriesId = "series-1")
        assertEquals("series-1", homeDetailTargetId(episode))
        assertEquals("ep-2", homeDetailTargetId(episode.copy(id = "ep-2", seriesId = null)))
        assertEquals("ep-3", homeDetailTargetId(episode.copy(id = "ep-3", seriesId = "  ")))
        assertEquals("movie-1", homeDetailTargetId(item("movie-1")))
        assertEquals("series-2", homeDetailTargetId(item("series-2", type = "Series")))
    }

    @Test
    fun initialFocus_isFirstCardOfFirstRow() {
        val state = initialHomeFocusState()
        assertEquals(HomeArea.ROWS, state.position.area)
        assertEquals(0, state.position.index)
        assertEquals(0, state.position.row)
        assertEquals(HOME_DEFAULT_TOP_INDEX, state.lastTopIndex)
    }

    @Test
    fun restoreHomeFocus_usesRememberedRowAndItem_whenPresent() {
        val rows = listOf(
            HomeRow(key = "resume", type = HomeRowType.RESUME, items = listOf(item("a"), item("b"))),
            HomeRow(key = "latest:1", type = HomeRowType.LATEST, items = listOf(item("c"), item("d"), item("e"))),
        )
        val current = initialHomeFocusState().copy(
            position = HomeFocusPosition(HomeArea.TOP, HOME_TOP_SETTINGS, 0),
            lastTopIndex = HOME_TOP_SETTINGS,
        )
        val restored = restoreHomeFocus(
            current = current,
            rows = rows,
            rememberedRowKey = "latest:1",
            rememberedItemId = "e",
            rememberedItemIndex = 0,
        )
        assertEquals(HomeArea.ROWS, restored.position.area)
        assertEquals(1, restored.position.row)
        assertEquals(2, restored.position.index)
        assertEquals(2, restored.rememberedCardIndex)
        assertEquals(HOME_TOP_SETTINGS, restored.lastTopIndex)
    }

    @Test
    fun restoreHomeFocus_fallsBackToFirstCard_whenRememberedTargetMissing() {
        val rows = listOf(
            HomeRow(key = "resume", type = HomeRowType.RESUME, items = listOf(item("a"), item("b"))),
            HomeRow(key = "latest:1", type = HomeRowType.LATEST, items = listOf(item("c"))),
        )
        val fromMissingRow = restoreHomeFocus(
            current = initialHomeFocusState(),
            rows = rows,
            rememberedRowKey = "latest:9",
            rememberedItemId = "x",
            rememberedItemIndex = 3,
        )
        assertEquals(HomeArea.ROWS, fromMissingRow.position.area)
        assertEquals(0, fromMissingRow.position.row)
        assertEquals(0, fromMissingRow.position.index)
        assertEquals(0, fromMissingRow.rememberedCardIndex)

        val fromMissingItem = restoreHomeFocus(
            current = initialHomeFocusState(),
            rows = rows,
            rememberedRowKey = "latest:1",
            rememberedItemId = "gone",
            rememberedItemIndex = 0,
        )
        assertEquals(0, fromMissingItem.position.row)
        assertEquals(0, fromMissingItem.position.index)
    }

    @Test
    fun restoreHomeFocus_usesIndexWhenItemIdMissing_andIgnoresPlaceholderRows() {
        val rows = listOf(
            HomeRow(key = "latest:1", type = HomeRowType.LATEST, items = listOf(item("a"), item("b"), item("c"))),
            HomeRow(key = "latest:2", type = HomeRowType.LATEST, isPlaceholder = true),
        )
        val restored = restoreHomeFocus(
            current = initialHomeFocusState(),
            rows = rows,
            rememberedRowKey = "latest:1",
            rememberedItemId = null,
            rememberedItemIndex = 5,
        )
        assertEquals(0, restored.position.row)
        assertEquals(2, restored.position.index)

        val placeholder = restoreHomeFocus(
            current = initialHomeFocusState(),
            rows = rows,
            rememberedRowKey = "latest:2",
            rememberedItemId = null,
            rememberedItemIndex = 0,
        )
        assertEquals(0, placeholder.position.row)
        assertEquals(0, placeholder.position.index)
    }

    @Test
    fun verticalNavigation_movesBetweenTopHeroAndRows() {
        val counts = listOf(5, 4, 3)
        var state = initialHomeFocusState()

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(HomeArea.ROWS, state.position.area)
        assertEquals(1, state.position.row)

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(2, state.position.row)

        // Last row does not move down further.
        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(2, state.position.row)

        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(1, state.position.row)
        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(0, state.position.row)

        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(HomeArea.HERO, state.position.area)
        assertEquals(HOME_DEFAULT_HERO_INDEX, state.position.index)

        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(HomeArea.TOP, state.position.area)
        assertEquals(HOME_DEFAULT_TOP_INDEX, state.position.index)

        // Top bar UP stays put (no wrap to rows).
        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(HomeArea.TOP, state.position.area)

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(HomeArea.HERO, state.position.area)
        assertEquals(HOME_DEFAULT_HERO_INDEX, state.position.index)

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(HomeArea.ROWS, state.position.area)
        assertEquals(0, state.position.row)
        assertEquals(0, state.position.index)
    }

    @Test
    fun horizontalNavigation_clampsInsideEachArea() {
        val counts = listOf(3)
        var state = initialHomeFocusState()

        state = moveHomeFocus(state, HomeDirection.LEFT, counts)
        assertEquals(0, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(1, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(2, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(2, state.position.index)

        state = state.copy(position = state.position.copy(area = HomeArea.HERO, index = 0))
        state = moveHomeFocus(state, HomeDirection.LEFT, counts)
        assertEquals(0, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(1, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(2, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(3, state.position.index)
        state = moveHomeFocus(state, HomeDirection.RIGHT, counts)
        assertEquals(3, state.position.index)
        state = moveHomeFocus(state, HomeDirection.LEFT, counts)
        assertEquals(2, state.position.index)

        state = state.copy(position = state.position.copy(area = HomeArea.TOP, index = 0))
        state = moveHomeFocus(state, HomeDirection.LEFT, counts)
        assertEquals(0, state.position.index)
        repeat(10) { state = moveHomeFocus(state, HomeDirection.RIGHT, counts) }
        assertEquals(HOME_TOP_COUNT - 1, state.position.index)
    }

    @Test
    fun topBar_remembersLastIndexWhenReturningFromHero() {
        val counts = listOf(3)
        var state = initialHomeFocusState()
        // Move to settings (index 6).
        state = state.copy(position = state.position.copy(area = HomeArea.TOP, index = HOME_DEFAULT_TOP_INDEX))
        repeat(5) { state = moveHomeFocus(state, HomeDirection.RIGHT, counts) }
        assertEquals(HOME_TOP_SETTINGS, state.position.index)

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(HomeArea.HERO, state.position.area)
        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(HomeArea.TOP, state.position.area)
        assertEquals(HOME_TOP_SETTINGS, state.position.index)
    }

    @Test
    fun rows_moveVerticallyKeepingColumn_andClampWhenTargetRowIsShorter() {
        val counts = listOf(6, 2, 5)
        var state = initialHomeFocusState()
        repeat(4) { state = moveHomeFocus(state, HomeDirection.RIGHT, counts) }
        assertEquals(4, state.position.index)

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(1, state.position.row)
        assertEquals(1, state.position.index)

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(2, state.position.row)
        assertEquals(1, state.position.index)

        state = moveHomeFocus(state, HomeDirection.UP, counts)
        state = moveHomeFocus(state, HomeDirection.UP, counts)
        assertEquals(0, state.position.row)
        assertEquals(1, state.position.index)
    }

    @Test
    fun backKey_rowsToHeroThenTop_thenStaysOnTop() {
        val counts = listOf(4, 4)
        var state = initialHomeFocusState().let {
            moveHomeFocus(it, HomeDirection.DOWN, counts)
        }.let {
            moveHomeFocus(it, HomeDirection.RIGHT, counts)
        }
        assertEquals(1, state.position.row)
        assertEquals(1, state.position.index)

        state = homeBackFocus(state, counts)
        assertEquals(HomeArea.HERO, state.position.area)
        assertEquals(HOME_DEFAULT_HERO_INDEX, state.position.index)
        assertEquals(1, state.position.row)

        // Returning to rows restores the remembered card and row.
        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(HomeArea.ROWS, state.position.area)
        assertEquals(1, state.position.row)
        assertEquals(1, state.position.index)

        state = state.copy(position = state.position.copy(area = HomeArea.HERO, index = HOME_HERO_PLAY))
        state = homeBackFocus(state, counts)
        assertEquals(HomeArea.TOP, state.position.area)
        assertEquals(HOME_DEFAULT_TOP_INDEX, state.position.index)

        val onTop = homeBackFocus(state, counts)
        assertEquals(HomeArea.TOP, onTop.position.area)
        assertEquals(HOME_DEFAULT_TOP_INDEX, onTop.position.index)
    }

    @Test
    fun homeHeroCandidates_prefersTraktCandidatesAndFallsBackToRows() {
        val rows = listOf(
            HomeRow(key = "latest:lib-1", type = HomeRowType.LATEST, items = listOf(item("row-a"))),
        )
        val traktCandidates = listOf(
            HomeHeroCandidate(item = item("trakt-a"), playItemId = "trakt-a"),
            HomeHeroCandidate(item = item("trakt-b"), playItemId = "trakt-b"),
        )
        assertEquals(
            listOf("trakt-a", "trakt-b"),
            homeHeroCandidates(traktCandidates, rows).map { it.item.id },
        )
        assertEquals(
            listOf("row-a"),
            homeHeroCandidates(emptyList(), rows).map { it.item.id },
        )
    }

    @Test
    fun heroCandidates_distinctInOrder_andWrap() {
        val rows = listOf(
            HomeRow(key = "resume", type = HomeRowType.RESUME, items = listOf(item("a"), item("b"))),
            HomeRow(
                key = "latest:lib-6",
                type = HomeRowType.LATEST,
                libraryId = "lib-6",
                isPlaceholder = true,
            ),
            HomeRow(
                key = "latest:lib-1",
                type = HomeRowType.LATEST,
                libraryId = "lib-1",
                items = listOf(item("b"), item("c")),
            ),
        )
        val candidates = heroCandidates(rows)
        assertEquals(listOf("a", "b", "c"), candidates.map { it.item.id })
        assertEquals(listOf("a", "b", "c"), candidates.map { it.playItemId })

        assertEquals("a", heroItemAt(candidates, 0)?.item?.id)
        assertEquals("a", heroItemAt(candidates, 3)?.item?.id)
        assertEquals("c", heroItemAt(candidates, 2)?.item?.id)
        assertNull(heroItemAt(emptyList(), 0))

        assertEquals(2, stepHeroIndex(0, -1, 3))
        assertEquals(0, stepHeroIndex(2, 1, 3))
        assertEquals(0, stepHeroIndex(1, 1, 1))
        assertEquals(0, stepHeroIndex(5, 1, 0))
    }

    @Test
    fun heroCandidates_episodeMapsToParentSeries_withoutEpisodeMetadata() {
        val episode = item(
            id = "ep-1",
            name = "单集标题",
            type = "Episode",
            season = 1,
            episode = 2,
            runtime = 2_000L,
            position = 1_000L,
            genres = listOf("单集类型"),
            year = 2020,
            seriesId = "series-1",
            seriesName = "所属剧集",
            seriesPrimaryTag = "series-primary",
            seriesBackdropTag = "series-backdrop",
            seriesLogoTag = "series-logo",
            overview = "单集简介",
            rating = 7.5,
        )
        val rows = listOf(
            HomeRow(key = "resume", type = HomeRowType.RESUME, items = listOf(episode)),
        )

        val candidate = heroCandidates(rows).single()
        val hero = candidate.item
        assertEquals("series-1", hero.id)
        assertEquals("Series", hero.type)
        assertEquals("所属剧集", hero.name)
        assertEquals("series-primary", hero.imageTag)
        assertEquals("series-backdrop", hero.backdropTag)
        assertEquals("series-logo", hero.logoTag)
        assertNull(hero.thumbTag)
        assertNull(hero.overview)
        assertNull(hero.communityRating)
        assertNull(hero.productionYear)
        assertNull(hero.genres.firstOrNull())
        assertEquals(0L, hero.runTimeTicks)
        assertTrue(hero.hasProgress)
        assertTrue(candidate.derivedFromEpisode)
        assertEquals("ep-1", candidate.playItemId)
        assertEquals("series-1", homeDetailTargetId(hero))
        assertTrue(heroCandidates(rows).none { it.item.id == "ep-1" })
    }

    @Test
    fun heroCandidates_prefersRealSeries_andKeepsFirstEpisodeAsPlayTarget() {
        val episode = item(
            id = "ep-1",
            name = "单集标题",
            type = "Episode",
            seriesId = "series-1",
            seriesName = "所属剧集",
            seriesBackdropTag = "series-backdrop",
        )
        val realSeries = item(
            id = "series-1",
            name = "所属剧集",
            type = "Series",
            overview = "剧集简介",
            year = 2024,
        )
        val rows = listOf(
            HomeRow(key = "resume", type = HomeRowType.RESUME, items = listOf(episode)),
            HomeRow(key = "latest:lib-1", type = HomeRowType.LATEST, items = listOf(realSeries, item("movie-1"))),
        )

        val candidates = heroCandidates(rows)
        assertEquals(listOf("series-1", "movie-1"), candidates.map { it.item.id })
        val series = candidates[0]
        assertEquals("剧集简介", series.item.overview)
        assertEquals(2024, series.item.productionYear)
        assertFalse(series.derivedFromEpisode)
        assertEquals("ep-1", series.playItemId)
        assertFalse(candidates[1].derivedFromEpisode)
        assertEquals("movie-1", candidates[1].playItemId)
    }

    @Test
    fun heroCandidates_derivedSeriesEnrichedWithParentMetadata_keepsArtworkAndProgress() {
        val episode = item(
            id = "ep-1",
            name = "单集标题",
            type = "Episode",
            season = 1,
            episode = 2,
            position = 1_000L,
            seriesId = "series-1",
            seriesName = "所属剧集",
            seriesPrimaryTag = "series-primary",
            seriesBackdropTag = "series-backdrop",
            seriesLogoTag = "series-logo",
        )
        val rows = listOf(
            HomeRow(key = "resume", type = HomeRowType.RESUME, items = listOf(episode)),
        )
        val derived = heroCandidates(rows).single().item
        val metadata = HomeItem(
            id = "series-1",
            name = "所属剧集",
            type = "Series",
            overview = "剧集简介",
            communityRating = 8.6,
            productionYear = 2022,
            genres = listOf("动画", "动作冒险"),
            originalTitle = "SPY×FAMILY",
            runTimeTicks = 7_200_000_000L,
            tmdbId = 120089,
            tmdbMediaType = "tv",
        )

        val merged = derived.withHeroSeriesMetadata(metadata)
        assertEquals("series-1", merged.id)
        assertEquals("所属剧集", merged.name)
        assertEquals("series-primary", merged.imageTag)
        assertEquals("series-backdrop", merged.backdropTag)
        assertEquals("series-logo", merged.logoTag)
        assertTrue(merged.hasProgress)
        assertEquals("剧集简介", merged.overview)
        assertEquals(8.6, merged.communityRating)
        assertEquals(2022, merged.productionYear)
        assertEquals(listOf("动画", "动作冒险"), merged.genres)
        assertEquals("SPY×FAMILY", merged.originalTitle)
        assertEquals(7_200_000_000L, merged.runTimeTicks)
        assertEquals(120089, merged.tmdbId)
        assertEquals("tv", merged.tmdbMediaType)
    }

    @Test
    fun heroCandidates_skipsEpisodesWithoutSeriesInfo() {
        val rows = listOf(
            HomeRow(
                key = "resume",
                type = HomeRowType.RESUME,
                items = listOf(
                    item("ep-1", type = "Episode", seriesName = "无 ID 剧集"),
                    item("ep-2", type = "Episode", seriesId = "series-2"),
                    item("ep-3", type = "Episode", seriesId = "series-3", seriesName = "有效剧集"),
                ),
            ),
        )

        val candidates = heroCandidates(rows)
        assertEquals(listOf("series-3"), candidates.map { it.item.id })
        assertEquals(listOf("ep-3"), candidates.map { it.playItemId })
    }

    @Test
    fun rowsTranslate_andDeepFlag() {
        val counts = listOf(3, 3, 3)
        var state = initialHomeFocusState()
        assertEquals(0f, rowsTranslateY(state), 0.0001f)
        assertFalse(isRowsDeep(state))

        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        state = moveHomeFocus(state, HomeDirection.DOWN, counts)
        assertEquals(2, state.position.row)
        assertEquals(-2f * HOME_ROW_PITCH, rowsTranslateY(state), 0.0001f)
        assertTrue(isRowsDeep(state))

        // Focus in hero keeps the remembered row offset but is not "deep".
        state = state.copy(position = state.position.copy(area = HomeArea.HERO, index = HOME_HERO_PLAY))
        assertEquals(-2f * HOME_ROW_PITCH, rowsTranslateY(state), 0.0001f)
        assertFalse(isRowsDeep(state))
    }

    @Test
    fun rowShift_keepsFocusPadding_andRightSafeMargin() {
        // 3 cards: 3*348 + 2*24 = 1092 < 1728 -> never scrolls.
        assertEquals(0f, rowShiftForFocus(0f, 2, 3), 0.0001f)

        // 12 cards: total 4440, maxShift 4440 - 1728 = 2712.
        assertEquals(2712f, rowMaxShift(12), 0.0001f)
        assertEquals(0f, rowShiftForFocus(0f, 0, 12), 0.0001f)

        // Card 6: left=2232, right edge with pad=2616 > 0+1824 -> shift 792.
        val shift6 = rowShiftForFocus(0f, 6, 12)
        assertEquals(792f, shift6, 0.0001f)
        assertEquals(shift6, rowShiftForFocus(shift6, 5, 12), 0.0001f)

        // Back to card 0: left-pad = -36 < 792 -> clamped to 0.
        assertEquals(0f, rowShiftForFocus(792f, 0, 12), 0.0001f)

        // Last card: never exceeds maxShift; focus padding keeps it visible on screen.
        val shiftLast = rowShiftForFocus(0f, 11, 12)
        assertEquals(2652f, shiftLast, 0.0001f)
        assertTrue(shiftLast <= rowMaxShift(12))
        assertEquals(
            HOME_ROW_VIEW_WIDTH,
            11 * (HOME_CARD_WIDTH + HOME_CARD_GAP) + HOME_CARD_WIDTH + HOME_FOCUS_PAD - shiftLast,
            0.0001f,
        )
        assertEquals(0f, rowShiftForFocus(100f, null, 0), 0.0001f)
        assertEquals(0f, rowMaxShift(0), 0.0001f)
    }

    @Test
    fun runtimeParts_roundsToNearestMinute() {
        assertNull(runtimeParts(0L))
        assertNull(runtimeParts(10_000_000L * 20L))
        assertEquals(HomeRuntime(0, 45), runtimeParts(45L * 600_000_000L))
        assertEquals(HomeRuntime(2, 46), runtimeParts(166L * 600_000_000L))
        assertEquals(HomeRuntime(3, 0), runtimeParts(180L * 600_000_000L))
    }

    @Test
    fun remainingMinutes_handlesProgressAndEdgeCases() {
        val twoHours = 120L * 600_000_000L
        assertEquals(
            60,
            remainingMinutes(item("x", runtime = twoHours, position = twoHours / 2)),
        )
        assertNull(remainingMinutes(item("x", runtime = twoHours, position = 0L)))
        assertNull(remainingMinutes(item("x", runtime = twoHours, position = twoHours)))
        assertNull(remainingMinutes(item("x", runtime = twoHours, position = twoHours + 1L)))
        // 30 seconds remaining still shows 1 minute.
        assertEquals(
            1,
            remainingMinutes(item("x", runtime = twoHours, position = twoHours - 30L * 10_000_000L)),
        )
    }

    @Test
    fun formatRating_usesOneDecimalAndHidesMissing() {
        assertEquals("8.7", formatRating(8.7))
        assertEquals("8.0", formatRating(8.0))
        assertNull(formatRating(null))
        assertNull(formatRating(0.0))
        assertNull(formatRating(-1.0))
        assertNull(formatRating(Double.NaN))
    }

    @Test
    fun heroGenres_and_cardSubtitle() {
        assertEquals("悬疑 / 犯罪", heroGenresText(item("a", genres = listOf("悬疑", "犯罪", "动作"))))
        assertEquals("科幻", heroGenresText(item("a", genres = listOf(" 科幻 ", ""))))
        assertNull(heroGenresText(item("a")))

        val episode = cardSubtitle(
            item("e", type = "Episode", season = 2, episode = 7, genres = listOf("剧情"), year = 2024),
        )
        assertTrue(episode.episode)
        assertEquals(2, episode.season)
        assertEquals(7, episode.episodeNumber)
        assertFalse(episode.isEmpty)

        val movie = cardSubtitle(item("m", genres = listOf("科幻"), year = 2024))
        assertFalse(movie.episode)
        assertEquals("科幻", movie.genre)
        assertEquals(2024, movie.year)
        assertFalse(movie.isEmpty)

        val bare = cardSubtitle(item("b"))
        assertTrue(bare.isEmpty)
    }

    @Test
    fun fittedLogoFontSize_keepsShortTextAndShrinksLongText() {
        assertEquals(132f, fittedLogoFontSize("DUNE"), 0.0001f)
        assertEquals(132f, fittedLogoFontSize(""), 0.0001f)

        val longLatin = "THE EXTRAORDINARILY LONG MOVIE TITLE"
        val longSize = fittedLogoFontSize(longLatin)
        assertTrue(longSize < 132f)
        val width = longLatin.fold(0f) { acc, ch -> acc + logoGlyphWidthEm(ch) + 0.3f } * longSize
        assertTrue(width <= HOME_HERO_WIDTH + 0.01f)

        val cjk = "这是一个特别特别特别特别特别长的中文电影标题"
        val cjkSize = fittedLogoFontSize(cjk)
        assertTrue(cjkSize < 132f)
        assertTrue(cjkSize >= 24f)
    }

    @Test
    fun statusFocus_togglesBetweenTopBarAndMessage() {
        var state = initialHomeStatusFocus()
        assertEquals(HomeStatusArea.MESSAGE, state.area)
        assertEquals(HOME_STATUS_DEFAULT_TOP_INDEX, state.topIndex)

        state = moveHomeStatusFocus(state, HomeDirection.DOWN)
        assertEquals(HomeStatusArea.MESSAGE, state.area)
        state = moveHomeStatusFocus(state, HomeDirection.LEFT)
        assertEquals(HomeStatusArea.MESSAGE, state.area)

        state = moveHomeStatusFocus(state, HomeDirection.UP)
        assertEquals(HomeStatusArea.TOP, state.area)
        assertEquals(HOME_STATUS_DEFAULT_TOP_INDEX, state.topIndex)

        state = moveHomeStatusFocus(state, HomeDirection.LEFT)
        assertEquals(HOME_TOP_TAB_RECENT, state.topIndex)
        state = moveHomeStatusFocus(state, HomeDirection.UP)
        assertEquals(HomeStatusArea.TOP, state.area)

        state = moveHomeStatusFocus(state, HomeDirection.DOWN)
        assertEquals(HomeStatusArea.MESSAGE, state.area)
        state = moveHomeStatusFocus(state, HomeDirection.UP)
        assertEquals(HomeStatusArea.TOP, state.area)
        assertEquals(HOME_TOP_TAB_RECENT, state.topIndex)

        repeat(10) { state = moveHomeStatusFocus(state, HomeDirection.RIGHT) }
        assertEquals(HOME_TOP_SETTINGS, state.topIndex)
    }

    @Test
    fun homeCardImageCandidates_prefersThumb_thenBackdrop_thenPrimaryFallback() {
        val thumb = HomeItem(
            id = "m1",
            name = "A",
            imageTag = "p1",
            thumbTag = "t1",
            backdropTag = "b1",
        )
        val thumbUrls = homeCardImageCandidates("https://host", thumb, maxWidth = 720)
        assertEquals(3, thumbUrls.size)
        assertTrue(thumbUrls[0].contains("/Images/Thumb?tag=t1&maxWidth=720"))
        assertTrue(thumbUrls[1].contains("/Images/Primary?tag=p1&maxWidth=720"))
        assertTrue(thumbUrls[2].contains("/Images/Primary?maxWidth=720"))

        val backdropOnly = HomeItem(id = "m2", name = "B", backdropTag = "b2")
        val backdropUrls = homeCardImageCandidates("https://host", backdropOnly, maxWidth = 720)
        assertTrue(backdropUrls[0].contains("/Images/Backdrop/0?tag=b2&maxWidth=720"))
        assertTrue(backdropUrls[1].endsWith("/Items/m2/Images/Primary?maxWidth=720"))

        val untagged = HomeItem(id = "m3", name = "C")
        val untaggedUrls = homeCardImageCandidates("https://host", untagged, maxWidth = 720)
        assertTrue(untaggedUrls[0].endsWith("/Items/m3/Images/Thumb?maxWidth=720"))
        assertTrue(untaggedUrls[1].endsWith("/Items/m3/Images/Primary?maxWidth=720"))

        assertTrue(homeCardImageCandidates("", thumb).isEmpty())
    }

    @Test
    fun visibleHomeRowRange_matchesCanvasGeometryWithPrefetch() {
        assertTrue(visibleHomeRowRange(0, 0).isEmpty())
        assertTrue(homeRowWindowRange(0, 0).isEmpty())

        // Row 0: rows 0 (y 772) and 1 (y 1074, 6px sliver below) intersect the canvas.
        assertEquals(0..1, visibleHomeRowRange(8, 0, prefetchRows = 0))
        assertEquals(0..2, visibleHomeRowRange(8, 0))

        // Row 3: canvas shows rows 0..4 (row 0 ends at 128, row 4 starts at 1074).
        assertEquals(0..4, visibleHomeRowRange(8, 3, prefetchRows = 0))
        assertEquals(0..5, visibleHomeRowRange(8, 3))

        // Row 6: rows above scroll off, only rows 3..7 remain on screen.
        assertEquals(3..7, visibleHomeRowRange(8, 6, prefetchRows = 0))
        assertEquals(2..7, visibleHomeRowRange(8, 6))
    }

    @Test
    fun heroCandidate_needsEpisodeResolution_onlyForSeriesContainerTarget() {
        val bareSeries = HomeHeroCandidate(
            item = item("series-1", type = "Series"),
            playItemId = "series-1",
        )
        assertTrue(bareSeries.needsEpisodeResolution())

        val episodeDerived = HomeHeroCandidate(
            item = item("series-1", type = "Series"),
            playItemId = "ep-1",
            derivedFromEpisode = true,
        )
        assertFalse(episodeDerived.needsEpisodeResolution())

        val movie = HomeHeroCandidate(item = item("movie-1"), playItemId = "movie-1")
        assertFalse(movie.needsEpisodeResolution())
    }

    @Test
    fun pickHeroPlayEpisode_prefersInProgress_thenFirstUnplayed_thenFirst() {
        assertNull(pickHeroPlayEpisode(emptyList()))

        fun episode(
            id: String,
            season: Int,
            number: Int,
            runtime: Long = 2_000L,
            position: Long = 0L,
            played: Boolean = false,
        ) = EpisodeInfo(
            id = id,
            name = id,
            seasonNumber = season,
            episodeNumber = number,
            runTimeTicks = runtime,
            userData = DetailUserData(played = played, playbackPositionTicks = position),
        )

        // In-progress episode wins over earlier unplayed ones.
        assertEquals(
            "s1e2",
            pickHeroPlayEpisode(
                listOf(
                    episode("s1e1", 1, 1),
                    episode("s1e2", 1, 2, position = 1_000L),
                    episode("s1e3", 1, 3, position = 200L),
                ),
            )?.id,
        )

        // No progress: first unplayed episode in season/episode order.
        assertEquals(
            "s1e2",
            pickHeroPlayEpisode(
                listOf(
                    episode("s2e1", 2, 1),
                    episode("s1e2", 1, 2),
                    episode("s1e1", 1, 1, played = true, position = 1_000L),
                ),
            )?.id,
        )

        // Everything played: replay the first episode, specials after regular seasons.
        assertEquals(
            "s1e1",
            pickHeroPlayEpisode(
                listOf(
                    episode("s0e1", 0, 1, played = true),
                    episode("s1e1", 1, 1, played = true),
                    episode("s1e2", 1, 2, played = true),
                ),
            )?.id,
        )
    }

    @Test
    fun homeRowWindowRange_coversTrailRowAndSweepBetweenRows() {
        // A single-row move with matching trail equals the plain visible window.
        assertEquals(visibleHomeRowRange(12, 4), homeRowWindowRange(12, 4, 4))

        // Moving from row 1 to row 5 keeps both windows and every row in between composed so
        // the shift animation never reveals an uncomposed row.
        assertEquals(0..7, homeRowWindowRange(12, 5, 1))

        // Shrinking the row list can leave the trailing window row farther down than current;
        // the result is still clamped to the remaining rows.
        assertEquals(0..2, homeRowWindowRange(3, 0, 5))
    }
}
