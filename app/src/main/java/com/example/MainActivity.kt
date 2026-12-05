package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.integrations.IntegrationActionResult
import com.example.engine.llm.TokenPoolCalculator
import com.example.ui.components.ExpressiveMascotAvatar
import com.example.ui.components.MascotMood
import com.example.ui.screens.*
import com.example.ui.theme.DevPilotTheme
import com.example.ui.theme.EmeraldSuccess
import com.example.viewmodel.DevPilotViewModel
import com.example.viewmodel.HubSubTab
import com.example.viewmodel.MainDestination
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: DevPilotViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent?.data?.let { viewModel.handleOAuthCallbackUri(it) }
        setContent {
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            DevPilotTheme(themePreference = prefs.themePreference) {
                DevPilotAppRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { viewModel.handleOAuthCallbackUri(it) }
    }
}

@Composable
private fun DevPilotAppRoot(viewModel: DevPilotViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val isVaultLocked by viewModel.isVaultLocked.collectAsStateWithLifecycle()
    val lockVersion by viewModel.lockSettingsVersion.collectAsStateWithLifecycle()
    val liveExec by viewModel.liveExecution.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    // One-shot snackbars
    LaunchedEffect(Unit) {
        viewModel.snackbar.collect { msg ->
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    // One-shot FileProvider share sheets (PDF / ZIP / Logs / Config)
    LaunchedEffect(Unit) {
        viewModel.shareFile.collect { event ->
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = event.mimeType
                putExtra(Intent.EXTRA_STREAM, event.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                context.startActivity(Intent.createChooser(shareIntent, event.title))
            }
        }
    }

    // One-shot external URL opens (e.g., GitHub Actions APK download page)
    LaunchedEffect(Unit) {
        viewModel.openExternalUrl.collect { url ->
            if (url.startsWith("https://") || url.startsWith("http://")) {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        }
    }

    // Native Android Workspace Intent fallback (Gmail / Calendar / Docs)
    fun launchFallbackIntent(action: IntegrationActionResult) {
        when (action.fallbackIntentType) {
            "GMAIL" -> {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                    putExtra(Intent.EXTRA_SUBJECT, action.fallbackSubject)
                    putExtra(Intent.EXTRA_TEXT, action.fallbackBody)
                }
                runCatching { context.startActivity(Intent.createChooser(intent, "Send Email")) }
            }
            "CALENDAR" -> {
                val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
                    putExtra(CalendarContract.Events.TITLE, action.fallbackSubject)
                    putExtra(CalendarContract.Events.DESCRIPTION, action.fallbackBody)
                }
                runCatching { context.startActivity(intent) }
            }
            "DOCS" -> {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, action.fallbackSubject)
                    putExtra(Intent.EXTRA_TEXT, "${action.fallbackSubject}\n\n${action.fallbackBody}")
                }
                runCatching { context.startActivity(Intent.createChooser(intent, "Create / Share Document")) }
            }
        }
    }

    LaunchedEffect(liveExec.pendingWorkspaceIntent) {
        liveExec.pendingWorkspaceIntent?.let {
            launchFallbackIntent(it)
            viewModel.container.orchestrator.clearPendingIntent()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.pendingWorkspaceIntentManual.collect { action ->
            launchFallbackIntent(action)
        }
    }

    if (isVaultLocked) {
        val bioEnabled = remember(lockVersion) { viewModel.container.secretVault.isBiometricEnabled() }
        VaultLockScreen(
            biometricEnabled = bioEnabled,
            onVerifyPin = { viewModel.unlockWithPin(it) },
            onBiometricUnlocked = { viewModel.unlockBiometricSuccess() }
        )
        return
    }

    // Back press closes side drawer first, returns from Sandbox/Settings to Chat, or Chat to Launchpad
    BackHandler(enabled = drawerState.isOpen || selectedTab != MainDestination.LAUNCHPAD) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else if (selectedTab == MainDestination.CHAT) {
            viewModel.selectTab(MainDestination.LAUNCHPAD)
        } else {
            viewModel.selectTab(MainDestination.CHAT)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val usePermanentDrawer = maxWidth >= 840.dp

        if (usePermanentDrawer) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(
                        modifier = Modifier.width(304.dp),
                        drawerContainerColor = MaterialTheme.colorScheme.surface
                    ) {
                        DevPilotSidePanelContent(
                            viewModel = viewModel,
                            selectedTab = selectedTab,
                            onCloseDrawer = {}
                        )
                    }
                }
            ) {
                MainContentScaffold(
                    selectedTab = selectedTab,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    onOpenDrawer = {}
                )
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = true,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier.width(304.dp),
                        drawerContainerColor = MaterialTheme.colorScheme.surface
                    ) {
                        DevPilotSidePanelContent(
                            viewModel = viewModel,
                            selectedTab = selectedTab,
                            onCloseDrawer = { scope.launch { drawerState.close() } }
                        )
                    }
                }
            ) {
                MainContentScaffold(
                    selectedTab = selectedTab,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    onOpenDrawer = { scope.launch { drawerState.open() } }
                )
            }
        }
    }
}

@Composable
private fun MainContentScaffold(
    selectedTab: MainDestination,
    viewModel: DevPilotViewModel,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets.statusBars
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                MainDestination.LAUNCHPAD -> LaunchpadScreen(
                    viewModel = viewModel,
                    onOpenDrawer = onOpenDrawer,
                    onSelectMode = { mode -> viewModel.selectBuildMode(mode, openChat = true) }
                )
                MainDestination.CHAT -> ChatScreen(
                    viewModel = viewModel,
                    onOpenDrawer = onOpenDrawer
                )
                MainDestination.WORKSPACE -> WorkspaceScreen(
                    viewModel = viewModel,
                    onOpenDrawer = onOpenDrawer,
                    modifier = Modifier.navigationBarsPadding().imePadding()
                )
                MainDestination.MONITOR -> HubScreen(
                    viewModel = viewModel,
                    onOpenDrawer = onOpenDrawer,
                    onNavigateBack = { viewModel.selectTab(MainDestination.CHAT) },
                    modifier = Modifier.navigationBarsPadding().imePadding()
                )
                MainDestination.HUB -> HubScreen(
                    viewModel = viewModel,
                    onOpenDrawer = onOpenDrawer,
                    onNavigateBack = { viewModel.selectTab(MainDestination.CHAT) },
                    modifier = Modifier.navigationBarsPadding().imePadding()
                )
            }
        }
    }
}

/**
 * Claude-inspired minimalist Side Panel:
 * - Brand + New Chat button
 * - Primary Workspace switcher (Chat & Sandbox)
 * - Scrollable Recent Chats list
 * - Unified Token Pool mini status pill
 * - Pinned Settings footer button (opens API & Pool, Connectors, Skills, Monitor, Deploy, Security)
 */
@Composable
private fun DevPilotSidePanelContent(
    viewModel: DevPilotViewModel,
    selectedTab: MainDestination,
    onCloseDrawer: () -> Unit
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val wsUi by viewModel.workspaceUi.collectAsStateWithLifecycle()

    val poolSummary = remember(providers) {
        TokenPoolCalculator.computeUnifiedPool(providers) { prov ->
            viewModel.container.secretVault.hasSecret(prov.secretRef)
        }
    }
    val activeConnectors = remember(mcpServers) { mcpServers.count { it.enabled } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Expressive Brand Header with Animated Companion Mascot + New Chat Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ExpressiveMascotAvatar(
                    mascot = prefs.mascotStyle,
                    mood = MascotMood.GREETING,
                    size = 44.dp,
                    showScallopBackdrop = true
                )
                Column {
                    Text(
                        text = "DevPilot",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold)
                    )
                    Text(
                        text = "${prefs.mascotStyle.label} · Autonomous Agent",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FilledTonalIconButton(
                onClick = {
                    viewModel.createNewSession()
                    viewModel.selectTab(MainDestination.CHAT)
                    onCloseDrawer()
                },
                modifier = Modifier.size(44.dp).testTag("drawer_new_chat_button")
            ) {
                Icon(Icons.Rounded.EditNote, contentDescription = "New Chat")
            }
        }

        Spacer(Modifier.height(14.dp))

        // Primary Destinations: Home (Modes), Chat & Free Local Sandbox
        NavigationDrawerItem(
            selected = selectedTab == MainDestination.LAUNCHPAD,
            onClick = {
                viewModel.selectTab(MainDestination.LAUNCHPAD)
                onCloseDrawer()
            },
            icon = {
                Icon(Icons.Rounded.Home, contentDescription = null)
            },
            label = { Text("Home · Modes", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) },
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.testTag("drawer_nav_home")
        )

        Spacer(Modifier.height(4.dp))

        NavigationDrawerItem(
            selected = selectedTab == MainDestination.CHAT,
            onClick = {
                viewModel.selectTab(MainDestination.CHAT)
                onCloseDrawer()
            },
            icon = {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
            },
            label = { Text("Chat", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) },
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.testTag("drawer_nav_chat")
        )

        Spacer(Modifier.height(4.dp))

        NavigationDrawerItem(
            selected = selectedTab == MainDestination.WORKSPACE,
            onClick = {
                viewModel.selectTab(MainDestination.WORKSPACE)
                onCloseDrawer()
            },
            icon = {
                Icon(Icons.Rounded.Terminal, contentDescription = null)
            },
            label = { Text("Local Sandbox", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) },
            badge = {
                if (wsUi.files.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            "${wsUi.files.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            },
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.testTag("drawer_nav_sandbox")
        )

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Spacer(Modifier.height(10.dp))

        // Recent Chats Header
        Text(
            text = "RECENT CHATS",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )

        // Scrollable Recent Sessions List
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(sessions, key = { it.id }) { sess ->
                val isSelected = selectedTab == MainDestination.CHAT && sess.id == activeSession?.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            else androidx.compose.ui.graphics.Color.Transparent
                        )
                        .clickable {
                            viewModel.selectSession(sess.id)
                            viewModel.selectTab(MainDestination.CHAT)
                            onCloseDrawer()
                        }
                        .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChatBubble,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = sess.title.ifBlank { "New Chat" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (sessions.size > 1) {
                        IconButton(
                            onClick = { viewModel.deleteSession(sess.id) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete chat",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Live 1-Pool Token Status Pill (Pure Tonal M3 Expressive)
        Surface(
            onClick = {
                viewModel.selectTab(MainDestination.HUB)
                viewModel.selectHubTab(HubSubTab.PROVIDERS)
                onCloseDrawer()
            },
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().testTag("drawer_pool_pill")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (poolSummary.connectedCount > 0) EmeraldSuccess else MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = if (poolSummary.connectedCount > 0) {
                            "${TokenPoolCalculator.formatCompact(poolSummary.totalRemainingTokens)} left · ${poolSummary.connectedCount} key${if (poolSummary.connectedCount == 1) "" else "s"}"
                        } else {
                            "Connect an API Key"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (activeConnectors > 0) {
                    Text(
                        text = "$activeConnectors MCP",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Pinned Settings Pill Card
        Surface(
            onClick = {
                viewModel.selectTab(MainDestination.HUB)
                onCloseDrawer()
            },
            shape = RoundedCornerShape(24.dp),
            color = if (selectedTab == MainDestination.HUB || selectedTab == MainDestination.MONITOR) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            },
            modifier = Modifier.fillMaxWidth().testTag("drawer_settings_button")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Settings",
                        tint = if (selectedTab == MainDestination.HUB) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
                    )
                    Column {
                        Text(
                            text = "Settings & Mascot",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "API Pool · Connectors · Skills · Theme",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
