package com.example.engine.sandbox

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

data class ApkInspectionReport(
    val fileName: String,
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val detectedStack: String,
    val permissions: List<String>,
    val activities: List<String>,
    val services: List<String>,
    val layoutResources: List<String>,
    val assetFiles: List<String>,
    val nativeLibs: List<String>,
    val appClassNames: List<String>,
    val discoveredEndpoints: List<String>,
    val markdownSummary: String
)

/**
 * Pure-Kotlin, strictly static (read-only) APK & Archive Inspector.
 * Extracts package metadata, manifest components, permissions, resources, assets, framework stack,
 * and static DEX class/URL strings without ever loading or executing binary code.
 */
class ApkInspector(private val context: Context) {

    suspend fun inspectApk(apkFile: File): Result<ApkInspectionReport> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkFile.exists() && apkFile.isFile) { "APK file not found: ${apkFile.name}" }

            // 1. Read Android Manifest metadata safely via PackageManager (static archive parse)
            val pm = context.packageManager
            val flags = PackageManager.GET_ACTIVITIES or
                PackageManager.GET_PERMISSIONS or
                PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }

            val packageName = pkgInfo?.packageName ?: "unknown.package"
            val versionName = pkgInfo?.versionName ?: "1.0"
            val appLabel = pkgInfo?.applicationInfo?.let { info ->
                info.sourceDir = apkFile.absolutePath
                info.publicSourceDir = apkFile.absolutePath
                runCatching { pm.getApplicationLabel(info).toString() }.getOrNull()
            } ?: apkFile.nameWithoutExtension

            val permissions = pkgInfo?.requestedPermissions?.toList().orEmpty().sorted()
            val activities = pkgInfo?.activities?.map { it.name }.orEmpty().sorted()
            val services = pkgInfo?.services?.map { it.name }.orEmpty().sorted()

            // 2. Static ZIP entry structure & asset/framework analysis
            val layouts = mutableListOf<String>()
            val assets = mutableListOf<String>()
            val nativeLibs = mutableListOf<String>()
            val assetPreviews = mutableListOf<String>()
            val dexClasses = LinkedHashSet<String>()
            val endpoints = LinkedHashSet<String>()
            var totalEntries = 0
            var hasCompose = false
            var hasFlutter = false
            var hasReactNative = false
            var hasKotlin = false

            ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    totalEntries++
                    val name = entry.name
                    when {
                        name.startsWith("res/layout") && name.endsWith(".xml") -> layouts.add(name.substringAfterLast("/"))
                        name.startsWith("assets/") && !entry.isDirectory -> {
                            assets.add(name.removePrefix("assets/"))
                            if (name.contains("index.android.bundle")) hasReactNative = true
                            if ((name.endsWith(".json") || name.endsWith(".html") || name.endsWith(".txt")) &&
                                entry.size in 1..4096 && assetPreviews.size < 4
                            ) {
                                runCatching {
                                    val txt = zip.getInputStream(entry).bufferedReader().use { it.readText() }.take(400)
                                    assetPreviews.add("### $name\n```\n$txt\n```")
                                }
                            }
                        }
                        name.startsWith("lib/") && name.endsWith(".so") -> {
                            nativeLibs.add(name.removePrefix("lib/"))
                            if (name.contains("libflutter.so")) hasFlutter = true
                            if (name.contains("libreactnative")) hasReactNative = true
                        }
                        name.startsWith("kotlin/") || name.endsWith(".kotlin_builtins") -> hasKotlin = true
                        name.startsWith("META-INF/androidx.compose") -> hasCompose = true
                    }

                    // 3. Static read-only DEX descriptor & URL scan (first 2 dex files, capped at 3MB each)
                    if (name == "classes.dex" || name == "classes2.dex") {
                        runCatching {
                            val bytes = zip.getInputStream(entry).use { readCapped(it, 3_000_000) }
                            scanDexStrings(bytes, packageName, dexClasses, endpoints)
                        }
                    }
                }
            }

            if (dexClasses.any { it.contains("compose", ignoreCase = true) }) hasCompose = true

            val stack = buildList {
                if (hasFlutter) add("Flutter")
                if (hasReactNative) add("React Native")
                if (hasCompose) add("Jetpack Compose")
                if (hasKotlin) add("Kotlin")
                if (isEmpty()) add("Android Java/XML")
            }.joinToString(" + ")

            val markdown = buildString {
                appendLine("# Static APK Reverse-Engineering Report: ${apkFile.name}")
                appendLine()
                appendLine("## 1. Identity & Tech Stack")
                appendLine("- **App Name**: $appLabel")
                appendLine("- **Package Name**: `$packageName`")
                appendLine("- **Version**: `$versionName`")
                appendLine("- **Detected Stack**: $stack")
                appendLine("- **Archive Size**: ${apkFile.length() / 1024} KB ($totalEntries entries)")
                appendLine()
                appendLine("## 2. Screens / Activities (${activities.size})")
                if (activities.isEmpty()) appendLine("- (none declared)") else activities.take(25).forEach { appendLine("- `$it`") }
                appendLine()
                appendLine("## 3. Permissions (${permissions.size})")
                if (permissions.isEmpty()) appendLine("- (none)") else permissions.take(30).forEach { appendLine("- `$it`") }
                appendLine()
                if (services.isNotEmpty()) {
                    appendLine("## 4. Background Services (${services.size})")
                    services.take(15).forEach { appendLine("- `$it`") }
                    appendLine()
                }
                if (dexClasses.isNotEmpty()) {
                    appendLine("## 5. Key App Classes & Modules (${dexClasses.size} sampled)")
                    dexClasses.take(45).forEach { appendLine("- `$it`") }
                    appendLine()
                }
                if (endpoints.isNotEmpty()) {
                    appendLine("## 6. Discovered API / Web Endpoints (${endpoints.size})")
                    endpoints.take(20).forEach { appendLine("- `$it`") }
                    appendLine()
                }
                if (layouts.isNotEmpty()) {
                    appendLine("## 7. XML Layouts (${layouts.size})")
                    appendLine(layouts.take(25).joinToString(", "))
                    appendLine()
                }
                if (assets.isNotEmpty()) {
                    appendLine("## 8. Bundled Assets (${assets.size})")
                    appendLine(assets.take(25).joinToString(", "))
                    appendLine()
                }
                if (nativeLibs.isNotEmpty()) {
                    appendLine("## 9. Native Libraries (${nativeLibs.size})")
                    appendLine(nativeLibs.take(15).joinToString(", "))
                    appendLine()
                }
                if (assetPreviews.isNotEmpty()) {
                    appendLine("## 10. Readable Asset Previews")
                    assetPreviews.forEach { appendLine(it) }
                }
            }

            ApkInspectionReport(
                fileName = apkFile.name,
                packageName = packageName,
                appLabel = appLabel,
                versionName = versionName,
                detectedStack = stack,
                permissions = permissions,
                activities = activities,
                services = services,
                layoutResources = layouts.take(30),
                assetFiles = assets.take(30),
                nativeLibs = nativeLibs.take(20),
                appClassNames = dexClasses.take(50),
                discoveredEndpoints = endpoints.take(20),
                markdownSummary = markdown
            )
        }
    }

    /**
     * Extracts readable ASCII class descriptors matching the app's package prefix
     * and HTTPS endpoints from DEX bytes purely statically (read-only byte scan).
     */
    private fun scanDexStrings(
        bytes: ByteArray,
        packageName: String,
        outClasses: MutableSet<String>,
        outEndpoints: MutableSet<String>
    ) {
        val pkgPrefix = if (packageName.contains(".")) {
            "L" + packageName.split(".").take(2).joinToString("/") + "/"
        } else {
            ""
        }
        val sb = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 32..126) {
                sb.append(c.toChar())
            } else {
                if (sb.length >= 10) {
                    val token = sb.toString()
                    if (outClasses.size < 60 && pkgPrefix.isNotEmpty() && token.startsWith(pkgPrefix) && token.endsWith(";")) {
                        val cleaned = token.removePrefix("L").removeSuffix(";").replace('/', '.')
                        if (!cleaned.contains("$$") && !cleaned.endsWith("Kt")) {
                            outClasses.add(cleaned)
                        }
                    } else if (outEndpoints.size < 25 && (token.startsWith("https://") || token.startsWith("http://"))) {
                        val url = token.takeWhile { !it.isWhitespace() && it != '"' && it != '\'' && it != '<' }
                        if (url.length in 12..140 &&
                            !url.contains("schemas.android.com") &&
                            !url.contains("www.w3.org") &&
                            !url.contains("apache.org")
                        ) {
                            outEndpoints.add(url)
                        }
                    }
                }
                sb.clear()
            }
        }
    }

    private fun readCapped(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buf.size, maxBytes - total)
            val n = input.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }
}
