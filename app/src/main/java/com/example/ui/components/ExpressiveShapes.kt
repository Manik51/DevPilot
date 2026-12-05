package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Signature Material 3 Expressive scalloped "cookie / flower" shape
 * modeled directly on Android 16 / M3 Expressive badges & live loaders.
 */
class ScallopedCookieShape(
    private val lobes: Int = 10,
    private val amplitudeFraction: Float = 0.085f
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val path = Path()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseRadius = min(size.width, size.height) / 2f * (1f - amplitudeFraction)
        val amp = min(size.width, size.height) / 2f * amplitudeFraction
        val steps = lobes * 18

        for (i in 0..steps) {
            val theta = (i.toDouble() / steps.toDouble()) * 2.0 * PI
            val r = baseRadius + amp * cos(lobes * theta).toFloat()
            val x = cx + r * cos(theta).toFloat()
            val y = cy + r * sin(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

/**
 * Playful 4-lobe Material 3 Expressive Soft Clover shape for icon & pill accents.
 */
class SoftCloverShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline = ScallopedCookieShape(lobes = 4, amplitudeFraction = 0.11f)
        .createOutline(size, layoutDirection, density)
}

/**
 * Authentic Material 3 Expressive tactile spring bounce on press.
 */
fun Modifier.expressiveSpringPress(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "m3_expressive_press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun ExpressiveScallopBadge(
    containerColor: Color,
    size: Dp = 74.dp,
    spinSlowly: Boolean = false,
    lobes: Int = 10,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val rotation = if (spinSlowly) {
        val transition = rememberInfiniteTransition(label = "scallop_spin")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 14000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "scallop_angle"
        )
        angle
    } else {
        0f
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size)
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .rotate(rotation)
                .clip(ScallopedCookieShape(lobes = lobes))
                .background(containerColor)
        )
        content()
    }
}
