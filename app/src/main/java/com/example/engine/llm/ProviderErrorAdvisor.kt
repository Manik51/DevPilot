package com.example.engine.llm

/**
 * Translates raw API/network errors into a calm, beginner-friendly troubleshooting guide
 * whenever DevPilot's automatic self-healing (model discovery, compact prompt retry,
 * fallback model/provider switching) cannot resolve an issue on its own.
 */
object ProviderErrorAdvisor {

    data class FriendlyAdvice(
        val shortTitle: String,
        val explanation: String,
        val fixSteps: List<String>
    )

    fun diagnose(providerName: String, rawError: String): FriendlyAdvice {
        val e = rawError.lowercase()
        return when {
            e.contains("401") || e.contains("unauthorized") || e.contains("invalid api key") ||
                e.contains("incorrect api key") || e.contains("authentication") || e.contains("api_key_invalid") -> {
                FriendlyAdvice(
                    shortTitle = "API key needs checking",
                    explanation = "$providerName rejected the saved API key.",
                    fixSteps = listOf(
                        "Open Hub → Providers → tap $providerName.",
                        "Re-copy and paste a fresh API key (check for extra spaces) and tap Save & Connect.",
                        "Or add a free backup key (like Groq, OpenRouter, or Gemini) so DevPilot switches automatically."
                    )
                )
            }
            e.contains("402") || e.contains("insufficient") || e.contains("quota") ||
                e.contains("billing") || e.contains("credit") || e.contains("balance") -> {
                FriendlyAdvice(
                    shortTitle = "Provider quota or credits reached",
                    explanation = "$providerName reported no remaining free quota or balance.",
                    fixSteps = listOf(
                        "Switch to a free model or connect another free provider in Hub → Providers (Groq, Gemini, OpenRouter :free, Cerebras).",
                        "DevPilot will automatically use any active backup provider once added."
                    )
                )
            }
            e.contains("429") || e.contains("rate limit") || e.contains("too many requests") || e.contains("tpm") -> {
                FriendlyAdvice(
                    shortTitle = "Provider is temporarily busy",
                    explanation = "$providerName hit a free-tier speed limit even after DevPilot retried and trimmed the prompt.",
                    fixSteps = listOf(
                        "Wait 15–30 seconds and send your message again.",
                        "For uninterrupted builds, add a second free provider key in Hub → Providers so DevPilot fails over instantly."
                    )
                )
            }
            e.contains("404") || e.contains("model") && (e.contains("not found") || e.contains("does not exist") || e.contains("not supported")) -> {
                FriendlyAdvice(
                    shortTitle = "Model or endpoint mismatch",
                    explanation = "$providerName does not support the currently selected model name or endpoint path.",
                    fixSteps = listOf(
                        "Open Hub → Providers → tap $providerName → tap Test & Auto-Fix to refresh its live model list.",
                        "If using a custom/community proxy, check its endpoint URL under Advanced (Optional)."
                    )
                )
            }
            e.contains("403") || e.contains("forbidden") || e.contains("cloudflare") || e.contains("html error page") -> {
                FriendlyAdvice(
                    shortTitle = "Provider blocked the request",
                    explanation = "$providerName refused access (region restriction, expired key, or server firewall).",
                    fixSteps = listOf(
                        "Verify your API key has chat access enabled on $providerName's dashboard.",
                        "Try connecting a reliable free key like Groq, Google Gemini, or OpenRouter in Hub → Providers."
                    )
                )
            }
            e.contains("timeout") || e.contains("timed out") || e.contains("unable to resolve host") ||
                e.contains("failed to connect") || e.contains("network") -> {
                FriendlyAdvice(
                    shortTitle = "Network or server unreachable",
                    explanation = "DevPilot could not reach $providerName right now.",
                    fixSteps = listOf(
                        "Check your internet connection (or local Wi-Fi IP if using Ollama / local gateway).",
                        "Tap Retry or switch to another active provider in Hub → Providers."
                    )
                )
            }
            else -> {
                FriendlyAdvice(
                    shortTitle = "Provider couldn't complete this step",
                    explanation = "$providerName returned an unexpected error after automatic retries.",
                    fixSteps = listOf(
                        "Open Hub → Providers → tap Test & Auto-Fix on $providerName.",
                        "If it's a free community proxy, adding Groq or Gemini as a backup lets DevPilot recover automatically."
                    )
                )
            }
        }
    }

    fun formatForChat(providerName: String, rawError: String, autoHealsAttempted: List<String>): String {
        val advice = diagnose(providerName, rawError)
        return buildString {
            append("**${advice.shortTitle}**\n")
            append("${advice.explanation}\n\n")
            if (autoHealsAttempted.isNotEmpty()) {
                append("*Auto-recovery tried:* ${autoHealsAttempted.distinct().take(3).joinToString(" → ")}\n\n")
            }
            append("**How to fix:**\n")
            advice.fixSteps.forEachIndexed { idx, step ->
                append("${idx + 1}. $step\n")
            }
        }.trim()
    }
}
