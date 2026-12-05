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
import android.view.KeyEvent
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import com.github.bertrandgorge.fipnative.data.NowPlayingRepository
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.Stations
import com.github.bertrandgorge.fipnative.playback.PlaybackService
import com.github.bertrandgorge.fipnative.playback.StationArtwork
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
        StationArtwork.init(this)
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

    /**
     * En Cast, les touches de volume règlent le Chromecast. La MediaSession le fait déjà au
     * niveau du système (lecture « distante »), mais certaines versions d'Android (12) ne
     * transmettent plus ces touches aux sessions Cast : on les intercepte donc ici aussi.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        val c = controller
        if ((up || down) && c != null && NowPlayingRepository.state.value.castDeviceName != null &&
            c.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE &&
            c.isCommandAvailable(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (up) c.increaseDeviceVolume(C.VOLUME_FLAG_SHOW_UI) else c.decreaseDeviceVolume(C.VOLUME_FLAG_SHOW_UI)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }
}
