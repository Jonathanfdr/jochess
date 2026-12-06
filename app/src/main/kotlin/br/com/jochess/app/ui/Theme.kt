package br.com.jochess.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD3AE), onPrimary = Color(0xFF00391F), primaryContainer = Color(0xFF1F4D3A), onPrimaryContainer = Color(0xFFC7F2DA),
    secondary = Color(0xFFD9C28C), onSecondary = Color(0xFF3B2E07), secondaryContainer = Color(0xFF4F431D), onSecondaryContainer = Color(0xFFF6DEA6),
    background = Color(0xFF121618), surface = Color(0xFF121618), surfaceVariant = Color(0xFF2A3134), onSurfaceVariant = Color(0xFFBFC8C9),
    surfaceContainerLow = Color(0xFF181D1F), surfaceContainer = Color(0xFF1C2224), surfaceContainerHigh = Color(0xFF252C2E),
    surfaceContainerHighest = Color(0xFF303739), error = Color(0xFFFFB4AB),
)

private val Light = lightColorScheme(
    primary = Color(0xFF226A4A), onPrimary = Color.White, primaryContainer = Color(0xFFC7F2DA), onPrimaryContainer = Color(0xFF002112),
    secondary = Color(0xFF6E5C22), onSecondary = Color.White, secondaryContainer = Color(0xFFF9E29F), onSecondaryContainer = Color(0xFF231B00),
    background = Color(0xFFF7F8F5), surface = Color(0xFFF7F8F5), surfaceVariant = Color(0xFFDFE5E0), onSurfaceVariant = Color(0xFF414A44),
    surfaceContainerLow = Color(0xFFF1F3EF), surfaceContainer = Color(0xFFEBEEEA), surfaceContainerHigh = Color(0xFFE5E9E4),
    surfaceContainerHighest = Color(0xFFDFE4DF),
)

val Good = Color(0xFF3FA66A)
val Bad = Color(0xFFD9534F)
val Warn = Color(0xFFD19A2E)

@Composable
fun JochessTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
