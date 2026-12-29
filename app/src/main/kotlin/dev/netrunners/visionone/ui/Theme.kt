package dev.netrunners.visionone.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The brand red, white and near-black. The app is always dark, like the glasses.
private val Colors = darkColorScheme(
    primary = Color(0xFFEF3F40),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEF3F40),
    onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFF3A3A3A),
    onSecondaryContainer = Color.White,
    error = Color(0xFFEF3F40),
    background = Color(0xFF1E1E1E),
    onBackground = Color.White,
    surface = Color(0xFF1E1E1E),
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFB4B4B4),
    surfaceContainerLow = Color(0xFF262626),
    surfaceContainer = Color(0xFF2B2B2B),
    surfaceContainerHigh = Color(0xFF333333),
    surfaceContainerHighest = Color(0xFF3D3D3D),
    outline = Color(0xFF6B6B6B),
    outlineVariant = Color(0xFF404040),
)

@Composable
fun VisionOneTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)
