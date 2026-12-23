package com.romshop.thorstore.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val StoreColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF0A1A33),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFF80CBC4),
    onSecondary = Color(0xFF003731),
    background = Color(0xFF0E0F14),
    onBackground = Color(0xFFE3E2E6),
    surface = Color(0xFF161821),
    onSurface = Color(0xFFE3E2E6),
    onSurfaceVariant = Color(0xFFC4C6D0),
    error = Color(0xFFCF6679),
)

@Composable
fun ThorRomStoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StoreColors,
        typography = Typography(),
        content = content,
    )
}
