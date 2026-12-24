package com.geminiscreentranslator.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val colors = darkColorScheme(
    primary = Color(0xFFB4C5FF),
    onPrimary = Color(0xFF10296D),
    primaryContainer = Color(0xFF2C4185),
    onPrimaryContainer = Color(0xFFDCE2FF),
    background = Color(0xFF101318),
    onBackground = Color(0xFFE2E4EC),
    surface = Color(0xFF101318),
    onSurface = Color(0xFFE2E4EC),
    surfaceContainerHigh = Color(0xFF1C2028),
    surfaceContainerHighest = Color(0xFF272B34),
    onSurfaceVariant = Color(0xFFB9BECC),
    outline = Color(0xFF6F7585),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, content = content)
