package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.llm.ProviderTokenSnapshot
import com.example.engine.llm.TokenPoolCalculator
import com.example.engine.llm.UnifiedTokenPoolSummary
import com.example.ui.theme.DarkPrimary
import com.example.ui.theme.DarkSecondary
import com.example.ui.theme.DarkTertiary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.LightSecondary
import com.example.ui.theme.TerminalInkAmber
import com.example.ui.theme.TerminalInkRed

private val PoolSlicePalette = listOf(
    DarkPrimary,        // Visor Flame Coral
    DarkSecondary,      // Electric Indigo
    EmeraldSuccess,     // Emerald Mint
    DarkTertiary,       // Clean Mint Teal
    TerminalInkAmber,   // Warm Amber
    LightSecondary,     // Deep Studio Indigo
    TerminalInkRed      // Coral Rose
)

fun poolSliceColor(index: Int): Color = PoolSlicePalette[index.mod(PoolSlicePalette.size)]

/**
 * Combined Unified Token Pool Card with:
 * 1. Donut Chart showing Combined Remaining vs Spent across ALL connected providers
 * 2. Stacked Pool Bar showing how all API keys combine into ONE continuous token pool
 * 3. Provider-Wise Breakdown showing Quota, Spent, Remaining, and Reset schedule per provider
 */
@Composable
fun TokenPoolDashboardCard(
    summary: UnifiedTokenPoolSummary,
    modifier: Modifier = Modifier,
    showProviderBreakdown: Boolean = true,
    onAddKeyClick: (() -> Unit)? = null
) {
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val spentColor = MaterialTheme.colorScheme.error.copy(alpha = 0.75f)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("unified_token_pool_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Filled.DonutLarge,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text("Unified Token Pool", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (summary.connectedCount > 1) {
                                "${summary.connectedCount} keys combined as 1 automatic pool"
                            } else if (summary.connectedCount == 1) {
                                "1 key active · add more to grow your combined pool"
                            } else {
                                "Add API keys to build your combined token pool"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (summary.connectedCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "1-Pool Auto",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            if (summary.connectedCount == 0) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Paste any free API key (Groq, Gemini, OpenRouter, Bansos, FreeLLMAPI, UnoRouter). DevPilot pools all your tokens into one unified budget and automatically rolls over when one key hits its limit.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (onAddKeyClick != null) {
                            Button(onClick = onAddKeyClick, shape = RoundedCornerShape(12.dp)) {
                                Text("Add Your First API Key")
                            }
                        }
                    }
                }
                return@Column
            }

            // === PART 1: COMBINED DONUT CHART + KPI METRICS ===
            val meteredSlices = summary.slices.filterNot { it.isUnlimitedLocal }
            val remainingPercent = (summary.remainingFraction * 100f).toInt().coerceIn(0, 100)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Custom Compose Canvas Donut Chart
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(116.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 13.dp.toPx()
                        val pad = strokePx / 2f
                        val arcSize = Size(size.width - strokePx, size.height - strokePx)
                        val topLeft = Offset(pad, pad)

                        // Background ring
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx)
                        )

                        if (summary.totalPoolTokens > 0L) {
                            var startAngle = -90f
                            // Draw each provider's remaining token share in its own vibrant color
                            meteredSlices.forEach { slice ->
                                if (slice.remainingTokens > 0L) {
                                    val sweep = (slice.remainingTokens.toFloat() / summary.totalPoolTokens.toFloat()) * 360f
                                    if (sweep >= 1.5f) {
                                        drawArc(
                                            color = poolSliceColor(slice.colorIndex),
                                            startAngle = startAngle,
                                            sweepAngle = (sweep - 1.5f).coerceAtLeast(1f),
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                                        )
                                    }
                                    startAngle += sweep
                                }
                            }
                            // Draw combined spent slice cleanly
                            if (summary.totalSpentTokens > 0L) {
                                val spentSweep = (summary.spentFraction * 360f).coerceIn(2f, 360f)
                                drawArc(
                                    color = spentColor,
                                    startAngle = startAngle,
                                    sweepAngle = spentSweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                                )
                            }
                        } else if (summary.hasUnlimitedLocal) {
                            drawArc(
                                color = EmeraldSuccess,
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (summary.totalPoolTokens > 0L) "$remainingPercent%" else "∞",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "left",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Combined Metric Stack
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PoolKpiRow(
                        label = "Combined Pool",
                        value = if (summary.totalPoolTokens > 0L) {
                            TokenPoolCalculator.formatCompact(summary.totalPoolTokens) +
                                if (summary.hasUnlimitedLocal) " + ∞" else ""
                        } else {
                            "Unlimited Local"
                        },
                        valueColor = MaterialTheme.colorScheme.onSurface
                    )
                    PoolKpiRow(
                        label = "Remaining",
                        value = if (summary.totalPoolTokens > 0L) {
                            TokenPoolCalculator.formatCompact(summary.totalRemainingTokens)
                        } else {
                            "Unlimited"
                        },
                        valueColor = EmeraldSuccess
                    )
                    PoolKpiRow(
                        label = "Spent (${summary.totalRequests} calls)",
                        value = TokenPoolCalculator.formatCompact(summary.totalSpentTokens),
                        valueColor = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Stacked horizontal share bar across all providers
            if (meteredSlices.isNotEmpty() && summary.totalPoolTokens > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(trackColor)
                    ) {
                        meteredSlices.forEach { slice ->
                            val weight = (slice.quotaLimit.toFloat() / summary.totalPoolTokens.toFloat())
                                .coerceAtLeast(0.02f)
                            Box(
                                modifier = Modifier
                                    .weight(weight)
                                    .fillMaxHeight()
                                    .background(poolSliceColor(slice.colorIndex))
                            )
                        }
                    }
                }
            }

            // === PART 2: PROVIDER-WISE TOKEN BREAKDOWN & RESET TIMES ===
            if (showProviderBreakdown && summary.slices.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "Provider-Wise Token & Reset Breakdown",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    summary.slices.forEach { slice ->
                        ProviderBreakdownRow(slice = slice)
                    }
                }
            }
        }
    }
}

@Composable
private fun PoolKpiRow(label: String, value: String, valueColor: Color) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = valueColor
            )
        }
    }
}

@Composable
private fun ProviderBreakdownRow(slice: ProviderTokenSnapshot) {
    val accent = poolSliceColor(slice.colorIndex)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Text(
                        text = slice.provider.name,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!slice.provider.enabled) {
                        Text(
                            text = "(Paused)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = if (slice.isUnlimitedLocal) {
                        "∞ Local · ${TokenPoolCalculator.formatCompact(slice.spentTokens)} used"
                    } else {
                        "${TokenPoolCalculator.formatCompact(slice.remainingTokens)} / ${TokenPoolCalculator.formatCompact(slice.quotaLimit)} left"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (!slice.isUnlimitedLocal && slice.remainingFraction < 0.15f) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }

            if (!slice.isUnlimitedLocal) {
                LinearProgressIndicator(
                    progress = { slice.remainingFraction },
                    color = if (slice.remainingFraction < 0.15f) MaterialTheme.colorScheme.error else accent,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Reset: ${slice.resetLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Spent ${TokenPoolCalculator.formatCompact(slice.spentTokens)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
