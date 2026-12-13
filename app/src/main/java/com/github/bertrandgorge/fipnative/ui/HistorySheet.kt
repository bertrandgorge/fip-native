package com.github.bertrandgorge.fipnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.bertrandgorge.fipnative.BuildConfig
import com.github.bertrandgorge.fipnative.R
import com.github.bertrandgorge.fipnative.data.PlayedTrack
import com.github.bertrandgorge.fipnative.data.RadioFranceApi
import com.github.bertrandgorge.fipnative.data.Station
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Période chargée à l'ouverture, puis à chaque « Charger plus » (maximum de l'API par requête). */
private const val PAGE_SEC = 24 * 3600L

/**
 * Titres passés sur [station] : les dernières 24 h à l'ouverture, puis 24 h de plus à chaque
 * demande. Chaque titre propose de le retrouver sur un service de streaming.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistorySheet(station: Station, onDismiss: () -> Unit) {
    val api = remember { RadioFranceApi(BuildConfig.RADIOFRANCE_TOKEN) }
    val scope = rememberCoroutineScope()
    var tracks by remember(station) { mutableStateOf<List<PlayedTrack>>(emptyList()) }
    /** Début de la période déjà chargée (on remonte le temps à partir de là). */
    var loadedFrom by remember(station) { mutableStateOf(System.currentTimeMillis() / 1000) }
    var loading by remember(station) { mutableStateOf(false) }
    var error by remember(station) { mutableStateOf<String?>(null) }

    fun loadMore() {
        if (loading) return
        loading = true
        error = null
        val end = loadedFrom
        val start = end - PAGE_SEC
        scope.launch {
            runCatching { api.history(station.apiId, start, end) }
                .onSuccess { older ->
                    tracks = (tracks + older).distinctBy { it.startEpochSec to it.title }
                    loadedFrom = start
                }
                .onFailure { error = it.message ?: "Erreur de chargement" }
            loading = false
        }
    }

    LaunchedEffect(station) { loadMore() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceColor,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                "Titres passés · ${station.fullName}",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                items(tracks, key = { "${it.startEpochSec}|${it.title}" }) { track ->
                    TrackRow(track)
                    HorizontalDivider(color = Background, modifier = Modifier.padding(horizontal = 20.dp))
                }
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            loading -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                            error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(error!!, color = OnSurfaceMuted, fontSize = 13.sp)
                                TextButton(onClick = ::loadMore) { Text("Réessayer") }
                            }
                            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                if (tracks.isEmpty()) {
                                    Text("Aucun morceau sur cette période.", color = OnSurfaceMuted, fontSize = 13.sp)
                                }
                                TextButton(onClick = ::loadMore) {
                                    Text("Remonter avant le ${formatDay(loadedFrom)}")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(track: PlayedTrack) {
    val now = System.currentTimeMillis() / 1000
    val onAir = track.startEpochSec <= now && (track.endEpochSec ?: 0) > now
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (onAir) "En cours" else formatTime(track.startEpochSec),
            fontSize = 12.sp,
            color = OnSurfaceMuted,
            modifier = Modifier.width(64.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(track.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            track.artist?.let { Text(it, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            listOfNotNull(track.album, track.year?.toString()).joinToString(" · ").takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 12.sp, color = OnSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(4.dp))
        ExternalLinkButton(track.title, track.artist)
    }
}

/** Services de streaming où chercher un titre. */
private enum class MusicService(val label: String, val searchUrl: (String) -> String) {
    YOUTUBE_MUSIC("YouTube Music", { "https://music.youtube.com/search?q=$it" }),
    SPOTIFY("Spotify", { "https://open.spotify.com/search/$it" }),
    DEEZER("Deezer", { "https://www.deezer.com/search/$it" }),
    APPLE_MUSIC("Apple Music (iTunes)", { "https://music.apple.com/search?term=$it" }),
}

/** Bouton qui propose de chercher le titre sur un service de streaming. */
@Composable
internal fun ExternalLinkButton(title: String, artist: String?) {
    val uriHandler = LocalUriHandler.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = "Écouter ailleurs", tint = OnSurfaceMuted)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val query = listOfNotNull(title, artist?.substringBefore(",")).joinToString(" ")
            // Les liens https s'ouvrent dans l'appli correspondante si elle est installée.
            val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            MusicService.entries.forEach { service ->
                DropdownMenuItem(
                    text = { Text(service.label) },
                    onClick = {
                        expanded = false
                        runCatching { uriHandler.openUri(service.searchUrl(encoded)) }
                    },
                )
            }
        }
    }
}

private val zone: ZoneId get() = ZoneId.systemDefault()
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH)

/** « 14:32 » aujourd'hui, « hier 14:32 », sinon « jeu. 4 déc. 14:32 ». */
private fun formatTime(epochSec: Long): String {
    val dateTime = Instant.ofEpochSecond(epochSec).atZone(zone)
    val today = LocalDate.now(zone)
    val time = dateTime.format(timeFormat)
    return when (dateTime.toLocalDate()) {
        today -> time
        today.minusDays(1) -> "hier\n$time"
        else -> "${dateTime.format(dayFormat)}\n$time"
    }
}

private fun formatDay(epochSec: Long): String =
    Instant.ofEpochSecond(epochSec).atZone(zone).format(DateTimeFormatter.ofPattern("d MMM à HH:mm", Locale.FRENCH))
