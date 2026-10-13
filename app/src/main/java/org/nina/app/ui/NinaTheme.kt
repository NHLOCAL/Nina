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
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight

val Ink = Color(0xff181818)
val Paper = Color.White
val Quiet = Color(0xff505050)
val Rule = Color(0xff929292)
private val palette = lightColorScheme(primary = Ink, onPrimary = Color.White, primaryContainer = Color(0xffe8e8e8), onPrimaryContainer = Ink,
    secondary = Quiet, onSecondary = Color.White, tertiary = Quiet, onTertiary = Color.White, tertiaryContainer = Color(0xffe8e8e8), onTertiaryContainer = Ink,
    background = Paper, onBackground = Ink, surface = Paper, onSurface = Ink, surfaceVariant = Color(0xffeeeeee), onSurfaceVariant = Quiet,
    outline = Rule, outlineVariant = Color(0xffd5d5d5), error = Color(0xff303030), onError = Color.White,
    secondaryContainer = Color(0xffe8e8e8), onSecondaryContainer = Ink, surfaceContainer = Color(0xfff0f0f0),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xfff6f6f6), surfaceContainerHigh = Color(0xffeaeaea), surfaceContainerHighest = Color(0xffe4e4e4),
    surfaceDim = Color(0xffdedede), surfaceBright = Color.White,
    surfaceTint = Ink, inverseSurface = Ink, inverseOnSurface = Paper, inversePrimary = Color(0xffdcdcdc), errorContainer = Color(0xffe0e0e0), onErrorContainer = Ink, scrim = Color.Black)
private val interfaceFont = FontCatalog.composeFamily(FontCatalog.defaultUiFont)
private val type = Typography().let { base -> base.copy(
    displayLarge = base.displayLarge.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 40.sp, lineHeight = 48.sp),
    displayMedium = base.displayMedium.copy(fontFamily = interfaceFont, letterSpacing = 0.sp),
    displaySmall = base.displaySmall.copy(fontFamily = interfaceFont, letterSpacing = 0.sp),
    headlineLarge = base.headlineLarge.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 32.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = base.headlineMedium.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 26.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = base.headlineSmall.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = base.titleLarge.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 20.sp, lineHeight = 28.sp),
    titleMedium = base.titleMedium.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium), titleSmall = base.titleSmall.copy(fontFamily = interfaceFont, letterSpacing = 0.sp),
    bodyLarge = base.bodyLarge.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 17.sp, lineHeight = 27.sp),
    bodyMedium = base.bodyMedium.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 16.sp, lineHeight = 25.sp),
    bodySmall = base.bodySmall.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 14.sp, lineHeight = 22.sp),
    labelLarge = base.labelLarge.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 15.sp, lineHeight = 22.sp), labelMedium = base.labelMedium.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 13.sp, lineHeight = 20.sp), labelSmall = base.labelSmall.copy(fontFamily = interfaceFont, letterSpacing = 0.sp, fontSize = 12.sp, lineHeight = 18.sp)
) }

private val shapes = Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(8.dp), large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(12.dp))

@Composable fun NinaTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { MaterialTheme(colorScheme = palette, typography = type, shapes = shapes, content = content) }
}
