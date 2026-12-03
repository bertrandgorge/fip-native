package com.github.bertrandgorge.fipnative.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.app.MediaRouteButton
import com.github.bertrandgorge.fipnative.R
import com.github.bertrandgorge.fipnative.data.NowPlaying
import com.github.bertrandgorge.fipnative.data.NowPlayingRepository
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.StationGroup
import com.github.bertrandgorge.fipnative.data.Stations
import com.google.android.gms.cast.framework.CastButtonFactory

@Composable
fun MainScreen(
    onStationClick: (Station) -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    val state by NowPlayingRepository.state.collectAsStateWithLifecycle()

    Box(
        Modifier
            .fillMaxSize()
            .background(Background)
            .safeDrawingPadding()
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                CastButton()
            }
            NowPlayingCard(state, onPlayPause, onNext, onPrevious)
            Spacer(Modifier.height(24.dp))
            StationGroup.entries.forEach { group ->
                StationSection(group, state.station, onStationClick)
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun NowPlayingCard(
    state: NowPlaying,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    val accent = state.station?.group?.color() ?: StationGroup.FIP.color()
    Surface(shape = RoundedCornerShape(16.dp), color = SurfaceColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(state, accent)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = (state.station?.fullName ?: "Radio France").uppercase(),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                    Text(
                        text = state.title ?: state.station?.fullName ?: "Choisissez une station",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    state.artist?.let {
                        Text(it, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    state.albumLine?.let {
                        Text(it, fontSize = 13.sp, color = OnSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    state.castDeviceName?.let {
                        Text("Diffusé sur $it", fontSize = 12.sp, color = OnSurfaceMuted)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrevious) {
                    Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = "Station précédente")
                }
                Spacer(Modifier.width(16.dp))
                FilledIconButton(
                    onClick = onPlayPause,
                    modifier = Modifier.size(64.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent),
                ) {
                    if (state.isBuffering) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = if (state.isPlaying) "Pause" else "Lecture",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                IconButton(onClick = onNext) {
                    Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Station suivante")
                }
            }
        }
    }
}

@Composable
private fun Artwork(state: NowPlaying, accent: Color) {
    val modifier = Modifier
        .size(96.dp)
        .clip(RoundedCornerShape(8.dp))
    val bitmap = state.artwork
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = "Pochette", contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier.background(accent.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_radio), contentDescription = null, tint = accent, modifier = Modifier.size(48.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationSection(group: StationGroup, current: Station?, onStationClick: (Station) -> Unit) {
    val color = group.color()
    Text(group.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = color)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Stations.inGroup(group).forEach { station ->
            val selected = station == current
            Surface(
                onClick = { onStationClick(station) },
                shape = CircleShape,
                color = if (selected) color else SurfaceColor,
                contentColor = Color.White,
            ) {
                Text(
                    station.name,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun CastButton() {
    AndroidView(
        factory = { context ->
            MediaRouteButton(context).apply {
                // Échoue si les Google Play Services sont absents : on garde juste un bouton inactif.
                runCatching { CastButtonFactory.setUpMediaRouteButton(context.applicationContext, this) }
            }
        },
        modifier = Modifier.size(48.dp),
    )
}
