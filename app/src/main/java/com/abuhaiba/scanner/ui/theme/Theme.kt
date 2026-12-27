package com.abuhaiba.scanner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

val TealPrimary = Color(0xFF0B7A72)
val TealVibrant = Color(0xFF14B8A6)
val TealDark = Color(0xFF0A5C56)
val TealLight = Color(0xFFD5F5F0)
val AmberAccent = Color(0xFFF59E0B)
val CoralDanger = Color(0xFFE11D48)

val SlateBgDark = Color(0xFF090F1A)
val SlateCardDark = Color(0xFF121A2A)
val SlateSurfaceVarDark = Color(0xFF1E293B)

val PorcelainBgLight = Color(0xFFF4F7F9)
val CardWhiteLight = Color(0xFFFFFFFF)
val SurfaceVarLight = Color(0xFFEBF0F4)

private val LightColors = lightColorScheme(
    primary = TealPrimary,
    onPrimary = Color.White,
    primaryContainer = TealLight,
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = AmberAccent,
    onSecondary = Color(0xFF1C1917),
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF78350F),
    background = PorcelainBgLight,
    onBackground = Color(0xFF0F172A),
    surface = CardWhiteLight,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = SurfaceVarLight,
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFD4DEE6),
    error = CoralDanger
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF042F2E),
    primaryContainer = TealDark,
    onPrimaryContainer = TealLight,
    secondary = AmberAccent,
    onSecondary = Color(0xFF1C1917),
    secondaryContainer = Color(0xFF451A03),
    onSecondaryContainer = Color(0xFFFDE68A),
    background = SlateBgDark,
    onBackground = Color(0xFFF8FAFC),
    surface = SlateCardDark,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = SlateSurfaceVarDark,
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Color(0xFF334155),
    error = Color(0xFFFB7185)
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AbuHaibaScannerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        content = content
    )
}
