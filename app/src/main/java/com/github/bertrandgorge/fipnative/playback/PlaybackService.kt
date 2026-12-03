package com.github.bertrandgorge.fipnative.playback

import android.app.PendingIntent
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.github.bertrandgorge.fipnative.BuildConfig
import com.github.bertrandgorge.fipnative.MainActivity
import com.github.bertrandgorge.fipnative.data.ArtworkLookup
import com.github.bertrandgorge.fipnative.data.LiveInfo
import com.github.bertrandgorge.fipnative.data.NowPlayingRepository
import com.github.bertrandgorge.fipnative.data.RadioFranceApi
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.StationGroup
import com.github.bertrandgorge.fipnative.data.Stations
import com.google.android.gms.cast.framework.CastContext
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Service de lecture : porte la MediaSession (notification, écran de verrouillage,
 * boutons Bluetooth, Android Auto) et bascule entre le lecteur local et le Chromecast.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private lateinit var exoPlayer: ExoPlayer
    private var castPlayer: CastPlayer? = null
    private var castContext: CastContext? = null
    private lateinit var session: MediaLibrarySession

    private val scope = MainScope()
    private val api = RadioFranceApi(BuildConfig.RADIOFRANCE_TOKEN)
    private val artworkLookup = ArtworkLookup()
    private var metadataJob: Job? = null
    private var retryJob: Job? = null
    private var retryCount = 0

    /** Station courante, indépendante du lecteur (survit au passage local ⇄ Cast). */
    private var currentStation: Station = Stations.default

    private val prefs by lazy { getSharedPreferences("player", MODE_PRIVATE) }

    private val activePlayer: Player
        get() = (session.player as StationPlayer).wrappedPlayer

    private val isCasting: Boolean
        get() = castPlayer != null && activePlayer === castPlayer

    override fun onCreate() {
        super.onCreate()
        currentStation = Stations.byId(prefs.getString(KEY_STATION, null)) ?: Stations.default

        exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ALL
                setMediaItems(stationPlaylist(forCast = false), Stations.indexOf(currentStation.id), C.TIME_UNSET)
            }

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, StationPlayer(exoPlayer), LibraryCallback())
            .setSessionActivity(openApp)
            .build()

        exoPlayer.addListener(PlayerListener(exoPlayer))
        setupCast()
        publishState()
        refreshMetadata()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // On continue en arrière-plan si on joue, sinon on libère tout.
        if (!activePlayer.playWhenReady || activePlayer.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
        session.release()
        exoPlayer.release()
        NowPlayingRepository.update { it.copy(isPlaying = false, isBuffering = false, castDeviceName = null) }
        super.onDestroy()
    }

    // --- Chromecast -------------------------------------------------------------------------

    private fun setupCast() {
        val context = try {
            CastContext.getSharedInstance(this)
        } catch (e: Exception) {
            Log.w(TAG, "Cast indisponible (Play Services absents ?)", e)
            null
        } ?: return
        castContext = context

        val cast = CastPlayer(context)
        castPlayer = cast
        cast.addListener(PlayerListener(cast))
        cast.setSessionAvailabilityListener(object : SessionAvailabilityListener {
            override fun onCastSessionAvailable() {
                switchTo(cast, playWhenReady = true)
            }

            override fun onCastSessionUnavailable() {
                switchTo(exoPlayer, playWhenReady = false)
            }
        })
        if (cast.isCastSessionAvailable) switchTo(cast, playWhenReady = true)
    }

    private fun switchTo(target: Player, playWhenReady: Boolean) {
        val previous = activePlayer
        if (previous === target) return
        previous.stop()
        previous.clearMediaItems()

        target.repeatMode = Player.REPEAT_MODE_ALL
        target.setMediaItems(
            stationPlaylist(forCast = target === castPlayer),
            Stations.indexOf(currentStation.id),
            C.TIME_UNSET,
        )
        target.playWhenReady = playWhenReady
        target.prepare()
        session.player = StationPlayer(target)

        publishState()
        refreshMetadata()
    }

    // --- État & métadonnées -----------------------------------------------------------------

    private inner class PlayerListener(private val owner: Player) : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (owner !== activePlayer) return

            val station = Stations.byId(owner.currentMediaItem?.mediaId)
            if (station != null && station != currentStation) {
                currentStation = station
                prefs.edit().putString(KEY_STATION, station.id).apply()
                refreshMetadata()
            } else if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && owner.playWhenReady) {
                // Reprise après une pause : on relance le suivi des titres.
                if (metadataJob?.isActive != true) refreshMetadata()
            }
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && owner.playbackState == Player.STATE_READY) {
                retryCount = 0
            }
            publishState()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (owner !== exoPlayer || owner !== activePlayer) return
            Log.w(TAG, "Erreur de lecture", error)
            if (!owner.playWhenReady || retryCount >= MAX_RETRIES) return
            retryCount++
            retryJob?.cancel()
            retryJob = scope.launch {
                delay(2_000L * retryCount)
                if (owner.playerError != null) {
                    owner.seekToDefaultPosition()
                    owner.prepare()
                }
            }
        }
    }

    private fun publishState() {
        val player = activePlayer
        val deviceName = if (isCasting) castContext?.sessionManager?.currentCastSession?.castDevice?.friendlyName else null
        NowPlayingRepository.update {
            it.copy(
                station = currentStation,
                isPlaying = player.playWhenReady && player.playerError == null,
                isBuffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING,
                castDeviceName = deviceName,
            )
        }
    }

    /**
     * Interroge l'API Radio France pour la station courante, puis de nouveau à la fin
     * prévue du morceau (ou toutes les 30 s), tant que la lecture est demandée.
     */
    private fun refreshMetadata() {
        metadataJob?.cancel()
        val station = currentStation
        applyInfo(station, null, null)
        if (!api.isConfigured) return

        metadataJob = scope.launch {
            var lastKey: String? = null
            while (isActive) {
                val info = runCatching { api.live(station.apiId) }.getOrNull()
                val key = info?.let { "${it.title}|${it.artist}" }
                if (key != lastKey) {
                    lastKey = key
                    applyInfo(station, info, null)
                    if (info != null && info.isSong) {
                        val art = artworkLookup.find(info.artist, info.title, info.album)
                        if (art != null && station == currentStation) applyInfo(station, info, art)
                    }
                }
                if (!activePlayer.playWhenReady) break
                delay(nextPollDelayMs(info))
            }
        }
    }

    private fun nextPollDelayMs(info: LiveInfo?): Long {
        val end = info?.endEpochSec ?: return DEFAULT_POLL_MS
        val untilEnd = end * 1000 - System.currentTimeMillis() + 3_000
        return untilEnd.coerceIn(MIN_POLL_MS, DEFAULT_POLL_MS * 4)
    }

    private fun applyInfo(station: Station, info: LiveInfo?, artwork: ByteArray?) {
        if (station != currentStation) return
        val bitmap = artwork?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        NowPlayingRepository.update {
            it.copy(
                station = station,
                title = info?.title,
                artist = info?.artist,
                album = info?.album,
                year = info?.year,
                artwork = bitmap,
            )
        }

        // Côté lecteur local, on remplace les métadonnées de l'élément en cours : ExoPlayer
        // le fait sans interrompre le flux (même URI). Elles alimentent la notification,
        // l'écran de verrouillage, l'AVRCP Bluetooth et Android Auto.
        // Sur Chromecast, remplacer l'élément relancerait le flux : on s'en abstient.
        val player = activePlayer
        if (player !== exoPlayer) return
        val index = player.currentMediaItemIndex
        val current = player.currentMediaItem ?: return
        if (current.mediaId != station.id) return
        player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(station.metadata(info, artwork)).build())
    }

    // --- Navigation (Android Auto) et résolution des éléments --------------------------------

    private fun resolvePlaylist(requested: MediaItem?): MediaItemsWithStartPosition {
        val index = Stations.indexOf(requested?.mediaId).takeIf { it >= 0 }
            ?: Stations.indexOf(currentStation.id)
        return MediaItemsWithStartPosition(stationPlaylist(isCasting), index, C.TIME_UNSET)
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(rootItem(), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children: List<MediaItem>? = when (parentId) {
                ROOT_ID -> StationGroup.entries.map { it.toBrowsableItem() }
                else -> StationGroup.entries.firstOrNull { it.mediaId == parentId }
                    ?.let { group -> Stations.inGroup(group).map { it.toBrowsableItem() } }
            }
            return Futures.immediateFuture(
                if (children == null) LibraryResult.ofError<ImmutableList<MediaItem>>(LibraryResult.RESULT_ERROR_BAD_VALUE)
                else LibraryResult.ofItemList(children, params)
            )
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = Stations.byId(mediaId)?.toBrowsableItem()
                ?: StationGroup.entries.firstOrNull { it.mediaId == mediaId }?.toBrowsableItem()
            return Futures.immediateFuture(
                if (item == null) LibraryResult.ofError<MediaItem>(LibraryResult.RESULT_ERROR_BAD_VALUE)
                else LibraryResult.ofItem(item, null)
            )
        }

        /** Les contrôleurs (Auto, UI) n'envoient qu'un mediaId : on le résout en flux réel. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(
                mediaItems.mapNotNull { Stations.byId(it.mediaId)?.toMediaItem(isCasting) }.toMutableList()
            )

        /** Choisir une station charge toujours la playlist complète, pour que next/prev fonctionne. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val requested = mediaItems.getOrNull(if (startIndex == C.INDEX_UNSET) 0 else startIndex)
            return Futures.immediateFuture(resolvePlaylist(requested))
        }

        /** Bouton « lecture » Bluetooth / Auto alors que l'app n'est pas lancée. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaItemsWithStartPosition> =
            Futures.immediateFuture(resolvePlaylist(null))
    }

    private companion object {
        const val TAG = "PlaybackService"
        const val KEY_STATION = "station"
        const val DEFAULT_POLL_MS = 30_000L
        const val MIN_POLL_MS = 10_000L
        const val MAX_RETRIES = 5
    }
}
