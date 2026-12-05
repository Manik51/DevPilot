package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.LogLevel
import com.example.engine.llm.TokenPoolCalculator
import com.example.ui.components.TokenPoolDashboardCard
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.viewmodel.DevPilotViewModel
import com.example.viewmodel.HubSubTab
import com.example.viewmodel.MainDestination
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MonitorScreen(
    viewModel: DevPilotViewModel,
    modifier: Modifier = Modifier
) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val workflows by viewModel.workflowRuns.collectAsStateWithLifecycle()
    val pipelines by viewModel.pipelineRuns.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val liveExec by viewModel.liveExecution.collectAsStateWithLifecycle()

    var selectedLevel by remember { mutableStateOf("ALL") }
    var searchQuery by remember { mutableStateOf("") }

    val activeProviderCount = remember(providers) {
        providers.count { it.enabled && (!it.requiresApiKey || viewModel.container.secretVault.hasSecret(it.secretRef)) }
    }
    val unifiedPool = remember(providers) {
        TokenPoolCalculator.computeUnifiedPool(providers) { prov ->
            viewModel.container.secretVault.hasSecret(prov.secretRef)
        }
    }
    val filteredLogs = remember(auditLogs, selectedLevel, searchQuery) {
        auditLogs.filter { entry ->
            val levelOk = selectedLevel == "ALL" || entry.level == selectedLevel
            val queryOk = searchQuery.isBlank() ||
                entry.message.contains(searchQuery, ignoreCase = true) ||
                entry.category.contains(searchQuery, ignoreCase = true) ||
                entry.agentRole.contains(searchQuery, ignoreCase = true)
            levelOk && queryOk
        }
    }
    val modelDistribution = remember(workflows) {
        workflows.groupingBy { it.routedModel.ifBlank { "Local Sandbox" } }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(5)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Live Agent Monitor", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Real-time multi-agent telemetry, pipelines & audit trail",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row {
                    IconButton(onClick = { viewModel.exportAuditLogsFile() }, modifier = Modifier.testTag("export_logs_button")) {
                        Icon(Icons.Outlined.Download, contentDescription = stringResource(R.string.cd_export_logs))
                    }
                    IconButton(onClick = { viewModel.clearAuditLogs() }, modifier = Modifier.testTag("clear_logs_button")) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = stringResource(R.string.cd_clear_logs))
                    }
                }
            }
        }

        // KPI Summary Grid
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MonitorMetricCard("Providers", "$activeProviderCount / ${providers.size}", Icons.Filled.Hub, Modifier.weight(1f))
                MonitorMetricCard("Agent Runs", "${workflows.size}", Icons.Filled.AutoGraph, Modifier.weight(1f))
                MonitorMetricCard("Pipelines", "${pipelines.size}", Icons.Filled.RocketLaunch, Modifier.weight(1f))
                MonitorMetricCard("Skills/MCP", "${skills.count { it.enabled }}/${mcpServers.count { it.enabled }}", Icons.Filled.Extension, Modifier.weight(1f))
            }
        }

        // Combined Unified Token Pool Chart & Provider-Wise Token Breakdown
        item {
            TokenPoolDashboardCard(
                summary = unifiedPool,
                showProviderBreakdown = true,
                onAddKeyClick = {
                    viewModel.selectHubTab(HubSubTab.PROVIDERS)
                    viewModel.selectTab(MainDestination.HUB)
                }
            )
        }

        // Live Crew Status Banner
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    1.dp,
                    if (liveExec.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (liveExec.isRunning) MaterialTheme.colorScheme.primary else EmeraldSuccess)
                        )
                        Text(
                            if (liveExec.isRunning) "LIVE CREW EXECUTION — ${liveExec.activeRole.label.uppercase()}" else "ALL AGENTS READY (ON-DEVICE)",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    if (liveExec.isRunning) {
                        Text(liveExec.statusLine, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Routed: ${liveExec.routedModelLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            progress = { (liveExec.stepsCompleted.toFloat() / liveExec.totalSteps.coerceAtLeast(1)).coerceIn(0.1f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                        )
                    } else {
                        Text(
                            "Multi-Agent Graph (Planner → Coder → Reviewer → Browser → DevOps) is idle and waiting for your next mission.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Model Routing Distribution Visual Bar Chart
        if (modelDistribution.isNotEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Auto-Router Model Distribution", style = MaterialTheme.typography.titleMedium)
                        val maxCount = modelDistribution.maxOf { it.value }.coerceAtLeast(1)
                        modelDistribution.forEach { (model, count) ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(model, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text("$count runs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                LinearProgressIndicator(
                                    progress = { count.toFloat() / maxCount },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                                )
                            }
                        }
                    }
                }
            }
        }

        // Recent Deployment Pipelines
        if (pipelines.isNotEmpty()) {
            item {
                Text("Recent Pipelines & Automations", style = MaterialTheme.typography.titleMedium)
            }
            items(pipelines.take(5), key = { it.id }) { pipe ->
                OutlinedCard(
                    onClick = { if (pipe.externalUrl.startsWith("http")) viewModel.openExternalUrl(pipe.externalUrl) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            if (pipe.status == "SUCCESS") Icons.Filled.CheckCircle else Icons.Filled.Error,
                            contentDescription = null,
                            tint = if (pipe.status == "SUCCESS") EmeraldSuccess else MaterialTheme.colorScheme.error
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${pipe.pipelineName} • ${pipe.target}", style = MaterialTheme.typography.titleSmall)
                            Text(pipe.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (pipe.externalUrl.startsWith("http")) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = "Open external link", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Detailed Audit Log Section
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Detailed Workflow & Audit Logs (${filteredLogs.size})", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Filter logs by agent, tool, model, or message...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("log_search_input")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val levels = listOf("ALL") + LogLevel.entries.map { it.name }
                    levels.forEach { lvl ->
                        FilterChip(
                            selected = selectedLevel == lvl,
                            onClick = { selectedLevel = lvl },
                            label = { Text(lvl, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            item {
                Text(
                    "No matching log entries yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        } else {
            items(filteredLogs.take(80), key = { it.id }) { log ->
                val timeStr = remember(log.timestamp) {
                    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(log.timestamp))
                }
                val badgeColor = when (log.level) {
                    LogLevel.ERROR.name -> MaterialTheme.colorScheme.error
                    LogLevel.MODEL.name -> MaterialTheme.colorScheme.primary
                    LogLevel.DEPLOY.name -> EmeraldSuccess
                    LogLevel.TERMINAL.name -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.secondary
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "[${log.level}] ${log.agentRole} · ${log.category}",
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                fontWeight = FontWeight.Bold
                            )
                            Text(timeStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(log.message, style = MaterialTheme.typography.bodySmall)
                        if (log.details.isNotBlank()) {
                            Text(
                                log.details,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitorMetricCard(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
