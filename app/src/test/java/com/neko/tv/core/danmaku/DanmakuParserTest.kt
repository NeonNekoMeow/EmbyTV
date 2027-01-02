package com.neko.tv.core.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuParserTest {

    @Test
    fun parseSearch_readsArrayAndWrappedCandidates() {
        val array = DanmakuParser.parseSearch(
            """[
                {"id":"1","title":"Show A","season":1,"episode":2,"source":"s1"},
                {"episodeId":"2","name":"Show B"}
            ]""",
        )
        assertEquals(2, array.size)
        assertEquals("1", array[0].id)
        assertEquals("Show A", array[0].title)
        assertEquals(1, array[0].seasonNumber)
        assertEquals(2, array[0].episodeNumber)
        assertEquals("s1", array[0].source)
        assertEquals("Show B", array[1].title)

        val wrapped = DanmakuParser.parseSearch(
            """{"candidates":[{"id":"10","title":"Wrapped"}]}""",
        )
        assertEquals("10", wrapped.single().id)
        val nested = DanmakuParser.parseSearch(
            """{"data":{"items":[{"cid":"11","animeTitle":"Nested"}]}}""",
        )
        assertEquals("Nested", nested.single().title)
    }

    @Test
    fun parseSearch_readsOptionalEpisodeCountUpdatedAtAndMatchFields() {
        val candidates = DanmakuParser.parseSearch(
            """[
                {"id":"1","title":"Show A","episodeTitle":"第 1 集","source":"弹弹play",
                 "commentCount":3482,"updatedAt":1767225600,"match":0.96},
                {"id":"2","name":"Show B","episode_title":"EP01","danmaku_count":"1205",
                 "updated_at":"2026-01-01T00:00:00Z","matchScore":"88"},
                {"id":"3","title":"Minimal"}
            ]""",
        )
        assertEquals(3, candidates.size)
        assertEquals("第 1 集", candidates[0].episodeTitle)
        assertEquals(3482, candidates[0].commentCount)
        assertEquals(1767225600000L, candidates[0].updatedAtMillis)
        assertEquals(96, candidates[0].matchScore)
        assertEquals("EP01", candidates[1].episodeTitle)
        assertEquals(1205, candidates[1].commentCount)
        assertEquals(1767225600000L, candidates[1].updatedAtMillis)
        assertEquals(88, candidates[1].matchScore)
        assertNull(candidates[2].episodeTitle)
        assertNull(candidates[2].commentCount)
        assertNull(candidates[2].updatedAtMillis)
        assertNull(candidates[2].matchScore)
    }

    @Test
    fun parseComments_jsonModesColorsTimesAndMalformedSkipped() {
        val body = """
            {"comments":[
              {"id":1,"time":1.5,"text":"rolling","mode":1,"color":16711680,"size":25,"user":7},
              {"id":2,"timeMs":2500,"text":"top","mode":5,"color":"#00FF00"},
              {"id":3,"time":3,"text":"bottom","type":"bottom","mode":"bottom"},
              {"id":4,"time":4,"text":"   "},
              {"id":5,"time":5,"text":"bad\u0001control"},
              {"time":6,"content":"no id fallback"}
            ]}
        """.trimIndent()
        val comments = DanmakuParser.parseComments(body)
        assertEquals(5, comments.size)
        assertEquals(1500L, comments[0].timeMs)
        assertEquals(DanmakuCommentMode.ROLLING, comments[0].mode)
        assertEquals(0xFF0000, comments[0].color)
        assertEquals(25, comments[0].fontSize)
        assertEquals(7L, comments[0].userId)
        assertEquals(DanmakuCommentMode.TOP, comments[1].mode)
        assertEquals(0x00FF00, comments[1].color)
        assertEquals(DanmakuCommentMode.BOTTOM, comments[2].mode)
        assertEquals("badcontrol", comments[3].text)
        assertEquals(6000L, comments[4].timeMs)
        assertTrue(comments.all { it.timeMs >= 0L })
    }

    @Test
    fun parseComments_xmlDAndCommentElements() {
        val xml = """
            <i>
              <d p="1.25,1,25,16777215,123,0,0,abc">第一条</d>
              <d p="2.5,5,30,255">顶部</d>
              <d p="3.0,4,25,65280">底部</d>
              <d p="bad">ignored</d>
              <comment timeMs="4500" mode="top" color="#FF0000">generic</comment>
            </i>
        """.trimIndent()
        val comments = DanmakuParser.parseComments(xml)
        assertEquals(4, comments.size)
        assertEquals(1250L, comments[0].timeMs)
        assertEquals("第一条", comments[0].text)
        assertEquals(DanmakuCommentMode.TOP, comments[1].mode)
        assertEquals(DanmakuCommentMode.BOTTOM, comments[2].mode)
        assertEquals(4500L, comments[3].timeMs)
        assertEquals(DanmakuCommentMode.TOP, comments[3].mode)
    }

    @Test
    fun parseComments_danmuApiPAndMFields() {
        val body = """
            {"count":3,"comments":[
              {"p":"12.34,5,16711680,[qiyi]","m":"顶部弹幕","cid":7},
              {"p":"3.0,4,255,[360]","m":"底部弹幕","cid":8},
              {"p":"bad","m":"ignored","cid":9}
            ]}
        """.trimIndent()
        val comments = DanmakuParser.parseComments(body)
        assertEquals(2, comments.size)
        // Comments are sorted by time: 3.0s (bottom) before 12.34s (top).
        assertEquals(3000L, comments[0].timeMs)
        assertEquals(DanmakuCommentMode.BOTTOM, comments[0].mode)
        assertEquals(0xFF, comments[0].color)
        assertEquals("底部弹幕", comments[0].text)
        assertEquals(8L, comments[0].id)
        assertEquals(12340L, comments[1].timeMs)
        assertEquals(DanmakuCommentMode.TOP, comments[1].mode)
        assertEquals(0xFF0000, comments[1].color)
        assertEquals("顶部弹幕", comments[1].text)
        assertEquals(7L, comments[1].id)
    }

    @Test
    fun parseDanmuApiMatchSearchAndBangumiResponses() {
        val matches = DanmakuParser.parseDanmuApiMatch(
            """{"isMatched":true,"matches":[{"episodeId":10038,"animeTitle":"生万物(2025)","episodeTitle":"第1集"}]}""",
            seasonNumber = 1,
            episodeNumber = 1,
        )
        assertEquals(1, matches.size)
        assertEquals("10038", matches[0].id)
        assertEquals("生万物(2025) - 第1集", matches[0].title)
        assertEquals(1, matches[0].seasonNumber)
        assertEquals(1, matches[0].episodeNumber)
        assertEquals("第1集", matches[0].episodeTitle)
        assertTrue(matches[0].fromDanmuApi)

        val animes = DanmakuParser.parseDanmuApiAnimes(
            """{"success":true,"animes":[{"animeId":6525375,"animeTitle":"剧名","source":"iqiyi"}]}""",
        )
        assertEquals("6525375", animes.single().id)
        assertEquals("iqiyi", animes.single().source)

        val episodes = DanmakuParser.parseDanmuApiEpisodes(
            """{"success":true,"bangumi":{"episodes":[
              {"episodeId":10038,"episodeTitle":"【qiyi】 第1集","episodeNumber":"1"},
              {"episodeId":10039,"episodeTitle":"第2集标题","episodeNumber":"2"}
            ]}}""",
        )
        assertEquals(2, episodes.size)
        assertEquals("10038", episodes[0].id)
        assertEquals(1, episodes[0].episodeNumber)
        assertEquals(2, episodes[1].episodeNumber)
        // Missing episodeNumber falls back to the title's episode number.
        val parsedTitle = DanmakuParser.parseDanmuApiEpisodes(
            """{"bangumi":{"episodes":[{"episodeId":"e3","episodeTitle":"第3集"}]}}""",
        )
        assertEquals(3, parsedTitle.single().episodeNumber)
    }

    @Test
    fun describeBody_reportsBranchAndFirstByteWithoutText() {
        assertEquals("branch=xml firstByte=0x3c", DanmakuParser.describeBody("<i></i>"))
        assertEquals("branch=json firstByte=0x7b", DanmakuParser.describeBody("""{"comments":[]}"""))
        assertEquals("branch=xml firstByte=0xef", DanmakuParser.describeBody("\uFEFF<i></i>"))
        assertEquals("branch=xml firstByte=0x20", DanmakuParser.describeBody("  \n<i></i>"))
        assertEquals("branch=json firstByte=none", DanmakuParser.describeBody(""))
    }

    @Test
    fun maxLimits_areApplied() {
        val many = (0 until 50).joinToString(",") { index ->
            """{"id":$index,"timeMs":${index * 10},"text":"c$index"}"""
        }
        val comments = DanmakuParser.parseComments("[$many]")
        assertEquals(50, comments.size)
        val longText = "x".repeat(900)
        val parsed = DanmakuParser.parseComments("""[{"id":1,"timeMs":1,"text":"$longText"}]""")
        assertEquals(DanmakuParser.MAX_TEXT_LENGTH, parsed.single().text.length)
    }
}
