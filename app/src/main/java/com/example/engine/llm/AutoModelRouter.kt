package com.example.engine.llm

import com.example.data.local.*

data class RouteTarget(
    val provider: ApiProviderEntity,
    val modelId: String
)

data class RoutingDecision(
    val category: TaskCategory,
    val primary: RouteTarget?,
    val fallbacks: List<RouteTarget>,
    val reason: String,
    val isManualOverride: Boolean
)

/**
 * Intelligent on-device Auto-Model Switcher.
 * Classifies each user query + agent role into a TaskCategory and dynamically picks the optimal
 * configured provider & model with an ordered fallback chain.
 */
object AutoModelRouter {

    fun classifyQuery(
        prompt: String,
        agentRole: AgentRole = AgentRole.GENERAL,
        hasImages: Boolean = false
    ): TaskCategory {
        if (hasImages) return TaskCategory.VISION_DESIGN
        val lower = prompt.lowercase()

        if (lower.containsAny("local llm", "ollama", "lm studio", "offline", "private only", "on-device model")) {
            return TaskCategory.LOCAL_PRIVATE
        }
        if (lower.containsAny("pdf", "invoice", "resume", "cv", "report", "proposal", "whitepaper", "export document")) {
            return TaskCategory.DOCUMENT_PDF
        }
        if (agentRole == AgentRole.BROWSER ||
            lower.containsAny("browse ", "http://", "https://", "scrape", "webpage", "fetch url", "inspect dom")
        ) {
            return TaskCategory.WEB_RESEARCH
        }
        if (agentRole == AgentRole.REVIEWER || agentRole == AgentRole.COORDINATOR ||
            lower.containsAny(
                "debug", "fix bug", "stack trace", "architect", "architecture", "security",
                "audit", "optimize", "compare", "trade-off", "explain why", "review code", "plan"
            )
        ) {
            return TaskCategory.REASONING
        }
        if (agentRole == AgentRole.CODER || agentRole == AgentRole.DEVOPS ||
            lower.containsAny(
                "apk", "android", "kotlin", "compose", "website", "landing page", "html", "css",
                "javascript", "react", "python", "code", "build", "create app", "scaffold",
                "github", "pipeline", "deploy", "terminal", "command", "script", "mcp", "slack"
            )
        ) {
            return TaskCategory.CODING
        }
        return if (prompt.length < 90) TaskCategory.QUICK_CHAT else TaskCategory.REASONING
    }

    fun resolveRoute(
        prompt: String,
        agentRole: AgentRole,
        providers: List<ApiProviderEntity>,
        rules: List<ModelRoutingRuleEntity>,
        prefs: AppPreferences,
        hasApiKey: (ApiProviderEntity) -> Boolean,
        hasImages: Boolean = false
    ): RoutingDecision {
        val category = classifyQuery(prompt, agentRole, hasImages)
        val readyProviders = providers
            .filter { it.enabled && (!it.requiresApiKey || hasApiKey(it)) }
            .sortedBy { it.priority }

        if (readyProviders.isEmpty()) {
            return RoutingDecision(
                category = category,
                primary = null,
                fallbacks = emptyList(),
                reason = "No active API provider configured",
                isManualOverride = !prefs.autoRoutingEnabled
            )
        }

        // Manual override when Auto-Switch is disabled
        if (!prefs.autoRoutingEnabled && prefs.manualProviderId.isNotBlank()) {
            val manualProv = readyProviders.firstOrNull { it.id == prefs.manualProviderId }
            if (manualProv != null) {
                val model = prefs.manualModelId.ifBlank { manualProv.defaultModel }
                val primary = RouteTarget(manualProv, model)
                val fallbacks = readyProviders
                    .filter { it.id != manualProv.id }
                    .map { RouteTarget(it, pickBestModelForCategory(it, category)) }
                return RoutingDecision(
                    category = category,
                    primary = primary,
                    fallbacks = fallbacks,
                    reason = "Manual model selection",
                    isManualOverride = true
                )
            }
        }

        // Check explicit user routing rule for this TaskCategory
        val explicitRule = rules.firstOrNull { it.taskCategory == category.name && it.autoEnabled }
        val explicitPrimary = explicitRule?.let { rule ->
            val p = readyProviders.firstOrNull { it.id == rule.providerId }
            if (p != null) RouteTarget(p, rule.modelId.ifBlank { p.defaultModel }) else null
        }

        val scoredTargets = readyProviders
            .sortedByDescending { scoreProvider(it, category) }
            .map { RouteTarget(it, pickBestModelForCategory(it, category)) }

        val primary = explicitPrimary ?: scoredTargets.first()
        val fallbacks = buildList {
            if (explicitRule != null && explicitRule.fallbackProviderId.isNotBlank()) {
                val fbProv = readyProviders.firstOrNull { it.id == explicitRule.fallbackProviderId }
                if (fbProv != null && fbProv.id != primary.provider.id) {
                    add(RouteTarget(fbProv, explicitRule.fallbackModelId.ifBlank { fbProv.defaultModel }))
                }
            }
            for (candidate in scoredTargets) {
                if (candidate.provider.id != primary.provider.id && none { it.provider.id == candidate.provider.id }) {
                    add(candidate)
                }
            }
        }

        val reason = if (explicitPrimary != null) {
            "Rule matched: ${category.label}"
        } else {
            "Auto-routed for ${category.label}"
        }

        return RoutingDecision(
            category = category,
            primary = primary,
            fallbacks = fallbacks,
            reason = reason,
            isManualOverride = false
        )
    }

    private fun scoreProvider(provider: ApiProviderEntity, category: TaskCategory): Int {
        var score = 100 - (provider.priority * 5)
        val caps = provider.capabilitiesCsv.uppercase().split(",").map { it.trim() }
        if (caps.contains(category.name)) score += 45

        // Unified Token Pool awareness: seamlessly draw from providers with healthy remaining tokens
        // and roll over automatically when one provider runs low or empty.
        val quotaSnap = TokenPoolCalculator.resolveProviderQuota(provider)
        if (!quotaSnap.isUnlimitedLocal) {
            when {
                quotaSnap.isLiveHeaderVerified && quotaSnap.remainingTokens <= 0L -> score -= 120
                quotaSnap.remainingTokens <= 0L -> score -= 25
                quotaSnap.remainingFraction < 0.10f -> score -= 15
                quotaSnap.remainingFraction >= 0.30f -> score += 20
            }
        } else {
            score += 10
        }

        val proto = runCatching { ProviderProtocol.valueOf(provider.protocol) }
            .getOrDefault(ProviderProtocol.OPENAI_COMPAT)

        when (category) {
            TaskCategory.LOCAL_PRIVATE -> {
                if (proto == ProviderProtocol.OLLAMA || provider.baseUrl.contains("127.0.0.1") ||
                    provider.baseUrl.contains("192.168.") || provider.baseUrl.contains("10.0.")
                ) {
                    score += 80
                }
            }
            TaskCategory.QUICK_CHAT -> {
                if (provider.id.contains("groq") || provider.defaultModel.containsAny("flash", "mini", "haiku")) {
                    score += 30
                }
            }
            TaskCategory.CODING -> {
                if (provider.defaultModel.containsAny("sonnet", "coder", "gpt-4", "pro", "deepseek")) {
                    score += 30
                }
            }
            TaskCategory.VISION_DESIGN -> {
                if (provider.availableModelsCsv.containsAny("gpt-4o", "gpt-4.1", "sonnet", "gemini-2", "vision", "vl", "llava")) {
                    score += 55
                }
            }
            TaskCategory.REASONING -> {
                if (provider.availableModelsCsv.containsAny("reasoner", "o3", "o1", "r1", "sonnet", "pro")) {
                    score += 35
                }
            }
            else -> Unit
        }
        return score
    }

    private fun pickBestModelForCategory(provider: ApiProviderEntity, category: TaskCategory): String {
        val models = provider.availableModelsCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (models.isEmpty()) return provider.defaultModel

        return when (category) {
            TaskCategory.VISION_DESIGN -> {
                models.firstOrNull { it.containsAny("gpt-4o", "sonnet", "gemini-2.5", "gemini-2.0", "vision", "vl", "llava") }
                    ?: provider.defaultModel
            }
            TaskCategory.QUICK_CHAT -> {
                models.firstOrNull { it.containsAny("mini", "flash", "haiku", "7b", "8b", "versatile") }
                    ?: provider.defaultModel
            }
            TaskCategory.REASONING -> {
                models.firstOrNull { it.containsAny("reasoner", "r1", "o3", "o1", "2.5-pro", "sonnet") }
                    ?: provider.defaultModel
            }
            TaskCategory.CODING -> {
                models.firstOrNull { it.containsAny("coder", "sonnet", "gpt-4.1", "gpt-4o", "2.5-pro", "deepseek-chat") }
                    ?: provider.defaultModel
            }
            else -> provider.defaultModel
        }
    }

    private fun String.containsAny(vararg needles: String): Boolean {
        val lower = this.lowercase()
        return needles.any { lower.contains(it.lowercase()) }
    }
}
