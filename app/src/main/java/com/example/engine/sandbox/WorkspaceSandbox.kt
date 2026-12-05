package com.example.engine.sandbox

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class WorkspaceFileItem(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val isDirectory: Boolean
)

/**
 * Strictly confined on-device file sandbox, native PDF publisher, ZIP packager,
 * and Android Compose + GitHub Actions APK project scaffolder.
 */
class WorkspaceSandbox(private val context: Context) {

    private val workspacesBase: File = File(context.filesDir, "workspaces").apply { mkdirs() }
    private val exportsBase: File = File(context.filesDir, "exports").apply { mkdirs() }

    fun getWorkspaceRoot(projectDirName: String): File {
        val safeName = sanitizeSegment(projectDirName).ifBlank { "default_workspace" }
        return File(workspacesBase, safeName).apply { mkdirs() }
    }

    /**
     * Resolves a relative path strictly inside the project workspace directory.
     * Prevents directory traversal (../ or symlink escapes).
     */
    fun resolveSafeFile(projectDirName: String, relativePath: String): File {
        val root = getWorkspaceRoot(projectDirName).canonicalFile
        val cleanRel = relativePath.trim().removePrefix("/")
        require(cleanRel.isNotBlank()) { "Relative path cannot be empty" }
        val target = File(root, cleanRel).canonicalFile
        val rootPrefix = root.path + File.separator
        require(target.path.startsWith(rootPrefix) || target.path == root.path) {
            "Access denied: path escapes workspace sandbox ($relativePath)"
        }
        return target
    }

    suspend fun listFiles(projectDirName: String): List<WorkspaceFileItem> = withContext(Dispatchers.IO) {
        val root = getWorkspaceRoot(projectDirName).canonicalFile
        val rootPrefix = root.path + File.separator
        val result = mutableListOf<WorkspaceFileItem>()
        root.walkTopDown()
            .filter { it != root }
            .forEach { file ->
                val rel = file.canonicalPath.removePrefix(rootPrefix)
                result.add(
                    WorkspaceFileItem(
                        relativePath = rel,
                        name = file.name,
                        sizeBytes = if (file.isFile) file.length() else 0L,
                        lastModified = file.lastModified(),
                        isDirectory = file.isDirectory
                    )
                )
            }
        result.sortedWith(compareBy<WorkspaceFileItem> { !it.isDirectory }.thenBy { it.relativePath.lowercase() })
    }

    suspend fun readFile(projectDirName: String, relativePath: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val file = resolveSafeFile(projectDirName, relativePath)
            require(file.exists() && file.isFile) { "File not found: $relativePath" }
            file.readText(Charsets.UTF_8)
        }
    }

    suspend fun writeFile(projectDirName: String, relativePath: String, content: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = resolveSafeFile(projectDirName, relativePath)
                file.parentFile?.mkdirs()
                file.writeText(content, Charsets.UTF_8)
                file
            }
        }

    suspend fun deleteFile(projectDirName: String, relativePath: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = resolveSafeFile(projectDirName, relativePath)
                if (file.isDirectory) file.deleteRecursively() else file.delete()
            }
        }

    /**
     * Copies a user-selected document or APK from Android's Storage Access Framework (SAF)
     * strictly inside the active workspace's attachments/ folder (zero storage permissions needed).
     */
    suspend fun importDocumentUri(
        projectDirName: String,
        uri: Uri,
        rawDisplayName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = rawDisplayName.trim()
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "attachment_${System.currentTimeMillis()}" }
                .take(72)
            val relPath = "attachments/$cleanName"
            val destFile = resolveSafeFile(projectDirName, relPath)
            destFile.parentFile?.mkdirs()

            val maxBytes = 64L * 1024L * 1024L // 64 MB cap for mobile safety
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(16_384)
                    var copied = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        copied += n
                        require(copied <= maxBytes) { "Attached file exceeds 64 MB local sandbox limit" }
                        output.write(buffer, 0, n)
                    }
                }
            } ?: throw IllegalStateException("Unable to read selected file")
            relPath
        }
    }

    fun isImagePath(path: String): Boolean {
        val lower = path.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp")
    }

    /**
     * Decodes a sandbox image safely, downscales to max 1280px longest edge, and encodes as JPEG Base64
     * for direct multimodal Vision LLM inspection (OpenAI, Anthropic, Gemini, Ollama Vision).
     */
    suspend fun encodeImageForVision(
        projectDirName: String,
        relativePath: String
    ): com.example.engine.llm.LlmImageAttachment? = withContext(Dispatchers.IO) {
        runCatching {
            val file = resolveSafeFile(projectDirName, relativePath)
            if (!file.exists() || !file.isFile) return@runCatching null

            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sampleSize = 1
            val maxDim = 1280
            while ((bounds.outWidth / sampleSize) > maxDim * 2 || (bounds.outHeight / sampleSize) > maxDim * 2) {
                sampleSize *= 2
            }

            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
            val longest = maxOf(decoded.width, decoded.height)
            val scaled = if (longest > maxDim) {
                val scale = maxDim.toFloat() / longest.toFloat()
                val w = (decoded.width * scale).toInt().coerceAtLeast(1)
                val h = (decoded.height * scale).toInt().coerceAtLeast(1)
                android.graphics.Bitmap.createScaledBitmap(decoded, w, h, true).also {
                    if (it != decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val baos = java.io.ByteArrayOutputStream()
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, baos)
            scaled.recycle()
            val b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
            com.example.engine.llm.LlmImageAttachment(mimeType = "image/jpeg", base64Data = b64)
        }.getOrNull()
    }

    suspend fun collectTextFiles(projectDirName: String, maxFiles: Int = 40): Map<String, String> =
        withContext(Dispatchers.IO) {
            val root = getWorkspaceRoot(projectDirName).canonicalFile
            val rootPrefix = root.path + File.separator
            val map = LinkedHashMap<String, String>()
            root.walkTopDown()
                .filter { it.isFile && it.length() <= 250_000L && !it.name.endsWith(".pdf") && !it.name.endsWith(".zip") }
                .take(maxFiles)
                .forEach { file ->
                    val rel = file.canonicalPath.removePrefix(rootPrefix)
                    runCatching { map[rel] = file.readText(Charsets.UTF_8) }
                }
            map
        }

    /**
     * Generates a genuine multi-page native Android PDF document from structured markdown/text.
     */
    suspend fun generatePdf(
        projectDirName: String,
        fileName: String,
        title: String,
        bodyContent: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanFileName = sanitizeSegment(fileName.removeSuffix(".pdf")).ifBlank { "devpilot_document" } + ".pdf"
            val outputFile = resolveSafeFile(projectDirName, "exports/$cleanFileName")
            outputFile.parentFile?.mkdirs()

            val pdf = PdfDocument()
            val pageWidth = 595 // A4 points
            val pageHeight = 842
            val margin = 44f
            val contentWidth = pageWidth - (margin * 2)

            val headerBgPaint = Paint().apply { color = Color.parseColor("#0F172A") }
            val accentPaint = Paint().apply { color = Color.parseColor("#2563EB") }
            val headerTitlePaint = Paint().apply {
                color = Color.WHITE
                textSize = 18f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isAntiAlias = true
            }
            val headerSubPaint = Paint().apply {
                color = Color.parseColor("#CBD5E1")
                textSize = 9.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                isAntiAlias = true
            }
            val h1Paint = Paint().apply {
                color = Color.parseColor("#0F172A")
                textSize = 14f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isAntiAlias = true
            }
            val h2Paint = Paint().apply {
                color = Color.parseColor("#1D4ED8")
                textSize = 12f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isAntiAlias = true
            }
            val bodyPaint = Paint().apply {
                color = Color.parseColor("#1E293B")
                textSize = 10.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                isAntiAlias = true
            }
            val codePaint = Paint().apply {
                color = Color.parseColor("#0F172A")
                textSize = 9.2f
                typeface = Typeface.MONOSPACE
                isAntiAlias = true
            }
            val footerPaint = Paint().apply {
                color = Color.parseColor("#64748B")
                textSize = 8.5f
                isAntiAlias = true
            }

            var pageNumber = 1
            var pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            var page = pdf.startPage(pageInfo)
            var canvas = page.canvas

            // Draw page 1 executive header
            canvas.drawRect(0f, 0f, pageWidth.toFloat(), 86f, headerBgPaint)
            canvas.drawRect(0f, 82f, pageWidth.toFloat(), 86f, accentPaint)
            canvas.drawText(title.take(58), margin, 42f, headerTitlePaint)
            val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            canvas.drawText("Generated locally by DevPilot Mobile  •  $dateStr", margin, 64f, headerSubPaint)

            var y = 114f
            var inCodeBlock = false

            fun startNextPage() {
                canvas.drawText("Page $pageNumber", pageWidth - margin - 38f, pageHeight - 22f, footerPaint)
                pdf.finishPage(page)
                pageNumber++
                pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                page = pdf.startPage(pageInfo)
                canvas = page.canvas
                y = margin + 12f
            }

            val rawLines = bodyContent.replace("\r\n", "\n").split("\n")
            for (rawLine in rawLines) {
                val trimmed = rawLine.trim()
                if (trimmed.startsWith("```")) {
                    inCodeBlock = !inCodeBlock
                    y += 4f
                    continue
                }
                if (trimmed.isEmpty()) {
                    y += 9f
                    if (y > pageHeight - 54f) startNextPage()
                    continue
                }

                val (paint, text, leftOffset, lineSpacing) = when {
                    inCodeBlock -> Quad(codePaint, rawLine, margin + 8f, 13.5f)
                    trimmed.startsWith("# ") -> {
                        y += 6f
                        Quad(h1Paint, trimmed.removePrefix("# "), margin, 19f)
                    }
                    trimmed.startsWith("## ") || trimmed.startsWith("### ") -> {
                        y += 4f
                        Quad(h2Paint, trimmed.trimStart('#', ' '), margin, 17f)
                    }
                    trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                        Quad(bodyPaint, "• " + trimmed.drop(2), margin + 10f, 15f)
                    }
                    else -> Quad(bodyPaint, trimmed.replace("**", ""), margin, 15f)
                }

                val wrapped = wrapText(text, paint, contentWidth - (leftOffset - margin))
                for (line in wrapped) {
                    if (y > pageHeight - 52f) {
                        startNextPage()
                    }
                    canvas.drawText(line, leftOffset, y, paint)
                    y += lineSpacing
                }
            }

            canvas.drawText("Page $pageNumber", pageWidth - margin - 38f, pageHeight - 22f, footerPaint)
            pdf.finishPage(page)

            FileOutputStream(outputFile).use { fos ->
                pdf.writeTo(fos)
            }
            pdf.close()

            // Mirror copy in exports folder for easy sharing
            val exportMirror = File(exportsBase, cleanFileName)
            outputFile.copyTo(exportMirror, overwrite = true)
            outputFile
        }
    }

    /**
     * Scaffolds a build-ready Android Jetpack Compose project + automated GitHub Actions APK pipeline.
     */
    suspend fun scaffoldAndroidApkProject(
        projectDirName: String,
        appName: String,
        packageName: String,
        mainActivityCode: String? = null
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPkg = packageName.lowercase()
                .replace(Regex("[^a-z0-9.]"), "")
                .ifBlank { "com.devpilot.generatedapp" }
            val pkgPath = cleanPkg.replace('.', '/')
            val cleanAppName = appName.trim().ifBlank { "DevPilot App" }

            val defaultMainActivity = mainActivityCode?.takeIf { it.isNotBlank() } ?: """
                package $cleanPkg

                import android.os.Bundle
                import androidx.activity.ComponentActivity
                import androidx.activity.compose.setContent
                import androidx.activity.enableEdgeToEdge
                import androidx.compose.foundation.layout.*
                import androidx.compose.material3.*
                import androidx.compose.runtime.*
                import androidx.compose.ui.Alignment
                import androidx.compose.ui.Modifier
                import androidx.compose.ui.unit.dp

                class MainActivity : ComponentActivity() {
                    override fun onCreate(savedInstanceState: Bundle?) {
                        super.onCreate(savedInstanceState)
                        enableEdgeToEdge()
                        setContent {
                            MaterialTheme {
                                Surface(modifier = Modifier.fillMaxSize()) {
                                    var count by remember { mutableIntStateOf(0) }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(24.dp),
                                        verticalArrangement = Arrangement.Center,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("$cleanAppName", style = MaterialTheme.typography.headlineMedium)
                                        Spacer(Modifier.height(12.dp))
                                        Text("Generated by DevPilot Mobile", style = MaterialTheme.typography.bodyMedium)
                                        Spacer(Modifier.height(24.dp))
                                        Button(onClick = { count++ }) {
                                            Text("Tapped ${'$'}count times")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            """.trimIndent()

            val files = mapOf(
                "settings.gradle.kts" to """
                    pluginManagement {
                        repositories { google(); mavenCentral(); gradlePluginPortal() }
                    }
                    dependencyResolutionManagement {
                        repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                        repositories { google(); mavenCentral() }
                    }
                    rootProject.name = "$cleanAppName"
                    include(":app")
                """.trimIndent(),
                "build.gradle.kts" to """
                    plugins {
                        id("com.android.application") version "8.7.3" apply false
                        id("org.jetbrains.kotlin.android") version "2.1.0" apply false
                        id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
                    }
                """.trimIndent(),
                "app/build.gradle.kts" to """
                    plugins {
                        id("com.android.application")
                        id("org.jetbrains.kotlin.android")
                        id("org.jetbrains.kotlin.plugin.compose")
                    }
                    android {
                        namespace = "$cleanPkg"
                        compileSdk = 35
                        defaultConfig {
                            applicationId = "$cleanPkg"
                            minSdk = 24
                            targetSdk = 35
                            versionCode = 1
                            versionName = "1.0"
                        }
                        compileOptions {
                            sourceCompatibility = JavaVersion.VERSION_17
                            targetCompatibility = JavaVersion.VERSION_17
                        }
                        kotlinOptions { jvmTarget = "17" }
                        buildFeatures { compose = true }
                    }
                    dependencies {
                        implementation(platform("androidx.compose:compose-bom:2024.12.01"))
                        implementation("androidx.activity:activity-compose:1.9.3")
                        implementation("androidx.compose.material3:material3")
                        implementation("androidx.compose.ui:ui")
                    }
                """.trimIndent(),
                "app/src/main/AndroidManifest.xml" to """
                    <?xml version="1.0" encoding="utf-8"?>
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                        <application
                            android:label="$cleanAppName"
                            android:theme="@android:style/Theme.Material.Light.NoActionBar">
                            <activity
                                android:name=".MainActivity"
                                android:exported="true">
                                <intent-filter>
                                    <action android:name="android.intent.action.MAIN" />
                                    <category android:name="android.intent.category.LAUNCHER" />
                                </intent-filter>
                            </activity>
                        </application>
                    </manifest>
                """.trimIndent(),
                "app/src/main/java/$pkgPath/MainActivity.kt" to defaultMainActivity,
                ".github/workflows/android-apk.yml" to """
                    name: Build Android APK

                    on:
                      push:
                        branches: [ "main" ]
                      workflow_dispatch:

                    jobs:
                      build-apk:
                        runs-on: ubuntu-latest
                        steps:
                          - name: Checkout repository
                            uses: actions/checkout@v4

                          - name: Set up JDK 17
                            uses: actions/setup-java@v4
                            with:
                              distribution: temurin
                              java-version: '17'

                          - name: Setup Gradle
                            uses: gradle/actions/setup-gradle@v4
                            with:
                              gradle-version: '8.11.1'

                          - name: Build Debug APK
                            run: gradle :app:assembleDebug

                          - name: Upload APK Artifact
                            uses: actions/upload-artifact@v4
                            with:
                              name: ${sanitizeSegment(cleanAppName)}-debug-apk
                              path: app/build/outputs/apk/debug/*.apk
                """.trimIndent(),
                "README.md" to """
                    # $cleanAppName

                    Scaffolded on Android by **DevPilot Mobile**.

                    ## Automated APK Build
                    Push this workspace to GitHub (via DevPilot Hub -> Deploy) to trigger `.github/workflows/android-apk.yml` and download the compiled `.apk` directly from GitHub Actions Artifacts.
                """.trimIndent()
            )

            val created = mutableListOf<String>()
            for ((path, text) in files) {
                writeFile(projectDirName, path, text).getOrThrow()
                created.add(path)
            }
            created
        }
    }

    suspend fun exportProjectZip(projectDirName: String, zipBaseName: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = getWorkspaceRoot(projectDirName).canonicalFile
                val rootPrefix = root.path + File.separator
                val cleanName = sanitizeSegment(zipBaseName).ifBlank { "workspace_export" } + ".zip"
                val outZip = File(exportsBase, cleanName)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                    root.walkTopDown().filter { it.isFile }.forEach { file ->
                        val entryName = file.canonicalPath.removePrefix(rootPrefix)
                        zos.putNextEntry(ZipEntry(entryName))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
                outZip
            }
        }

    fun getShareableUri(file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isEmpty()) return listOf("")
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        val current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current.clear()
                current.append(candidate)
            } else {
                if (current.isNotEmpty()) lines.add(current.toString())
                current.clear()
                current.append(word)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    private fun sanitizeSegment(raw: String): String {
        return raw.lowercase()
            .replace(Regex("[^a-z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(40)
    }

    private data class Quad(val paint: Paint, val text: String, val x: Float, val lineHeight: Float)
}
