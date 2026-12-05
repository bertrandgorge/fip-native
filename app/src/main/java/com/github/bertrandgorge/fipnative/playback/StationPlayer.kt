package com.github.bertrandgorge.fipnative.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.framework.CastSession
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt

/**
 * Enveloppe le lecteur (local ou Cast) pour que les commandes « suivant / précédent »
 * (Bluetooth, casque, notification, Android Auto) changent toujours de station.
 *
 * Par défaut, `seekToPrevious()` revient au début de l'élément quand on est à plus de
 * 3 s : sur un direct, ça ne changerait jamais de station.
 *
 * C'est aussi lui que voit la MediaSession : on y masque la position et la durée, qui n'ont
 * pas de sens sur une radio en direct (ExoPlayer renvoie la position dans la fenêtre glissante
 * du flux HLS, ce qu'Android Auto affichait comme un compteur bouclant sur quelques secondes).
 *
 * En Cast ([castSession] non nul), il expose aussi le volume du Chromecast, que CastPlayer
 * (Media3 1.5) ne gère pas : la MediaSession passe alors en lecture « distante » et les
 * touches de volume du téléphone règlent le volume du Chromecast.
 */
@OptIn(UnstableApi::class)
class StationPlayer(
    player: Player,
    private val castSession: (() -> CastSession?)? = null,
) : ForwardingPlayer(player) {

    private val listeners = CopyOnWriteArraySet<Player.Listener>()

    /** Dernier volume demandé, en attendant que le Chromecast confirme (appuis rapides). */
    private var requestedVolume: Int? = null

    private val isRemote: Boolean get() = castSession != null

    override fun addListener(listener: Player.Listener) {
        super.addListener(listener)
        listeners += listener
    }

    override fun removeListener(listener: Player.Listener) {
        super.removeListener(listener)
        listeners -= listener
    }

    override fun seekToNext() = jump(+1)

    override fun seekToNextMediaItem() = jump(+1)

    override fun seekToPrevious() = jump(-1)

    override fun seekToPreviousMediaItem() = jump(-1)

    override fun hasNextMediaItem(): Boolean = mediaItemCount > 1

    override fun hasPreviousMediaItem(): Boolean = mediaItemCount > 1

    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        in SEEK_COMMANDS -> false
        in STATION_COMMANDS -> mediaItemCount > 1 || super.isCommandAvailable(command)
        in VOLUME_COMMANDS -> isRemote || super.isCommandAvailable(command)
        else -> super.isCommandAvailable(command)
    }

    override fun getAvailableCommands(): Player.Commands {
        val builder = super.getAvailableCommands().buildUpon().removeAll(*SEEK_COMMANDS)
        if (mediaItemCount > 1) builder.addAll(*STATION_COMMANDS)
        if (isRemote) builder.addAll(*VOLUME_COMMANDS)
        return builder.build()
    }

    // --- Volume du Chromecast ------------------------------------------------------------------

    override fun getDeviceInfo(): DeviceInfo {
        val info = super.getDeviceInfo()
        if (!isRemote) return info
        return DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
            .setMinVolume(0)
            .setMaxVolume(VOLUME_STEPS)
            .setRoutingControllerId(info.routingControllerId)
            .build()
    }

    override fun getDeviceVolume(): Int {
        if (!isRemote) return super.getDeviceVolume()
        requestedVolume?.let { return it }
        val volume = castSession?.invoke()?.volume ?: return 0
        return (volume * VOLUME_STEPS).roundToInt().coerceIn(0, VOLUME_STEPS)
    }

    override fun isDeviceMuted(): Boolean =
        if (!isRemote) super.isDeviceMuted() else castSession?.invoke()?.isMute == true

    override fun setDeviceVolume(volume: Int, flags: Int) {
        if (!isRemote) return super.setDeviceVolume(volume, flags)
        val session = castSession?.invoke() ?: return
        val target = volume.coerceIn(0, VOLUME_STEPS)
        requestedVolume = target
        runCatching {
            if (session.isMute && target > 0) session.setMute(false)
            session.volume = target.toDouble() / VOLUME_STEPS
        }
        notifyDeviceVolume(target, muted = false)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun setDeviceVolume(volume: Int) {
        if (isRemote) setDeviceVolume(volume, 0) else super.setDeviceVolume(volume)
    }

    override fun increaseDeviceVolume(flags: Int) {
        if (isRemote) setDeviceVolume(deviceVolume + 1, flags) else super.increaseDeviceVolume(flags)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun increaseDeviceVolume() {
        if (isRemote) increaseDeviceVolume(0) else super.increaseDeviceVolume()
    }

    override fun decreaseDeviceVolume(flags: Int) {
        if (isRemote) setDeviceVolume(deviceVolume - 1, flags) else super.decreaseDeviceVolume(flags)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun decreaseDeviceVolume() {
        if (isRemote) decreaseDeviceVolume(0) else super.decreaseDeviceVolume()
    }

    override fun setDeviceMuted(muted: Boolean, flags: Int) {
        if (!isRemote) return super.setDeviceMuted(muted, flags)
        runCatching { castSession?.invoke()?.setMute(muted) }
        notifyDeviceVolume(deviceVolume, muted)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun setDeviceMuted(muted: Boolean) {
        if (isRemote) setDeviceMuted(muted, 0) else super.setDeviceMuted(muted)
    }

    /** Le volume a changé sur le Chromecast (depuis ce téléphone ou ailleurs). */
    fun onRemoteVolumeChanged() {
        if (!isRemote) return
        requestedVolume = null
        notifyDeviceVolume(deviceVolume, isDeviceMuted)
    }

    private fun notifyDeviceVolume(volume: Int, muted: Boolean) {
        listeners.forEach { it.onDeviceVolumeChanged(volume, muted) }
    }

    // --- Direct : ni position ni durée ---------------------------------------------------------

    /** Converti en PLAYBACK_POSITION_UNKNOWN côté MediaSession : Android Auto masque le temps. */
    override fun getCurrentPosition(): Long = POSITION_UNKNOWN

    override fun getContentPosition(): Long = POSITION_UNKNOWN

    override fun getDuration(): Long = C.TIME_UNSET

    override fun getContentDuration(): Long = C.TIME_UNSET

    override fun getBufferedPosition(): Long = 0

    override fun getContentBufferedPosition(): Long = 0

    override fun getTotalBufferedDuration(): Long = 0

    override fun getBufferedPercentage(): Int = 0

    private fun jump(delta: Int) {
        val count = mediaItemCount
        if (count == 0) return
        val target = Math.floorMod(currentMediaItemIndex + delta, count)
        // Position par défaut = bord du direct.
        wrappedPlayer.seekToDefaultPosition(target)
    }

    private companion object {
        /** Valeur de `PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN`. */
        const val POSITION_UNKNOWN = -1L

        /** Pas de déplacement dans un direct : Android Auto n'affiche alors pas de barre de progression. */
        val SEEK_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
        )

        /** Nombre de crans de volume du Chromecast (5 % par appui). */
        const val VOLUME_STEPS = 20

        @Suppress("DEPRECATION")
        val VOLUME_COMMANDS = intArrayOf(
            Player.COMMAND_GET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
            Player.COMMAND_ADJUST_DEVICE_VOLUME,
            Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        )

        val STATION_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
    }
}
