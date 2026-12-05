package com.example.engine.llm

import com.example.data.local.ApiProviderEntity
import com.example.data.local.ProviderProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

data class LlmImageAttachment(
    val mimeType: String = "image/jpeg",
    val base64Data: String
)

data class LlmMessage(
    val role: String, // "system", "user", "assistant"
    val content: String,
    val images: List<LlmImageAttachment> = emptyList()
)

data class LlmResponse(
    val content: String,
    val providerName: String,
    val modelId: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val latencyMs: Long = 0L,
    val rateLimitTokensLimit: Long = 0L,
    val rateLimitTokensRemaining: Long = -1L,
    val rateLimitResetText: String = ""
)

data class ConnectionTestResult(
    val success: Boolean,
    val message: String,
    val discoveredModels: List<String> = emptyList(),
    val latencyMs: Long = 0L,
    val rateLimitTokensLimit: Long = 0L,
    val rateLimitTokensRemaining: Long = -1L,
    val rateLimitResetText: String = "",
    val quotaTierNote: String = ""
)

class LlmHttpException(
    val statusCode: Int,
    override val message: String,
    val retryAfterSeconds: Long? = null
) : IOException(message)

/**
 * Direct-to-provider resilient HTTP client supporting all OpenAI-compatible APIs (Groq,
 * OpenRouter, UnoRouter, FreeLLMAPI, Bansos.gratis, Cerebras, Mistral, HuggingFace, NVIDIA,
 * SambaNova, Together, DeepSeek, OpenAI, LM Studio, custom proxies), Anthropic Messages API,
 * Google Gemini REST API, and local Ollama servers.
 *
 * Includes:
 * - Automatic endpoint URL normalization (handles base domain, /v1, /api/v1, or full chat URL)
 * - Message alternation sanitization (prevents HTTP 400 on strict providers/proxies)
 * - Automatic retry with backoff on 429 rate limits and 502/503/504 transient gateway errors
 * - Automatic parameter relaxation if a proxy rejects max_tokens or temperature
 * - Safe parsing of null content, reasoning_content, multipart content arrays, and SSE fallback
 */
class UniversalLlmClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val userAgent = "DevPilot/1.0 (Android)"

    suspend fun chatCompletion(
        provider: ApiProviderEntity,
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double = 0.25,
        maxTokens: Int = 2800,
        maxRetryAttempts: Int = 4,
        onRetryStatus: ((String) -> Unit)? = null
    ): Result<LlmResponse> = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        runCatching {
            val protocol = runCatching { ProviderProtocol.valueOf(provider.protocol) }
                .getOrDefault(ProviderProtocol.OPENAI_COMPAT)

            if (provider.requiresApiKey && apiKey.isBlank()) {
                throw IllegalStateException("API key is missing for ${provider.name}. Add it in Hub → Providers.")
            }

            val cleanBase = resolveProviderBaseUrl(provider)
            require(cleanBase.startsWith("https://") || cleanBase.startsWith("http://")) {
                "Provider endpoint must start with http:// or https://"
            }

            val sanitized = sanitizeMessages(messages)
            executeWithRetry(
                providerName = provider.name,
                maxAttempts = maxRetryAttempts,
                onRetryStatus = onRetryStatus
            ) { _, relaxedParams ->
                val effectiveTemp = if (relaxedParams) null else temperature
                val effectiveMaxTokens = if (relaxedParams) null else maxTokens
                when (protocol) {
                    ProviderProtocol.ANTHROPIC -> executeAnthropic(
                        provider, cleanBase, apiKey, modelId, sanitized,
                        effectiveTemp, effectiveMaxTokens ?: 2800, startMs
                    )
                    ProviderProtocol.GEMINI -> executeGemini(
                        provider, cleanBase, apiKey, modelId, sanitized,
                        effectiveTemp, effectiveMaxTokens, startMs
                    )
                    ProviderProtocol.OLLAMA, ProviderProtocol.OPENAI_COMPAT -> executeOpenAiCompat(
                        provider, cleanBase, apiKey, modelId, sanitized,
                        effectiveTemp, effectiveMaxTokens, startMs
                    )
                }
            }
        }
    }

    /**
     * Fetches the live model IDs exposed by a provider. Used both during Setup/Test and
     * automatically when a free proxy rejects an unmapped default model name.
     */
    suspend fun discoverModels(
        provider: ApiProviderEntity,
        apiKey: String
    ): List<String> = withContext(Dispatchers.IO) {
        val protocol = runCatching { ProviderProtocol.valueOf(provider.protocol) }
            .getOrDefault(ProviderProtocol.OPENAI_COMPAT)
        val cleanBase = resolveProviderBaseUrl(provider)
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) return@withContext emptyList()

        runCatching {
            val req = buildModelsRequest(protocol, cleanBase, apiKey)
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseModelIds(protocol, resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    suspend fun testConnection(
        provider: ApiProviderEntity,
        apiKey: String
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val protocol = runCatching { ProviderProtocol.valueOf(provider.protocol) }
            .getOrDefault(ProviderProtocol.OPENAI_COMPAT)
        val cleanBase = resolveProviderBaseUrl(provider)

        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            return@withContext ConnectionTestResult(false, "Invalid endpoint URL")
        }
        if (provider.requiresApiKey && apiKey.isBlank()) {
            return@withContext ConnectionTestResult(false, "API key required")
        }

        // Step 1: Try lightweight GET /models first
        val modelsAttempt = runCatching {
            val req = buildModelsRequest(protocol, cleanBase, apiKey)
            httpClient.newCall(req).execute().use { resp ->
                val latency = System.currentTimeMillis() - startMs
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val models = parseModelIds(protocol, body)
                    val quota = extractRateLimitHeaders(resp.headers)
                    val summary = if (models.isNotEmpty()) {
                        "Connected (${latency}ms) • ${models.size} models"
                    } else {
                        "Connected (${latency}ms)"
                    }
                    val probed = probeLiveQuota(provider, cleanBase, apiKey)
                    val finalLimit = maxOf(probed.limit, quota.limit)
                    val finalRemaining = when {
                        probed.remaining >= 0L -> probed.remaining
                        quota.remaining >= 0L && quota.limit >= finalLimit -> quota.remaining
                        else -> -1L
                    }
                    val finalReset = probed.resetText.ifBlank { quota.resetText }
                    return@use ConnectionTestResult(
                        success = true,
                        message = summary,
                        discoveredModels = models.take(25),
                        latencyMs = latency,
                        rateLimitTokensLimit = finalLimit,
                        rateLimitTokensRemaining = finalRemaining,
                        rateLimitResetText = finalReset,
                        quotaTierNote = probed.tierNote
                    )
                }
                ConnectionTestResult(
                    false,
                    "HTTP ${resp.code}: ${extractErrorMessage(body).ifBlank { "Request rejected" }}",
                    latencyMs = latency
                )
            }
        }

        val firstRes = modelsAttempt.getOrNull()
        if (firstRes?.success == true) return@withContext firstRes

        // Step 2: Many free relays disable GET /models but allow POST /chat/completions.
        val pingResult = chatCompletion(
            provider = provider.copy(baseUrl = cleanBase),
            apiKey = apiKey,
            modelId = provider.defaultModel,
            messages = listOf(LlmMessage("user", "Reply with OK")),
            temperature = 0.0,
            maxTokens = 16,
            maxRetryAttempts = 2
        )
        val totalLatency = System.currentTimeMillis() - startMs
        if (pingResult.isSuccess) {
            val r = pingResult.getOrThrow()
            val probed = probeLiveQuota(provider, cleanBase, apiKey)
            val finalLimit = maxOf(probed.limit, r.rateLimitTokensLimit)
            val finalRemaining = when {
                probed.remaining >= 0L -> probed.remaining
                r.rateLimitTokensRemaining >= 0L && r.rateLimitTokensLimit >= finalLimit -> r.rateLimitTokensRemaining
                else -> -1L
            }
            ConnectionTestResult(
                success = true,
                message = "Connected (${totalLatency}ms)",
                discoveredModels = listOf(r.modelId),
                latencyMs = totalLatency,
                rateLimitTokensLimit = finalLimit,
                rateLimitTokensRemaining = finalRemaining,
                rateLimitResetText = probed.resetText.ifBlank { r.rateLimitResetText },
                quotaTierNote = probed.tierNote
            )
        } else {
            val errMsg = pingResult.exceptionOrNull()?.message ?: firstRes?.message ?: "Connection failed"
            ConnectionTestResult(
                success = false,
                message = errMsg.take(140),
                latencyMs = totalLatency
            )
        }
    }

    private suspend fun executeWithRetry(
        providerName: String,
        maxAttempts: Int,
        onRetryStatus: ((String) -> Unit)?,
        block: (attempt: Int, relaxedParams: Boolean) -> LlmResponse
    ): LlmResponse {
        var relaxed = false
        var lastErr: Throwable? = null
        val totalAttempts = maxAttempts.coerceIn(1, 5)
        for (attempt in 1..totalAttempts) {
            try {
                return block(attempt, relaxed)
            } catch (e: LlmHttpException) {
                lastErr = e
                val msgLower = e.message.lowercase()
                val shouldRelax = e.statusCode == 400 && !relaxed && (
                    msgLower.contains("max_tokens") ||
                        msgLower.contains("max_completion_tokens") ||
                        msgLower.contains("temperature") ||
                        msgLower.contains("unsupported parameter") ||
                        msgLower.contains("unsupported value") ||
                        msgLower.contains("token")
                    )
                if (shouldRelax) {
                    relaxed = true
                    continue
                }
                val isQueueOrRateLimit = e.statusCode == 429 || e.statusCode == 502 ||
                    e.statusCode == 503 || e.statusCode == 504 || e.statusCode == 529 ||
                    msgLower.contains("queue is full") || msgLower.contains("service is busy") ||
                    msgLower.contains("overloaded")
                if (isQueueOrRateLimit && attempt < totalAttempts) {
                    val waitMs = computeBackoffMs(attempt, e.retryAfterSeconds)
                    val sec = ((waitMs + 500L) / 1000L).coerceAtLeast(1L)
                    onRetryStatus?.invoke("$providerName busy — retrying in ${sec}s (${attempt + 1}/$totalAttempts)...")
                    delay(waitMs)
                    continue
                }
                throw e
            } catch (e: SocketTimeoutException) {
                lastErr = e
                if (attempt < totalAttempts) {
                    onRetryStatus?.invoke("$providerName slow — retrying (${attempt + 1}/$totalAttempts)...")
                    delay(1500L * attempt)
                    continue
                }
                throw IOException("Provider timed out after multiple attempts. Try again or switch model.", e)
            }
        }
        throw lastErr ?: IOException("Provider request failed")
    }

    private fun computeBackoffMs(attempt: Int, retryAfterSec: Long?): Long {
        if (retryAfterSec != null && retryAfterSec in 1L..15L) {
            return retryAfterSec * 1000L + 350L
        }
        val base = when (attempt) {
            1 -> 1800L
            2 -> 3500L
            3 -> 6000L
            else -> 8500L
        }
        val jitter = (System.nanoTime() and 0x3FFL) % 650L
        return base + jitter
    }

    private fun buildModelsRequest(
        protocol: ProviderProtocol,
        cleanBase: String,
        apiKey: String
    ): Request {
        val b = Request.Builder()
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
        when (protocol) {
            ProviderProtocol.GEMINI -> {
                b.url("$cleanBase/models")
                    .header("x-goog-api-key", apiKey)
                    .get()
            }
            ProviderProtocol.ANTHROPIC -> {
                b.url("$cleanBase/models")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .get()
            }
            ProviderProtocol.OLLAMA -> {
                val modelsUrl = if (cleanBase.endsWith("/v1")) "$cleanBase/models" else "$cleanBase/api/tags"
                b.url(modelsUrl).get()
                if (apiKey.isNotBlank()) b.header("Authorization", "Bearer $apiKey")
            }
            ProviderProtocol.OPENAI_COMPAT -> {
                b.url(resolveOpenAiPath(cleanBase, "models")).get()
                if (apiKey.isNotBlank()) b.header("Authorization", "Bearer $apiKey")
            }
        }
        return b.build()
    }

    private fun executeOpenAiCompat(
        provider: ApiProviderEntity,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double?,
        maxTokens: Int?,
        startMs: Long
    ): LlmResponse {
        val url = resolveOpenAiPath(baseUrl, "chat/completions")

        val msgArray = JSONArray()
        for (m in messages) {
            msgArray.put(JSONObject().apply {
                put("role", m.role)
                if (m.images.isEmpty()) {
                    put("content", m.content)
                } else {
                    val parts = JSONArray()
                    parts.put(JSONObject().apply {
                        put("type", "text")
                        put("text", m.content)
                    })
                    for (img in m.images) {
                        parts.put(JSONObject().apply {
                            put("type", "image_url")
                            put("image_url", JSONObject().put("url", "data:${img.mimeType};base64,${img.base64Data}"))
                        })
                    }
                    put("content", parts)
                }
            })
        }

        val payload = JSONObject().apply {
            put("model", modelId)
            put("messages", msgArray)
            put("stream", false)
            if (temperature != null && !isReasoningNoTempModel(modelId)) {
                put("temperature", temperature)
            }
            if (maxTokens != null && !isReasoningNoTempModel(modelId)) {
                put("max_tokens", maxTokens)
            }
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        if (baseUrl.contains("openrouter.ai")) {
            reqBuilder.header("X-Title", "DevPilot")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
            if (!resp.isSuccessful) {
                throw LlmHttpException(
                    statusCode = resp.code,
                    message = "${provider.name} (${resp.code}): ${extractErrorMessage(bodyStr).ifBlank { "Request failed" }}",
                    retryAfterSeconds = retryAfter
                )
            }
            val parsed = parseOpenAiContent(bodyStr)
            val quota = extractRateLimitHeaders(resp.headers)
            val estimatedPrompt = if (parsed.promptTokens > 0) parsed.promptTokens else messages.sumOf { it.content.length } / 4
            val estimatedCompletion = if (parsed.completionTokens > 0) parsed.completionTokens else (parsed.text.length / 4).coerceAtLeast(1)
            return LlmResponse(
                content = parsed.text,
                providerName = provider.name,
                modelId = parsed.actualModel.ifBlank { modelId },
                promptTokens = estimatedPrompt,
                completionTokens = estimatedCompletion,
                latencyMs = System.currentTimeMillis() - startMs,
                rateLimitTokensLimit = quota.limit,
                rateLimitTokensRemaining = quota.remaining,
                rateLimitResetText = quota.resetText
            )
        }
    }

    private fun executeAnthropic(
        provider: ApiProviderEntity,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double?,
        maxTokens: Int,
        startMs: Long
    ): LlmResponse {
        val systemText = messages.filter { it.role == "system" }.joinToString("\n\n") { it.content }
        val nonSystem = JSONArray()
        for (m in messages.filter { it.role != "system" }) {
            nonSystem.put(JSONObject().apply {
                put("role", if (m.role == "assistant") "assistant" else "user")
                if (m.images.isEmpty()) {
                    put("content", m.content)
                } else {
                    val blocks = JSONArray()
                    for (img in m.images) {
                        blocks.put(JSONObject().apply {
                            put("type", "image")
                            put("source", JSONObject().apply {
                                put("type", "base64")
                                put("media_type", img.mimeType)
                                put("data", img.base64Data)
                            })
                        })
                    }
                    blocks.put(JSONObject().apply {
                        put("type", "text")
                        put("text", m.content)
                    })
                    put("content", blocks)
                }
            })
        }
        if (nonSystem.length() == 0) {
            nonSystem.put(JSONObject().apply {
                put("role", "user")
                put("content", "Hello")
            })
        }

        val payload = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", maxTokens)
            if (temperature != null) put("temperature", temperature)
            if (systemText.isNotBlank()) put("system", systemText)
            put("messages", nonSystem)
        }

        val url = if (baseUrl.endsWith("/messages")) baseUrl else "$baseUrl/messages"
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .header("User-Agent", userAgent)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
            if (!resp.isSuccessful) {
                throw LlmHttpException(
                    statusCode = resp.code,
                    message = "${provider.name} (${resp.code}): ${extractErrorMessage(bodyStr).ifBlank { "Request failed" }}",
                    retryAfterSeconds = retryAfter
                )
            }
            val json = JSONObject(bodyStr)
            val contentArray = json.optJSONArray("content")
            val textBuilder = StringBuilder()
            if (contentArray != null) {
                for (i in 0 until contentArray.length()) {
                    val block = contentArray.optJSONObject(i)
                    if (block?.optString("type") == "text") {
                        textBuilder.append(block.optString("text"))
                    }
                }
            }
            val usage = json.optJSONObject("usage")
            val quota = extractRateLimitHeaders(resp.headers)
            return LlmResponse(
                content = textBuilder.toString(),
                providerName = provider.name,
                modelId = modelId,
                promptTokens = usage?.optInt("input_tokens", 0) ?: 0,
                completionTokens = usage?.optInt("output_tokens", 0) ?: 0,
                latencyMs = System.currentTimeMillis() - startMs,
                rateLimitTokensLimit = quota.limit,
                rateLimitTokensRemaining = quota.remaining,
                rateLimitResetText = quota.resetText
            )
        }
    }

    private fun executeGemini(
        provider: ApiProviderEntity,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double?,
        maxTokens: Int?,
        startMs: Long
    ): LlmResponse {
        val cleanModel = modelId.removePrefix("models/")
        val url = "$baseUrl/models/$cleanModel:generateContent"

        val systemText = messages.filter { it.role == "system" }.joinToString("\n\n") { it.content }
        val contents = JSONArray()
        for (m in messages.filter { it.role != "system" }) {
            val parts = JSONArray()
            for (img in m.images) {
                parts.put(JSONObject().put("inline_data", JSONObject().apply {
                    put("mime_type", img.mimeType)
                    put("data", img.base64Data)
                }))
            }
            parts.put(JSONObject().put("text", m.content))
            contents.put(JSONObject().apply {
                put("role", if (m.role == "assistant") "model" else "user")
                put("parts", parts)
            })
        }

        val payload = JSONObject().apply {
            if (systemText.isNotBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
                )
            }
            put("contents", contents)
            val genCfg = JSONObject()
            if (temperature != null) genCfg.put("temperature", temperature)
            if (maxTokens != null) genCfg.put("maxOutputTokens", maxTokens)
            if (genCfg.length() > 0) put("generationConfig", genCfg)
        }

        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .header("User-Agent", userAgent)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
            if (!resp.isSuccessful) {
                throw LlmHttpException(
                    statusCode = resp.code,
                    message = "${provider.name} (${resp.code}): ${extractErrorMessage(bodyStr).ifBlank { "Request failed" }}",
                    retryAfterSeconds = retryAfter
                )
            }
            val json = JSONObject(bodyStr)
            val candidates = json.optJSONArray("candidates")
            val parts = candidates?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
            val meta = json.optJSONObject("usageMetadata")
            val quota = extractRateLimitHeaders(resp.headers)
            return LlmResponse(
                content = sb.toString(),
                providerName = provider.name,
                modelId = cleanModel,
                promptTokens = meta?.optInt("promptTokenCount", 0) ?: 0,
                completionTokens = meta?.optInt("candidatesTokenCount", 0) ?: 0,
                latencyMs = System.currentTimeMillis() - startMs,
                rateLimitTokensLimit = quota.limit,
                rateLimitTokensRemaining = quota.remaining,
                rateLimitResetText = quota.resetText
            )
        }
    }

    private data class RateLimitHeaderInfo(
        val limit: Long = 0L,
        val remaining: Long = -1L,
        val resetText: String = "",
        val tierNote: String = ""
    )

    /**
     * Automatically probes live account/key quota endpoints when an API key is connected:
     * - OpenRouter: GET /api/v1/auth/key (exact free tier vs extended 1,000 req/day vs USD credit limit)
     * - DeepSeek: GET /user/balance (exact USD balance converted to token allowance)
     * - OpenAI-compatible & Community Gateways (Bansos.gratis, UnoRouter, FreeLLMAPI, etc.):
     *   probes standard /quota, /usage, /key, /dashboard/billing/subscription endpoints & pool headers.
     */
    private fun probeLiveQuota(
        provider: ApiProviderEntity,
        cleanBase: String,
        apiKey: String
    ): RateLimitHeaderInfo {
        if (apiKey.isBlank() || !provider.requiresApiKey) return RateLimitHeaderInfo()
        val lowerBase = cleanBase.lowercase()

        // 1. OpenRouter live key inspection (GET /api/v1/auth/key)
        if (lowerBase.contains("openrouter.ai")) {
            return runCatching {
                val req = Request.Builder()
                    .url("https://openrouter.ai/api/v1/auth/key")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .header("User-Agent", userAgent)
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use RateLimitHeaderInfo()
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")
                        ?: return@use RateLimitHeaderInfo()
                    val isFreeTier = data.optBoolean("is_free_tier", true)
                    val limitUsd = if (data.isNull("limit")) -1.0 else data.optDouble("limit", -1.0)
                    val remainingUsd = if (data.isNull("limit_remaining")) -1.0 else data.optDouble("limit_remaining", -1.0)

                    when {
                        limitUsd > 0.0 -> {
                            // Approximate average blended token budget (~2M tokens per $1 across modern Flash/Mini/Free)
                            val estLimitTokens = (limitUsd * 2_000_000.0).toLong().coerceAtLeast(100_000L)
                            val estRemTokens = if (remainingUsd >= 0.0) {
                                (remainingUsd * 2_000_000.0).toLong().coerceIn(0L, estLimitTokens)
                            } else estLimitTokens
                            val remStr = String.format(java.util.Locale.US, "$%.2f", if (remainingUsd >= 0.0) remainingUsd else limitUsd)
                            val totStr = String.format(java.util.Locale.US, "$%.2f", limitUsd)
                            RateLimitHeaderInfo(
                                limit = estLimitTokens,
                                remaining = estRemTokens,
                                resetText = "Account credit limit",
                                tierNote = "Live Verified · $remStr / $totStr credits"
                            )
                        }
                        !isFreeTier -> RateLimitHeaderInfo(
                            limit = 10_000_000L,
                            remaining = 10_000_000L,
                            resetText = "Daily at 00:00 UTC",
                            tierNote = "Live Verified · Extended Tier (1,000 free req/day)"
                        )
                        else -> RateLimitHeaderInfo(
                            limit = 500_000L,
                            remaining = 500_000L,
                            resetText = "Daily at 00:00 UTC",
                            tierNote = "Live Verified · Free Tier (50 req/day · 20 RPM)"
                        )
                    }
                }
            }.getOrDefault(RateLimitHeaderInfo())
        }

        // 2. DeepSeek live balance inspection (GET /user/balance)
        if (lowerBase.contains("api.deepseek.com")) {
            return runCatching {
                val req = Request.Builder()
                    .url("https://api.deepseek.com/user/balance")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .header("User-Agent", userAgent)
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use RateLimitHeaderInfo()
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val infos = json.optJSONArray("balance_infos")
                    val first = infos?.optJSONObject(0) ?: return@use RateLimitHeaderInfo()
                    val balance = first.optString("total_balance").toDoubleOrNull() ?: 0.0
                    val currency = first.optString("currency", "USD")
                    val tokensPerUnit = if (currency.equals("CNY", true)) 500_000.0 else 3_500_000.0
                    val estTokens = (balance * tokensPerUnit).toLong().coerceAtLeast(100_000L)
                    RateLimitHeaderInfo(
                        limit = estTokens,
                        remaining = estTokens,
                        resetText = "Rolling balance ($currency)",
                        tierNote = "Live Verified · $balance $currency balance"
                    )
                }
            }.getOrDefault(RateLimitHeaderInfo())
        }

        // 3. Universal OpenAI-Compatible & Community Gateways (Bansos.gratis, UnoRouter, FreeLLMAPI, etc.)
        if (provider.protocol == ProviderProtocol.OPENAI_COMPAT.name &&
            !lowerBase.contains("api.groq.com") &&
            !lowerBase.contains("api.openai.com") &&
            !lowerBase.contains("api.cerebras.ai") &&
            !lowerBase.contains("api.mistral.ai")
        ) {
            val baseNoV1 = cleanBase.removeSuffix("/v1").removeSuffix("/")
            val candidateUrls = listOf(
                "$cleanBase/dashboard/billing/subscription",
                "$cleanBase/quota",
                "$cleanBase/usage",
                "$baseNoV1/api/v1/auth/key",
                "$baseNoV1/api/quota"
            ).distinct()

            for (url in candidateUrls) {
                val found = runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("Authorization", "Bearer $apiKey")
                        .header("Accept", "application/json")
                        .header("User-Agent", userAgent)
                        .get()
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val headerInfo = extractRateLimitHeaders(resp.headers)
                        if (headerInfo.limit > 0L) return@use headerInfo
                        if (!resp.isSuccessful) return@use RateLimitHeaderInfo()
                        val body = resp.body?.string().orEmpty().trim()
                        if (!body.startsWith("{")) return@use RateLimitHeaderInfo()
                        parseGenericQuotaJson(JSONObject(body))
                    }
                }.getOrDefault(RateLimitHeaderInfo())
                if (found.limit > 0L) return found
            }
        }

        return RateLimitHeaderInfo()
    }

    private fun parseGenericQuotaJson(root: JSONObject): RateLimitHeaderInfo {
        val obj = root.optJSONObject("data") ?: root.optJSONObject("quota") ?: root
        val tokenLimitKeys = listOf(
            "weekly_token_limit", "monthly_token_limit", "daily_token_limit",
            "token_limit", "tokens_limit", "max_tokens", "quota_tokens", "total_tokens"
        )
        val tokenRemKeys = listOf(
            "remaining_tokens", "tokens_remaining", "weekly_tokens_remaining",
            "daily_tokens_remaining", "monthly_tokens_remaining", "quota_remaining"
        )
        val usedKeys = listOf("tokens_used", "used_tokens", "usage_tokens")

        var limit = 0L
        var windowText = ""
        for (k in tokenLimitKeys) {
            val v = obj.optLong(k, 0L)
            if (v >= 10_000L) {
                limit = v
                windowText = when {
                    k.contains("week") -> "Resets weekly"
                    k.contains("month") -> "Resets monthly"
                    k.contains("day") || k.contains("daily") -> "Daily reset"
                    else -> "Live synced quota"
                }
                break
            }
        }
        if (limit > 0L) {
            var rem = -1L
            for (k in tokenRemKeys) {
                if (obj.has(k) && !obj.isNull(k)) {
                    val v = obj.optLong(k, -1L)
                    if (v >= 0L) {
                        rem = v
                        break
                    }
                }
            }
            if (rem < 0L) {
                for (k in usedKeys) {
                    if (obj.has(k) && !obj.isNull(k)) {
                        val used = obj.optLong(k, -1L)
                        if (used >= 0L) {
                            rem = (limit - used).coerceAtLeast(0L)
                            break
                        }
                    }
                }
            }
            return RateLimitHeaderInfo(
                limit = limit,
                remaining = if (rem >= 0L) rem else limit,
                resetText = windowText,
                tierNote = "Live Verified · ${TokenPoolCalculator.formatCompact(limit)} pool"
            )
        }

        val usdLimit = obj.optDouble("hard_limit_usd", -1.0)
            .takeIf { it > 0.0 }
            ?: obj.optDouble("system_hard_limit_usd", -1.0).takeIf { it > 0.0 }
            ?: -1.0
        if (usdLimit > 0.0) {
            val estTokens = (usdLimit * 2_000_000.0).toLong().coerceAtLeast(100_000L)
            return RateLimitHeaderInfo(
                limit = estTokens,
                remaining = estTokens,
                resetText = "Monthly billing limit",
                tierNote = "Live Verified · ${String.format(java.util.Locale.US, "$%.2f", usdLimit)} cap"
            )
        }
        return RateLimitHeaderInfo()
    }

    /**
     * Parses multi-window token quota headers intelligently:
     * Prioritizes Monthly -> Weekly -> Daily token pool headers (e.g. Cerebras x-ratelimit-limit-tokens-day,
     * community weekly/monthly pool headers).
     * NEVER treats request-count headers (like 30 RPM) as a token pool, and never lets a tiny
     * 1-minute TPM header overwrite a real daily/weekly/monthly token allowance!
     */
    private fun extractRateLimitHeaders(headers: okhttp3.Headers): RateLimitHeaderInfo {
        // Priority 1: Explicit Monthly / Weekly / Daily token pool headers
        val monthLimit = headers["x-ratelimit-limit-tokens-month"]?.toLongOrNull()
            ?: headers["x-quota-limit-tokens-month"]?.toLongOrNull()
        if (monthLimit != null && monthLimit > 0L) {
            val rem = headers["x-ratelimit-remaining-tokens-month"]?.toLongOrNull()
                ?: headers["x-quota-remaining-tokens-month"]?.toLongOrNull()
                ?: -1L
            val reset = headers["x-ratelimit-reset-tokens-month"].orEmpty()
            return RateLimitHeaderInfo(monthLimit, rem, formatResetHeader(reset).ifBlank { "Resets monthly" })
        }

        val weekLimit = headers["x-ratelimit-limit-tokens-week"]?.toLongOrNull()
            ?: headers["x-quota-limit-tokens-week"]?.toLongOrNull()
        if (weekLimit != null && weekLimit > 0L) {
            val rem = headers["x-ratelimit-remaining-tokens-week"]?.toLongOrNull()
                ?: headers["x-quota-remaining-tokens-week"]?.toLongOrNull()
                ?: -1L
            val reset = headers["x-ratelimit-reset-tokens-week"].orEmpty()
            return RateLimitHeaderInfo(weekLimit, rem, formatResetHeader(reset).ifBlank { "Resets weekly" })
        }

        val dayLimit = headers["x-ratelimit-limit-tokens-day"]?.toLongOrNull()
            ?: headers["x-quota-limit-tokens-day"]?.toLongOrNull()
            ?: headers["x-token-limit-day"]?.toLongOrNull()
        if (dayLimit != null && dayLimit > 0L) {
            val rem = headers["x-ratelimit-remaining-tokens-day"]?.toLongOrNull()
                ?: headers["x-quota-remaining-tokens-day"]?.toLongOrNull()
                ?: -1L
            val reset = headers["x-ratelimit-reset-tokens-day"].orEmpty()
            return RateLimitHeaderInfo(dayLimit, rem, formatResetHeader(reset).ifBlank { "Daily at 00:00 UTC" })
        }

        // Priority 2: Generic token pool header — only accept as a pool if >= 100K (skips 6K/12K 1-min TPM caps!)
        val genericLimit = headers["x-quota-limit-tokens"]?.toLongOrNull()
            ?: headers["x-token-limit"]?.toLongOrNull()
            ?: headers["x-ratelimit-limit-tokens"]?.toLongOrNull()
            ?: headers["anthropic-ratelimit-tokens-limit"]?.toLongOrNull()
            ?: 0L

        if (genericLimit >= 100_000L) {
            val rem = headers["x-quota-remaining-tokens"]?.toLongOrNull()
                ?: headers["x-token-remaining"]?.toLongOrNull()
                ?: headers["x-ratelimit-remaining-tokens"]?.toLongOrNull()
                ?: headers["anthropic-ratelimit-tokens-remaining"]?.toLongOrNull()
                ?: -1L
            val resetRaw = headers["x-ratelimit-reset-tokens"]
                ?: headers["anthropic-ratelimit-tokens-reset"]
                ?: ""
            return RateLimitHeaderInfo(
                limit = genericLimit,
                remaining = rem,
                resetText = formatResetHeader(resetRaw)
            )
        }

        // Do NOT return small 1-min TPM (6K/12K) or request counts (30 RPM) as the pool limit!
        return RateLimitHeaderInfo()
    }

    private fun formatResetHeader(raw: String): String {
        val v = raw.trim()
        if (v.isBlank()) return ""
        val asSeconds = v.toLongOrNull()
        if (asSeconds != null && asSeconds in 1L..86_400L) {
            return if (asSeconds < 60L) "in ${asSeconds}s" else "in ${asSeconds / 60}m ${asSeconds % 60}s"
        }
        return if (v.length > 26) v.take(26) else v
    }

    private fun parseModelIds(protocol: ProviderProtocol, body: String): List<String> {
        return runCatching {
            val trimmed = body.trim()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                return@runCatching (0 until arr.length()).mapNotNull { idx ->
                    val el = arr.opt(idx)
                    when (el) {
                        is String -> el.takeIf { it.isNotBlank() }
                        is JSONObject -> el.optString("id").ifBlank { el.optString("name") }.takeIf { it.isNotBlank() }
                        else -> null
                    }
                }
            }
            val json = JSONObject(trimmed)
            val result = mutableListOf<String>()
            when (protocol) {
                ProviderProtocol.GEMINI -> {
                    val arr = json.optJSONArray("models")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val name = arr.optJSONObject(i)?.optString("name")?.removePrefix("models/")
                            if (!name.isNullOrBlank()) result.add(name)
                        }
                    }
                }
                ProviderProtocol.OLLAMA -> {
                    val arr = json.optJSONArray("data") ?: json.optJSONArray("models")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i)
                            val id = obj?.optString("id")?.ifBlank { obj.optString("name") }
                            if (!id.isNullOrBlank()) result.add(id)
                        }
                    }
                }
                else -> {
                    val arr = json.optJSONArray("data") ?: json.optJSONArray("models")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.opt(i)
                            val id = when (item) {
                                is String -> item
                                is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                                else -> ""
                            }
                            if (id.isNotBlank() && !id.contains("embed", true) && !id.contains("whisper", true) && !id.contains("tts", true)) {
                                result.add(id)
                            }
                        }
                    }
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        val trimmed = body.trim()
        if (trimmed.startsWith("<!DOCTYPE", true) || trimmed.startsWith("<html", true)) {
            return "Upstream server returned HTML error page"
        }
        return runCatching {
            val json = JSONObject(trimmed)
            val errAny = json.opt("error")
            when (errAny) {
                is JSONObject -> errAny.optString("message")
                    .ifBlank { errAny.optString("detail") }
                    .ifBlank { errAny.optString("code") }
                is String -> errAny
                else -> ""
            }.ifBlank { json.optString("message") }
                .ifBlank { json.optString("detail") }
                .ifBlank { trimmed.take(180) }
        }.getOrDefault(trimmed.take(180))
    }

    private fun isReasoningNoTempModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        return m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.contains("/o1") || m.contains("/o3")
    }

    companion object {
        data class ParsedOpenAiBody(
            val text: String,
            val actualModel: String = "",
            val promptTokens: Int = 0,
            val completionTokens: Int = 0
        )

        /**
         * Resolves provider base URL cleanly, falling back to ProviderCatalog default when blank.
         */
        fun resolveProviderBaseUrl(provider: ApiProviderEntity): String {
            val raw = provider.baseUrl.trim().trimEnd('/')
            if (raw.isNotBlank()) return raw
            return ProviderCatalog.findPreset(provider.id)?.defaultBaseUrl ?: ""
        }

        /**
         * Normalizes any user-entered OpenAI-compatible URL (domain, /v1, /api/v1, /openai/v1,
         * or full /chat/completions) to the requested endpoint path cleanly.
         */
        fun resolveOpenAiPath(baseUrl: String, targetPath: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            val normalizedRoot = when {
                clean.endsWith("/chat/completions") -> clean.removeSuffix("/chat/completions")
                clean.endsWith("/completions") -> clean.removeSuffix("/completions")
                clean.endsWith("/models") -> clean.removeSuffix("/models")
                clean.endsWith("/v1") || clean.endsWith("/v1beta") ||
                    clean.contains("/openai/v1") || clean.contains("/api/v1") ||
                    clean.contains("/v1/") -> clean
                else -> "$clean/v1"
            }
            return "$normalizedRoot/${targetPath.trimStart('/')}"
        }

        /**
         * Merges consecutive same-role messages and guarantees a valid system -> user/assistant
         * sequence so strict proxies (Anthropic, Gemini, Groq, Bansos, OpenRouter) never reject with 400.
         */
        fun sanitizeMessages(messages: List<LlmMessage>): List<LlmMessage> {
            val systemParts = mutableListOf<String>()
            val convo = mutableListOf<LlmMessage>()

            for (m in messages) {
                val role = m.role.lowercase().trim()
                val text = m.content.trim()
                if (text.isEmpty() && m.images.isEmpty()) continue
                if (role == "system") {
                    systemParts.add(text)
                } else {
                    val normRole = if (role == "assistant" || role == "model") "assistant" else "user"
                    val prev = convo.lastOrNull()
                    if (prev != null && prev.role == normRole) {
                        convo[convo.lastIndex] = prev.copy(
                            content = listOf(prev.content, text).filter { it.isNotBlank() }.joinToString("\n\n"),
                            images = prev.images + m.images
                        )
                    } else {
                        convo.add(LlmMessage(normRole, text, m.images))
                    }
                }
            }

            // Drop leading assistant messages since most providers require first non-system turn to be user
            while (convo.isNotEmpty() && convo.first().role == "assistant") {
                convo.removeAt(0)
            }
            if (convo.isEmpty()) {
                convo.add(LlmMessage("user", "Hello"))
            }

            val out = mutableListOf<LlmMessage>()
            if (systemParts.isNotEmpty()) {
                out.add(LlmMessage("system", systemParts.joinToString("\n\n")))
            }
            out.addAll(convo)
            return out
        }

        /**
         * Resilient OpenAI-compatible response parser handling:
         * - Standard JSON choices[0].message.content string
         * - Null content with reasoning_content fallback (DeepSeek R1 / free proxies)
         * - Content as array of parts [{"type":"text","text":"..."}]
         * - Proxies that force SSE streaming (`data: {...}`) even when stream=false
         */
        fun parseOpenAiContent(bodyStr: String): ParsedOpenAiBody {
            val trimmed = bodyStr.trim()
            if (trimmed.isEmpty()) return ParsedOpenAiBody("")

            // Handle accidental SSE stream payload from free proxies
            if (trimmed.startsWith("data:")) {
                val sb = StringBuilder()
                var actualModel = ""
                trimmed.lines().forEach { line ->
                    val payload = line.trim().removePrefix("data:").trim()
                    if (payload.isNotEmpty() && payload != "[DONE]") {
                        runCatching {
                            val chunk = JSONObject(payload)
                            if (actualModel.isBlank()) actualModel = chunk.optString("model")
                            val delta = chunk.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                            if (delta != null && !delta.isNull("content")) {
                                sb.append(delta.optString("content"))
                            }
                        }
                    }
                }
                return ParsedOpenAiBody(sb.toString(), actualModel = actualModel)
            }

            val json = JSONObject(trimmed)
            val actualModel = json.optString("model")
            val choice0 = json.optJSONArray("choices")?.optJSONObject(0)
            val msgObj = choice0?.optJSONObject("message")

            var text = ""
            if (msgObj != null) {
                val rawContent = msgObj.opt("content")
                text = when (rawContent) {
                    is String -> rawContent
                    is JSONArray -> buildString {
                        for (i in 0 until rawContent.length()) {
                            val part = rawContent.optJSONObject(i)
                            if (part != null) append(part.optString("text"))
                        }
                    }
                    else -> ""
                }
                if (text.isBlank() && !msgObj.isNull("reasoning_content")) {
                    text = msgObj.optString("reasoning_content")
                }
            }
            // Fallback for legacy completions text field
            if (text.isBlank() && choice0 != null && !choice0.isNull("text")) {
                text = choice0.optString("text")
            }

            val usage = json.optJSONObject("usage")
            return ParsedOpenAiBody(
                text = text,
                actualModel = actualModel,
                promptTokens = usage?.optInt("prompt_tokens", 0) ?: 0,
                completionTokens = usage?.optInt("completion_tokens", 0) ?: 0
            )
        }
    }
}
