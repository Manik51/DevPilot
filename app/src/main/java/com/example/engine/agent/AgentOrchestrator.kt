package com.example.engine.agent

import com.example.data.local.*
import com.example.data.repository.DevPilotRepository
import com.example.engine.context.CodeGraphEngine
import com.example.engine.context.ContextCompressionEngine
import com.example.engine.harness.HarnessEngine
import com.example.engine.integrations.ExternalIntegrations
import com.example.engine.integrations.IntegrationActionResult
import com.example.engine.llm.AutoModelRouter
import com.example.engine.llm.LlmHttpException
import com.example.engine.llm.LlmMessage
import com.example.engine.llm.LlmResponse
import com.example.engine.llm.ProviderErrorAdvisor
import com.example.engine.llm.RouteTarget
import com.example.engine.llm.UniversalLlmClient
import com.example.engine.mcp.McpClient
import com.example.engine.reach.AgentReachEngine
import com.example.engine.sandbox.ApkInspector
import com.example.engine.sandbox.TerminalSandbox
import com.example.engine.sandbox.WorkspaceSandbox
import com.example.engine.skills.GitHubSkillImporter
import com.example.engine.video.CartesiaTtsClient
import com.example.engine.video.StickmanScene
import com.example.engine.video.StickmanVideoEngine
import com.example.engine.video.StickmanVisualStyle
import com.example.security.SecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AgentStepTrace(
    val agentRole: String,
    val title: String,
    val detail: String,
    val status: String = "DONE",
    val modelUsed: String = ""
)

data class LiveExecutionState(
    val isRunning: Boolean = false,
    val runId: String = "",
    val activeRole: AgentRole = AgentRole.GENERAL,
    val statusLine: String = "",
    val routedModelLabel: String = "",
    val routingReason: String = "",
    val stepsCompleted: Int = 0,
    val totalSteps: Int = 6,
    val liveTraces: List<AgentStepTrace> = emptyList(),
    val pendingWorkspaceIntent: IntegrationActionResult? = null
)

/**
 * Self-healing, token-efficient autonomous coding agent running strictly on-device.
 *
 * Automatically handles:
 * - Free/community API quirks (compact prompts for low-TPM providers, live /models discovery
 *   and auto-saving when a default model is unsupported, same-provider model failover,
 *   cross-provider failover, and preserving completed artifacts if a later turn hits a limit)
 * - Resilient tool-call parsing (JSON repair for unescaped newlines + `<file path="...">` fallback
 *   + auto-saving fenced HTML/code blocks straight into the workspace sandbox)
 * - Full Claude Skill standard (/skill-name, GitHub install, bundled references, Vision UI/UX)
 */
class AgentOrchestrator(
    private val repo: DevPilotRepository,
    private val llmClient: UniversalLlmClient,
    private val workspaceSandbox: WorkspaceSandbox,
    private val terminalSandbox: TerminalSandbox,
    private val apkInspector: ApkInspector,
    private val skillImporter: GitHubSkillImporter,
    private val mcpClient: McpClient,
    private val integrations: ExternalIntegrations,
    private val harnessEngine: HarnessEngine,
    private val agentReachEngine: AgentReachEngine = AgentReachEngine(),
    private val contextCompressor: ContextCompressionEngine = ContextCompressionEngine(),
    private val codeGraphEngine: CodeGraphEngine = CodeGraphEngine(),
    private val cartesiaTtsClient: CartesiaTtsClient = CartesiaTtsClient(),
    private val stickmanVideoEngine: StickmanVideoEngine = StickmanVideoEngine()
) {
    private val _liveState = MutableStateFlow(LiveExecutionState())
    val liveState: StateFlow<LiveExecutionState> = _liveState.asStateFlow()

    private val rawHttp = OkHttpClient()

    fun clearPendingIntent() {
        _liveState.value = _liveState.value.copy(pendingWorkspaceIntent = null)
    }

    suspend fun runPrompt(
        session: ChatSessionEntity,
        project: WorkspaceProjectEntity,
        userPrompt: String,
        attachedWorkspacePaths: List<String> = emptyList(),
        buildModeHint: String = "WEB_APP"
    ) {
        val runId = "run_${UUID.randomUUID().toString().take(8)}"
        val mode = runCatching { AgentMode.valueOf(session.agentMode) }.getOrDefault(AgentMode.MULTI_AGENT)
        val traces = mutableListOf<AgentStepTrace>()
        val autoHeals = mutableListOf<String>()

        val imagePaths = attachedWorkspacePaths.filter { workspaceSandbox.isImagePath(it) }
        val nonImagePaths = attachedWorkspacePaths.filterNot { workspaceSandbox.isImagePath(it) }

        val displayUserMessage = if (nonImagePaths.isEmpty()) {
            userPrompt
        } else {
            val chips = nonImagePaths.joinToString(", ") { it.substringAfterLast("/") }
            "$userPrompt\n\n[Attached: $chips]"
        }

        repo.addMessage(
            ChatMessageEntity(
                sessionId = session.id,
                role = "USER",
                agentRole = AgentRole.GENERAL.name,
                content = displayUserMessage,
                attachedImagesCsv = imagePaths.joinToString(",")
            )
        )
        if (session.title == "DevPilot Session" || session.title == "New Session") {
            repo.updateSession(
                session.copy(
                    title = userPrompt.take(38).trim().ifBlank { "DevPilot Session" },
                    updatedAt = System.currentTimeMillis()
                )
            )
        } else {
            repo.updateSession(session.copy(updatedAt = System.currentTimeMillis()))
        }

        // Check Claude-Code-style `/<skill-slug> <args>` direct skill invocation
        var effectivePrompt = userPrompt
        var explicitlyInvokedSkill: AgentSkillEntity? = null
        val trimmedPrompt = userPrompt.trim()
        if (trimmedPrompt.startsWith("/")) {
            val parts = trimmedPrompt.split(" ", limit = 2)
            val slugCandidate = parts[0].removePrefix("/").lowercase()
            val builtInVerbs = setOf("install", "inspect", "sh", "terminal", "pdf", "apk", "zip", "probe", "evolve", "help")
            if (slugCandidate in builtInVerbs) {
                handleDirectSlashCommand(session, project, trimmedPrompt, attachedWorkspacePaths)
                return
            }
            val enabledSkills = repo.getEnabledSkills()
            val matchedSlugSkill = enabledSkills.firstOrNull {
                it.slug.equals(slugCandidate, ignoreCase = true) ||
                    it.name.lowercase().replace(" ", "-") == slugCandidate
            }
            if (matchedSlugSkill != null) {
                explicitlyInvokedSkill = matchedSlugSkill
                val skillArgs = parts.getOrElse(1) { "" }.trim()
                effectivePrompt = if (skillArgs.isNotBlank()) {
                    "Execute skill '${matchedSlugSkill.name}' with arguments: $skillArgs"
                } else {
                    "Execute skill '${matchedSlugSkill.name}' on the active workspace."
                }
            } else {
                handleDirectSlashCommand(session, project, trimmedPrompt, attachedWorkspacePaths)
                return
            }
        }

        val providers = repo.getProviders()
        val rules = repo.getRoutingRules()
        val prefs = repo.prefs.preferencesFlow.first()
        val encodedImages = imagePaths.take(3).mapNotNull { path ->
            workspaceSandbox.encodeImageForVision(project.directoryName, path)
        }
        val hasVisionImages = encodedImages.isNotEmpty()

        val initialRoute = AutoModelRouter.resolveRoute(
            prompt = effectivePrompt,
            agentRole = AgentRole.CODER,
            providers = providers,
            rules = rules,
            prefs = prefs,
            hasApiKey = { repo.vault.hasSecret(it.secretRef) },
            hasImages = hasVisionImages
        )

        if (initialRoute.primary == null) {
            repo.log(LogLevel.ERROR, AgentRole.COORDINATOR, "Routing", "No active API provider configured")
            repo.addMessage(
                ChatMessageEntity(
                    sessionId = session.id,
                    role = "ASSISTANT",
                    agentRole = AgentRole.GENERAL.name,
                    content = "Connect any free API key to start building.\n\n" +
                        "Open **Hub → Providers** and paste a key from **Groq**, **OpenRouter**, **UnoRouter**, **Google Gemini**, **FreeLLMAPI**, or **Bansos.gratis** — no Base URL needed."
                )
            )
            return
        }

        val maxTurns = if (mode == AgentMode.SINGLE) 3 else MAX_REACT_TURNS
        val workflowRecord = WorkflowRunEntity(
            id = runId,
            sessionId = session.id,
            goal = userPrompt.take(120),
            mode = mode.name,
            status = "RUNNING",
            activeAgentRole = AgentRole.COORDINATOR.name,
            stepsCompleted = 0,
            totalSteps = maxTurns,
            routedModel = "${initialRoute.primary.provider.name} / ${initialRoute.primary.modelId}"
        )
        repo.upsertWorkflowRun(workflowRecord)

        fun updateLive(role: AgentRole, status: String, modelLabel: String, reason: String, step: Int) {
            _liveState.value = _liveState.value.copy(
                isRunning = true,
                runId = runId,
                activeRole = role,
                statusLine = status,
                routedModelLabel = modelLabel,
                routingReason = reason,
                stepsCompleted = step,
                totalSteps = maxTurns,
                liveTraces = traces.toList()
            )
        }

        var finalProviderName = initialRoute.primary.provider.name
        var finalModelId = initialRoute.primary.modelId
        var finalRoutingReason = initialRoute.reason
        var finalAssistantText = ""
        var artifactPath = ""
        var artifactType = ArtifactType.NONE
        val executedToolSummaries = mutableListOf<String>()
        val writtenPaths = mutableListOf<String>()
        var lastUsedProvider = initialRoute.primary.provider
        var lastUsedModelId = initialRoute.primary.modelId

        try {
            var activeSkills = repo.getEnabledSkills()
            var mcpServers = repo.getEnabledMcpServers()
            var mcpTools = mcpServers.flatMap { mcpClient.parseCachedTools(it) }

            val workspaceFiles = workspaceSandbox.listFiles(project.directoryName)
            val workspaceContext = buildWorkspaceSummary(project, workspaceFiles, attachedWorkspacePaths)
            val matchedSkills = buildList {
                explicitlyInvokedSkill?.let { add(it) }
                if (hasVisionImages) {
                    activeSkills.firstOrNull { it.slug == "ui-vision" }?.let { if (none { s -> s.id == it.id }) add(it) }
                }
                matchSkills(effectivePrompt, activeSkills).forEach { s ->
                    if (none { it.id == s.id }) add(s)
                }
            }

            // Harness²: select relevant verified lessons learned from prior tasks
            val allHarnessLessons = if (prefs.harnessAutoImproveEnabled) repo.getEnabledHarnessLessons() else emptyList()
            val appliedLessons = if (prefs.harnessAutoImproveEnabled) {
                harnessEngine.selectRelevantLessons(effectivePrompt, allHarnessLessons, matchedSkills, hasVisionImages)
            } else {
                emptyList()
            }

            // Keep recent history lean & skip old error messages so free API relays stay fast & clean
            val historyMessages = repo.getMessages(session.id)
                .dropLast(1)
                .filter { (it.role == "USER" || it.role == "ASSISTANT") && !it.content.contains("How to fix:") }
                .takeLast(6)
                .map { LlmMessage(if (it.role == "USER") "user" else "assistant", it.content.take(1000)) }

            val conversation = mutableListOf<LlmMessage>()
            conversation.add(
                LlmMessage(
                    "system",
                    buildAgentSystemPrompt(
                        activeSkills,
                        matchedSkills,
                        mcpTools,
                        appliedLessons,
                        hasVisionImages,
                        buildModeHint = buildModeHint,
                        compact = false
                    )
                )
            )
            conversation.addAll(historyMessages)
            conversation.add(
                LlmMessage(
                    role = "user",
                    content = buildString {
                        if (workspaceContext.isNotBlank()) {
                            append("Workspace: ").append(workspaceContext).append("\n\n")
                        }
                        if (hasVisionImages) {
                            append("Attached ${encodedImages.size} UI reference image(s). Extract exact palette, typography, spacing, and layout style before building.\n\n")
                        }
                        append(effectivePrompt)
                    },
                    images = encodedImages
                )
            )

            // === SELF-HEALING AUTONOMOUS AGENT LOOP ===
            for (turn in 1..maxTurns) {
                val turnRole = if (turn == 1 && mode == AgentMode.MULTI_AGENT) AgentRole.COORDINATOR else AgentRole.CODER
                val route = AutoModelRouter.resolveRoute(
                    prompt = effectivePrompt,
                    agentRole = turnRole,
                    providers = repo.getProviders(),
                    rules = rules,
                    prefs = prefs,
                    hasApiKey = { repo.vault.hasSecret(it.secretRef) },
                    hasImages = hasVisionImages && turn == 1
                )
                val target = route.primary ?: initialRoute.primary
                val modelLabel = "${target.provider.name} · ${target.modelId}"
                finalProviderName = target.provider.name
                finalModelId = target.modelId
                finalRoutingReason = route.reason

                updateLive(
                    turnRole,
                    if (turn == 1) "Thinking..." else "Continuing your task...",
                    modelLabel,
                    route.reason,
                    turn
                )

                val callResult = callWithSelfHealing(
                    route = route,
                    conversation = conversation,
                    compactSystemPrompt = buildAgentSystemPrompt(
                        activeSkills,
                        matchedSkills,
                        mcpTools,
                        appliedLessons,
                        hasVisionImages,
                        buildModeHint = buildModeHint,
                        compact = true
                    ),
                    maxTokens = 8192,
                    autoHeals = autoHeals,
                    onStatus = { statusMsg -> updateLive(turnRole, statusMsg, modelLabel, route.reason, turn) }
                )

                if (callResult.isFailure) {
                    // CRITICAL FIX: Never throw away files/artifacts that already succeeded on earlier turns!
                    if (executedToolSummaries.isNotEmpty() || artifactPath.isNotBlank()) {
                        finalAssistantText = buildPartialSuccessSummary(executedToolSummaries, artifactPath, artifactType)
                        break
                    }
                    throw callResult.exceptionOrNull() ?: IllegalStateException("Provider call failed")
                }

                val resp = callResult.getOrThrow()
                finalProviderName = resp.providerName
                finalModelId = resp.modelId
                lastUsedProvider = repo.getProviders().firstOrNull { it.name == resp.providerName } ?: target.provider
                lastUsedModelId = resp.modelId

                val rawText = resp.content
                val toolCalls = parseToolCalls(rawText)
                val visibleText = stripToolCalls(rawText).trim()

                if (toolCalls.isEmpty()) {
                    finalAssistantText = visibleText
                    break
                }

                conversation.add(LlmMessage("assistant", rawText.take(6000)))

                val observations = StringBuilder()
                for (call in toolCalls) {
                    updateLive(
                        AgentRole.CODER,
                        friendlyToolStatus(call.name, call.args),
                        "$finalProviderName · $finalModelId",
                        finalRoutingReason,
                        turn
                    )
                    val outcome = executeTool(
                        project = project,
                        toolName = call.name,
                        args = call.args,
                        prefs = prefs,
                        mcpServers = mcpServers
                    )
                    traces.add(
                        AgentStepTrace(
                            agentRole = outcome.agentRole.label,
                            title = friendlyToolTitle(call.name, call.args),
                            detail = outcome.output.take(360),
                            status = if (outcome.success) "DONE" else "ERROR",
                            modelUsed = finalModelId
                        )
                    )
                    val compressedOut = contextCompressor.compressToolOutput(call.name, outcome.output, maxChars = 2400)
                    executedToolSummaries.add("${friendlyToolTitle(call.name, call.args)}: ${compressedOut.take(180)}")
                    observations.append("[${call.name}: ${if (outcome.success) "OK" else "ERR"}]\n")
                    observations.append(compressedOut)
                    observations.append("\n\n")

                    if (call.name == "write_file" && outcome.success) {
                        val p = call.args.optString("path").trim()
                        if (p.isNotBlank()) writtenPaths.add(p)
                    } else if (call.name == "scaffold_android_apk" && outcome.success) {
                        writtenPaths.add("app/src/main/java")
                    }

                    if (outcome.artifactPath.isNotBlank()) {
                        // Prefer preserving primary runnable WEBSITE / VIDEO_MP4 / PDF artifacts over secondary helper files
                        val shouldReplace = artifactPath.isBlank() ||
                            outcome.artifactType == ArtifactType.VIDEO_MP4 ||
                            outcome.artifactType == ArtifactType.WEBSITE ||
                            outcome.artifactType == ArtifactType.PDF ||
                            artifactType == ArtifactType.NONE
                        if (shouldReplace) {
                            artifactPath = outcome.artifactPath
                            artifactType = outcome.artifactType
                        }
                    }

                    if (outcome.refreshedCapabilities) {
                        activeSkills = repo.getEnabledSkills()
                        mcpServers = repo.getEnabledMcpServers()
                        mcpTools = mcpServers.flatMap { mcpClient.parseCachedTools(it) }
                        conversation[0] = LlmMessage(
                            "system",
                            buildAgentSystemPrompt(
                                activeSkills,
                                activeSkills,
                                mcpTools,
                                appliedLessons,
                                hasVisionImages,
                                buildModeHint = buildModeHint,
                                compact = false
                            )
                        )
                    }
                }

                conversation.add(
                    LlmMessage(
                        "user",
                        "Tool results:\n$observations" +
                            "If more work is needed, emit the next <tool_call> or <file>. Otherwise reply concisely to the user with NO tool tags."
                    )
                )

                repo.upsertWorkflowRun(
                    workflowRecord.copy(
                        activeAgentRole = AgentRole.CODER.name,
                        stepsCompleted = turn,
                        routedModel = "$finalProviderName / $finalModelId"
                    )
                )

                if (visibleText.isNotBlank()) finalAssistantText = visibleText

                // Gentle 350ms pacing between multi-turn calls prevents instant 429 burst bans on free keys
                if (turn < maxTurns) delay(350L)
            }

            // Ensure any HTML file written during the loop is promoted as a live preview artifact
            if (artifactPath.isBlank()) {
                val writtenHtml = writtenPaths.lastOrNull { it.endsWith(".html", ignoreCase = true) }
                if (writtenHtml != null) {
                    artifactPath = writtenHtml
                    artifactType = ArtifactType.WEBSITE
                }
            }

            // Auto-bundle & save fenced HTML / CSS / JS (or raw <!DOCTYPE html>) so users ALWAYS get an interactive Live Preview!
            if (artifactPath.isBlank() && finalAssistantText.isNotBlank()) {
                val bundledHtml = autoBundleRunnableHtml(finalAssistantText)
                if (bundledHtml.length > 60) {
                    val saved = workspaceSandbox.writeFile(project.directoryName, "index.html", bundledHtml).getOrNull()
                    if (saved != null) {
                        artifactPath = "index.html"
                        artifactType = ArtifactType.WEBSITE
                        writtenPaths.add("index.html")
                        traces.add(
                            AgentStepTrace(
                                agentRole = AgentRole.CODER.label,
                                title = "Saved Live Preview (index.html)",
                                detail = "Auto-bundled runnable preview ready in Chat & Chrome."
                            )
                        )
                    }
                }
            }

            // === HARNESS² RECURSIVE SELF-VERIFICATION & LEARNING (Propose → Probe → Compose) ===
            if (prefs.harnessAutoImproveEnabled) {
                appliedLessons.forEach { repo.incrementHarnessLessonApplied(it.id) }

                if (writtenPaths.isNotEmpty()) {
                    val primarySkill = matchedSkills.firstOrNull()
                    val beforeProbe = harnessEngine.probeWorkspace(project.directoryName, writtenPaths)
                    var finalProbe = beforeProbe

                    if (beforeProbe.needsRepair) {
                        updateLive(
                            AgentRole.REVIEWER,
                            "Harness² checking & polishing output...",
                            "$finalProviderName · $finalModelId",
                            finalRoutingReason,
                            maxTurns
                        )
                        val repairRoute = AutoModelRouter.resolveRoute(
                            prompt = effectivePrompt,
                            agentRole = AgentRole.REVIEWER,
                            providers = repo.getProviders(),
                            rules = rules,
                            prefs = prefs,
                            hasApiKey = { repo.vault.hasSecret(it.secretRef) }
                        )
                        val repairConversation = conversation.toMutableList().apply {
                            add(LlmMessage("user", harnessEngine.buildRepairProposalPrompt(beforeProbe)))
                        }
                        val repairResp = callWithSelfHealing(
                            route = repairRoute,
                            conversation = repairConversation,
                            compactSystemPrompt = buildAgentSystemPrompt(
                                activeSkills, matchedSkills, mcpTools, appliedLessons, hasVisionImages, compact = true
                            ),
                            maxTokens = 2600,
                            autoHeals = autoHeals,
                            onStatus = { s -> updateLive(AgentRole.REVIEWER, s, "$finalProviderName · $finalModelId", finalRoutingReason, maxTurns) }
                        ).getOrNull()

                        if (repairResp != null) {
                            val fixCalls = parseToolCalls(repairResp.content)
                            fixCalls.forEach { call ->
                                executeTool(project, call.name, call.args, prefs, mcpServers)
                            }
                            finalProbe = harnessEngine.probeWorkspace(project.directoryName, writtenPaths)
                            traces.add(
                                AgentStepTrace(
                                    agentRole = "Harness²",
                                    title = "Auto-polished in Sandbox (${beforeProbe.score}% → ${finalProbe.score}%)",
                                    detail = "Fixed: ${beforeProbe.issues.take(2).joinToString("; ")}",
                                    status = "DONE",
                                    modelUsed = repairResp.modelId
                                )
                            )
                            val deterministicLesson = harnessEngine.distillDeterministicLesson(
                                before = beforeProbe,
                                after = finalProbe,
                                activeSkill = primarySkill,
                                existingLessons = allHarnessLessons
                            )
                            if (deterministicLesson != null) {
                                repo.saveHarnessLesson(deterministicLesson)
                                traces.add(
                                    AgentStepTrace(
                                        agentRole = "Harness²",
                                        title = "Learned new rule: ${deterministicLesson.title}",
                                        detail = deterministicLesson.ruleText,
                                        status = "DONE"
                                    )
                                )
                                repo.log(LogLevel.INFO, AgentRole.REVIEWER, "Harness²", "Learned rule: ${deterministicLesson.title}")
                            }
                        }
                    } else if (beforeProbe.checkedFiles.isNotEmpty()) {
                        traces.add(
                            AgentStepTrace(
                                agentRole = "Harness²",
                                title = "Sandbox Verified (${beforeProbe.score}%)",
                                detail = beforeProbe.passedChecks.take(3).joinToString(" · ").ifBlank { "All checks passed" },
                                status = "DONE"
                            )
                        )
                        // Lightweight Harnessing-Level distillation on multi-step builds
                        if (executedToolSummaries.size >= 2) {
                            val key = repo.vault.getSecret(lastUsedProvider.secretRef)
                            val reflected = harnessEngine.reflectLessonWithLlm(
                                provider = lastUsedProvider,
                                apiKey = key,
                                modelId = lastUsedModelId,
                                userGoal = effectivePrompt,
                                toolSummaries = executedToolSummaries,
                                probeReport = finalProbe,
                                activeSkill = primarySkill,
                                existingLessons = allHarnessLessons
                            )
                            if (reflected != null) {
                                repo.saveHarnessLesson(reflected)
                                traces.add(
                                    AgentStepTrace(
                                        agentRole = "Harness²",
                                        title = "Saved Playbook Rule: ${reflected.title}",
                                        detail = reflected.ruleText,
                                        status = "DONE"
                                    )
                                )
                                repo.log(LogLevel.INFO, AgentRole.REVIEWER, "Harness²", "Distilled rule: ${reflected.title}")
                            }
                        }
                    }
                }
            }

            if (finalAssistantText.isBlank()) {
                finalAssistantText = when {
                    artifactPath.isNotBlank() -> buildPartialSuccessSummary(executedToolSummaries, artifactPath, artifactType)
                    executedToolSummaries.isNotEmpty() -> buildPartialSuccessSummary(executedToolSummaries, artifactPath, artifactType)
                    else -> "Your request finished, but the model returned an empty reply. Tap **Retry** below or try switching to another model in the top pill."
                }
            }

            repo.addMessage(
                ChatMessageEntity(
                    sessionId = session.id,
                    role = "ASSISTANT",
                    agentRole = if (mode == AgentMode.MULTI_AGENT) AgentRole.COORDINATOR.name else AgentRole.CODER.name,
                    content = finalAssistantText,
                    routedProviderName = finalProviderName,
                    routedModelId = finalModelId,
                    routingReason = finalRoutingReason,
                    toolTraceJson = serializeTraces(traces),
                    artifactPath = artifactPath,
                    artifactType = artifactType.name
                )
            )

            repo.upsertWorkflowRun(
                workflowRecord.copy(
                    status = "COMPLETED",
                    activeAgentRole = AgentRole.GENERAL.name,
                    stepsCompleted = traces.size.coerceAtLeast(1),
                    totalSteps = traces.size.coerceAtLeast(1),
                    routedModel = "$finalProviderName / $finalModelId",
                    finishedAt = System.currentTimeMillis()
                )
            )
            repo.log(
                LogLevel.INFO,
                AgentRole.COORDINATOR,
                "Workflow",
                "Completed $runId via $finalProviderName/$finalModelId (${traces.size} steps)"
            )
        } catch (err: Exception) {
            val safeError = repo.vault.redact(err.message ?: "Unexpected error")
            repo.log(LogLevel.ERROR, AgentRole.COORDINATOR, "Workflow", "Run $runId failed: $safeError")
            repo.upsertWorkflowRun(workflowRecord.copy(status = "FAILED", finishedAt = System.currentTimeMillis()))

            val friendlyReply = ProviderErrorAdvisor.formatForChat(
                providerName = finalProviderName,
                rawError = safeError,
                autoHealsAttempted = autoHeals
            )
            repo.addMessage(
                ChatMessageEntity(
                    sessionId = session.id,
                    role = "ASSISTANT",
                    agentRole = AgentRole.GENERAL.name,
                    content = friendlyReply,
                    routedProviderName = finalProviderName,
                    routedModelId = finalModelId,
                    toolTraceJson = serializeTraces(traces)
                )
            )
        } finally {
            _liveState.value = _liveState.value.copy(
                isRunning = false,
                statusLine = "",
                liveTraces = emptyList()
            )
        }
    }

    /**
     * Self-healing LLM caller:
     * 1. Calls primary provider/model.
     * 2. If rejected for prompt size / TPM / 400 / 413 / 429 -> automatically retries with a
     *    compact system prompt + trimmed history + lower max_tokens (fixes free relays where
     *    "hi" works but long tasks fail!).
     * 3. If rejected for invalid/missing model (404 / model_not_found) -> automatically fetches
     *    `/models` from that provider, saves the best live model into Room, and retries!
     * 4. Tries alternate models on the SAME provider, then automatically fails over to any other
     *    configured backup providers.
     */
    private suspend fun callWithSelfHealing(
        route: com.example.engine.llm.RoutingDecision,
        conversation: List<LlmMessage>,
        compactSystemPrompt: String,
        maxTokens: Int,
        autoHeals: MutableList<String>,
        onStatus: (String) -> Unit
    ): Result<LlmResponse> {
        val candidates = buildList {
            route.primary?.let { add(it) }
            addAll(route.fallbacks)
        }
        var lastError: Throwable = IllegalStateException("No active AI provider configured")

        for ((index, target) in candidates.withIndex()) {
            val key = repo.vault.getSecret(target.provider.secretRef)
            val attempt1 = llmClient.chatCompletion(
                provider = target.provider,
                apiKey = key,
                modelId = target.modelId,
                messages = conversation,
                maxTokens = maxTokens,
                maxRetryAttempts = 4,
                onRetryStatus = onStatus
            )
            if (attempt1.isSuccess) {
                val res = attempt1.getOrThrow()
                recordProviderUsage(target.provider, conversation, res)
                return attempt1
            }

            val err1 = attempt1.exceptionOrNull() ?: lastError
            lastError = err1
            val msg1 = err1.message.orEmpty().lowercase()
            val status1 = (err1 as? LlmHttpException)?.statusCode ?: 0
            val isQueueBusy = status1 == 429 || status1 == 503 || status1 == 529 ||
                msg1.contains("queue is full") || msg1.contains("service is busy") || msg1.contains("rate limit")

            // Self-Heal A: Prompt too large / free-tier TPM limit / strict proxy -> Compact Prompt Retry!
            val looksLikeSizeOrPayloadIssue = status1 == 400 || status1 == 413 || isQueueBusy ||
                msg1.contains("token") || msg1.contains("context") || msg1.contains("length") ||
                msg1.contains("too large") || msg1.contains("limit") || msg1.contains("image") ||
                msg1.contains("vision") || msg1.contains("multimodal")

            if (looksLikeSizeOrPayloadIssue && !isQueueBusy) {
                onStatus("Optimizing prompt for ${target.provider.name}...")
                autoHeals.add("Compact prompt on ${target.provider.name}")
                val dropImages = msg1.contains("image") || msg1.contains("vision") || msg1.contains("multimodal")
                val compactMsgs = buildCompactConversation(conversation, compactSystemPrompt, stripImages = dropImages)
                val retryCompact = llmClient.chatCompletion(
                    provider = target.provider,
                    apiKey = key,
                    modelId = target.modelId,
                    messages = compactMsgs,
                    maxTokens = 1600,
                    maxRetryAttempts = 2,
                    onRetryStatus = onStatus
                )
                if (retryCompact.isSuccess) {
                    recordProviderUsage(target.provider, compactMsgs, retryCompact.getOrThrow())
                    repo.log(LogLevel.MODEL, AgentRole.COORDINATOR, "SelfHeal", "Recovered via compact prompt on ${target.provider.name}/${target.modelId}")
                    return retryCompact
                }
                lastError = retryCompact.exceptionOrNull() ?: lastError
            }

            // Self-Heal B: Queue full (429) OR Model not found (404/400) -> Rotate to another model on SAME provider!
            val looksLikeModelIssue = isQueueBusy || status1 == 404 || status1 == 400 ||
                msg1.contains("model") || msg1.contains("not found") || msg1.contains("does not exist") ||
                msg1.contains("decommissioned") || msg1.contains("deprecated") || msg1.contains("unavailable")

            if (looksLikeModelIssue) {
                onStatus(
                    if (isQueueBusy) "${target.modelId} queue busy — trying another model on ${target.provider.name}..."
                    else "Auto-detecting working model on ${target.provider.name}..."
                )
                val discovered = llmClient.discoverModels(target.provider, key)
                val alternateModels = (discovered + target.provider.availableModelsCsv.split(",").map { it.trim() })
                    .distinct()
                    .filter { it.isNotBlank() && it != target.modelId }

                for (altModel in alternateModels.take(3)) {
                    autoHeals.add("Rotated to $altModel")
                    val compactMsgs = buildCompactConversation(conversation, compactSystemPrompt, stripImages = false)
                    val retryModel = llmClient.chatCompletion(
                        provider = target.provider,
                        apiKey = key,
                        modelId = altModel,
                        messages = compactMsgs,
                        maxTokens = 2048,
                        maxRetryAttempts = 2,
                        onRetryStatus = onStatus
                    )
                    if (retryModel.isSuccess) {
                        val res = retryModel.getOrThrow()
                        val mergedCsv = (listOf(altModel) + alternateModels).distinct().take(20).joinToString(",")
                        val updatedProv = target.provider.copy(
                            defaultModel = if (isQueueBusy) target.provider.defaultModel else altModel,
                            availableModelsCsv = mergedCsv,
                            lastStatus = "Connected • $altModel"
                        )
                        recordProviderUsage(updatedProv, compactMsgs, res)
                        repo.log(LogLevel.MODEL, AgentRole.COORDINATOR, "SelfHeal", "Recovered on ${target.provider.name} via $altModel")
                        return retryModel
                    }
                    lastError = retryModel.exceptionOrNull() ?: lastError
                }
            }

            // Self-Heal C: Fail over to the next configured provider in the Unified Token Pool automatically
            if (index + 1 < candidates.size) {
                val next = candidates[index + 1]
                onStatus("${target.provider.name} busy — switching to ${next.provider.name}...")
                autoHeals.add("Switched to ${next.provider.name}")
                repo.log(
                    LogLevel.MODEL,
                    AgentRole.COORDINATOR,
                    "AutoFallback",
                    "${target.provider.name} failed (${lastError.message?.take(70)}); switching to ${next.provider.name}/${next.modelId}"
                )
            }
        }
        return Result.failure(lastError)
    }

    private suspend fun recordProviderUsage(
        provider: ApiProviderEntity,
        sentMessages: List<LlmMessage>,
        response: LlmResponse
    ) {
        val latest = repo.getProvider(provider.id) ?: provider
        val effectivePrompt = if (response.promptTokens > 0) {
            response.promptTokens.toLong()
        } else {
            com.example.engine.llm.TokenPoolCalculator.estimateMessagesTokens(sentMessages).toLong()
        }
        val effectiveCompletion = if (response.completionTokens > 0) {
            response.completionTokens.toLong()
        } else {
            com.example.engine.llm.TokenPoolCalculator.estimateTokens(response.content).toLong()
        }
        val addedTotal = (effectivePrompt + effectiveCompletion).coerceAtLeast(1L)
        val newSpentTotal = latest.tokensUsedTotal + addedTotal

        val snap = com.example.engine.llm.TokenPoolCalculator.resolveProviderQuota(latest)
        val basePoolLimit = maxOf(latest.rateLimitTokensTotal, snap.quotaLimit)
        val updatedLimit = when {
            response.rateLimitTokensLimit > basePoolLimit -> response.rateLimitTokensLimit
            basePoolLimit > 0L -> basePoolLimit
            response.rateLimitTokensLimit > 0L -> response.rateLimitTokensLimit
            else -> snap.quotaLimit
        }
        val updatedRemaining = when {
            !latest.requiresApiKey -> -1L
            response.rateLimitTokensRemaining >= 0L && response.rateLimitTokensLimit >= updatedLimit -> response.rateLimitTokensRemaining
            updatedLimit > 0L -> (updatedLimit - newSpentTotal).coerceAtLeast(0L)
            else -> -1L
        }

        val updated = latest.copy(
            defaultModel = provider.defaultModel,
            availableModelsCsv = provider.availableModelsCsv,
            lastStatus = "Active • ${response.modelId}",
            lastCheckedAt = System.currentTimeMillis(),
            tokensUsedTotal = newSpentTotal,
            promptTokensTotal = latest.promptTokensTotal + effectivePrompt,
            completionTokensTotal = latest.completionTokensTotal + effectiveCompletion,
            requestsCount = latest.requestsCount + 1,
            rateLimitTokensTotal = updatedLimit,
            rateLimitTokensRemaining = updatedRemaining,
            rateLimitResetText = response.rateLimitResetText.ifBlank { snap.resetLabel }
        )
        repo.saveProvider(updated, null)
    }

    private fun buildCompactConversation(
        original: List<LlmMessage>,
        compactSystemPrompt: String,
        stripImages: Boolean
    ): List<LlmMessage> {
        val nonSystem = original.filter { it.role != "system" }
        val recent = nonSystem.takeLast(3).map { msg ->
            msg.copy(
                content = msg.content.take(2400),
                images = if (stripImages) emptyList() else msg.images
            )
        }
        return listOf(LlmMessage("system", compactSystemPrompt)) + recent
    }

    private fun pickPreferredLiveModel(models: List<String>): String? {
        if (models.isEmpty()) return null
        val preferredHints = listOf("gpt-4o-mini", "gpt-4o", "gemini-2.5-flash", "gemini-2.0-flash", "llama-3.3", "qwen", "deepseek", "claude", "mistral", "free")
        for (hint in preferredHints) {
            val match = models.firstOrNull { it.contains(hint, ignoreCase = true) }
            if (match != null) return match
        }
        return models.firstOrNull()
    }

    private fun buildPartialSuccessSummary(
        summaries: List<String>,
        artifactPath: String,
        artifactType: ArtifactType
    ): String = buildString {
        append("Completed your work in the workspace sandbox:\n")
        summaries.take(6).forEach { append("• $it\n") }
        if (artifactPath.isNotBlank() && artifactType != ArtifactType.NONE) {
            append("\nTap the button below to preview or share your output.")
        }
    }.trim()

    private fun friendlyToolStatus(toolName: String, args: JSONObject): String = when (toolName.lowercase()) {
        "write_file" -> "Writing ${args.optString("path").ifBlank { "file" }}..."
        "read_file" -> "Reading ${args.optString("path").ifBlank { "file" }}..."
        "list_files" -> "Checking workspace files..."
        "scaffold_android_apk" -> "Building Android app project..."
        "generate_pdf" -> "Creating PDF document..."
        "inspect_apk" -> "Inspecting APK structure..."
        "install_skill_from_url" -> "Installing skill from GitHub..."
        "run_terminal" -> "Running sandbox command..."
        "browse_url" -> "Reading webpage..."
        "export_zip" -> "Packaging project ZIP..."
        else -> "Working on your request..."
    }

    private fun friendlyToolTitle(toolName: String, args: JSONObject): String = when (toolName.lowercase()) {
        "write_file" -> "Saved ${args.optString("path").ifBlank { "file" }}"
        "read_file" -> "Read ${args.optString("path").ifBlank { "file" }}"
        "list_files" -> "Checked workspace files"
        "scaffold_android_apk" -> "Scaffolded Android app"
        "generate_pdf" -> "Generated PDF"
        "inspect_apk" -> "Inspected APK"
        "install_skill_from_url" -> "Installed Skill"
        "run_terminal" -> "Ran sandbox command"
        "browse_url" -> "Fetched webpage"
        "export_zip" -> "Exported ZIP"
        else -> toolName.replace("_", " ").replaceFirstChar { it.uppercase() }
    }

    private suspend fun executeTool(
        project: WorkspaceProjectEntity,
        toolName: String,
        args: JSONObject,
        prefs: AppPreferences,
        mcpServers: List<McpServerEntity>
    ): ToolExecOutcome {
        repo.log(LogLevel.TOOL, AgentRole.CODER, toolName, "Invoking $toolName", args.toString().take(240))

        return when (toolName.lowercase()) {
            "install_skill_from_url" -> {
                val url = args.optString("url").trim()
                val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
                val res = skillImporter.importFromUrl(url, pat)
                if (res.isSuccess) {
                    val imported = res.getOrThrow()
                    imported.skills.forEach { repo.saveSkill(it) }
                    imported.mcpServers.forEach { repo.saveMcpServer(it, null) }
                    repo.log(LogLevel.INFO, AgentRole.COORDINATOR, "SkillInstall", imported.summary, url)
                    val learnedInstructions = imported.skills.joinToString("\n\n---\n\n") { s ->
                        "INSTALLED SKILL: ${s.name}\nDescription: ${s.description}\nInstructions:\n${s.systemPrompt.take(3000)}"
                    }
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.COORDINATOR,
                        output = "${imported.summary}\n\n$learnedInstructions",
                        refreshedCapabilities = true
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.COORDINATOR, "Skill install failed: ${res.exceptionOrNull()?.message}")
                }
            }

            "activate_skill" -> {
                val query = args.optString("skill_name").trim()
                val all = repo.getEnabledSkills()
                val match = all.firstOrNull {
                    it.name.equals(query, ignoreCase = true) ||
                        it.slug.equals(query, ignoreCase = true) ||
                        it.id.equals(query, ignoreCase = true) ||
                        it.name.contains(query, ignoreCase = true)
                }
                if (match != null) {
                    val refs = skillImporter.listSkillReferences(match.referencesDir)
                    val refHint = if (refs.isNotEmpty()) "\nAvailable reference files (dir='${match.referencesDir}'): ${refs.joinToString(", ")}" else ""
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.COORDINATOR,
                        output = "ACTIVATED SKILL '${match.name}':\n${match.systemPrompt}$refHint"
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.COORDINATOR, "No enabled skill found matching '$query'.")
                }
            }

            "read_skill_reference" -> {
                val dir = args.optString("skill_ref_dir")
                val file = args.optString("file")
                val res = skillImporter.readSkillReference(dir, file)
                if (res.isSuccess) {
                    ToolExecOutcome(true, AgentRole.COORDINATOR, res.getOrThrow().take(3500))
                } else {
                    ToolExecOutcome(false, AgentRole.COORDINATOR, "Reference read failed: ${res.exceptionOrNull()?.message}")
                }
            }

            "list_skill_assets" -> {
                val dir = args.optString("skill_ref_dir")
                val files = skillImporter.listSkillReferences(dir)
                val out = if (files.isEmpty()) "No bundled assets in '$dir'." else files.joinToString("\n")
                ToolExecOutcome(true, AgentRole.COORDINATOR, out)
            }

            "inspect_apk" -> {
                val relPath = args.optString("path").trim()
                val file = runCatching { workspaceSandbox.resolveSafeFile(project.directoryName, relPath) }.getOrNull()
                if (file == null || !file.exists()) {
                    ToolExecOutcome(false, AgentRole.REVIEWER, "APK file not found at '$relPath'. Attach the .apk in Chat first.")
                } else {
                    val reportRes = apkInspector.inspectApk(file)
                    if (reportRes.isSuccess) {
                        val report = reportRes.getOrThrow()
                        val reportPath = "apk_analysis_${file.nameWithoutExtension}.md"
                        workspaceSandbox.writeFile(project.directoryName, reportPath, report.markdownSummary)
                        ToolExecOutcome(
                            success = true,
                            agentRole = AgentRole.REVIEWER,
                            output = "Saved analysis to $reportPath.\n\n${report.markdownSummary.take(3600)}"
                        )
                    } else {
                        ToolExecOutcome(false, AgentRole.REVIEWER, "APK inspection failed: ${reportRes.exceptionOrNull()?.message}")
                    }
                }
            }

            "write_file" -> {
                val path = args.optString("path").ifBlank { "output.txt" }
                val content = args.optString("content")
                val res = workspaceSandbox.writeFile(project.directoryName, path, content)
                if (res.isSuccess) {
                    val isWeb = path.endsWith(".html", ignoreCase = true)
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.CODER,
                        output = "Wrote $path (${content.length} chars)",
                        artifactPath = if (isWeb) path else "",
                        artifactType = if (isWeb) ArtifactType.WEBSITE else ArtifactType.NONE
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.CODER, "Write failed: ${res.exceptionOrNull()?.message}")
                }
            }

            "read_file" -> {
                val path = args.optString("path")
                val res = workspaceSandbox.readFile(project.directoryName, path)
                if (res.isSuccess) ToolExecOutcome(true, AgentRole.CODER, "Read $path:\n${res.getOrThrow().take(2800)}")
                else ToolExecOutcome(false, AgentRole.CODER, "Read failed: ${res.exceptionOrNull()?.message}")
            }

            "list_files" -> {
                val files = workspaceSandbox.listFiles(project.directoryName)
                val listing = if (files.isEmpty()) "(workspace empty)" else files.joinToString("\n") { "${it.relativePath} (${it.sizeBytes}B)" }
                ToolExecOutcome(true, AgentRole.CODER, listing)
            }

            "generate_pdf" -> {
                val fileName = args.optString("filename").ifBlank { "devpilot_report.pdf" }
                val title = args.optString("title").ifBlank { "DevPilot Document" }
                val content = args.optString("content")
                val res = workspaceSandbox.generatePdf(project.directoryName, fileName, title, content)
                if (res.isSuccess) {
                    val file = res.getOrThrow()
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.CODER,
                        output = "Generated PDF: exports/${file.name} (${file.length()} bytes)",
                        artifactPath = "exports/${file.name}",
                        artifactType = ArtifactType.PDF
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.CODER, "PDF error: ${res.exceptionOrNull()?.message}")
                }
            }

            "scaffold_android_apk" -> {
                val appName = args.optString("app_name").ifBlank { "DevPilot App" }
                val pkg = args.optString("package_name").ifBlank { "com.devpilot.generatedapp" }
                val mainActivity = args.optString("main_activity_kotlin")
                val res = workspaceSandbox.scaffoldAndroidApkProject(
                    project.directoryName,
                    appName,
                    pkg,
                    mainActivity.takeIf { it.isNotBlank() }
                )
                if (res.isSuccess) {
                    val created = res.getOrThrow()
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.CODER,
                        output = "Scaffolded Android Compose + GitHub Actions APK project (${created.size} files).",
                        artifactPath = ".github/workflows/android-apk.yml",
                        artifactType = ArtifactType.ANDROID_PROJECT
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.CODER, "Scaffold error: ${res.exceptionOrNull()?.message}")
                }
            }

            "export_zip" -> {
                val name = args.optString("name").ifBlank { project.name }
                val res = workspaceSandbox.exportProjectZip(project.directoryName, name)
                if (res.isSuccess) {
                    val zip = res.getOrThrow()
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.DEVOPS,
                        output = "Packaged workspace ZIP: ${zip.name}",
                        artifactPath = zip.absolutePath,
                        artifactType = ArtifactType.ZIP
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.DEVOPS, "ZIP error: ${res.exceptionOrNull()?.message}")
                }
            }

            "run_terminal" -> {
                val cmd = args.optString("command")
                val res = terminalSandbox.execute(
                    projectDirName = project.directoryName,
                    command = cmd,
                    approvedByUser = prefs.autonomousTerminalEnabled
                )
                repo.log(LogLevel.TERMINAL, AgentRole.CODER, "SandboxShell", "$ $cmd (exit ${res.exitCode})")
                if (res.requiresApproval) {
                    ToolExecOutcome(false, AgentRole.CODER, res.blockedReason)
                } else {
                    val combined = buildString {
                        if (res.stdout.isNotBlank()) append(res.stdout.trim())
                        if (res.stderr.isNotBlank()) {
                            if (isNotEmpty()) append("\n")
                            append("STDERR: ").append(res.stderr.trim())
                        }
                        if (isEmpty()) append("(exit code ${res.exitCode})")
                    }
                    ToolExecOutcome(res.exitCode == 0, AgentRole.CODER, combined.take(1800))
                }
            }

            "browse_url", "agent_reach_read" -> {
                val url = args.optString("url").trim()
                val res = agentReachEngine.readWebPage(url)
                ToolExecOutcome(res.isSuccess, AgentRole.BROWSER, res.getOrElse { "Read failed: ${it.message}" })
            }

            "agent_reach_search" -> {
                val q = args.optString("query").trim()
                val res = agentReachEngine.searchWeb(q)
                ToolExecOutcome(res.isSuccess, AgentRole.BROWSER, res.getOrElse { "Search failed: ${it.message}" })
            }

            "youtube_transcript" -> {
                val url = args.optString("url").ifBlank { args.optString("video_id") }.trim()
                val res = agentReachEngine.fetchYouTubeTranscript(url)
                ToolExecOutcome(res.isSuccess, AgentRole.BROWSER, res.getOrElse { "YouTube transcript failed: ${it.message}" })
            }

            "read_reddit" -> {
                val target = args.optString("url").ifBlank { args.optString("subreddit") }.trim()
                val res = agentReachEngine.readReddit(target)
                ToolExecOutcome(res.isSuccess, AgentRole.BROWSER, res.getOrElse { "Reddit read failed: ${it.message}" })
            }

            "inspect_huggingface" -> {
                val target = args.optString("url").ifBlank { args.optString("repo_id") }.trim()
                val res = agentReachEngine.fetchHuggingFaceRepo(target)
                ToolExecOutcome(res.isSuccess, AgentRole.BROWSER, res.getOrElse { "HuggingFace read failed: ${it.message}" })
            }

            "graphify_query" -> {
                val q = args.optString("query").trim()
                val rootDir = workspaceSandbox.getWorkspaceRoot(project.directoryName)
                val graphOut = if (q.isBlank()) {
                    codeGraphEngine.buildCompactGraphSummary(rootDir)
                } else {
                    codeGraphEngine.queryGraph(rootDir, q)
                }
                ToolExecOutcome(true, AgentRole.REVIEWER, graphOut)
            }

            "ccr_retrieve" -> {
                val id = args.optString("id").trim()
                val raw = contextCompressor.retrieveOriginal(id)
                if (raw != null) ToolExecOutcome(true, AgentRole.CODER, raw.take(4000))
                else ToolExecOutcome(false, AgentRole.CODER, "CCR entry '$id' not found.")
            }

            "render_stickman_video" -> {
                val title = args.optString("title").ifBlank { "DevPilot Stickman Video" }
                val styleName = args.optString("style", "WHITEBOARD").uppercase()
                val style = runCatching { StickmanVisualStyle.valueOf(styleName) }.getOrDefault(StickmanVisualStyle.WHITEBOARD)
                val vertical = args.optBoolean("vertical_shorts", true)
                val voiceScript = args.optString("voiceover_script").trim()
                val scenesArr = args.optJSONArray("scenes")?.toString() ?: "[]"
                val parsedScenes = StickmanVideoEngine.parseScenesJson(scenesArr).ifEmpty {
                    listOf(
                        StickmanScene(title, voiceScript.ifBlank { "Welcome to $title!" }.take(90), "wave", 4f),
                        StickmanScene("Key Insight", "Built automatically with DevPilot Stickman Director.", "explain", 4f),
                        StickmanScene("Subscribe!", "Like and share for more smart videos!", "celebrate", 3.5f)
                    )
                }

                val rootDir = workspaceSandbox.getWorkspaceRoot(project.directoryName)
                val safeName = title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(28).ifBlank { "stickman" }
                val mp4RelPath = "exports/${safeName}_${System.currentTimeMillis() % 10000}.mp4"
                val mp4File = java.io.File(rootDir, mp4RelPath)

                // Optional Cartesia AI voiceover synthesis (if key configured)
                val cartesiaKey = repo.vault.getSecret(CartesiaTtsClient.SECRET_REF_CARTESIA)
                var wavFile: java.io.File? = null
                var voiceNote = "visual kinetic captions"
                val combinedNarration = voiceScript.ifBlank { parsedScenes.joinToString(". ") { it.caption } }
                if (cartesiaKey.isNotBlank() && combinedNarration.isNotBlank()) {
                    val tempWav = java.io.File(rootDir, "exports/${safeName}_voice.wav")
                    val ttsRes = cartesiaTtsClient.synthesizeWav(cartesiaKey, combinedNarration, tempWav)
                    if (ttsRes.isSuccess) {
                        wavFile = ttsRes.getOrThrow()
                        voiceNote = "Cartesia AI Sonic-2 voiceover"
                    }
                }

                val renderRes = stickmanVideoEngine.renderStickmanMp4(
                    outputMp4 = mp4File,
                    videoTitle = title,
                    scenes = parsedScenes,
                    style = style,
                    verticalShorts = vertical,
                    wavAudioFile = wavFile
                )
                if (renderRes.isSuccess) {
                    val out = renderRes.getOrThrow()
                    ToolExecOutcome(
                        success = true,
                        agentRole = AgentRole.CODER,
                        output = "Rendered Stickman MP4 ($mp4RelPath, ${out.length() / 1024} KB, ${parsedScenes.size} scenes, ${style.label}, $voiceNote). Ready to play & upload to YouTube!",
                        artifactPath = mp4RelPath,
                        artifactType = ArtifactType.VIDEO_MP4
                    )
                } else {
                    ToolExecOutcome(false, AgentRole.CODER, "Stickman MP4 render failed: ${renderRes.exceptionOrNull()?.message}")
                }
            }

            "github_push_and_build" -> {
                val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
                val owner = args.optString("owner").ifBlank { prefs.githubOwner }
                val repoName = args.optString("repo").ifBlank { prefs.githubRepo }
                val branch = args.optString("branch").ifBlank { prefs.githubBranch.ifBlank { "main" } }
                val commitMsg = args.optString("commit_message").ifBlank { "Update from DevPilot" }
                val files = workspaceSandbox.collectTextFiles(project.directoryName)
                val pushRes = integrations.pushFilesToGitHub(pat, owner, repoName, branch, files, commitMsg)
                if (pushRes.isFailure) {
                    ToolExecOutcome(false, AgentRole.DEVOPS, "GitHub push failed: ${pushRes.exceptionOrNull()?.message}")
                } else {
                    val triggerWorkflow = args.optBoolean("trigger_apk_workflow", true)
                    var summary = pushRes.getOrThrow().summary
                    if (triggerWorkflow && files.containsKey(".github/workflows/android-apk.yml")) {
                        val wfRes = integrations.triggerGitHubWorkflow(pat, owner, repoName, "android-apk.yml", branch)
                        if (wfRes.isSuccess) summary += " & triggered APK build."
                    }
                    val runUrl = pushRes.getOrThrow().externalUrl
                    repo.upsertPipelineRun(
                        PipelineRunEntity(
                            id = "pipe_${UUID.randomUUID().toString().take(8)}",
                            pipelineName = "GitHub Push & APK Build",
                            type = "GITHUB_APK",
                            target = "$owner/$repoName ($branch)",
                            status = "SUCCESS",
                            externalUrl = runUrl,
                            summary = summary
                        )
                    )
                    ToolExecOutcome(true, AgentRole.DEVOPS, summary, runUrl, ArtifactType.GITHUB_WORKFLOW)
                }
            }

            "slack_notify" -> {
                val webhook = repo.vault.getSecret(SecretVault.REF_SLACK_WEBHOOK)
                val botToken = repo.vault.getSecret(SecretVault.REF_SLACK_TOKEN)
                val channel = args.optString("channel").ifBlank { prefs.slackChannel }
                val text = args.optString("message").ifBlank { "Update from DevPilot" }
                val res = integrations.sendSlackNotification(webhook, botToken, channel, text)
                if (res.isSuccess) ToolExecOutcome(true, AgentRole.DEVOPS, res.getOrThrow().summary)
                else ToolExecOutcome(false, AgentRole.DEVOPS, "Slack failed: ${res.exceptionOrNull()?.message}")
            }

            "workspace_action" -> {
                val googleToken = repo.vault.getSecret(SecretVault.REF_GOOGLE_TOKEN)
                val service = args.optString("service").ifBlank { "DOCS" }
                val title = args.optString("title").ifBlank { "DevPilot Update" }
                val body = args.optString("body")
                val recipient = args.optString("recipient")
                val res = integrations.executeWorkspaceAction(
                    googleToken, service, title, body, recipient, prefs.workspaceIntentFallback
                )
                if (res.isSuccess) {
                    val outcome = res.getOrThrow()
                    if (outcome.fallbackIntentType.isNotBlank()) {
                        _liveState.value = _liveState.value.copy(pendingWorkspaceIntent = outcome)
                    }
                    ToolExecOutcome(true, AgentRole.DEVOPS, outcome.summary)
                } else {
                    ToolExecOutcome(false, AgentRole.DEVOPS, "Workspace error: ${res.exceptionOrNull()?.message}")
                }
            }

            "mcp_call" -> {
                val serverNameOrId = args.optString("server")
                val mcpToolName = args.optString("tool_name")
                val mcpArgs = args.optJSONObject("arguments") ?: JSONObject()
                val server = mcpServers.firstOrNull {
                    it.id.equals(serverNameOrId, ignoreCase = true) ||
                        it.name.equals(serverNameOrId, ignoreCase = true)
                } ?: mcpServers.firstOrNull()

                if (server == null) {
                    ToolExecOutcome(false, AgentRole.DEVOPS, "No enabled MCP server found matching '$serverNameOrId'.")
                } else {
                    val token = repo.vault.getSecret(server.secretRef)
                    val res = mcpClient.callTool(server, token, mcpToolName, mcpArgs)
                    repo.log(LogLevel.MCP, AgentRole.DEVOPS, server.name, "Called $mcpToolName", res.toString().take(300))
                    if (res.isSuccess) ToolExecOutcome(true, AgentRole.DEVOPS, res.getOrThrow().take(2000))
                    else ToolExecOutcome(false, AgentRole.DEVOPS, "MCP call failed: ${res.exceptionOrNull()?.message}")
                }
            }

            else -> ToolExecOutcome(false, AgentRole.CODER, "Unknown tool '$toolName'")
        }
    }

    private suspend fun handleDirectSlashCommand(
        session: ChatSessionEntity,
        project: WorkspaceProjectEntity,
        cmd: String,
        attachedPaths: List<String>
    ) {
        val parts = cmd.split(" ", limit = 2)
        val verb = parts[0].lowercase()
        val arg = parts.getOrElse(1) { "" }.trim()

        val (reply, artPath, artType) = when (verb) {
            "/install" -> {
                if (arg.isBlank()) {
                    Triple("Usage: `/install https://github.com/owner/skill-repo`", "", ArtifactType.NONE)
                } else {
                    val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
                    val res = skillImporter.importFromUrl(arg, pat)
                    if (res.isSuccess) {
                        val imported = res.getOrThrow()
                        imported.skills.forEach { repo.saveSkill(it) }
                        imported.mcpServers.forEach { repo.saveMcpServer(it, null) }
                        Triple("**${imported.summary}**\n\nReady to use automatically in chat.", "", ArtifactType.NONE)
                    } else {
                        Triple("Could not install skill: ${res.exceptionOrNull()?.message}", "", ArtifactType.NONE)
                    }
                }
            }
            "/inspect" -> {
                val targetPath = arg.ifBlank { attachedPaths.firstOrNull { it.endsWith(".apk", true) }.orEmpty() }
                val file = runCatching { workspaceSandbox.resolveSafeFile(project.directoryName, targetPath) }.getOrNull()
                if (file == null || !file.exists()) {
                    Triple("Attach an `.apk` file in chat first, then type `/inspect`.", "", ArtifactType.NONE)
                } else {
                    val rep = apkInspector.inspectApk(file)
                    if (rep.isSuccess) {
                        val report = rep.getOrThrow()
                        val mdPath = "apk_analysis_${file.nameWithoutExtension}.md"
                        workspaceSandbox.writeFile(project.directoryName, mdPath, report.markdownSummary)
                        Triple(report.markdownSummary.take(2600), "", ArtifactType.NONE)
                    } else {
                        Triple("APK inspection failed: ${rep.exceptionOrNull()?.message}", "", ArtifactType.NONE)
                    }
                }
            }
            "/sh", "/terminal" -> {
                val res = terminalSandbox.execute(project.directoryName, arg, approvedByUser = false)
                val out = if (res.requiresApproval) res.blockedReason else (res.stdout + "\n" + res.stderr).trim().ifBlank { "(exit ${res.exitCode})" }
                Triple("```text\n$out\n```", "", ArtifactType.NONE)
            }
            "/pdf" -> {
                val split = arg.split("|", limit = 2)
                val title = split.getOrNull(0)?.trim().orEmpty().ifBlank { "DevPilot Document" }
                val body = split.getOrNull(1)?.trim().orEmpty().ifBlank { "Generated on device by DevPilot." }
                val file = workspaceSandbox.generatePdf(project.directoryName, title, title, body).getOrNull()
                if (file != null) Triple("Created PDF **${file.name}**.", "exports/${file.name}", ArtifactType.PDF)
                else Triple("Could not create PDF.", "", ArtifactType.NONE)
            }
            "/apk" -> {
                val tokens = arg.split(" ").filter { it.isNotBlank() }
                val appName = tokens.getOrNull(0) ?: "DevPilotApp"
                val pkg = tokens.getOrNull(1) ?: "com.devpilot.app"
                val created = workspaceSandbox.scaffoldAndroidApkProject(project.directoryName, appName, pkg).getOrNull()
                if (created != null) {
                    Triple(
                        "Scaffolded Android app project (`$appName`, ${created.size} files) with GitHub Actions APK build.",
                        ".github/workflows/android-apk.yml",
                        ArtifactType.ANDROID_PROJECT
                    )
                } else Triple("Could not scaffold Android project.", "", ArtifactType.NONE)
            }
            "/zip" -> {
                val zip = workspaceSandbox.exportProjectZip(project.directoryName, project.name).getOrNull()
                if (zip != null) Triple("Exported **${zip.name}**.", zip.absolutePath, ArtifactType.ZIP)
                else Triple("ZIP export failed.", "", ArtifactType.NONE)
            }
            "/probe" -> {
                val rep = harnessEngine.probeWorkspace(project.directoryName)
                val body = if (rep.checkedFiles.isEmpty()) {
                    "No HTML, JS, CSS, or Kotlin files in this workspace yet to probe."
                } else {
                    buildString {
                        append("**Harness² Sandbox Probe — Score: ${rep.score}/100**\n")
                        append("Checked: ${rep.checkedFiles.joinToString(", ")}\n\n")
                        if (rep.passedChecks.isNotEmpty()) {
                            append("**Passed:**\n")
                            rep.passedChecks.forEach { append("• $it\n") }
                        }
                        if (rep.issues.isNotEmpty()) {
                            append("\n**Issues found:**\n")
                            rep.issues.forEach { append("• $it\n") }
                        }
                    }.trim()
                }
                Triple(body, "", ArtifactType.NONE)
            }
            "/evolve" -> {
                val enabledSkills = repo.getEnabledSkills()
                val targetSkill = if (arg.isNotBlank()) {
                    enabledSkills.firstOrNull {
                        it.name.contains(arg, true) || it.slug.equals(arg.trim().removePrefix("/"), true)
                    }
                } else {
                    enabledSkills.firstOrNull { !it.isBuiltIn } ?: enabledSkills.firstOrNull()
                }
                if (targetSkill == null) {
                    Triple("No matching skill found to optimize. Open **Hub → Skills** to add one.", "", ArtifactType.NONE)
                } else {
                    val prefs = repo.prefs.preferencesFlow.first()
                    val route = AutoModelRouter.resolveRoute(
                        prompt = "Optimize skill ${targetSkill.name}",
                        agentRole = AgentRole.REVIEWER,
                        providers = repo.getProviders(),
                        rules = repo.getRoutingRules(),
                        prefs = prefs,
                        hasApiKey = { repo.vault.hasSecret(it.secretRef) }
                    )
                    val target = route.primary
                    if (target == null) {
                        Triple("Connect an API key in **Hub → Providers** first so Harness² can optimize **${targetSkill.name}**.", "", ArtifactType.NONE)
                    } else {
                        val key = repo.vault.getSecret(target.provider.secretRef)
                        val related = repo.getEnabledHarnessLessons().filter { it.targetSkillId == targetSkill.id }
                        val res = harnessEngine.optimizeSkillWithHarness(targetSkill, related, target.provider, key, target.modelId)
                        if (res.success && res.upgradedSkill != null) {
                            repo.saveSkill(res.upgradedSkill)
                            res.learnedLesson?.let { repo.saveHarnessLesson(it) }
                            Triple(
                                "**${res.summary}**\n\nUpgraded rule saved to your Harness² Playbook: *${res.learnedLesson?.ruleText.orEmpty()}*",
                                "",
                                ArtifactType.NONE
                            )
                        } else {
                            Triple(res.summary, "", ArtifactType.NONE)
                        }
                    }
                }
            }
            else -> Triple(
                "Commands: `/install <github_url>`, `/probe`, `/evolve <skill>`, `/inspect`, `/sh <cmd>`, `/pdf Title | Body`, `/apk AppName com.pkg`, `/zip`, or `/<skill-name>`.",
                "",
                ArtifactType.NONE
            )
        }

        repo.addMessage(
            ChatMessageEntity(
                sessionId = session.id,
                role = "ASSISTANT",
                agentRole = AgentRole.DEVOPS.name,
                content = reply,
                routedProviderName = "On-Device Sandbox",
                routedModelId = "Local",
                routingReason = "Local command",
                artifactPath = artPath,
                artifactType = artType.name
            )
        )
    }

    /**
     * Token-efficient system prompt designed to work cleanly across BOTH top flagship APIs
     * and free/community relays with tighter TPM/context limits.
     */
    private fun buildAgentSystemPrompt(
        allEnabledSkills: List<AgentSkillEntity>,
        activeSkills: List<AgentSkillEntity>,
        mcpTools: List<com.example.engine.mcp.McpToolDefinition>,
        harnessLessons: List<HarnessLessonEntity> = emptyList(),
        hasVisionImages: Boolean = false,
        buildModeHint: String = "WEB_APP",
        compact: Boolean = false
    ): String {
        val harnessBlock = harnessEngine.formatLessonsForPrompt(harnessLessons)
        val modeDirective = when (buildModeHint.uppercase()) {
            "ANDROID_APP" -> "\nACTIVE MODE: ANDROID APP BUILDER. Always save a complete, interactive Material 3 mobile-first app preview as <file path=\"index.html\">...</file> first so the user can test every screen live inside the chat phone frame right away (and tap Build APK whenever ready)."
            "WEB_APP" -> "\nACTIVE MODE: WEB APP & GAME BUILDER. Always save a complete, self-contained runnable <file path=\"index.html\">...</file> (with embedded CSS + JS, smooth animations, touch/click controls) so the Live Interactive Preview Card and Chrome Browser open immediately."
            "VIDEO_STUDIO" -> "\nACTIVE MODE: STICKMAN VIDEO DIRECTOR STUDIO. When the user says 'Make a video', first suggest 3–4 engaging video topics. Once they pick a topic (or provide one), emit <tool_call>{\"name\":\"render_stickman_video\",\"args\":{\"title\":\"...\",\"style\":\"WHITEBOARD|CHALKBOARD|NEON_DARK|SKETCH\",\"vertical_shorts\":true,\"voiceover_script\":\"...\",\"scenes\":[{\"title\":\"...\",\"caption\":\"...\",\"pose\":\"wave|explain|think|run|celebrate|chart\",\"duration_sec\":3.5}]}}</tool_call> to render a real on-device MP4 with zero extra LLM tokens."
            else -> "\nACTIVE MODE: RESEARCH, SKILLS & REPOS (Agent-Reach + GitHub + HuggingFace + MCP). Use agent_reach_search, agent_reach_read, youtube_transcript, read_reddit, inspect_huggingface, install_skill_from_url, and graphify_query."
        }
        val ponytailPrinciple = "\nSENIOR DEV RULE (Ponytail): Write clean, crisp, minimal, working code — zero bloat, zero placeholder TODOs, zero half-finished files."

        if (compact) {
            val visionHint = if (hasVisionImages) " Match the exact colors, layout, and UI style of the attached screenshot." else ""
            return """
                You are DevPilot, an autonomous on-device engineer.$modeDirective$visionHint$ponytailPrinciple$harnessBlock
                To save any runnable UI/app/game file, ALWAYS emit:
                <file path="index.html">...complete file content...</file>
                To call tools, emit:
                <tool_call>{"name":"tool_name","args":{...}}</tool_call>
                Tools: write_file, read_file, list_files, scaffold_android_apk, render_stickman_video, agent_reach_search, agent_reach_read, youtube_transcript, read_reddit, inspect_huggingface, graphify_query, install_skill_from_url, generate_pdf, inspect_apk, run_terminal, export_zip.
                Never leave an empty reply after writing a file.
            """.trimIndent()
        }

        val skillCatalog = if (allEnabledSkills.isEmpty()) "" else {
            "\nSkills: " + allEnabledSkills.take(8).joinToString(", ") {
                if (it.slug.isNotBlank()) "${it.name} (/${it.slug})" else it.name
            }
        }
        val activeSkillBodies = if (activeSkills.isEmpty()) "" else {
            "\n\nACTIVE SKILLS:\n" + activeSkills.take(2).joinToString("\n\n") {
                "[${it.name}]: ${it.systemPrompt.take(1200)}"
            }
        }
        val mcpSection = if (mcpTools.isEmpty()) "" else {
            "\nMCP Tools (use mcp_call): " + mcpTools.take(8).joinToString(", ") { "${it.serverName}/${it.name}" }
        }
        val visionSection = if (!hasVisionImages) "" else {
            "\nUI VISION MODE: Inspect the attached screenshot's exact hex colors, typography, card radii, borders, and layout rhythm, then faithfully build the requested app/website matching that visual system."
        }

        return """
            You are DevPilot, a skilled autonomous Software Engineer, UI/UX Designer & Video Director running locally on Android.$modeDirective$ponytailPrinciple$visionSection$skillCatalog$activeSkillBodies$harnessBlock$mcpSection
            
            HOW TO ACT:
            - To write any file cleanly without JSON escaping errors, ALWAYS emit:
              <file path="index.html">...complete runnable file content...</file>
            - To call tools, emit:
              <tool_call>{"name":"tool_name","args":{...}}</tool_call>
            - Wait for tool results, then give a concise summary of what you built (never reply with bare "Done!").
            
            TOOLS:
            - Code & Preview: write_file {path,content} | read_file {path} | list_files {} | graphify_query {query} | ccr_retrieve {id}
            - Mobile & Files: scaffold_android_apk {app_name,package_name,main_activity_kotlin} | generate_pdf {filename,title,content} | export_zip {name} | inspect_apk {path} | run_terminal {command}
            - Video Studio: render_stickman_video {title,style,vertical_shorts,voiceover_script,scenes}
            - Agent-Reach & Repos (Free, No Key): agent_reach_search {query} | agent_reach_read {url} | youtube_transcript {url} | read_reddit {url} | inspect_huggingface {url} | install_skill_from_url {url} | activate_skill {skill_name}
            - Cloud & MCP: github_push_and_build {owner,repo,branch,commit_message} | slack_notify {channel,message} | workspace_action {service,title,body,recipient} | mcp_call {server,tool_name,arguments}
        """.trimIndent()
    }

    private suspend fun fetchUrlSummary(url: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return@withContext false to "Invalid URL scheme."
        }
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "DevPilot/1.0").get().build()
            rawHttp.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val text = raw
                    .replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(2000)
                (resp.isSuccessful) to "HTTP ${resp.code} from $url:\n$text"
            }
        }.getOrElse { false to "Fetch failed: ${it.message}" }
    }

    private fun matchSkills(prompt: String, skills: List<AgentSkillEntity>): List<AgentSkillEntity> {
        val lower = prompt.lowercase()
        return skills.filter { skill ->
            skill.triggersCsv.split(",").map { it.trim().lowercase() }
                .any { trigger -> trigger.isNotBlank() && lower.contains(trigger) }
        }
    }

    private fun buildWorkspaceSummary(
        project: WorkspaceProjectEntity,
        files: List<com.example.engine.sandbox.WorkspaceFileItem>,
        attachedPaths: List<String>
    ): String {
        val fileList = if (files.isEmpty()) "empty" else files.take(20).joinToString(", ") { it.relativePath }
        val attachNote = if (attachedPaths.isEmpty()) "" else " | Attached: ${attachedPaths.joinToString(", ")}"
        return "${project.name} (files: $fileList)$attachNote"
    }

    private fun extractFencedBlock(text: String, lang: String): String {
        val closed = Regex("```$lang\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!closed.isNullOrBlank()) return closed
        // Recover unclosed code fence if model hit maxTokens
        val unclosed = Regex("```$lang\\s*([\\s\\S]+)$", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.trim()
        return unclosed.orEmpty()
    }

    /**
     * Auto-bundles separate HTML + CSS + JS fenced blocks (or raw <!DOCTYPE html>) into a
     * single runnable index.html so users ALWAYS get an interactive Live Preview right in Chat.
     */
    private fun autoBundleRunnableHtml(text: String): String {
        var html = extractFencedBlock(text, "html")
        val css = extractFencedBlock(text, "css")
        val js = extractFencedBlock(text, "javascript").ifBlank { extractFencedBlock(text, "js") }

        if (html.isBlank()) {
            val rawIdx = text.indexOf("<!DOCTYPE html>", ignoreCase = true)
                .takeIf { it >= 0 } ?: text.indexOf("<html", ignoreCase = true)
            if (rawIdx >= 0) {
                html = text.substring(rawIdx).substringBefore("```").trim()
            }
        }
        if (html.isBlank()) return ""

        // Ensure closing tags if model truncated near the end
        val lower = html.lowercase()
        val sb = StringBuilder(html)
        if (css.isNotBlank() && !lower.contains(css.take(32).lowercase())) {
            val styleTag = "\n<style>\n$css\n</style>\n"
            val headClose = sb.indexOf("</head>", ignoreCase = true)
            if (headClose >= 0) sb.insert(headClose, styleTag) else sb.insert(0, styleTag)
        }
        if (js.isNotBlank() && !lower.contains(js.take(32).lowercase())) {
            val scriptTag = "\n<script>\n$js\n</script>\n"
            val bodyClose = sb.indexOf("</body>", ignoreCase = true)
            if (bodyClose >= 0) sb.insert(bodyClose, scriptTag) else sb.append(scriptTag)
        }
        val finalStr = sb.toString()
        return if (finalStr.contains("<html", ignoreCase = true)) {
            if (!finalStr.contains("</html>", ignoreCase = true)) "$finalStr\n</body>\n</html>" else finalStr
        } else {
            "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0\"></head><body>$finalStr</body></html>"
        }
    }

    private fun serializeTraces(traces: List<AgentStepTrace>): String {
        val arr = JSONArray()
        for (t in traces) {
            arr.put(JSONObject().apply {
                put("agentRole", t.agentRole)
                put("title", t.title)
                put("detail", t.detail)
                put("status", t.status)
                put("modelUsed", t.modelUsed)
            })
        }
        return arr.toString()
    }

    data class ParsedToolCall(val name: String, val args: JSONObject)

    private data class ToolExecOutcome(
        val success: Boolean,
        val agentRole: AgentRole,
        val output: String,
        val artifactPath: String = "",
        val artifactType: ArtifactType = ArtifactType.NONE,
        val refreshedCapabilities: Boolean = false
    )

    companion object {
        private const val MAX_REACT_TURNS = 6

        /**
         * Resilient parser supporting:
         * 1. `<file path="index.html">...</file>` blocks (AND unclosed truncated `<file path="...">` recovery!)
         * 2. `<tool_call>{...}</tool_call>` with automatic unescaped newline repair
         */
        fun extractFileBlocks(text: String): List<Pair<String, String>> {
            val files = mutableListOf<Pair<String, String>>()
            val matchedPaths = mutableSetOf<String>()

            // 1. Parse clean closed <file path="...">...</file> blocks
            val fileRegex = Regex("""<file\s+path=["']([^"']+)["']\s*>([\s\S]*?)</file>""", RegexOption.IGNORE_CASE)
            fileRegex.findAll(text).forEach { m ->
                val path = m.groupValues[1].trim()
                val content = m.groupValues[2].trim('\n', '\r')
                if (path.isNotBlank()) {
                    matchedPaths.add(path)
                    files.add(path to content)
                }
            }

            // 1b. Recover unclosed <file path="..."> block if model hit token limit (fixes Bubble Shooter "Done!" bug!)
            val remaining = fileRegex.replace(text, "")
            val unclosedFileRegex = Regex("""<file\s+path=["']([^"']+)["']\s*>([\s\S]+)$""", RegexOption.IGNORE_CASE)
            unclosedFileRegex.find(remaining)?.let { m ->
                val path = m.groupValues[1].trim()
                val content = m.groupValues[2].trim('\n', '\r')
                if (path.isNotBlank() && content.length > 40 && path !in matchedPaths) {
                    val repairedContent = if (path.endsWith(".html", true) && !content.contains("</html>", true)) {
                        "$content\n</body>\n</html>"
                    } else content
                    files.add(path to repairedContent)
                }
            }
            return files
        }

        fun parseToolCalls(text: String): List<ParsedToolCall> {
            val calls = mutableListOf<ParsedToolCall>()

            // 1. Parse closed & unclosed <file path="..."> blocks into write_file calls
            extractFileBlocks(text).forEach { (path, content) ->
                calls.add(
                    ParsedToolCall(
                        name = "write_file",
                        args = JSONObject().put("path", path).put("content", content)
                    )
                )
            }

            // 2. Parse <tool_call>{...}</tool_call> with resilient JSON repair
            val toolRegex = Regex("""<tool_call>\s*(?:```json\s*)?(\{[\s\S]*?\})\s*(?:```)?\s*</tool_call>""", RegexOption.IGNORE_CASE)
            toolRegex.findAll(text).forEach { match ->
                val rawJson = match.groupValues[1].trim()
                val parsed = parseJsonLenient(rawJson)
                if (parsed != null) {
                    val name = parsed.optString("name").ifBlank { parsed.optString("tool") }
                    val args = parsed.optJSONObject("args") ?: parsed.optJSONObject("arguments") ?: JSONObject()
                    if (name.isNotBlank()) {
                        calls.add(ParsedToolCall(name = name, args = args))
                    }
                }
            }
            return calls
        }

        fun stripToolCalls(text: String): String = text
            .replace(Regex("""<file\s+path=["'][^"']+["']\s*>[\s\S]*?</file>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<file\s+path=["'][^"']+["']\s*>[\s\S]+$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<tool_call>[\s\S]*?</tool_call>""", RegexOption.IGNORE_CASE), "")
            .trim()

        private fun parseJsonLenient(raw: String): JSONObject? {
            runCatching { return JSONObject(raw) }
            // Repair raw unescaped newlines/tabs inside JSON string literals
            val repaired = StringBuilder()
            var inString = false
            var escaped = false
            for (ch in raw) {
                when {
                    escaped -> {
                        repaired.append(ch)
                        escaped = false
                    }
                    ch == '\\' && inString -> {
                        repaired.append(ch)
                        escaped = true
                    }
                    ch == '"' -> {
                        repaired.append(ch)
                        inString = !inString
                    }
                    inString && ch == '\n' -> repaired.append("\\n")
                    inString && ch == '\r' -> Unit
                    inString && ch == '\t' -> repaired.append("\\t")
                    else -> repaired.append(ch)
                }
            }
            return runCatching { JSONObject(repaired.toString()) }.getOrNull()
        }
    }
}
