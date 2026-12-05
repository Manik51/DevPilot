package com.example.engine.skills

import android.content.Context
import android.net.Uri
import com.example.data.local.AgentSkillEntity
import com.example.data.local.McpServerEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class ParsedSkillDoc(
    val name: String,
    val slug: String,
    val description: String,
    val triggersCsv: String,
    val allowedToolsCsv: String,
    val argumentHint: String,
    val body: String
)

data class GitHubTarget(
    val owner: String,
    val repo: String,
    val branch: String?,
    val subPath: String
)

data class SkillImportResult(
    val skills: List<AgentSkillEntity>,
    val mcpServers: List<McpServerEntity>,
    val savedReferencesCount: Int,
    val summary: String
)

/**
 * Full Claude AI / Claude Code compatible Skill & MCP Installer.
 * Supports:
 * - Any GitHub repository, subfolder, or raw SKILL.md / CLAUDE.md / AGENTS.md / README.md URL
 * - Multi-skill pack repositories (skills/ * /SKILL.md and .claude/skills/ * /SKILL.md)
 * - Full YAML frontmatter (name, description, triggers, allowed-tools, argument-hint)
 * - Supporting directories: references/, scripts/, templates/, examples/, assets/, docs/, rules/
 * - Local .md / .skill / .zip skill bundle imports via Android SAF
 * - Automatic mcp.json / .mcp.json discovery
 */
class GitHubSkillImporter(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()
) {
    private val skillsRefBase: File = File(context.filesDir, "skill_references").apply { mkdirs() }

    suspend fun importFromUrl(
        rawUrl: String,
        githubPat: String = ""
    ): Result<SkillImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = rawUrl.trim()
            require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
                "URL must start with https:// or http://"
            }

            if (cleanUrl.contains("huggingface.co", ignoreCase = true)) {
                return@runCatching importFromHuggingFaceRepo(cleanUrl)
            }

            if (cleanUrl.contains("raw.githubusercontent.com") ||
                cleanUrl.endsWith(".md", ignoreCase = true) ||
                cleanUrl.endsWith(".json", ignoreCase = true)
            ) {
                val content = fetchRawText(cleanUrl, githubPat)
                return@runCatching importFromRawDocument(cleanUrl, content)
            }

            val gh = parseGitHubUrl(cleanUrl)
                ?: throw IllegalArgumentException(
                    "Provide a GitHub repo URL (https://github.com/owner/repo), a HuggingFace URL (https://huggingface.co/...), or a direct .md / .json URL."
                )

            importFromGitHubRepo(gh, cleanUrl, githubPat)
        }
    }

    private fun importFromHuggingFaceRepo(cleanUrl: String): SkillImportResult {
        val target = com.example.engine.reach.AgentReachEngine.parseHuggingFaceUrl(cleanUrl)
            ?: throw IllegalArgumentException("Could not parse HuggingFace URL: $cleanUrl")
        val rawReadmeUrl = when (target.kind) {
            "datasets" -> "https://huggingface.co/datasets/${target.repoId}/raw/main/README.md"
            "spaces" -> "https://huggingface.co/spaces/${target.repoId}/raw/main/README.md"
            else -> "https://huggingface.co/${target.repoId}/raw/main/README.md"
        }
        val apiUrl = when (target.kind) {
            "datasets" -> "https://huggingface.co/api/datasets/${target.repoId}"
            "spaces" -> "https://huggingface.co/api/spaces/${target.repoId}"
            else -> "https://huggingface.co/api/models/${target.repoId}"
        }
        val readme = runCatching { fetchRawText(rawReadmeUrl, "") }.getOrDefault("")
        val metaJson = runCatching { JSONObject(fetchRawText(apiUrl, "")) }.getOrNull()
        val pipelineTag = metaJson?.optString("pipeline_tag").orEmpty()
        val slug = sanitize(target.repoId.replace("/", "-")).take(40)
        val skillName = target.repoId.substringAfter("/")
        val promptBody = buildString {
            append("# HuggingFace ${target.kind.uppercase()}: ${target.repoId}\n")
            if (pipelineTag.isNotBlank()) append("Task: $pipelineTag\n")
            append("Source: $cleanUrl\n")
            append("Inference API: https://api-inference.huggingface.co/models/${target.repoId}\n\n")
            if (readme.isNotBlank()) {
                append(readme.take(8000))
            } else {
                append("Use this HuggingFace ${target.kind} resource cleanly in the active workspace.")
            }
        }
        val skill = AgentSkillEntity(
            id = "hf_${slug}_${UUID.randomUUID().toString().take(4)}",
            name = "HF: $skillName",
            slug = slug,
            description = "HuggingFace ${target.kind} (${target.repoId})${if (pipelineTag.isNotBlank()) " · $pipelineTag" else ""}",
            triggersCsv = "$slug,${skillName.lowercase()},huggingface,${pipelineTag.lowercase()}".trimEnd(','),
            systemPrompt = promptBody,
            allowedToolsCsv = "",
            sourceUrl = cleanUrl,
            enabled = true
        )
        return SkillImportResult(
            skills = listOf(skill),
            mcpServers = emptyList(),
            savedReferencesCount = 0,
            summary = "Installed HuggingFace ${target.kind} '${target.repoId}' as skill /${skill.slug}"
        )
    }

    /**
     * Imports a local Claude Skill file (.md, .skill, or .zip archive containing SKILL.md + references/scripts).
     */
    suspend fun importFromLocalUri(
        uri: Uri,
        displayName: String
    ): Result<SkillImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val lower = displayName.lowercase()
            if (lower.endsWith(".zip") || lower.endsWith(".skill")) {
                val installedSkills = mutableListOf<AgentSkillEntity>()
                val installedMcps = mutableListOf<McpServerEntity>()
                val refDirName = sanitize(displayName.substringBeforeLast(".") + "_" + UUID.randomUUID().toString().take(4))
                val targetFolder = File(skillsRefBase, refDirName).apply { mkdirs() }
                var refCount = 0
                val savedRefPaths = mutableListOf<String>()
                val skillDocs = mutableListOf<Pair<String, String>>()

                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ZipInputStream(stream).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val entryPath = entry.name.trimStart('/')
                                val fileName = entryPath.substringAfterLast("/")
                                val text = zis.bufferedReader(Charsets.UTF_8).readText().take(28_000)
                                when {
                                    fileName.equals("SKILL.md", true) ||
                                        fileName.equals("CLAUDE.md", true) ||
                                        fileName.equals("AGENTS.md", true) -> {
                                        val folderLabel = entryPath.substringBeforeLast("/", "")
                                            .substringAfterLast("/")
                                            .ifBlank { displayName.substringBeforeLast(".") }
                                        skillDocs.add(folderLabel to text)
                                    }
                                    fileName.lowercase() in setOf("mcp.json", ".mcp.json", "mcp_config.json") -> {
                                        installedMcps.addAll(parseMcpJsonConfig(text))
                                    }
                                    fileName.endsWith(".md", true) ||
                                        fileName.endsWith(".txt", true) ||
                                        fileName.endsWith(".json", true) ||
                                        fileName.endsWith(".sh", true) ||
                                        fileName.endsWith(".py", true) ||
                                        fileName.endsWith(".js", true) -> {
                                        val safeRel = sanitizeRelativePath(entryPath)
                                        if (safeRel.isNotBlank()) {
                                            val outFile = File(targetFolder, safeRel).canonicalFile
                                            if (outFile.path.startsWith(targetFolder.canonicalPath + File.separator)) {
                                                outFile.parentFile?.mkdirs()
                                                outFile.writeText(text, Charsets.UTF_8)
                                                savedRefPaths.add(safeRel)
                                                refCount++
                                            }
                                        }
                                    }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                } ?: throw IOException("Unable to read selected skill bundle")

                for ((fallbackName, md) in skillDocs) {
                    val parsed = parseSkillMarkdown(md, fallbackName)
                    val id = "skill_${sanitize(parsed.slug)}_${UUID.randomUUID().toString().take(4)}"
                    val refNote = if (savedRefPaths.isNotEmpty()) {
                        "\n\nBundled skill assets (read via read_skill_reference with skill_ref_dir='$refDirName'): ${savedRefPaths.take(15).joinToString(", ")}"
                    } else ""
                    installedSkills.add(
                        AgentSkillEntity(
                            id = id,
                            name = parsed.name,
                            slug = parsed.slug,
                            description = parsed.description,
                            triggersCsv = parsed.triggersCsv,
                            systemPrompt = (parsed.body.take(11_000) + refNote).trim(),
                            allowedToolsCsv = parsed.allowedToolsCsv.ifBlank { ALL_TOOLS_CSV },
                            argumentHint = parsed.argumentHint,
                            enabled = true,
                            isBuiltIn = false,
                            sourceUrl = "local://$displayName",
                            referencesDir = if (savedRefPaths.isNotEmpty()) refDirName else ""
                        )
                    )
                }

                if (installedSkills.isEmpty() && installedMcps.isEmpty()) {
                    throw IOException("No SKILL.md, CLAUDE.md, or mcp.json found inside $displayName")
                }

                SkillImportResult(
                    skills = installedSkills,
                    mcpServers = installedMcps,
                    savedReferencesCount = refCount,
                    summary = "Installed ${installedSkills.size} skill(s) from $displayName" +
                        if (refCount > 0) " (+$refCount bundled file(s))" else ""
                )
            } else {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    ?: throw IOException("Unable to read selected file")
                importFromRawDocument("local://$displayName", text)
            }
        }
    }

    fun parseMcpJsonConfig(jsonText: String): List<McpServerEntity> {
        val result = mutableListOf<McpServerEntity>()
        val root = runCatching { JSONObject(jsonText.trim()) }.getOrNull() ?: return emptyList()
        val serversObj = root.optJSONObject("mcpServers") ?: root.optJSONObject("servers") ?: root
        val keys = serversObj.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val entry = serversObj.optJSONObject(name) ?: continue
            val url = entry.optString("url")
                .ifBlank { entry.optString("endpoint") }
                .ifBlank { entry.optString("serverUrl") }
            if (url.startsWith("http://") || url.startsWith("https://")) {
                val id = "mcp_${sanitize(name)}_${UUID.randomUUID().toString().take(4)}"
                result.add(
                    McpServerEntity(
                        id = id,
                        name = name,
                        endpointUrl = url,
                        secretRef = "mcp_$id",
                        authHeaderName = "Authorization",
                        enabled = true,
                        lastStatus = "Imported from config (tap Sync Tools)"
                    )
                )
            }
        }
        return result
    }

    fun readSkillReference(referencesDirName: String, relativeFile: String): Result<String> {
        return runCatching {
            val dir = File(skillsRefBase, sanitize(referencesDirName)).canonicalFile
            val target = File(dir, relativeFile.trim().removePrefix("/")).canonicalFile
            require(target.path.startsWith(dir.path + File.separator)) {
                "Access denied: reference path escapes skill directory"
            }
            require(target.exists() && target.isFile) { "Reference not found: $relativeFile" }
            target.readText(Charsets.UTF_8)
        }
    }

    fun listSkillReferences(referencesDirName: String): List<String> {
        if (referencesDirName.isBlank()) return emptyList()
        val dir = File(skillsRefBase, sanitize(referencesDirName)).canonicalFile
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val prefix = dir.path + File.separator
        return dir.walkTopDown()
            .filter { it.isFile }
            .map { it.canonicalPath.removePrefix(prefix) }
            .sorted()
            .toList()
    }

    private fun importFromRawDocument(sourceUrl: String, content: String): SkillImportResult {
        if (sourceUrl.endsWith(".json", ignoreCase = true) || content.trim().startsWith("{")) {
            val mcps = parseMcpJsonConfig(content)
            if (mcps.isNotEmpty()) {
                return SkillImportResult(
                    skills = emptyList(),
                    mcpServers = mcps,
                    savedReferencesCount = 0,
                    summary = "Imported ${mcps.size} MCP server(s) from $sourceUrl"
                )
            }
        }
        val fallbackName = sourceUrl.substringAfterLast("/").removeSuffix(".md").ifBlank { "Imported Skill" }
        val parsed = parseSkillMarkdown(content, fallbackName)
        val skillId = "skill_${sanitize(parsed.slug)}_${UUID.randomUUID().toString().take(4)}"
        val entity = AgentSkillEntity(
            id = skillId,
            name = parsed.name,
            slug = parsed.slug,
            description = parsed.description,
            triggersCsv = parsed.triggersCsv,
            systemPrompt = parsed.body.take(12_000),
            allowedToolsCsv = parsed.allowedToolsCsv.ifBlank { ALL_TOOLS_CSV },
            argumentHint = parsed.argumentHint,
            enabled = true,
            isBuiltIn = false,
            sourceUrl = sourceUrl
        )
        return SkillImportResult(
            skills = listOf(entity),
            mcpServers = emptyList(),
            savedReferencesCount = 0,
            summary = "Installed skill '${entity.name}' (/${entity.slug})"
        )
    }

    private fun importFromGitHubRepo(
        gh: GitHubTarget,
        originalUrl: String,
        githubPat: String
    ): SkillImportResult {
        val entries = fetchGitHubContents(gh.owner, gh.repo, gh.subPath, gh.branch, githubPat)
        val installedSkills = mutableListOf<AgentSkillEntity>()
        val installedMcps = mutableListOf<McpServerEntity>()
        var refCount = 0

        // 1. Discover MCP configs
        entries.filter {
            it.type == "file" && it.name.lowercase() in setOf("mcp.json", ".mcp.json", "mcp_config.json")
        }.forEach { mcpFile ->
            if (mcpFile.downloadUrl.isNotBlank()) {
                runCatching {
                    installedMcps.addAll(parseMcpJsonConfig(fetchRawText(mcpFile.downloadUrl, githubPat)))
                }
            }
        }

        // 2. Discover Claude Skill supporting directories (references, scripts, templates, examples, assets, docs, rules)
        val refDirName = sanitize("${gh.owner}_${gh.repo}_${gh.subPath}".ifBlank { gh.repo })
        val supportingDirs = setOf("references", "scripts", "templates", "examples", "assets", "docs", "prompts", "rules")
        val savedRefs = mutableListOf<String>()
        entries.filter { it.type == "dir" && it.name.lowercase() in supportingDirs }.forEach { subDir ->
            runCatching {
                val files = fetchGitHubContents(gh.owner, gh.repo, subDir.path, gh.branch, githubPat)
                    .filter { it.type == "file" }
                    .take(10)
                val targetFolder = File(skillsRefBase, refDirName).apply { mkdirs() }
                for (rf in files) {
                    if (rf.downloadUrl.isNotBlank()) {
                        val text = fetchRawText(rf.downloadUrl, githubPat).take(24_000)
                        val relPath = "${sanitize(subDir.name)}/${sanitizeFileName(rf.name)}"
                        val outFile = File(targetFolder, relPath)
                        outFile.parentFile?.mkdirs()
                        outFile.writeText(text, Charsets.UTF_8)
                        savedRefs.add(relPath)
                        refCount++
                    }
                }
            }
        }

        // 3. Primary SKILL.md / CLAUDE.md / AGENTS.md / PROMPT.md / README.md
        val primaryPriority = listOf("SKILL.md", "CLAUDE.md", "AGENTS.md", "PROMPT.md", "README.md")
        val primaryEntry = primaryPriority.firstNotNullOfOrNull { targetName ->
            entries.firstOrNull { it.type == "file" && it.name.equals(targetName, ignoreCase = true) }
        }

        if (primaryEntry != null && primaryEntry.downloadUrl.isNotBlank()) {
            val md = fetchRawText(primaryEntry.downloadUrl, githubPat)
            val fallbackName = gh.subPath.substringAfterLast("/").ifBlank { gh.repo }
            val parsed = parseSkillMarkdown(md, fallbackName)
            val id = "skill_${sanitize(parsed.slug)}_${UUID.randomUUID().toString().take(4)}"
            val refNote = if (savedRefs.isNotEmpty()) {
                "\n\nBundled skill assets (read via read_skill_reference with skill_ref_dir='$refDirName'): ${savedRefs.joinToString(", ")}"
            } else ""
            installedSkills.add(
                AgentSkillEntity(
                    id = id,
                    name = parsed.name,
                    slug = parsed.slug,
                    description = parsed.description,
                    triggersCsv = parsed.triggersCsv,
                    systemPrompt = (parsed.body.take(11_000) + refNote).trim(),
                    allowedToolsCsv = parsed.allowedToolsCsv.ifBlank { ALL_TOOLS_CSV },
                    argumentHint = parsed.argumentHint,
                    enabled = true,
                    isBuiltIn = false,
                    sourceUrl = originalUrl,
                    referencesDir = if (savedRefs.isNotEmpty()) refDirName else ""
                )
            )
        }

        // 4. Multi-skill pack directories (skills/*/SKILL.md or .claude/skills/*/SKILL.md)
        entries.filter { it.type == "dir" && it.name.lowercase() in setOf("skills", ".claude") }.forEach { container ->
            runCatching {
                val subPath = if (container.name == ".claude") "${container.path}/skills" else container.path
                val childDirs = fetchGitHubContents(gh.owner, gh.repo, subPath, gh.branch, githubPat)
                    .filter { it.type == "dir" }
                    .take(8)
                for (child in childDirs) {
                    val childFiles = runCatching {
                        fetchGitHubContents(gh.owner, gh.repo, child.path, gh.branch, githubPat)
                    }.getOrDefault(emptyList())
                    val skillMd = childFiles.firstOrNull { it.name.equals("SKILL.md", ignoreCase = true) }
                    if (skillMd != null && skillMd.downloadUrl.isNotBlank()) {
                        val md = fetchRawText(skillMd.downloadUrl, githubPat)
                        val parsed = parseSkillMarkdown(md, child.name)
                        if (installedSkills.none { it.slug.equals(parsed.slug, ignoreCase = true) }) {
                            val id = "skill_${sanitize(parsed.slug)}_${UUID.randomUUID().toString().take(4)}"
                            installedSkills.add(
                                AgentSkillEntity(
                                    id = id,
                                    name = parsed.name,
                                    slug = parsed.slug,
                                    description = parsed.description,
                                    triggersCsv = parsed.triggersCsv,
                                    systemPrompt = parsed.body.take(11_000),
                                    allowedToolsCsv = parsed.allowedToolsCsv.ifBlank { ALL_TOOLS_CSV },
                                    argumentHint = parsed.argumentHint,
                                    enabled = true,
                                    isBuiltIn = false,
                                    sourceUrl = "$originalUrl/${child.path}"
                                )
                            )
                        }
                    }
                }
            }
        }

        if (installedSkills.isEmpty() && installedMcps.isEmpty()) {
            throw IOException("No SKILL.md, CLAUDE.md, README.md, or mcp.json found at $originalUrl")
        }

        val summary = buildString {
            if (installedSkills.isNotEmpty()) {
                append("Installed ${installedSkills.size} skill(s): ${installedSkills.joinToString(", ") { "${it.name} (/${it.slug})" }}")
            }
            if (refCount > 0) append(" + $refCount resource file(s)")
            if (installedMcps.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append("Imported ${installedMcps.size} MCP server(s)")
            }
        }
        return SkillImportResult(installedSkills, installedMcps, refCount, summary)
    }

    private fun fetchGitHubContents(
        owner: String,
        repo: String,
        path: String,
        branch: String?,
        githubPat: String
    ): List<GitHubContentEntry> {
        val cleanPath = path.trim('/')
        val urlBuilder = StringBuilder("https://api.github.com/repos/$owner/$repo/contents")
        if (cleanPath.isNotEmpty()) urlBuilder.append("/$cleanPath")
        if (!branch.isNullOrBlank()) urlBuilder.append("?ref=$branch")

        val reqBuilder = Request.Builder()
            .url(urlBuilder.toString())
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DevPilot/1.0")
        if (githubPat.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $githubPat")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("GitHub fetch failed (${resp.code}): ${body.take(160)}")
            val trimmed = body.trim()
            if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                return listOf(
                    GitHubContentEntry(
                        name = obj.optString("name"),
                        path = obj.optString("path"),
                        type = obj.optString("type", "file"),
                        downloadUrl = obj.optString("download_url")
                    )
                )
            }
            val arr = JSONArray(trimmed)
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        GitHubContentEntry(
                            name = obj.optString("name"),
                            path = obj.optString("path"),
                            type = obj.optString("type"),
                            downloadUrl = obj.optString("download_url")
                        )
                    )
                }
            }
        }
    }

    private fun fetchRawText(url: String, githubPat: String): String {
        val reqBuilder = Request.Builder().url(url).header("User-Agent", "DevPilot/1.0")
        if (githubPat.isNotBlank() && (url.contains("github.com") || url.contains("githubusercontent.com"))) {
            reqBuilder.header("Authorization", "Bearer $githubPat")
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching $url")
            return body
        }
    }

    private data class GitHubContentEntry(
        val name: String,
        val path: String,
        val type: String,
        val downloadUrl: String
    )

    companion object {
        private const val ALL_TOOLS_CSV =
            "inspect_apk,write_file,read_file,list_files,run_terminal,generate_pdf,scaffold_android_apk,export_zip,browse_url,install_skill_from_url,activate_skill,read_skill_reference,github_push_and_build,slack_notify,workspace_action,mcp_call"

        fun parseGitHubUrl(url: String): GitHubTarget? {
            val clean = url.trim().removeSuffix(".git").removeSuffix("/")
            val regex = Regex("""^https?://(?:www\.)?github\.com/([^/]+)/([^/]+)(?:/(?:tree|blob)/([^/]+)(?:/(.*))?)?$""")
            val match = regex.find(clean) ?: return null
            return GitHubTarget(
                owner = match.groupValues[1],
                repo = match.groupValues[2],
                branch = match.groupValues[3].ifBlank { null },
                subPath = match.groupValues[4].trim('/')
            )
        }

        fun parseSkillMarkdown(markdown: String, fallbackName: String): ParsedSkillDoc {
            val normalized = markdown.replace("\r\n", "\n").trim()
            var name = fallbackName.replace('-', ' ').replace('_', ' ').trim()
                .replaceFirstChar { it.uppercase() }
            var description = ""
            var triggers = ""
            var allowedTools = ""
            var argumentHint = ""
            var body = normalized

            if (normalized.startsWith("---\n")) {
                val endIdx = normalized.indexOf("\n---", startIndex = 4)
                if (endIdx > 4) {
                    val frontmatter = normalized.substring(4, endIdx)
                    body = normalized.substring(endIdx + 4).trim()
                    var currentKey = ""
                    val descBuilder = StringBuilder()
                    for (line in frontmatter.lines()) {
                        val trimmed = line.trim()
                        when {
                            line.startsWith("name:") -> {
                                currentKey = "name"
                                val v = line.substringAfter("name:").trim().trim('"', '\'')
                                if (v.isNotBlank()) name = v
                            }
                            line.startsWith("description:") -> {
                                currentKey = "description"
                                val v = line.substringAfter("description:").trim().trim('"', '\'', '>', '|')
                                if (v.isNotBlank()) descBuilder.append(v)
                            }
                            line.startsWith("triggers:") -> {
                                currentKey = "triggers"
                                val v = line.substringAfter("triggers:").trim().trim('[', ']', '"', '\'')
                                if (v.isNotBlank()) triggers = v
                            }
                            line.startsWith("allowed-tools:") -> {
                                currentKey = "allowed-tools"
                                allowedTools = line.substringAfter("allowed-tools:").trim().trim('[', ']', '"', '\'')
                            }
                            line.startsWith("argument-hint:") -> {
                                currentKey = "argument-hint"
                                argumentHint = line.substringAfter("argument-hint:").trim().trim('"', '\'')
                            }
                            (line.startsWith("  ") || line.startsWith("\t")) && currentKey == "description" -> {
                                if (descBuilder.isNotEmpty()) descBuilder.append(" ")
                                descBuilder.append(trimmed)
                            }
                            line.contains(":") && !line.startsWith(" ") -> currentKey = ""
                        }
                    }
                    description = descBuilder.toString().trim()
                }
            }

            if (description.isBlank()) {
                val firstHeading = body.lines().firstOrNull { it.trim().startsWith("# ") }?.removePrefix("# ")?.trim()
                val firstPara = body.lines().firstOrNull {
                    val t = it.trim()
                    t.length > 24 && !t.startsWith("#") && !t.startsWith("```") && !t.startsWith("!")
                }?.trim()
                if (!firstHeading.isNullOrBlank() && name.equals(fallbackName, ignoreCase = true)) {
                    name = firstHeading.take(48)
                }
                description = firstPara?.take(180) ?: "Claude-compatible skill: $name"
            }

            val slug = name.lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(32)
                .ifBlank { "skill" }

            if (triggers.isBlank()) {
                val tokens = (name + " " + description)
                    .lowercase()
                    .replace(Regex("[^a-z0-9\\s]"), " ")
                    .split(Regex("\\s+"))
                    .filter { it.length >= 3 && it !in STOP_WORDS }
                    .distinct()
                    .take(8)
                triggers = tokens.joinToString(",")
            }

            return ParsedSkillDoc(
                name = name.take(54),
                slug = slug,
                description = description.take(220),
                triggersCsv = triggers,
                allowedToolsCsv = allowedTools,
                argumentHint = argumentHint,
                body = body.ifBlank { normalized }
            )
        }

        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "into", "your", "when", "use", "using", "skill", "imported"
        )

        private fun sanitize(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9_-]"), "_").replace(Regex("_+"), "_").trim('_').take(36)

        private fun sanitizeFileName(raw: String): String =
            raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)

        private fun sanitizeRelativePath(raw: String): String {
            val segments = raw.split("/").filter { it.isNotBlank() && it != "." && it != ".." }
            return segments.joinToString("/") { sanitizeFileName(it) }
        }
    }
}
