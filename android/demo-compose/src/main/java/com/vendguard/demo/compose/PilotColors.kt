package com.vendguard.demo.compose

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal val pilotLightColors = lightColorScheme(
    primary = Color(0xFF101579), onPrimary = Color.White,
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF14172D),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF14172D),
    surfaceVariant = Color(0xFFEFF1FB), onSurfaceVariant = Color(0xFF474E69),
    outline = Color(0xFF727995), secondaryContainer = Color(0xFFEFF1FB),
    onSecondaryContainer = Color(0xFF14172D),
)

internal val pilotDarkColors = darkColorScheme(
    primary = Color(0xFFBBC4FF), onPrimary = Color(0xFF11154B),
    background = Color(0xFF101223), onBackground = Color(0xFFEFF1FF),
    surface = Color(0xFF191C33), onSurface = Color(0xFFEFF1FF),
    surfaceVariant = Color(0xFF292E50), onSurfaceVariant = Color(0xFFC1C7E0),
    outline = Color(0xFFA8B0CF), secondaryContainer = Color(0xFF292E50),
    onSecondaryContainer = Color(0xFFEFF1FF),
)
