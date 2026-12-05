package com.example.engine.sandbox

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class TerminalResult(
    val command: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long,
    val requiresApproval: Boolean = false,
    val blockedReason: String = ""
)

/**
 * Sandboxed shell runner confined to the active app-private workspace directory.
 * Enforces command safety checks, timeouts, and output caps.
 */
class TerminalSandbox(
    private val workspaceSandbox: WorkspaceSandbox,
    private val tempDir: File
) {
    private val highRiskPatterns = listOf(
        Regex("""\brm\s+-[a-zA-Z]*r[a-zA-Z]*f"""),
        Regex("""\brm\s+-rf\b"""),
        Regex("""\bdd\s+if="""),
        Regex("""\bmkfs\b"""),
        Regex("""\bchmod\s+777\b"""),
        Regex("""\bsu\b"""),
        Regex("""\breboot\b"""),
        Regex("""\bshutdown\b"""),
        Regex("""\|\s*(sh|bash)\b"""),
        Regex("""\.\./\.\.""")
    )

    fun isHighRiskCommand(command: String): Boolean {
        val trimmed = command.trim()
        return highRiskPatterns.any { it.containsMatchIn(trimmed) }
    }

    suspend fun execute(
        projectDirName: String,
        command: String,
        approvedByUser: Boolean = false,
        timeoutSeconds: Long = 15L
    ): TerminalResult = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return@withContext TerminalResult(
                command = trimmed,
                exitCode = 0,
                stdout = "",
                stderr = "",
                durationMs = 0L
            )
        }

        if (!approvedByUser && isHighRiskCommand(trimmed)) {
            return@withContext TerminalResult(
                command = trimmed,
                exitCode = -2,
                stdout = "",
                stderr = "",
                durationMs = 0L,
                requiresApproval = true,
                blockedReason = "High-risk command detected. Explicit confirmation required."
            )
        }

        val workspaceRoot = workspaceSandbox.getWorkspaceRoot(projectDirName).canonicalFile
        val startMs = System.currentTimeMillis()

        runCatching {
            val pb = ProcessBuilder("/system/bin/sh", "-c", trimmed)
            pb.directory(workspaceRoot)
            val env = pb.environment()
            env["HOME"] = workspaceRoot.absolutePath
            env["PWD"] = workspaceRoot.absolutePath
            env["TMPDIR"] = tempDir.absolutePath
            env["DEVPILOT_SANDBOX"] = "1"

            val process = pb.start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return@withContext TerminalResult(
                    command = trimmed,
                    exitCode = 124,
                    stdout = "",
                    stderr = "Command timed out after ${timeoutSeconds}s inside sandbox.",
                    durationMs = System.currentTimeMillis() - startMs
                )
            }

            val stdout = process.inputStream.bufferedReader().use { it.readText() }.take(MAX_OUTPUT_CHARS)
            val stderr = process.errorStream.bufferedReader().use { it.readText() }.take(MAX_OUTPUT_CHARS)
            TerminalResult(
                command = trimmed,
                exitCode = process.exitValue(),
                stdout = stdout,
                stderr = stderr,
                durationMs = System.currentTimeMillis() - startMs
            )
        }.getOrElse { err ->
            TerminalResult(
                command = trimmed,
                exitCode = -1,
                stdout = "",
                stderr = err.message ?: "Shell execution error",
                durationMs = System.currentTimeMillis() - startMs
            )
        }
    }

    companion object {
        private const val MAX_OUTPUT_CHARS = 24_000
    }
}
