package com.github.bertrandgorge.fipnative.data

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** État courant de la lecture, partagé dans le process (UI, économiseur d'écran). */
data class NowPlaying(
    val station: Station? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val year: Int? = null,
    val artwork: Bitmap? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val castDeviceName: String? = null,
    /** Connexion au Chromecast perdue, le SDK tente de la rétablir (le récepteur joue toujours). */
    val isCastReconnecting: Boolean = false,
) {
    val albumLine: String?
        get() = listOfNotNull(album, year?.toString()).joinToString(" · ").ifBlank { null }
}

object NowPlayingRepository {
    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state.asStateFlow()

    fun update(transform: (NowPlaying) -> NowPlaying) = _state.update(transform)
}
