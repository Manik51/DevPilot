package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.*
import com.example.viewmodel.DevPilotViewModel
import com.example.viewmodel.WorkspaceSubTab

import androidx.compose.material.icons.rounded.Menu
import com.example.viewmodel.MainDestination

@Composable
fun WorkspaceScreen(
    viewModel: DevPilotViewModel,
    onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val subTab by viewModel.workspaceTab.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val wsUi by viewModel.workspaceUi.collectAsStateWithLifecycle()

    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showQuickPdfDialog by remember { mutableStateOf(false) }
    var showQuickApkDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Workspace Header + Segmented Sub-Tabs
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.size(44.dp).testTag("workspace_open_drawer_button")
                        ) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Open side panel")
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                activeProject?.name ?: "Sandbox Workspace",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "Isolated Sandbox • ${wsUi.files.size} items",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = { showQuickPdfDialog = true }) {
                            Icon(Icons.Outlined.PictureAsPdf, contentDescription = "Generate quick PDF")
                        }
                        IconButton(onClick = { showQuickApkDialog = true }) {
                            Icon(Icons.Outlined.Android, contentDescription = "Scaffold Android APK")
                        }
                        IconButton(onClick = { viewModel.exportActiveWorkspaceZip() }) {
                            Icon(Icons.Outlined.FolderZip, contentDescription = "Export workspace ZIP")
                        }
                        IconButton(onClick = { showNewProjectDialog = true }) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New workspace project")
                        }
                    }
                }

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    WorkspaceSubTab.entries.forEachIndexed { idx, tab ->
                        SegmentedButton(
                            selected = subTab == tab,
                            onClick = { viewModel.selectWorkspaceTab(tab) },
                            shape = SegmentedButtonDefaults.itemShape(idx, WorkspaceSubTab.entries.size),
                            modifier = Modifier.testTag("workspace_tab_${tab.name.lowercase()}")
                        ) {
                            Text(tab.label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (subTab) {
                WorkspaceSubTab.BROWSER -> EmbeddedAgentBrowser(viewModel)
                WorkspaceSubTab.TERMINAL -> SandboxedTerminalPane(viewModel)
                WorkspaceSubTab.FILES -> WorkspaceFilesPane(viewModel)
            }
        }
    }

    // High-Risk Terminal Command Confirmation Dialog
    wsUi.pendingApprovalCommand?.let { riskyCmd ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissPendingApproval() },
            icon = { Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
            title = { Text("Confirm Sandbox Command") },
            text = {
                Text("This command matched a high-risk pattern inside your workspace sandbox:\n\n$riskyCmd\n\nApprove execution?")
            },
            confirmButton = {
                Button(onClick = { viewModel.runTerminalCommand(riskyCmd, approved = true) }) {
                    Text("Run Command")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingApproval() }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showNewProjectDialog) {
        var name by remember { mutableStateOf("") }
        var template by remember { mutableStateOf("WEB") }
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            title = { Text("Workspace Projects") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (projects.size > 1) {
                        Text("Switch Workspace:", style = MaterialTheme.typography.labelMedium)
                        projects.forEach { p ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        viewModel.selectWorkspaceProject(p.id)
                                        showNewProjectDialog = false
                                    }
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(p.name, style = MaterialTheme.typography.bodyMedium)
                                Text(p.templateType, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        HorizontalDivider()
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("New Workspace Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("WEB", "ANDROID_APK", "PDF_DOC").forEach { t ->
                            FilterChip(selected = template == t, onClick = { template = t }, label = { Text(t) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) viewModel.createWorkspaceProject(name, template)
                    showNewProjectDialog = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewProjectDialog = false }) { Text("Close") } }
        )
    }

    if (showQuickPdfDialog) {
        var title by remember { mutableStateOf("Technical Summary") }
        var body by remember { mutableStateOf("# Overview\nGenerated natively on Android by DevPilot.\n\n- Zero cloud server\n- Local sandbox storage") }
        AlertDialog(
            onDismissRequest = { showQuickPdfDialog = false },
            title = { Text("Native PDF Generator") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Document Title") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Markdown / Content") }, minLines = 4, maxLines = 6)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.quickGeneratePdf(title, body)
                    showQuickPdfDialog = false
                }) { Text("Build & Share PDF") }
            },
            dismissButton = { TextButton(onClick = { showQuickPdfDialog = false }) { Text("Cancel") } }
        )
    }

    if (showQuickApkDialog) {
        var appName by remember { mutableStateOf("DevPilot Starter") }
        var pkg by remember { mutableStateOf("com.devpilot.starter") }
        AlertDialog(
            onDismissRequest = { showQuickApkDialog = false },
            title = { Text("Scaffold Android APK Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Creates a complete Kotlin + Compose Gradle project and .github/workflows/android-apk.yml inside this workspace.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(value = appName, onValueChange = { appName = it }, label = { Text("App Name") }, singleLine = true)
                    OutlinedTextField(value = pkg, onValueChange = { pkg = it }, label = { Text("Package Name") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.quickScaffoldAndroidApk(appName, pkg)
                    showQuickApkDialog = false
                }) { Text("Scaffold") }
            },
            dismissButton = { TextButton(onClick = { showQuickApkDialog = false }) { Text("Cancel") } }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EmbeddedAgentBrowser(viewModel: DevPilotViewModel) {
    val wsUi by viewModel.workspaceUi.collectAsStateWithLifecycle()
    var urlInput by remember(wsUi.browserUrl) { mutableStateOf(wsUi.browserUrl) }
    var jsSnippet by remember { mutableStateOf("document.title + ' | Links: ' + document.links.length") }
    var showJsConsole by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Address & Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = { webViewRef?.goBack() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_browser_back))
            }
            IconButton(onClick = { webViewRef?.goForward() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.cd_browser_forward))
            }
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                singleLine = true,
                placeholder = { Text("https://... or preview local site", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                modifier = Modifier.weight(1f).testTag("browser_url_input")
            )
            IconButton(
                onClick = { viewModel.openUrlInBrowser(urlInput) },
                modifier = Modifier.size(44.dp).testTag("browser_go_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_browser_reload))
            }
        }

        // Browser Action Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssistChip(
                onClick = { viewModel.previewWorkspaceHtml("index.html") },
                label = { Text("Preview index.html") },
                leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
            AssistChip(
                onClick = {
                    webViewRef?.evaluateJavascript(
                        "(function(){return document.body ? document.body.innerText.slice(0,2500) : '';})()"
                    ) { result ->
                        val cleaned = result.orEmpty().trim('"').replace("\\n", "\n")
                        viewModel.sendBrowserContextToChat(urlInput, cleaned)
                    }
                },
                label = { Text("Send Page to Agent") },
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = showJsConsole,
                onClick = { showJsConsole = !showJsConsole },
                label = { Text("JS Sandbox (${wsUi.browserConsoleLogs.size})") },
                leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
        }

        Spacer(Modifier.height(6.dp))

        // Embedded WebView
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = true
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val scheme = request?.url?.scheme?.lowercase()
                                return scheme != "http" && scheme != "https" && scheme != "file"
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                if (cm != null) {
                                    viewModel.appendBrowserConsoleLog("[${cm.messageLevel()}] ${cm.message()}")
                                }
                                return true
                            }
                        }
                        loadDataWithBaseURL(
                            "https://devpilot.local/",
                            DEFAULT_BROWSER_WELCOME_HTML,
                            "text/html",
                            "UTF-8",
                            null
                        )
                        webViewRef = this
                    }
                },
                update = { wv ->
                    val overrideHtml = wsUi.browserHtmlOverride
                    if (overrideHtml != null) {
                        val tagKey = "${wsUi.browserBaseUrl}:${overrideHtml.hashCode()}"
                        if (wv.tag != tagKey) {
                            wv.tag = tagKey
                            wv.loadDataWithBaseURL(wsUi.browserBaseUrl, overrideHtml, "text/html", "UTF-8", null)
                        }
                    } else if (wsUi.browserUrl != "about:blank" && wv.url != wsUi.browserUrl) {
                        wv.tag = null
                        wv.loadUrl(wsUi.browserUrl)
                    }
                }
            )
        }

        // Collapsible JS Execution Sandbox & Console
        if (showJsConsole) {
            Surface(
                color = TerminalBgDark,
                modifier = Modifier.fillMaxWidth().height(190.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = jsSnippet,
                            onValueChange = { jsSnippet = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelSmall.copy(color = Color.White),
                            placeholder = { Text("Run JS in WebView sandbox...", color = Color.Gray) },
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            webViewRef?.evaluateJavascript(jsSnippet) { out ->
                                viewModel.appendBrowserConsoleLog("> $jsSnippet\n<= ${out ?: "undefined"}")
                            }
                        }) { Text("Run JS") }
                    }
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(wsUi.browserConsoleLogs) { line ->
                            Text(
                                line,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = TerminalInkCyan,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SandboxedTerminalPane(viewModel: DevPilotViewModel) {
    val wsUi by viewModel.workspaceUi.collectAsStateWithLifecycle()
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    var cmdInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Quick Commands Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("ls -la", "pwd", "find . -maxdepth 3", "uname -a", "wc -l * 2>/dev/null || true").forEach { quick ->
                AssistChip(
                    onClick = { viewModel.runTerminalCommand(quick) },
                    label = { Text(quick, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        // Terminal Output Console
        Surface(
            color = TerminalBgDark,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, DarkOutline),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(
                        "devpilot@sandbox:~/${project?.directoryName ?: "workspace"}$ # Confined Android shell sandbox",
                        style = MaterialTheme.typography.labelSmall,
                        color = TerminalInkCyan
                    )
                }
                items(wsUi.terminalHistory) { entry ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "$ ${entry.command}  [exit ${entry.exitCode} · ${entry.durationMs}ms]",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (entry.exitCode == 0) TerminalInkGreen else TerminalInkRed
                        )
                        if (entry.stdout.isNotBlank()) {
                            Text(
                                entry.stdout.trimEnd(),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp
                                ),
                                color = Color(0xFFE2E8F0)
                            )
                        }
                        if (entry.stderr.isNotBlank()) {
                            Text(
                                entry.stderr.trimEnd(),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp
                                ),
                                color = TerminalInkAmber
                            )
                        }
                    }
                }
            }
        }

        // Command Input Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = cmdInput,
                onValueChange = { cmdInput = it },
                placeholder = { Text("Enter shell command (e.g. ls -la, cat index.html)") },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("terminal_command_input")
            )
            FilledIconButton(
                onClick = {
                    if (cmdInput.isNotBlank()) {
                        viewModel.runTerminalCommand(cmdInput)
                        cmdInput = ""
                    }
                },
                modifier = Modifier.size(50.dp).testTag("terminal_run_button")
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.cd_run_command))
            }
        }
    }
}

@Composable
private fun WorkspaceFilesPane(viewModel: DevPilotViewModel) {
    val wsUi by viewModel.workspaceUi.collectAsStateWithLifecycle()
    var showCreateFile by remember { mutableStateOf(false) }

    if (wsUi.selectedFilePath.isNotBlank()) {
        BackHandler { viewModel.closeSelectedFile() }
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (wsUi.selectedFilePath.isBlank()) "Sandbox Files (${wsUi.files.size})" else wsUi.selectedFilePath,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (wsUi.selectedFilePath.isNotBlank()) {
                    if (wsUi.selectedFilePath.endsWith(".html", ignoreCase = true)) {
                        FilledTonalButton(onClick = { viewModel.previewWorkspaceHtml(wsUi.selectedFilePath) }) {
                            Text("Preview")
                        }
                    }
                    Button(onClick = { viewModel.saveSelectedFile() }) { Text("Save") }
                    IconButton(onClick = { viewModel.selectWorkspaceTab(WorkspaceSubTab.FILES); viewModel.updateFileEditorText(""); viewModel.refreshWorkspaceFiles() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                } else {
                    FilledTonalButton(onClick = { showCreateFile = true }) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New File")
                    }
                }
            }
        }

        if (wsUi.selectedFilePath.isNotBlank()) {
            OutlinedTextField(
                value = wsUi.selectedFileContent,
                onValueChange = { viewModel.updateFileEditorText(it) },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { viewModel.closeSelectedFile() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Back to File List")
                }
                TextButton(onClick = {
                    val mime = if (wsUi.selectedFilePath.endsWith(".pdf")) "application/pdf" else "text/plain"
                    viewModel.shareWorkspaceFile(wsUi.selectedFilePath, mime, "Share ${wsUi.selectedFilePath}")
                }) {
                    Text("Share File")
                }
            }
        } else if (wsUi.files.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Workspace is empty", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Ask the Agent in Chat to create a website, PDF, or Android APK project, or tap New File above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                items(wsUi.files, key = { it.relativePath }) { item ->
                    OutlinedCard(
                        onClick = {
                            if (!item.isDirectory) {
                                if (item.relativePath.endsWith(".pdf")) {
                                    viewModel.shareWorkspaceFile(item.relativePath, "application/pdf", "Share PDF")
                                } else {
                                    viewModel.openFile(item.relativePath)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = when {
                                    item.isDirectory -> Icons.Filled.Folder
                                    item.relativePath.endsWith(".pdf") -> Icons.Filled.PictureAsPdf
                                    item.relativePath.endsWith(".html") -> Icons.Filled.Language
                                    item.relativePath.endsWith(".kt") -> Icons.Filled.Android
                                    else -> Icons.Outlined.Description
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.relativePath, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!item.isDirectory) {
                                    Text("${item.sizeBytes} bytes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (!item.isDirectory && item.relativePath.endsWith(".html")) {
                                IconButton(onClick = { viewModel.previewWorkspaceHtml(item.relativePath) }) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Preview HTML")
                                }
                            }
                            IconButton(onClick = { viewModel.deleteWorkspaceFile(item.relativePath) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete file")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateFile) {
        var path by remember { mutableStateOf("index.html") }
        AlertDialog(
            onDismissRequest = { showCreateFile = false },
            title = { Text("Create Sandbox File") },
            text = {
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("Relative path (e.g. index.html, src/app.js)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (path.isNotBlank()) viewModel.createNewFile(path, "")
                    showCreateFile = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateFile = false }) { Text("Cancel") } }
        )
    }
}

private const val DEFAULT_BROWSER_WELCOME_HTML = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<style>
  body { font-family: -apple-system, sans-serif; background: #0C0E14; color: #F4F5F8; padding: 28px 20px; margin: 0; }
  .card { background: #141720; border: 1px solid #222736; border-radius: 18px; padding: 22px; }
  .badge { display: inline-block; background: #341A10; color: #FF6A2B; font-size: 11px; font-weight: 700; padding: 5px 11px; border-radius: 99px; letter-spacing: 0.5px; }
  h1 { font-size: 22px; margin: 14px 0 8px; }
  p { color: #98A0B3; font-size: 14px; line-height: 1.55; }
</style>
</head>
<body>
  <div class="card">
    <span class="badge">DEVPILOT LIVE SANDBOX</span>
    <h1>Instant App & Web Sandbox</h1>
    <p>Ask DevPilot to build any website or interactive tool, then tap <b>Preview index.html</b> to run it live right here — with full HTML, CSS, JavaScript console, and safe sandboxed files.</p>
  </div>
</body>
</html>
"""
