package com.phonepilot.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6FEB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E7FF),
    onPrimaryContainer = Color(0xFF0B2B55),
    secondary = Color(0xFF4D6D94),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCEBFF),
    onSecondaryContainer = Color(0xFF1D3552),
    tertiary = Color(0xFF2E7D8F),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF1B1D22),
    surface = Color(0xFFF7F9FC),
    onSurface = Color(0xFF1B1D22),
    surfaceVariant = Color(0xFFEDF1F7),
    onSurfaceVariant = Color(0xFF5F6673),
    outline = Color(0xFF8C95A5),
    outlineVariant = Color(0xFFD8DEE8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F5FA),
    surfaceContainer = Color(0xFFECF1F8),
    surfaceContainerHigh = Color(0xFFE7EDF6),
    surfaceContainerHighest = Color(0xFFE1E8F3),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE4E1),
    onErrorContainer = Color(0xFF7A1A16)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA8C7FF),
    onPrimary = Color(0xFF062E5C),
    primaryContainer = Color(0xFF17437A),
    onPrimaryContainer = Color(0xFFD9E7FF),
    secondary = Color(0xFF9CC7FF),
    onSecondary = Color(0xFF0A2A46),
    secondaryContainer = Color(0xFF1B3A5C),
    onSecondaryContainer = Color(0xFFD9E7FF),
    tertiary = Color(0xFF8DCFE0),
    background = Color(0xFF101318),
    onBackground = Color(0xFFE6EAF2),
    surface = Color(0xFF101318),
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = Color(0xFF1A1F27),
    onSurfaceVariant = Color(0xFFAAB4C3),
    outline = Color(0xFF7D8797),
    outlineVariant = Color(0xFF3A4250),
    surfaceContainerLowest = Color(0xFF0E1217),
    surfaceContainerLow = Color(0xFF171C23),
    surfaceContainer = Color(0xFF1C222B),
    surfaceContainerHigh = Color(0xFF232A35),
    surfaceContainerHighest = Color(0xFF2A323F),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5A1A17),
    onErrorContainer = Color(0xFFFFDAD5)
)

@Composable
fun PhonePilotTheme(content: @Composable () -> Unit) {
    val colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors
    MaterialTheme(colorScheme = colorScheme, content = content)
}
