package com.github.bertrandgorge.fipnative.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import com.github.bertrandgorge.fipnative.data.LiveInfo
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.data.StationGroup
import com.github.bertrandgorge.fipnative.data.Stations

const val ROOT_ID = "root"

/** Playlist de toutes les stations : next/prev passe d'une station à l'autre. */
fun stationPlaylist(forCast: Boolean): List<MediaItem> = Stations.all.map { it.toMediaItem(forCast) }

fun Station.toMediaItem(forCast: Boolean, mediaMetadata: MediaMetadata = this.metadata(null, null)): MediaItem =
    MediaItem.Builder()
        .setMediaId(id)
        .setUri(if (forCast) aacUrl else hlsUrl)
        .setMimeType(if (forCast) MimeTypes.AUDIO_AAC else MimeTypes.APPLICATION_M3U8)
        .setMediaMetadata(mediaMetadata)
        .build()

/**
 * Métadonnées affichées par la notification, l'écran de verrouillage, le Bluetooth et Android Auto.
 *
 * Android Auto n'affiche que le titre et l'artiste (ni le sous-titre ni le nom de station).
 * Juste après un changement de station ([showStation]), la ligne « artiste » affiche donc la
 * station ; ensuite l'artiste du morceau (ou la station s'il n'y en a pas, ex. une émission).
 * Sans infos sur le morceau, le titre est déjà le nom de la station : rien en dessous.
 */
fun Station.metadata(info: LiveInfo?, artwork: ByteArray?, showStation: Boolean = false): MediaMetadata =
    MediaMetadata.Builder()
        .setTitle(info?.title ?: fullName)
        .setArtist(
            when {
                info == null -> null
                showStation || info.artist.isNullOrBlank() -> fullName
                else -> info.artist
            }
        )
        .setAlbumTitle(
            if (info == null) null
            else listOfNotNull(info.album, info.year?.toString()).joinToString(" · ").ifBlank { fullName }
        )
        .setStation(fullName)
        .setSubtitle(fullName)
        // Toujours une image : sans pochette, la vignette de la station (sinon Android Auto garde
        // l'image précédente).
        .setArtworkData(artwork ?: StationArtwork.forStation(this), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        .build()

/** Élément de navigation (Android Auto) pour une station, sans URI : on la résout côté service. */
fun Station.toBrowsableItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(name)
                .setSubtitle(if (group == StationGroup.AUTRES || standalone) null else group.label)
                .setStation(fullName)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                .build()
        )
        .build()

fun StationGroup.toBrowsableItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(mediaId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(label)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                .build()
        )
        .build()

fun rootItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(ROOT_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("Radios")
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build()
        )
        .build()
