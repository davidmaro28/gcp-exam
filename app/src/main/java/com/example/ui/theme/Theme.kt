package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class AceExtendedColors(
    val deferredContainer: Color,
    val deferredOnContainer: Color,
    val deferredBorder: Color,
    val deferredBadge: Color,
    val deferredOnBadge: Color,
)

private val LightExtendedColors = AceExtendedColors(
    deferredContainer = DeferredContainerLight,
    deferredOnContainer = DeferredOnContainerLight,
    deferredBorder = DeferredBorderLight,
    deferredBadge = DeferredBadgeLight,
    deferredOnBadge = DeferredOnBadgeLight,
)

private val DarkExtendedColors = AceExtendedColors(
    deferredContainer = DeferredContainerDark,
    deferredOnContainer = DeferredOnContainerDark,
    deferredBorder = DeferredBorderDark,
    deferredBadge = DeferredBadgeDark,
    deferredOnBadge = DeferredOnBadgeDark,
)

val LocalAceExtendedColors = staticCompositionLocalOf { LightExtendedColors }

val MaterialTheme.extendedColors: AceExtendedColors
    @Composable get() = LocalAceExtendedColors.current

private val AceDarkColorScheme = darkColorScheme(
    primary = CloudPrimaryDark,
    onPrimary = CloudOnPrimaryDark,
    primaryContainer = CloudPrimaryContainerDark,
    onPrimaryContainer = CloudOnPrimaryContainerDark,
    secondary = CloudSecondaryDark,
    onSecondary = CloudOnSecondaryDark,
    secondaryContainer = CloudSecondaryContainerDark,
    onSecondaryContainer = CloudOnSecondaryContainerDark,
    tertiary = CloudTertiaryDark,
    onTertiary = CloudOnTertiaryDark,
    tertiaryContainer = CloudTertiaryContainerDark,
    onTertiaryContainer = CloudOnTertiaryContainerDark,
    error = CloudErrorDark,
    onError = CloudOnErrorDark,
    errorContainer = CloudErrorContainerDark,
    onErrorContainer = CloudOnErrorContainerDark,
    background = CloudBackgroundDark,
    onBackground = CloudOnBackgroundDark,
    surface = CloudSurfaceDark,
    onSurface = CloudOnSurfaceDark,
    surfaceVariant = CloudSurfaceVariantDark,
    onSurfaceVariant = CloudOnSurfaceVariantDark,
    outline = CloudOutlineDark,
    outlineVariant = CloudOutlineVariantDark,
)

private val AceLightColorScheme = lightColorScheme(
    primary = CloudPrimaryLight,
    onPrimary = CloudOnPrimaryLight,
    primaryContainer = CloudPrimaryContainerLight,
    onPrimaryContainer = CloudOnPrimaryContainerLight,
    secondary = CloudSecondaryLight,
    onSecondary = CloudOnSecondaryLight,
    secondaryContainer = CloudSecondaryContainerLight,
    onSecondaryContainer = CloudOnSecondaryContainerLight,
    tertiary = CloudTertiaryLight,
    onTertiary = CloudOnTertiaryLight,
    tertiaryContainer = CloudTertiaryContainerLight,
    onTertiaryContainer = CloudOnTertiaryContainerLight,
    error = CloudErrorLight,
    onError = CloudOnErrorLight,
    errorContainer = CloudErrorContainerLight,
    onErrorContainer = CloudOnErrorContainerLight,
    background = CloudBackgroundLight,
    onBackground = CloudOnBackgroundLight,
    surface = CloudSurfaceLight,
    onSurface = CloudOnSurfaceLight,
    surfaceVariant = CloudSurfaceVariantLight,
    onSurfaceVariant = CloudOnSurfaceVariantLight,
    outline = CloudOutlineLight,
    outlineVariant = CloudOutlineVariantLight,
)

val AceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun AceExamTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) AceDarkColorScheme else AceLightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalAceExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AceShapes,
            content = content,
        )
    }
}
