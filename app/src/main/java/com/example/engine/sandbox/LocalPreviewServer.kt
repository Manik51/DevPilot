package com.example.engine.sandbox

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * Zero-dependency, ultra-lightweight local loopback HTTP server (127.0.0.1).
 * Serves active sandbox projects over http://127.0.0.1:<port>/ so users can
 * open any generated Login UI, Website, Android App Preview, or Canvas Game
 * directly in Chrome / external Android browsers with 100% working JS, CSS & modules.
 */
class LocalPreviewServer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var activeRootDir: File? = null
    @Volatile
    private var port: Int = -1

    @Synchronized
    fun ensureStarted(rootDir: File): String {
        activeRootDir = rootDir
        if (serverSocket == null || serverSocket?.isClosed == true) {
            val sock = ServerSocket(0, 24, InetAddress.getByName("127.0.0.1"))
            serverSocket = sock
            port = sock.localPort
            startAcceptLoop(sock)
        }
        return "http://127.0.0.1:$port"
    }

    fun buildPreviewUrl(rootDir: File, relativePath: String): String {
        val base = ensureStarted(rootDir)
        val clean = relativePath.trimStart('/')
        return "$base/$clean"
    }

    private fun startAcceptLoop(socket: ServerSocket) {
        scope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { handleClient(client) }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 4000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val rawTarget = parts.getOrNull(1) ?: "/"
            val pathOnly = rawTarget.substringBefore("?").substringBefore("#")
            val decoded = runCatching { URLDecoder.decode(pathOnly, "UTF-8") }.getOrDefault(pathOnly)
            val relPath = decoded.trimStart('/').ifBlank { "index.html" }

            val root = activeRootDir
            val out = s.getOutputStream()
            if (root == null) {
                writeTextResponse(out, 404, "Not Found", "No active workspace.")
                return
            }

            val candidate = File(root, relPath).canonicalFile
            val canonicalRoot = root.canonicalFile
            if (!candidate.path.startsWith(canonicalRoot.path) || !candidate.exists() || candidate.isDirectory) {
                val fallback = File(root, "index.html")
                if (relPath == "index.html" && fallback.exists()) {
                    writeFileResponse(out, fallback)
                } else {
                    writeTextResponse(out, 404, "Not Found", "File not found: $relPath")
                }
                return
            }

            writeFileResponse(out, candidate)
        }
    }

    private fun writeFileResponse(out: OutputStream, file: File) {
        val bytes = file.readBytes()
        val mime = guessMimeType(file.name)
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mime\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun writeTextResponse(out: OutputStream, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun guessMimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "js", "mjs" -> "application/javascript; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        else -> "application/octet-stream"
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}
