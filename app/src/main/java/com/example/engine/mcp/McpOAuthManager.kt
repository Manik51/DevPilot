package com.example.engine.mcp

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

data class PendingOAuthSession(
    val state: String,
    val connectorId: String,
    val connectorName: String,
    val mcpEndpointUrl: String,
    val tokenEndpoint: String,
    val clientId: String,
    val codeVerifier: String,
    val redirectUri: String
)

data class OAuthLaunchResult(
    val authorizationUrl: String,
    val session: PendingOAuthSession
)

data class OAuthTokenExchangeResult(
    val connectorId: String,
    val connectorName: String,
    val mcpEndpointUrl: String,
    val accessToken: String,
    val refreshToken: String?
)

/**
 * Standard MCP OAuth 2.1 + PKCE + RFC 7591 Dynamic Client Registration manager.
 * Enables real browser-based "Login & Connect" for Claude-compatible remote MCP servers
 * (Notion, Linear, Figma, Cloudflare, Vercel, Supabase, Sentry, Atlassian, Stripe, Zapier)
 * using Android deep link redirect `devpilot://oauth/callback` — zero backend server required.
 */
class McpOAuthManager {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var activeSession: PendingOAuthSession? = null

    /**
     * Discovers OAuth 2.1 authorization metadata for a remote MCP endpoint,
     * performs RFC 7591 Dynamic Client Registration when supported, and builds a PKCE login URL.
     */
    suspend fun prepareBrowserLogin(
        connectorId: String,
        connectorName: String,
        mcpEndpointUrl: String
    ): Result<OAuthLaunchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(mcpEndpointUrl.trim())
            val origin = "${uri.scheme}://${uri.authority}"

            // 1. Check RFC 9728 Protected Resource Metadata first
            var authServerOrigin = origin
            runCatching {
                val prmReq = Request.Builder().url("$origin/.well-known/oauth-protected-resource").get().build()
                client.newCall(prmReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val servers = json.optJSONArray("authorization_servers")
                        val first = servers?.optString(0).orEmpty()
                        if (first.startsWith("https://")) {
                            authServerOrigin = first.trimEnd('/')
                        }
                    }
                }
            }

            // 2. Fetch RFC 8414 Authorization Server Metadata
            val meta = fetchAuthServerMetadata(authServerOrigin)
                ?: throw IllegalStateException(
                    "$connectorName does not expose public MCP Dynamic OAuth metadata yet. You can paste a token in Advanced / Token mode."
                )

            val authEndpoint = meta.optString("authorization_endpoint")
            val tokenEndpoint = meta.optString("token_endpoint")
            val regEndpoint = meta.optString("registration_endpoint")

            if (authEndpoint.isBlank() || tokenEndpoint.isBlank()) {
                throw IllegalStateException("$connectorName OAuth metadata is missing authorization/token endpoints.")
            }
            if (regEndpoint.isBlank()) {
                throw IllegalStateException("$connectorName requires a pre-registered OAuth Client ID (use Manual Token below).")
            }

            // 3. RFC 7591 Dynamic Client Registration
            val regBody = JSONObject().apply {
                put("client_name", "DevPilot Android")
                put("redirect_uris", JSONArray().put(REDIRECT_URI))
                put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
                put("response_types", JSONArray().put("code"))
                put("token_endpoint_auth_method", "none")
            }
            val regReq = Request.Builder()
                .url(regEndpoint)
                .header("Content-Type", "application/json")
                .post(regBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val clientId = client.newCall(regReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Dynamic OAuth registration failed (HTTP ${resp.code}): ${raw.take(140)}")
                }
                JSONObject(raw).optString("client_id").ifBlank {
                    throw IllegalStateException("OAuth server returned empty client_id")
                }
            }

            // 4. Generate PKCE S256 verifier + challenge + state
            val verifier = generateCodeVerifier()
            val challenge = sha256Base64Url(verifier)
            val state = UUID.randomUUID().toString()

            val authUrl = Uri.parse(authEndpoint).buildUpon()
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .build()
                .toString()

            val pending = PendingOAuthSession(
                state = state,
                connectorId = connectorId,
                connectorName = connectorName,
                mcpEndpointUrl = mcpEndpointUrl,
                tokenEndpoint = tokenEndpoint,
                clientId = clientId,
                codeVerifier = verifier,
                redirectUri = REDIRECT_URI
            )
            activeSession = pending
            OAuthLaunchResult(authorizationUrl = authUrl, session = pending)
        }
    }

    /**
     * Handles `devpilot://oauth/callback?code=...&state=...` deep link and exchanges PKCE code for access token.
     */
    suspend fun completeCallback(callbackUri: Uri): Result<OAuthTokenExchangeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val session = activeSession
                ?: throw IllegalStateException("No active OAuth sign-in session found.")
            val error = callbackUri.getQueryParameter("error")
            if (!error.isNullOrBlank()) {
                activeSession = null
                throw IllegalStateException("Authorization declined: $error")
            }
            val code = callbackUri.getQueryParameter("code")
                ?: throw IllegalStateException("Missing authorization code in callback.")
            val returnedState = callbackUri.getQueryParameter("state")
            if (returnedState != session.state) {
                activeSession = null
                throw IllegalStateException("OAuth state mismatch. Please retry sign-in.")
            }

            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", session.redirectUri)
                .add("client_id", session.clientId)
                .add("code_verifier", session.codeVerifier)
                .build()

            val req = Request.Builder()
                .url(session.tokenEndpoint)
                .header("Accept", "application/json")
                .post(form)
                .build()

            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Token exchange failed (HTTP ${resp.code}): ${raw.take(160)}")
                }
                val json = JSONObject(raw)
                val accessToken = json.optString("access_token")
                if (accessToken.isBlank()) {
                    throw IllegalStateException("OAuth server returned empty access_token")
                }
                activeSession = null
                OAuthTokenExchangeResult(
                    connectorId = session.connectorId,
                    connectorName = session.connectorName,
                    mcpEndpointUrl = session.mcpEndpointUrl,
                    accessToken = accessToken,
                    refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() }
                )
            }
        }
    }

    private fun fetchAuthServerMetadata(origin: String): JSONObject? {
        val candidates = listOf(
            "$origin/.well-known/oauth-authorization-server",
            "$origin/.well-known/openid-configuration"
        )
        for (url in candidates) {
            val res = runCatching {
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) JSONObject(resp.body?.string().orEmpty()) else null
                }
            }.getOrNull()
            if (res != null) return res
        }
        return null
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val REDIRECT_URI = "devpilot://oauth/callback"
    }
}
