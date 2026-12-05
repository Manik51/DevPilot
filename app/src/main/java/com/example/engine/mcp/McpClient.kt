package com.example.engine.mcp

import com.example.data.local.McpServerEntity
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
import java.util.concurrent.atomic.AtomicInteger

data class McpToolDefinition(
    val serverId: String,
    val serverName: String,
    val name: String,
    val description: String,
    val inputSchemaJson: String
)

/**
 * Standards-based Model Context Protocol (MCP) JSON-RPC 2.0 client over Streamable HTTP / SSE.
 * Discovers live server tools via `initialize` + `tools/list` and executes tools via `tools/call`.
 */
class McpClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val idCounter = AtomicInteger(1)

    suspend fun discoverTools(
        server: McpServerEntity,
        authToken: String
    ): Result<List<McpToolDefinition>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = server.endpointUrl.trim()
            require(url.startsWith("http://") || url.startsWith("https://")) {
                "MCP endpoint must start with http:// or https://"
            }

            // Step 1: Best-effort JSON-RPC initialize
            val initReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", idCounter.getAndIncrement())
                put("method", "initialize")
                put("params", JSONObject().apply {
                    put("protocolVersion", "2024-11-05")
                    put("capabilities", JSONObject())
                    put("clientInfo", JSONObject().apply {
                        put("name", "DevPilot-Mobile")
                        put("version", "1.0.0")
                    })
                })
            }
            val sessionId = runCatching {
                executeRpcRaw(url, server.authHeaderName, authToken, null, initReq).second
            }.getOrNull()

            // Step 2: tools/list
            val listReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", idCounter.getAndIncrement())
                put("method", "tools/list")
                put("params", JSONObject())
            }
            val (responseJson, _) = executeRpcRaw(url, server.authHeaderName, authToken, sessionId, listReq)
            val resultObj = responseJson.optJSONObject("result")
                ?: throw IOException(responseJson.optJSONObject("error")?.optString("message") ?: "Invalid MCP response")
            val toolsArr = resultObj.optJSONArray("tools") ?: JSONArray()
            val discovered = mutableListOf<McpToolDefinition>()
            for (i in 0 until toolsArr.length()) {
                val t = toolsArr.optJSONObject(i) ?: continue
                val name = t.optString("name")
                if (name.isNotBlank()) {
                    discovered.add(
                        McpToolDefinition(
                            serverId = server.id,
                            serverName = server.name,
                            name = name,
                            description = t.optString("description", "MCP tool"),
                            inputSchemaJson = t.optJSONObject("inputSchema")?.toString() ?: "{}"
                        )
                    )
                }
            }
            discovered
        }
    }

    suspend fun callTool(
        server: McpServerEntity,
        authToken: String,
        toolName: String,
        arguments: JSONObject
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rpc = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", idCounter.getAndIncrement())
                put("method", "tools/call")
                put("params", JSONObject().apply {
                    put("name", toolName)
                    put("arguments", arguments)
                })
            }
            val (respJson, _) = executeRpcRaw(server.endpointUrl.trim(), server.authHeaderName, authToken, null, rpc)
            respJson.optJSONObject("error")?.let { err ->
                throw IOException("MCP error (${err.optInt("code")}): ${err.optString("message")}")
            }
            val resultObj = respJson.optJSONObject("result") ?: return@runCatching respJson.toString()
            val contentArr = resultObj.optJSONArray("content")
            if (contentArr != null && contentArr.length() > 0) {
                buildString {
                    for (i in 0 until contentArr.length()) {
                        val item = contentArr.optJSONObject(i) ?: continue
                        val text = item.optString("text")
                        if (text.isNotBlank()) {
                            if (isNotEmpty()) append("\n")
                            append(text)
                        }
                    }
                }.ifBlank { resultObj.toString() }
            } else {
                resultObj.toString()
            }
        }
    }

    fun parseCachedTools(server: McpServerEntity): List<McpToolDefinition> {
        return runCatching {
            val arr = JSONArray(server.discoveredToolsJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        McpToolDefinition(
                            serverId = server.id,
                            serverName = server.name,
                            name = obj.optString("name"),
                            description = obj.optString("description"),
                            inputSchemaJson = obj.optString("inputSchema", "{}")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun serializeTools(tools: List<McpToolDefinition>): String {
        val arr = JSONArray()
        for (t in tools) {
            arr.put(JSONObject().apply {
                put("name", t.name)
                put("description", t.description)
                put("inputSchema", t.inputSchemaJson)
            })
        }
        return arr.toString()
    }

    private fun executeRpcRaw(
        url: String,
        authHeaderName: String,
        authToken: String,
        mcpSessionId: String?,
        payload: JSONObject
    ): Pair<JSONObject, String?> {
        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonType))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")

        if (authToken.isNotBlank()) {
            val headerName = authHeaderName.trim().ifBlank { "Authorization" }
            val headerValue = if (headerName.equals("Authorization", ignoreCase = true) &&
                !authToken.startsWith("Bearer ", ignoreCase = true)
            ) {
                "Bearer $authToken"
            } else {
                authToken
            }
            reqBuilder.header(headerName, headerValue)
        }
        if (!mcpSessionId.isNullOrBlank()) {
            reqBuilder.header("Mcp-Session-Id", mcpSessionId)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("MCP HTTP ${resp.code}: ${body.take(200)}")
            }
            val newSessionId = resp.header("Mcp-Session-Id")
            val jsonText = extractJsonFromJsonOrSse(body)
            return JSONObject(jsonText) to newSessionId
        }
    }

    private fun extractJsonFromJsonOrSse(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return trimmed
        // Parse SSE event stream lines ("data: {...}")
        val dataLines = trimmed.lines()
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.startsWith("{") }
        return dataLines.lastOrNull() ?: throw IOException("No JSON-RPC payload returned from MCP server")
    }
}
