package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.*
import com.example.engine.agent.LiveExecutionState
import com.example.engine.integrations.GitHubRepoSummary
import com.example.engine.integrations.GitHubWorkflowRunSummary
import com.example.engine.integrations.IntegrationActionResult
import com.example.engine.sandbox.TerminalResult
import com.example.engine.sandbox.WorkspaceFileItem
import com.example.security.SecretVault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class MainDestination(val label: String) {
    LAUNCHPAD("Home"),
    CHAT("Chat"),
    WORKSPACE("Workspace"),
    MONITOR("Monitor"),
    HUB("Hub")
}

enum class BuildMode(val label: String, val shortLabel: String) {
    ANDROID_APP("Android App", "Android"),
    WEB_APP("Web App & Games", "Web / Game"),
    VIDEO_STUDIO("Stickman Video Studio", "Video"),
    AGENT_RESEARCH("Research & Repos", "Research")
}

enum class WorkspaceSubTab(val label: String) {
    BROWSER("Browser"),
    TERMINAL("Terminal"),
    FILES("Files")
}

enum class HubSubTab(val label: String) {
    PROVIDERS("API & Pool"),
    MCP("Connectors"),
    SKILLS("Skills"),
    MONITOR("Monitor"),
    DEPLOY("Deploy"),
    SECURITY("Security")
}

data class ShareFileEvent(
    val uri: Uri,
    val mimeType: String,
    val title: String
)

data class WorkspaceUiState(
    val files: List<WorkspaceFileItem> = emptyList(),
    val selectedFilePath: String = "",
    val selectedFileContent: String = "",
    val terminalHistory: List<TerminalResult> = emptyList(),
    val pendingApprovalCommand: String? = null,
    val browserUrl: String = "about:blank",
    val browserHtmlOverride: String? = null,
    val browserBaseUrl: String = "https://devpilot.local/",
    val browserConsoleLogs: List<String> = emptyList(),
    val browserPageTitle: String = "DevPilot Sandbox"
)

@OptIn(ExperimentalCoroutinesApi::class)
class DevPilotViewModel(application: Application) : AndroidViewModel(application) {

    val container = AppContainer(application)
    private val repo = container.repository
    private val sandbox = container.workspaceSandbox
    private val terminal = container.terminalSandbox
    private val llmClient = container.llmClient
    private val mcpClient = container.mcpClient
    private val integrations = container.integrations

    // Navigation & Build Mode state (starts on M3 Expressive Launchpad asking what to build)
    private val _selectedTab = MutableStateFlow(MainDestination.LAUNCHPAD)
    val selectedTab: StateFlow<MainDestination> = _selectedTab.asStateFlow()

    private val _buildMode = MutableStateFlow(BuildMode.ANDROID_APP)
    val buildMode: StateFlow<BuildMode> = _buildMode.asStateFlow()

    private val _workspaceTab = MutableStateFlow(WorkspaceSubTab.BROWSER)
    val workspaceTab: StateFlow<WorkspaceSubTab> = _workspaceTab.asStateFlow()

    private val _hubTab = MutableStateFlow(HubSubTab.PROVIDERS)
    val hubTab: StateFlow<HubSubTab> = _hubTab.asStateFlow()

    // Security / Vault Lock state
    private val _isVaultLocked = MutableStateFlow(container.secretVault.isLockEnabled())
    val isVaultLocked: StateFlow<Boolean> = _isVaultLocked.asStateFlow()

    private val _lockSettingsVersion = MutableStateFlow(0)
    val lockSettingsVersion: StateFlow<Int> = _lockSettingsVersion.asStateFlow()

    // Core reactive data flows
    val preferences: StateFlow<AppPreferences> = repo.prefs.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences())

    val providers: StateFlow<List<ApiProviderEntity>> = repo.providersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val routingRules: StateFlow<List<ModelRoutingRuleEntity>> = repo.routingRulesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessions: StateFlow<List<ChatSessionEntity>> = repo.sessionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val skills: StateFlow<List<AgentSkillEntity>> = repo.skillsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mcpServers: StateFlow<List<McpServerEntity>> = repo.mcpServersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val projects: StateFlow<List<WorkspaceProjectEntity>> = repo.projectsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val workflowRuns: StateFlow<List<WorkflowRunEntity>> = repo.workflowRunsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pipelineRuns: StateFlow<List<PipelineRunEntity>> = repo.pipelineRunsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditLogs: StateFlow<List<AuditLogEntity>> = repo.auditLogsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val harnessLessons: StateFlow<List<HarnessLessonEntity>> = repo.harnessLessonsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val liveExecution: StateFlow<LiveExecutionState> = container.orchestrator.liveState

    val activeSession: StateFlow<ChatSessionEntity?> = combine(sessions, preferences) { list, p ->
        list.firstOrNull { it.id == p.activeSessionId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeProject: StateFlow<WorkspaceProjectEntity?> = combine(projects, preferences) { list, p ->
        list.firstOrNull { it.id == p.activeProjectId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val messages: StateFlow<List<ChatMessageEntity>> = activeSession
        .flatMapLatest { sess ->
            if (sess == null) flowOf(emptyList()) else repo.observeMessages(sess.id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Workspace interactive UI state
    private val _workspaceUi = MutableStateFlow(WorkspaceUiState())
    val workspaceUi: StateFlow<WorkspaceUiState> = _workspaceUi.asStateFlow()

    // Pending chat file / APK attachments (sandbox-relative paths)
    private val _attachedFiles = MutableStateFlow<List<String>>(emptyList())
    val attachedFiles: StateFlow<List<String>> = _attachedFiles.asStateFlow()

    // External integrations transient results
    private val _githubRepos = MutableStateFlow<List<GitHubRepoSummary>>(emptyList())
    val githubRepos: StateFlow<List<GitHubRepoSummary>> = _githubRepos.asStateFlow()

    private val _githubRuns = MutableStateFlow<List<GitHubWorkflowRunSummary>>(emptyList())
    val githubRuns: StateFlow<List<GitHubWorkflowRunSummary>> = _githubRuns.asStateFlow()

    private val _busyStatus = MutableStateFlow<String?>(null)
    val busyStatus: StateFlow<String?> = _busyStatus.asStateFlow()

    // One-shot UI events
    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbar: SharedFlow<String> = _snackbar.asSharedFlow()

    private val _shareFile = MutableSharedFlow<ShareFileEvent>(extraBufferCapacity = 4)
    val shareFile: SharedFlow<ShareFileEvent> = _shareFile.asSharedFlow()

    private val _openExternalUrl = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val openExternalUrl: SharedFlow<String> = _openExternalUrl.asSharedFlow()

    private var activeAgentJob: Job? = null

    init {
        viewModelScope.launch {
            repo.ensureSeeded()
            repo.log(LogLevel.INFO, AgentRole.GENERAL, "System", "DevPilot local runtime initialized")
            refreshWorkspaceFiles()
        }
    }

    // --- Navigation ---

    fun selectTab(tab: MainDestination) {
        _selectedTab.value = tab
        if (tab == MainDestination.WORKSPACE) refreshWorkspaceFiles()
    }

    fun selectBuildMode(mode: BuildMode, openChat: Boolean = true) {
        _buildMode.value = mode
        if (openChat) {
            _selectedTab.value = MainDestination.CHAT
        }
    }

    fun selectWorkspaceTab(tab: WorkspaceSubTab) {
        _workspaceTab.value = tab
        if (tab == WorkspaceSubTab.FILES) refreshWorkspaceFiles()
    }

    fun selectHubTab(tab: HubSubTab) {
        _hubTab.value = tab
    }

    // --- Vault Lock ---

    fun unlockWithPin(pin: String): Boolean {
        val ok = container.secretVault.verifyPin(pin)
        if (ok) _isVaultLocked.value = false
        return ok
    }

    fun unlockBiometricSuccess() {
        _isVaultLocked.value = false
    }

    fun setPinLock(pin: String) {
        container.secretVault.setPin(pin)
        _lockSettingsVersion.value++
        emitToast("Local PIN Vault Lock enabled")
    }

    fun disableVaultLock() {
        container.secretVault.clearPin()
        _isVaultLocked.value = false
        _lockSettingsVersion.value++
        emitToast("Local Vault Lock disabled")
    }

    fun setBiometricEnabled(enabled: Boolean) {
        container.secretVault.setBiometricEnabled(enabled)
        _lockSettingsVersion.value++
    }

    fun lockNow() {
        if (container.secretVault.isLockEnabled()) {
            _isVaultLocked.value = true
        }
    }

    // --- Agent Chat & Orchestration ---

    fun sendPrompt(prompt: String) {
        val trimmed = prompt.trim()
        if ((trimmed.isEmpty() && _attachedFiles.value.isEmpty()) || liveExecution.value.isRunning) return

        val attachments = _attachedFiles.value
        _attachedFiles.value = emptyList()
        val hasImage = attachments.any { sandbox.isImagePath(it) }
        val effectivePrompt = trimmed.ifBlank {
            if (hasImage) {
                "Analyze this UI/UX reference image in detail — extract its color palette, theme, typography, spacing, and layout structure, then design a matching app or website."
            } else {
                "Inspect the attached file(s) and summarize their structure and capabilities."
            }
        }

        activeAgentJob = viewModelScope.launch {
            val proj = activeProject.value ?: WorkspaceProjectEntity(
                id = "default_workspace",
                name = "My Mobile Workspace",
                templateType = "GENERAL",
                directoryName = "default_workspace"
            )
            val sess = activeSession.value ?: repo.createSession("DevPilot Session", proj.id)
            container.orchestrator.runPrompt(
                session = sess,
                project = proj,
                userPrompt = effectivePrompt,
                attachedWorkspacePaths = attachments,
                buildModeHint = _buildMode.value.name
            )
            refreshWorkspaceFiles()
        }
    }

    fun attachDocument(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            _busyStatus.value = "Importing $displayName into sandbox..."
            val res = sandbox.importDocumentUri(dir, uri, displayName)
            _busyStatus.value = null
            if (res.isSuccess) {
                val relPath = res.getOrThrow()
                _attachedFiles.update { (it + relPath).distinct() }
                refreshWorkspaceFiles()
                emitToast("Attached ${relPath.substringAfterLast("/")}")
            } else {
                emitToast("Attach failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun removeAttachment(relativePath: String) {
        _attachedFiles.update { it.filterNot { p -> p == relativePath } }
    }

    fun isImageAttachment(relativePath: String): Boolean = sandbox.isImagePath(relativePath)

    fun resolveSandboxFile(relativePath: String): File? {
        val dir = activeProject.value?.directoryName ?: "default_workspace"
        return runCatching { sandbox.resolveSafeFile(dir, relativePath) }.getOrNull()
    }

    fun stopAgentRun() {
        activeAgentJob?.cancel()
        activeAgentJob = null
        emitToast("Stopped active agent run")
    }

    fun createNewSession(mode: AgentMode = AgentMode.MULTI_AGENT) {
        viewModelScope.launch {
            val projId = activeProject.value?.id ?: "default_workspace"
            repo.createSession("New Session", projId, mode)
            emitToast("Created new chat session")
        }
    }

    fun selectSession(sessionId: String) {
        viewModelScope.launch { repo.prefs.setActiveSession(sessionId) }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            repo.deleteSession(sessionId)
            val remaining = sessions.value.filter { it.id != sessionId }
            if (remaining.isEmpty()) {
                repo.createSession("DevPilot Session", activeProject.value?.id ?: "default_workspace")
            } else {
                repo.prefs.setActiveSession(remaining.first().id)
            }
        }
    }

    fun toggleSessionAgentMode() {
        viewModelScope.launch {
            val current = activeSession.value ?: return@launch
            val next = if (current.agentMode == AgentMode.MULTI_AGENT.name) {
                AgentMode.SINGLE.name
            } else {
                AgentMode.MULTI_AGENT.name
            }
            repo.updateSession(current.copy(agentMode = next))
        }
    }

    fun setAutoRouting(enabled: Boolean) {
        viewModelScope.launch { repo.prefs.setAutoRouting(enabled) }
    }

    fun setManualModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            repo.prefs.setManualModel(providerId, modelId)
            repo.prefs.setAutoRouting(false)
            emitToast("Switched to manual model: $modelId")
        }
    }

    fun setThemePreference(theme: ThemePreference) {
        viewModelScope.launch { repo.prefs.setThemePreference(theme) }
    }

    fun setMascotStyle(mascot: MascotStyle) {
        viewModelScope.launch {
            repo.prefs.setMascotStyle(mascot)
            emitToast("Switched companion to ${mascot.label}")
        }
    }

    fun setAutonomousTerminal(enabled: Boolean) {
        viewModelScope.launch { repo.prefs.setAutonomousTerminal(enabled) }
    }

    // --- Workspace Sandbox, Browser, Terminal, Artifacts ---

    fun refreshWorkspaceFiles() {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val list = sandbox.listFiles(dir)
            _workspaceUi.update { it.copy(files = list) }
        }
    }

    fun createWorkspaceProject(name: String, templateType: String) {
        viewModelScope.launch {
            val id = "proj_${UUID.randomUUID().toString().take(8)}"
            val dir = name.lowercase().replace(Regex("[^a-z0-9]"), "_").take(24).ifBlank { id }
            val proj = WorkspaceProjectEntity(
                id = id,
                name = name.trim().ifBlank { "New Project" },
                templateType = templateType,
                directoryName = dir
            )
            repo.saveProject(proj)
            repo.prefs.setActiveProject(proj.id)
            sandbox.getWorkspaceRoot(dir)
            refreshWorkspaceFiles()
            emitToast("Switched to workspace: ${proj.name}")
        }
    }

    fun selectWorkspaceProject(projectId: String) {
        viewModelScope.launch {
            repo.prefs.setActiveProject(projectId)
            _workspaceUi.update { it.copy(selectedFilePath = "", selectedFileContent = "") }
            refreshWorkspaceFiles()
        }
    }

    fun openFile(relativePath: String) {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val res = sandbox.readFile(dir, relativePath)
            if (res.isSuccess) {
                _workspaceUi.update {
                    it.copy(selectedFilePath = relativePath, selectedFileContent = res.getOrThrow())
                }
            } else {
                emitToast("Cannot open file: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun closeSelectedFile() {
        _workspaceUi.update { it.copy(selectedFilePath = "", selectedFileContent = "") }
    }

    fun updateFileEditorText(newText: String) {
        _workspaceUi.update { it.copy(selectedFileContent = newText) }
    }

    fun saveSelectedFile() {
        viewModelScope.launch {
            val path = _workspaceUi.value.selectedFilePath
            if (path.isBlank()) return@launch
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val res = sandbox.writeFile(dir, path, _workspaceUi.value.selectedFileContent)
            if (res.isSuccess) {
                refreshWorkspaceFiles()
                emitToast("Saved $path")
            } else {
                emitToast("Save failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun createNewFile(relativePath: String, initialContent: String = "") {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val res = sandbox.writeFile(dir, relativePath, initialContent)
            if (res.isSuccess) {
                refreshWorkspaceFiles()
                openFile(relativePath)
                emitToast("Created $relativePath")
            } else {
                emitToast("Create failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun deleteWorkspaceFile(relativePath: String) {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            sandbox.deleteFile(dir, relativePath)
            if (_workspaceUi.value.selectedFilePath == relativePath) {
                _workspaceUi.update { it.copy(selectedFilePath = "", selectedFileContent = "") }
            }
            refreshWorkspaceFiles()
            emitToast("Deleted $relativePath")
        }
    }

    fun runTerminalCommand(command: String, approved: Boolean = false) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val result = terminal.execute(
                projectDirName = dir,
                command = trimmed,
                approvedByUser = approved || preferences.value.autonomousTerminalEnabled
            )
            if (result.requiresApproval) {
                _workspaceUi.update { it.copy(pendingApprovalCommand = trimmed) }
            } else {
                _workspaceUi.update {
                    it.copy(
                        terminalHistory = (it.terminalHistory + result).takeLast(60),
                        pendingApprovalCommand = null
                    )
                }
                repo.log(
                    LogLevel.TERMINAL,
                    AgentRole.CODER,
                    "Terminal",
                    "$ $trimmed (exit ${result.exitCode})",
                    (result.stdout + "\n" + result.stderr).take(300)
                )
                refreshWorkspaceFiles()
            }
        }
    }

    fun dismissPendingApproval() {
        _workspaceUi.update { it.copy(pendingApprovalCommand = null) }
    }

    fun openUrlInBrowser(url: String) {
        val normalized = when {
            url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file://") -> url
            else -> "https://$url"
        }
        _workspaceUi.update { it.copy(browserUrl = normalized, browserHtmlOverride = null) }
        _selectedTab.value = MainDestination.WORKSPACE
        _workspaceTab.value = WorkspaceSubTab.BROWSER
    }

    fun previewWorkspaceHtml(relativePath: String = "index.html") {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val html = sandbox.readFile(dir, relativePath).getOrNull()
            if (html != null) {
                val file = sandbox.resolveSafeFile(dir, relativePath)
                val parentDir = file.parentFile ?: sandbox.getWorkspaceRoot(dir)
                _workspaceUi.update {
                    it.copy(
                        browserUrl = "file://${file.absolutePath}",
                        browserHtmlOverride = html,
                        browserBaseUrl = "file://${parentDir.absolutePath}/",
                        browserPageTitle = relativePath
                    )
                }
                _selectedTab.value = MainDestination.WORKSPACE
                _workspaceTab.value = WorkspaceSubTab.BROWSER
            } else {
                emitToast("No $relativePath found in active workspace")
            }
        }
    }

    fun appendBrowserConsoleLog(line: String) {
        _workspaceUi.update {
            it.copy(browserConsoleLogs = (it.browserConsoleLogs + line).takeLast(80))
        }
    }

    fun clearBrowserConsole() {
        _workspaceUi.update { it.copy(browserConsoleLogs = emptyList()) }
    }

    fun sendBrowserContextToChat(url: String, extractedText: String) {
        _selectedTab.value = MainDestination.CHAT
        val snippet = extractedText.take(1200)
        sendPrompt("Analyze this webpage from the built-in browser ($url):\n\n$snippet")
    }

    fun handleArtifactAction(artifactPath: String, artifactTypeStr: String) {
        val type = runCatching { ArtifactType.valueOf(artifactTypeStr) }.getOrDefault(ArtifactType.NONE)
        when (type) {
            ArtifactType.WEBSITE -> previewWorkspaceHtml(artifactPath.ifBlank { "index.html" })
            ArtifactType.PDF -> shareWorkspaceFile(artifactPath, "application/pdf", "Share PDF")
            ArtifactType.ZIP -> {
                val f = File(artifactPath)
                if (f.exists()) shareRawFile(f, "application/zip", "Share Project ZIP")
                else exportActiveWorkspaceZip()
            }
            ArtifactType.ANDROID_PROJECT -> {
                _selectedTab.value = MainDestination.WORKSPACE
                _workspaceTab.value = WorkspaceSubTab.FILES
                refreshWorkspaceFiles()
            }
            ArtifactType.GITHUB_WORKFLOW -> {
                if (artifactPath.startsWith("http")) {
                    _openExternalUrl.tryEmit(artifactPath)
                } else {
                    _selectedTab.value = MainDestination.HUB
                    _hubTab.value = HubSubTab.DEPLOY
                }
            }
            ArtifactType.VIDEO_MP4 -> shareWorkspaceFile(artifactPath, "video/mp4", "Share Stickman MP4")
            ArtifactType.NONE -> Unit
        }
    }

    fun getPreviewUrlForArtifact(relativePath: String): String? {
        val dir = activeProject.value?.directoryName ?: "default_workspace"
        val clean = relativePath.trim().ifBlank { "index.html" }
        val root = sandbox.getWorkspaceRoot(dir)
        val candidate = runCatching { sandbox.resolveSafeFile(dir, clean) }.getOrNull()
        val resolvedRel = when {
            candidate != null && candidate.exists() && !candidate.isDirectory &&
                (clean.endsWith(".html", true) || clean.endsWith(".htm", true)) -> clean
            File(root, "index.html").exists() -> "index.html"
            else -> return null
        }
        return runCatching { container.localPreviewServer.buildPreviewUrl(root, resolvedRel) }.getOrNull()
    }

    fun openPreviewInExternalBrowser(url: String) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            _openExternalUrl.tryEmit(url)
        }
    }

    fun shareSandboxFile(relativePath: String, mimeType: String) {
        shareWorkspaceFile(relativePath, mimeType, "Share ${relativePath.substringAfterLast("/")}")
    }

    /**
     * 1-Click Zero-Config GitHub Auto-APK:
     * Auto-detects GitHub username, auto-creates repo if needed, scaffolds Android APK project if absent,
     * pushes all workspace files + GitHub Actions workflow, triggers APK build, and reports right in Chat.
     */
    fun buildApkOneClickFromChat() {
        viewModelScope.launch {
            val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
            if (pat.isBlank()) {
                emitToast("Connect GitHub in Settings -> Connectors (or Deploy) to build APKs in 1 tap")
                _selectedTab.value = MainDestination.HUB
                _hubTab.value = HubSubTab.DEPLOY
                return@launch
            }
            val proj = activeProject.value ?: return@launch
            val sess = activeSession.value
            _busyStatus.value = "Preparing 1-Click Auto-APK build on GitHub..."

            // Ensure an Android Gradle + workflow scaffold exists (wraps active HTML app cleanly if needed)
            val existingFiles = sandbox.collectTextFiles(proj.directoryName)
            if (!existingFiles.containsKey(".github/workflows/android-apk.yml")) {
                val safePkg = "com.devpilot." + proj.name.lowercase().replace(Regex("[^a-z0-9]"), "").take(14).ifBlank { "app" }
                sandbox.scaffoldAndroidApkProject(proj.directoryName, proj.name, safePkg)
            }

            val p = preferences.value
            val repoNameToUse = p.githubRepo.ifBlank {
                "devpilot-" + proj.name.lowercase().replace(Regex("[^a-z0-9]"), "-").trim('-').take(20).ifBlank { "app" }
            }
            val ensured = integrations.ensureOrCreateGitHubRepo(pat, repoNameToUse)
            if (ensured.isFailure) {
                _busyStatus.value = null
                val msg = ensured.exceptionOrNull()?.message ?: "GitHub repo auto-setup failed"
                emitToast(msg)
                return@launch
            }
            val ghRepo = ensured.getOrThrow()
            repo.prefs.setGitHubSettings(ghRepo.owner, ghRepo.name, ghRepo.defaultBranch)

            _busyStatus.value = "Pushing project to ${ghRepo.fullName} & starting APK build..."
            val allFiles = sandbox.collectTextFiles(proj.directoryName)
            val pushRes = integrations.pushFilesToGitHub(
                pat = pat,
                owner = ghRepo.owner,
                repo = ghRepo.name,
                branch = ghRepo.defaultBranch,
                files = allFiles,
                commitMessage = "1-Click DevPilot APK Build (${proj.name})"
            )
            if (pushRes.isFailure) {
                _busyStatus.value = null
                emitToast(pushRes.exceptionOrNull()?.message ?: "Push failed")
                return@launch
            }

            val wf = integrations.triggerGitHubWorkflow(pat, ghRepo.owner, ghRepo.name, "android-apk.yml", ghRepo.defaultBranch)
            val actionsUrl = "https://github.com/${ghRepo.owner}/${ghRepo.name}/actions"
            val summary = "Pushed ${allFiles.size} files to ${ghRepo.fullName}" +
                if (wf.isSuccess) " and triggered Android APK build!" else " (check Actions tab)."

            repo.upsertPipelineRun(
                PipelineRunEntity(
                    id = "pipe_${UUID.randomUUID().toString().take(8)}",
                    pipelineName = "1-Click Android APK",
                    type = "GITHUB_APK",
                    target = ghRepo.fullName,
                    status = "RUNNING",
                    externalUrl = actionsUrl,
                    summary = summary
                )
            )
            repo.log(LogLevel.DEPLOY, AgentRole.DEVOPS, "AutoAPK", summary)
            if (sess != null) {
                repo.addMessage(
                    ChatMessageEntity(
                        sessionId = sess.id,
                        role = "ASSISTANT",
                        content = "### 1-Click APK Build Started\n$summary\n\nGitHub Actions is compiling your signed debug APK now (~2 mins). Tap **Open GitHub Actions** below or use **Settings -> Deploy -> Download Latest APK** once the build finishes.",
                        routedProviderName = "DevPilot Auto-APK",
                        routedModelId = ghRepo.fullName,
                        artifactPath = actionsUrl,
                        artifactType = ArtifactType.GITHUB_WORKFLOW.name
                    )
                )
            }
            _busyStatus.value = null
            emitToast(summary)
            refreshGitHubWorkflowRuns()
        }
    }

    fun downloadBuiltApkFromGitHub() {
        viewModelScope.launch {
            val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
            val p = preferences.value
            if (pat.isBlank() || p.githubOwner.isBlank() || p.githubRepo.isBlank()) {
                emitToast("Run 1-Click Build APK or save GitHub repo first.")
                return@launch
            }
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            _busyStatus.value = "Downloading latest APK from ${p.githubOwner}/${p.githubRepo}..."
            val destApk = File(sandbox.getWorkspaceRoot(dir), "exports/${p.githubRepo}-latest.apk")
            val res = integrations.downloadLatestApkArtifact(pat, p.githubOwner, p.githubRepo, destApk)
            _busyStatus.value = null
            if (res.isSuccess) {
                val apkFile = res.getOrThrow()
                refreshWorkspaceFiles()
                shareRawFile(apkFile, "application/vnd.android.package-archive", "Install / Share ${apkFile.name}")
                emitToast("Downloaded ${apkFile.name} (${apkFile.length() / 1024} KB)")
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "APK not ready yet")
            }
        }
    }

    fun uploadVideoToYouTube(relativePath: String) {
        viewModelScope.launch {
            val token = repo.vault.getSecret(SecretVault.REF_GOOGLE_TOKEN)
            if (token.isBlank()) {
                emitToast("Add your Google OAuth token in Settings -> Deploy (Google Workspace) for 0-token YouTube upload")
                _selectedTab.value = MainDestination.HUB
                _hubTab.value = HubSubTab.DEPLOY
                return@launch
            }
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val mp4File = runCatching { sandbox.resolveSafeFile(dir, relativePath) }.getOrNull()
            if (mp4File == null || !mp4File.exists()) {
                emitToast("Video file not found: $relativePath")
                return@launch
            }
            _busyStatus.value = "Uploading ${mp4File.name} to YouTube (0 LLM tokens)..."
            val title = mp4File.nameWithoutExtension.replace('_', ' ').replaceFirstChar { it.uppercase() }
            val res = integrations.uploadVideoToYouTube(
                googleOAuthToken = token,
                mp4File = mp4File,
                title = title,
                description = "Created with DevPilot Stickman Video Studio on Android.",
                privacyStatus = "unlisted"
            )
            _busyStatus.value = null
            if (res.isSuccess) {
                val outcome = res.getOrThrow()
                repo.log(LogLevel.DEPLOY, AgentRole.DEVOPS, "YouTubeUpload", outcome.summary)
                emitToast(outcome.summary)
                if (outcome.externalUrl.startsWith("https://")) {
                    _openExternalUrl.tryEmit(outcome.externalUrl)
                }
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "YouTube upload failed")
            }
        }
    }

    fun updateProviderCustomQuota(provider: ApiProviderEntity, quotaTokens: Long, resetWindow: String) {
        viewModelScope.launch {
            val cleanQuota = quotaTokens.coerceAtLeast(0L)
            val remaining = if (cleanQuota == 0L) -1L else (cleanQuota - provider.tokensUsedTotal).coerceAtLeast(0L)
            repo.saveProvider(
                provider.copy(
                    rateLimitTokensTotal = cleanQuota,
                    rateLimitTokensRemaining = remaining,
                    rateLimitResetText = resetWindow.trim().ifBlank { provider.rateLimitResetText },
                    quotaTierNote = "Custom quota (${com.example.engine.llm.TokenPoolCalculator.formatCompact(cleanQuota)})"
                ),
                null
            )
            emitToast("Updated ${provider.name} pool to ${com.example.engine.llm.TokenPoolCalculator.formatCompact(cleanQuota)}")
        }
    }

    fun saveCartesiaApiKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isBlank()) {
            emitToast("Enter a valid Cartesia AI API key")
            return
        }
        repo.vault.putSecret(com.example.engine.video.CartesiaTtsClient.SECRET_REF_CARTESIA, trimmed)
        emitToast("Cartesia AI voiceover key saved securely")
    }

    fun hasCartesiaApiKey(): Boolean =
        repo.vault.hasSecret(com.example.engine.video.CartesiaTtsClient.SECRET_REF_CARTESIA)

    fun startMcpOAuthBrowserLogin(preset: com.example.engine.mcp.ConnectorPreset, customEndpointUrl: String = "") {
        viewModelScope.launch {
            val endpoint = customEndpointUrl.trim().ifBlank { preset.defaultEndpointUrl }
            _busyStatus.value = "Starting OAuth 2.1 browser login for ${preset.name}..."
            val res = container.mcpOAuthManager.prepareBrowserLogin(
                connectorId = preset.id,
                connectorName = preset.name,
                mcpEndpointUrl = endpoint
            )
            _busyStatus.value = null
            if (res.isSuccess) {
                val launch = res.getOrThrow()
                _openExternalUrl.tryEmit(launch.authorizationUrl)
                emitToast("Complete ${preset.name} sign-in in your browser — DevPilot will auto-connect on return!")
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "Browser OAuth not exposed by this endpoint — use token below")
            }
        }
    }

    fun handleOAuthCallbackUri(uri: Uri) {
        if (uri.scheme != "devpilot" || uri.host != "oauth") return
        viewModelScope.launch {
            _busyStatus.value = "Finishing OAuth sign-in..."
            val res = container.mcpOAuthManager.completeCallback(uri)
            _busyStatus.value = null
            if (res.isSuccess) {
                val exchanged = res.getOrThrow()
                val preset = com.example.engine.mcp.ConnectorCatalog.presets.firstOrNull { it.id == exchanged.connectorId }
                if (preset != null) {
                    connectPresetConnector(preset, exchanged.accessToken, exchanged.mcpEndpointUrl)
                } else {
                    saveMcpServer(
                        id = exchanged.connectorId,
                        name = exchanged.connectorName,
                        endpointUrl = exchanged.mcpEndpointUrl,
                        authHeaderName = "Authorization",
                        authToken = exchanged.accessToken,
                        enabled = true
                    )
                }
                emitToast("${exchanged.connectorName} logged in via OAuth 2.1!")
            } else {
                emitToast("OAuth login failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        container.localPreviewServer.stop()
    }

    fun shareWorkspaceFile(relativePath: String, mimeType: String, title: String) {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            runCatching {
                val file = sandbox.resolveSafeFile(dir, relativePath)
                require(file.exists()) { "File does not exist" }
                shareRawFile(file, mimeType, title)
            }.onFailure {
                emitToast("Could not share file: ${it.message}")
            }
        }
    }

    private fun shareRawFile(file: File, mimeType: String, title: String) {
        val uri = sandbox.getShareableUri(file)
        _shareFile.tryEmit(ShareFileEvent(uri, mimeType, title))
    }

    fun exportActiveWorkspaceZip() {
        viewModelScope.launch {
            val proj = activeProject.value ?: return@launch
            val res = sandbox.exportProjectZip(proj.directoryName, proj.name)
            if (res.isSuccess) {
                val zip = res.getOrThrow()
                shareRawFile(zip, "application/zip", "Export ${proj.name} ZIP")
                emitToast("Packaged ${zip.name}")
            } else {
                emitToast("ZIP export failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun quickGeneratePdf(title: String, body: String) {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val res = sandbox.generatePdf(dir, title, title, body)
            if (res.isSuccess) {
                refreshWorkspaceFiles()
                shareRawFile(res.getOrThrow(), "application/pdf", "Share PDF")
                emitToast("Generated ${res.getOrThrow().name}")
            } else {
                emitToast("PDF failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun quickScaffoldAndroidApk(appName: String, packageName: String) {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val res = sandbox.scaffoldAndroidApkProject(dir, appName, packageName)
            if (res.isSuccess) {
                refreshWorkspaceFiles()
                emitToast("Scaffolded Android APK project (${res.getOrThrow().size} files)")
            } else {
                emitToast("Scaffold failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    // --- Providers & Auto-Routing ---

    fun saveProvider(
        id: String,
        name: String,
        protocol: ProviderProtocol,
        baseUrl: String,
        apiKey: String?,
        defaultModel: String,
        availableModelsCsv: String,
        capabilitiesCsv: String,
        enabled: Boolean,
        priority: Int,
        requiresApiKey: Boolean,
        autoTestAfterSave: Boolean = true
    ) {
        viewModelScope.launch {
            val cleanId = id.ifBlank { "custom_${UUID.randomUUID().toString().take(6)}" }
            val existing = repo.getProvider(cleanId)
            val preset = com.example.engine.llm.ProviderCatalog.findPreset(cleanId)
            val resolvedBaseUrl = baseUrl.trim().ifBlank { preset?.defaultBaseUrl ?: existing?.baseUrl.orEmpty() }
            val resolvedModel = defaultModel.trim().ifBlank { preset?.defaultModel ?: existing?.defaultModel ?: "gpt-4o-mini" }

            val entity = ApiProviderEntity(
                id = cleanId,
                name = name.trim().ifBlank { preset?.name ?: "Custom Provider" },
                protocol = protocol.name,
                baseUrl = resolvedBaseUrl,
                secretRef = "provider_$cleanId",
                defaultModel = resolvedModel,
                availableModelsCsv = availableModelsCsv.trim().ifBlank {
                    existing?.availableModelsCsv?.ifBlank { resolvedModel } ?: resolvedModel
                },
                capabilitiesCsv = capabilitiesCsv.trim().ifBlank {
                    preset?.capabilitiesCsv ?: existing?.capabilitiesCsv ?: "CODING,REASONING,QUICK_CHAT"
                },
                enabled = enabled,
                priority = priority,
                requiresApiKey = requiresApiKey,
                lastStatus = existing?.lastStatus ?: "Saved",
                lastCheckedAt = existing?.lastCheckedAt ?: 0L,
                tokensUsedTotal = existing?.tokensUsedTotal ?: 0L,
                promptTokensTotal = existing?.promptTokensTotal ?: 0L,
                completionTokensTotal = existing?.completionTokensTotal ?: 0L,
                requestsCount = existing?.requestsCount ?: 0,
                rateLimitTokensTotal = existing?.rateLimitTokensTotal?.takeIf { it > 0L }
                    ?: preset?.defaultDailyTokenQuota ?: if (requiresApiKey) 100_000L else 0L,
                rateLimitTokensRemaining = existing?.rateLimitTokensRemaining?.takeIf { it >= 0L }
                    ?: preset?.defaultDailyTokenQuota?.takeIf { it > 0L } ?: if (requiresApiKey) 100_000L else -1L,
                rateLimitResetText = existing?.rateLimitResetText?.ifBlank { preset?.defaultResetWindow.orEmpty() }
                    ?: preset?.defaultResetWindow.orEmpty(),
                quotaTierNote = existing?.quotaTierNote?.ifBlank { preset?.quotaTierNote.orEmpty() }
                    ?: preset?.quotaTierNote.orEmpty()
            )
            repo.saveProvider(entity, apiKey)
            repo.log(LogLevel.MODEL, AgentRole.GENERAL, "Providers", "Saved ${entity.name}")
            if (autoTestAfterSave && (apiKey?.isNotBlank() == true || !requiresApiKey)) {
                testProviderConnection(entity)
            } else {
                emitToast("Saved ${entity.name}")
            }
        }
    }

    fun toggleProviderEnabled(provider: ApiProviderEntity, enabled: Boolean) {
        viewModelScope.launch {
            repo.saveProvider(provider.copy(enabled = enabled), null)
        }
    }

    fun deleteProvider(provider: ApiProviderEntity) {
        viewModelScope.launch {
            repo.deleteProvider(provider)
            emitToast("Deleted ${provider.name}")
        }
    }

    fun resetProviderTokenStats(provider: ApiProviderEntity) {
        viewModelScope.launch {
            val snap = com.example.engine.llm.TokenPoolCalculator.resolveProviderQuota(provider)
            repo.saveProvider(
                provider.copy(
                    tokensUsedTotal = 0L,
                    promptTokensTotal = 0L,
                    completionTokensTotal = 0L,
                    requestsCount = 0,
                    rateLimitTokensTotal = snap.quotaLimit,
                    rateLimitTokensRemaining = if (snap.isUnlimitedLocal) -1L else snap.quotaLimit
                ),
                null
            )
            emitToast("Reset token pool for ${provider.name}")
        }
    }

    fun testProviderConnection(provider: ApiProviderEntity) {
        viewModelScope.launch {
            _busyStatus.value = "Testing & verifying ${provider.name}..."
            val key = repo.vault.getSecret(provider.secretRef)
            val res = llmClient.testConnection(provider, key)
            val latest = repo.getProvider(provider.id) ?: provider

            // Auto-heal default model if discovered models don't contain the preset default
            val discovered = res.discoveredModels
            val updatedModels = if (discovered.isNotEmpty()) {
                (listOf(latest.defaultModel) + discovered)
                    .distinct()
                    .filter { it.isNotBlank() }
                    .take(20)
                    .joinToString(",")
            } else {
                latest.availableModelsCsv
            }
            val healedDefaultModel = if (discovered.isNotEmpty() && discovered.none { it.equals(latest.defaultModel, true) }) {
                discovered.firstOrNull { it.contains("gpt-4o", true) || it.contains("flash", true) || it.contains("llama", true) || it.contains("qwen", true) || it.contains("free", true) }
                    ?: discovered.first()
            } else {
                latest.defaultModel
            }

            val friendlyStatus = if (res.success) {
                res.message
            } else {
                val advice = com.example.engine.llm.ProviderErrorAdvisor.diagnose(latest.name, res.message)
                "Needs fix: ${advice.shortTitle}"
            }

            val preset = com.example.engine.llm.ProviderCatalog.findPreset(latest.id)
            val resolvedQuotaLimit = when {
                res.rateLimitTokensLimit > 0L -> res.rateLimitTokensLimit
                latest.rateLimitTokensTotal > 0L -> maxOf(latest.rateLimitTokensTotal, preset?.defaultDailyTokenQuota ?: 0L)
                else -> preset?.defaultDailyTokenQuota ?: latest.rateLimitTokensTotal
            }
            val resolvedRemaining = when {
                !latest.requiresApiKey -> -1L
                res.rateLimitTokensRemaining >= 0L && res.rateLimitTokensLimit > 0L -> res.rateLimitTokensRemaining
                resolvedQuotaLimit > 0L -> (resolvedQuotaLimit - latest.tokensUsedTotal).coerceAtLeast(0L)
                else -> latest.rateLimitTokensRemaining
            }

            repo.saveProvider(
                latest.copy(
                    defaultModel = healedDefaultModel,
                    lastStatus = friendlyStatus,
                    lastCheckedAt = System.currentTimeMillis(),
                    availableModelsCsv = updatedModels,
                    enabled = if (res.success) true else latest.enabled,
                    rateLimitTokensTotal = resolvedQuotaLimit,
                    rateLimitTokensRemaining = resolvedRemaining,
                    rateLimitResetText = res.rateLimitResetText.ifBlank { latest.rateLimitResetText.ifBlank { preset?.defaultResetWindow.orEmpty() } },
                    quotaTierNote = res.quotaTierNote.ifBlank { latest.quotaTierNote.ifBlank { preset?.quotaTierNote.orEmpty() } }
                ),
                null
            )
            repo.log(
                if (res.success) LogLevel.MODEL else LogLevel.ERROR,
                AgentRole.GENERAL,
                "ProviderTest",
                "${latest.name}: ${res.message}"
            )
            _busyStatus.value = null
            emitToast("${latest.name}: $friendlyStatus")
        }
    }

    fun saveRoutingRule(rule: ModelRoutingRuleEntity) {
        viewModelScope.launch {
            repo.saveRoutingRule(rule)
            emitToast("Updated auto-route for ${rule.taskCategory}")
        }
    }

    // --- Skills & MCP ---

    fun saveSkill(skill: AgentSkillEntity) {
        viewModelScope.launch {
            repo.saveSkill(skill)
            repo.log(LogLevel.INFO, AgentRole.GENERAL, "Skills", "Saved skill: ${skill.name}")
            emitToast("Saved skill: ${skill.name}")
        }
    }

    // --- Harness² Self-Improving Engine ---

    fun setHarnessAutoImprove(enabled: Boolean) {
        viewModelScope.launch {
            repo.prefs.setHarnessAutoImprove(enabled)
            emitToast(if (enabled) "Harness² auto-learning enabled" else "Harness² auto-learning paused")
        }
    }

    fun toggleHarnessLesson(lesson: HarnessLessonEntity, enabled: Boolean) {
        viewModelScope.launch {
            repo.saveHarnessLesson(lesson.copy(enabled = enabled))
        }
    }

    fun deleteHarnessLesson(id: String) {
        viewModelScope.launch {
            repo.deleteHarnessLesson(id)
            emitToast("Removed learned rule")
        }
    }

    fun clearHarnessLessons() {
        viewModelScope.launch {
            repo.clearHarnessLessons()
            emitToast("Cleared learned Harness² playbook")
        }
    }

    fun optimizeSkillWithHarness(skill: AgentSkillEntity) {
        viewModelScope.launch {
            val allProviders = repo.getProviders()
            val rules = repo.getRoutingRules()
            val prefs = preferences.value
            val route = com.example.engine.llm.AutoModelRouter.resolveRoute(
                prompt = "Optimize skill ${skill.name}: ${skill.description}",
                agentRole = AgentRole.REVIEWER,
                providers = allProviders,
                rules = rules,
                prefs = prefs,
                hasApiKey = { repo.vault.hasSecret(it.secretRef) }
            )
            val target = route.primary
            if (target == null) {
                emitToast("Connect any API key in Providers first to optimize skills")
                return@launch
            }
            _busyStatus.value = "Harness² optimizing ${skill.name}..."
            val apiKey = repo.vault.getSecret(target.provider.secretRef)
            val related = repo.getEnabledHarnessLessons().filter {
                it.targetSkillId == skill.id || it.domain == "SKILL_UPGRADE"
            }
            val result = container.harnessEngine.optimizeSkillWithHarness(
                skill = skill,
                relatedLessons = related,
                provider = target.provider,
                apiKey = apiKey,
                modelId = target.modelId
            )
            if (result.success && result.upgradedSkill != null) {
                repo.saveSkill(result.upgradedSkill)
                result.learnedLesson?.let { repo.saveHarnessLesson(it) }
                repo.log(LogLevel.INFO, AgentRole.REVIEWER, "Harness²", result.summary)
            }
            _busyStatus.value = null
            emitToast(result.summary)
        }
    }

    fun deleteSkill(id: String) {
        viewModelScope.launch {
            repo.deleteSkill(id)
            emitToast("Deleted skill")
        }
    }

    fun installSkillOrMcpFromUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            _busyStatus.value = "Fetching from GitHub / URL..."
            val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
            val res = container.skillImporter.importFromUrl(trimmed, pat)
            _busyStatus.value = null
            if (res.isSuccess) {
                val imported = res.getOrThrow()
                imported.skills.forEach { repo.saveSkill(it) }
                imported.mcpServers.forEach { repo.saveMcpServer(it, null) }
                repo.log(LogLevel.INFO, AgentRole.COORDINATOR, "SkillImport", imported.summary, trimmed)
                emitToast(imported.summary)
            } else {
                val msg = res.exceptionOrNull()?.message ?: "Import failed"
                repo.log(LogLevel.ERROR, AgentRole.COORDINATOR, "SkillImport", msg, trimmed)
                emitToast("Import failed: $msg")
            }
        }
    }

    fun importSkillFromLocalUri(uri: Uri, displayName: String) {
        viewModelScope.launch {
            _busyStatus.value = "Importing Claude Skill from $displayName..."
            val res = container.skillImporter.importFromLocalUri(uri, displayName)
            _busyStatus.value = null
            if (res.isSuccess) {
                val imported = res.getOrThrow()
                imported.skills.forEach { repo.saveSkill(it) }
                imported.mcpServers.forEach { repo.saveMcpServer(it, null) }
                repo.log(LogLevel.INFO, AgentRole.COORDINATOR, "SkillImport", imported.summary, displayName)
                emitToast(imported.summary)
            } else {
                val msg = res.exceptionOrNull()?.message ?: "Skill file import failed"
                repo.log(LogLevel.ERROR, AgentRole.COORDINATOR, "SkillImport", msg, displayName)
                emitToast("Import failed: $msg")
            }
        }
    }

    fun importMcpFromJson(jsonText: String) {
        viewModelScope.launch {
            val servers = container.skillImporter.parseMcpJsonConfig(jsonText)
            if (servers.isEmpty()) {
                emitToast("No valid HTTP/SSE MCP servers found in JSON")
            } else {
                servers.forEach { repo.saveMcpServer(it, null) }
                emitToast("Imported ${servers.size} MCP server(s)")
            }
        }
    }

    fun connectPresetConnector(
        preset: com.example.engine.mcp.ConnectorPreset,
        authToken: String,
        customEndpointUrl: String = ""
    ) {
        viewModelScope.launch {
            val endpoint = customEndpointUrl.trim().ifBlank { preset.defaultEndpointUrl }
            val trimmedToken = authToken.trim()

            // Sync with built-in direct REST integrations (GitHub PAT / Slack Bot Token) when applicable
            if (preset.linkedVaultKey != null && trimmedToken.isNotBlank()) {
                repo.vault.putSecret(preset.linkedVaultKey, trimmedToken)
            }

            val existing = mcpServers.value.firstOrNull { it.id == preset.id }
            val server = McpServerEntity(
                id = preset.id,
                name = preset.name,
                endpointUrl = endpoint,
                secretRef = "mcp_${preset.id}",
                authHeaderName = preset.authHeaderName,
                discoveredToolsJson = existing?.discoveredToolsJson ?: "[]",
                enabled = true,
                lastStatus = "Connecting...",
                lastSyncedAt = System.currentTimeMillis()
            )
            repo.saveMcpServer(server, trimmedToken.ifBlank { null })

            // Attempt live MCP tool discovery immediately
            _busyStatus.value = "Connecting ${preset.name}..."
            val savedToken = repo.vault.getSecret(server.secretRef)
            val discovered = mcpClient.discoverTools(server, savedToken)
            _busyStatus.value = null

            if (discovered.isSuccess) {
                val tools = discovered.getOrThrow()
                val updated = server.copy(
                    discoveredToolsJson = mcpClient.serializeTools(tools),
                    lastStatus = "Connected • ${tools.size} live tool${if (tools.size == 1) "" else "s"}",
                    lastSyncedAt = System.currentTimeMillis()
                )
                repo.saveMcpServer(updated, null)
                repo.log(LogLevel.MCP, AgentRole.COORDINATOR, "Connectors", "Connected ${preset.name} (${tools.size} tools)")
                emitToast("${preset.name} connected (${tools.size} tools ready)")
            } else {
                // Connectors like GitHub / Slack / Gmail / Calendar / Docs also work via direct REST / Android native tools
                val hasDirectBridge = preset.linkedVaultKey != null || preset.id.startsWith("conn_google") || preset.id == "conn_gmail"
                val statusMsg = if (hasDirectBridge) {
                    "Ready • Direct & Native bridge active"
                } else {
                    "Saved • Tap Sync Tools once token/endpoint is verified"
                }
                repo.saveMcpServer(server.copy(lastStatus = statusMsg), null)
                repo.log(LogLevel.MCP, AgentRole.COORDINATOR, "Connectors", "${preset.name}: $statusMsg")
                emitToast("${preset.name}: $statusMsg")
            }
        }
    }

    fun saveMcpServer(
        id: String,
        name: String,
        endpointUrl: String,
        authHeaderName: String,
        authToken: String?,
        enabled: Boolean
    ) {
        viewModelScope.launch {
            val cleanId = id.ifBlank { "mcp_${UUID.randomUUID().toString().take(6)}" }
            val existing = mcpServers.value.firstOrNull { it.id == cleanId }
            val server = McpServerEntity(
                id = cleanId,
                name = name.trim().ifBlank { "MCP Server" },
                endpointUrl = endpointUrl.trim(),
                secretRef = "mcp_$cleanId",
                authHeaderName = authHeaderName.trim().ifBlank { "Authorization" },
                discoveredToolsJson = existing?.discoveredToolsJson ?: "[]",
                enabled = enabled,
                lastStatus = existing?.lastStatus ?: "Not synced",
                lastSyncedAt = existing?.lastSyncedAt ?: 0L
            )
            repo.saveMcpServer(server, authToken)
            emitToast("Saved MCP server: ${server.name}")
        }
    }

    fun toggleMcpServerEnabled(server: McpServerEntity, enabled: Boolean) {
        viewModelScope.launch {
            repo.saveMcpServer(server.copy(enabled = enabled), null)
        }
    }

    fun syncMcpServerTools(server: McpServerEntity) {
        viewModelScope.launch {
            _busyStatus.value = "Discovering MCP tools on ${server.name}..."
            val token = repo.vault.getSecret(server.secretRef)
            val res = mcpClient.discoverTools(server, token)
            if (res.isSuccess) {
                val tools = res.getOrThrow()
                repo.saveMcpServer(
                    server.copy(
                        discoveredToolsJson = mcpClient.serializeTools(tools),
                        lastStatus = "Synced • ${tools.size} tools",
                        lastSyncedAt = System.currentTimeMillis()
                    ),
                    null
                )
                repo.log(LogLevel.MCP, AgentRole.DEVOPS, server.name, "Discovered ${tools.size} MCP tools")
                emitToast("${server.name}: ${tools.size} tools discovered")
            } else {
                val msg = res.exceptionOrNull()?.message ?: "Sync failed"
                repo.saveMcpServer(server.copy(lastStatus = "Error: ${msg.take(60)}"), null)
                repo.log(LogLevel.ERROR, AgentRole.DEVOPS, server.name, "MCP sync failed: $msg")
                emitToast("MCP sync failed: $msg")
            }
            _busyStatus.value = null
        }
    }

    fun deleteMcpServer(server: McpServerEntity) {
        viewModelScope.launch {
            repo.deleteMcpServer(server)
            emitToast("Removed MCP server ${server.name}")
        }
    }

    // --- Deploy Pipelines & External Integrations ---

    fun saveGitHubConfig(pat: String, owner: String, repoName: String, branch: String) {
        viewModelScope.launch {
            if (pat.isNotBlank()) repo.vault.putSecret(SecretVault.REF_GITHUB_PAT, pat)
            repo.prefs.setGitHubSettings(owner, repoName, branch)
            emitToast("Saved GitHub configuration locally")
        }
    }

    fun fetchGitHubRepos() {
        viewModelScope.launch {
            val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
            _busyStatus.value = "Loading GitHub repositories..."
            val res = integrations.listGitHubRepos(pat)
            if (res.isSuccess) {
                _githubRepos.value = res.getOrThrow()
                emitToast("Loaded ${res.getOrThrow().size} repositories")
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "Failed loading repos")
            }
            _busyStatus.value = null
        }
    }

    fun pushWorkspaceAndBuildApk(commitMessage: String, triggerApkWorkflow: Boolean) {
        viewModelScope.launch {
            val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
            val p = preferences.value
            val proj = activeProject.value ?: return@launch
            _busyStatus.value = "Pushing workspace to ${p.githubOwner}/${p.githubRepo}..."
            val files = sandbox.collectTextFiles(proj.directoryName)
            val pushRes = integrations.pushFilesToGitHub(
                pat, p.githubOwner, p.githubRepo, p.githubBranch, files,
                commitMessage.ifBlank { "Push from DevPilot" }
            )
            if (pushRes.isSuccess) {
                var summary = pushRes.getOrThrow().summary
                if (triggerApkWorkflow && files.containsKey(".github/workflows/android-apk.yml")) {
                    val wf = integrations.triggerGitHubWorkflow(pat, p.githubOwner, p.githubRepo, "android-apk.yml", p.githubBranch)
                    if (wf.isSuccess) summary += " • Triggered APK Build"
                }
                repo.upsertPipelineRun(
                    PipelineRunEntity(
                        id = "pipe_${UUID.randomUUID().toString().take(8)}",
                        pipelineName = if (triggerApkWorkflow) "Android APK Pipeline" else "GitHub Push",
                        type = "GITHUB_APK",
                        target = "${p.githubOwner}/${p.githubRepo}",
                        status = "SUCCESS",
                        externalUrl = pushRes.getOrThrow().externalUrl,
                        summary = summary
                    )
                )
                repo.log(LogLevel.DEPLOY, AgentRole.DEVOPS, "GitHubPipeline", summary)
                emitToast(summary)
                refreshGitHubWorkflowRuns()
            } else {
                val err = pushRes.exceptionOrNull()?.message ?: "Push failed"
                repo.log(LogLevel.ERROR, AgentRole.DEVOPS, "GitHubPipeline", err)
                emitToast(err)
            }
            _busyStatus.value = null
        }
    }

    fun refreshGitHubWorkflowRuns() {
        viewModelScope.launch {
            val pat = repo.vault.getSecret(SecretVault.REF_GITHUB_PAT)
            val p = preferences.value
            val res = integrations.listGitHubWorkflowRuns(pat, p.githubOwner, p.githubRepo)
            if (res.isSuccess) {
                _githubRuns.value = res.getOrThrow()
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "Could not fetch workflow runs")
            }
        }
    }

    fun saveSlackConfig(webhookUrl: String, botToken: String, channel: String) {
        viewModelScope.launch {
            if (webhookUrl.isNotBlank()) repo.vault.putSecret(SecretVault.REF_SLACK_WEBHOOK, webhookUrl)
            if (botToken.isNotBlank()) repo.vault.putSecret(SecretVault.REF_SLACK_TOKEN, botToken)
            repo.prefs.setSlackChannel(channel)
            emitToast("Saved Slack configuration locally")
        }
    }

    fun testSlackNotification(message: String) {
        viewModelScope.launch {
            val webhook = repo.vault.getSecret(SecretVault.REF_SLACK_WEBHOOK)
            val token = repo.vault.getSecret(SecretVault.REF_SLACK_TOKEN)
            val res = integrations.sendSlackNotification(webhook, token, preferences.value.slackChannel, message)
            if (res.isSuccess) {
                repo.upsertPipelineRun(
                    PipelineRunEntity(
                        id = "pipe_${UUID.randomUUID().toString().take(8)}",
                        pipelineName = "Slack Notification",
                        type = "SLACK_NOTIFY",
                        target = preferences.value.slackChannel,
                        status = "SUCCESS",
                        summary = res.getOrThrow().summary
                    )
                )
                emitToast(res.getOrThrow().summary)
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "Slack failed")
            }
        }
    }

    fun saveGoogleWorkspaceConfig(token: String, intentFallback: Boolean) {
        viewModelScope.launch {
            if (token.isNotBlank()) repo.vault.putSecret(SecretVault.REF_GOOGLE_TOKEN, token)
            repo.prefs.setWorkspaceIntentFallback(intentFallback)
            emitToast("Saved Google Workspace settings")
        }
    }

    fun runManualWorkspaceAction(service: String, title: String, body: String, recipient: String): Unit {
        viewModelScope.launch {
            val token = repo.vault.getSecret(SecretVault.REF_GOOGLE_TOKEN)
            val res = integrations.executeWorkspaceAction(
                googleAccessToken = token,
                service = service,
                titleOrSubject = title,
                bodyOrDetails = body,
                recipientEmail = recipient,
                allowIntentFallback = preferences.value.workspaceIntentFallback
            )
            if (res.isSuccess) {
                val outcome = res.getOrThrow()
                if (outcome.fallbackIntentType.isNotBlank()) {
                    _pendingWorkspaceIntentManual.emit(outcome)
                }
                repo.log(LogLevel.DEPLOY, AgentRole.DEVOPS, "Workspace/$service", outcome.summary)
                emitToast(outcome.summary)
            } else {
                emitToast(res.exceptionOrNull()?.message ?: "Workspace action failed")
            }
        }
    }

    private val _pendingWorkspaceIntentManual = MutableSharedFlow<IntegrationActionResult>(extraBufferCapacity = 4)
    val pendingWorkspaceIntentManual: SharedFlow<IntegrationActionResult> = _pendingWorkspaceIntentManual.asSharedFlow()

    // --- Logs & Open Config Export ---

    fun clearAuditLogs() {
        viewModelScope.launch {
            repo.clearAuditLogs()
            emitToast("Audit logs cleared")
        }
    }

    fun exportAuditLogsFile() {
        viewModelScope.launch {
            val logs = repo.getRecentAuditLogs()
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val text = logs.joinToString("\n") { l ->
                "[${l.level}][${l.agentRole}][${l.category}] ${l.message}" +
                    if (l.details.isNotBlank()) " | ${l.details}" else ""
            }.ifBlank { "No audit logs recorded yet." }
            val file = sandbox.writeFile(dir, "exports/devpilot_audit_log.txt", text).getOrNull()
            if (file != null) shareRawFile(file, "text/plain", "Export Audit Logs")
        }
    }

    fun exportOpenConfigBundle() {
        viewModelScope.launch {
            val dir = activeProject.value?.directoryName ?: "default_workspace"
            val bundle = JSONObject().apply {
                put("app", "DevPilot")
                put("note", "Open-source portable config export — API keys and tokens are intentionally excluded.")
                put("providers", JSONArray().apply {
                    providers.value.forEach { p ->
                        put(JSONObject().apply {
                            put("id", p.id); put("name", p.name); put("protocol", p.protocol)
                            put("baseUrl", p.baseUrl); put("defaultModel", p.defaultModel)
                            put("capabilities", p.capabilitiesCsv)
                        })
                    }
                })
                put("skills", JSONArray().apply {
                    skills.value.forEach { s ->
                        put(JSONObject().apply {
                            put("id", s.id); put("name", s.name); put("triggers", s.triggersCsv)
                            put("systemPrompt", s.systemPrompt)
                        })
                    }
                })
                put("mcpServers", JSONArray().apply {
                    mcpServers.value.forEach { m ->
                        put(JSONObject().apply {
                            put("id", m.id); put("name", m.name); put("endpointUrl", m.endpointUrl)
                        })
                    }
                })
            }
            val file = sandbox.writeFile(dir, "exports/devpilot_open_config.json", bundle.toString(2)).getOrNull()
            if (file != null) shareRawFile(file, "application/json", "Export Open Config JSON")
        }
    }

    fun wipeAllVaultSecrets() {
        container.secretVault.clearAllSecrets()
        emitToast("All encrypted API keys & tokens wiped from Keystore vault")
    }

    fun openExternalUrl(url: String) {
        _openExternalUrl.tryEmit(url)
    }

    fun emitToast(msg: String) {
        _snackbar.tryEmit(msg)
    }
}
