package com.github.bertrandgorge.fipnative.playback

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * Enveloppe le lecteur (local ou Cast) pour que les commandes « suivant / précédent »
 * (Bluetooth, casque, notification, Android Auto) changent toujours de station.
 *
 * Par défaut, `seekToPrevious()` revient au début de l'élément quand on est à plus de
 * 3 s : sur un direct, ça ne changerait jamais de station.
 */
@OptIn(UnstableApi::class)
class StationPlayer(player: Player) : ForwardingPlayer(player) {

    override fun seekToNext() = jump(+1)

    override fun seekToNextMediaItem() = jump(+1)

    override fun seekToPrevious() = jump(-1)

    override fun seekToPreviousMediaItem() = jump(-1)

    override fun hasNextMediaItem(): Boolean = mediaItemCount > 1

    override fun hasPreviousMediaItem(): Boolean = mediaItemCount > 1

    override fun isCommandAvailable(command: Int): Boolean =
        command in STATION_COMMANDS && mediaItemCount > 1 || super.isCommandAvailable(command)

    override fun getAvailableCommands(): Player.Commands {
        val commands = super.getAvailableCommands()
        return if (mediaItemCount > 1) commands.buildUpon().addAll(*STATION_COMMANDS).build() else commands
    }

    private fun jump(delta: Int) {
        val count = mediaItemCount
        if (count == 0) return
        val target = Math.floorMod(currentMediaItemIndex + delta, count)
        // Position par défaut = bord du direct.
        wrappedPlayer.seekToDefaultPosition(target)
    }

    private companion object {
        val STATION_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
    }
}
