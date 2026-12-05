package com.example.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.ThemePreference
import com.example.engine.llm.TokenPoolCalculator
import com.example.ui.components.ExpressiveMascotAvatar
import com.example.ui.components.ExpressiveMascotSelectorGrid
import com.example.ui.components.MascotMood
import com.example.ui.components.SoftCloverShape
import com.example.ui.components.expressiveSpringPress
import com.example.ui.theme.*
import com.example.viewmodel.BuildMode
import com.example.viewmodel.DevPilotViewModel
import com.example.viewmodel.HubSubTab
import com.example.viewmodel.MainDestination

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaunchpadScreen(
    viewModel: DevPilotViewModel,
    onOpenDrawer: () -> Unit,
    onSelectMode: (BuildMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalExpressiveDark.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()

    var showInstallRepoDialog by remember { mutableStateOf(false) }
    var showMascotPickerSheet by remember { mutableStateOf(false) }
    var repoUrlInput by remember { mutableStateOf("") }

    val poolSummary = remember(providers) {
        TokenPoolCalculator.computeUnifiedPool(providers) { prov ->
            viewModel.container.secretVault.hasSecret(prov.secretRef)
        }
    }
    val enabledSkillsCount = remember(skills) { skills.count { it.enabled } }
    val activeConnectorsCount = remember(mcpServers) { mcpServers.count { it.enabled } }

    val menuInteraction = remember { MutableInteractionSource() }
    val themeInteraction = remember { MutableInteractionSource() }
    val settingsInteraction = remember { MutableInteractionSource() }
    val mascotInteraction = remember { MutableInteractionSource() }
    val importInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
    ) {
        // Authentic Material 3 Expressive Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onOpenDrawer,
                interactionSource = menuInteraction,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .size(48.dp)
                    .expressiveSpringPress(menuInteraction, 0.92f)
                    .testTag("launchpad_menu_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Menu,
                        contentDescription = "Open side panel",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Tonal Token Pool Pill (zero neon outlines)
                Surface(
                    onClick = {
                        viewModel.selectTab(MainDestination.HUB)
                        viewModel.selectHubTab(HubSubTab.PROVIDERS)
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.height(44.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    if (poolSummary.connectedCount > 0) EmeraldSuccess
                                    else MaterialTheme.colorScheme.primary
                                )
                        )
                        Text(
                            text = if (poolSummary.connectedCount > 0) {
                                "${TokenPoolCalculator.formatCompact(poolSummary.totalRemainingTokens)} Pool"
                            } else {
                                "Add API Key"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }

                // 1-Tap Expressive Light / Velvet Plum Dark Toggle
                Surface(
                    onClick = {
                        val nextTheme = if (isDark) ThemePreference.LIGHT else ThemePreference.DARK
                        viewModel.setThemePreference(nextTheme)
                    },
                    interactionSource = themeInteraction,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(44.dp)
                        .expressiveSpringPress(themeInteraction, 0.90f)
                        .testTag("launchpad_theme_toggle_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = if (isDark) "Switch to Expressive Light" else "Switch to Velvet Plum Dark",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Settings Button
                Surface(
                    onClick = { viewModel.selectTab(MainDestination.HUB) },
                    interactionSource = settingsInteraction,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .size(44.dp)
                        .expressiveSpringPress(settingsInteraction, 0.90f)
                        .testTag("launchpad_settings_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Settings & Hub",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Centered Interactive Mascot Hero Section
            item {
                Column(
                    modifier = Modifier
                        .widthIn(max = 580.dp)
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .expressiveSpringPress(mascotInteraction, 0.92f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = mascotInteraction,
                                indication = null,
                                onClick = { showMascotPickerSheet = true }
                            )
                            .testTag("launchpad_mascot_picker_trigger")
                    ) {
                        ExpressiveMascotAvatar(
                            mascot = prefs.mascotStyle,
                            mood = MascotMood.GREETING,
                            size = 92.dp,
                            showScallopBackdrop = true
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    // Tactile Buddy Pill showing active mascot
                    Surface(
                        onClick = { showMascotPickerSheet = true },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "${prefs.mascotStyle.label} · Tap to switch buddy",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "What would you like to build?",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 35.sp,
                            letterSpacing = (-0.5).sp
                        ),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    Spacer(Modifier.height(6.dp))

                    Text(
                        text = "$enabledSkillsCount skills · $activeConnectorsCount connectors · GitHub & HuggingFace ready",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Continue Active Chat Giant Expressive Pill when conversation exists
            if (messages.isNotEmpty()) {
                item {
                    val resumeInteraction = remember { MutableInteractionSource() }
                    Button(
                        onClick = { viewModel.selectTab(MainDestination.CHAT) },
                        interactionSource = resumeInteraction,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                        modifier = Modifier
                            .expressiveSpringPress(resumeInteraction)
                            .testTag("resume_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Forum,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Continue Active Chat (${messages.size})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 4 Authentic Material 3 Expressive Tonal Color-Block Mode Cards with Watermarks
            item {
                Column(
                    modifier = Modifier
                        .widthIn(max = 580.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ExpressiveWatermarkModeCard(
                        title = "Android App",
                        subtitle = "Live phone preview right in chat + 1-Click APK build",
                        badge = "Preview + APK",
                        icon = Icons.Rounded.Android,
                        watermarkRes = R.drawable.img_mode_android_1796462543668,
                        palette = ExpressiveCardPalettes.androidCard(isDark),
                        isDark = isDark,
                        testTagName = "mode_card_android_app",
                        onClick = { onSelectMode(BuildMode.ANDROID_APP) }
                    )

                    ExpressiveWatermarkModeCard(
                        title = "Web App & Games",
                        subtitle = "Interactive UIs & HTML5 games with Chrome & Fullscreen play",
                        badge = "Live Sandbox",
                        icon = Icons.Rounded.SportsEsports,
                        watermarkRes = R.drawable.img_mode_web_game_1796462545258,
                        palette = ExpressiveCardPalettes.webGameCard(isDark),
                        isDark = isDark,
                        testTagName = "mode_card_web_app",
                        onClick = { onSelectMode(BuildMode.WEB_APP) }
                    )

                    ExpressiveWatermarkModeCard(
                        title = "Stickman Video Studio",
                        subtitle = "AI script, Cartesia voiceover, on-device MP4 & YouTube upload",
                        badge = "Zero-Token MP4",
                        icon = Icons.Rounded.MovieCreation,
                        watermarkRes = R.drawable.img_mode_stickman_video_1796462546486,
                        palette = ExpressiveCardPalettes.videoStudioCard(isDark),
                        isDark = isDark,
                        testTagName = "mode_card_video_studio",
                        onClick = { onSelectMode(BuildMode.VIDEO_STUDIO) }
                    )

                    ExpressiveWatermarkModeCard(
                        title = "Research, Skills & Repos",
                        subtitle = "Web, YouTube & Reddit reach + GitHub & HuggingFace skills",
                        badge = "Agent-Reach",
                        icon = Icons.Rounded.Hub,
                        watermarkRes = R.drawable.img_mode_research_repos_1796462546127,
                        palette = ExpressiveCardPalettes.researchCard(isDark),
                        isDark = isDark,
                        testTagName = "mode_card_research",
                        onClick = { onSelectMode(BuildMode.AGENT_RESEARCH) }
                    )
                }
            }

            // Aligned Universal Importer Card (Pure Tonal M3 Expressive Card, Zero Neon Border)
            item {
                Surface(
                    onClick = { showInstallRepoDialog = true },
                    interactionSource = importInteraction,
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .widthIn(max = 580.dp)
                        .fillMaxWidth()
                        .expressiveSpringPress(importInteraction)
                        .testTag("launchpad_install_repo_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(SoftCloverShape())
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Import GitHub, HuggingFace or Skill",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Works automatically across every mode & chat box",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Import URL",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    // Companion Mascot Picker Modal Bottom Sheet
    if (showMascotPickerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMascotPickerSheet = false },
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Choose your DevPilot buddy",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Your companion adapts its mood for every mode and animates live while building.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                ExpressiveMascotSelectorGrid(
                    selectedMascot = prefs.mascotStyle,
                    onSelectMascot = { chosen ->
                        viewModel.setMascotStyle(chosen)
                        showMascotPickerSheet = false
                    }
                )
            }
        }
    }

    if (showInstallRepoDialog) {
        AlertDialog(
            onDismissRequest = { showInstallRepoDialog = false },
            shape = RoundedCornerShape(32.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "Import Repo or Skill",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Paste any GitHub repo, HuggingFace model/space/dataset URL, or Claude Skill link. DevPilot will absorb it immediately for all chats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = repoUrlInput,
                        onValueChange = { repoUrlInput = it },
                        label = { Text("GitHub / HuggingFace / Skill URL") },
                        placeholder = { Text("https://github.com/... or https://huggingface.co/...") },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (repoUrlInput.isNotBlank()) {
                            viewModel.installSkillOrMcpFromUrl(repoUrlInput.trim())
                            repoUrlInput = ""
                            showInstallRepoDialog = false
                        }
                    },
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text("Import & Use", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showInstallRepoDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Authentic Material 3 Expressive Tonal Color-Block Mode Card:
 * - Zero thin neon borders; pure vibrant pastel (Light) / matte velvet tonal blocks (Dark)
 * - Soft right-aligned watermark illustration (জল ছাপ) seamlessly faded into the tonal card surface
 * - Tactile spring bounce animation on press + chunky rounded typography & pill badge
 */
@Composable
private fun ExpressiveWatermarkModeCard(
    title: String,
    subtitle: String,
    badge: String,
    icon: ImageVector,
    @DrawableRes watermarkRes: Int,
    palette: ExpressiveTonalCardPalette,
    isDark: Boolean,
    testTagName: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(30.dp),
        color = palette.container,
        modifier = Modifier
            .fillMaxWidth()
            .height(142.dp)
            .expressiveSpringPress(interactionSource, pressedScale = 0.965f)
            .testTag(testTagName)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Layer 1: Watermark-style visual artwork (জল ছাপ) anchored right
            Image(
                painter = painterResource(id = watermarkRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.CenterEnd,
                alpha = if (isDark) 0.56f else 0.28f,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(0.54f)
            )

            // Layer 2: Smooth tonal horizontal blend so left typography is 100% crisp and right watermark melts naturally
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to palette.container,
                            0.46f to palette.container,
                            0.72f to palette.container.copy(alpha = if (isDark) 0.42f else 0.35f),
                            1.0f to palette.container.copy(alpha = if (isDark) 0.10f else 0.08f)
                        )
                    )
            )

            // Layer 3: Crisp vertically-balanced text column on the left
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(0.72f)
                    .padding(start = 20.dp, top = 16.dp, bottom = 16.dp, end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                // Expressive Pill Badge with Rounded Icon
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = palette.pillBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = palette.pillText,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.pillText,
                            maxLines = 1
                        )
                    }
                }

                // Chunky Outfit Title
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        letterSpacing = (-0.3).sp
                    ),
                    color = palette.titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Clean 2-Line Subtitle
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        lineHeight = 17.sp
                    ),
                    color = palette.subtitleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Layer 4: Playful Tonal Action Button tucked neatly at bottom-right
            Surface(
                shape = CircleShape,
                color = palette.actionBg,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp)
                    .size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Open $title",
                        tint = palette.actionIcon,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}
