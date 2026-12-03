package com.github.bertrandgorge.fipnative.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.github.bertrandgorge.fipnative.data.StationGroup

val Background = Color(0xFF1C1C1E)
val SurfaceColor = Color(0xFF2A2A2D)
val OnSurfaceMuted = Color(0xFFA0A0A6)

fun StationGroup.color(): Color = when (this) {
    StationGroup.FIP -> Color(0xFFE2007A)
    StationGroup.FRANCE_MUSIQUE -> Color(0xFFC8102E)
    StationGroup.AUTRES -> Color(0xFF3C7DD9)
}

@Composable
fun FipTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = StationGroup.FIP.color(),
            background = Background,
            surface = SurfaceColor,
            onBackground = Color.White,
            onSurface = Color.White,
        ),
        content = content,
    )
}
