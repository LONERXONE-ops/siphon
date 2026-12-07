package com.lonerxone.siphon.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Obsidian tonal ramp (VIXEN token discipline: clear surface separation + >= 4.5:1 text contrast)
val DarkBackground = Color(0xFF050507)
val DarkSurface = Color(0xFF0E0E12)
val DarkElevated = Color(0xFF17171D)
val DarkSurfaceHighlight = Color(0xFF21212A)
val DarkBorder = Color(0xFF272731)
val DarkBorderSubtle = Color(0xFF1B1B23)

// Monochrome silver-white signature accent
val PrimaryGradientStart = Color(0xFFF6F6F9)
val PrimaryGradientEnd = Color(0xFFC8C9D2)

// Text and icons placed on top of the accent color (>= 17:1 contrast)
val OnAccent = Color(0xFF09090C)

// Semantic status colors (always paired with an icon or text label)
val AccentSuccess = Color(0xFF56CC8E)
val AccentWarning = Color(0xFFE9BC5E)
val AccentError = Color(0xFFEC7470)
val AccentInfo = Color(0xFF7CA8FF)

// Text ramp: Primary (>17:1), Secondary (>7.1:1), Muted (>4.5:1 on DarkElevated)
val TextPrimary = Color(0xFFF6F6F9)
val TextSecondary = Color(0xFFA6A6B2)
val TextMuted = Color(0xFF7F7F8C)

val SiphonPrimaryGradient = Brush.horizontalGradient(
    colors = listOf(PrimaryGradientStart, PrimaryGradientEnd)
)

val SiphonCardGradient = Brush.verticalGradient(
    colors = listOf(Color(0xFF121217), DarkSurface)
)

val SiphonCardBorderGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF343440), DarkBorder, Color(0xFF1F1F28))
)

val SiphonDockBorderGradient = Brush.verticalGradient(
    colors = listOf(Color(0xFF3B3B48), DarkBorder)
)

val SiphonMediaScrim = Brush.verticalGradient(
    colors = listOf(Color.Transparent, Color(0x44000000), Color(0xCC050507))
)
