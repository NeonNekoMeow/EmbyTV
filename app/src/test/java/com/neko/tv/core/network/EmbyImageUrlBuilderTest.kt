package com.neko.tv.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyImageUrlBuilderTest {

    @Test
    fun primary_usesDefaultWidth350_andTag() {
        val url = EmbyImageUrlBuilder.primary(
            serverUrl = "https://emby.example.com",
            itemId = "12345",
            imageTag = "abc123",
        )

        assertEquals(
            "https://emby.example.com/Items/12345/Images/Primary?tag=abc123&maxWidth=350",
            url,
        )
        assertEquals(350, EmbyImageUrlBuilder.DEFAULT_PRIMARY_MAX_WIDTH)
    }

    @Test
    fun primary_omitsTagParameter_whenTagIsMissingOrBlank() {
        val withoutTag = EmbyImageUrlBuilder.primary(
            serverUrl = "https://emby.example.com/",
            itemId = "12345",
            imageTag = null,
        )
        val blankTag = EmbyImageUrlBuilder.primary(
            serverUrl = "https://emby.example.com/",
            itemId = "12345",
            imageTag = "   ",
        )

        assertEquals(
            "https://emby.example.com/Items/12345/Images/Primary?maxWidth=350",
            withoutTag,
        )
        assertEquals(withoutTag, blankTag)
        assertFalse(withoutTag.contains("tag="))
    }

    @Test
    fun backdrop_usesDefaultWidth1280_andBackdropZeroPath() {
        val url = EmbyImageUrlBuilder.backdrop(
            serverUrl = "https://emby.example.com",
            itemId = "987",
            imageTag = "backdrop-tag",
        )

        assertEquals(
            "https://emby.example.com/Items/987/Images/Backdrop/0?tag=backdrop-tag&maxWidth=1280",
            url,
        )
        assertEquals(1280, EmbyImageUrlBuilder.DEFAULT_BACKDROP_MAX_WIDTH)
    }

    @Test
    fun backdrop_omitsTagParameter_whenTagIsMissing() {
        val url = EmbyImageUrlBuilder.backdrop(
            serverUrl = "https://emby.example.com",
            itemId = "987",
        )

        assertEquals(
            "https://emby.example.com/Items/987/Images/Backdrop/0?maxWidth=1280",
            url,
        )
    }

    @Test
    fun customWidth_isAlwaysIncluded_andNeverAllowsOriginalSize() {
        val small = EmbyImageUrlBuilder.primary(
            serverUrl = "https://emby.example.com",
            itemId = "1",
            imageTag = "t",
            maxWidth = 200,
        )
        val large = EmbyImageUrlBuilder.backdrop(
            serverUrl = "https://emby.example.com",
            itemId = "1",
            imageTag = "t",
            maxWidth = 1920,
        )

        assertTrue(small.endsWith("?tag=t&maxWidth=200"))
        assertTrue(large.endsWith("?tag=t&maxWidth=1920"))

        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.primary("https://emby.example.com", "1", "t", maxWidth = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.backdrop("https://emby.example.com", "1", "t", maxWidth = -1)
        }
    }

    @Test
    fun serverBasePath_isPreservedBeforeItemsSegment() {
        val primary = EmbyImageUrlBuilder.primary(
            serverUrl = "https://media.example.com/emby/",
            itemId = "42",
            imageTag = "tag",
        )
        val backdrop = EmbyImageUrlBuilder.backdrop(
            serverUrl = "http://192.168.1.10:8096/emby",
            itemId = "42",
            imageTag = "tag",
        )

        assertEquals(
            "https://media.example.com/emby/Items/42/Images/Primary?tag=tag&maxWidth=350",
            primary,
        )
        assertEquals(
            "http://192.168.1.10:8096/emby/Items/42/Images/Backdrop/0?tag=tag&maxWidth=1280",
            backdrop,
        )
    }

    @Test
    fun invalidInputs_areRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.primary(serverUrl = "not a url", itemId = "1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.primary(serverUrl = "https://emby.example.com", itemId = " ")
        }
    }

    @Test
    fun thumb_usesDefaultWidth480_andThumbPath() {
        val url = EmbyImageUrlBuilder.thumb(
            serverUrl = "https://emby.example.com/emby",
            itemId = "555",
            imageTag = "thumb-tag",
        )

        assertEquals(
            "https://emby.example.com/emby/Items/555/Images/Thumb?tag=thumb-tag&maxWidth=480",
            url,
        )
        assertEquals(480, EmbyImageUrlBuilder.DEFAULT_THUMB_MAX_WIDTH)
    }

    @Test
    fun thumb_omitsTagParameter_andRejectsInvalidWidth() {
        val withoutTag = EmbyImageUrlBuilder.thumb(
            serverUrl = "https://emby.example.com",
            itemId = "555",
            imageTag = null,
        )
        assertEquals(
            "https://emby.example.com/Items/555/Images/Thumb?maxWidth=480",
            withoutTag,
        )
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.thumb(
                serverUrl = "https://emby.example.com",
                itemId = "555",
                maxWidth = 0,
            )
        }
    }

    @Test
    fun userAvatar_usesDefaultWidth300_andTag() {
        val url = EmbyImageUrlBuilder.userAvatar(
            serverUrl = "https://emby.example.com",
            userId = "user-7",
            imageTag = "abc123",
        )

        assertEquals(
            "https://emby.example.com/Users/user-7/Images/Primary?tag=abc123&maxWidth=300",
            url,
        )
        assertEquals(300, EmbyImageUrlBuilder.DEFAULT_AVATAR_MAX_WIDTH)
    }

    @Test
    fun userAvatar_omitsTagParameter_whenTagIsMissingOrBlank() {
        val withoutTag = EmbyImageUrlBuilder.userAvatar(
            serverUrl = "https://emby.example.com",
            userId = "user-7",
            imageTag = null,
        )
        val blankTag = EmbyImageUrlBuilder.userAvatar(
            serverUrl = "https://emby.example.com",
            userId = "user-7",
            imageTag = "   ",
        )

        assertEquals(
            "https://emby.example.com/Users/user-7/Images/Primary?maxWidth=300",
            withoutTag,
        )
        assertEquals(withoutTag, blankTag)
    }

    @Test
    fun userAvatar_preservesBasePath_andCustomWidth() {
        val url = EmbyImageUrlBuilder.userAvatar(
            serverUrl = "http://192.168.1.10:8096/emby",
            userId = "user-7",
            imageTag = "tag",
            maxWidth = 96,
        )

        assertEquals(
            "http://192.168.1.10:8096/emby/Users/user-7/Images/Primary?tag=tag&maxWidth=96",
            url,
        )
    }

    @Test
    fun userAvatar_invalidInputs_areRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.userAvatar(serverUrl = "https://emby.example.com", userId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.userAvatar(
                serverUrl = "https://emby.example.com",
                userId = "u",
                maxWidth = 0,
            )
        }
    }

    @Test
    fun seekPreview_buildsPositionedThumbnailUrl_andRejectsInvalidInputs() {
        val url = EmbyImageUrlBuilder.seekPreview(
            serverUrl = "https://emby.example.com/emby",
            itemId = "item-1",
            imageTag = "bif-tag",
            positionTicks = 200_000_000L,
            mediaSourceId = "source-1",
        )
        assertEquals(
            "https://emby.example.com/emby/Items/item-1/Images/Thumbnail" +
                "?maxWidth=320&tag=bif-tag&PositionTicks=200000000&MediaSourceId=source-1&quality=90",
            url,
        )
        val noSource = EmbyImageUrlBuilder.seekPreview(
            serverUrl = "https://emby.example.com",
            itemId = "item-1",
            imageTag = "tag",
            positionTicks = 0L,
        )
        assertEquals(
            "https://emby.example.com/Items/item-1/Images/Thumbnail" +
                "?maxWidth=320&tag=tag&PositionTicks=0&quality=90",
            noSource,
        )
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.seekPreview("https://emby.example.com", "item", "tag", 0L, maxWidth = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.seekPreview("https://emby.example.com", "item", " ", 0L)
        }
    }

    @Test
    fun logo_usesDefaultWidth800_andLogoPath() {
        val url = EmbyImageUrlBuilder.logo(
            serverUrl = "https://emby.example.com/emby",
            itemId = "777",
            imageTag = "logo-tag",
        )

        assertEquals(
            "https://emby.example.com/emby/Items/777/Images/Logo?tag=logo-tag&maxWidth=800",
            url,
        )
        assertEquals(800, EmbyImageUrlBuilder.DEFAULT_LOGO_MAX_WIDTH)
    }

    @Test
    fun logo_omitsTagParameter_whenTagIsMissingOrBlank_andRejectsInvalidInputs() {
        val withoutTag = EmbyImageUrlBuilder.logo(
            serverUrl = "https://emby.example.com",
            itemId = "777",
        )
        val blankTag = EmbyImageUrlBuilder.logo(
            serverUrl = "https://emby.example.com",
            itemId = "777",
            imageTag = "  ",
        )

        assertEquals(
            "https://emby.example.com/Items/777/Images/Logo?maxWidth=800",
            withoutTag,
        )
        assertEquals(withoutTag, blankTag)
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.logo(
                serverUrl = "https://emby.example.com",
                itemId = "777",
                maxWidth = 0,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbyImageUrlBuilder.logo(serverUrl = "https://emby.example.com", itemId = " ")
        }
    }
}
