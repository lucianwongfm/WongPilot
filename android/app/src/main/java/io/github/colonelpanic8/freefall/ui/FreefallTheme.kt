package io.github.colonelpanic8.freefall.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.colonelpanic8.freefall.data.ThemeMode

val FreefallLight =
    lightColorScheme(
        primary = Color(0xFF885000),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFE1AB),
        onPrimaryContainer = Color(0xFF603600),
        secondary = Color(0xFF765020),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFF2EBDD),
        onSecondaryContainer = Color(0xFF241E17),
        tertiary = Color(0xFFE48632),
        onTertiary = Color(0xFF2A0E00),
        tertiaryContainer = Color(0xFFFFF0D4),
        onTertiaryContainer = Color(0xFF8F4A00),
        error = Color(0xFFBA2020),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFDE7E7),
        onErrorContainer = Color(0xFFBA2020),
        background = Color(0xFFFFFAF2),
        onBackground = Color(0xFF241E17),
        surface = Color(0xFFFFFAF2),
        onSurface = Color(0xFF241E17),
        surfaceVariant = Color(0xFFF2EBDD),
        onSurfaceVariant = Color(0xFF675B4D),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFAF4E9),
        surfaceContainer = Color(0xFFF6EFE4),
        surfaceContainerHigh = Color(0xFFF2EBDD),
        surfaceContainerHighest = Color(0xFFEAE1D3),
        outline = Color(0xFF978976),
        outlineVariant = Color(0xFFD9CEBD),
        inverseSurface = Color(0xFF0D0E10),
        inverseOnSurface = Color(0xFFFFF8EC),
        inversePrimary = Color(0xFFFFBC55),
        scrim = Color(0xFF180F00),
    )

val FreefallDark =
    darkColorScheme(
        primary = Color(0xFFFFBC55),
        onPrimary = Color(0xFF271A06),
        primaryContainer = Color(0xFF47321B),
        onPrimaryContainer = Color(0xFFFFE7BC),
        secondary = Color(0xFFF6DEB5),
        onSecondary = Color(0xFF271A06),
        secondaryContainer = Color(0xFF282622),
        onSecondaryContainer = Color(0xFFFFF8EC),
        tertiary = Color(0xFFFF873E),
        onTertiary = Color(0xFF2A0E00),
        tertiaryContainer = Color(0xFF42240E),
        onTertiaryContainer = Color(0xFFF2A33A),
        error = Color(0xFFFF8C8C),
        onError = Color(0xFF4A0909),
        errorContainer = Color(0xFF4A1518),
        onErrorContainer = Color(0xFFFFB4B4),
        background = Color(0xFF0D0E10),
        onBackground = Color(0xFFFFF8EC),
        surface = Color(0xFF0D0E10),
        onSurface = Color(0xFFFFF8EC),
        surfaceVariant = Color(0xFF282622),
        onSurfaceVariant = Color(0xFFC7BDAF),
        surfaceContainerLowest = Color(0xFF09090B),
        surfaceContainerLow = Color(0xFF171817),
        surfaceContainer = Color(0xFF1F1F1E),
        surfaceContainerHigh = Color(0xFF282622),
        surfaceContainerHighest = Color(0xFF322F2A),
        outline = Color(0xFF8D8372),
        outlineVariant = Color(0xFF49433A),
        inverseSurface = Color(0xFFFFFAF2),
        inverseOnSurface = Color(0xFF241E17),
        inversePrimary = Color(0xFF885000),
        scrim = Color(0xFF000000),
    )

@Immutable
data class FreefallExtraColors(
    val danger: Color,
    val amber: Color,
    val isDark: Boolean,
)

val LocalFreefallColors =
    staticCompositionLocalOf {
        FreefallExtraColors(
            danger = Color(0xFFD92D2D),
            amber = Color(0xFFB25C00),
            isDark = false,
        )
    }

val FreefallTypography =
    Typography(
        headlineSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                letterSpacing = 0.06.em,
            ),
    )

val DeviceCodeTextStyle =
    TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.06.em,
    )

val ActionLogTextStyle =
    TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
    )

val FreefallShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(14.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

@Composable
fun FreefallTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark =
        when (mode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }
    val extra =
        if (dark) {
            FreefallExtraColors(
                danger = Color(0xFFD63A3A),
                amber = Color(0xFFF2A33A),
                isDark = true,
            )
        } else {
            FreefallExtraColors(
                danger = Color(0xFFD92D2D),
                amber = Color(0xFFB25C00),
                isDark = false,
            )
        }
    CompositionLocalProvider(LocalFreefallColors provides extra) {
        MaterialTheme(
            colorScheme = if (dark) FreefallDark else FreefallLight,
            typography = FreefallTypography,
            shapes = FreefallShapes,
            content = content,
        )
    }
}
