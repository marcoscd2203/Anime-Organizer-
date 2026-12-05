package com.animeorganizer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.animeorganizer.data.AnimeCharacter

val MikuTeal = Color(0xFF39C5BB)
val MikuTealDeep = Color(0xFF00796F)
val TetoCrimson = Color(0xFFD7263D)
val TetoCrimsonDeep = Color(0xFFA3122A)

val BrandGradient = Brush.horizontalGradient(listOf(MikuTealDeep, MikuTeal, TetoCrimson, TetoCrimsonDeep))
/** Degradado diagonal para las tarjetas destacadas. */
val BrandGradientDiagonal = Brush.linearGradient(listOf(MikuTealDeep, Color(0xFF168E85), Color(0xFFB81E36)))

fun characterColor(character: AnimeCharacter): Color = when (character) {
    AnimeCharacter.MIKU -> MikuTeal
    AnimeCharacter.TETO -> TetoCrimson
}

// Esquema completo: los tonos que no se definen caen en los violetas por defecto de Material.
private val LightColors = lightColorScheme(
    primary = MikuTealDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6F1EC),
    onPrimaryContainer = Color(0xFF00201D),
    inversePrimary = Color(0xFF6FD8CD),
    secondary = TetoCrimsonDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDADB),
    onSecondaryContainer = Color(0xFF40000A),
    tertiary = Color(0xFF7A5900),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDF9E),
    onTertiaryContainer = Color(0xFF261A00),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5FBFA),
    onBackground = Color(0xFF161D1C),
    surface = Color(0xFFF5FBFA),
    onSurface = Color(0xFF161D1C),
    surfaceVariant = Color(0xFFDAE5E2),
    onSurfaceVariant = Color(0xFF3F4947),
    surfaceTint = MikuTealDeep,
    inverseSurface = Color(0xFF2B3231),
    inverseOnSurface = Color(0xFFECF2F0),
    outline = Color(0xFF6F7977),
    outlineVariant = Color(0xFFBEC9C6),
    surfaceBright = Color(0xFFF5FBFA),
    surfaceDim = Color(0xFFD5DBDA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFEFF5F4),
    surfaceContainer = Color(0xFFE9F0EE),
    surfaceContainerHigh = Color(0xFFE3EAE8),
    surfaceContainerHighest = Color(0xFFDDE4E2),
)

private val DarkColors = darkColorScheme(
    primary = MikuTeal,
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF005049),
    onPrimaryContainer = Color(0xFFC6F1EC),
    inversePrimary = MikuTealDeep,
    secondary = Color(0xFFFFB2B6),
    onSecondary = Color(0xFF680017),
    secondaryContainer = TetoCrimsonDeep,
    onSecondaryContainer = Color(0xFFFFDADB),
    tertiary = Color(0xFFF2C04C),
    onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF5C4300),
    onTertiaryContainer = Color(0xFFFFDF9E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0E1514),
    onBackground = Color(0xFFDDE4E2),
    surface = Color(0xFF0E1514),
    onSurface = Color(0xFFDDE4E2),
    surfaceVariant = Color(0xFF3F4947),
    onSurfaceVariant = Color(0xFFBEC9C6),
    surfaceTint = MikuTeal,
    inverseSurface = Color(0xFFDDE4E2),
    inverseOnSurface = Color(0xFF2B3231),
    outline = Color(0xFF899391),
    outlineVariant = Color(0xFF3F4947),
    surfaceBright = Color(0xFF343B3A),
    surfaceDim = Color(0xFF0E1514),
    surfaceContainerLowest = Color(0xFF090F0F),
    surfaceContainerLow = Color(0xFF161D1C),
    surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF242B2A),
    surfaceContainerHighest = Color(0xFF2F3635),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private val AppTypography = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun AnimeOrganizerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        shapes = AppShapes,
        typography = AppTypography,
        content = content,
    )
}
