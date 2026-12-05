package com.example.engine.harness

import com.example.data.local.AgentSkillEntity
import com.example.data.local.ApiProviderEntity
import com.example.data.local.HarnessLessonEntity
import com.example.engine.llm.LlmMessage
import com.example.engine.llm.UniversalLlmClient
import com.example.engine.sandbox.WorkspaceSandbox
import org.json.JSONObject
import java.util.UUID

/**
 * Result of an objective on-device Sandbox Probe (zero LLM tokens required).
 */
data class SandboxProbeReport(
    val score: Int,
    val domain: String,
    val checkedFiles: List<String>,
    val passedChecks: List<String>,
    val issues: List<String>
) {
    val needsRepair: Boolean get() = checkedFiles.isNotEmpty() && issues.isNotEmpty() && score < 82
}

/**
 * Outcome of optimizing an AgentSkill via Harness² Propose → Probe → Compose.
 */
data class SkillOptimizationResult(
    val success: Boolean,
    val upgradedSkill: AgentSkillEntity? = null,
    val learnedLesson: HarnessLessonEntity? = null,
    val beforeScore: Int = 0,
    val afterScore: Int = 0,
    val summary: String = ""
)

/**
 * Native Kotlin implementation of Google Research's Harness²
 * ("Recursive Agent Harnessing for an Open World" — Propose → Probe → Compose).
 *
 * Runs 100% locally on Android with zero cloud servers:
 * 1. Task-Level Recursion: Injects learned harness playbooks, probes generated files in the
 *    local workspace sandbox, and automatically repairs detected issues before returning.
 * 2. Harnessing-Level Recursion: Distills verified fixes into persistent HarnessLessonEntity
 *    rules and upgrades installed AgentSkills over time — without retraining any LLM.
 */
class HarnessEngine(
    private val workspaceSandbox: WorkspaceSandbox,
    private val llmClient: UniversalLlmClient
) {

    /**
     * Selects up to [maxLessons] enabled Harness² lessons relevant to the current prompt,
     * task domain, or active skills.
     */
    fun selectRelevantLessons(
        prompt: String,
        allLessons: List<HarnessLessonEntity>,
        activeSkills: List<AgentSkillEntity>,
        hasVisionImages: Boolean = false,
        maxLessons: Int = 4
    ): List<HarnessLessonEntity> {
        val enabled = allLessons.filter { it.enabled }
        if (enabled.isEmpty()) return emptyList()

        val lower = prompt.lowercase()
        val domain = inferDomain(prompt, hasVisionImages)
        val activeSkillIds = activeSkills.map { it.id }.toSet()

        return enabled
            .map { lesson ->
                var relevance = 0
                if (lesson.targetSkillId.isNotBlank() && lesson.targetSkillId in activeSkillIds) {
                    relevance += 50
                }
                if (lesson.domain.equals(domain, ignoreCase = true) || lesson.domain == "GENERAL") {
                    relevance += if (lesson.domain == "GENERAL") 15 else 30
                }
                val keywords = lesson.triggerKeywordsCsv.split(",")
                    .map { it.trim().lowercase() }
                    .filter { it.length >= 2 }
                val keywordHits = keywords.count { lower.contains(it) }
                relevance += keywordHits * 18
                relevance += (lesson.probeScore / 10)
                lesson to relevance
            }
            .filter { it.second >= 20 }
            .sortedWith(compareByDescending<Pair<HarnessLessonEntity, Int>> { it.second }.thenByDescending { it.first.timesApplied })
            .take(maxLessons)
            .map { it.first }
    }

    /**
     * Formats selected Harness² lessons into a compact, token-efficient system prompt block.
     */
    fun formatLessonsForPrompt(lessons: List<HarnessLessonEntity>): String {
        if (lessons.isEmpty()) return ""
        return buildString {
            append("\n\nHARNESS² LEARNED PLAYBOOK (apply these verified rules):\n")
            lessons.forEachIndexed { idx, l ->
                append("${idx + 1}. ${l.ruleText.take(220)}\n")
            }
        }
    }

    /**
     * Objective, zero-token Sandbox Probe inspecting real files in the workspace.
     * Detects broken HTML structure, missing viewport meta, broken local asset links,
     * stray markdown fences inside code files, and Android/Kotlin scaffolding defects.
     */
    suspend fun probeWorkspace(
        projectDirName: String,
        targetPaths: List<String> = emptyList()
    ): SandboxProbeReport {
        val allFiles = workspaceSandbox.listFiles(projectDirName)
        if (allFiles.isEmpty()) {
            return SandboxProbeReport(
                score = 100,
                domain = "GENERAL",
                checkedFiles = emptyList(),
                passedChecks = emptyList(),
                issues = emptyList()
            )
        }

        val allRelPaths = allFiles.map { it.relativePath }.toSet()
        val candidateFiles = if (targetPaths.isNotEmpty()) {
            val wanted = targetPaths.map { it.trimStart('/') }.toSet()
            allFiles.filter { it.relativePath in wanted || it.relativePath.endsWith(".html", true) }
        } else {
            allFiles
        }.filter { item ->
            val p = item.relativePath.lowercase()
            !p.startsWith("uploads/") && (
                p.endsWith(".html") || p.endsWith(".htm") ||
                    p.endsWith(".css") || p.endsWith(".js") ||
                    p.endsWith(".kt") || p.endsWith(".kts") || p.endsWith(".xml")
                )
        }.take(12)

        if (candidateFiles.isEmpty()) {
            return SandboxProbeReport(100, "GENERAL", emptyList(), emptyList(), emptyList())
        }

        val passed = mutableListOf<String>()
        val issues = mutableListOf<String>()
        var penalties = 0

        val hasHtml = candidateFiles.any { it.relativePath.endsWith(".html", true) || it.relativePath.endsWith(".htm", true) }
        val hasAndroid = candidateFiles.any { it.relativePath.endsWith(".kt", true) || it.relativePath.endsWith("AndroidManifest.xml", true) }
        val domain = when {
            hasAndroid -> "ANDROID_APK"
            hasHtml -> "WEB"
            else -> "GENERAL"
        }

        for (file in candidateFiles) {
            val content = workspaceSandbox.readFile(projectDirName, file.relativePath).getOrNull().orEmpty()
            val path = file.relativePath
            val lowerPath = path.lowercase()

            if (content.isBlank()) {
                issues.add("File '$path' is empty.")
                penalties += 30
                continue
            }

            // Catch accidental markdown code fences written literally inside code files
            if (content.trimStart().startsWith("```") || content.trimEnd().endsWith("```")) {
                issues.add("File '$path' contains literal markdown code fences (```) that break execution.")
                penalties += 25
            }

            if (lowerPath.endsWith(".html") || lowerPath.endsWith(".htm")) {
                val lowerHtml = content.lowercase()
                if (!lowerHtml.contains("<html") && !lowerHtml.contains("<!doctype")) {
                    issues.add("'$path' is missing a proper <!DOCTYPE html> / <html> document root.")
                    penalties += 15
                } else {
                    passed.add("Valid HTML5 root in $path")
                }

                if (!lowerHtml.contains("viewport")) {
                    issues.add("'$path' is missing <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"> for mobile layout.")
                    penalties += 14
                } else {
                    passed.add("Mobile viewport configured")
                }

                // Balanced <script> and <style> tags
                val openScripts = Regex("<script\\b", RegexOption.IGNORE_CASE).findAll(content).count()
                val closeScripts = Regex("</script>", RegexOption.IGNORE_CASE).findAll(content).count()
                if (openScripts != closeScripts) {
                    issues.add("'$path' has unbalanced <script> tags ($openScripts open vs $closeScripts close).")
                    penalties += 25
                }

                val openStyles = Regex("<style\\b", RegexOption.IGNORE_CASE).findAll(content).count()
                val closeStyles = Regex("</style>", RegexOption.IGNORE_CASE).findAll(content).count()
                if (openStyles != closeStyles) {
                    issues.add("'$path' has unbalanced <style> tags ($openStyles open vs $closeStyles close).")
                    penalties += 20
                }

                // Verify local relative CSS/JS links actually exist in the sandbox
                val parentDir = path.substringBeforeLast("/", "")
                val assetRefs = Regex("""(?:src|href)=["']([^"'#?]+)["']""", RegexOption.IGNORE_CASE)
                    .findAll(content)
                    .map { it.groupValues[1].trim() }
                    .filter { ref ->
                        ref.isNotBlank() &&
                            !ref.startsWith("http://", true) &&
                            !ref.startsWith("https://", true) &&
                            !ref.startsWith("data:", true) &&
                            !ref.startsWith("mailto:", true) &&
                            !ref.startsWith("javascript:", true) &&
                            (ref.endsWith(".css", true) || ref.endsWith(".js", true))
                    }
                    .toList()

                val missingRefs = assetRefs.filter { ref ->
                    val normalized = ref.removePrefix("./").removePrefix("/")
                    val candidate1 = if (parentDir.isBlank()) normalized else "$parentDir/$normalized"
                    candidate1 !in allRelPaths && normalized !in allRelPaths
                }
                if (missingRefs.isNotEmpty()) {
                    issues.add("'$path' references missing local asset(s): ${missingRefs.joinToString(", ")}. Create those files or inline them.")
                    penalties += 22
                } else if (assetRefs.isNotEmpty()) {
                    passed.add("All local CSS/JS links verified")
                }

                if (content.contains("<!-- TODO", ignoreCase = true) || content.contains("// TODO:", ignoreCase = true)) {
                    issues.add("'$path' contains unfinished TODO placeholder comments.")
                    penalties += 10
                }
            } else if (lowerPath.endsWith(".js")) {
                val opens = content.count { it == '{' }
                val closes = content.count { it == '}' }
                if (kotlin.math.abs(opens - closes) > 1) {
                    issues.add("'$path' has mismatched curly braces ({=$opens vs }=$closes).")
                    penalties += 24
                } else {
                    passed.add("Balanced JS syntax in $path")
                }
            } else if (lowerPath.endsWith(".kt")) {
                if (!content.contains("package ")) {
                    issues.add("Kotlin file '$path' is missing a `package` declaration.")
                    penalties += 15
                } else {
                    passed.add("Valid Kotlin package in $path")
                }
            }
        }

        val finalScore = (100 - penalties).coerceIn(10, 100)
        return SandboxProbeReport(
            score = finalScore,
            domain = domain,
            checkedFiles = candidateFiles.map { it.relativePath },
            passedChecks = passed.distinct(),
            issues = issues.distinct()
        )
    }

    /**
     * Generates a tight, targeted Propose → Compose self-repair prompt from Sandbox Probe findings.
     */
    fun buildRepairProposalPrompt(report: SandboxProbeReport): String = buildString {
        append("SANDBOX PROBE DETECTED ISSUES (score ${report.score}/100):\n")
        report.issues.forEachIndexed { idx, issue ->
            append("${idx + 1}. $issue\n")
        }
        append("\nFix every issue above using <file path=\"...\">...</file> (no markdown fences inside files), then reply with a short summary.")
    }

    /**
     * Distills a zero-token deterministic Harness² lesson immediately when a probe repair
     * improved the artifact quality (e.g., fixed missing viewport, broken CSS/JS link, or fences).
     */
    fun distillDeterministicLesson(
        before: SandboxProbeReport,
        after: SandboxProbeReport,
        activeSkill: AgentSkillEntity?,
        existingLessons: List<HarnessLessonEntity>
    ): HarnessLessonEntity? {
        if (before.issues.isEmpty() || after.score <= before.score) return null

        val issueBlob = before.issues.joinToString(" ").lowercase()
        val (title, rule, keywords) = when {
            issueBlob.contains("markdown code fences") -> Triple(
                "Never emit raw ``` fences inside code files",
                "When writing files with <file> or write_file, output pure source code only — never wrap file contents in ``` markdown fences.",
                "html,css,js,kotlin,file,website,code"
            )
            issueBlob.contains("missing local asset") -> Triple(
                "Create or inline all linked CSS/JS assets",
                "Every local <link href> or <script src> referenced in HTML must either be created in the workspace or cleanly inlined so mobile preview never breaks.",
                "html,css,js,website,landing,dashboard,web"
            )
            issueBlob.contains("viewport") -> Triple(
                "Always include mobile viewport meta in HTML",
                "Always include <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"> and responsive CSS in every generated HTML page.",
                "html,website,web,mobile,responsive,ui"
            )
            issueBlob.contains("unbalanced") || issueBlob.contains("mismatched") -> Triple(
                "Verify balanced tags & braces before saving",
                "Double-check all <script>, <style>, and JavaScript curly braces are cleanly closed before finishing a web build.",
                "html,javascript,js,website,script,app"
            )
            issueBlob.contains("package") -> Triple(
                "Always include valid package headers in Kotlin files",
                "Ensure every generated .kt file starts with its exact package declaration matching the Android project namespace.",
                "android,apk,kotlin,compose"
            )
            else -> Triple(
                "Self-verified ${after.domain.lowercase()} fix",
                "Avoid previous build defects (${before.issues.first().take(120)}) when generating ${after.domain.lowercase()} artifacts.",
                after.domain.lowercase()
            )
        }

        // Deduplicate against already learned rules
        if (existingLessons.any { it.title.equals(title, ignoreCase = true) || it.ruleText.equals(rule, ignoreCase = true) }) {
            return null
        }

        return HarnessLessonEntity(
            id = "h2_${UUID.randomUUID().toString().take(8)}",
            domain = after.domain,
            title = title,
            ruleText = rule,
            triggerKeywordsCsv = keywords,
            targetSkillId = activeSkill?.id.orEmpty(),
            probeScore = after.score,
            timesApplied = 0,
            enabled = true
        )
    }

    /**
     * Harnessing-Level Recursion: runs a tiny, fast LLM reflection (strictly capped at 180 tokens,
     * 1 attempt so it never slows down or rate-limits the user) to distill a reusable lesson from
     * a complex multi-step build or error recovery.
     */
    suspend fun reflectLessonWithLlm(
        provider: ApiProviderEntity,
        apiKey: String,
        modelId: String,
        userGoal: String,
        toolSummaries: List<String>,
        probeReport: SandboxProbeReport,
        activeSkill: AgentSkillEntity?,
        existingLessons: List<HarnessLessonEntity>
    ): HarnessLessonEntity? {
        if (toolSummaries.isEmpty()) return null
        val prompt = """
            You are the Harness² self-improvement distiller.
            Task: ${userGoal.take(160)}
            Actions taken: ${toolSummaries.take(5).joinToString(" | ").take(360)}
            Sandbox verification score: ${probeReport.score}/100.
            Output ONE short reusable engineering rule (max 25 words) to make future similar tasks even better.
            Reply ONLY with JSON: {"title":"3-6 word title","rule":"concise actionable rule","keywords":"k1,k2,k3"}
        """.trimIndent()

        val result = llmClient.chatCompletion(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            messages = listOf(LlmMessage("user", prompt)),
            temperature = 0.2,
            maxTokens = 180,
            maxRetryAttempts = 1
        ).getOrNull() ?: return null

        val parsed = extractJsonObject(result.content) ?: return null
        val title = parsed.optString("title").trim().take(64)
        val rule = parsed.optString("rule").trim().take(240)
        val keywords = parsed.optString("keywords").trim().take(120)
        if (title.length < 4 || rule.length < 12) return null

        val isDuplicate = existingLessons.any {
            it.title.equals(title, ignoreCase = true) ||
                it.ruleText.equals(rule, ignoreCase = true)
        }
        if (isDuplicate) return null

        return HarnessLessonEntity(
            id = "h2_${UUID.randomUUID().toString().take(8)}",
            domain = probeReport.domain,
            title = title,
            ruleText = rule,
            triggerKeywordsCsv = keywords.ifBlank { probeReport.domain.lowercase() },
            targetSkillId = activeSkill?.id.orEmpty(),
            probeScore = probeReport.score,
            timesApplied = 0,
            enabled = true
        )
    }

    /**
     * Explicit Harness² Propose → Probe → Compose loop for upgrading any installed AgentSkill
     * (including user-imported GitHub skills like REA or custom skills).
     */
    suspend fun optimizeSkillWithHarness(
        skill: AgentSkillEntity,
        relatedLessons: List<HarnessLessonEntity>,
        provider: ApiProviderEntity,
        apiKey: String,
        modelId: String
    ): SkillOptimizationResult {
        val beforeScore = scoreSkillHarnessQuality(skill.systemPrompt)

        val lessonsContext = if (relatedLessons.isEmpty()) "None yet." else {
            relatedLessons.take(4).joinToString("\n") { "- ${it.ruleText}" }
        }

        // PROPOSE: Ask LLM to produce a sharper, more structured, edge-case-proof skill playbook
        val proposePrompt = """
            You are running Harness² (Propose → Probe → Compose) to upgrade an AI agent skill.
            Skill Name: ${skill.name}
            Description: ${skill.description}
            Allowed Tools: ${skill.allowedToolsCsv}
            Current Instructions:
            ${skill.systemPrompt.take(1800)}

            Prior Learned Lessons:
            $lessonsContext

            Upgrade the skill instructions so even smaller/free coding models execute it with senior-engineer reliability:
            1. Clear step-by-step workflow.
            2. Concrete output & verification checklist.
            3. Edge-case & error-handling guardrails.
            Keep it concise (under 240 words).
            Reply ONLY with JSON:
            {"upgraded_prompt":"...","key_improvement":"one crisp 15-word rule summarizing the upgrade"}
        """.trimIndent()

        val resp = llmClient.chatCompletion(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            messages = listOf(LlmMessage("user", proposePrompt)),
            temperature = 0.25,
            maxTokens = 700,
            maxRetryAttempts = 2
        ).getOrElse { err ->
            return SkillOptimizationResult(
                success = false,
                beforeScore = beforeScore,
                afterScore = beforeScore,
                summary = err.message ?: "Provider could not optimize skill right now."
            )
        }

        val json = extractJsonObject(resp.content)
        val candidatePrompt = json?.optString("upgraded_prompt")?.trim().orEmpty()
            .ifBlank { resp.content.trim().take(1800) }
        val keyImprovement = json?.optString("key_improvement")?.trim().orEmpty()
            .ifBlank { "Structured workflow, verification checklist, and edge-case guardrails for ${skill.name}." }

        // PROBE: Objectively score candidate vs original
        val afterScore = scoreSkillHarnessQuality(candidatePrompt)
        if (candidatePrompt.length < 40 || afterScore < beforeScore) {
            return SkillOptimizationResult(
                success = false,
                beforeScore = beforeScore,
                afterScore = afterScore,
                summary = "Current skill already scored $beforeScore/100; kept existing instructions."
            )
        }

        // COMPOSE: Commit upgraded skill + record a persistent HarnessLessonEntity
        val upgradedSkill = skill.copy(systemPrompt = candidatePrompt)
        val lesson = HarnessLessonEntity(
            id = "h2_${UUID.randomUUID().toString().take(8)}",
            domain = "SKILL_UPGRADE",
            title = "Upgraded ${skill.name}",
            ruleText = keyImprovement.take(220),
            triggerKeywordsCsv = skill.triggersCsv,
            targetSkillId = skill.id,
            probeScore = afterScore,
            timesApplied = 1,
            enabled = true
        )

        return SkillOptimizationResult(
            success = true,
            upgradedSkill = upgradedSkill,
            learnedLesson = lesson,
            beforeScore = beforeScore,
            afterScore = afterScore,
            summary = "Harness² upgraded '${skill.name}' ($beforeScore% → $afterScore%)"
        )
    }

    companion object {
        fun inferDomain(prompt: String, hasVisionImages: Boolean = false): String {
            if (hasVisionImages) return "UI_VISION"
            val p = prompt.lowercase()
            return when {
                p.contains("apk") || p.contains("android") || p.contains("kotlin") || p.contains("compose") -> "ANDROID_APK"
                p.contains("website") || p.contains("html") || p.contains("css") || p.contains("landing") || p.contains("web") -> "WEB"
                p.contains("ui") || p.contains("ux") || p.contains("theme") || p.contains("design") -> "UI_VISION"
                p.contains("debug") || p.contains("error") || p.contains("fix") || p.contains("bug") -> "DEBUG"
                else -> "GENERAL"
            }
        }

        /**
         * Objective rubric scoring a Skill's harness quality (0–100):
         * measures clarity, step structure, verification criteria, and error guardrails.
         */
        fun scoreSkillHarnessQuality(prompt: String): Int {
            val clean = prompt.trim()
            if (clean.length < 30) return 20
            val lower = clean.lowercase()
            var score = 35
            if (clean.length in 120..2200) score += 15
            if (Regex("""(?m)^\s*(\d+\.|-|\*)""").containsMatchIn(clean)) score += 15
            if (lower.contains("verify") || lower.contains("check") || lower.contains("test") || lower.contains("validate")) score += 12
            if (lower.contains("error") || lower.contains("edge") || lower.contains("fallback") || lower.contains("never") || lower.contains("avoid")) score += 12
            if (lower.contains("output") || lower.contains("format") || lower.contains("file") || lower.contains("tool")) score += 11
            return score.coerceIn(0, 100)
        }

        internal fun extractJsonObject(text: String): JSONObject? {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
        }
    }
}
