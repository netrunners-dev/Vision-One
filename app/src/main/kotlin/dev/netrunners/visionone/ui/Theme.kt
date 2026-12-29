package dev.netrunners.visionone.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.netrunners.visionone.R

// The colors of the brand. Everything else is one of them, or white that lets the background through.
val Red = Color(0xFFEF3F40)
val Ink = Color(0xFF1E1E1E)
val White = Color.White
val Black = Color.Black

/** The distances that every screen keeps to. */
object Space {
    /** From the side of the screen to a tile. */
    val Edge = 16.dp

    /** Between two tiles. */
    val Gap = 8.dp

    /** From the side of a tile to what is in it. */
    val Tile = 16.dp
}

/** The brand font, for the logo and large numbers. */
private val Pixel = FontFamily(Font(R.font.vision_pixel))

/** Everything else is in the font that the glasses use for words. One file has all weights. */
@OptIn(ExperimentalTextApi::class)
private val Condensed = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
        Font(R.font.roboto_condensed, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

private val Colors = darkColorScheme(
    primary = Red,
    onPrimary = White,
    secondary = White,
    onSecondary = Ink,
    error = Red,
    onError = White,
    background = Black,
    onBackground = White,
    surface = Ink,
    onSurface = White,
    surfaceVariant = Ink,
    onSurfaceVariant = White.copy(alpha = 0.65f),
    outline = White.copy(alpha = 0.3f),
    outlineVariant = White.copy(alpha = 0.12f),
)

private fun large(size: Int) = TextStyle(fontFamily = Pixel, fontSize = size.sp, lineHeight = 1.15.em)
private fun words(size: Int, weight: FontWeight, line: Float = 1.2f) = TextStyle(fontFamily = Condensed, fontWeight = weight, fontSize = size.sp, lineHeight = line.em)

private val Type = Typography(
    displaySmall = large(34),
    headlineSmall = large(26),
    titleLarge = words(26, FontWeight.SemiBold),
    titleMedium = words(19, FontWeight.SemiBold),
    titleSmall = words(16, FontWeight.Medium),
    labelLarge = words(18, FontWeight.SemiBold),
    labelMedium = words(14, FontWeight.Medium),
    bodyLarge = words(19, FontWeight.Normal, 1.35f),
    bodyMedium = words(16, FontWeight.Normal, 1.3f),
    bodySmall = words(14, FontWeight.Normal, 1.3f),
)

@Composable
fun VisionOneTheme(content: @Composable () -> Unit) =
    MaterialTheme(Colors, typography = Type) {
        CompositionLocalProvider(LocalContentColor provides White, content = content)
    }
