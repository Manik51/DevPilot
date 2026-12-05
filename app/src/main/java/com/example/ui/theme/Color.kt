package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// =========================================================================
// Authentic Google Material 3 Expressive Palette
// Modeled directly on expressive tonal color-blocking (Soft Lilac Light &
// Deep Velvet Aubergine Dark) — zero generic dark-blue AI dashboard colors!
// =========================================================================

// Light Mode — Joyful Soft Lilac Canvas + Pure Tactile White + Coral-Rose + Electric Sky
val LightBackground = Color(0xFFF3ECFF)            // Expressive Soft Lilac Mist Canvas
val LightSurface = Color(0xFFFFFFFF)               // Crisp Tactile Elevated Surface
val LightSurfaceVariant = Color(0xFFE9DEFF)        // Plump Lilac Pill Container
val LightSurfaceContainer = Color(0xFFEDE4FF)      // Soft Tonal Group Background
val LightPrimary = Color(0xFF633CE8)               // Vivid Expressive Iris-Violet
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFE4D6FF)
val LightOnPrimaryContainer = Color(0xFF21005E)
val LightSecondary = Color(0xFFFF6D7E)             // Iconic M3 Expressive Coral-Rose Pill
val LightOnSecondary = Color(0xFF3E0011)
val LightSecondaryContainer = Color(0xFFFFD8DE)
val LightOnSecondaryContainer = Color(0xFF420013)
val LightTertiary = Color(0xFF009CE0)              // Playful Expressive Sky-Aqua
val LightOnTertiary = Color(0xFFFFFFFF)
val LightTertiaryContainer = Color(0xFFC2EEFF)
val LightOnTertiaryContainer = Color(0xFF002B3F)
val LightError = Color(0xFFDA3226)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFFFE2DF)
val LightOnErrorContainer = Color(0xFF690E08)
val LightOnBackground = Color(0xFF1F1030)          // Rich Deep Plum Ink
val LightOnSurface = Color(0xFF1F1030)
val LightOnSurfaceVariant = Color(0xFF5D4C73)
val LightOutline = Color(0xFFCBBCE6)
val LightOutlineVariant = Color(0xFFE2D7F7)

// Dark Mode — Deep Velvet Aubergine Plum + Iconic Coral-Rose Pill + Plump Lavender + Sky-Aqua
val DarkBackground = Color(0xFF1A0B24)             // Pure Warm Aubergine Canvas
val DarkSurface = Color(0xFF2A143A)                // Rich Matte Velvet Plum Card
val DarkSurfaceVariant = Color(0xFF3C1F52)         // Tactile Pill & Bubble Surface
val DarkSurfaceContainer = Color(0xFF321846)       // Secondary Plum Layer
val DarkPrimary = Color(0xFFFF858C)                // Iconic Giant Coral-Rose Pill Accent
val DarkOnPrimary = Color(0xFF3A0614)
val DarkPrimaryContainer = Color(0xFF5A1D33)
val DarkOnPrimaryContainer = Color(0xFFFFD9DE)
val DarkSecondary = Color(0xFFCFB5FF)              // Expressive Chunky Lavender Accent
val DarkOnSecondary = Color(0xFF2B0F5E)
val DarkSecondaryContainer = Color(0xFF48297A)
val DarkOnSecondaryContainer = Color(0xFFEEE3FF)
val DarkTertiary = Color(0xFF6CE0FF)               // Crisp Expressive Sky-Aqua
val DarkOnTertiary = Color(0xFF003447)
val DarkTertiaryContainer = Color(0xFF144257)
val DarkOnTertiaryContainer = Color(0xFFC6F1FF)
val DarkError = Color(0xFFFF8A80)
val DarkOnError = Color(0xFF4B0704)
val DarkErrorContainer = Color(0xFF5E1718)
val DarkOnErrorContainer = Color(0xFFFFDAD6)
val DarkOnBackground = Color(0xFFF9F2FF)
val DarkOnSurface = Color(0xFFF9F2FF)
val DarkOnSurfaceVariant = Color(0xFFC6B3DE)
val DarkOutline = Color(0xFF5C4075)
val DarkOutlineVariant = Color(0xFF43285B)

// Adaptive M3 Expressive Mode-Card Tonal Blocks (Light vs Dark)
data class ExpressiveTonalCardPalette(
    val container: Color,
    val titleColor: Color,
    val subtitleColor: Color,
    val pillBg: Color,
    val pillText: Color,
    val actionBg: Color,
    val actionIcon: Color
)

object ExpressiveCardPalettes {
    fun androidCard(isDark: Boolean) = if (isDark) {
        ExpressiveTonalCardPalette(
            container = Color(0xFF491A2E),
            titleColor = Color(0xFFFFF4F6),
            subtitleColor = Color(0xFFFFD6DC),
            pillBg = Color(0xFFFF858C).copy(alpha = 0.24f),
            pillText = Color(0xFFFFB2B8),
            actionBg = Color(0xFFFF858C),
            actionIcon = Color(0xFF3B0514)
        )
    } else {
        ExpressiveTonalCardPalette(
            container = Color(0xFFFFD9DF),
            titleColor = Color(0xFF3B0A1A),
            subtitleColor = Color(0xFF6B293C),
            pillBg = Color(0xFFFFFFFF).copy(alpha = 0.72f),
            pillText = Color(0xFFB42343),
            actionBg = Color(0xFFFF6D7E),
            actionIcon = Color(0xFFFFFFFF)
        )
    }

    fun webGameCard(isDark: Boolean) = if (isDark) {
        ExpressiveTonalCardPalette(
            container = Color(0xFF143A4E),
            titleColor = Color(0xFFF0FBFF),
            subtitleColor = Color(0xFFC2EDFF),
            pillBg = Color(0xFF6CE0FF).copy(alpha = 0.22f),
            pillText = Color(0xFF8EE9FF),
            actionBg = Color(0xFF6CE0FF),
            actionIcon = Color(0xFF002B3D)
        )
    } else {
        ExpressiveTonalCardPalette(
            container = Color(0xFFC2EEFF),
            titleColor = Color(0xFF042B3E),
            subtitleColor = Color(0xFF1B526B),
            pillBg = Color(0xFFFFFFFF).copy(alpha = 0.76f),
            pillText = Color(0xFF006D9E),
            actionBg = Color(0xFF0EA5E9),
            actionIcon = Color(0xFFFFFFFF)
        )
    }

    fun videoStudioCard(isDark: Boolean) = if (isDark) {
        ExpressiveTonalCardPalette(
            container = Color(0xFF381E5A),
            titleColor = Color(0xFFF8F2FF),
            subtitleColor = Color(0xFFDFCEFF),
            pillBg = Color(0xFFCFB5FF).copy(alpha = 0.24f),
            pillText = Color(0xFFE2D1FF),
            actionBg = Color(0xFFCFB5FF),
            actionIcon = Color(0xFF280D57)
        )
    } else {
        ExpressiveTonalCardPalette(
            container = Color(0xFFE5D6FF),
            titleColor = Color(0xFF250B52),
            subtitleColor = Color(0xFF533487),
            pillBg = Color(0xFFFFFFFF).copy(alpha = 0.76f),
            pillText = Color(0xFF5E32D6),
            actionBg = Color(0xFF633CE8),
            actionIcon = Color(0xFFFFFFFF)
        )
    }

    fun researchCard(isDark: Boolean) = if (isDark) {
        ExpressiveTonalCardPalette(
            container = Color(0xFF143C31),
            titleColor = Color(0xFFEDFFF7),
            subtitleColor = Color(0xFFC1F5DF),
            pillBg = Color(0xFF5BE5B2).copy(alpha = 0.22f),
            pillText = Color(0xFF82F2C8),
            actionBg = Color(0xFF5BE5B2),
            actionIcon = Color(0xFF003324)
        )
    } else {
        ExpressiveTonalCardPalette(
            container = Color(0xFFC8F6E3),
            titleColor = Color(0xFF053324),
            subtitleColor = Color(0xFF1E5C48),
            pillBg = Color(0xFFFFFFFF).copy(alpha = 0.76f),
            pillText = Color(0xFF0A7D56),
            actionBg = Color(0xFF16B37C),
            actionIcon = Color(0xFFFFFFFF)
        )
    }
}

// Semantic & Expressive Accents
val EmeraldSuccess = Color(0xFF1CC98A)
val ExpressiveCoral = Color(0xFFFF858C)
val ExpressiveLavender = Color(0xFFCFB5FF)
val ExpressiveSky = Color(0xFF6CE0FF)
val ExpressiveMint = Color(0xFF5BE5B2)
val TerminalBgDark = Color(0xFF14081D)
val TerminalInkGreen = Color(0xFF5BE5B2)
val TerminalInkCyan = Color(0xFF6CE0FF)
val TerminalInkAmber = Color(0xFFFCD34D)
val TerminalInkRed = Color(0xFFFF858C)
