package com.neko.tv.core.danmaku

import org.junit.Assert.assertEquals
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
