package com.github.bertrandgorge.fipnative

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.Stations
import com.github.bertrandgorge.fipnative.playback.PlaybackService
import com.github.bertrandgorge.fipnative.playback.toMediaItem
import com.github.bertrandgorge.fipnative.ui.MainScreen
import com.github.bertrandgorge.fipnative.ui.FipTheme
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/** AppCompatActivity (et thème AppCompat) : requis par le bouton Cast (MediaRouteButton). */
class MainActivity : AppCompatActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        askNotificationPermission()

        setContent {
            FipTheme {
                MainScreen(
                    onStationClick = ::playStation,
                    onPlayPause = ::togglePlayPause,
                    onNext = { controller?.seekToNext() },
                    onPrevious = { controller?.seekToPrevious() },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture === future) controller = runCatching { future.get() }.getOrNull()
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onStop()
    }

    private fun playStation(station: Station) {
        val c = controller ?: return
        val index = Stations.indexOf(station.id)
        if (c.mediaItemCount == Stations.all.size && c.currentMediaItemIndex == index) {
            if (!c.playWhenReady) start(c)
            return
        }
        if (c.mediaItemCount == Stations.all.size) {
            c.seekToDefaultPosition(index)
        } else {
            // Le service remplace cet élément par la playlist complète (onSetMediaItems).
            c.setMediaItem(station.toMediaItem(forCast = false))
        }
        start(c)
    }

    private fun togglePlayPause() {
        val c = controller ?: return
        if (c.playWhenReady && c.playerError == null) c.pause() else start(c)
    }

    private fun start(c: Player) {
        if (c.playbackState == Player.STATE_IDLE) {
            // Après une erreur ou un arrêt : on repart du direct.
            c.seekToDefaultPosition()
            c.prepare()
        }
        c.play()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }
}
