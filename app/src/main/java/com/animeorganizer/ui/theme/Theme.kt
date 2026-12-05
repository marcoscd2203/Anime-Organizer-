package com.animeorganizer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.animeorganizer.data.AnimeCharacter

val MikuTeal = Color(0xFF39C5BB)
val MikuTealDeep = Color(0xFF00796F)
val TetoCrimson = Color(0xFFD7263D)
val TetoCrimsonDeep = Color(0xFFA3122A)

val BrandGradient = Brush.horizontalGradient(listOf(MikuTealDeep, MikuTeal, TetoCrimson, TetoCrimsonDeep))

fun characterColor(character: AnimeCharacter): Color = when (character) {
    AnimeCharacter.MIKU -> MikuTeal
    AnimeCharacter.TETO -> TetoCrimson
}

private val LightColors = lightColorScheme(
    primary = MikuTealDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6F1EC),
    onPrimaryContainer = Color(0xFF00201D),
    secondary = TetoCrimsonDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDADB),
    onSecondaryContainer = Color(0xFF40000A),
    tertiary = Color(0xFF7A5900),
    tertiaryContainer = Color(0xFFFFDF9E),
    onTertiaryContainer = Color(0xFF261A00),
    background = Color(0xFFF5FBFA),
    onBackground = Color(0xFF161D1C),
    surface = Color(0xFFF5FBFA),
    onSurface = Color(0xFF161D1C),
    surfaceVariant = Color(0xFFDAE5E2),
    onSurfaceVariant = Color(0xFF3F4947),
    surfaceContainer = Color(0xFFE9F0EE),
    surfaceContainerHigh = Color(0xFFE3EAE8),
    outline = Color(0xFF6F7977),
)

private val DarkColors = darkColorScheme(
    primary = MikuTeal,
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF005049),
    onPrimaryContainer = Color(0xFFC6F1EC),
    secondary = Color(0xFFFFB2B6),
    onSecondary = Color(0xFF680017),
    secondaryContainer = TetoCrimsonDeep,
    onSecondaryContainer = Color(0xFFFFDADB),
    tertiary = Color(0xFFF2C04C),
    tertiaryContainer = Color(0xFF5C4300),
    onTertiaryContainer = Color(0xFFFFDF9E),
    background = Color(0xFF0E1514),
    onBackground = Color(0xFFDDE4E2),
    surface = Color(0xFF0E1514),
    onSurface = Color(0xFFDDE4E2),
    surfaceVariant = Color(0xFF3F4947),
    onSurfaceVariant = Color(0xFFBEC9C6),
    surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF242B2A),
    outline = Color(0xFF899391),
)

@Composable
fun AnimeOrganizerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
