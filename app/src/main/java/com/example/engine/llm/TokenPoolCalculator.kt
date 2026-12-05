package com.example.engine.llm

import com.example.data.local.ApiProviderEntity
import java.util.Locale

data class ProviderTokenSnapshot(
    val provider: ApiProviderEntity,
    val quotaLimit: Long,
    val spentTokens: Long,
    val remainingTokens: Long,
    val resetLabel: String,
    val isUnlimitedLocal: Boolean,
    val isLiveHeaderVerified: Boolean,
    val colorIndex: Int
) {
    val remainingFraction: Float
        get() = when {
            isUnlimitedLocal -> 1f
            quotaLimit <= 0L -> 1f
            else -> (remainingTokens.toFloat() / quotaLimit.toFloat()).coerceIn(0f, 1f)
        }

    val spentFraction: Float
        get() = (1f - remainingFraction).coerceIn(0f, 1f)
}

data class UnifiedTokenPoolSummary(
    val connectedCount: Int,
    val totalPoolTokens: Long,
    val totalSpentTokens: Long,
    val totalRemainingTokens: Long,
    val totalRequests: Int,
    val hasUnlimitedLocal: Boolean,
    val slices: List<ProviderTokenSnapshot>
) {
    val remainingFraction: Float
        get() = if (totalPoolTokens <= 0L) {
            if (hasUnlimitedLocal) 1f else 0f
        } else {
            (totalRemainingTokens.toFloat() / totalPoolTokens.toFloat()).coerceIn(0f, 1f)
        }

    val spentFraction: Float
        get() = (1f - remainingFraction).coerceIn(0f, 1f)
}

/**
 * Computes both per-provider token accounting and the combined Unified Token Pool across
 * all connected API keys so DevPilot can display exact charts, remaining quotas, reset times,
 * and seamlessly pool every connected key as one continuous token budget.
 */
object TokenPoolCalculator {

    private const val DEFAULT_CUSTOM_PROVIDER_QUOTA = 100_000L

    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return ((text.length + 3) / 4).coerceAtLeast(1)
    }

    fun estimateMessagesTokens(messages: List<LlmMessage>): Int {
        return messages.sumOf { msg ->
            estimateTokens(msg.content) + (msg.images.size * 256) + 4
        }.coerceAtLeast(1)
    }

    fun resolveProviderQuota(provider: ApiProviderEntity, colorIndex: Int = 0): ProviderTokenSnapshot {
        val preset = ProviderCatalog.findPreset(provider.id)
        val isLocal = !provider.requiresApiKey

        if (isLocal) {
            return ProviderTokenSnapshot(
                provider = provider,
                quotaLimit = 0L,
                spentTokens = provider.tokensUsedTotal,
                remainingTokens = Long.MAX_VALUE,
                resetLabel = provider.rateLimitResetText.ifBlank { "Unlimited (local)" },
                isUnlimitedLocal = true,
                isLiveHeaderVerified = false,
                colorIndex = colorIndex
            )
        }

        val hasLiveTotal = provider.rateLimitTokensTotal > 0L
        val quotaLimit = when {
            hasLiveTotal -> provider.rateLimitTokensTotal
            preset != null && preset.defaultDailyTokenQuota > 0L -> preset.defaultDailyTokenQuota
            else -> DEFAULT_CUSTOM_PROVIDER_QUOTA
        }

        val spent = provider.tokensUsedTotal.coerceAtLeast(0L)
        val remaining = when {
            provider.rateLimitTokensRemaining >= 0L && hasLiveTotal -> {
                provider.rateLimitTokensRemaining.coerceIn(0L, quotaLimit)
            }
            else -> (quotaLimit - spent).coerceAtLeast(0L)
        }

        val resetLabel = provider.rateLimitResetText.ifBlank {
            preset?.defaultResetWindow ?: "Daily at 00:00 UTC"
        }

        return ProviderTokenSnapshot(
            provider = provider,
            quotaLimit = quotaLimit,
            spentTokens = spent,
            remainingTokens = remaining,
            resetLabel = resetLabel,
            isUnlimitedLocal = false,
            isLiveHeaderVerified = hasLiveTotal && provider.rateLimitTokensRemaining >= 0L,
            colorIndex = colorIndex
        )
    }

    /**
     * Combines all connected/active providers into ONE Unified Token Pool so the user sees:
     * - Combined total token allowance across all their API keys
     * - Combined spent tokens
     * - Combined remaining tokens
     * - Provider-wise breakdown & reset windows
     */
    fun computeUnifiedPool(
        providers: List<ApiProviderEntity>,
        hasApiKey: (ApiProviderEntity) -> Boolean
    ): UnifiedTokenPoolSummary {
        val connected = providers.filter { prov ->
            (prov.enabled && (!prov.requiresApiKey || hasApiKey(prov))) ||
                (prov.requiresApiKey && hasApiKey(prov))
        }.sortedWith(
            compareByDescending<ApiProviderEntity> { it.enabled }
                .thenBy { it.priority }
        )

        val snapshots = connected.mapIndexed { idx, prov ->
            resolveProviderQuota(prov, colorIndex = idx)
        }

        val metered = snapshots.filterNot { it.isUnlimitedLocal }
        val totalPool = metered.sumOf { it.quotaLimit }
        val totalSpent = snapshots.sumOf { it.spentTokens }
        val totalRemaining = metered.sumOf { it.remainingTokens }
        val totalRequests = snapshots.sumOf { it.provider.requestsCount }
        val hasLocal = snapshots.any { it.isUnlimitedLocal && it.provider.enabled }

        return UnifiedTokenPoolSummary(
            connectedCount = connected.size,
            totalPoolTokens = totalPool,
            totalSpentTokens = totalSpent,
            totalRemainingTokens = totalRemaining,
            totalRequests = totalRequests,
            hasUnlimitedLocal = hasLocal,
            slices = snapshots
        )
    }

    fun formatCompact(tokens: Long): String = when {
        tokens >= 1_000_000_000L -> String.format(Locale.US, "%.1fB", tokens / 1_000_000_000.0)
        tokens >= 1_000_000L -> String.format(Locale.US, "%.2fM", tokens / 1_000_000.0)
        tokens >= 1_000L -> String.format(Locale.US, "%.1fK", tokens / 1_000.0)
        else -> tokens.toString()
    }
}
