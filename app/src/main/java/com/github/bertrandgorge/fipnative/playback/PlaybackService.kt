package com.github.bertrandgorge.fipnative.playback

import android.app.PendingIntent
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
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
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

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

    /** Jusqu'à quand la ligne « artiste » affiche le nom de la station après un changement. */
    private var stationBannerUntil = 0L
    private var stationBannerJob: Job? = null
    private var shownInfo: LiveInfo? = null
    private var shownArtwork: ByteArray? = null
    private var retryJob: Job? = null
    private var retryCount = 0
    private var castReconnectTimeout: Job? = null

    /** Début de la coupure du flux local (horloge elapsedRealtime), ou `null` s'il joue. */
    private var streamLostAt: Long? = null
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }

    /** Dernière suspension de session : appareil concerné, état de lecture, heure. */
    private var lastSuspension: Suspension? = null

    /** Reconnexion automatique en cours après une perte involontaire du Chromecast. */
    private var autoReconnect: AutoReconnect? = null

    private class Suspension(val deviceId: String?, val deviceName: String?, val wasPlaying: Boolean, val atMs: Long)

    private class AutoReconnect(val deviceId: String, val deviceName: String?, val job: Job) {
        var selecting = false
    }

    private val mediaRouter by lazy { MediaRouter.getInstance(this) }

    /** Station courante, indépendante du lecteur (survit au passage local ⇄ Cast). */
    private var currentStation: Station = Stations.default
        set(value) {
            field = value
            prefs.edit().putString(KEY_LAST_STATION, value.id).apply()
        }

    /** Garde la dernière station écoutée, pour la reprise depuis la voiture ou le Bluetooth. */
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private val activePlayer: Player
        get() = (session.player as StationPlayer).wrappedPlayer

    private val isCasting: Boolean
        get() = castPlayer != null && activePlayer === castPlayer

    override fun onCreate() {
        super.onCreate()
        StationArtwork.init(this)
        // L'app démarre toujours sur Fip (valeur initiale de currentStation) ; on navigue ensuite
        // avec suivant / précédent. Seule la reprise (onPlaybackResumption) relit la dernière station.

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
        connectivity?.registerDefaultNetworkCallback(networkWatcher)
        publishState()
        refreshMetadata()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // On continue en arrière-plan si on joue, sinon on libère tout.
        if (!activePlayer.playWhenReady || activePlayer.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        cancelAutoReconnect(null)
        runCatching { connectivity?.unregisterNetworkCallback(networkWatcher) }
        scope.cancel()
        if (castContext != null) mediaRouter.removeCallback(castRouteWatcher)
        castContext?.sessionManager?.removeSessionManagerListener(castSessionListener, CastSession::class.java)
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
        session.release()
        exoPlayer.release()
        NowPlayingRepository.update { it.copy(isPlaying = false, isBuffering = false, castDeviceName = null, isCastReconnecting = false) }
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
        // Les deux rappels sont différés : CastPlayer les appelle avant d'avoir mis à jour
        // son propre état, et l'état de la session (suspendue ou non) doit être à jour.
        cast.setSessionAvailabilityListener(object : SessionAvailabilityListener {
            override fun onCastSessionAvailable() {
                scope.launch { onCastConnected(cast) }
            }

            override fun onCastSessionUnavailable() {
                // Media3 signale aussi une simple suspension (perte réseau, changement de point
                // d'accès) comme une indisponibilité : dans ce cas on reste en mode Cast, le
                // Chromecast continue de jouer et le SDK va tenter de reprendre la session.
                scope.launch {
                    if (cast.isCastSessionAvailable) return@launch
                    if (isCastReconnecting()) publishState() else switchTo(exoPlayer, playWhenReady = false)
                }
            }
        })
        context.sessionManager.addSessionManagerListener(castSessionListener, CastSession::class.java)
        mediaRouter.addCallback(castRouteSelector, castRouteWatcher, 0)
        if (cast.isCastSessionAvailable) scope.launch { onCastConnected(cast) }
    }

    /** Suit les suspensions / reprises de session, que CastPlayer ne distingue pas d'une fin. */
    private val castSessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            Log.i(TAG, "Cast : session suspendue (raison $reason), casting=$isCasting")
            if (!isCasting) return
            lastSuspension = Suspension(
                deviceId = session.castDevice?.deviceId,
                deviceName = session.castDevice?.friendlyName,
                wasPlaying = activePlayer.playWhenReady,
                atMs = System.currentTimeMillis(),
            )
            publishState()
            castReconnectTimeout?.cancel()
            castReconnectTimeout = scope.launch {
                delay(CAST_RECONNECT_TIMEOUT_MS)
                // Toujours injoignable : on abandonne la session (sans arrêter le récepteur,
                // qu'on ne peut de toute façon pas joindre) et on repasse en local.
                if (isCastReconnecting()) castContext?.sessionManager?.endCurrentSession(false)
            }
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {
            Log.i(TAG, "Cast : reprise de la session en cours…")
            publishState()
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            Log.i(TAG, "Cast : session reprise (wasSuspended=$wasSuspended)")
            lastSuspension = null
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            Log.i(TAG, "Cast : échec de la reprise (erreur $error)")
            onCastLost()
        }

        override fun onSessionEnding(session: CastSession) {
            Log.i(TAG, "Cast : fin de session en cours…")
        }

        override fun onSessionEnded(session: CastSession, error: Int) {
            Log.i(TAG, "Cast : session terminée (erreur $error)")
            onCastLost()
        }

        override fun onSessionStarting(session: CastSession) {
            Log.i(TAG, "Cast : démarrage d'une session vers ${session.castDevice?.friendlyName}…")
            // L'utilisateur a choisi lui-même un appareil : on ne force plus la reconnexion.
            if (autoReconnect?.selecting == false) cancelAutoReconnect("autre appareil choisi")
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            Log.i(TAG, "Cast : session démarrée vers ${session.castDevice?.friendlyName}")
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            Log.i(TAG, "Cast : échec du démarrage de session (erreur $error)")
            // La reconnexion automatique réessaiera au prochain passage.
            autoReconnect?.selecting = false
        }
    }

    private fun isCastReconnecting(): Boolean =
        castContext?.sessionManager?.currentCastSession?.let { it.isSuspended || it.isResuming } == true

    private fun onCastLost() {
        castReconnectTimeout?.cancel()
        // Perte involontaire (réseau) si la session avait été suspendue juste avant ; un
        // « Arrêter la diffusion » volontaire termine la session sans suspension préalable.
        val suspension = lastSuspension?.takeIf { System.currentTimeMillis() - it.atMs < INVOLUNTARY_LOSS_WINDOW_MS }
        lastSuspension = null
        scope.launch {
            val cast = castPlayer ?: return@launch
            if (activePlayer === cast && !cast.isCastSessionAvailable) {
                Log.i(TAG, "Cast perdu : retour au lecteur local")
                switchTo(exoPlayer, playWhenReady = false)
            }
            val deviceId = suspension?.deviceId
            if (suspension != null && suspension.wasPlaying && deviceId != null) {
                startAutoReconnect(deviceId, suspension.deviceName)
            }
        }
    }

    // --- Reconnexion automatique ---------------------------------------------------------

    private val castRouteSelector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
    }

    /**
     * Quand le Chromecast disparaît du réseau, Android rebascule la sortie sur le téléphone
     * avec la raison ROUTE_CHANGED ; un « Arrêter la diffusion » donne STOPPED. On s'en sert
     * pour repérer une perte involontaire, même sans suspension de session préalable.
     */
    private val castRouteWatcher = object : MediaRouter.Callback() {
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) {
            Log.i(TAG, "Sortie ${route.name} désélectionnée (raison $reason)")
            if (reason != MediaRouter.UNSELECT_REASON_ROUTE_CHANGED || !isCasting) return
            val device = CastDevice.getFromBundle(route.extras) ?: return
            val now = System.currentTimeMillis()
            if (lastSuspension?.takeIf { now - it.atMs < INVOLUNTARY_LOSS_WINDOW_MS } != null) return
            lastSuspension = Suspension(device.deviceId, device.friendlyName, activePlayer.playWhenReady, now)
        }
    }

    /**
     * Après une perte involontaire (wifi coupé, changement de point d'accès), le SDK Cast
     * abandonne la session dès que l'appareil disparaît du réseau. On surveille son retour
     * pendant quelques minutes et on s'y reconnecte : [onCastConnected] reprend alors la
     * lecture en cours sur le Chromecast, ou relance la station s'il s'est arrêté.
     */
    private fun startAutoReconnect(deviceId: String, deviceName: String?) {
        cancelAutoReconnect(null)
        Log.i(TAG, "Reconnexion auto : surveillance du retour de $deviceName")
        val job = scope.launch {
            val deadline = System.currentTimeMillis() + AUTO_RECONNECT_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                delay(AUTO_RECONNECT_POLL_MS)
                mediaRouter.routes.forEach(::tryAutoReconnect)
            }
            cancelAutoReconnect("délai dépassé, $deviceName introuvable")
        }
        autoReconnect = AutoReconnect(deviceId, deviceName, job)
        mediaRouter.addCallback(castRouteSelector, autoReconnectRouteCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        publishState()
    }

    private fun cancelAutoReconnect(reason: String?) {
        val pending = autoReconnect ?: return
        autoReconnect = null
        if (reason != null) Log.i(TAG, "Reconnexion auto annulée : $reason")
        pending.job.cancel()
        mediaRouter.removeCallback(autoReconnectRouteCallback)
        publishState()
    }

    private val autoReconnectRouteCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = tryAutoReconnect(route)
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = tryAutoReconnect(route)
    }

    private fun tryAutoReconnect(route: MediaRouter.RouteInfo) {
        val pending = autoReconnect ?: return
        if (pending.selecting || route.isSelected || !route.isEnabled) return
        if (CastDevice.getFromBundle(route.extras)?.deviceId != pending.deviceId) return
        Log.i(TAG, "Reconnexion auto : ${route.name} est de retour, reconnexion")
        pending.selecting = true
        mediaRouter.selectRoute(route)
    }

    /**
     * Session Cast (re)connectée. Si le Chromecast joue déjà une de nos stations (reprise
     * après une coupure réseau, ou reconnexion à une diffusion restée orpheline), on se
     * raccroche à sa lecture au lieu de recharger le flux.
     */
    private suspend fun onCastConnected(cast: CastPlayer) {
        castReconnectTimeout?.cancel()
        if (!cast.isCastSessionAvailable) return
        cancelAutoReconnect(null)
        castContext?.sessionManager?.currentCastSession?.let {
            it.removeCastListener(castVolumeListener)
            it.addCastListener(castVolumeListener)
        }
        if (activePlayer === cast) {
            // Reprise après suspension : le récepteur n'a jamais cessé de jouer.
            Log.i(TAG, "Cast reconnecté : lecture conservée")
            (session.player as? StationPlayer)?.onRemoteVolumeChanged()
            publishState()
            return
        }
        val client = castContext?.sessionManager?.currentCastSession?.remoteMediaClient
        val remoteStation = client?.let { awaitRemotePlayingStation(it) }
        if (activePlayer === cast || !cast.isCastSessionAvailable) return
        if (remoteStation == null) {
            Log.i(TAG, "Cast connecté : chargement de ${currentStation.id}")
            switchTo(cast, playWhenReady = true)
            return
        }
        Log.i(TAG, "Cast connecté : le Chromecast joue déjà ${remoteStation.id}, on s'y raccroche")
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        currentStation = remoteStation
        session.player = stationPlayer(cast)
        publishState()
        refreshMetadata()
    }

    /** Station que le récepteur est en train de jouer, ou `null` (rien, ou autre chose). */
    private suspend fun awaitRemotePlayingStation(client: RemoteMediaClient): Station? {
        if (client.mediaStatus == null) {
            withTimeoutOrNull(REMOTE_STATUS_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val callback = object : RemoteMediaClient.Callback() {
                        override fun onStatusUpdated() {
                            client.unregisterCallback(this)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                    client.registerCallback(callback)
                    cont.invokeOnCancellation { client.unregisterCallback(callback) }
                    client.requestStatus()
                }
            }
        }
        val status = client.mediaStatus ?: return null
        val active = status.playerState == MediaStatus.PLAYER_STATE_PLAYING ||
            status.playerState == MediaStatus.PLAYER_STATE_BUFFERING
        // Media3 utilise le mediaId (= identifiant de station) comme contentId côté Cast.
        return if (active) Stations.byId(status.mediaInfo?.contentId) else null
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
        session.player = stationPlayer(target)

        publishState()
        refreshMetadata()
    }

    /** En Cast, le lecteur exposé à la session pilote aussi le volume du Chromecast. */
    private fun stationPlayer(target: Player): StationPlayer =
        if (target === castPlayer) StationPlayer(target) { castContext?.sessionManager?.currentCastSession }
        else StationPlayer(target)

    /** Volume changé sur le Chromecast : on le répercute (curseur de volume système). */
    private val castVolumeListener = object : Cast.Listener() {
        override fun onVolumeChanged() {
            (session.player as? StationPlayer)?.onRemoteVolumeChanged()
        }
    }

    // --- État & métadonnées -----------------------------------------------------------------

    private inner class PlayerListener(private val owner: Player) : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (owner !== activePlayer) return

            val station = Stations.byId(owner.currentMediaItem?.mediaId)
            if (station != null && station != currentStation) {
                currentStation = station
                refreshMetadata(announceStation = true)
            } else if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && owner.playWhenReady) {
                // Reprise après une pause : on relance le suivi des titres.
                if (metadataJob?.isActive != true) refreshMetadata()
            }
            if (owner === exoPlayer && events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && owner.playWhenReady) {
                // L'utilisateur a relancé la lecture sur le téléphone : on ne récupère plus le Cast.
                cancelAutoReconnect("lecture locale relancée")
            }
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && owner.playbackState == Player.STATE_READY) {
                retryCount = 0
                streamLostAt = null
            }
            publishState()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (owner !== exoPlayer || owner !== activePlayer) return
            Log.w(TAG, "Erreur de lecture", error)
            if (!owner.playWhenReady) return
            if (streamLostAt == null) streamLostAt = SystemClock.elapsedRealtime()
            if (retryCount >= MAX_RETRIES) return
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

    // --- Retour du réseau ------------------------------------------------------------------

    /**
     * Quand Internet revient (réseau validé), on relance le flux local s'il a été coupé il y a
     * moins de [STREAM_RESUME_WINDOW_MS] et que l'utilisateur n'a pas mis en pause entre-temps.
     * Les nouvelles tentatives de [PlayerListener.onPlayerError] s'épuisent en une trentaine
     * de secondes ; ceci couvre les coupures plus longues (tunnel, zone blanche).
     */
    private val networkWatcher = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
            scope.launch { onInternetBack() }
        }
    }

    private fun onInternetBack() {
        val lostAt = streamLostAt ?: return
        if (activePlayer !== exoPlayer || exoPlayer.playerError == null) return
        if (!exoPlayer.playWhenReady) {
            streamLostAt = null
            return
        }
        if (SystemClock.elapsedRealtime() - lostAt > STREAM_RESUME_WINDOW_MS) {
            Log.i(TAG, "Réseau retrouvé, mais flux perdu depuis trop longtemps : pas de reprise")
            streamLostAt = null
            return
        }
        Log.i(TAG, "Réseau retrouvé : relance du flux")
        retryJob?.cancel()
        retryCount = 0
        exoPlayer.seekToDefaultPosition()
        exoPlayer.prepare()
    }

    private fun publishState() {
        val player = activePlayer
        val deviceName = if (isCasting) castContext?.sessionManager?.currentCastSession?.castDevice?.friendlyName else null
        val pendingReconnect = autoReconnect
        val reconnecting = (isCasting && isCastReconnecting()) || pendingReconnect != null
        NowPlayingRepository.update {
            it.copy(
                station = currentStation,
                isPlaying = player.playWhenReady && player.playerError == null,
                isBuffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING,
                castDeviceName = deviceName ?: pendingReconnect?.deviceName,
                isCastReconnecting = reconnecting,
            )
        }
    }

    /**
     * Interroge l'API Radio France pour la station courante, puis de nouveau à la fin
     * prévue du morceau (ou toutes les 30 s), tant que la lecture est demandée.
     */
    private fun refreshMetadata(announceStation: Boolean = false) {
        metadataJob?.cancel()
        val station = currentStation
        if (announceStation) {
            // Pendant quelques secondes, la ligne « artiste » affiche la station (Android Auto,
            // Bluetooth, notification), puis repasse à l'artiste du morceau.
            stationBannerUntil = System.currentTimeMillis() + STATION_BANNER_MS
            stationBannerJob?.cancel()
            stationBannerJob = scope.launch {
                delay(STATION_BANNER_MS)
                applyInfo(station, shownInfo, shownArtwork)
            }
        }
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
        shownInfo = info
        shownArtwork = artwork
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
        val showStation = System.currentTimeMillis() < stationBannerUntil
        player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(station.metadata(info, artwork, showStation)).build())
    }

    // --- Navigation (Android Auto) et résolution des éléments --------------------------------

    private fun resolvePlaylist(requested: MediaItem?): MediaItemsWithStartPosition {
        val index = Stations.indexOf(requested?.mediaId).takeIf { it >= 0 }
            ?: Stations.indexOf(currentStation.id)
        return MediaItemsWithStartPosition(stationPlaylist(isCasting), index, C.TIME_UNSET)
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        /**
         * Le contrôleur « notification » définit ce qu'expose la session système (Android Auto,
         * Bluetooth, écran de verrouillage). On lui retire l'accès à la playlist : la session
         * ne publie plus de file d'attente et Android Auto masque son bouton. Suivant /
         * précédent restent disponibles ; l'appli elle-même garde l'accès complet.
         */
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            if (!result.isAccepted || !session.isMediaNotificationController(controller)) return result
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(result.availableSessionCommands)
                .setAvailablePlayerCommands(
                    result.availablePlayerCommands.buildUpon().remove(Player.COMMAND_GET_TIMELINE).build()
                )
                .build()
        }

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

        /** Bouton « lecture » Bluetooth / Auto alors que l'app n'est pas lancée : on reprend la dernière station. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            Stations.byId(prefs.getString(KEY_LAST_STATION, null))?.let { currentStation = it }
            return Futures.immediateFuture(resolvePlaylist(null))
        }
    }

    private companion object {
        const val TAG = "PlaybackService"
        const val PREFS_NAME = "playback"
        const val KEY_LAST_STATION = "last_station"
        const val DEFAULT_POLL_MS = 30_000L
        const val MIN_POLL_MS = 10_000L
        const val MAX_RETRIES = 5
        const val STREAM_RESUME_WINDOW_MS = 2 * 60_000L
        const val CAST_RECONNECT_TIMEOUT_MS = 2 * 60_000L
        const val INVOLUNTARY_LOSS_WINDOW_MS = 30_000L
        const val STATION_BANNER_MS = 5_000L
        const val AUTO_RECONNECT_TIMEOUT_MS = 3 * 60_000L
        const val AUTO_RECONNECT_POLL_MS = 5_000L
        const val REMOTE_STATUS_TIMEOUT_MS = 2_000L
    }
}
