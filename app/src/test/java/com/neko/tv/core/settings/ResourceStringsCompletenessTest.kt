package com.neko.tv.core.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static resource audit: the app ships only Simplified Chinese resources, so there must be no
 * localized `values-*` string files and no leftover language-switching settings/copy keys.
 */
class ResourceStringsCompletenessTest {

    private fun resDir(): File {
        val candidates = listOf(
            File("src/main/res"),
            File("app/src/main/res"),
            File("../app/src/main/res"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Cannot locate res directory from ${File(".").absolutePath}")
    }

    private fun parseStrings(file: File): Map<String, String> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        val document = factory.newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as org.w3c.dom.Element
            val name = element.getAttribute("name")
            val value = element.textContent.orEmpty()
            assertTrue("Duplicate string key $name in ${file.parentFile.name}", map[name] == null)
            map[name] = value
        }
        return map
    }

    @Test
    fun onlySimplifiedChineseStringsExist() {
        val baseDir = resDir()
        val base = parseStrings(File(baseDir, "values/strings.xml"))
        assertTrue("Base strings unexpectedly small", base.size > 400)

        val localized = baseDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values-") }
            .filter { File(it, "strings.xml").isFile }
            .map { it.name }
            .sorted()
        assertEquals("Only Simplified Chinese values/strings.xml should remain", emptyList<String>(), localized)
    }

    @Test
    fun noLanguageSwitchingKeysRemain() {
        val base = parseStrings(File(resDir(), "values/strings.xml"))
        assertTrue(
            "Language switching strings should be removed",
            base.keys.none { it.startsWith("settings_language_") },
        )
    }
}
