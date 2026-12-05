package com.example.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.*
import com.example.engine.llm.TokenPoolCalculator
import com.example.ui.components.TokenPoolDashboardCard
import com.example.ui.theme.EmeraldSuccess
import com.example.viewmodel.DevPilotViewModel
import com.example.viewmodel.HubSubTab
import java.util.UUID

@Composable
fun HubScreen(
    viewModel: DevPilotViewModel,
    onOpenDrawer: () -> Unit = {},
    onNavigateBack: () -> Unit = { viewModel.selectTab(com.example.viewmodel.MainDestination.CHAT) },
    modifier: Modifier = Modifier
) {
    val hubTab by viewModel.hubTab.collectAsStateWithLifecycle()
    val busyStatus by viewModel.busyStatus.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("settings_back_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to Chat"
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Settings",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                "API Pool · Connectors · Skills · Monitor · Theme",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenDrawer,
                        modifier = Modifier.testTag("settings_menu_button")
                    ) {
                        Icon(Icons.Rounded.Menu, contentDescription = "Open side panel")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HubSubTab.entries.forEach { tab ->
                        FilterChip(
                            selected = hubTab == tab,
                            onClick = { viewModel.selectHubTab(tab) },
                            shape = RoundedCornerShape(999.dp),
                            label = {
                                Text(
                                    tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (hubTab == tab) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            modifier = Modifier.testTag("hub_tab_${tab.name.lowercase()}")
                        )
                    }
                }

                if (busyStatus != null) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(busyStatus.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (hubTab) {
                HubSubTab.PROVIDERS -> ProvidersAndRoutingPane(viewModel)
                HubSubTab.MCP -> McpServersPane(viewModel)
                HubSubTab.SKILLS -> SkillsPane(viewModel)
                HubSubTab.MONITOR -> MonitorScreen(viewModel)
                HubSubTab.DEPLOY -> DeployAndIntegrationsPane(viewModel)
                HubSubTab.SECURITY -> SecurityAndLocalStoragePane(viewModel)
            }
        }
    }
}

@Composable
private fun ProvidersAndRoutingPane(viewModel: DevPilotViewModel) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val rules by viewModel.routingRules.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()

    var editingProvider by remember { mutableStateOf<ApiProviderEntity?>(null) }
    var quotaEditingProvider by remember { mutableStateOf<ApiProviderEntity?>(null) }
    var showQuickAddDialog by remember { mutableStateOf(false) }
    var showAdvancedRules by remember { mutableStateOf(false) }
    var cartesiaKeyInput by remember { mutableStateOf("") }
    var cartesiaSavedVersion by remember { mutableStateOf(0) }
    val hasCartesiaKey = remember(cartesiaSavedVersion) { viewModel.hasCartesiaApiKey() }

    val unifiedPool = remember(providers) {
        TokenPoolCalculator.computeUnifiedPool(providers) { prov ->
            viewModel.container.secretVault.hasSecret(prov.secretRef)
        }
    }

    // Sort active/configured providers to the top so users see their live quota meters first
    val sortedProviders = remember(providers) {
        providers.sortedWith(
            compareByDescending<ApiProviderEntity> {
                it.enabled && (!it.requiresApiKey || viewModel.container.secretVault.hasSecret(it.secretRef))
            }.thenByDescending {
                viewModel.container.secretVault.hasSecret(it.secretRef)
            }.thenBy { it.priority }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Unified Token Pool Chart + Provider-Wise Token & Reset Breakdown
        item {
            TokenPoolDashboardCard(
                summary = unifiedPool,
                showProviderBreakdown = true,
                onAddKeyClick = { showQuickAddDialog = true }
            )
        }

        // Single-Pool Auto-Switch & Quick Key Paste Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Unified 1-Pool Auto-Switch", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Uses all connected keys as one pool — auto-rotates if any key is busy or low.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.autoRoutingEnabled,
                            onCheckedChange = { viewModel.setAutoRouting(it) },
                            modifier = Modifier.testTag("auto_routing_switch")
                        )
                    }

                    Button(
                        onClick = { showQuickAddDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("add_provider_button")
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Paste Any API Key (No Base URL Needed)")
                    }
                }
            }
        }

        item {
            Text(
                "Free & Pro Providers (${providers.size})",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                "Tap any provider to paste just its API key. Base URLs are pre-configured automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        items(sortedProviders, key = { it.id }) { prov ->
            val preset = remember(prov.id) { com.example.engine.llm.ProviderCatalog.findPreset(prov.id) }
            val hasKey = remember(prov, providers) { viewModel.container.secretVault.hasSecret(prov.secretRef) }
            val ready = prov.enabled && (!prov.requiresApiKey || hasKey)
            val hasError = prov.lastStatus.startsWith("Needs fix", true) || prov.lastStatus.startsWith("Failed", true)

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    when {
                        hasError -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        ready -> MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(prov.name, style = MaterialTheme.typography.titleSmall)
                                Surface(
                                    color = when {
                                        ready -> EmeraldSuccess.copy(alpha = 0.16f)
                                        preset != null -> MaterialTheme.colorScheme.secondaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = when {
                                            ready -> "ACTIVE"
                                            hasKey -> "SAVED"
                                            preset != null -> preset.badge
                                            else -> "CUSTOM"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            ready -> EmeraldSuccess
                                            preset != null -> MaterialTheme.colorScheme.onSecondaryContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Model: ${prov.defaultModel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (hasKey || !prov.requiresApiKey) {
                            Switch(
                                checked = prov.enabled,
                                onCheckedChange = { viewModel.toggleProviderEnabled(prov, it) }
                            )
                        }
                    }

                    // Live Concrete Token Usage, Remaining Quota, Total Limit & Reset Meter
                    val snap = remember(prov) { TokenPoolCalculator.resolveProviderQuota(prov) }
                    if (ready || hasKey || prov.tokensUsedTotal > 0L) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    QuotaMiniStat("Spent", TokenPoolCalculator.formatCompact(snap.spentTokens))
                                    QuotaMiniStat(
                                        "Remaining",
                                        if (snap.isUnlimitedLocal) "Unlimited"
                                        else TokenPoolCalculator.formatCompact(snap.remainingTokens)
                                    )
                                    QuotaMiniStat(
                                        "Quota",
                                        if (snap.isUnlimitedLocal) "Local"
                                        else TokenPoolCalculator.formatCompact(snap.quotaLimit)
                                    )
                                }

                                if (!snap.isUnlimitedLocal && snap.quotaLimit > 0L) {
                                    LinearProgressIndicator(
                                        progress = { snap.remainingFraction },
                                        color = if (snap.remainingFraction < 0.2f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.outlineVariant,
                                        modifier = Modifier.fillMaxWidth().height(5.dp)
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Reset: ${snap.resetLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (snap.isLiveHeaderVerified) "Live API" else "${prov.requestsCount} calls",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else if (prov.quotaTierNote.isNotBlank()) {
                        Text(
                            text = "${TokenPoolCalculator.formatCompact(snap.quotaLimit)} est. pool · Reset: ${snap.resetLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (hasError) {
                        Text(
                            text = "${prov.lastStatus} — Tap Auto-Fix or re-check your key.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { editingProvider = prov },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (hasKey) "Update Key" else "Add Key")
                        }
                        if (hasKey || !prov.requiresApiKey) {
                            OutlinedButton(
                                onClick = { viewModel.testProviderConnection(prov) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (hasError) "Auto-Fix" else "Test")
                            }
                        }
                        IconButton(
                            onClick = { quotaEditingProvider = prov },
                            modifier = Modifier.testTag("edit_quota_${prov.id}")
                        ) {
                            Icon(
                                Icons.Outlined.Tune,
                                contentDescription = "Edit custom token quota",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (prov.id.startsWith("custom_")) {
                            IconButton(onClick = { viewModel.deleteProvider(prov) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete provider")
                            }
                        }
                    }
                }
            }
        }

        // Cartesia AI Voiceover Key (for Stickman Video Studio)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Cartesia AI Voiceover (Stickman Studio)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (hasCartesiaKey) "Cartesia sonic-2 key encrypted in Vault"
                                else "Optional: Add Cartesia AI API key for ultra-realistic Stickman MP4 narration",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasCartesiaKey) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = cartesiaKeyInput,
                            onValueChange = { cartesiaKeyInput = it },
                            placeholder = { Text(if (hasCartesiaKey) "Enter new key to replace" else "sk_car_...") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).testTag("cartesia_key_input")
                        )
                        Button(
                            onClick = {
                                if (cartesiaKeyInput.isNotBlank()) {
                                    viewModel.saveCartesiaApiKey(cartesiaKeyInput)
                                    cartesiaKeyInput = ""
                                    cartesiaSavedVersion++
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("save_cartesia_key_button")
                        ) { Text("Save") }
                    }
                }
            }
        }

        // Collapsible Advanced Auto-Routing Rules (hidden by default so users aren't overwhelmed)
        item {
            Surface(
                onClick = { showAdvancedRules = !showAdvancedRules },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Advanced Model Routing (Optional)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "DevPilot handles this automatically. Tap only if you want custom per-task pins.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        if (showAdvancedRules) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = "Toggle advanced routing"
                    )
                }
            }
        }

        if (showAdvancedRules) {
            items(TaskCategory.entries) { category ->
                val rule = rules.firstOrNull { it.taskCategory == category.name }
                val assignedProvider = providers.firstOrNull { it.id == rule?.providerId }
                var expanded by remember { mutableStateOf(false) }

                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(category.label, style = MaterialTheme.typography.titleSmall)
                            Text(category.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box {
                            AssistChip(
                                onClick = { expanded = true },
                                label = { Text(assignedProvider?.name ?: "Smart Auto", style = MaterialTheme.typography.labelSmall) }
                            )
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("Smart Auto (Best Available)") },
                                    onClick = {
                                        viewModel.saveRoutingRule(
                                            ModelRoutingRuleEntity(category.name, "", "", autoEnabled = true)
                                        )
                                        expanded = false
                                    }
                                )
                                providers.forEach { p ->
                                    DropdownMenuItem(
                                        text = { Text("${p.name} (${p.defaultModel})") },
                                        onClick = {
                                            viewModel.saveRoutingRule(
                                                ModelRoutingRuleEntity(category.name, p.id, p.defaultModel, autoEnabled = true)
                                            )
                                            expanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editingProvider != null || showQuickAddDialog) {
        ProviderEditorDialog(
            initial = editingProvider,
            onDismiss = {
                editingProvider = null
                showQuickAddDialog = false
            },
            onSave = { id, name, proto, url, key, model, modelsCsv, caps, enabled, prio, reqKey ->
                viewModel.saveProvider(id, name, proto, url, key, model, modelsCsv, caps, enabled, prio, reqKey)
                editingProvider = null
                showQuickAddDialog = false
            }
        )
    }

    quotaEditingProvider?.let { target ->
        val snap = remember(target) { TokenPoolCalculator.resolveProviderQuota(target) }
        var quotaInput by remember(target.id) { mutableStateOf(snap.quotaLimit.toString()) }
        var resetInput by remember(target.id) { mutableStateOf(snap.resetLabel) }

        AlertDialog(
            onDismissRequest = { quotaEditingProvider = null },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Edit Token Quota · ${target.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Set your exact token pool for this provider so DevPilot tracks all tokens accurately (e.g. 500M/week for Bansos.gratis).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "100K" to 100_000L,
                            "1M" to 1_000_000L,
                            "10M" to 10_000_000L,
                            "500M" to 500_000_000L
                        ).forEach { (label, value) ->
                            AssistChip(
                                onClick = { quotaInput = value.toString() },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = quotaInput,
                        onValueChange = { quotaInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Total Token Quota") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Resets daily", "Resets weekly", "Resets monthly").forEach { cycle ->
                            FilterChip(
                                selected = resetInput.equals(cycle, ignoreCase = true),
                                onClick = { resetInput = cycle },
                                label = { Text(cycle.removePrefix("Resets "), style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = quotaInput.toLongOrNull() ?: snap.quotaLimit
                        viewModel.updateProviderCustomQuota(target, parsed, resetInput)
                        quotaEditingProvider = null
                    },
                    shape = RoundedCornerShape(999.dp)
                ) { Text("Save Quota") }
            },
            dismissButton = {
                TextButton(onClick = { quotaEditingProvider = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun QuotaMiniStat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun formatTokenCount(count: Long): String = when {
    count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
    else -> count.toString()
}

@Composable
private fun ProviderEditorDialog(
    initial: ApiProviderEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, ProviderProtocol, String, String?, String, String, String, Boolean, Int, Boolean) -> Unit
) {
    val initialPreset = remember(initial?.id) { initial?.id?.let { com.example.engine.llm.ProviderCatalog.findPreset(it) } }
    var selectedPresetId by remember { mutableStateOf(initial?.id ?: "") }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var protocol by remember {
        mutableStateOf(
            initial?.let { runCatching { ProviderProtocol.valueOf(it.protocol) }.getOrNull() }
                ?: ProviderProtocol.OPENAI_COMPAT
        )
    }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl ?: "") }
    var apiKeyInput by remember { mutableStateOf("") }
    var defaultModel by remember { mutableStateOf(initial?.defaultModel ?: "gpt-4o-mini") }
    var modelsCsv by remember { mutableStateOf(initial?.availableModelsCsv ?: "gpt-4o-mini,gpt-4o") }
    var capsCsv by remember { mutableStateOf(initial?.capabilitiesCsv ?: "CODING,REASONING,QUICK_CHAT,VISION_DESIGN") }
    var requiresKey by remember { mutableStateOf(initial?.requiresApiKey ?: true) }
    var showAdvanced by remember { mutableStateOf(initial == null && selectedPresetId.isBlank() && false) }
    var detectedHint by remember { mutableStateOf("") }

    val isKnownPreset = remember(selectedPresetId) {
        com.example.engine.llm.ProviderCatalog.findPreset(selectedPresetId) != null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initial != null) "Connect ${initial.name}"
                else if (name.isNotBlank()) "Connect $name"
                else "Add API Key"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // If creating fresh, allow quick preset selection or just pasting a key to auto-detect!
                if (initial == null) {
                    Text(
                        "Paste any API key (Groq, OpenRouter, Gemini, UnoRouter, FreeLLMAPI, Bansos) — Base URL is filled automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        com.example.engine.llm.ProviderCatalog.presets.take(10).forEach { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.id,
                                onClick = {
                                    selectedPresetId = preset.id
                                    name = preset.name
                                    protocol = preset.protocol
                                    baseUrl = preset.defaultBaseUrl
                                    defaultModel = preset.defaultModel
                                    modelsCsv = (listOf(preset.defaultModel) + preset.fallbackModels).joinToString(",")
                                    capsCsv = preset.capabilitiesCsv
                                    requiresKey = preset.requiresApiKey
                                    detectedHint = "Base URL auto-configured for ${preset.name}"
                                },
                                label = { Text(preset.name, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                if (requiresKey) {
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { raw ->
                            apiKeyInput = raw
                            if (initial == null) {
                                val detected = com.example.engine.llm.ProviderCatalog.detectPresetFromApiKey(raw)
                                if (detected != null) {
                                    selectedPresetId = detected.id
                                    name = detected.name
                                    protocol = detected.protocol
                                    baseUrl = detected.defaultBaseUrl
                                    defaultModel = detected.defaultModel
                                    modelsCsv = (listOf(detected.defaultModel) + detected.fallbackModels).joinToString(",")
                                    capsCsv = detected.capabilitiesCsv
                                    requiresKey = detected.requiresApiKey
                                    detectedHint = "Detected ${detected.name} automatically — no Base URL needed!"
                                }
                            }
                        },
                        label = {
                            Text(
                                if (initial != null) "API Key (encrypted on device)"
                                else initialPreset?.keyHint ?: "Paste your API Key"
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("provider_api_key_input")
                    )
                }

                if (detectedHint.isNotBlank()) {
                    Text(
                        detectedHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSuccess
                    )
                }

                // Only ask for Base URL up front when it's a custom provider or local Ollama host
                if (!isKnownPreset || initialPreset?.needsCustomEndpointByDefault == true) {
                    if (initial == null && !isKnownPreset) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Provider Name (e.g. My Free API)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text(if (protocol == ProviderProtocol.OLLAMA) "Local Host URL" else "Endpoint URL (Only if custom)") },
                        placeholder = { Text("https://example.com/v1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Everything technical stays neatly tucked inside Optional Advanced!
                TextButton(
                    onClick = { showAdvanced = !showAdvanced },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(
                        if (showAdvanced) "Hide Advanced Options" else "Advanced Options (Optional)",
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                if (showAdvanced) {
                    if (isKnownPreset && initialPreset?.needsCustomEndpointByDefault != true) {
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text("Custom Endpoint URL (Optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = defaultModel,
                        onValueChange = { defaultModel = it },
                        label = { Text("Preferred Model (Auto-detected if blank)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProviderProtocol.entries.forEach { p ->
                            FilterChip(
                                selected = protocol == p,
                                onClick = {
                                    protocol = p
                                    if (p == ProviderProtocol.OLLAMA) requiresKey = false
                                },
                                label = { Text(p.name, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val keyToSave = if (apiKeyInput.isNotBlank()) apiKeyInput.trim() else null
                    val finalId = initial?.id ?: selectedPresetId
                    val shouldEnable = initial?.enabled == true || apiKeyInput.isNotBlank() || !requiresKey
                    onSave(
                        finalId,
                        name.ifBlank { "Custom Provider" },
                        protocol,
                        baseUrl,
                        keyToSave,
                        defaultModel,
                        modelsCsv,
                        capsCsv,
                        shouldEnable,
                        initial?.priority ?: 10,
                        requiresKey
                    )
                },
                modifier = Modifier.testTag("save_provider_button")
            ) { Text("Save & Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SkillsPane(viewModel: DevPilotViewModel) {
    val context = LocalContext.current
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val harnessLessons by viewModel.harnessLessons.collectAsStateWithLifecycle()
    var showAddSkill by remember { mutableStateOf(false) }
    var showImportGitHub by remember { mutableStateOf(false) }
    var showLearnedPlaybook by remember { mutableStateOf(false) }

    val upgradedSkillIds = remember(harnessLessons) {
        harnessLessons.mapNotNull { it.targetSkillId.takeIf(String::isNotBlank) }.toSet()
    }
    val totalAppliedCount = remember(harnessLessons) {
        harnessLessons.sumOf { it.timesApplied }
    }

    val skillBundlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            var name = ""
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) name = c.getString(idx).orEmpty()
                    }
                }
            }
            val finalName = name.ifBlank { uri.lastPathSegment?.substringAfterLast("/") ?: "skill_bundle.md" }
            viewModel.importSkillFromLocalUri(uri, finalName)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Harness² Self-Improving Engine Card
        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text("Harness² Auto-Learning", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Probes your sandbox builds & learns winning rules automatically",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = prefs.harnessAutoImproveEnabled,
                            onCheckedChange = { viewModel.setHarnessAutoImprove(it) },
                            modifier = Modifier.testTag("harness_auto_improve_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        QuotaMiniStat("Learned Rules", harnessLessons.size.toString())
                        QuotaMiniStat("Times Applied", totalAppliedCount.toString())
                        QuotaMiniStat("Upgraded Skills", upgradedSkillIds.size.toString())
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { showLearnedPlaybook = !showLearnedPlaybook },
                            modifier = Modifier.testTag("toggle_harness_playbook_button")
                        ) {
                            Icon(
                                if (showLearnedPlaybook) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (showLearnedPlaybook) "Hide Learned Playbook"
                                else "View Learned Playbook (${harnessLessons.size})"
                            )
                        }
                        if (harnessLessons.isNotEmpty() && showLearnedPlaybook) {
                            TextButton(onClick = { viewModel.clearHarnessLessons() }) {
                                Text("Clear All", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (showLearnedPlaybook) {
                        if (harnessLessons.isEmpty()) {
                            Text(
                                "No learned rules yet. Build a website/app or tap Optimize on any skill below — DevPilot will verify results in the sandbox and save winning improvements here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                harnessLessons.take(12).forEach { lesson ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    lesson.title,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    modifier = Modifier.weight(1f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Checkbox(
                                                        checked = lesson.enabled,
                                                        onCheckedChange = { viewModel.toggleHarnessLesson(lesson, it) }
                                                    )
                                                    IconButton(
                                                        onClick = { viewModel.deleteHarnessLesson(lesson.id) },
                                                        modifier = Modifier.size(32.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Outlined.Delete,
                                                            contentDescription = "Remove rule",
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                lesson.ruleText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                "${lesson.domain} · Verified ${lesson.probeScore}% · Applied ${lesson.timesApplied}x",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Claude-Compatible Agent Skills", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Full Claude SKILL.md standard — install from any GitHub repo, raw URL, or local .skill / .zip / .md bundle, and invoke directly with /skill-name.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showImportGitHub = true },
                        modifier = Modifier.weight(1.1f).testTag("import_github_skill_button")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("GitHub URL", maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = { skillBundlePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f).testTag("import_local_skill_button")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Import File", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showAddSkill = true },
                        modifier = Modifier.testTag("add_skill_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Create custom skill", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        items(skills, key = { it.id }) { skill ->
            val refFilesCount = remember(skill.referencesDir) {
                if (skill.referencesDir.isBlank()) 0
                else viewModel.container.skillImporter.listSkillReferences(skill.referencesDir).size
            }
            val isEvolved = skill.id in upgradedSkillIds
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(skill.name, style = MaterialTheme.typography.titleSmall)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (skill.slug.isNotBlank()) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = "/${skill.slug}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isEvolved) {
                                    Surface(
                                        color = EmeraldSuccess.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = "Harness² Evolved",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = EmeraldSuccess,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (refFilesCount > 0) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = "$refFilesCount ref file${if (refFilesCount == 1) "" else "s"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Switch(
                            checked = skill.enabled,
                            onCheckedChange = { viewModel.saveSkill(skill.copy(enabled = it)) }
                        )
                    }
                    Text(skill.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Triggers: ${skill.triggersCsv}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    if (skill.sourceUrl.isNotBlank()) {
                        Text(
                            "Source: ${skill.sourceUrl}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { viewModel.optimizeSkillWithHarness(skill) },
                            modifier = Modifier.testTag("optimize_skill_${skill.id}")
                        ) {
                            Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Optimize")
                        }
                        if (!skill.isBuiltIn) {
                            TextButton(onClick = { viewModel.deleteSkill(skill.id) }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    if (showImportGitHub) {
        var repoUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportGitHub = false },
            title = { Text("Install Skill from GitHub") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste any GitHub repository URL, subfolder link, or raw SKILL.md / README.md URL. DevPilot automatically parses YAML frontmatter, skills, references, and mcp.json.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = repoUrl,
                        onValueChange = { repoUrl = it },
                        label = { Text("https://github.com/owner/skill-repo") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("github_skill_url_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (repoUrl.isNotBlank()) {
                            viewModel.installSkillOrMcpFromUrl(repoUrl)
                            showImportGitHub = false
                        }
                    },
                    modifier = Modifier.testTag("confirm_github_skill_install")
                ) { Text("Install Skill") }
            },
            dismissButton = { TextButton(onClick = { showImportGitHub = false }) { Text("Cancel") } }
        )
    }

    if (showAddSkill) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var triggers by remember { mutableStateOf("apk,reverse,code") }
        var prompt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSkill = false },
            title = { Text("Create Custom Skill") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Skill Name") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, singleLine = true)
                    OutlinedTextField(value = triggers, onValueChange = { triggers = it }, label = { Text("Trigger Keywords (CSV)") }, singleLine = true)
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("System Instructions") }, minLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank() && prompt.isNotBlank()) {
                        val slugVal = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "custom-skill" }
                        viewModel.saveSkill(
                            AgentSkillEntity(
                                id = "skill_${UUID.randomUUID().toString().take(8)}",
                                name = name.trim(),
                                slug = slugVal,
                                description = desc.trim().ifBlank { "Custom agent skill" },
                                triggersCsv = triggers.trim(),
                                systemPrompt = prompt.trim(),
                                allowedToolsCsv = "inspect_apk,write_file,read_file,run_terminal,scaffold_android_apk,generate_pdf",
                                enabled = true,
                                isBuiltIn = false
                            )
                        )
                        showAddSkill = false
                    }
                }) { Text("Add Skill") }
            },
            dismissButton = { TextButton(onClick = { showAddSkill = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun McpServersPane(viewModel: DevPilotViewModel) {
    val servers by viewModel.mcpServers.collectAsStateWithLifecycle()
    var showAddMcp by remember { mutableStateOf(false) }
    var showImportJson by remember { mutableStateOf(false) }
    var connectingPreset by remember { mutableStateOf<com.example.engine.mcp.ConnectorPreset?>(null) }
    var selectedCategory by remember { mutableStateOf<com.example.engine.mcp.ConnectorCategory?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val connectedIds = remember(servers) { servers.map { it.id }.toSet() }
    val filteredPresets = remember(selectedCategory, searchQuery) {
        com.example.engine.mcp.ConnectorCatalog.presets.filter { preset ->
            val catOk = selectedCategory == null || preset.category == selectedCategory
            val qOk = searchQuery.isBlank() ||
                preset.name.contains(searchQuery, true) ||
                preset.description.contains(searchQuery, true) ||
                preset.capabilitiesPreview.contains(searchQuery, true)
            catOk && qOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Connectors & Remote MCP", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Connect GitHub, Google Workspace, Slack, Notion, Figma, Linear, Supabase, Vercel, Stripe, Zapier, or any Claude-compatible MCP server directly from your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showAddMcp = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("add_mcp_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Custom MCP")
                    }
                    OutlinedButton(
                        onClick = { showImportJson = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import JSON")
                    }
                }
            }
        }

        // Active / Connected Connectors & MCP Servers
        if (servers.isNotEmpty()) {
            item {
                Text("Connected (${servers.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(servers, key = { it.id }) { server ->
                val tools = remember(server.discoveredToolsJson) {
                    viewModel.container.mcpClient.parseCachedTools(server)
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (server.enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(server.name, style = MaterialTheme.typography.titleSmall)
                                    Surface(
                                        color = EmeraldSuccess.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = if (server.enabled) "ON" else "PAUSED",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (server.enabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    server.lastStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Switch(
                                checked = server.enabled,
                                onCheckedChange = {
                                    viewModel.saveMcpServer(server.id, server.name, server.endpointUrl, server.authHeaderName, null, it)
                                }
                            )
                        }
                        if (tools.isNotEmpty()) {
                            Text(
                                "Live Tools: " + tools.take(8).joinToString(", ") { it.name },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { viewModel.syncMcpServerTools(server) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sync Tools")
                            }
                            IconButton(onClick = { viewModel.deleteMcpServer(server) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Remove connector")
                            }
                        }
                    }
                }
            }
        }

        // All Claude-Compatible Connectors Gallery
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Connector Directory (${com.example.engine.mcp.ConnectorCatalog.presets.size})",
                    style = MaterialTheme.typography.titleSmall
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search GitHub, Google, Figma, Notion, Slack, Zapier...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("connector_search_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All") }
                    )
                    com.example.engine.mcp.ConnectorCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
            }
        }

        items(filteredPresets, key = { it.id }) { preset ->
            val isConnected = preset.id in connectedIds
            OutlinedCard(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(preset.name, style = MaterialTheme.typography.titleSmall)
                            if (isConnected) {
                                Icon(
                                    Icons.Filled.CheckCircle,
                                    contentDescription = "Connected",
                                    tint = EmeraldSuccess,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Text(
                            preset.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (preset.capabilitiesPreview.isNotBlank()) {
                            Text(
                                preset.capabilitiesPreview,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = { connectingPreset = preset },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("connect_${preset.id}")
                    ) {
                        Text(if (isConnected) "Configure" else "Connect")
                    }
                }
            }
        }
    }

    // One-Tap Preset Connector Dialog
    connectingPreset?.let { preset ->
        var tokenInput by remember(preset.id) { mutableStateOf("") }
        var customUrl by remember(preset.id) { mutableStateOf(preset.defaultEndpointUrl) }
        var showAdvancedUrl by remember(preset.id) { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { connectingPreset = null },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Connect ${preset.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(preset.description, style = MaterialTheme.typography.bodySmall)

                    // One-Tap Browser OAuth 2.1 + PKCE Login (standard Claude MCP OAuth flow)
                    Button(
                        onClick = {
                            viewModel.startMcpOAuthBrowserLogin(preset, customUrl)
                            connectingPreset = null
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().testTag("connector_oauth_browser_button")
                    ) {
                        Icon(Icons.Outlined.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Login in Browser (OAuth 2.1)")
                    }

                    HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        "Or connect instantly with an access token / PAT:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = { Text(preset.tokenHint) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("connector_token_input")
                    )
                    TextButton(
                        onClick = { showAdvancedUrl = !showAdvancedUrl },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text(
                            if (showAdvancedUrl) "Hide MCP Endpoint URL" else "Custom MCP Endpoint URL (Optional)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (showAdvancedUrl) {
                        OutlinedTextField(
                            value = customUrl,
                            onValueChange = { customUrl = it },
                            label = { Text("Remote MCP URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.connectPresetConnector(preset, tokenInput, customUrl)
                        connectingPreset = null
                    },
                    modifier = Modifier.testTag("confirm_connect_preset")
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { connectingPreset = null }) { Text("Cancel") }
            }
        )
    }

    if (showAddMcp) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        var header by remember { mutableStateOf("Authorization") }
        var token by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddMcp = false },
            title = { Text("Add Custom MCP Server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Server Name") }, singleLine = true)
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Remote HTTP / SSE MCP URL") }, singleLine = true)
                    OutlinedTextField(value = header, onValueChange = { header = it }, label = { Text("Auth Header Name") }, singleLine = true)
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Auth Token / API Key (Optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank() && url.isNotBlank()) {
                        viewModel.saveMcpServer("", name, url, header, token, true)
                        showAddMcp = false
                    }
                }) { Text("Add Server") }
            },
            dismissButton = { TextButton(onClick = { showAddMcp = false }) { Text("Cancel") } }
        )
    }

    if (showImportJson) {
        var jsonOrUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportJson = false },
            title = { Text("Import MCP Config (JSON or URL)") },
            text = {
                OutlinedTextField(
                    value = jsonOrUrl,
                    onValueChange = { jsonOrUrl = it },
                    label = { Text("Paste Claude mcp.json or GitHub URL") },
                    minLines = 4,
                    maxLines = 7
                )
            },
            confirmButton = {
                Button(onClick = {
                    val v = jsonOrUrl.trim()
                    if (v.startsWith("http://") || v.startsWith("https://")) {
                        viewModel.installSkillOrMcpFromUrl(v)
                    } else if (v.isNotBlank()) {
                        viewModel.importMcpFromJson(v)
                    }
                    showImportJson = false
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { showImportJson = false }) { Text("Cancel") } }
        )
    }
}
