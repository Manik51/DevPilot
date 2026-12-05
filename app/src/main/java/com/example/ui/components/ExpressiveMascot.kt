package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.local.MascotStyle
import com.example.ui.theme.*
import com.example.viewmodel.BuildMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class MascotMood {
    GREETING,
    ANDROID,
    WEB_GAME,
    VIDEO,
    RESEARCH,
    THINKING
}

fun BuildMode.toMascotMood(): MascotMood = when (this) {
    BuildMode.ANDROID_APP -> MascotMood.ANDROID
    BuildMode.WEB_APP -> MascotMood.WEB_GAME
    BuildMode.VIDEO_STUDIO -> MascotMood.VIDEO
    BuildMode.AGENT_RESEARCH -> MascotMood.RESEARCH
}

/**
 * AutoGPT-inspired Multi-Mood Animated Expressive Mascot Avatar.
 * Renders 4 selectable companion personalities (Byte, Pixel, Koko, Nova) with
 * smooth floating physics, blinking eyes, mode-aware accents, and thinking orbit animations.
 */
@Composable
fun ExpressiveMascotAvatar(
    mascot: MascotStyle,
    mood: MascotMood = MascotMood.GREETING,
    size: Dp = 84.dp,
    showScallopBackdrop: Boolean = true,
    modifier: Modifier = Modifier
) {
    val isDark = LocalExpressiveDark.current
    val transition = rememberInfiniteTransition(label = "mascot_anim")

    val bobPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (mood == MascotMood.THINKING) 1100 else 2600,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "mascot_bob"
    )

    val blinkPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mascot_blink"
    )

    val moodAccent = when (mood) {
        MascotMood.GREETING -> if (isDark) ExpressiveCoral else Color(0xFFFF6D7E)
        MascotMood.ANDROID -> if (isDark) ExpressiveCoral else Color(0xFFFF6D7E)
        MascotMood.WEB_GAME -> if (isDark) ExpressiveSky else Color(0xFF0EA5E9)
        MascotMood.VIDEO -> if (isDark) ExpressiveLavender else Color(0xFF633CE8)
        MascotMood.RESEARCH -> if (isDark) ExpressiveMint else Color(0xFF16B37C)
        MascotMood.THINKING -> if (isDark) ExpressiveCoral else Color(0xFF633CE8)
    }

    val backdropColor = when (mood) {
        MascotMood.GREETING -> MaterialTheme.colorScheme.primaryContainer
        MascotMood.ANDROID -> if (isDark) Color(0xFF5A1E35) else Color(0xFFFFD8DE)
        MascotMood.WEB_GAME -> if (isDark) Color(0xFF144259) else Color(0xFFC2EEFF)
        MascotMood.VIDEO -> if (isDark) Color(0xFF44236E) else Color(0xFFE5D6FF)
        MascotMood.RESEARCH -> if (isDark) Color(0xFF134538) else Color(0xFFC8F6E3)
        MascotMood.THINKING -> MaterialTheme.colorScheme.secondaryContainer
    }

    val mascotCanvas: @Composable () -> Unit = {
        val characterSize = if (showScallopBackdrop) size * 0.72f else size
        Canvas(modifier = Modifier.size(characterSize)) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val bobY = sin(bobPhase) * (h * if (mood == MascotMood.THINKING) 0.045f else 0.025f)
            val isBlinking = blinkPhase > 0.93f && mood != MascotMood.THINKING
            val eyeScanX = if (mood == MascotMood.THINKING) cos(bobPhase) * (w * 0.045f) else 0f

            val headBodyColor = when (mascot) {
                MascotStyle.BYTE -> Color(0xFFF7F1FF)
                MascotStyle.PIXEL -> Color(0xFFFFE5D9)
                MascotStyle.KOKO -> Color(0xFFE9DBFF)
                MascotStyle.NOVA -> Color(0xFFEAF7FF)
            }
            val darkInk = Color(0xFF230E38)
            val earColor = when (mascot) {
                MascotStyle.BYTE -> Color(0xFFBFA1FF)
                MascotStyle.PIXEL -> Color(0xFFFF7A85)
                MascotStyle.KOKO -> moodAccent
                MascotStyle.NOVA -> Color(0xFF633CE8)
            }

            // Orbiting thinking sparks
            if (mood == MascotMood.THINKING) {
                for (i in 0 until 3) {
                    val a = bobPhase + (i * 2.094f)
                    val sx = cx + cos(a) * (w * 0.44f)
                    val sy = cy + sin(a) * (h * 0.42f)
                    drawCircle(
                        color = if (i % 2 == 0) moodAccent else ExpressiveSky,
                        radius = w * 0.05f,
                        center = Offset(sx, sy)
                    )
                }
            }

            when (mascot) {
                MascotStyle.BYTE -> {
                    // AutoGPT Playful Cyber-Bot with chunky headphones + antenna sprout
                    drawArc(
                        color = earColor,
                        startAngle = 190f,
                        sweepAngle = 160f,
                        useCenter = false,
                        topLeft = Offset(cx - w * 0.38f, cy - h * 0.36f + bobY),
                        size = Size(w * 0.76f, h * 0.62f),
                        style = Stroke(width = w * 0.065f, cap = StrokeCap.Round)
                    )
                    // Antenna stem + glowing orb
                    drawLine(
                        color = moodAccent,
                        start = Offset(cx, cy - h * 0.28f + bobY),
                        end = Offset(cx, cy - h * 0.41f + bobY),
                        strokeWidth = w * 0.055f,
                        cap = StrokeCap.Round
                    )
                    drawCircle(
                        color = moodAccent,
                        radius = w * 0.075f,
                        center = Offset(cx, cy - h * 0.42f + bobY)
                    )
                    // Headphones earcups
                    drawRoundRect(
                        color = earColor,
                        topLeft = Offset(cx - w * 0.44f, cy - h * 0.08f + bobY),
                        size = Size(w * 0.14f, h * 0.28f),
                        cornerRadius = CornerRadius(w * 0.08f)
                    )
                    drawRoundRect(
                        color = earColor,
                        topLeft = Offset(cx + w * 0.30f, cy - h * 0.08f + bobY),
                        size = Size(w * 0.14f, h * 0.28f),
                        cornerRadius = CornerRadius(w * 0.08f)
                    )
                    // Plump squircle head
                    drawRoundRect(
                        color = headBodyColor,
                        topLeft = Offset(cx - w * 0.33f, cy - h * 0.27f + bobY),
                        size = Size(w * 0.66f, h * 0.62f),
                        cornerRadius = CornerRadius(w * 0.22f)
                    )
                    // Glowing M3 Expressive Gradient Visor
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(moodAccent, ExpressiveSky),
                            start = Offset(cx - w * 0.24f, cy - h * 0.12f + bobY),
                            end = Offset(cx + w * 0.24f, cy + h * 0.20f + bobY)
                        ),
                        topLeft = Offset(cx - w * 0.25f, cy - h * 0.13f + bobY),
                        size = Size(w * 0.50f, h * 0.34f),
                        cornerRadius = CornerRadius(w * 0.14f)
                    )
                    drawRoundRect(
                        color = darkInk,
                        topLeft = Offset(cx - w * 0.25f, cy - h * 0.13f + bobY),
                        size = Size(w * 0.50f, h * 0.34f),
                        cornerRadius = CornerRadius(w * 0.14f),
                        style = Stroke(width = w * 0.032f)
                    )
                }

                MascotStyle.PIXEL -> {
                    // Studio Cyber Fox with playful pointed ears
                    val leftEar = Path().apply {
                        moveTo(cx - w * 0.31f, cy - h * 0.10f + bobY)
                        lineTo(cx - w * 0.35f, cy - h * 0.42f + bobY)
                        lineTo(cx - w * 0.07f, cy - h * 0.24f + bobY)
                        close()
                    }
                    val rightEar = Path().apply {
                        moveTo(cx + w * 0.31f, cy - h * 0.10f + bobY)
                        lineTo(cx + w * 0.35f, cy - h * 0.42f + bobY)
                        lineTo(cx + w * 0.07f, cy - h * 0.24f + bobY)
                        close()
                    }
                    drawPath(leftEar, color = earColor)
                    drawPath(rightEar, color = earColor)
                    drawRoundRect(
                        color = headBodyColor,
                        topLeft = Offset(cx - w * 0.34f, cy - h * 0.26f + bobY),
                        size = Size(w * 0.68f, h * 0.60f),
                        cornerRadius = CornerRadius(w * 0.26f)
                    )
                    // Rosy fox cheeks
                    drawCircle(color = moodAccent.copy(alpha = 0.42f), radius = w * 0.075f, center = Offset(cx - w * 0.20f, cy + h * 0.14f + bobY))
                    drawCircle(color = moodAccent.copy(alpha = 0.42f), radius = w * 0.075f, center = Offset(cx + w * 0.20f, cy + h * 0.14f + bobY))
                }

                MascotStyle.KOKO -> {
                    // Expressive Bouncy Scallop-Blob Companion
                    val blobPath = Path()
                    val lobes = 8
                    val baseR = w * 0.35f
                    val amp = w * 0.045f
                    for (i in 0..72) {
                        val theta = (i / 72.0) * 2.0 * PI
                        val r = baseR + amp * cos(lobes * theta + bobPhase * 0.3).toFloat()
                        val x = cx + r * cos(theta).toFloat()
                        val y = cy + h * 0.02f + bobY + r * sin(theta).toFloat()
                        if (i == 0) blobPath.moveTo(x, y) else blobPath.lineTo(x, y)
                    }
                    blobPath.close()
                    drawPath(blobPath, color = headBodyColor)
                    drawCircle(color = moodAccent.copy(alpha = 0.38f), radius = w * 0.07f, center = Offset(cx - w * 0.19f, cy + h * 0.13f + bobY))
                    drawCircle(color = moodAccent.copy(alpha = 0.38f), radius = w * 0.07f, center = Offset(cx + w * 0.19f, cy + h * 0.13f + bobY))
                }

                MascotStyle.NOVA -> {
                    // Astro Visor Cat with starry halo ring
                    drawArc(
                        color = moodAccent,
                        startAngle = 200f,
                        sweepAngle = 140f,
                        useCenter = false,
                        topLeft = Offset(cx - w * 0.38f, cy - h * 0.46f + bobY),
                        size = Size(w * 0.76f, h * 0.24f),
                        style = Stroke(width = w * 0.045f, cap = StrokeCap.Round)
                    )
                    // Cute rounded cat ears
                    drawCircle(color = earColor, radius = w * 0.12f, center = Offset(cx - w * 0.24f, cy - h * 0.24f + bobY))
                    drawCircle(color = earColor, radius = w * 0.12f, center = Offset(cx + w * 0.24f, cy - h * 0.24f + bobY))
                    // Helmet head
                    drawCircle(
                        color = headBodyColor,
                        radius = w * 0.34f,
                        center = Offset(cx, cy + h * 0.03f + bobY)
                    )
                    // Dark sleek astro visor
                    drawRoundRect(
                        color = darkInk,
                        topLeft = Offset(cx - w * 0.24f, cy - h * 0.12f + bobY),
                        size = Size(w * 0.48f, h * 0.28f),
                        cornerRadius = CornerRadius(w * 0.14f)
                    )
                }
            }

            // Expressive Eyes & Smile adapted to Mood + Mascot
            val eyeColor = if (mascot == MascotStyle.NOVA) ExpressiveSky else darkInk
            val eyeY = cy + h * 0.01f + bobY
            val leftEyeX = cx - w * 0.115f + eyeScanX
            val rightEyeX = cx + w * 0.115f + eyeScanX

            if (isBlinking) {
                drawLine(eyeColor, Offset(leftEyeX - w * 0.05f, eyeY), Offset(leftEyeX + w * 0.05f, eyeY), w * 0.04f, StrokeCap.Round)
                drawLine(eyeColor, Offset(rightEyeX - w * 0.05f, eyeY), Offset(rightEyeX + w * 0.05f, eyeY), w * 0.04f, StrokeCap.Round)
            } else if (mood == MascotMood.GREETING || mood == MascotMood.VIDEO) {
                // Joyful curved happy eyes (like AutoGPT's playful smile!)
                drawArc(
                    color = eyeColor,
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(leftEyeX - w * 0.06f, eyeY - h * 0.045f),
                    size = Size(w * 0.12f, h * 0.10f),
                    style = Stroke(width = w * 0.045f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = eyeColor,
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(rightEyeX - w * 0.06f, eyeY - h * 0.045f),
                    size = Size(w * 0.12f, h * 0.10f),
                    style = Stroke(width = w * 0.045f, cap = StrokeCap.Round)
                )
            } else {
                // Bright expressive circular eyes with specular sparkle dot
                val r = w * 0.058f
                drawCircle(color = eyeColor, radius = r, center = Offset(leftEyeX, eyeY))
                drawCircle(color = eyeColor, radius = r, center = Offset(rightEyeX, eyeY))
                drawCircle(color = Color.White, radius = r * 0.35f, center = Offset(leftEyeX - r * 0.25f, eyeY - r * 0.25f))
                drawCircle(color = Color.White, radius = r * 0.35f, center = Offset(rightEyeX - r * 0.25f, eyeY - r * 0.25f))
            }

            // Cute expressive smile
            val smileColor = if (mascot == MascotStyle.NOVA) ExpressiveCoral else darkInk
            drawArc(
                color = smileColor,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(cx - w * 0.08f + eyeScanX * 0.5f, cy + h * 0.07f + bobY),
                size = Size(w * 0.16f, h * 0.10f),
                style = Stroke(width = w * 0.04f, cap = StrokeCap.Round)
            )
        }
    }

    if (showScallopBackdrop) {
        ExpressiveScallopBadge(
            containerColor = backdropColor,
            size = size,
            spinSlowly = mood == MascotMood.THINKING || mood == MascotMood.GREETING,
            modifier = modifier
        ) {
            mascotCanvas()
        }
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.size(size)
        ) {
            mascotCanvas()
        }
    }
}

/**
 * Interactive Material 3 Expressive Companion Mascot Selector Grid
 * used inside Launchpad Bottom Sheet and Settings -> Appearance.
 */
@Composable
fun ExpressiveMascotSelectorGrid(
    selectedMascot: MascotStyle,
    onSelectMascot: (MascotStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MascotStyle.entries.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { item ->
                    val isSelected = item == selectedMascot
                    val interaction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { onSelectMascot(item) },
                        interactionSource = interaction,
                        shape = RoundedCornerShape(26.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier
                            .weight(1f)
                            .expressiveSpringPress(interaction)
                            .testTag("mascot_option_${item.name.lowercase()}")
                    ) {
                        Box(modifier = Modifier.padding(14.dp)) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(20.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ExpressiveMascotAvatar(
                                    mascot = item,
                                    mood = if (isSelected) MascotMood.GREETING else MascotMood.ANDROID,
                                    size = 64.dp,
                                    showScallopBackdrop = true
                                )
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = item.tagline,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
