package com.example.viewmodel

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.local.PreferencesStore
import com.example.data.repository.DevPilotRepository
import com.example.engine.agent.AgentOrchestrator
import com.example.engine.context.CodeGraphEngine
import com.example.engine.context.ContextCompressionEngine
import com.example.engine.harness.HarnessEngine
import com.example.engine.integrations.ExternalIntegrations
import com.example.engine.llm.UniversalLlmClient
import com.example.engine.mcp.McpClient
import com.example.engine.mcp.McpOAuthManager
import com.example.engine.reach.AgentReachEngine
import com.example.engine.sandbox.ApkInspector
import com.example.engine.sandbox.LocalPreviewServer
import com.example.engine.sandbox.TerminalSandbox
import com.example.engine.sandbox.WorkspaceSandbox
import com.example.engine.skills.GitHubSkillImporter
import com.example.engine.video.CartesiaTtsClient
import com.example.engine.video.StickmanVideoEngine
import com.example.security.SecretVault

/**
 * Lightweight constructor-injected dependency graph for DevPilot Mobile.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val secretVault = SecretVault(appContext)
    val preferencesStore = PreferencesStore(appContext)
    val database = AppDatabase.getInstance(appContext)
    val repository = DevPilotRepository(database, secretVault, preferencesStore)

    val llmClient = UniversalLlmClient()
    val workspaceSandbox = WorkspaceSandbox(appContext)
    val localPreviewServer = LocalPreviewServer()
    val terminalSandbox = TerminalSandbox(workspaceSandbox, appContext.cacheDir)
    val apkInspector = ApkInspector(appContext)
    val skillImporter = GitHubSkillImporter(appContext)
    val mcpClient = McpClient()
    val mcpOAuthManager = McpOAuthManager()
    val integrations = ExternalIntegrations()
    val harnessEngine = HarnessEngine(workspaceSandbox, llmClient)

    // Ultra-lightweight native engines (Agent-Reach, RTK/Headroom, Graphify, Stickman Video + Cartesia)
    val agentReachEngine = AgentReachEngine()
    val contextCompressor = ContextCompressionEngine()
    val codeGraphEngine = CodeGraphEngine()
    val cartesiaTtsClient = CartesiaTtsClient()
    val stickmanVideoEngine = StickmanVideoEngine()

    val orchestrator = AgentOrchestrator(
        repo = repository,
        llmClient = llmClient,
        workspaceSandbox = workspaceSandbox,
        terminalSandbox = terminalSandbox,
        apkInspector = apkInspector,
        skillImporter = skillImporter,
        mcpClient = mcpClient,
        integrations = integrations,
        harnessEngine = harnessEngine,
        agentReachEngine = agentReachEngine,
        contextCompressor = contextCompressor,
        codeGraphEngine = codeGraphEngine,
        cartesiaTtsClient = cartesiaTtsClient,
        stickmanVideoEngine = stickmanVideoEngine
    )
}
