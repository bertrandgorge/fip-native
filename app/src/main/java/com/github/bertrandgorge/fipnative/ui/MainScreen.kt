package com.github.bertrandgorge.fipnative.ui

import androidx.compose.foundation.BorderStroke
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.app.MediaRouteButton
import com.github.bertrandgorge.fipnative.R
import com.github.bertrandgorge.fipnative.data.NowPlaying
import com.github.bertrandgorge.fipnative.data.NowPlayingRepository
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.StationGroup
import com.github.bertrandgorge.fipnative.data.Stations
import com.github.bertrandgorge.fipnative.playback.StationArtwork
import com.google.android.gms.cast.framework.CastButtonFactory

private val SECTION_SPACING = 13.dp
private val BUTTON_SPACING = 7.dp

@Composable
fun MainScreen(
    onStationClick: (Station) -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    val state by NowPlayingRepository.state.collectAsStateWithLifecycle()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showArtwork by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Background)
            .safeDrawingPadding()
    ) {
        // Hauteur minimale = l'écran : l'espace libre se place entre la carte et les stations,
        // qui restent calées en bas (elles ne bougent pas si le titre passe sur deux lignes).
        // Sur un petit écran, le contenu dépasse et défile normalement.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            NowPlayingCard(
                state, onPlayPause, onNext, onPrevious,
                onHistory = { showHistory = true },
                onArtwork = { showArtwork = true },
            )
            Spacer(Modifier.height(SECTION_SPACING))
            Spacer(Modifier.weight(1f))
            StationGroup.entries.forEachIndexed { index, group ->
                if (index > 0) Spacer(Modifier.height(SECTION_SPACING))
                StationSection(group, state.station, onStationClick)
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    val station = state.station
    if (showHistory && station != null) {
        HistorySheet(station, onDismiss = { showHistory = false })
    }
    if (showArtwork && station != null) {
        ArtworkDialog(state, onDismiss = { showArtwork = false })
    }
}

@Composable
private fun NowPlayingCard(
    state: NowPlaying,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onHistory: () -> Unit,
    onArtwork: () -> Unit,
) {
    val stationColors = (state.station ?: Stations.default).colors()
    val accent = stationColors.background
    Surface(shape = RoundedCornerShape(16.dp), color = SurfaceColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            // Vignette calée en haut : elle ne bouge pas quand le titre passe sur deux lignes.
            Row(verticalAlignment = Alignment.Top) {
                Artwork(
                    state,
                    accent,
                    Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = state.station != null, onClickLabel = "Agrandir la pochette", onClick = onArtwork),
                )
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
                        Text(
                            if (state.isCastReconnecting) "Reconnexion à $it…" else "Diffusé sur $it",
                            fontSize = 12.sp,
                            color = OnSurfaceMuted,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Deux colonnes de même poids de part et d'autre : les contrôles restent centrés.
                Box(
                    Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    IconButton(onClick = onHistory) {
                        Icon(painterResource(R.drawable.ic_history), contentDescription = "Titres passés")
                    }
                }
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
                        CircularProgressIndicator(color = stationColors.content, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = if (state.isPlaying) "Pause" else "Lecture",
                            tint = stationColors.content,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                IconButton(onClick = onNext) {
                    Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Station suivante")
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    CastButton()
                }
            }
        }
    }
}

@Composable
private fun Artwork(state: NowPlaying, accent: Color, modifier: Modifier) {
    val station = state.station
    // Sans pochette, le logo de la station.
    val logo = remember(station?.id) {
        station?.let { s ->
            StationArtwork.forStation(s).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }
    }
    val bitmap = state.artwork ?: logo
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = "Pochette", contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier.background(accent.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_radio), contentDescription = null, tint = accent, modifier = Modifier.size(48.dp))
        }
    }
}

/** Pochette en grand, avec les infos du titre en cours et les liens vers les services de streaming. */
@Composable
private fun ArtworkDialog(state: NowPlaying, onDismiss: () -> Unit) {
    val accent = (state.station ?: Stations.default).colors().background
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = SurfaceColor,
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth(),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Toucher la pochette referme la popup.
                Artwork(
                    state,
                    accent,
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clickable(onClickLabel = "Fermer", onClick = onDismiss),
                )
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = (state.station?.fullName ?: "Radio France").uppercase(),
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        )
                        Text(
                            text = state.title ?: state.station?.fullName.orEmpty(),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        state.artist?.let { Text(it, fontSize = 16.sp) }
                        state.albumLine?.let { Text(it, fontSize = 13.sp, color = OnSurfaceMuted) }
                    }
                    state.title?.let { ExternalLinkButton(it, state.artist) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationSection(group: StationGroup, current: Station?, onStationClick: (Station) -> Unit) {
    // Material 3 réserve 48 dp de zone tactile autour de chaque bouton : on la lève pour que
    // toutes les stations tiennent sur un écran de téléphone.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        StationButtons(group, current, onStationClick)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationButtons(group: StationGroup, current: Station?, onStationClick: (Station) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(BUTTON_SPACING)) {
        Stations.inGroup(group).forEach { station ->
            val selected = station == current
            val colors = station.colors()
            Surface(
                onClick = { onStationClick(station) },
                shape = RoundedCornerShape(10.dp),
                color = colors.background,
                contentColor = colors.content,
                border = if (selected) BorderStroke(3.dp, Color.White) else null,
            ) {
                Text(
                    station.name,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
