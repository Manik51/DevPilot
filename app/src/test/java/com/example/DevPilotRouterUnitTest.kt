package com.example

import com.example.data.local.*
import com.example.engine.llm.AutoModelRouter
import com.example.engine.llm.LlmMessage
import com.example.engine.llm.ProviderCatalog
import com.example.engine.llm.ProviderErrorAdvisor
import com.example.engine.llm.UniversalLlmClient
import org.junit.Assert.*
import org.junit.Test

class DevPilotRouterUnitTest {

    private val providers = listOf(
        ApiProviderEntity(
            id = "openai",
            name = "OpenAI",
            protocol = ProviderProtocol.OPENAI_COMPAT.name,
            baseUrl = "https://api.openai.com/v1",
            secretRef = "provider_openai",
            defaultModel = "gpt-4o",
            availableModelsCsv = "gpt-4o,gpt-4o-mini,o3-mini",
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,DOCUMENT_PDF",
            enabled = true,
            priority = 1
        ),
        ApiProviderEntity(
            id = "groq",
            name = "Groq",
            protocol = ProviderProtocol.OPENAI_COMPAT.name,
            baseUrl = "https://api.groq.com/openai/v1",
            secretRef = "provider_groq",
            defaultModel = "llama-3.3-70b-versatile",
            availableModelsCsv = "llama-3.3-70b-versatile,qwen-2.5-coder-32b",
            capabilitiesCsv = "QUICK_CHAT,CODING",
            enabled = true,
            priority = 2
        ),
        ApiProviderEntity(
            id = "ollama",
            name = "Ollama Local",
            protocol = ProviderProtocol.OLLAMA.name,
            baseUrl = "http://127.0.0.1:11434/v1",
            secretRef = "provider_ollama",
            defaultModel = "qwen2.5-coder:7b",
            availableModelsCsv = "qwen2.5-coder:7b",
            capabilitiesCsv = "LOCAL_PRIVATE,CODING",
            enabled = true,
            priority = 3,
            requiresApiKey = false
        )
    )

    @Test
    fun classifiesQueriesAccurately() {
        assertEquals(TaskCategory.DOCUMENT_PDF, AutoModelRouter.classifyQuery("Generate a technical PDF invoice"))
        assertEquals(TaskCategory.LOCAL_PRIVATE, AutoModelRouter.classifyQuery("Run this offline with Ollama local llm"))
        assertEquals(TaskCategory.CODING, AutoModelRouter.classifyQuery("Build an Android Compose APK project"))
        assertEquals(TaskCategory.REASONING, AutoModelRouter.classifyQuery("Debug and audit this stack trace for security issues"))
        assertEquals(TaskCategory.QUICK_CHAT, AutoModelRouter.classifyQuery("Hi there"))
    }

    @Test
    fun routesLocalPrivateQueriesToOllama() {
        val decision = AutoModelRouter.resolveRoute(
            prompt = "Keep this private and run on local ollama",
            agentRole = AgentRole.CODER,
            providers = providers,
            rules = emptyList(),
            prefs = AppPreferences(autoRoutingEnabled = true),
            hasApiKey = { true }
        )
        assertEquals(TaskCategory.LOCAL_PRIVATE, decision.category)
        assertEquals("ollama", decision.primary?.provider?.id)
        assertTrue(decision.fallbacks.isNotEmpty())
    }

    @Test
    fun respectsManualOverrideWhenAutoDisabled() {
        val decision = AutoModelRouter.resolveRoute(
            prompt = "Create an HTML landing page",
            agentRole = AgentRole.CODER,
            providers = providers,
            rules = emptyList(),
            prefs = AppPreferences(
                autoRoutingEnabled = false,
                manualProviderId = "groq",
                manualModelId = "qwen-2.5-coder-32b"
            ),
            hasApiKey = { true }
        )
        assertTrue(decision.isManualOverride)
        assertEquals("groq", decision.primary?.provider?.id)
        assertEquals("qwen-2.5-coder-32b", decision.primary?.modelId)
    }

    @Test
    fun parsesGitHubRepoAndSubfolderSkillUrls() {
        val repo = com.example.engine.skills.GitHubSkillImporter.parseGitHubUrl("https://github.com/acme/reverse-engineering-anything")
        assertNotNull(repo)
        assertEquals("acme", repo?.owner)
        assertEquals("reverse-engineering-anything", repo?.repo)
        assertEquals("", repo?.subPath)

        val sub = com.example.engine.skills.GitHubSkillImporter.parseGitHubUrl("https://github.com/acme/skills-pack/tree/main/skills/rea")
        assertNotNull(sub)
        assertEquals("main", sub?.branch)
        assertEquals("skills/rea", sub?.subPath)
    }

    @Test
    fun parsesSkillMarkdownYamlFrontmatter() {
        val md = """
            ---
            name: "Reverse Engineering Anything"
            description: "Inspect APK archives, manifest structures, and rebuild clean-room apps."
            triggers: [apk, reverse, rea, decompile]
            allowed-tools: inspect_apk, write_file, read_file
            argument-hint: "<path-to-apk>"
            ---
            # REA Playbook
            Always inspect the APK statically first.
        """.trimIndent()
        val parsed = com.example.engine.skills.GitHubSkillImporter.parseSkillMarkdown(md, "fallback")
        assertEquals("Reverse Engineering Anything", parsed.name)
        assertEquals("reverse-engineering-anything", parsed.slug)
        assertTrue(parsed.description.contains("Inspect APK archives"))
        assertTrue(parsed.triggersCsv.contains("apk"))
        assertTrue(parsed.allowedToolsCsv.contains("inspect_apk"))
        assertEquals("<path-to-apk>", parsed.argumentHint)
        assertTrue(parsed.body.contains("# REA Playbook"))
    }

    @Test
    fun routesImageAttachmentsToVisionDesignCapableModel() {
        assertEquals(
            TaskCategory.VISION_DESIGN,
            AutoModelRouter.classifyQuery("Build an app matching this UI", hasImages = true)
        )
        val decision = AutoModelRouter.resolveRoute(
            prompt = "Clone this UI theme and layout into a responsive website",
            agentRole = AgentRole.CODER,
            providers = providers,
            rules = emptyList(),
            prefs = AppPreferences(autoRoutingEnabled = true),
            hasApiKey = { true },
            hasImages = true
        )
        assertEquals(TaskCategory.VISION_DESIGN, decision.category)
        assertEquals("openai", decision.primary?.provider?.id)
        assertEquals("gpt-4o", decision.primary?.modelId)
    }

    @Test
    fun detectsFreeAndPopularProvidersFromApiKeyPrefix() {
        assertEquals("groq", ProviderCatalog.detectPresetFromApiKey("gsk_test123456")?.id)
        assertEquals("openrouter", ProviderCatalog.detectPresetFromApiKey("sk-or-v1-abc12345")?.id)
        assertEquals("gemini", ProviderCatalog.detectPresetFromApiKey("AIzaSyTest1234")?.id)
        assertEquals("anthropic", ProviderCatalog.detectPresetFromApiKey("sk-ant-api03-xyz")?.id)
        assertEquals("huggingface", ProviderCatalog.detectPresetFromApiKey("hf_1234567890")?.id)
        assertEquals("nvidia", ProviderCatalog.detectPresetFromApiKey("nvapi-1234567890")?.id)
        assertEquals("cerebras", ProviderCatalog.detectPresetFromApiKey("csk-1234567890")?.id)
        assertEquals("openai", ProviderCatalog.detectPresetFromApiKey("sk-proj-1234567890")?.id)
        assertNull(ProviderCatalog.detectPresetFromApiKey("short"))
    }

    @Test
    fun normalizesOpenAiEndpointPathsCleanly() {
        assertEquals(
            "https://bansos.gratis/v1/chat/completions",
            UniversalLlmClient.resolveOpenAiPath("https://bansos.gratis", "chat/completions")
        )
        assertEquals(
            "https://bansos.gratis/v1/models",
            UniversalLlmClient.resolveOpenAiPath("https://bansos.gratis/v1/chat/completions", "models")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            UniversalLlmClient.resolveOpenAiPath("https://openrouter.ai/api/v1/", "chat/completions")
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            UniversalLlmClient.resolveOpenAiPath("https://api.groq.com/openai/v1", "chat/completions")
        )
    }

    @Test
    fun sanitizesConsecutiveMessagesAndLeadingAssistant() {
        val raw = listOf(
            LlmMessage("system", "Sys 1"),
            LlmMessage("assistant", "Stray greeting"),
            LlmMessage("user", "Part 1"),
            LlmMessage("user", "Part 2"),
            LlmMessage("system", "Sys 2"),
            LlmMessage("assistant", "Reply")
        )
        val clean = UniversalLlmClient.sanitizeMessages(raw)
        assertEquals(3, clean.size)
        assertEquals("system", clean[0].role)
        assertTrue(clean[0].content.contains("Sys 1") && clean[0].content.contains("Sys 2"))
        assertEquals("user", clean[1].role)
        assertTrue(clean[1].content.contains("Part 1") && clean[1].content.contains("Part 2"))
        assertEquals("assistant", clean[2].role)
    }

    @Test
    fun producesFriendlyGuidanceForBansos429QueueFullError() {
        val advice = ProviderErrorAdvisor.diagnose(
            "Bansos.gratis",
            "HTTP 429: the service is busy and the admission queue is full"
        )
        assertTrue(advice.shortTitle.contains("busy", ignoreCase = true))
        assertTrue(advice.fixSteps.isNotEmpty())
        val formatted = ProviderErrorAdvisor.formatForChat(
            "Bansos.gratis",
            "HTTP 429: the service is busy and the admission queue is full",
            listOf("Rotated model on Bansos.gratis", "Retried after queue backoff")
        )
        assertTrue(formatted.contains("How to fix:"))
        assertTrue(formatted.contains("Auto-recovery tried:"))
    }

    @Test
    fun scoresSkillHarnessQualityAndTriggersSandboxProbeRepair() {
        val weakScore = com.example.engine.harness.HarnessEngine.scoreSkillHarnessQuality("Write code.")
        val strongPrompt = """
            1. Inspect the workspace files first.
            2. Generate clean HTML/CSS/JS output files with mobile viewport meta.
            3. Always verify balanced tags and local links to avoid runtime errors.
        """.trimIndent()
        val strongScore = com.example.engine.harness.HarnessEngine.scoreSkillHarnessQuality(strongPrompt)
        assertTrue(strongScore > weakScore + 30)

        assertEquals("WEB", com.example.engine.harness.HarnessEngine.inferDomain("Build a responsive landing website"))
        assertEquals("ANDROID_APK", com.example.engine.harness.HarnessEngine.inferDomain("Create a Kotlin Compose Android APK"))
        assertEquals("UI_VISION", com.example.engine.harness.HarnessEngine.inferDomain("Match this screenshot", hasVisionImages = true))

        val brokenProbe = com.example.engine.harness.SandboxProbeReport(
            score = 54,
            domain = "WEB",
            checkedFiles = listOf("index.html"),
            passedChecks = emptyList(),
            issues = listOf("Missing viewport meta", "Unbalanced <script> tag")
        )
        assertTrue(brokenProbe.needsRepair)

        val cleanProbe = com.example.engine.harness.SandboxProbeReport(
            score = 96,
            domain = "WEB",
            checkedFiles = listOf("index.html"),
            passedChecks = listOf("Valid HTML5 root"),
            issues = emptyList()
        )
        assertFalse(cleanProbe.needsRepair)
    }

    @Test
    fun computesUnifiedTokenPoolAndRollsOverWhenProviderExhausted() {
        val exhaustedGroq = ApiProviderEntity(
            id = "groq",
            name = "Groq",
            protocol = ProviderProtocol.OPENAI_COMPAT.name,
            baseUrl = "https://api.groq.com/openai/v1",
            secretRef = "provider_groq",
            defaultModel = "llama-3.3-70b-versatile",
            availableModelsCsv = "llama-3.3-70b-versatile",
            capabilitiesCsv = "QUICK_CHAT,CODING",
            enabled = true,
            priority = 1,
            tokensUsedTotal = 100_000L,
            rateLimitTokensTotal = 100_000L,
            rateLimitTokensRemaining = 0L
        )
        val healthyGemini = ApiProviderEntity(
            id = "gemini",
            name = "Google Gemini",
            protocol = ProviderProtocol.GEMINI.name,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            secretRef = "provider_gemini",
            defaultModel = "gemini-2.5-flash",
            availableModelsCsv = "gemini-2.5-flash",
            capabilitiesCsv = "QUICK_CHAT,CODING",
            enabled = true,
            priority = 2,
            tokensUsedTotal = 25_000L,
            rateLimitTokensTotal = 1_000_000L,
            rateLimitTokensRemaining = 975_000L
        )

        val pool = com.example.engine.llm.TokenPoolCalculator.computeUnifiedPool(
            listOf(exhaustedGroq, healthyGemini)
        ) { true }

        assertEquals(2, pool.connectedCount)
        assertEquals(1_100_000L, pool.totalPoolTokens)
        assertEquals(125_000L, pool.totalSpentTokens)
        assertEquals(975_000L, pool.totalRemainingTokens)

        // Unified pool auto-router should skip exhausted Groq and route directly to Gemini
        val decision = AutoModelRouter.resolveRoute(
            prompt = "Build a responsive portfolio website",
            agentRole = AgentRole.CODER,
            providers = listOf(exhaustedGroq, healthyGemini),
            rules = emptyList(),
            prefs = AppPreferences(autoRoutingEnabled = true),
            hasApiKey = { true }
        )
        assertEquals("gemini", decision.primary?.provider?.id)
    }

    @Test
    fun connectorCatalogProvidesAllCoreClaudeConnectors() {
        val presets = com.example.engine.mcp.ConnectorCatalog.presets
        assertTrue(presets.size >= 18)
        assertEquals(presets.size, presets.map { it.id }.toSet().size)

        val names = presets.map { it.name }
        assertTrue(names.any { it.contains("GitHub", ignoreCase = true) })
        assertTrue(names.any { it.contains("Google Drive", ignoreCase = true) })
        assertTrue(names.any { it.contains("Gmail", ignoreCase = true) })
        assertTrue(names.any { it.contains("Google Calendar", ignoreCase = true) })
        assertTrue(names.any { it.contains("Google Docs", ignoreCase = true) })
        assertTrue(names.any { it.contains("Slack", ignoreCase = true) })
        assertTrue(names.any { it.contains("Notion", ignoreCase = true) })
        assertTrue(names.any { it.contains("Figma", ignoreCase = true) })
        assertTrue(names.any { it.contains("Linear", ignoreCase = true) })
        assertTrue(names.any { it.contains("Supabase", ignoreCase = true) })
        assertTrue(names.any { it.contains("Vercel", ignoreCase = true) })
        assertTrue(names.any { it.contains("Stripe", ignoreCase = true) })
        assertTrue(names.any { it.contains("Zapier", ignoreCase = true) })

        presets.forEach { preset ->
            assertTrue("Endpoint must be HTTPS for ${preset.name}", preset.defaultEndpointUrl.startsWith("https://"))
            assertTrue("Capabilities preview must not be blank for ${preset.name}", preset.capabilitiesPreview.isNotBlank())
        }
    }

    @Test
    fun recoversUnclosedFileTagFromTruncatedBubbleShooterOutput() {
        val truncatedResponse = """
            Here is your playable Bubble Shooter game!
            <file path="index.html">
            <!DOCTYPE html>
            <html>
            <head><title>Bubble Shooter</title></head>
            <body>
            <canvas id="game" width="400" height="600"></canvas>
            <script>console.log("bubble shooter initialized");</script>
        """.trimIndent()

        val files = com.example.engine.agent.AgentOrchestrator.extractFileBlocks(truncatedResponse)
        assertEquals(1, files.size)
        assertEquals("index.html", files[0].first)
        assertTrue(files[0].second.contains("Bubble Shooter"))
        assertTrue(files[0].second.contains("</html>"))
    }

    @Test
    fun compressesLogsAndJsonWithReversibleCcrViaRtkHeadroom() {
        val compressor = com.example.engine.context.ContextCompressionEngine()
        val repeatedLogs = (1..80).joinToString("\n") { "\u001B[32mCompiling task :app:compileDebugKotlin...\u001B[0m" }
        val compressed = compressor.compressToolOutput("run_terminal", repeatedLogs)
        assertTrue(compressed.length < repeatedLogs.length / 3)
        assertTrue(compressed.contains("ccr_001"))
        assertTrue(compressor.totalEstimatedTokensSaved() > 100L)

        val restored = compressor.retrieveOriginal("ccr_001")
        assertNotNull(restored)
        assertTrue(restored!!.contains("Compiling task"))
    }

    @Test
    fun parsesYouTubeVideoIdsAndHuggingFaceUrlsForAgentReach() {
        assertEquals(
            "dQw4w9WgXcQ",
            com.example.engine.reach.AgentReachEngine.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=12s")
        )
        assertEquals(
            "abcDEF12345",
            com.example.engine.reach.AgentReachEngine.extractYouTubeVideoId("https://youtube.com/shorts/abcDEF12345")
        )
        assertEquals(
            "xyz98765432",
            com.example.engine.reach.AgentReachEngine.extractYouTubeVideoId("https://youtu.be/xyz98765432")
        )

        val model = com.example.engine.reach.AgentReachEngine.parseHuggingFaceUrl("https://huggingface.co/Qwen/Qwen2.5-Coder-32B-Instruct")
        assertEquals("models", model?.kind)
        assertEquals("Qwen/Qwen2.5-Coder-32B-Instruct", model?.repoId)

        val space = com.example.engine.reach.AgentReachEngine.parseHuggingFaceUrl("https://huggingface.co/spaces/black-forest-labs/FLUX.1-schnell")
        assertEquals("spaces", space?.kind)
        assertEquals("black-forest-labs/FLUX.1-schnell", space?.repoId)
    }

    @Test
    fun bansosGratisPresetHas500MillionWeeklyTokenPool() {
        val bansos = ProviderCatalog.findPreset("bansos")
        assertNotNull(bansos)
        assertEquals(500_000_000L, bansos!!.defaultDailyTokenQuota)
        assertTrue(bansos.defaultResetWindow.contains("weekly", ignoreCase = true))
    }
}
