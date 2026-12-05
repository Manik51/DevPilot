package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.devPilotDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "devpilot_preferences"
)

enum class ThemePreference(val label: String) {
    SYSTEM("Auto"),
    LIGHT("Expressive"),
    DARK("Velvet Plum")
}

enum class MascotStyle(val label: String, val tagline: String) {
    BYTE("Byte", "AutoGPT Playful Bot"),
    PIXEL("Pixel", "Studio Cyber Fox"),
    KOKO("Koko", "Expressive Scallop Blob"),
    NOVA("Nova", "Astro Visor Cat")
}

data class AppPreferences(
    val autoRoutingEnabled: Boolean = true,
    val manualProviderId: String = "",
    val manualModelId: String = "",
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val mascotStyle: MascotStyle = MascotStyle.BYTE,
    val autonomousTerminalEnabled: Boolean = false,
    val activeProjectId: String = "default_workspace",
    val activeSessionId: String = "default_session",
    val githubOwner: String = "",
    val githubRepo: String = "",
    val githubBranch: String = "main",
    val slackChannel: String = "#devpilot-builds",
    val workspaceIntentFallback: Boolean = true,
    val harnessAutoImproveEnabled: Boolean = true
)

class PreferencesStore(context: Context) {
    private val dataStore = context.applicationContext.devPilotDataStore

    val preferencesFlow: Flow<AppPreferences> = dataStore.data.map { prefs ->
        val themeStr = prefs[KEY_THEME] ?: ThemePreference.SYSTEM.name
        val theme = runCatching { ThemePreference.valueOf(themeStr) }
            .getOrDefault(ThemePreference.SYSTEM)
        val mascotStr = prefs[KEY_MASCOT] ?: MascotStyle.BYTE.name
        val mascot = runCatching { MascotStyle.valueOf(mascotStr) }
            .getOrDefault(MascotStyle.BYTE)
        AppPreferences(
            autoRoutingEnabled = prefs[KEY_AUTO_ROUTING] ?: true,
            manualProviderId = prefs[KEY_MANUAL_PROVIDER] ?: "",
            manualModelId = prefs[KEY_MANUAL_MODEL] ?: "",
            themePreference = theme,
            mascotStyle = mascot,
            autonomousTerminalEnabled = prefs[KEY_AUTONOMOUS_TERMINAL] ?: false,
            activeProjectId = prefs[KEY_ACTIVE_PROJECT] ?: "default_workspace",
            activeSessionId = prefs[KEY_ACTIVE_SESSION] ?: "default_session",
            githubOwner = prefs[KEY_GITHUB_OWNER] ?: "",
            githubRepo = prefs[KEY_GITHUB_REPO] ?: "",
            githubBranch = prefs[KEY_GITHUB_BRANCH] ?: "main",
            slackChannel = prefs[KEY_SLACK_CHANNEL] ?: "#devpilot-builds",
            workspaceIntentFallback = prefs[KEY_WORKSPACE_INTENT_FALLBACK] ?: true,
            harnessAutoImproveEnabled = prefs[KEY_HARNESS_AUTO_IMPROVE] ?: true
        )
    }

    suspend fun setAutoRouting(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_ROUTING] = enabled }
    }

    suspend fun setManualModel(providerId: String, modelId: String) {
        dataStore.edit {
            it[KEY_MANUAL_PROVIDER] = providerId
            it[KEY_MANUAL_MODEL] = modelId
        }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        dataStore.edit { it[KEY_THEME] = theme.name }
    }

    suspend fun setMascotStyle(mascot: MascotStyle) {
        dataStore.edit { it[KEY_MASCOT] = mascot.name }
    }

    suspend fun setAutonomousTerminal(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTONOMOUS_TERMINAL] = enabled }
    }

    suspend fun setActiveProject(projectId: String) {
        dataStore.edit { it[KEY_ACTIVE_PROJECT] = projectId }
    }

    suspend fun setActiveSession(sessionId: String) {
        dataStore.edit { it[KEY_ACTIVE_SESSION] = sessionId }
    }

    suspend fun setGitHubSettings(owner: String, repo: String, branch: String) {
        dataStore.edit {
            it[KEY_GITHUB_OWNER] = owner.trim()
            it[KEY_GITHUB_REPO] = repo.trim()
            it[KEY_GITHUB_BRANCH] = branch.trim().ifEmpty { "main" }
        }
    }

    suspend fun setSlackChannel(channel: String) {
        dataStore.edit { it[KEY_SLACK_CHANNEL] = channel.trim() }
    }

    suspend fun setWorkspaceIntentFallback(enabled: Boolean) {
        dataStore.edit { it[KEY_WORKSPACE_INTENT_FALLBACK] = enabled }
    }

    suspend fun setHarnessAutoImprove(enabled: Boolean) {
        dataStore.edit { it[KEY_HARNESS_AUTO_IMPROVE] = enabled }
    }

    companion object {
        private val KEY_AUTO_ROUTING = booleanPreferencesKey("auto_routing_enabled")
        private val KEY_MANUAL_PROVIDER = stringPreferencesKey("manual_provider_id")
        private val KEY_MANUAL_MODEL = stringPreferencesKey("manual_model_id")
        private val KEY_THEME = stringPreferencesKey("theme_preference")
        private val KEY_MASCOT = stringPreferencesKey("mascot_style")
        private val KEY_AUTONOMOUS_TERMINAL = booleanPreferencesKey("autonomous_terminal")
        private val KEY_ACTIVE_PROJECT = stringPreferencesKey("active_project_id")
        private val KEY_ACTIVE_SESSION = stringPreferencesKey("active_session_id")
        private val KEY_GITHUB_OWNER = stringPreferencesKey("github_owner")
        private val KEY_GITHUB_REPO = stringPreferencesKey("github_repo")
        private val KEY_GITHUB_BRANCH = stringPreferencesKey("github_branch")
        private val KEY_SLACK_CHANNEL = stringPreferencesKey("slack_channel")
        private val KEY_WORKSPACE_INTENT_FALLBACK = booleanPreferencesKey("workspace_intent_fallback")
        private val KEY_HARNESS_AUTO_IMPROVE = booleanPreferencesKey("harness_auto_improve")
    }
}
