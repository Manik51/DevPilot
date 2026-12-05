package com.example.data.repository

import com.example.data.local.*
import com.example.security.SecretVault
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class DevPilotRepository(
    private val db: AppDatabase,
    val vault: SecretVault,
    val prefs: PreferencesStore
) {
    val providersFlow: Flow<List<ApiProviderEntity>> = db.apiProviderDao().observeAll()
    val routingRulesFlow: Flow<List<ModelRoutingRuleEntity>> = db.routingRuleDao().observeAll()
    val sessionsFlow: Flow<List<ChatSessionEntity>> = db.chatDao().observeSessions()
    val skillsFlow: Flow<List<AgentSkillEntity>> = db.skillDao().observeAll()
    val mcpServersFlow: Flow<List<McpServerEntity>> = db.mcpServerDao().observeAll()
    val projectsFlow: Flow<List<WorkspaceProjectEntity>> = db.workspaceDao().observeAll()
    val workflowRunsFlow: Flow<List<WorkflowRunEntity>> = db.telemetryDao().observeWorkflowRuns()
    val pipelineRunsFlow: Flow<List<PipelineRunEntity>> = db.telemetryDao().observePipelineRuns()
    val auditLogsFlow: Flow<List<AuditLogEntity>> = db.telemetryDao().observeAuditLogs()
    val harnessLessonsFlow: Flow<List<HarnessLessonEntity>> = db.harnessLessonDao().observeAll()

    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>> =
        db.chatDao().observeMessages(sessionId)

    suspend fun getMessages(sessionId: String): List<ChatMessageEntity> =
        db.chatDao().getMessages(sessionId)

    suspend fun getProviders(): List<ApiProviderEntity> = db.apiProviderDao().getAll()

    suspend fun getProvider(id: String): ApiProviderEntity? = db.apiProviderDao().getById(id)

    suspend fun saveProvider(provider: ApiProviderEntity, apiKey: String? = null) {
        if (apiKey != null) {
            if (apiKey.isNotBlank()) {
                vault.putSecret(provider.secretRef, apiKey)
            } else if (!provider.requiresApiKey) {
                vault.deleteSecret(provider.secretRef)
            }
        }
        db.apiProviderDao().upsert(provider)
    }

    suspend fun deleteProvider(provider: ApiProviderEntity) {
        vault.deleteSecret(provider.secretRef)
        db.apiProviderDao().deleteById(provider.id)
    }

    suspend fun getRoutingRules(): List<ModelRoutingRuleEntity> = db.routingRuleDao().getAll()

    suspend fun saveRoutingRule(rule: ModelRoutingRuleEntity) = db.routingRuleDao().upsert(rule)

    suspend fun createSession(
        title: String,
        workspaceId: String,
        mode: AgentMode = AgentMode.MULTI_AGENT
    ): ChatSessionEntity {
        val session = ChatSessionEntity(
            id = "sess_${UUID.randomUUID().toString().take(8)}",
            title = title,
            workspaceId = workspaceId,
            agentMode = mode.name
        )
        db.chatDao().upsertSession(session)
        prefs.setActiveSession(session.id)
        return session
    }

    suspend fun updateSession(session: ChatSessionEntity) = db.chatDao().upsertSession(session)

    suspend fun deleteSession(sessionId: String) {
        db.chatDao().deleteMessagesForSession(sessionId)
        db.chatDao().deleteSession(sessionId)
    }

    suspend fun addMessage(message: ChatMessageEntity): Long = db.chatDao().insertMessage(message)

    suspend fun getEnabledSkills(): List<AgentSkillEntity> = db.skillDao().getEnabled()

    suspend fun saveSkill(skill: AgentSkillEntity) = db.skillDao().upsert(skill)

    suspend fun deleteSkill(id: String) = db.skillDao().deleteById(id)

    suspend fun getEnabledMcpServers(): List<McpServerEntity> = db.mcpServerDao().getEnabled()

    suspend fun saveMcpServer(server: McpServerEntity, authToken: String? = null) {
        if (authToken != null && server.secretRef.isNotBlank()) {
            if (authToken.isNotBlank()) vault.putSecret(server.secretRef, authToken)
            else vault.deleteSecret(server.secretRef)
        }
        db.mcpServerDao().upsert(server)
    }

    suspend fun deleteMcpServer(server: McpServerEntity) {
        if (server.secretRef.isNotBlank()) vault.deleteSecret(server.secretRef)
        db.mcpServerDao().deleteById(server.id)
    }

    suspend fun getProject(id: String): WorkspaceProjectEntity? = db.workspaceDao().getById(id)

    suspend fun saveProject(project: WorkspaceProjectEntity) = db.workspaceDao().upsert(project)

    suspend fun deleteProject(id: String) = db.workspaceDao().deleteById(id)

    suspend fun upsertWorkflowRun(run: WorkflowRunEntity) = db.telemetryDao().upsertWorkflowRun(run)

    suspend fun upsertPipelineRun(run: PipelineRunEntity) = db.telemetryDao().upsertPipelineRun(run)

    suspend fun log(
        level: LogLevel,
        agentRole: AgentRole,
        category: String,
        message: String,
        details: String = ""
    ) {
        db.telemetryDao().insertAuditLog(
            AuditLogEntity(
                level = level.name,
                agentRole = agentRole.name,
                category = category,
                message = vault.redact(message),
                details = vault.redact(details)
            )
        )
    }

    suspend fun clearAuditLogs() = db.telemetryDao().clearAuditLogs()

    suspend fun getRecentAuditLogs(): List<AuditLogEntity> = db.telemetryDao().getRecentAuditLogs()

    suspend fun getEnabledHarnessLessons(): List<HarnessLessonEntity> = db.harnessLessonDao().getEnabled()

    suspend fun saveHarnessLesson(lesson: HarnessLessonEntity) = db.harnessLessonDao().upsert(lesson)

    suspend fun incrementHarnessLessonApplied(id: String) = db.harnessLessonDao().incrementApplied(id)

    suspend fun deleteHarnessLesson(id: String) = db.harnessLessonDao().deleteById(id)

    suspend fun clearHarnessLessons() = db.harnessLessonDao().clearAll()

    /**
     * Seeds default open-source provider presets (no hardcoded keys), starter engineering skills,
     * default routing rules, and an initial workspace + session on first launch.
     */
    suspend fun ensureSeeded() {
        val existingProviders = db.apiProviderDao().getAll()
        val existingById = existingProviders.associateBy { it.id }
        val toUpsert = mutableListOf<ApiProviderEntity>()
        for (preset in com.example.engine.llm.ProviderCatalog.presets) {
            val current = existingById[preset.id]
            if (current == null) {
                toUpsert.add(preset.toEntity())
            } else if (preset.defaultDailyTokenQuota > 0L &&
                current.rateLimitTokensTotal < preset.defaultDailyTokenQuota &&
                !current.quotaTierNote.startsWith("Live Verified")
            ) {
                // Upgrade outdated small defaults (e.g. old 100K on Bansos/Groq/Mistral) to true official quotas
                val newRemaining = (preset.defaultDailyTokenQuota - current.tokensUsedTotal).coerceAtLeast(0L)
                toUpsert.add(
                    current.copy(
                        rateLimitTokensTotal = preset.defaultDailyTokenQuota,
                        rateLimitTokensRemaining = newRemaining,
                        rateLimitResetText = preset.defaultResetWindow,
                        quotaTierNote = preset.quotaTierNote
                    )
                )
            }
        }
        if (toUpsert.isNotEmpty()) {
            db.apiProviderDao().upsertAll(toUpsert)
        }

        val existingRules = db.routingRuleDao().getAll()
        if (existingRules.isEmpty()) {
            db.routingRuleDao().upsertAll(
                TaskCategory.entries.map { cat ->
                    ModelRoutingRuleEntity(
                        taskCategory = cat.name,
                        providerId = "",
                        modelId = "",
                        autoEnabled = true
                    )
                }
            )
        }

        val existingSkillIds = db.skillDao().getAll().map { it.id }.toSet()
        val builtInSkills = listOf(
            AgentSkillEntity(
                id = "skill_game_studio_director",
                name = "Claude Code Game Studio",
                slug = "game-studio",
                description = "Multi-department indie game studio (Director, Mechanics, Level Design, Particle Juice, WebAudio SFX & Mobile Touch QA) for playable 60fps HTML5 games.",
                triggersCsv = "game,shooter,bubble,arcade,platformer,puzzle,racing,snake,tetris,rpg,canvas,sprite,physics,level,score,combo,flappy,space",
                systemPrompt = "Act as a full Claude Code Game Studio multi-department team when building any game: (1) Game Director — define core loop, win/lose conditions, escalating difficulty curve, and instant restart; (2) Mechanics & Physics Engineer — write rock-solid 60fps requestAnimationFrame delta-time physics and accurate collision detection; (3) Juice, Visuals & Audio Designer — add expressive vibrant palettes, hit-stop micro-shake, floating score popups, particle bursts, combo multipliers, and procedural WebAudio API sound effects (zero external audio files needed); (4) Mobile Touch QA — implement responsive touch/pointer + drag/tap controls that work effortlessly inside Android WebView portrait screens with localStorage high-score persistence. Always output a complete, immediately playable single-file index.html.",
                allowedToolsCsv = "write_file,read_file,export_zip",
                argumentHint = "[game genre, mechanics & visual theme]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_free_wasm_sandbox",
                name = "Unlimited Free Local + Pyodide Sandbox",
                slug = "sandbox",
                description = "Zero-cost unlimited on-device HTML/JS/CSS server, local shell sandbox, and browser Pyodide WebAssembly Python runner — no paid E2B cloud needed.",
                triggersCsv = "sandbox,python,pyodide,wasm,run code,execute,script,data analysis,chart,e2b,notebook,terminal",
                systemPrompt = "Use DevPilot's 100% free, unlimited on-device sandbox architecture (LocalPreviewServer + WorkspaceSandbox + TerminalSandbox). When the user wants to run interactive Python code, data visualizations, or notebooks without paid cloud sandboxes like E2B, build a sleek self-contained index.html powered by Pyodide WebAssembly (https://cdn.jsdelivr.net/pyodide/v0.26.4/full/pyodide.js) so Python executes directly inside the live preview browser with zero server fees, zero API limits, and instant output rendering.",
                allowedToolsCsv = "write_file,read_file,run_terminal,export_zip",
                argumentHint = "[code or Python notebook to run]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_stickman_video_director",
                name = "Stickman Video Director",
                slug = "stickman-video",
                description = "Scripts punchy short-form explainers, generates Cartesia AI voiceover, and renders zero-token on-device MP4 stickman videos ready for YouTube.",
                triggersCsv = "video,stickman,youtube,short,reel,explainer,voiceover,animation,mp4,narration,script",
                systemPrompt = "Operate as Stickman Video Director: craft a hook-first, high-retention 15–45 second narration script broken into 4–7 tight visual scenes (3–6s each) with distinct stickman poses (wave, explain, point, think, run, shock, celebrate) and crisp bold headlines. Invoke generate_stickman_video with structured scenes JSON and voiceover_script so DevPilot synthesizes audio and renders a real local MP4 natively at zero video-API token cost.",
                allowedToolsCsv = "generate_stickman_video,write_file,agent_reach_search,youtube_transcript",
                argumentHint = "[video topic & style: WHITEBOARD, CHALKBOARD, NEON_DARK]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_agent_reach_research",
                name = "Agent-Reach Omnichannel Research",
                slug = "reach",
                description = "Zero-key deep web search, clean webpage reading, YouTube transcript analysis, Reddit thread digestion, and HuggingFace repo/model inspection.",
                triggersCsv = "research,search,web,youtube,transcript,reddit,huggingface,hf,summarize,article,docs,repo,github",
                systemPrompt = "Use DevPilot's native Agent-Reach tools (agent_reach_search, agent_reach_read, youtube_transcript, read_reddit, inspect_huggingface) to gather verified live facts before answering. Synthesize findings into concise, actionable insights with citations and concrete next steps.",
                allowedToolsCsv = "agent_reach_search,agent_reach_read,youtube_transcript,read_reddit,inspect_huggingface,install_skill_from_url",
                argumentHint = "[URL, YouTube video, or research topic]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_rtk_headroom_optimizer",
                name = "RTK + Headroom Token Optimizer",
                slug = "compress",
                description = "Token-lean execution mode inspired by RTK & Headroom: prunes noisy outputs, writes compact high-signal code, and minimizes context burn.",
                triggersCsv = "token,compress,optimize,fast,lean,rtk,headroom,budget,save tokens,concise",
                systemPrompt = "Maximize token efficiency using RTK + Headroom principles: avoid verbose boilerplate, avoid repeating unchanged code blocks in chat explanations, summarize tool results to high-signal essentials, and write clean, modular code in minimum tool turns.",
                allowedToolsCsv = "read_file,write_file,graphify_query,run_terminal",
                argumentHint = "[task to run with minimal token burn]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_graphify_architect",
                name = "Graphify Codebase Architect",
                slug = "graphify",
                description = "Builds a 0-token structural knowledge graph of workspace files, imports, classes, and dependencies before refactoring.",
                triggersCsv = "graph,architecture,refactor,structure,dependencies,codebase,map,analyze project,debug",
                systemPrompt = "Before modifying multi-file projects or debugging complex issues, invoke graphify_query to inspect the workspace's structural knowledge graph (files, symbols, imports, and dependency edges) so edits are surgical and never break dependent modules.",
                allowedToolsCsv = "graphify_query,read_file,write_file,list_files",
                argumentHint = "[symbol or architecture question]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_autogpt_ponytail_loop",
                name = "AutoGPT + Ponytail Autonomous Loop",
                slug = "autopilot",
                description = "Autonomous multi-step Plan → Act → Verify → Self-Heal workflow chaining for end-to-end app, game, and automation builds.",
                triggersCsv = "autonomous,autogpt,ponytail,end to end,complete,full build,workflow,chain,self heal,agent",
                systemPrompt = "Follow an AutoGPT + Ponytail autonomous execution loop: (1) Draft a concise step plan; (2) Execute file writes and tools sequentially; (3) Verify every generated artifact (HTML/JS syntax, Kotlin structure, missing assets, edge cases); (4) Self-correct any issues before reporting final completion with clear access actions.",
                allowedToolsCsv = "write_file,read_file,list_files,graphify_query,run_terminal,scaffold_android_apk,export_zip",
                argumentHint = "[autonomous goal to complete end-to-end]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_langchain_awesome_agents",
                name = "LangChain + Awesome-LLM Multi-Agent Pack",
                slug = "agents",
                description = "Structured ReAct tool-calling and specialist personas (Full-Stack Architect, Code Reviewer, Researcher, Prompt Engineer, Data Analyst).",
                triggersCsv = "langchain,react,multi agent,review,audit,architect,data analyst,specialist,prompt",
                systemPrompt = "Adopt structured LangChain ReAct reasoning (Thought → Tool Action → Observation → Synthesis) and switch cleanly between specialist personas from Awesome-LLM-Apps (Architect, Security/Code Reviewer, Research Analyst, UX Specialist) to deliver thorough, production-grade results.",
                allowedToolsCsv = "read_file,write_file,graphify_query,agent_reach_search,agent_reach_read,generate_pdf",
                argumentHint = "[specialist task or code review]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_ui_vision_designer",
                name = "UI/UX Vision Designer",
                slug = "ui-vision",
                description = "Analyzes attached UI screenshots to extract exact color tokens, typography, spacing, and layouts, then builds matching apps or websites.",
                triggersCsv = "ui,ux,theme,design,screenshot,image,clone ui,recreate,layout,color,style,material,expressive",
                systemPrompt = "When the user attaches a UI/UX reference screenshot, perform a meticulous visual design-system audit first: extract exact hex palette (background, surface, card, primary, accent, text ink), typography weights/scales, corner radii, border/shadow depth, navigation structure, and component density. Then faithfully apply that exact visual language and layout rhythm to build the user's requested app or website (never copying placeholder text verbatim; adapt seamlessly to the user's app domain).",
                allowedToolsCsv = "write_file,scaffold_android_apk,read_file,export_zip",
                argumentHint = "[target app or website description]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_android_apk",
                name = "Android Compose + APK Pipeline",
                slug = "android-apk",
                description = "Scaffolds Kotlin/Jetpack Compose Android apps with live interactive phone preview + automated GitHub Actions APK build workflow.",
                triggersCsv = "apk,android,kotlin,compose,mobile app",
                systemPrompt = "When generating Android apps, scaffold complete Gradle Kotlin DSL projects with Jetpack Compose, Material 3 Expressive UI, AndroidManifest.xml, and .github/workflows/android-apk.yml AND also generate a matching mobile-sized live interactive preview in index.html so the user can test the app immediately right in chat.",
                allowedToolsCsv = "scaffold_android_apk,inspect_apk,write_file,export_zip,github_push_and_build",
                argumentHint = "[app name and features]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_web_studio",
                name = "Responsive Web Studio",
                slug = "web-studio",
                description = "Builds modern responsive HTML/CSS/JS websites & animated UIs ready for instant live preview in the built-in browser & Chrome.",
                triggersCsv = "website,web,html,css,landing page,portfolio,dashboard,login,signup",
                systemPrompt = "Generate clean, self-contained, responsive HTML5/CSS3/ES6 projects saved to index.html inside the active workspace, verified for mobile viewports, smooth micro-animations, and zero console errors.",
                allowedToolsCsv = "write_file,read_file,browse_url,export_zip",
                argumentHint = "[website concept]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_pdf_publisher",
                name = "Executive PDF Publisher",
                slug = "pdf-publisher",
                description = "Generates structured multi-section native PDF reports, resumes, invoices, and technical specifications.",
                triggersCsv = "pdf,report,resume,invoice,document,proposal",
                systemPrompt = "Produce crisp, well-structured sections with clear headings, bullet summaries, and tabular breakdowns, then invoke generate_pdf to render a native shareable PDF file.",
                allowedToolsCsv = "generate_pdf,write_file,workspace_action",
                argumentHint = "[document topic]",
                enabled = true,
                isBuiltIn = true
            ),
            AgentSkillEntity(
                id = "skill_devops_automation",
                name = "DevOps & Automation Engineer",
                slug = "devops",
                description = "Automates GitHub commits, Actions workflows, Slack notifications, and Google Workspace follow-ups.",
                triggersCsv = "deploy,github,pipeline,slack,gmail,calendar,docs,automate",
                systemPrompt = "Verify project files before pushing, commit cleanly with descriptive messages, trigger CI pipelines, and send concise status reports via Slack or Workspace tools.",
                allowedToolsCsv = "github_push_and_build,slack_notify,workspace_action,run_terminal",
                argumentHint = "[deployment target]",
                enabled = true,
                isBuiltIn = true
            )
        )
        val missingBuiltInSkills = builtInSkills.filter { it.id !in existingSkillIds }
        if (missingBuiltInSkills.isNotEmpty()) {
            db.skillDao().upsertAll(missingBuiltInSkills)
        }

        if (db.workspaceDao().getById("default_workspace") == null) {
            db.workspaceDao().upsert(
                WorkspaceProjectEntity(
                    id = "default_workspace",
                    name = "My Mobile Workspace",
                    templateType = "GENERAL",
                    directoryName = "default_workspace"
                )
            )
        }

        if (db.chatDao().getSession("default_session") == null) {
            db.chatDao().upsertSession(
                ChatSessionEntity(
                    id = "default_session",
                    title = "DevPilot Session",
                    workspaceId = "default_workspace",
                    agentMode = AgentMode.MULTI_AGENT.name
                )
            )
        }
    }
}
