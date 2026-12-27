package com.abuhaiba.scanner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val TealPrimary = Color(0xFF0D9488)
val TealDark = Color(0xFF0F766E)
val TealLight = Color(0xFFCCFBF1)
val AmberAccent = Color(0xFFF59E0B)
val SlateBgDark = Color(0xFF0F172A)
val SlateCardDark = Color(0xFF1E293B)
val SlateBgLight = Color(0xFFF8FAFC)
val SlateCardLight = Color(0xFFFFFFFF)

private val LightColors = lightColorScheme(
    primary = TealPrimary,
    onPrimary = Color.White,
    primaryContainer = TealLight,
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = AmberAccent,
    onSecondary = Color(0xFF1C1917),
    background = SlateBgLight,
    onBackground = Color(0xFF0F172A),
    surface = SlateCardLight,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF042F2E),
    primaryContainer = TealDark,
    onPrimaryContainer = TealLight,
    secondary = AmberAccent,
    onSecondary = Color(0xFF1C1917),
    background = SlateBgDark,
    onBackground = Color(0xFFF8FAFC),
    surface = SlateCardDark,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF334155),
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Color(0xFF475569)
)

@Composable
fun AbuHaibaScannerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
