package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ProviderProtocol {
    OPENAI_COMPAT,
    ANTHROPIC,
    GEMINI,
    OLLAMA
}

enum class TaskCategory(val label: String, val description: String) {
    CODING("Coding & Architecture", "App scaffolding, multi-file code, refactoring"),
    VISION_DESIGN("UI/UX Vision & Design", "Analyze screenshots & replicate themes/layouts"),
    REASONING("Deep Reasoning & Debug", "Root-cause analysis, planning, security review"),
    QUICK_CHAT("Fast Chat & Edits", "Quick Q&A, summaries, lightweight edits"),
    DOCUMENT_PDF("Documents & PDF", "Structured reports, proposals, formatted PDFs"),
    WEB_RESEARCH("Web & Browser Tasks", "Scraping, DOM analysis, web page testing"),
    LOCAL_PRIVATE("Local / Offline LLM", "Private queries routed to Ollama or LM Studio")
}

enum class AgentMode(val label: String) {
    SINGLE("Single Agent"),
    MULTI_AGENT("Multi-Agent Crew")
}

enum class AgentRole(val label: String) {
    COORDINATOR("Planner"),
    CODER("Coder"),
    REVIEWER("Reviewer"),
    BROWSER("Browser"),
    DEVOPS("DevOps"),
    GENERAL("DevPilot")
}

enum class ArtifactType {
    NONE,
    WEBSITE,
    PDF,
    ANDROID_PROJECT,
    ZIP,
    GITHUB_WORKFLOW,
    VIDEO_MP4
}

enum class LogLevel {
    INFO,
    MODEL,
    TOOL,
    TERMINAL,
    MCP,
    DEPLOY,
    ERROR
}

@Entity(tableName = "api_providers")
data class ApiProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val baseUrl: String,
    val secretRef: String,
    val defaultModel: String,
    val availableModelsCsv: String,
    val capabilitiesCsv: String,
    val enabled: Boolean,
    val priority: Int,
    val requiresApiKey: Boolean = true,
    val lastStatus: String = "Not tested",
    val lastCheckedAt: Long = 0L,
    val tokensUsedTotal: Long = 0L,
    val promptTokensTotal: Long = 0L,
    val completionTokensTotal: Long = 0L,
    val requestsCount: Int = 0,
    val rateLimitTokensTotal: Long = 0L,
    val rateLimitTokensRemaining: Long = -1L,
    val rateLimitResetText: String = "",
    val quotaTierNote: String = ""
)

@Entity(tableName = "model_routing_rules")
data class ModelRoutingRuleEntity(
    @PrimaryKey val taskCategory: String,
    val providerId: String,
    val modelId: String,
    val fallbackProviderId: String = "",
    val fallbackModelId: String = "",
    val autoEnabled: Boolean = true
)

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val workspaceId: String,
    val agentMode: String = AgentMode.MULTI_AGENT.name,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val role: String, // USER, ASSISTANT, SYSTEM
    val agentRole: String = AgentRole.GENERAL.name,
    val content: String,
    val routedProviderName: String = "",
    val routedModelId: String = "",
    val routingReason: String = "",
    val toolTraceJson: String = "[]",
    val artifactPath: String = "",
    val artifactType: String = ArtifactType.NONE.name,
    val attachedImagesCsv: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "agent_skills")
data class AgentSkillEntity(
    @PrimaryKey val id: String,
    val name: String,
    val slug: String = "",
    val description: String,
    val triggersCsv: String,
    val systemPrompt: String,
    val allowedToolsCsv: String,
    val argumentHint: String = "",
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val sourceUrl: String = "",
    val referencesDir: String = ""
)

@Entity(tableName = "mcp_servers")
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val endpointUrl: String,
    val secretRef: String = "",
    val authHeaderName: String = "Authorization",
    val discoveredToolsJson: String = "[]",
    val enabled: Boolean = true,
    val lastStatus: String = "Not synced",
    val lastSyncedAt: Long = 0L
)

@Entity(tableName = "workspace_projects")
data class WorkspaceProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val templateType: String, // WEB, ANDROID_APK, PDF_DOC, GENERAL
    val directoryName: String,
    val githubRepo: String = "",
    val githubBranch: String = "main",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "workflow_runs")
data class WorkflowRunEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val goal: String,
    val mode: String,
    val status: String, // RUNNING, COMPLETED, FAILED, CANCELLED
    val activeAgentRole: String,
    val stepsCompleted: Int,
    val totalSteps: Int,
    val routedModel: String,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0L
)

@Entity(tableName = "pipeline_runs")
data class PipelineRunEntity(
    @PrimaryKey val id: String,
    val pipelineName: String,
    val type: String, // GITHUB_APK, GITHUB_PAGES, SLACK_NOTIFY, WORKSPACE_ACTION
    val target: String,
    val status: String, // QUEUED, RUNNING, SUCCESS, FAILED
    val externalUrl: String = "",
    val summary: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val level: String, // INFO, MODEL, TOOL, TERMINAL, MCP, DEPLOY, ERROR
    val agentRole: String,
    val category: String,
    val message: String,
    val details: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "harness_lessons")
data class HarnessLessonEntity(
    @PrimaryKey val id: String,
    val domain: String, // WEB, ANDROID_APK, UI_VISION, SKILL_UPGRADE, DEBUG, GENERAL
    val title: String,
    val ruleText: String,
    val triggerKeywordsCsv: String = "",
    val targetSkillId: String = "",
    val probeScore: Int = 90,
    val timesApplied: Int = 0,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)
