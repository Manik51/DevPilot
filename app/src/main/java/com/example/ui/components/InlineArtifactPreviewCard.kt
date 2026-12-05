package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.ArtifactType
import com.example.ui.theme.EmeraldSuccess
import java.io.File

/**
 * Claude Artifacts / Google AI Studio-style Inline Interactive Preview Card.
 * Lets users interact with generated Login UIs, Websites, Games (like Bubble Shooter),
 * Android App Previews, and Stickman MP4 Videos directly inside Chat — plus
 * Fullscreen Play, Open in Chrome (127.0.0.1), Eruda Auto-Fix, 1-Click APK Build, and YouTube Upload.
 */
@Composable
fun InlineArtifactPreviewCard(
    artifactPath: String,
    artifactType: String,
    previewUrl: String?,
    localFile: File?,
    isAndroidAppPreview: Boolean,
    onOpenInChrome: (String) -> Unit,
    onOpenInSandbox: (String, String) -> Unit,
    onAutoFixError: (String) -> Unit,
    onBuildApkOneClick: () -> Unit,
    onUploadVideoToYouTube: (String) -> Unit,
    onShareFile: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showFullscreen by remember { mutableStateOf(false) }
    var erudaEnabled by remember { mutableStateOf(false) }
    var capturedRuntimeError by remember { mutableStateOf<String?>(null) }

    val isWebOrApp = artifactType == ArtifactType.WEBSITE.name ||
        (artifactType == ArtifactType.ANDROID_PROJECT.name && previewUrl != null)
    val isVideo = artifactPath.endsWith(".mp4", ignoreCase = true) || artifactType == "VIDEO_MP4"

    if (isVideo && localFile != null && localFile.exists()) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
            modifier = modifier.fillMaxWidth().testTag("inline_video_preview_card")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.MovieCreation, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                            }
                        }
                        Column {
                            Text("Stickman MP4 Ready", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(artifactPath, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = EmeraldSuccess.copy(alpha = 0.18f)
                    ) {
                        Text(
                            "Zero-Token Render",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldSuccess,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoPath(localFile.absolutePath)
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setOnPreparedListener { mp ->
                                    mp.isLooping = true
                                    start()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onUploadVideoToYouTube(artifactPath) },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Upload to YouTube")
                    }
                    FilledTonalButton(
                        onClick = { onShareFile(artifactPath, "video/mp4") },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save / Share MP4")
                    }
                }
            }
        }
        return
    }

    if (isWebOrApp && previewUrl != null) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            tonalElevation = 2.dp,
            modifier = modifier.fillMaxWidth().testTag("inline_live_preview_card")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Header strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(EmeraldSuccess)
                        )
                        Column {
                            Text(
                                text = if (isAndroidAppPreview) "Live Android App Preview" else "Live Interactive Preview",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = artifactPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = { erudaEnabled = !erudaEnabled },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Outlined.BugReport,
                                contentDescription = "Toggle Eruda DevTools",
                                tint = if (erudaEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { showFullscreen = true },
                            modifier = Modifier.size(36.dp).testTag("expand_preview_button")
                        ) {
                            Icon(
                                Icons.Outlined.OpenInFull,
                                contentDescription = "Fullscreen Preview",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Live interactive viewport (Phone-framed for Android Apps, crisp full-width for Web/Games)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isAndroidAppPreview) 400.dp else 330.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val frameModifier = if (isAndroidAppPreview) {
                        Modifier
                            .widthIn(max = 260.dp)
                            .fillMaxSize()
                            .clip(RoundedCornerShape(28.dp))
                            .background(Color(0xFF0E0914))
                            .padding(5.dp)
                            .clip(RoundedCornerShape(23.dp))
                    } else {
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp))
                    }

                    Box(modifier = frameModifier) {
                        LivePreviewWebView(
                            url = previewUrl,
                            injectEruda = erudaEnabled,
                            onRuntimeError = { err ->
                                if (capturedRuntimeError == null) capturedRuntimeError = err
                            }
                        )
                    }
                }

                // Automatic Eruda / Runtime Error Auto-Fix Bar
                if (capturedRuntimeError != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Runtime error: ${capturedRuntimeError?.take(60)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    val err = capturedRuntimeError.orEmpty()
                                    capturedRuntimeError = null
                                    onAutoFixError(err)
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Auto-Fix", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                // Expressive Action Pills: Fullscreen, Open in Chrome, Build APK, View Code
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showFullscreen = true },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("preview_play_fullscreen_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Fullscreen", style = MaterialTheme.typography.labelMedium)
                    }

                    FilledTonalButton(
                        onClick = { onOpenInChrome(previewUrl) },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("preview_open_browser_button")
                    ) {
                        Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open Browser", style = MaterialTheme.typography.labelMedium)
                    }

                    FilledTonalButton(
                        onClick = onBuildApkOneClick,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("preview_build_apk_button")
                    ) {
                        Icon(Icons.Filled.Android, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Build APK", style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = { onOpenInSandbox(artifactPath, artifactType) },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Code", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Fullscreen Interactive Play / App Test Dialog
        if (showFullscreen) {
            Dialog(
                onDismissRequest = { showFullscreen = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                IconButton(onClick = { showFullscreen = false }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Close fullscreen preview")
                                }
                                Text(
                                    text = artifactPath,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilledTonalButton(
                                    onClick = { onOpenInChrome(previewUrl) },
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Chrome")
                                }
                                Button(
                                    onClick = {
                                        showFullscreen = false
                                        onBuildApkOneClick()
                                    },
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Icon(Icons.Filled.Android, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("APK")
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            LivePreviewWebView(
                                url = previewUrl,
                                injectEruda = erudaEnabled,
                                onRuntimeError = { err ->
                                    if (capturedRuntimeError == null) capturedRuntimeError = err
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LivePreviewWebView(
    url: String,
    injectEruda: Boolean,
    onRuntimeError: (String) -> Unit
) {
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.mediaPlaybackRequiresUserGesture = false
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            onRuntimeError("${cm.message()} (line ${cm.lineNumber()})")
                        }
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        super.onPageFinished(view, loadedUrl)
                        if (injectEruda) {
                            view?.evaluateJavascript(
                                "(function(){if(!window.eruda){var s=document.createElement('script');s.src='https://cdn.jsdelivr.net/npm/eruda';s.onload=function(){eruda.init();};document.body.appendChild(s);}})();",
                                null
                            )
                        }
                    }
                }
                loadUrl(url)
            }
        },
        update = { webView ->
            if (webView.url != url) {
                webView.loadUrl(url)
            } else if (injectEruda) {
                webView.evaluateJavascript(
                    "(function(){if(!window.eruda){var s=document.createElement('script');s.src='https://cdn.jsdelivr.net/npm/eruda';s.onload=function(){eruda.init();};document.body.appendChild(s);}})();",
                    null
                )
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}
