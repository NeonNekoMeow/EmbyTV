package com.neko.tv.core.danmaku

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DanmakuCacheStoreTest {

    private val dir: File = Files.createTempDirectory("danmaku-cache-test").toFile()

    @Test
    fun putGetClear_andItemCandidateIsolation() = runBlocking {
        val store = FileDanmakuCacheStore(dir)
        val comments = listOf(
            DanmakuComment(1, 1000, "hello", DanmakuCommentMode.TOP, 0xFF0000, 24, 9),
            DanmakuComment(2, 2000, "world", DanmakuCommentMode.BOTTOM, 0x00FF00, 20, null),
        )
        store.put("item-1", "cand-1", comments)
        assertEquals(comments, store.get("item-1", "cand-1"))
        assertNull(store.get("item-1", "cand-2"))
        assertNull(store.get("item-2", "cand-1"))
        store.clear()
        assertNull(store.get("item-1", "cand-1"))
    }

    @Test
    fun corruptFile_isDeletedAndReturnsNull() = runBlocking {
        val store = FileDanmakuCacheStore(dir)
        store.put("item-1", "cand-1", listOf(DanmakuComment(1, 100, "x")))
        val file = dir.listFiles()?.single { it.name.endsWith(".json") }!!
        file.writeText("not json")
        assertNull(store.get("item-1", "cand-1"))
        assertFalseExists(file)
    }

    private fun assertFalseExists(file: File) {
        org.junit.Assert.assertFalse(file.exists())
    }

    @Test
    fun evictsOldestBeyondMaxEntries() = runBlocking {
        val store = FileDanmakuCacheStore(dir, maxEntries = 2)
        store.put("item", "cand-1", listOf(DanmakuComment(1, 100, "1")))
        Thread.sleep(10)
        store.put("item", "cand-2", listOf(DanmakuComment(2, 200, "2")))
        Thread.sleep(10)
        store.put("item", "cand-3", listOf(DanmakuComment(3, 300, "3")))
        assertEquals(2, dir.listFiles()!!.count { it.name.endsWith(".json") })
        assertNull(store.get("item", "cand-1"))
        assertEquals(1, store.get("item", "cand-3")?.size)
    }
}
