package com.example.engine.context

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class CodeGraphNode(
    val relativePath: String,
    val language: String,
    val symbols: List<String>,
    val references: List<String>
)

/**
 * Pure Kotlin, zero-token deterministic Codebase Knowledge Graph inspired by Graphify-Labs/graphify.
 * Maps workspace files -> classes/functions/composables/routes -> imports & cross-file edges
 * so DevPilot navigates multi-file projects accurately without burning tokens reading every file.
 */
class CodeGraphEngine {

    private val codeExtensions = setOf("kt", "java", "js", "ts", "jsx", "tsx", "html", "css", "py", "xml", "json", "md")

    suspend fun indexWorkspace(rootDir: File): List<CodeGraphNode> = withContext(Dispatchers.IO) {
        if (!rootDir.exists()) return@withContext emptyList()
        val nodes = mutableListOf<CodeGraphNode>()
        rootDir.walkTopDown()
            .filter { it.isFile && it.length() < 250_000L }
            .filter { it.extension.lowercase() in codeExtensions }
            .take(60)
            .forEach { file ->
                val rel = file.relativeTo(rootDir).path.replace("\\", "/")
                val text = runCatching { file.readText() }.getOrDefault("")
                nodes.add(parseFileNode(rel, file.extension.lowercase(), text))
            }
        nodes
    }

    suspend fun buildCompactGraphSummary(rootDir: File): String {
        val nodes = indexWorkspace(rootDir)
        if (nodes.isEmpty()) return "Workspace graph: empty (no code files yet)."
        val sb = StringBuilder("Code Knowledge Graph (${nodes.size} files):\n")
        nodes.take(18).forEach { n ->
            val symStr = if (n.symbols.isEmpty()) "assets/config" else n.symbols.take(6).joinToString(", ")
            val refStr = if (n.references.isEmpty()) "" else " -> [${n.references.take(4).joinToString(", ")}]"
            sb.append("- ${n.relativePath} ($symStr)$refStr\n")
        }
        return sb.toString().trim()
    }

    suspend fun queryGraph(rootDir: File, query: String): String {
        val q = query.trim().lowercase()
        val nodes = indexWorkspace(rootDir)
        if (nodes.isEmpty()) return "No indexed code files in sandbox yet."
        val matched = nodes.filter { n ->
            n.relativePath.lowercase().contains(q) ||
                n.symbols.any { it.lowercase().contains(q) } ||
                n.references.any { it.lowercase().contains(q) }
        }
        if (matched.isEmpty()) {
            return "No direct graph match for '$query'. Indexed files: ${nodes.take(12).joinToString(", ") { it.relativePath }}"
        }
        return buildString {
            append("Graphify Query '$query' (${matched.size} node(s)):\n")
            matched.take(10).forEach { n ->
                append("• ${n.relativePath}\n")
                if (n.symbols.isNotEmpty()) append("  Symbols: ${n.symbols.take(10).joinToString(", ")}\n")
                if (n.references.isNotEmpty()) append("  Edges: ${n.references.take(8).joinToString(", ")}\n")
            }
        }.trim()
    }

    private fun parseFileNode(relPath: String, ext: String, text: String): CodeGraphNode {
        val symbols = mutableListOf<String>()
        val refs = mutableListOf<String>()

        when (ext) {
            "kt", "java" -> {
                Regex("(?:class|interface|object|enum class|fun)\\s+([A-Za-z_][A-Za-z0-9_]*)").findAll(text)
                    .forEach { symbols.add(it.groupValues[1]) }
                Regex("import\\s+([A-Za-z0-9_.]+)").findAll(text)
                    .map { it.groupValues[1].substringAfterLast(".") }
                    .filter { it != "*" }
                    .forEach { refs.add(it) }
            }
            "js", "ts", "jsx", "tsx" -> {
                Regex("(?:function|class|const|let)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*(?:=|\\()").findAll(text)
                    .forEach { symbols.add(it.groupValues[1]) }
                Regex("(?:import\\s+.*?from\\s+['\"]([^'\"]+)['\"]|require\\(['\"]([^'\"]+)['\"]\\))").findAll(text)
                    .forEach { m -> refs.add(m.groupValues[1].ifBlank { m.groupValues[2] }) }
            }
            "html" -> {
                Regex("id=[\"']([^\"']+)[\"']").findAll(text).take(8).forEach { symbols.add("#${it.groupValues[1]}") }
                Regex("(?:src|href)=[\"']([^\"'#]+\\.(?:js|css|html|png|svg))[\"']").findAll(text)
                    .forEach { refs.add(it.groupValues[1]) }
            }
            "py" -> {
                Regex("(?:def|class)\\s+([A-Za-z_][A-Za-z0-9_]*)").findAll(text)
                    .forEach { symbols.add(it.groupValues[1]) }
                Regex("(?:import|from)\\s+([A-Za-z0-9_.]+)").findAll(text)
                    .forEach { refs.add(it.groupValues[1]) }
            }
            "md" -> {
                Regex("^#{1,2}\\s+(.+)$", RegexOption.MULTILINE).findAll(text).take(6)
                    .forEach { symbols.add(it.groupValues[1].trim().take(36)) }
            }
        }

        return CodeGraphNode(
            relativePath = relPath,
            language = ext,
            symbols = symbols.distinct().take(15),
            references = refs.distinct().take(12)
        )
    }
}
