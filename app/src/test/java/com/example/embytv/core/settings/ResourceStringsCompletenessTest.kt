package com.example.embytv.core.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static resource audit: every locale must define every base key with identical format
 * placeholders so switching language never silently falls back to Chinese or crashes formatting.
 */
class ResourceStringsCompletenessTest {

    private val locales = listOf("values-en", "values-zh-rTW", "values-ja")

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

    private fun placeholders(value: String): List<String> =
        Regex("%%(?:\\d+\\$)?[sd]?|%(?:\\d+\\$)?[sd]").findAll(value).map { it.value }.sorted().toList()

    @Test
    fun allLocalesDefineEveryBaseKeyWithMatchingPlaceholders() {
        val baseDir = resDir()
        val base = parseStrings(File(baseDir, "values/strings.xml"))
        assertTrue("Base strings unexpectedly small", base.size > 400)

        locales.forEach { locale ->
            val file = File(baseDir, "$locale/strings.xml")
            assertTrue("Missing locale file $locale", file.isFile)
            val translated = parseStrings(file)
            val missing = base.keys - translated.keys
            val extra = translated.keys - base.keys
            assertEquals("Missing keys in $locale: $missing", emptySet<String>(), missing)
            assertEquals("Unexpected keys in $locale: $extra", emptySet<String>(), extra)
            base.forEach { (key, baseValue) ->
                assertEquals(
                    "Placeholder mismatch for $locale:$key",
                    placeholders(baseValue),
                    placeholders(translated.getValue(key)),
                )
            }
        }
    }

    @Test
    fun englishLocaleHasNoUnexpectedCjkFallbackText() {
        val resDir = resDir()
        val english = parseStrings(File(resDir, "values-en/strings.xml"))
        val allowedNativeLanguageLabels = setOf("简体中文", "繁體中文", "日本語")
        val cjk = Regex("[\\u4E00-\\u9FFF]")
        english.forEach { (key, value) ->
            if (value in allowedNativeLanguageLabels) return@forEach
            // Product/language labels may keep native script words only for language names.
            if (key.startsWith("settings_language_")) return@forEach
            assertFalse(
                "English string $key still contains CJK text: $value",
                cjk.containsMatchIn(value),
            )
        }
    }
}
