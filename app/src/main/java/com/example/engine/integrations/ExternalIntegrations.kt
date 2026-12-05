package com.example.engine.integrations

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GitHubRepoSummary(
    val fullName: String,
    val owner: String,
    val name: String,
    val defaultBranch: String,
    val htmlUrl: String,
    val isPrivate: Boolean
)

data class GitHubWorkflowRunSummary(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val htmlUrl: String,
    val createdAt: String
)

data class IntegrationActionResult(
    val success: Boolean,
    val summary: String,
    val externalUrl: String = "",
    val fallbackIntentType: String = "", // GMAIL, CALENDAR, DOCS
    val fallbackSubject: String = "",
    val fallbackBody: String = ""
)

/**
 * Strictly client-side direct API integrations using user-provided tokens/keys:
 * - GitHub REST API (Repos, File Commits, GitHub Actions APK/Pages Pipelines)
 * - Slack Incoming Webhooks & Web API
 * - Google Workspace REST APIs (Gmail, Calendar, Docs) with native Android Intent fallback
 */
class ExternalIntegrations(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    // ===================== GITHUB INTEGRATION =====================

    suspend fun listGitHubRepos(pat: String): Result<List<GitHubRepoSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            require(pat.isNotBlank()) { "GitHub Personal Access Token is required" }
            val req = Request.Builder()
                .url("https://api.github.com/user/repos?sort=updated&per_page=20")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("GitHub API ${resp.code}: ${body.take(180)}")
                val arr = JSONArray(body)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val owner = o.optJSONObject("owner")?.optString("login").orEmpty()
                        add(
                            GitHubRepoSummary(
                                fullName = o.optString("full_name"),
                                owner = owner,
                                name = o.optString("name"),
                                defaultBranch = o.optString("default_branch", "main"),
                                htmlUrl = o.optString("html_url"),
                                isPrivate = o.optBoolean("private", false)
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun pushFilesToGitHub(
        pat: String,
        owner: String,
        repo: String,
        branch: String,
        files: Map<String, String>,
        commitMessage: String
    ): Result<IntegrationActionResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(pat.isNotBlank()) { "GitHub PAT is missing. Configure it in Hub -> Integrations." }
            require(owner.isNotBlank() && repo.isNotBlank()) { "GitHub owner and repository are required." }
            require(files.isNotEmpty()) { "Workspace has no files to push." }

            var pushedCount = 0
            for ((path, content) in files) {
                val cleanPath = path.trimStart('/')
                val existingSha = fetchExistingFileSha(pat, owner, repo, cleanPath, branch)
                val payload = JSONObject().apply {
                    put("message", commitMessage)
                    put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    put("branch", branch)
                    if (!existingSha.isNullOrBlank()) put("sha", existingSha)
                }
                val req = Request.Builder()
                    .url("https://api.github.com/repos/$owner/$repo/contents/$cleanPath")
                    .header("Authorization", "Bearer $pat")
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .put(payload.toString().toRequestBody(jsonType))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val err = resp.body?.string().orEmpty().take(180)
                        throw IOException("Failed pushing $cleanPath (${resp.code}): $err")
                    }
                    pushedCount++
                }
            }

            IntegrationActionResult(
                success = true,
                summary = "Pushed $pushedCount files to $owner/$repo ($branch)",
                externalUrl = "https://github.com/$owner/$repo/actions"
            )
        }
    }

    suspend fun triggerGitHubWorkflow(
        pat: String,
        owner: String,
        repo: String,
        workflowFile: String = "android-apk.yml",
        branch: String = "main"
    ): Result<IntegrationActionResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(pat.isNotBlank()) { "GitHub PAT is required." }
            val payload = JSONObject().put("ref", branch)
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/workflows/$workflowFile/dispatches")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty().take(180)
                    throw IOException("Actions dispatch failed (${resp.code}): $err")
                }
                IntegrationActionResult(
                    success = true,
                    summary = "Triggered GitHub Actions workflow '$workflowFile' on $owner/$repo ($branch)",
                    externalUrl = "https://github.com/$owner/$repo/actions"
                )
            }
        }
    }

    suspend fun listGitHubWorkflowRuns(
        pat: String,
        owner: String,
        repo: String
    ): Result<List<GitHubWorkflowRunSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            require(pat.isNotBlank() && owner.isNotBlank() && repo.isNotBlank()) {
                "GitHub PAT, owner, and repo are required."
            }
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs?per_page=8")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("GitHub Actions API ${resp.code}: ${body.take(160)}")
                val runs = JSONObject(body).optJSONArray("workflow_runs") ?: JSONArray()
                buildList {
                    for (i in 0 until runs.length()) {
                        val r = runs.optJSONObject(i) ?: continue
                        add(
                            GitHubWorkflowRunSummary(
                                id = r.optLong("id"),
                                name = r.optString("name", "Workflow"),
                                status = r.optString("status", "unknown"),
                                conclusion = r.optString("conclusion", "pending"),
                                htmlUrl = r.optString("html_url"),
                                createdAt = r.optString("created_at")
                            )
                        )
                    }
                }
            }
        }
    }

    private fun fetchExistingFileSha(
        pat: String,
        owner: String,
        repo: String,
        path: String,
        branch: String
    ): String? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/contents/$path?ref=$branch")
            .header("Authorization", "Bearer $pat")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else JSONObject(resp.body?.string().orEmpty()).optString("sha").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    suspend fun fetchGitHubUsername(pat: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(pat.isNotBlank()) { "GitHub token is missing." }
            val req = Request.Builder()
                .url("https://api.github.com/user")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("GitHub user lookup failed (${resp.code})")
                JSONObject(body).optString("login").ifBlank { throw IOException("Empty GitHub username") }
            }
        }
    }

    /**
     * Zero-config auto-create GitHub repository if it does not already exist.
     */
    suspend fun ensureOrCreateGitHubRepo(pat: String, repoName: String): Result<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val owner = fetchGitHubUsername(pat).getOrThrow()
            val cleanRepo = repoName.lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-').ifBlank { "devpilot-app" }

            // Check if repo already exists
            val checkReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$cleanRepo")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .get()
                .build()
            httpClient.newCall(checkReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val o = JSONObject(resp.body?.string().orEmpty())
                    return@runCatching GitHubRepoSummary(
                        fullName = o.optString("full_name", "$owner/$cleanRepo"),
                        owner = owner,
                        name = o.optString("name", cleanRepo),
                        defaultBranch = o.optString("default_branch", "main"),
                        htmlUrl = o.optString("html_url", "https://github.com/$owner/$cleanRepo"),
                        isPrivate = o.optBoolean("private", false)
                    )
                }
            }

            // Auto-create repository with initial README so main branch is immediately ready
            val payload = JSONObject().apply {
                put("name", cleanRepo)
                put("description", "Built & deployed automatically by DevPilot Android")
                put("private", false)
                put("auto_init", true)
            }
            val createReq = Request.Builder()
                .url("https://api.github.com/user/repos")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            httpClient.newCall(createReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Failed creating repo (${resp.code}): ${body.take(180)}")
                val o = JSONObject(body)
                GitHubRepoSummary(
                    fullName = o.optString("full_name", "$owner/$cleanRepo"),
                    owner = owner,
                    name = o.optString("name", cleanRepo),
                    defaultBranch = o.optString("default_branch", "main"),
                    htmlUrl = o.optString("html_url", "https://github.com/$owner/$cleanRepo"),
                    isPrivate = o.optBoolean("private", false)
                )
            }
        }
    }

    /**
     * Downloads the latest built APK artifact ZIP from GitHub Actions and extracts the .apk file directly onto device.
     */
    suspend fun downloadLatestApkArtifact(
        pat: String,
        owner: String,
        repo: String,
        destApkFile: java.io.File
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        runCatching {
            val listReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/artifacts?per_page=10")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .get()
                .build()
            val artifactId = httpClient.newCall(listReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Artifact lookup HTTP ${resp.code}")
                val arr = JSONObject(raw).optJSONArray("artifacts") ?: JSONArray()
                var found = -1L
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    if (!a.optBoolean("expired", false)) {
                        found = a.optLong("id", -1L)
                        break
                    }
                }
                if (found <= 0L) throw IOException("APK build is still running on GitHub Actions. Try downloading in a minute.")
                found
            }

            val dlReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/artifacts/$artifactId/zip")
                .header("Authorization", "Bearer $pat")
                .header("Accept", "application/vnd.github+json")
                .get()
                .build()
            httpClient.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Artifact download HTTP ${resp.code}")
                val zipBytes = resp.body?.bytes() ?: throw IOException("Empty APK archive")
                destApkFile.parentFile?.mkdirs()
                var extracted = false
                java.util.zip.ZipInputStream(zipBytes.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                            destApkFile.outputStream().use { out -> zis.copyTo(out) }
                            extracted = true
                            break
                        }
                        entry = zis.nextEntry
                    }
                }
                if (!extracted) throw IOException("No .apk file found inside artifact archive")
                destApkFile
            }
        }
    }

    /**
     * Zero-LLM-token direct YouTube Data API v3 upload using user's Google OAuth Bearer token.
     */
    suspend fun uploadVideoToYouTube(
        googleOAuthToken: String,
        mp4File: java.io.File,
        title: String,
        description: String,
        privacyStatus: String = "unlisted"
    ): Result<IntegrationActionResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(googleOAuthToken.isNotBlank()) { "Connect Google OAuth token in Settings -> Connectors (YouTube / Google) first." }
            require(mp4File.exists() && mp4File.length() > 0L) { "MP4 file not found: ${mp4File.name}" }

            val metadata = JSONObject().apply {
                put("snippet", JSONObject().apply {
                    put("title", title.take(95))
                    put("description", description.take(4500))
                    put("categoryId", "22")
                })
                put("status", JSONObject().apply {
                    put("privacyStatus", privacyStatus)
                })
            }

            // 1. Initiate resumable upload session
            val initReq = Request.Builder()
                .url("https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status")
                .header("Authorization", "Bearer $googleOAuthToken")
                .header("X-Upload-Content-Length", mp4File.length().toString())
                .header("X-Upload-Content-Type", "video/mp4")
                .post(metadata.toString().toRequestBody(jsonType))
                .build()

            val uploadUrl = httpClient.newCall(initReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty().take(200)
                    throw IOException("YouTube upload init failed (${resp.code}): $err")
                }
                resp.header("Location") ?: throw IOException("YouTube did not return upload session URL")
            }

            // 2. Upload MP4 bytes directly
            val uploadReq = Request.Builder()
                .url(uploadUrl)
                .header("Content-Type", "video/mp4")
                .put(mp4File.readBytes().toRequestBody("video/mp4".toMediaType()))
                .build()

            httpClient.newCall(uploadReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("YouTube video upload failed (${resp.code}): ${raw.take(200)}")
                val videoId = JSONObject(raw).optString("id")
                val watchUrl = if (videoId.isNotBlank()) "https://youtube.com/watch?v=$videoId" else "https://studio.youtube.com"
                IntegrationActionResult(
                    success = true,
                    summary = "Uploaded '$title' to YouTube ($privacyStatus)!",
                    externalUrl = watchUrl
                )
            }
        }
    }

    // ===================== SLACK INTEGRATION =====================

    suspend fun sendSlackNotification(
        webhookUrl: String,
        botToken: String,
        channel: String,
        message: String
    ): Result<IntegrationActionResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (webhookUrl.isNotBlank()) {
                require(webhookUrl.startsWith("https://")) { "Slack Webhook URL must use HTTPS" }
                val payload = JSONObject().put("text", message)
                val req = Request.Builder()
                    .url(webhookUrl.trim())
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Slack Webhook HTTP ${resp.code}")
                    IntegrationActionResult(true, "Sent notification via Slack Webhook")
                }
            } else if (botToken.isNotBlank()) {
                val payload = JSONObject().apply {
                    put("channel", channel.ifBlank { "#general" })
                    put("text", message)
                }
                val req = Request.Builder()
                    .url("https://slack.com/api/chat.postMessage")
                    .header("Authorization", "Bearer $botToken")
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val ok = JSONObject(body).optBoolean("ok", false)
                    if (!resp.isSuccessful || !ok) {
                        throw IOException("Slack API error: ${JSONObject(body).optString("error", "HTTP ${resp.code}")}")
                    }
                    IntegrationActionResult(true, "Posted Slack message to $channel")
                }
            } else {
                throw IllegalStateException("Add a Slack Webhook URL or Bot Token in Hub -> Integrations.")
            }
        }
    }

    // ===================== GOOGLE WORKSPACE (GMAIL, CALENDAR, DOCS) =====================

    suspend fun executeWorkspaceAction(
        googleAccessToken: String,
        service: String, // GMAIL, CALENDAR, DOCS
        titleOrSubject: String,
        bodyOrDetails: String,
        recipientEmail: String = "",
        allowIntentFallback: Boolean = true
    ): Result<IntegrationActionResult> = withContext(Dispatchers.IO) {
        val normalized = service.uppercase()
        if (googleAccessToken.isBlank()) {
            return@withContext if (allowIntentFallback) {
                Result.success(
                    IntegrationActionResult(
                        success = true,
                        summary = "Prepared native Android $normalized handoff (add a Google OAuth token in Hub for silent API automation).",
                        fallbackIntentType = normalized,
                        fallbackSubject = titleOrSubject,
                        fallbackBody = bodyOrDetails
                    )
                )
            } else {
                Result.failure(IllegalStateException("Google Workspace OAuth access token is not configured."))
            }
        }

        runCatching {
            when (normalized) {
                "GMAIL" -> {
                    val to = recipientEmail.ifBlank { "me" }
                    val rfc2822 = "To: $to\r\nSubject: $titleOrSubject\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n$bodyOrDetails"
                    val rawEncoded = Base64.encodeToString(
                        rfc2822.toByteArray(Charsets.UTF_8),
                        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                    )
                    val payload = JSONObject().put("raw", rawEncoded)
                    val req = Request.Builder()
                        .url("https://gmail.googleapis.com/gmail/v1/users/me/messages/send")
                        .header("Authorization", "Bearer $googleAccessToken")
                        .post(payload.toString().toRequestBody(jsonType))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("Gmail API ${resp.code}: ${resp.body?.string()?.take(140)}")
                        IntegrationActionResult(true, "Sent email '$titleOrSubject' via Gmail API")
                    }
                }
                "CALENDAR" -> {
                    val now = System.currentTimeMillis()
                    val startIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }.format(java.util.Date(now + 3600_000L))
                    val endIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }.format(java.util.Date(now + 7200_000L))
                    val payload = JSONObject().apply {
                        put("summary", titleOrSubject)
                        put("description", bodyOrDetails)
                        put("start", JSONObject().put("dateTime", startIso))
                        put("end", JSONObject().put("dateTime", endIso))
                    }
                    val req = Request.Builder()
                        .url("https://www.googleapis.com/calendar/v3/calendars/primary/events")
                        .header("Authorization", "Bearer $googleAccessToken")
                        .post(payload.toString().toRequestBody(jsonType))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw IOException("Calendar API ${resp.code}: ${body.take(140)}")
                        val link = runCatching { JSONObject(body).optString("htmlLink") }.getOrDefault("")
                        IntegrationActionResult(true, "Created Calendar event '$titleOrSubject'", externalUrl = link)
                    }
                }
                else -> { // DOCS
                    val payload = JSONObject().put("title", titleOrSubject.ifBlank { "DevPilot Document" })
                    val req = Request.Builder()
                        .url("https://docs.googleapis.com/v1/documents")
                        .header("Authorization", "Bearer $googleAccessToken")
                        .post(payload.toString().toRequestBody(jsonType))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw IOException("Docs API ${resp.code}: ${body.take(140)}")
                        val docId = runCatching { JSONObject(body).optString("documentId") }.getOrDefault("")
                        if (docId.isNotBlank() && bodyOrDetails.isNotBlank()) {
                            val batchPayload = JSONObject().put(
                                "requests",
                                JSONArray().put(
                                    JSONObject().put(
                                        "insertText",
                                        JSONObject().apply {
                                            put("location", JSONObject().put("index", 1))
                                            put("text", bodyOrDetails)
                                        }
                                    )
                                )
                            )
                            val updateReq = Request.Builder()
                                .url("https://docs.googleapis.com/v1/documents/$docId:batchUpdate")
                                .header("Authorization", "Bearer $googleAccessToken")
                                .post(batchPayload.toString().toRequestBody(jsonType))
                                .build()
                            httpClient.newCall(updateReq).execute().close()
                        }
                        val url = if (docId.isNotBlank()) "https://docs.google.com/document/d/$docId/edit" else ""
                        IntegrationActionResult(true, "Created Google Doc '$titleOrSubject'", externalUrl = url)
                    }
                }
            }
        }
    }
}
