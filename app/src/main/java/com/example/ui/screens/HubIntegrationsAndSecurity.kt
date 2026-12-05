package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ThemePreference
import com.example.security.SecretVault
import com.example.ui.components.ExpressiveMascotSelectorGrid
import com.example.ui.theme.EmeraldSuccess
import com.example.viewmodel.DevPilotViewModel

@Composable
fun DeployAndIntegrationsPane(viewModel: DevPilotViewModel) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val repos by viewModel.githubRepos.collectAsStateWithLifecycle()
    val runs by viewModel.githubRuns.collectAsStateWithLifecycle()

    var ghPat by remember { mutableStateOf("") }
    var ghOwner by remember(prefs.githubOwner) { mutableStateOf(prefs.githubOwner) }
    var ghRepo by remember(prefs.githubRepo) { mutableStateOf(prefs.githubRepo) }
    var ghBranch by remember(prefs.githubBranch) { mutableStateOf(prefs.githubBranch) }
    var commitMsg by remember { mutableStateOf("Deploy from DevPilot Mobile") }
    var triggerApkBuild by remember { mutableStateOf(true) }

    var slackWebhook by remember { mutableStateOf("") }
    var slackBotToken by remember { mutableStateOf("") }
    var slackChannel by remember(prefs.slackChannel) { mutableStateOf(prefs.slackChannel) }

    var googleToken by remember { mutableStateOf("") }
    var intentFallback by remember(prefs.workspaceIntentFallback) { mutableStateOf(prefs.workspaceIntentFallback) }

    val hasGhPat = remember(prefs) { viewModel.container.secretVault.hasSecret(SecretVault.REF_GITHUB_PAT) }
    val hasSlack = remember(prefs) {
        viewModel.container.secretVault.hasSecret(SecretVault.REF_SLACK_WEBHOOK) ||
            viewModel.container.secretVault.hasSecret(SecretVault.REF_SLACK_TOKEN)
    }
    val hasGoogle = remember(prefs) { viewModel.container.secretVault.hasSecret(SecretVault.REF_GOOGLE_TOKEN) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1-Click Zero-Config Auto-Build & Download APK Card
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.Android, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("1-Click Auto-Build APK (Zero Config)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Auto-creates your GitHub repo, pushes active workspace + Gradle workflow, compiles the APK, and downloads it directly to your phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.buildApkOneClickFromChat() },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f).testTag("one_click_auto_apk_button")
                        ) {
                            Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("1-Click Build APK")
                        }
                        FilledTonalButton(
                            onClick = { viewModel.downloadBuiltApkFromGitHub() },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f).testTag("download_latest_apk_button")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Download APK")
                        }
                    }
                }
            }
        }

        // GitHub & Automated APK Pipeline Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.RocketLaunch, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("GitHub & Automated APK Pipeline", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (hasGhPat) "PAT Encrypted in Vault" else "Add Personal Access Token (repo + workflow scopes)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasGhPat) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = ghPat,
                        onValueChange = { ghPat = it },
                        label = { Text(if (hasGhPat) "GitHub PAT (saved — enter to replace)" else "GitHub Personal Access Token") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = ghOwner, onValueChange = { ghOwner = it }, label = { Text("Owner") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = ghRepo, onValueChange = { ghRepo = it }, label = { Text("Repository") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = ghBranch, onValueChange = { ghBranch = it }, label = { Text("Branch") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = commitMsg, onValueChange = { commitMsg = it }, label = { Text("Commit Msg") }, singleLine = true, modifier = Modifier.weight(1.4f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Trigger GitHub Actions APK Build", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = triggerApkBuild, onCheckedChange = { triggerApkBuild = it })
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.saveGitHubConfig(ghPat, ghOwner, ghRepo, ghBranch)
                                ghPat = ""
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Save") }
                        OutlinedButton(
                            onClick = { viewModel.fetchGitHubRepos() },
                            modifier = Modifier.weight(1f)
                        ) { Text("Load Repos") }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.pushWorkspaceAndBuildApk(commitMsg, triggerApkBuild) },
                            modifier = Modifier.weight(1.2f).testTag("github_push_build_button")
                        ) {
                            Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Push & Build APK")
                        }
                        FilledTonalButton(
                            onClick = { viewModel.refreshGitHubWorkflowRuns() },
                            modifier = Modifier.weight(0.8f)
                        ) { Text("Runs") }
                    }

                    if (repos.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Tap a Repository to Select:", style = MaterialTheme.typography.labelMedium)
                        repos.take(6).forEach { r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        ghOwner = r.owner
                                        ghRepo = r.name
                                        ghBranch = r.defaultBranch
                                        viewModel.saveGitHubConfig("", r.owner, r.name, r.defaultBranch)
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(r.fullName, style = MaterialTheme.typography.bodySmall)
                                Text(r.defaultBranch, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }

                    if (runs.isNotEmpty()) {
                        HorizontalDivider()
                        Text("GitHub Actions Runs (Tap to download APK):", style = MaterialTheme.typography.labelMedium)
                        runs.take(5).forEach { run ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { if (run.htmlUrl.startsWith("http")) viewModel.openExternalUrl(run.htmlUrl) }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(run.name, style = MaterialTheme.typography.bodySmall)
                                    Text("${run.status} • ${run.conclusion}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                Icon(Icons.Filled.OpenInNew, contentDescription = "Open build", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // Slack Automation Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Slack Automation", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (hasSlack) "Slack Webhook / Bot Token encrypted locally" else "Connect via Incoming Webhook URL or Bot Token",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasSlack) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = slackWebhook,
                        onValueChange = { slackWebhook = it },
                        label = { Text("Incoming Webhook URL (https://hooks.slack.com/...)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = slackBotToken,
                        onValueChange = { slackBotToken = it },
                        label = { Text("Or Slack Bot Token (xoxb-...)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = slackChannel,
                        onValueChange = { slackChannel = it },
                        label = { Text("Default Channel") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.saveSlackConfig(slackWebhook, slackBotToken, slackChannel)
                                slackWebhook = ""
                                slackBotToken = ""
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Save Slack") }
                        FilledTonalButton(
                            onClick = { viewModel.testSlackNotification("DevPilot Mobile connected and ready for build alerts!") },
                            modifier = Modifier.weight(1f)
                        ) { Text("Send Test") }
                    }
                }
            }
        }

        // Google Workspace (Gmail, Calendar, Docs) Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Google Workspace (Gmail, Calendar, Docs)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (hasGoogle) "Google OAuth Token encrypted locally" else "Provide an OAuth Access Token for silent REST calls or use zero-config Android Intent handoff.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = googleToken,
                        onValueChange = { googleToken = it },
                        label = { Text("Google OAuth Access Token (Optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Native Android Intent Fallback", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = intentFallback, onCheckedChange = { intentFallback = it })
                    }
                    Button(
                        onClick = {
                            viewModel.saveGoogleWorkspaceConfig(googleToken, intentFallback)
                            googleToken = ""
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save Workspace Settings") }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(
                            onClick = { viewModel.runManualWorkspaceAction("GMAIL", "DevPilot Build Summary", "Generated from DevPilot Mobile.", "") },
                            label = { Text("Test Gmail") },
                            modifier = Modifier.weight(1f)
                        )
                        AssistChip(
                            onClick = { viewModel.runManualWorkspaceAction("CALENDAR", "DevPilot Release Review", "Review APK & web deployment.", "") },
                            label = { Text("Calendar") },
                            modifier = Modifier.weight(1f)
                        )
                        AssistChip(
                            onClick = { viewModel.runManualWorkspaceAction("DOCS", "DevPilot Engineering Spec", "Drafted on Android.", "") },
                            label = { Text("Docs") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SecurityAndLocalStoragePane(viewModel: DevPilotViewModel) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val lockVersion by viewModel.lockSettingsVersion.collectAsStateWithLifecycle()

    val isLockEnabled = remember(lockVersion) { viewModel.container.secretVault.isLockEnabled() }
    val isBioEnabled = remember(lockVersion) { viewModel.container.secretVault.isBiometricEnabled() }

    var showPinDialog by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Appearance — Material 3 Expressive Light & Velvet Plum Dark
        item {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(
                                "Material 3 Expressive Theme",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Switch instantly between Soft Lilac Light & Velvet Plum Dark",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemePreference.entries.forEachIndexed { idx, pref ->
                            SegmentedButton(
                                selected = prefs.themePreference == pref,
                                onClick = { viewModel.setThemePreference(pref) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemePreference.entries.size)
                            ) {
                                Text(pref.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // AutoGPT-Inspired Multi-Mood Expressive Mascot Pack Selector
        item {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(
                                "Companion Mascot Pack",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Pick your animated DevPilot buddy for Launchpad, Mode states & Live Thinking.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    ExpressiveMascotSelectorGrid(
                        selectedMascot = prefs.mascotStyle,
                        onSelectMascot = { viewModel.setMascotStyle(it) }
                    )
                }
            }
        }

        // Local Vault Lock & Encryption
        item {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            "Local Keystore Vault",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        "All API keys and tokens are encrypted at rest with Android Keystore AES-256-GCM and redacted from logs. Zero cloud servers are used.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Require PIN Lock on Launch", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = isLockEnabled,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable) showPinDialog = true else viewModel.disableVaultLock()
                            },
                            modifier = Modifier.testTag("vault_lock_switch")
                        )
                    }

                    if (isLockEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Enable Biometric Unlock (Android 9+)", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = isBioEnabled,
                                onCheckedChange = { viewModel.setBiometricEnabled(it) }
                            )
                        }
                        FilledTonalButton(
                            onClick = { viewModel.lockNow() },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Lock Vault Now")
                        }
                    }
                }
            }
        }

        // Sandbox Guardrails & Open-Source Portability
        item {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            "Unlimited Local Sandbox & Portability",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Autonomous Terminal Mode", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Skip confirmation prompts for agent shell commands inside your free on-device sandbox.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.autonomousTerminalEnabled,
                            onCheckedChange = { viewModel.setAutonomousTerminal(it) }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    FilledTonalButton(
                        onClick = { viewModel.exportOpenConfigBundle() },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export Open Config JSON (Secrets Excluded)")
                    }

                    OutlinedButton(
                        onClick = { showWipeConfirm = true },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Wipe All Encrypted API Keys")
                    }
                }
            }
        }
    }

    if (showPinDialog) {
        var pin by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Set Local Vault PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a 4–8 digit PIN (stored locally as salted SHA-256 hash).", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
                        label = { Text("PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (pin.length < 4) {
                        error = "PIN must be at least 4 digits"
                    } else {
                        viewModel.setPinLock(pin)
                        showPinDialog = false
                    }
                }) { Text("Enable Lock") }
            },
            dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text("Cancel") } }
        )
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("Wipe All Encrypted Secrets?") },
            text = { Text("This deletes all saved LLM API keys, GitHub PATs, Slack tokens, MCP auth headers, and Google tokens from Android Keystore.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.wipeAllVaultSecrets()
                        showWipeConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Wipe Secrets") }
            },
            dismissButton = { TextButton(onClick = { showWipeConfirm = false }) { Text("Cancel") } }
        )
    }
}
