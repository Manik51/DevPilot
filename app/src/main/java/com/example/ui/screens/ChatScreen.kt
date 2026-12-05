package com.example.ui.screens

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.*
import com.example.engine.agent.AgentStepTrace
import com.example.engine.agent.LiveExecutionState
import com.example.engine.llm.TokenPoolCalculator
import com.example.engine.mcp.ConnectorCatalog
import com.example.ui.components.ExpressiveMascotAvatar
import com.example.ui.components.InlineArtifactPreviewCard
import com.example.ui.components.MarkdownMessageView
import com.example.ui.components.MascotMood
import com.example.ui.components.copyTextToClipboard
import com.example.ui.components.expressiveSpringPress
import com.example.ui.components.toMascotMood
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.viewmodel.BuildMode
import com.example.viewmodel.DevPilotViewModel
import com.example.viewmodel.HubSubTab
import com.example.viewmodel.MainDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

private data class SlashCommandSuggestion(
    val command: String,
    val title: String,
    val subtitle: String,
    val isSkill: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: DevPilotViewModel,
    onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val liveExec by viewModel.liveExecution.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val attachedFiles by viewModel.attachedFiles.collectAsStateWithLifecycle()
    val buildMode by viewModel.buildMode.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var showModelSheet by remember { mutableStateOf(false) }
    var showConnectorsSheet by remember { mutableStateOf(false) }
    var showQuickImportRepoDialog by remember { mutableStateOf(false) }
    var quickImportUrl by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    val enabledProviders = remember(providers) {
        providers.filter { it.enabled && (!it.requiresApiKey || viewModel.container.secretVault.hasSecret(it.secretRef)) }
    }
    val poolSummary = remember(providers) {
        TokenPoolCalculator.computeUnifiedPool(providers) { prov ->
            viewModel.container.secretVault.hasSecret(prov.secretRef)
        }
    }
    val enabledSkillsCount = remember(skills) { skills.count { it.enabled } }
    val activeConnectorsCount = remember(mcpServers) { mcpServers.count { it.enabled } }

    // Live slash command suggestions when input starts with "/"
    val slashSuggestions = remember(inputText, skills) {
        if (!inputText.startsWith("/") || inputText.contains("\n")) {
            emptyList()
        } else {
            val query = inputText.substringBefore(" ").lowercase()
            val builtins = listOf(
                SlashCommandSuggestion("/game-studio ", "Claude Code Game Studio", "Build playable 60fps HTML5 games with particles, WebAudio SFX & touch controls", isSkill = true),
                SlashCommandSuggestion("/sandbox ", "Free Unlimited Sandbox / Python", "Run live HTML/JS/Python (Pyodide WASM) locally at zero cost", isSkill = true),
                SlashCommandSuggestion("/install ", "Install GitHub / HF / Skill", "Paste any GitHub, HuggingFace, or Claude Skill URL"),
                SlashCommandSuggestion("/video ", "Stickman Video Studio", "Generate script, Cartesia voiceover & MP4 video"),
                SlashCommandSuggestion("/reach ", "Agent-Reach Fetch", "Read any Webpage, YouTube transcript, Reddit or HF page"),
                SlashCommandSuggestion("/graph", "Graphify Code Map", "0-token structural knowledge graph of workspace files"),
                SlashCommandSuggestion("/probe", "Workspace Probe", "Zero-token Harness² audit of sandbox files"),
                SlashCommandSuggestion("/evolve", "Harness² Evolve", "Distill workspace learnings & upgrade skills"),
                SlashCommandSuggestion("/apk ", "Scaffold Android APK", "Generate a complete Kotlin/Compose project"),
                SlashCommandSuggestion("/pdf ", "Generate PDF Report", "Render a styled multi-page PDF locally"),
                SlashCommandSuggestion("/zip", "Export Sandbox ZIP", "Bundle active project files to share")
            )
            val skillCmds = skills.filter { it.enabled && it.slug.isNotBlank() }.map { s ->
                SlashCommandSuggestion(
                    command = "/${s.slug} ",
                    title = s.name,
                    subtitle = s.description.ifBlank { "Claude Skill" },
                    isSkill = true
                )
            }
            (builtins + skillCmds).filter {
                query == "/" || it.command.lowercase().startsWith(query) || it.title.lowercase().contains(query.removePrefix("/"))
            }.take(6)
        }
    }

    // Zero-permission Android Photo Picker for UI screenshots & design references
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val rawName = queryFileName(context, uri)
            val safeImageName = ensureImageExtension(context, uri, rawName)
            viewModel.attachDocument(uri, safeImageName)
        }
    }

    // Zero-permission Android Storage Access Framework document / APK / skill picker
    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryFileName(context, uri)
            viewModel.attachDocument(uri, name)
        }
    }

    LaunchedEffect(messages.size, liveExec.liveTraces.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Ultra-Clean Minimal Single-Row Header
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left: Side Panel Menu Icon + Clean Session Title
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onOpenDrawer,
                        modifier = Modifier.size(48.dp).testTag("open_drawer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = "Open side panel",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeSession?.title?.ifBlank { "DevPilot" } ?: "DevPilot",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (activeConnectorsCount > 0) {
                            Text(
                                text = "$activeConnectorsCount connector${if (activeConnectorsCount == 1) "" else "s"} active",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Right: Compact Model / 1-Pool Pill + Sandbox Icon + New Chat Icon
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Surface(
                        onClick = { showModelSheet = true },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.testTag("model_router_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (enabledProviders.isEmpty()) MaterialTheme.colorScheme.secondary
                                        else EmeraldSuccess
                                    )
                            )
                            Text(
                                text = when {
                                    enabledProviders.isEmpty() -> "Add Key"
                                    prefs.autoRoutingEnabled -> if (enabledProviders.size > 1) "1-Pool (${enabledProviders.size})" else "Auto"
                                    else -> prefs.manualModelId.take(12)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    IconButton(
                        onClick = { viewModel.selectTab(MainDestination.WORKSPACE) },
                        modifier = Modifier.size(44.dp).testTag("quick_sandbox_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Terminal,
                            contentDescription = "Open Sandbox",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { viewModel.createNewSession() },
                        modifier = Modifier.size(44.dp).testTag("new_session_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.EditNote,
                            contentDescription = stringResource(R.string.cd_new_session),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Expressive Build-Mode Switcher + Universal Repo/Skill Import Pill (available in EVERY chat)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BuildMode.entries.forEach { mode ->
                val isSelected = mode == buildMode
                val icon = when (mode) {
                    BuildMode.ANDROID_APP -> Icons.Filled.Android
                    BuildMode.WEB_APP -> Icons.Filled.Language
                    BuildMode.VIDEO_STUDIO -> Icons.Filled.MovieCreation
                    BuildMode.AGENT_RESEARCH -> Icons.Filled.Hub
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { viewModel.selectBuildMode(mode, openChat = false) },
                    shape = RoundedCornerShape(999.dp),
                    leadingIcon = {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = { Text(mode.shortLabel, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("chat_mode_chip_${mode.name.lowercase()}")
                )
            }
            AssistChip(
                onClick = { showQuickImportRepoDialog = true },
                shape = RoundedCornerShape(999.dp),
                leadingIcon = {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                },
                label = { Text("+ Repo / Skill", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("chat_import_repo_chip")
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        // Message Stream or Expressive Companion Empty State
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty() && !liveExec.isRunning) {
                CleanEditorialEmptyState(
                    mascotStyle = prefs.mascotStyle,
                    buildMode = buildMode,
                    enabledProviderCount = enabledProviders.size,
                    enabledSkillsCount = enabledSkillsCount,
                    activeConnectorsCount = activeConnectorsCount,
                    onPromptSelected = { viewModel.sendPrompt(it) },
                    onPickImage = {
                        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onAttachFile = { documentPicker.launch(arrayOf("*/*")) },
                    onImportRepo = { showQuickImportRepoDialog = true },
                    onOpenConnectors = {
                        viewModel.selectTab(MainDestination.HUB)
                        viewModel.selectHubTab(HubSubTab.MCP)
                    },
                    onConfigureProviders = {
                        viewModel.selectTab(MainDestination.HUB)
                        viewModel.selectHubTab(HubSubTab.PROVIDERS)
                    }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    itemsIndexed(messages, key = { _, msg -> msg.id }) { idx, msg ->
                        val precedingUserPrompt = remember(messages, idx) {
                            messages.take(idx).lastOrNull { it.role == "USER" }?.content
                        }
                        EditorialChatMessage(
                            message = msg,
                            buildMode = buildMode,
                            canRetry = !liveExec.isRunning && !precedingUserPrompt.isNullOrBlank(),
                            resolveFile = { rel -> viewModel.resolveSandboxFile(rel) },
                            resolvePreviewUrl = { rel -> viewModel.getPreviewUrlForArtifact(rel) },
                            onRetry = {
                                if (!precedingUserPrompt.isNullOrBlank()) {
                                    viewModel.sendPrompt(precedingUserPrompt)
                                }
                            },
                            onArtifactClick = { path, type -> viewModel.handleArtifactAction(path, type) },
                            onOpenInChrome = { url -> viewModel.openPreviewInExternalBrowser(url) },
                            onAutoFixError = { err ->
                                viewModel.sendPrompt("Fix this live preview runtime error in my generated app/game and update index.html:\n$err")
                            },
                            onBuildApkOneClick = { viewModel.buildApkOneClickFromChat() },
                            onUploadVideoToYouTube = { path -> viewModel.uploadVideoToYouTube(path) },
                            onShareFile = { path, mime -> viewModel.shareSandboxFile(path, mime) },
                            onOpenProviders = {
                                viewModel.selectTab(MainDestination.HUB)
                                viewModel.selectHubTab(HubSubTab.PROVIDERS)
                            }
                        )
                    }

                    if (liveExec.isRunning) {
                        item(key = "live_exec_card") {
                            CleanLiveProgressStrip(state = liveExec, mascotStyle = prefs.mascotStyle)
                        }
                    }
                }
            }
        }

        // Floating Minimal Pro Composer Capsule
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // Live Slash Command Autocomplete Popover
            AnimatedVisibility(
                visible = slashSuggestions.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        slashSuggestions.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { inputText = item.command }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (item.isSkill) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                ) {
                                    Text(
                                        text = item.command.trim(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = if (item.isSkill) MaterialTheme.colorScheme.onSecondaryContainer
                                        else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        item.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (idx < slashSuggestions.lastIndex) {
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }
                    }
                }
            }

            // Attached images (with real thumbnails) & file chips preview
            if (attachedFiles.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    attachedFiles.forEach { path ->
                        val fileName = path.substringAfterLast("/")
                        if (viewModel.isImageAttachment(path)) {
                            Box(modifier = Modifier.size(64.dp)) {
                                SandboxImageThumbnail(
                                    file = viewModel.resolveSandboxFile(path),
                                    size = 64.dp,
                                    contentDescription = "Attached UI image $fileName"
                                )
                                Surface(
                                    onClick = { viewModel.removeAttachment(path) },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(2.dp)
                                        .size(20.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Remove image",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            InputChip(
                                selected = true,
                                onClick = { viewModel.removeAttachment(path) },
                                label = {
                                    Text(
                                        fileName,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        if (fileName.endsWith(".apk", true)) Icons.Filled.Android else Icons.Outlined.AttachFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                trailingIcon = {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove attachment", modifier = Modifier.size(14.dp))
                                }
                            )
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(30.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    TextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                "Message DevPilot, type / for skills, or attach UI...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_prompt_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, end = 2.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            // Zero-permission Photo Picker for UI/UX screenshots & images
                            IconButton(
                                onClick = {
                                    imagePicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.size(40.dp).testTag("attach_image_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Image,
                                    contentDescription = "Attach UI screenshot or image",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }

                            // Zero-permission SAF Document Picker for APKs, ZIPs, Skill files, Code
                            IconButton(
                                onClick = { documentPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.size(40.dp).testTag("attach_file_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AttachFile,
                                    contentDescription = "Attach APK or file",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Quick Connectors & MCP Toggle Button (Claude-style)
                            Box(contentAlignment = Alignment.Center) {
                                IconButton(
                                    onClick = { showConnectorsSheet = true },
                                    modifier = Modifier.size(40.dp).testTag("chat_connectors_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Hub,
                                        contentDescription = "Connectors and MCP tools",
                                        tint = if (activeConnectorsCount > 0) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (activeConnectorsCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 6.dp, end = 6.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(EmeraldSuccess)
                                    )
                                }
                            }

                            // Subtle Crew / Single mode toggle
                            val isCrew = activeSession?.agentMode == AgentMode.MULTI_AGENT.name
                            Surface(
                                onClick = { viewModel.toggleSessionAgentMode() },
                                shape = RoundedCornerShape(999.dp),
                                color = if (isCrew) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.testTag("agent_mode_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isCrew) Icons.Filled.AutoAwesome else Icons.Outlined.Bolt,
                                        contentDescription = null,
                                        tint = if (isCrew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (isCrew) "Auto" else "Fast",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isCrew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Vibrant Ember Orange Send / Stop Button
                        FilledIconButton(
                            onClick = {
                                if (liveExec.isRunning) {
                                    viewModel.stopAgentRun()
                                } else if (inputText.isNotBlank() || attachedFiles.isNotEmpty()) {
                                    val toSend = inputText
                                    inputText = ""
                                    viewModel.sendPrompt(toSend)
                                }
                            },
                            enabled = liveExec.isRunning || inputText.isNotBlank() || attachedFiles.isNotEmpty(),
                            modifier = Modifier.size(42.dp).testTag("send_prompt_button"),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = if (liveExec.isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = if (liveExec.isRunning) Icons.Filled.Stop else Icons.Filled.ArrowUpward,
                                contentDescription = if (liveExec.isRunning) stringResource(R.string.cd_stop_agent) else stringResource(R.string.cd_send_message),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // Quick Connectors & MCP Toggle Sheet right inside Chat
    if (showConnectorsSheet) {
        ModalBottomSheet(onDismissRequest = { showConnectorsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Connectors & MCP", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Toggle live external apps & remote MCP servers for this chat.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (mcpServers.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("No connectors active yet", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Connect GitHub, Google Drive, Gmail, Calendar, Docs, Slack, Notion, Figma, Linear, Supabase, Vercel, Stripe, Zapier & any custom MCP server.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ConnectorCatalog.presets.take(6).forEach { preset ->
                                    AssistChip(
                                        onClick = {
                                            showConnectorsSheet = false
                                            viewModel.selectTab(MainDestination.HUB)
                                            viewModel.selectHubTab(HubSubTab.MCP)
                                        },
                                        label = { Text(preset.name, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    mcpServers.forEach { server ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(server.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        server.lastStatus,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Switch(
                                    checked = server.enabled,
                                    onCheckedChange = { viewModel.toggleMcpServerEnabled(server, it) }
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        showConnectorsSheet = false
                        viewModel.selectTab(MainDestination.HUB)
                        viewModel.selectHubTab(HubSubTab.MCP)
                    },
                    modifier = Modifier.fillMaxWidth().testTag("manage_all_connectors_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Browse All ${ConnectorCatalog.presets.size} Connectors & MCP")
                }
            }
        }
    }

    // Model Router & Unified Pool Sheet
    if (showModelSheet) {
        ModalBottomSheet(onDismissRequest = { showModelSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Model & 1-Pool Routing", style = MaterialTheme.typography.titleLarge)
                    if (poolSummary.connectedCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        ) {
                            Text(
                                text = "${TokenPoolCalculator.formatCompact(poolSummary.totalRemainingTokens)} left",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Unified 1-Pool Auto-Switch", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Combines all active keys as one seamless pool with instant failover.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.autoRoutingEnabled,
                        onCheckedChange = { viewModel.setAutoRouting(it) }
                    )
                }

                HorizontalDivider()

                if (enabledProviders.isEmpty()) {
                    Text(
                        "Connect any API provider (Anthropic, OpenAI, Gemini, OpenRouter, Groq, DeepSeek, FreeLLMAPI, or local Ollama).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            showModelSheet = false
                            viewModel.selectTab(MainDestination.HUB)
                            viewModel.selectHubTab(HubSubTab.PROVIDERS)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Open API Keys & Pool") }
                } else {
                    enabledProviders.forEach { prov ->
                        val models = prov.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        Text(prov.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            models.take(6).forEach { m ->
                                val isSelected = !prefs.autoRoutingEnabled && prefs.manualProviderId == prov.id && prefs.manualModelId == m
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        viewModel.setManualModel(prov.id, m)
                                        showModelSheet = false
                                    },
                                    label = { Text(m, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Universal GitHub / HuggingFace / Claude Skill Importer right from any Chat Box
    if (showQuickImportRepoDialog) {
        AlertDialog(
            onDismissRequest = { showQuickImportRepoDialog = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Import Repo or Skill into Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Paste any GitHub repo, HuggingFace model/space/dataset URL, or Claude Skill link. DevPilot installs it immediately for this chat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = quickImportUrl,
                        onValueChange = { quickImportUrl = it },
                        label = { Text("GitHub / HuggingFace / Skill URL") },
                        placeholder = { Text("https://github.com/... or https://huggingface.co/...") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (quickImportUrl.isNotBlank()) {
                            viewModel.installSkillOrMcpFromUrl(quickImportUrl.trim())
                            quickImportUrl = ""
                            showQuickImportRepoDialog = false
                        }
                    },
                    shape = RoundedCornerShape(999.dp)
                ) { Text("Install & Activate") }
            },
            dismissButton = {
                TextButton(onClick = { showQuickImportRepoDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CleanEditorialEmptyState(
    mascotStyle: MascotStyle,
    buildMode: BuildMode,
    enabledProviderCount: Int,
    enabledSkillsCount: Int,
    activeConnectorsCount: Int,
    onPromptSelected: (String) -> Unit,
    onPickImage: () -> Unit,
    onAttachFile: () -> Unit,
    onImportRepo: () -> Unit,
    onOpenConnectors: () -> Unit,
    onConfigureProviders: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(4.dp))
            ExpressiveMascotAvatar(
                mascot = mascotStyle,
                mood = buildMode.toMascotMood(),
                size = 88.dp,
                showScallopBackdrop = true
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = when (buildMode) {
                    BuildMode.ANDROID_APP -> "Build an Android App"
                    BuildMode.WEB_APP -> "Build a Web App or Game"
                    BuildMode.VIDEO_STUDIO -> "Stickman Video Studio"
                    BuildMode.AGENT_RESEARCH -> "Research, Skills & Repos"
                },
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "$enabledSkillsCount built-in skills · $activeConnectorsCount connectors · Free local sandbox",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }

        if (enabledProviderCount == 0) {
            item {
                Spacer(Modifier.height(4.dp))
                val keyInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = onConfigureProviders,
                    interactionSource = keyInteraction,
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .expressiveSpringPress(keyInteraction)
                        .testTag("quick_connect_provider_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            "Connect an API Key or Local Ollama",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(4.dp)) }

        val suggestions = when (buildMode) {
            BuildMode.ANDROID_APP -> listOf(
                Triple(
                    "Build a Material 3 Habit & Focus App",
                    "Live phone preview right in chat + 1-Click GitHub APK build",
                    "Build a beautiful Material 3 Expressive Habit & Focus Tracker mobile app with streaks, velvet plum theme, and interactive daily check-ins. Render a live phone-sized index.html preview and Android scaffold."
                ),
                Triple(
                    "Match a UI Screenshot's Theme & UX",
                    "Attach any app screenshot to replicate its exact Material 3 design",
                    "__PICK_IMAGE__"
                ),
                Triple(
                    "Import a GitHub / HuggingFace Repo or Skill",
                    "Pull any repo or Claude skill directly into your Android project",
                    "__IMPORT_REPO__"
                )
            )
            BuildMode.WEB_APP -> listOf(
                Triple(
                    "Game Studio: Playable Bubble Shooter",
                    "Built-in Claude Code Game Studio: 60fps Canvas, WebAudio SFX, combos & touch aiming",
                    "/game-studio Build a complete, colorful, playable HTML5 Canvas Bubble Shooter game in index.html with smooth touch aiming, particle pops, combo multipliers, WebAudio sound effects, level progression, and high score persistence."
                ),
                Triple(
                    "Design an Animated Login & Signup UI",
                    "Material 3 Expressive animated login page with Live Preview & Chrome open",
                    "Build a stunning, animated Material 3 Expressive Login & Signup UI page in index.html with smooth transitions, password visibility toggle, social login buttons, and form validation."
                ),
                Triple(
                    "Run Free Python Sandbox (Pyodide WASM)",
                    "Execute Python scripts & live charts in-browser with zero paid E2B server",
                    "/sandbox Build an interactive Python Code Runner & Data Visualizer in index.html using Pyodide WebAssembly so I can write and run Python code offline/free right inside the live preview."
                )
            )
            BuildMode.VIDEO_STUDIO -> listOf(
                Triple(
                    "Make a Viral Stickman Explainer Short",
                    "Auto script → Cartesia AI voiceover → On-device MP4 render → YouTube upload",
                    "Create a 20-second vertical Stickman Video Director explainer about '3 Python & AI Tricks That Save Hours'. Write the narration & stickman scenes JSON and render the MP4 video."
                ),
                Triple(
                    "Stickman Story: How Neural Networks Learn",
                    "Whiteboard stickman characters with expressive gestures & synchronized captions",
                    "Create a whiteboard-style Stickman Video Director short explaining 'How Neural Networks Learn in 3 Simple Steps' and render the MP4 video."
                ),
                Triple(
                    "Connect Google / YouTube & Cartesia Voice",
                    "Set Cartesia AI key & Google token in Settings for realistic voice + 1-tap upload",
                    "__OPEN_CONNECTORS__"
                )
            )
            BuildMode.AGENT_RESEARCH -> listOf(
                Triple(
                    "Import GitHub, HuggingFace or Claude Skill",
                    "Install any open-source repo, HF model/space, or Claude Skill in 1 tap",
                    "__IMPORT_REPO__"
                ),
                Triple(
                    "Connect GitHub, Google & Remote MCP",
                    "One-tap OAuth 2.1 browser login for Notion, Figma, Linear, Supabase & more",
                    "__OPEN_CONNECTORS__"
                ),
                Triple(
                    "Inspect an APK or Summarize a YouTube Video",
                    "Attach an .apk file or paste any YouTube/Web URL via Agent-Reach",
                    "__ATTACH_FILE__"
                )
            )
        }

        items(suggestions) { (title, subtitle, action) ->
            val cardInteraction = remember { MutableInteractionSource() }
            Surface(
                onClick = {
                    when (action) {
                        "__PICK_IMAGE__" -> onPickImage()
                        "__ATTACH_FILE__" -> onAttachFile()
                        "__IMPORT_REPO__" -> onImportRepo()
                        "__OPEN_CONNECTORS__" -> onOpenConnectors()
                        else -> onPromptSelected(action)
                    }
                },
                interactionSource = cardInteraction,
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .expressiveSpringPress(cardInteraction)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialChatMessage(
    message: ChatMessageEntity,
    buildMode: BuildMode,
    canRetry: Boolean,
    resolveFile: (String) -> File?,
    resolvePreviewUrl: (String) -> String?,
    onRetry: () -> Unit,
    onArtifactClick: (String, String) -> Unit,
    onOpenInChrome: (String) -> Unit,
    onAutoFixError: (String) -> Unit,
    onBuildApkOneClick: () -> Unit,
    onUploadVideoToYouTube: (String) -> Unit,
    onShareFile: (String, String) -> Unit,
    onOpenProviders: () -> Unit
) {
    val context = LocalContext.current
    val isUser = message.role == "USER"
    val traces = remember(message.toolTraceJson) { parseTraces(message.toolTraceJson) }
    val attachedImages = remember(message.attachedImagesCsv) {
        message.attachedImagesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }
    var tracesExpanded by remember { mutableStateOf(false) }
    var copiedMessage by remember { mutableStateOf(false) }

    LaunchedEffect(copiedMessage) {
        if (copiedMessage) {
            delay(1800)
            copiedMessage = false
        }
    }

    if (isUser) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp),
                modifier = Modifier.widthIn(max = 520.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (attachedImages.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            attachedImages.forEach { relPath ->
                                SandboxImageThumbnail(
                                    file = resolveFile(relPath),
                                    size = 112.dp,
                                    contentDescription = "UI reference image ${relPath.substringAfterLast("/")}"
                                )
                            }
                        }
                    }
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Minimal meta line
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
                Text(
                    text = if (message.routedModelId.isNotBlank()) "${message.routedProviderName} · ${message.routedModelId}" else "DevPilot",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Sleek collapsible ReAct tool trace pill
            if (traces.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { tracesExpanded = !tracesExpanded }
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Completed ${traces.size} action${if (traces.size == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Icon(
                                if (tracesExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = "Toggle details",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        AnimatedVisibility(
                            visible = tracesExpanded,
                            enter = expandVertically(spring()),
                            exit = shrinkVertically(spring())
                        ) {
                            Column(
                                modifier = Modifier.padding(top = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                traces.forEach { step ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                            .padding(8.dp)
                                    ) {
                                        Text(
                                            text = step.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (step.status == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                        )
                                        if (step.detail.isNotBlank()) {
                                            Text(
                                                text = step.detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pro Markdown + Code Blocks Renderer
            MarkdownMessageView(text = message.content)

            // One-tap shortcut to fix or add backup API keys when error guidance is shown
            if (message.content.contains("How to fix:") || message.content.contains("Hub → Providers") || message.content.contains("Settings → API")) {
                FilledTonalButton(
                    onClick = onOpenProviders,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open API Pool & Auto-Fix")
                }
            }

            // Live Interactive Preview Card right inside Chat (Web/Games, Phone-framed Android App, Stickman MP4)
            if (message.artifactPath.isNotBlank() && message.artifactType != ArtifactType.NONE.name) {
                val previewUrl = remember(message.id, message.artifactPath, message.artifactType) {
                    if (message.artifactType == ArtifactType.WEBSITE.name || message.artifactType == ArtifactType.ANDROID_PROJECT.name) {
                        resolvePreviewUrl(message.artifactPath)
                    } else null
                }
                val localArtifactFile = remember(message.id, message.artifactPath) {
                    resolveFile(message.artifactPath)
                }
                val isInlinePreviewable = previewUrl != null ||
                    message.artifactType == ArtifactType.VIDEO_MP4.name ||
                    message.artifactPath.endsWith(".mp4", ignoreCase = true)

                if (isInlinePreviewable) {
                    InlineArtifactPreviewCard(
                        artifactPath = message.artifactPath,
                        artifactType = message.artifactType,
                        previewUrl = previewUrl,
                        localFile = localArtifactFile,
                        isAndroidAppPreview = message.artifactType == ArtifactType.ANDROID_PROJECT.name || buildMode == BuildMode.ANDROID_APP,
                        onOpenInChrome = onOpenInChrome,
                        onOpenInSandbox = onArtifactClick,
                        onAutoFixError = onAutoFixError,
                        onBuildApkOneClick = onBuildApkOneClick,
                        onUploadVideoToYouTube = onUploadVideoToYouTube,
                        onShareFile = onShareFile
                    )
                } else {
                    val (btnLabel, icon) = when (message.artifactType) {
                        ArtifactType.WEBSITE.name -> "Preview Website" to Icons.Filled.Language
                        ArtifactType.PDF.name -> "Open / Share PDF" to Icons.Filled.PictureAsPdf
                        ArtifactType.ANDROID_PROJECT.name -> "Inspect Android Project" to Icons.Filled.Android
                        ArtifactType.ZIP.name -> "Share Project ZIP" to Icons.Filled.FolderZip
                        ArtifactType.GITHUB_WORKFLOW.name -> "Open GitHub Actions" to Icons.Filled.RocketLaunch
                        ArtifactType.VIDEO_MP4.name -> "Share Video MP4" to Icons.Filled.MovieCreation
                        else -> "Open Artifact" to Icons.Filled.Description
                    }
                    OutlinedButton(
                        onClick = { onArtifactClick(message.artifactPath, message.artifactType) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(btnLabel, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // Minimalist Pro Message Action Strip (Copy + Regenerate)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = {
                        copyTextToClipboard(context, "DevPilot Response", message.content)
                        copiedMessage = true
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                ) {
                    Icon(
                        imageVector = if (copiedMessage) Icons.Filled.Check else Icons.Outlined.ContentCopy,
                        contentDescription = "Copy response",
                        tint = if (copiedMessage) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (copiedMessage) "Copied" else "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (copiedMessage) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (canRetry) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Regenerate response",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanLiveProgressStrip(
    state: LiveExecutionState,
    mascotStyle: MascotStyle
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ExpressiveMascotAvatar(
                    mascot = mascotStyle,
                    mood = MascotMood.THINKING,
                    size = 50.dp,
                    showScallopBackdrop = true
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        state.statusLine.ifBlank { "${mascotStyle.label} is thinking & building..." },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (state.routedModelLabel.isNotBlank()) {
                        Text(
                            state.routedModelLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            state.liveTraces.takeLast(3).forEach { t ->
                Text(
                    "• ${t.title}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SandboxImageThumbnail(
    file: File?,
    size: Dp,
    contentDescription: String
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = file?.absolutePath) {
        value = withContext(Dispatchers.IO) {
            if (file == null || !file.exists()) return@withContext null
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 480) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.size(size)
    ) {
        val img = bitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    Icons.Outlined.Image,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

private fun ensureImageExtension(context: Context, uri: Uri, rawName: String): String {
    val lower = rawName.lowercase()
    if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp")) {
        return rawName
    }
    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
    val ext = when {
        mime.contains("png") -> ".png"
        mime.contains("webp") -> ".webp"
        else -> ".jpg"
    }
    return "${rawName.substringBeforeLast(".")}$ext"
}

private fun queryFileName(context: Context, uri: Uri): String {
    var name = ""
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = cursor.getString(idx).orEmpty()
            }
        }
    }
    return name.ifBlank { uri.lastPathSegment?.substringAfterLast("/") ?: "file_${System.currentTimeMillis()}" }
}

private fun parseTraces(json: String): List<AgentStepTrace> {
    if (json.isBlank() || json == "[]") return emptyList()
    return runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    AgentStepTrace(
                        agentRole = o.optString("agentRole", "Agent"),
                        title = o.optString("title", "Step"),
                        detail = o.optString("detail", ""),
                        status = o.optString("status", "DONE"),
                        modelUsed = o.optString("modelUsed", "")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}
