package com.tsukimochi.comfyviewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Scheme = darkColorScheme(
    primary = Color(0xFFB39DFF),
    onPrimary = Color(0xFF21005D),
    primaryContainer = Color(0xFF4A3A8C),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFF7FD4FF),
    background = Color(0xFF121218),
    surface = Color(0xFF16161E),
    surfaceVariant = Color(0xFF26263A),
    surfaceContainer = Color(0xFF1C1C28),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, content = content)
