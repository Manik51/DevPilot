package com.example.engine.llm

import com.example.data.local.ApiProviderEntity
import com.example.data.local.ProviderProtocol

/**
 * Built-in catalog of free & popular AI API providers so users only need to paste an API key —
 * no Base URL or endpoint configuration required for known providers.
 */
data class ProviderPreset(
    val id: String,
    val name: String,
    val badge: String,
    val protocol: ProviderProtocol,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val fallbackModels: List<String>,
    val capabilitiesCsv: String,
    val priority: Int,
    val requiresApiKey: Boolean = true,
    val needsCustomEndpointByDefault: Boolean = false,
    val keyHint: String = "Paste your API key",
    val quotaTierNote: String = "Live quota shown after 1st request",
    val defaultResetWindow: String = "Resets per minute / daily",
    val defaultDailyTokenQuota: Long = 100_000L
) {
    fun toEntity(): ApiProviderEntity = ApiProviderEntity(
        id = id,
        name = name,
        protocol = protocol.name,
        baseUrl = defaultBaseUrl,
        secretRef = "provider_$id",
        defaultModel = defaultModel,
        availableModelsCsv = (listOf(defaultModel) + fallbackModels).distinct().joinToString(","),
        capabilitiesCsv = capabilitiesCsv,
        enabled = false,
        priority = priority,
        requiresApiKey = requiresApiKey,
        lastStatus = if (requiresApiKey) "Tap to add API key" else "Local host ready",
        rateLimitTokensTotal = defaultDailyTokenQuota,
        rateLimitTokensRemaining = if (defaultDailyTokenQuota > 0L) defaultDailyTokenQuota else -1L,
        rateLimitResetText = defaultResetWindow,
        quotaTierNote = quotaTierNote
    )
}

object ProviderCatalog {

    val presets: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = "groq",
            name = "Groq",
            badge = "Free • Ultra-Fast",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "llama-3.3-70b-versatile",
            fallbackModels = listOf("llama-3.1-8b-instant", "qwen/qwen3-32b", "meta-llama/llama-4-scout-17b-16e-instruct"),
            capabilitiesCsv = "QUICK_CHAT,CODING,WEB_RESEARCH,VISION_DESIGN",
            priority = 1,
            keyHint = "gsk_...",
            quotaTierNote = "Free · 500K tok/day (8B/Scout/Qwen) · 100K/day (70B)",
            defaultResetWindow = "Daily at 00:00 UTC",
            defaultDailyTokenQuota = 500_000L
        ),
        ProviderPreset(
            id = "openrouter",
            name = "OpenRouter",
            badge = "Free Models",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "openrouter/free",
            fallbackModels = listOf(
                "google/gemini-2.0-flash-exp:free",
                "meta-llama/llama-3.3-70b-instruct:free",
                "deepseek/deepseek-r1:free",
                "qwen/qwen3-coder:free",
                "anthropic/claude-3.7-sonnet"
            ),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,DOCUMENT_PDF,WEB_RESEARCH,VISION_DESIGN",
            priority = 2,
            keyHint = "sk-or-v1-...",
            quotaTierNote = "Free :free · 50 req/day (1K/day w/ $10+) · Auto-detected",
            defaultResetWindow = "Daily at 00:00 UTC",
            defaultDailyTokenQuota = 500_000L
        ),
        ProviderPreset(
            id = "unorouter",
            name = "UnoRouter",
            badge = "Free Router",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.unorouter.com/v1",
            defaultModel = "gpt-4o-mini",
            fallbackModels = listOf("gpt-4o", "claude-3-7-sonnet", "deepseek-chat", "gemini-2.5-flash"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,DOCUMENT_PDF,VISION_DESIGN",
            priority = 3,
            keyHint = "Paste UnoRouter API key",
            quotaTierNote = "Free router pool · auto-probed on connect",
            defaultResetWindow = "Daily at 00:00 UTC",
            defaultDailyTokenQuota = 250_000L
        ),
        ProviderPreset(
            id = "gemini",
            name = "Google Gemini",
            badge = "Free Tier",
            protocol = ProviderProtocol.GEMINI,
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-2.5-flash",
            fallbackModels = listOf("gemini-2.5-pro", "gemini-2.0-flash"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,DOCUMENT_PDF,WEB_RESEARCH,VISION_DESIGN",
            priority = 4,
            keyHint = "AIza...",
            quotaTierNote = "Free · 250K–1M tok/min · 500–1.5K req/day",
            defaultResetWindow = "Daily at 00:00 PT",
            defaultDailyTokenQuota = 1_500_000L
        ),
        ProviderPreset(
            id = "cerebras",
            name = "Cerebras",
            badge = "Free • Fast",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.cerebras.ai/v1",
            defaultModel = "llama-3.3-70b",
            fallbackModels = listOf("qwen-3-32b", "llama3.1-8b"),
            capabilitiesCsv = "QUICK_CHAT,CODING,REASONING",
            priority = 5,
            keyHint = "csk-...",
            quotaTierNote = "Free · 1M tok/day · 60K tok/min (live header synced)",
            defaultResetWindow = "Daily at 00:00 UTC",
            defaultDailyTokenQuota = 1_000_000L
        ),
        ProviderPreset(
            id = "mistral",
            name = "Mistral AI",
            badge = "Free Tier",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.mistral.ai/v1",
            defaultModel = "mistral-small-latest",
            fallbackModels = listOf("codestral-latest", "pixtral-12b-2409", "mistral-large-latest"),
            capabilitiesCsv = "CODING,QUICK_CHAT,VISION_DESIGN",
            priority = 6,
            keyHint = "Paste Mistral API key",
            quotaTierNote = "Free Experiment · 1B tok/month · ~500K/min",
            defaultResetWindow = "Monthly on 1st UTC",
            defaultDailyTokenQuota = 1_000_000_000L
        ),
        ProviderPreset(
            id = "huggingface",
            name = "Hugging Face",
            badge = "Free Inference",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://router.huggingface.co/v1",
            defaultModel = "Qwen/Qwen2.5-Coder-32B-Instruct",
            fallbackModels = listOf("meta-llama/Llama-3.3-70B-Instruct", "deepseek-ai/DeepSeek-R1"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT",
            priority = 7,
            keyHint = "hf_...",
            quotaTierNote = "Free monthly inference credits · auto-tracked",
            defaultResetWindow = "Monthly on 1st UTC",
            defaultDailyTokenQuota = 300_000L
        ),
        ProviderPreset(
            id = "nvidia",
            name = "NVIDIA NIM",
            badge = "Free Credits",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
            defaultModel = "meta/llama-3.3-70b-instruct",
            fallbackModels = listOf("qwen/qwen2.5-coder-32b-instruct", "deepseek-ai/deepseek-r1"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT",
            priority = 8,
            keyHint = "nvapi-...",
            quotaTierNote = "Free developer credits · 40 RPM",
            defaultResetWindow = "Rolling credit balance",
            defaultDailyTokenQuota = 1_000_000L
        ),
        ProviderPreset(
            id = "sambanova",
            name = "SambaNova",
            badge = "Free Tier",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.sambanova.ai/v1",
            defaultModel = "Meta-Llama-3.3-70B-Instruct",
            fallbackModels = listOf("Qwen2.5-Coder-32B-Instruct", "DeepSeek-R1-Distill-Llama-70B"),
            capabilitiesCsv = "QUICK_CHAT,CODING,REASONING",
            priority = 9,
            keyHint = "Paste SambaNova API key",
            quotaTierNote = "Free Cloud · 200K tok/day (Dev tier: 20M/day)",
            defaultResetWindow = "Daily at 00:00 UTC",
            defaultDailyTokenQuota = 200_000L
        ),
        ProviderPreset(
            id = "bansos",
            name = "Bansos.gratis",
            badge = "Free 500M/wk",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://bansos.gratis/v1",
            defaultModel = "gpt-4o-mini",
            fallbackModels = listOf("gpt-4o", "claude-3-5-sonnet", "gemini-2.5-flash", "deepseek-chat"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,VISION_DESIGN",
            priority = 10,
            needsCustomEndpointByDefault = false,
            keyHint = "Paste Bansos API key (auto-detects quota & models)",
            quotaTierNote = "Community Free · 500M tokens / week",
            defaultResetWindow = "Resets weekly",
            defaultDailyTokenQuota = 500_000_000L
        ),
        ProviderPreset(
            id = "freellmapi",
            name = "FreeLLMAPI",
            badge = "Free Gateway",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://freellmapi.com/v1",
            defaultModel = "gpt-4o-mini",
            fallbackModels = listOf("gpt-4o", "llama-3.3-70b-versatile", "gemini-2.5-flash"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,VISION_DESIGN",
            priority = 11,
            needsCustomEndpointByDefault = false,
            keyHint = "Paste FreeLLMAPI key (auto-detects quota & models)",
            quotaTierNote = "Free gateway · auto-probed on connect",
            defaultResetWindow = "Daily at 00:00 UTC",
            defaultDailyTokenQuota = 250_000L
        ),
        ProviderPreset(
            id = "deepseek",
            name = "DeepSeek",
            badge = "Low Cost",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
            fallbackModels = listOf("deepseek-reasoner"),
            capabilitiesCsv = "CODING,REASONING",
            priority = 12,
            keyHint = "sk-...",
            quotaTierNote = "Pay-as-you-go · live usage tracked",
            defaultResetWindow = "Rolling balance (no daily cap)",
            defaultDailyTokenQuota = 500_000L
        ),
        ProviderPreset(
            id = "openai",
            name = "OpenAI",
            badge = "Pro",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o",
            fallbackModels = listOf("gpt-4o-mini", "gpt-4.1", "o3-mini"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT,DOCUMENT_PDF,WEB_RESEARCH,VISION_DESIGN",
            priority = 13,
            keyHint = "sk-proj-...",
            quotaTierNote = "Tier quota · live headers tracked",
            defaultResetWindow = "Every 1 min TPM window",
            defaultDailyTokenQuota = 500_000L
        ),
        ProviderPreset(
            id = "anthropic",
            name = "Anthropic Claude",
            badge = "Pro",
            protocol = ProviderProtocol.ANTHROPIC,
            defaultBaseUrl = "https://api.anthropic.com/v1",
            defaultModel = "claude-sonnet-4-20250514",
            fallbackModels = listOf("claude-3-7-sonnet-latest", "claude-3-5-haiku-latest"),
            capabilitiesCsv = "CODING,REASONING,DOCUMENT_PDF,VISION_DESIGN",
            priority = 14,
            keyHint = "sk-ant-...",
            quotaTierNote = "Tier quota · live headers tracked",
            defaultResetWindow = "Every 1 min TPM window",
            defaultDailyTokenQuota = 500_000L
        ),
        ProviderPreset(
            id = "together",
            name = "Together AI",
            badge = "Open Models",
            protocol = ProviderProtocol.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.together.xyz/v1",
            defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
            fallbackModels = listOf("Qwen/Qwen2.5-Coder-32B-Instruct", "deepseek-ai/DeepSeek-R1"),
            capabilitiesCsv = "CODING,REASONING,QUICK_CHAT",
            priority = 15,
            keyHint = "Paste Together API key",
            quotaTierNote = "Free trial credits · live tracked",
            defaultResetWindow = "Every 1 min rate window",
            defaultDailyTokenQuota = 250_000L
        ),
        ProviderPreset(
            id = "ollama_local",
            name = "Ollama / Local LLM",
            badge = "100% Offline",
            protocol = ProviderProtocol.OLLAMA,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "qwen2.5-coder:7b",
            fallbackModels = listOf("llama3.2:latest", "deepseek-r1:8b", "llava:latest"),
            capabilitiesCsv = "LOCAL_PRIVATE,CODING,QUICK_CHAT,VISION_DESIGN",
            priority = 16,
            requiresApiKey = false,
            needsCustomEndpointByDefault = true,
            keyHint = "No key needed (local host)",
            quotaTierNote = "Unlimited · Runs on your device/LAN",
            defaultResetWindow = "Unlimited (local)",
            defaultDailyTokenQuota = 0L
        )
    )

    fun findPreset(id: String): ProviderPreset? = presets.firstOrNull { it.id == id }

    /**
     * Automatically detects the provider from well-known API key prefixes so users can
     * simply paste any key without typing URLs or choosing protocols.
     */
    fun detectPresetFromApiKey(apiKey: String): ProviderPreset? {
        val k = apiKey.trim()
        if (k.length < 8) return null
        val matchedId = when {
            k.startsWith("gsk_") -> "groq"
            k.startsWith("sk-or-") -> "openrouter"
            k.startsWith("AIza") -> "gemini"
            k.startsWith("sk-ant-") -> "anthropic"
            k.startsWith("hf_") -> "huggingface"
            k.startsWith("nvapi-") -> "nvidia"
            k.startsWith("csk-") -> "cerebras"
            k.startsWith("sk-proj-") -> "openai"
            else -> null
        }
        return matchedId?.let { findPreset(it) }
    }
}
