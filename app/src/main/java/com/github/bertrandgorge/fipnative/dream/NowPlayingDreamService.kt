package com.github.bertrandgorge.fipnative.dream

import android.service.dreams.DreamService
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.github.bertrandgorge.fipnative.R
import com.github.bertrandgorge.fipnative.data.NowPlaying
import com.github.bertrandgorge.fipnative.data.NowPlayingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Économiseur d'écran (Paramètres › Affichage › Économiseur d'écran) : affiche l'heure,
 * la station et le titre en cours. Le bloc se déplace régulièrement pour éviter le marquage.
 */
class NowPlayingDreamService : DreamService() {

    private var scope: CoroutineScope? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        setContentView(R.layout.dream_now_playing)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        val content = findViewById<View>(R.id.dream_content)
        scope = MainScope().apply {
            launch { NowPlayingRepository.state.collect { render(it) } }
            launch { drift(content) }
        }
    }

    override fun onDreamingStopped() {
        scope?.cancel()
        scope = null
        super.onDreamingStopped()
    }

    private fun render(state: NowPlaying) {
        val station = findViewById<TextView>(R.id.dream_station)
        val title = findViewById<TextView>(R.id.dream_title)
        val artist = findViewById<TextView>(R.id.dream_artist)
        val album = findViewById<TextView>(R.id.dream_album)
        val artwork = findViewById<ImageView>(R.id.dream_artwork)

        val playing = state.isPlaying && state.station != null
        station.text = state.station?.fullName?.uppercase().orEmpty()
        station.visibility = if (playing) View.VISIBLE else View.GONE
        title.text = if (playing) state.title ?: state.station?.fullName else null
        title.visibility = if (playing) View.VISIBLE else View.GONE
        artist.text = state.artist
        artist.visibility = if (playing && state.artist != null) View.VISIBLE else View.GONE
        album.text = state.albumLine
        album.visibility = if (playing && state.albumLine != null) View.VISIBLE else View.GONE
        artwork.setImageBitmap(state.artwork)
        artwork.visibility = if (playing && state.artwork != null) View.VISIBLE else View.GONE
    }

    private suspend fun drift(content: View) {
        while (true) {
            val parent = content.parent as? View
            if (parent != null && parent.width > 0) {
                val maxX = (parent.width - content.width).coerceAtLeast(0)
                val maxY = (parent.height - content.height).coerceAtLeast(0)
                content.animate()
                    .x(Random.nextInt(maxX + 1).toFloat())
                    .y(Random.nextInt(maxY + 1).toFloat())
                    .setDuration(2_000)
                    .start()
            }
            delay(60_000)
        }
    }
}
