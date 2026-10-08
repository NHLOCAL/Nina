package org.nina.app.ui

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import org.nina.app.R
import org.nina.app.fonts.FontCatalog
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp

val Ink = Color(0xff202020)
val Paper = Color(0xfffafaf8)
val Quiet = Color(0xff5a5a56)
val Rule = Color(0xffb7b7b0)
private val palette = lightColorScheme(primary = Ink, onPrimary = Color.White, primaryContainer = Color(0xffe6e6e0), onPrimaryContainer = Ink,
    secondary = Quiet, onSecondary = Color.White, tertiary = Quiet, onTertiary = Color.White, tertiaryContainer = Color(0xffe8e8e2), onTertiaryContainer = Ink,
    background = Paper, onBackground = Ink, surface = Paper, onSurface = Ink, surfaceVariant = Color(0xffeeeeea), onSurfaceVariant = Quiet,
    outline = Rule, outlineVariant = Color(0xffd9d9d3), error = Color(0xff303030), onError = Color.White,
    secondaryContainer = Color(0xffe8e8e2), onSecondaryContainer = Ink, surfaceContainer = Color(0xfff0f0ec),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xfff6f6f2), surfaceContainerHigh = Color(0xffeaeae4), surfaceContainerHighest = Color(0xffe4e4de),
    surfaceTint = Ink, inverseSurface = Ink, inverseOnSurface = Paper, inversePrimary = Color(0xffdcdcd4), errorContainer = Color(0xffe0e0db), onErrorContainer = Ink, scrim = Color.Black)
private val interfaceFont = FontCatalog.composeFamily(FontCatalog.defaultUiFont)
private val type = Typography().let { base -> base.copy(
    displayLarge = base.displayLarge.copy(fontFamily = interfaceFont, fontSize = 40.sp, lineHeight = 48.sp),
    displayMedium = base.displayMedium.copy(fontFamily = interfaceFont),
    displaySmall = base.displaySmall.copy(fontFamily = interfaceFont),
    headlineLarge = base.headlineLarge.copy(fontFamily = interfaceFont, fontSize = 28.sp, lineHeight = 36.sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = interfaceFont, fontSize = 24.sp, lineHeight = 32.sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = interfaceFont, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = base.titleLarge.copy(fontFamily = interfaceFont, fontSize = 20.sp, lineHeight = 28.sp),
    titleMedium = base.titleMedium.copy(fontFamily = interfaceFont), titleSmall = base.titleSmall.copy(fontFamily = interfaceFont),
    bodyLarge = base.bodyLarge.copy(fontFamily = interfaceFont, fontSize = 17.sp, lineHeight = 27.sp),
    bodyMedium = base.bodyMedium.copy(fontFamily = interfaceFont, fontSize = 15.sp, lineHeight = 23.sp),
    bodySmall = base.bodySmall.copy(fontFamily = interfaceFont),
    labelLarge = base.labelLarge.copy(fontFamily = interfaceFont), labelMedium = base.labelMedium.copy(fontFamily = interfaceFont), labelSmall = base.labelSmall.copy(fontFamily = interfaceFont)
) }

@Composable fun NinaTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { MaterialTheme(colorScheme = palette, typography = type, content = content) }
}
