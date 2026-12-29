package dev.netrunners.visionone.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.netrunners.visionone.R

// The brand has three colors. Everything else is one of them, or white that lets the background through.
val Red = Color(0xFFEF3F40)
val Ink = Color(0xFF1E1E1E)
val White = Color.White

/** The background of every screen: dark, with a red glow from below. */
val Glow = Brush.verticalGradient(0.38f to Ink, 1f to Red)

val CardShape = RoundedCornerShape(35.dp)

/** The brand font. It only has capitals, so it is for titles and buttons. Longer text uses the font of the phone. */
private val Pixel = FontFamily(Font(R.font.vision_pixel))

private val Colors = darkColorScheme(
    primary = Red,
    onPrimary = White,
    primaryContainer = Red,
    onPrimaryContainer = White,
    secondary = White,
    onSecondary = Ink,
    secondaryContainer = White,
    onSecondaryContainer = Ink,
    tertiary = White,
    onTertiary = Ink,
    error = Red,
    onError = White,
    background = Ink,
    onBackground = White,
    surface = Ink,
    onSurface = White,
    surfaceVariant = Ink,
    onSurfaceVariant = White.copy(alpha = 0.7f),
    surfaceContainerHighest = White.copy(alpha = 0.16f),
    outline = White.copy(alpha = 0.4f),
    outlineVariant = White.copy(alpha = 0.16f),
)

private fun TextStyle.pixel(size: TextUnit) =
    copy(fontFamily = Pixel, fontWeight = FontWeight.Normal, fontSize = size, lineHeight = 1.15.em, letterSpacing = 0.sp)

private val Type = Typography().run {
    copy(
        displayLarge = displayLarge.pixel(64.sp),
        displaySmall = displaySmall.pixel(40.sp),
        headlineSmall = headlineSmall.pixel(24.sp),
        titleLarge = titleLarge.pixel(20.sp),
        titleMedium = titleMedium.pixel(17.sp),
        titleSmall = titleSmall.pixel(14.sp),
        labelLarge = labelLarge.pixel(15.sp),
        labelMedium = labelMedium.pixel(12.sp),
    )
}

@Composable
fun VisionOneTheme(content: @Composable () -> Unit) =
    MaterialTheme(Colors, shapes = Shapes(large = CardShape), typography = Type) {
        CompositionLocalProvider(LocalContentColor provides White, content = content)
    }
