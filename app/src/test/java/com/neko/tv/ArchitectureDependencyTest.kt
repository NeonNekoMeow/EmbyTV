package com.neko.tv

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the layering rules from AGENTS.md: `core` never depends on `feature`, and feature
 * packages never depend on each other (navigation wires callbacks between features).
 */
class ArchitectureDependencyTest {

    private data class SourceFile(
        val path: String,
        val packageName: String,
        val imports: List<String>,
        val code: String,
    )

    private fun sourceRoot(): File {
        val candidates = listOf(
            File("src/main/java/com/neko/tv"),
            File("app/src/main/java/com/neko/tv"),
            File("../app/src/main/java/com/neko/tv"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Cannot locate source root from ${File(".").absolutePath}")
    }

    private fun loadSources(): List<SourceFile> {
        val root = sourceRoot()
        return root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { file ->
                val text = file.readText()
                val packageName = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
                    .find(text)?.groupValues?.get(1).orEmpty()
                val imports = Regex("""^import\s+([\w.]+)""", RegexOption.MULTILINE)
                    .findAll(text).map { it.groupValues[1] }.toList()
                val code = text.lineSequence()
                    .filterNot { line ->
                        val trimmed = line.trimStart()
                        trimmed.startsWith("//") ||
                            trimmed.startsWith("*") ||
                            trimmed.startsWith("/*") ||
                            trimmed.startsWith("package ") ||
                            trimmed.startsWith("import ")
                    }
                    .joinToString("\n")
                SourceFile(file.relativeTo(root).path, packageName, imports, code)
            }
            .toList()
    }

    private val fullyQualifiedReference =
        Regex("""com\.neko\.tv\.feature\.[A-Za-z_][\w.]*""")

    @Test
    fun coreDoesNotDependOnFeatureLayer() {
        val violations = loadSources()
            .filter { it.packageName.startsWith("com.neko.tv.core") }
            .flatMap { source ->
                val imported = source.imports.filter { it.startsWith("com.neko.tv.feature.") }
                val fqn = fullyQualifiedReference.findAll(source.code).map { it.value }.toList()
                (imported + fqn).distinct().map { "${source.path} -> $it" }
            }
        assertTrue(
            "core must not depend on feature:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun featuresDoNotDependOnEachOther() {
        val violations = loadSources()
            .filter { it.packageName.startsWith("com.neko.tv.feature.") }
            .flatMap { source ->
                val owner = source.packageName
                    .removePrefix("com.neko.tv.feature.")
                    .substringBefore('.')
                val references = source.imports +
                    fullyQualifiedReference.findAll(source.code).map { it.value }.toList()
                references.mapNotNull { reference ->
                    if (!reference.startsWith("com.neko.tv.feature.")) return@mapNotNull null
                    val target = reference
                        .removePrefix("com.neko.tv.feature.")
                        .substringBefore('.')
                    if (target == owner) null else {
                        "${source.path} ($owner -> $target): $reference"
                    }
                }.distinct()
            }
        assertTrue(
            "features must not depend on each other:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
