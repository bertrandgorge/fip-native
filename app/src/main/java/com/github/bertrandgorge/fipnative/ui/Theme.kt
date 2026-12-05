package com.github.bertrandgorge.fipnative.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.StationGroup

val Background = Color(0xFF1C1C1E)
val SurfaceColor = Color(0xFF2A2A2D)
val OnSurfaceMuted = Color(0xFFA0A0A6)

fun StationGroup.color(): Color = when (this) {
    StationGroup.FIP -> Color(0xFFE2007A)
    StationGroup.FRANCE_MUSIQUE -> Color(0xFFA90042)
    StationGroup.AUTRES -> Color(0xFF3C7DD9)
}

/** Couleurs de marque d'une station : fond et texte. */
data class StationColors(val background: Color, val content: Color)

fun Station.colors(): StationColors = when {
    id.startsWith("fip") -> StationColors(Color(0xFFE2007A), Color.White)
    id.startsWith("francemusique") -> StationColors(Color(0xFFA90042), Color.White)
    id.startsWith("franceinter") -> StationColors(Color(0xFFE20134), Color.White)
    id.startsWith("franceinfo") -> StationColors(Color(0xFFFFC300), Color(0xFF181B1F))
    id.startsWith("franceculture") -> StationColors(Color(0xFF722A80), Color.White)
    else -> StationColors(group.color(), Color.White)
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
