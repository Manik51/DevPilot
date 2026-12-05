package com.example.engine.reach

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Pure Kotlin, zero-bloat implementation of Agent-Reach (Panniantong/Agent-Reach).
 * Gives DevPilot free, zero-API-key access to:
 *  - Any Web Page as clean Markdown (via Jina Reader r.jina.ai + direct fallback)
 *  - Live Web Search (DuckDuckGo Lite / Instant)
 *  - YouTube Video Metadata + Full Transcript/Captions (Zero yt-dlp, Zero Python!)
 *  - Reddit Threads & Subreddits (JSON API)
 *  - HuggingFace Models, Spaces & Datasets (API + README)
 */
class AgentReachEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun readWebPage(url: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("URL must start with https:// or http://"))
        }

        // 1. Primary: Jina Reader (free clean Markdown for LLM agents)
        val jinaRes = runCatching {
            val req = Request.Builder()
                .url("https://r.jina.ai/$cleanUrl")
                .header("Accept", "text/plain")
                .header("User-Agent", "DevPilot-AgentReach/1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty().trim() else ""
            }
        }.getOrDefault("")

        if (jinaRes.length > 80) {
            return@withContext Result.success(jinaRes.take(8000))
        }

        // 2. Fallback: Direct HTML fetch + clean text extraction
        runCatching {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) DevPilot/1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val stripped = raw
                    .replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (stripped.isBlank()) "HTTP ${resp.code}: Empty page content" else stripped.take(6000)
            }
        }
    }

    suspend fun searchWeb(query: String): Result<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext Result.failure(IllegalArgumentException("Empty search query"))
        val encoded = URLEncoder.encode(q, "UTF-8")

        // 1. DuckDuckGo HTML lightweight search (free, zero API key)
        val ddgResult = runCatching {
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                parseDuckDuckGoResults(html)
            }
        }.getOrDefault("")

        if (ddgResult.isNotBlank()) {
            return@withContext Result.success(ddgResult)
        }

        // 2. Fallback: Jina Search endpoint
        runCatching {
            val req = Request.Builder()
                .url("https://s.jina.ai/$encoded")
                .header("Accept", "text/plain")
                .header("User-Agent", "DevPilot-AgentReach/1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty().trim()
                if (body.isNotBlank()) body.take(5000) else "No search results returned."
            }
        }
    }

    /**
     * Pure Kotlin YouTube Transcript & Metadata Extractor (Zero yt-dlp, Zero Python, Zero API Key).
     */
    suspend fun fetchYouTubeTranscript(videoUrlOrId: String): Result<String> = withContext(Dispatchers.IO) {
        val videoId = extractYouTubeVideoId(videoUrlOrId)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid YouTube URL or video ID"))

        runCatching {
            val sb = StringBuilder()

            // 1. Metadata via official YouTube oEmbed (free, no key)
            runCatching {
                val oEmbedReq = Request.Builder()
                    .url("https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json")
                    .get()
                    .build()
                client.newCall(oEmbedReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        sb.append("Title: ").append(json.optString("title")).append("\n")
                        sb.append("Channel: ").append(json.optString("author_name")).append("\n")
                        sb.append("URL: https://www.youtube.com/watch?v=$videoId\n\n")
                    }
                }
            }

            // 2. Fetch watch page and extract captionTracks baseUrl
            val watchReq = Request.Builder()
                .url("https://www.youtube.com/watch?v=$videoId")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()

            val html = client.newCall(watchReq).execute().use { it.body?.string().orEmpty() }
            val captionUrl = extractCaptionTrackUrl(html)

            if (captionUrl != null) {
                val capReq = Request.Builder().url(captionUrl).get().build()
                val xml = client.newCall(capReq).execute().use { it.body?.string().orEmpty() }
                val transcript = parseTimedTextXml(xml)
                if (transcript.isNotBlank()) {
                    sb.append("Transcript:\n").append(transcript.take(6500))
                } else {
                    sb.append("Transcript unavailable (empty caption track).")
                }
            } else {
                // Extract description fallback from ytInitialPlayerResponse
                val descMatch = Regex("\"shortDescription\":\"([^\"]{1,1200})\"").find(html)
                val desc = descMatch?.groupValues?.getOrNull(1)
                    ?.replace("\\n", "\n")
                    ?.replace("\\\"", "\"")
                    .orEmpty()
                sb.append("Captions not exposed on this video.")
                if (desc.isNotBlank()) {
                    sb.append("\n\nVideo Description:\n").append(desc)
                }
            }

            sb.toString().trim()
        }
    }

    suspend fun readReddit(urlOrSubreddit: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = urlOrSubreddit.trim()
        val jsonUrl = when {
            clean.startsWith("http") -> clean.trimEnd('/') + ".json?limit=8"
            clean.startsWith("r/") -> "https://www.reddit.com/$clean/hot.json?limit=8"
            else -> "https://www.reddit.com/r/$clean/hot.json?limit=8"
        }
        runCatching {
            val req = Request.Builder()
                .url(jsonUrl)
                .header("User-Agent", "android:com.aistudio.devpilot:v1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val sb = StringBuilder("Reddit ($clean):\n")
                if (raw.trimStart().startsWith("[")) {
                    val arr = JSONArray(raw)
                    val post = arr.optJSONObject(0)?.optJSONObject("data")?.optJSONArray("children")?.optJSONObject(0)?.optJSONObject("data")
                    if (post != null) {
                        sb.append("# ").append(post.optString("title")).append("\n")
                        sb.append(post.optString("selftext").take(1500)).append("\n\nTop Comments:\n")
                    }
                    val comments = arr.optJSONObject(1)?.optJSONObject("data")?.optJSONArray("children")
                    if (comments != null) {
                        for (i in 0 until minOf(comments.length(), 8)) {
                            val c = comments.optJSONObject(i)?.optJSONObject("data") ?: continue
                            val body = c.optString("body").trim()
                            if (body.isNotBlank()) sb.append("- ").append(body.take(350)).append("\n")
                        }
                    }
                } else {
                    val children = JSONObject(raw).optJSONObject("data")?.optJSONArray("children")
                    if (children != null) {
                        for (i in 0 until minOf(children.length(), 10)) {
                            val p = children.optJSONObject(i)?.optJSONObject("data") ?: continue
                            sb.append("- **").append(p.optString("title")).append("** (↑").append(p.optInt("ups")).append(")\n")
                            val selftext = p.optString("selftext").trim()
                            if (selftext.isNotBlank()) sb.append("  ").append(selftext.take(220)).append("\n")
                        }
                    }
                }
                sb.toString().take(5000)
            }
        }
    }

    /**
     * Fetches HuggingFace Model / Dataset / Space metadata + README.md so DevPilot
     * can inspect or integrate any HuggingFace repo right from Chat!
     */
    suspend fun fetchHuggingFaceRepo(urlOrId: String): Result<String> = withContext(Dispatchers.IO) {
        val parsed = parseHuggingFaceUrl(urlOrId)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid HuggingFace URL or repo ID"))

        runCatching {
            val apiPrefix = when (parsed.kind) {
                "datasets" -> "https://huggingface.co/api/datasets/${parsed.repoId}"
                "spaces" -> "https://huggingface.co/api/spaces/${parsed.repoId}"
                else -> "https://huggingface.co/api/models/${parsed.repoId}"
            }
            val rawPrefix = when (parsed.kind) {
                "datasets" -> "https://huggingface.co/datasets/${parsed.repoId}/raw/main/README.md"
                "spaces" -> "https://huggingface.co/spaces/${parsed.repoId}/raw/main/README.md"
                else -> "https://huggingface.co/${parsed.repoId}/raw/main/README.md"
            }

            val sb = StringBuilder()
            sb.append("HuggingFace ${parsed.kind.uppercase()}: ${parsed.repoId}\n")

            runCatching {
                val req = Request.Builder().url(apiPrefix).get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val pipeline = json.optString("pipeline_tag")
                        val likes = json.optInt("likes", 0)
                        val downloads = json.optInt("downloads", 0)
                        val library = json.optString("library_name")
                        if (pipeline.isNotBlank()) sb.append("Task: $pipeline | ")
                        if (library.isNotBlank()) sb.append("Library: $library | ")
                        sb.append("Likes: $likes | Downloads: $downloads\n")
                        val siblings = json.optJSONArray("siblings")
                        if (siblings != null && siblings.length() > 0) {
                            val files = (0 until minOf(siblings.length(), 12))
                                .mapNotNull { siblings.optJSONObject(it)?.optString("rfilename") }
                            sb.append("Files: ").append(files.joinToString(", ")).append("\n")
                        }
                    }
                }
            }

            runCatching {
                val readmeReq = Request.Builder().url(rawPrefix).get().build()
                client.newCall(readmeReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val md = resp.body?.string().orEmpty().trim()
                        if (md.isNotBlank()) {
                            sb.append("\nREADME.md:\n").append(md.take(4500))
                        }
                    }
                }
            }

            sb.toString().trim()
        }
    }

    data class HuggingFaceTarget(val kind: String, val repoId: String)

    companion object {
        fun extractYouTubeVideoId(input: String): String? {
            val trimmed = input.trim()
            if (Regex("^[A-Za-z0-9_-]{11}$").matches(trimmed)) return trimmed
            val patterns = listOf(
                Regex("(?:youtube\\.com/watch\\?.*v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([A-Za-z0-9_-]{11})")
            )
            patterns.forEach { rx ->
                val m = rx.find(trimmed)
                if (m != null) return m.groupValues[1]
            }
            return null
        }

        fun parseHuggingFaceUrl(input: String): HuggingFaceTarget? {
            val clean = input.trim().removeSuffix("/")
            if (!clean.contains("huggingface.co")) {
                if (Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(clean)) {
                    return HuggingFaceTarget("models", clean)
                }
                return null
            }
            val after = clean.substringAfter("huggingface.co/").substringBefore("?").substringBefore("#")
            val parts = after.split("/").filter { it.isNotBlank() }
            return when {
                parts.size >= 3 && (parts[0] == "datasets" || parts[0] == "spaces") ->
                    HuggingFaceTarget(parts[0], "${parts[1]}/${parts[2]}")
                parts.size >= 2 ->
                    HuggingFaceTarget("models", "${parts[0]}/${parts[1]}")
                else -> null
            }
        }

        private fun extractCaptionTrackUrl(html: String): String? {
            val marker = "\"captionTracks\":"
            val idx = html.indexOf(marker)
            if (idx < 0) return null
            val slice = html.substring(idx, minOf(html.length, idx + 4000))
            val urlMatch = Regex("\"baseUrl\":\"(https:[^\"]+)\"").find(slice) ?: return null
            return urlMatch.groupValues[1]
                .replace("\\u0026", "&")
                .replace("\\/", "/")
        }

        private fun parseTimedTextXml(xml: String): String {
            val matches = Regex("<text[^>]*>([\\s\\S]*?)</text>").findAll(xml)
            return matches.map { m ->
                m.groupValues[1]
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&#39;", "'")
                    .replace("&quot;", "\"")
                    .replace("\n", " ")
                    .trim()
            }.filter { it.isNotBlank() }.joinToString(" ")
        }

        private fun parseDuckDuckGoResults(html: String): String {
            val linkRegex = Regex("<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>")
            val snippetRegex = Regex("<a[^>]*class=\"result__snippet\"[^>]*>([\\s\\S]*?)</a>")
            val links = linkRegex.findAll(html).toList()
            val snippets = snippetRegex.findAll(html).toList()
            if (links.isEmpty()) return ""
            val sb = StringBuilder("Live Web Search Results:\n")
            for (i in 0 until minOf(links.size, 7)) {
                val title = links[i].groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                val rawHref = links[i].groupValues[1]
                val cleanHref = if (rawHref.contains("uddg=")) {
                    runCatching {
                        java.net.URLDecoder.decode(rawHref.substringAfter("uddg=").substringBefore("&"), "UTF-8")
                    }.getOrDefault(rawHref)
                } else rawHref
                val snippet = snippets.getOrNull(i)?.groupValues?.getOrNull(1)
                    ?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
                sb.append("${i + 1}. **$title**\n   $cleanHref\n")
                if (snippet.isNotBlank()) sb.append("   $snippet\n")
            }
            return sb.toString().trim()
        }
    }
}
