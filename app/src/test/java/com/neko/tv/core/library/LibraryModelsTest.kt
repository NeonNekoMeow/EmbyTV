package com.neko.tv.core.library

import com.neko.tv.core.network.MediaSourceDto
import com.neko.tv.core.network.MediaStreamDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryModelsTest {

    private fun source(type: String = "Video", width: Int? = null, height: Int? = null, range: String? = null, rangeType: String? = null, transfer: String? = null) =
        MediaSourceDto(
            id = "source-1",
            mediaStreams = listOf(
                MediaStreamDto(
                    type = type,
                    width = width,
                    height = height,
                    videoRange = range,
                    videoRangeType = rangeType,
                    colorTransfer = transfer,
                ),
            ),
        )

    @Test
    fun badges_emptySources_reportNoFlags() {
        val badges = mediaSourceBadges(emptyList())
        assertFalse(badges.hasAny)
        assertEquals(MediaBadges(is4k = false, isHdr = false), badges)
    }

    @Test
    fun badges_audioOnlySource_reportsNoFlags() {
        val badges = mediaSourceBadges(listOf(source(type = "Audio", width = 3840, height = 2160, range = "HDR")))
        assertFalse(badges.hasAny)
    }

    @Test
    fun badges_4kResolution_andHdr() {
        val badges = mediaSourceBadges(listOf(source(width = 3840, height = 2160, rangeType = "HDR10")))
        assertTrue(badges.is4k)
        assertTrue(badges.isHdr)
        assertTrue(badges.hasAny)
    }

    @Test
    fun badges_heightBased4kAndDolbyVision() {
        val badges = mediaSourceBadges(listOf(source(width = 2560, height = 2160, rangeType = "DOVI")))
        assertTrue(badges.is4k)
        assertTrue(badges.isHdr)
        // Emby also reports variant range types such as DOVIWithHDR10 / HDR10Plus.
        assertTrue(mediaSourceBadges(listOf(source(rangeType = "DOVIWithHDR10"))).isHdr)
        assertTrue(mediaSourceBadges(listOf(source(rangeType = "HDR10Plus"))).isHdr)
        assertFalse(mediaSourceBadges(listOf(source(rangeType = "SDR"))).isHdr)
    }

    @Test
    fun badges_colorTransferPq_countsAsHdr() {
        val badges = mediaSourceBadges(listOf(source(width = 1920, height = 1080, transfer = "PQ")))
        assertFalse(badges.is4k)
        assertTrue(badges.isHdr)
    }

    @Test
    fun badges_sdr1080p_noFlags() {
        val badges = mediaSourceBadges(listOf(source(width = 1920, height = 1080, range = "SDR", rangeType = "SDR")))
        assertFalse(badges.is4k)
        assertFalse(badges.isHdr)
    }

    @Test
    fun cacheKeys_pageScopeIsolatesQueries_andPrefixMatchesAllScopes() {
        val plain = LibraryCacheKeys.page("u1", "lib", 0)
        val scoped = LibraryCacheKeys.page("u1", "lib", 0, "MOVIE::TITLE")
        assertEquals("library:page:u1:lib::0", plain)
        assertEquals("library:page:u1:lib:MOVIE::TITLE:0", scoped)
        val prefix = LibraryCacheKeys.pagePrefix("u1", "lib")
        assertTrue(plain.startsWith(prefix))
        assertTrue(scoped.startsWith(prefix))
        assertEquals("library:genres:u1:lib", LibraryCacheKeys.genres("u1", "lib"))
    }
}
