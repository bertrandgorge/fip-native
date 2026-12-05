package com.github.bertrandgorge.fipnative.data

enum class StationGroup(val mediaId: String, val label: String) {
    FIP("group_fip", "Fip"),
    FRANCE_MUSIQUE("group_francemusique", "France Musique"),
    AUTRES("group_autres", "Radio France"),
}

/**
 * Une station Radio France.
 *
 * @param id code utilisé dans les URL de flux (ex. `fiprock`)
 * @param name libellé court affiché dans la liste (ex. `Rock`)
 * @param apiId identifiant de la station dans l'API GraphQL (ex. `FIP_ROCK`)
 * @param standalone `true` si le nom se suffit à lui-même, sans préfixe de groupe (ex. une
 *   station France Inter rangée avec les Fip)
 */
data class Station(
    val id: String,
    val name: String,
    val apiId: String,
    val group: StationGroup,
    val standalone: Boolean = false,
) {
    /** Flux HLS haute qualité, utilisé pour la lecture locale. */
    val hlsUrl: String get() = "https://stream.radiofrance.fr/$id/${id}_hifi.m3u8?id=radiofrance"

    /** Flux AAC Icecast, utilisé pour le Chromecast (le récepteur par défaut le lit sans souci). */
    val aacUrl: String get() = "https://icecast.radiofrance.fr/$id-hifi.aac"

    /** Nom complet, utile hors du contexte de la liste (notification, Android Auto…). */
    val fullName: String
        get() = when {
            standalone || name == group.label || group == StationGroup.AUTRES -> name
            else -> "${group.label} $name"
        }
}

object Stations {
    val all: List<Station> = listOf(
        Station("fip", "Fip", "FIP", StationGroup.FIP),
        Station("fiprock", "Rock", "FIP_ROCK", StationGroup.FIP),
        Station("fipjazz", "Jazz", "FIP_JAZZ", StationGroup.FIP),
        Station("fipgroove", "Groove", "FIP_GROOVE", StationGroup.FIP),
        Station("fippop", "Pop", "FIP_POP", StationGroup.FIP),
        Station("fipelectro", "Electro", "FIP_ELECTRO", StationGroup.FIP),
        Station("fipworld", "Monde", "FIP_WORLD", StationGroup.FIP),
        Station("fipreggae", "Reggae", "FIP_REGGAE", StationGroup.FIP),
        Station("fipnouveautes", "Nouveautés", "FIP_NOUVEAUTES", StationGroup.FIP),
        Station("fipmetal", "Métal", "FIP_METAL", StationGroup.FIP),
        Station("fiphiphop", "Hip-Hop", "FIP_HIP_HOP", StationGroup.FIP),
        Station("fipsacrefrancais", "Sacré français", "FIP_SACRE_FRANCAIS", StationGroup.FIP),
        Station("fipcultes", "Cultes", "FIP_CULTES", StationGroup.FIP),
        Station("franceinterlamusiqueinter", "La musique d'Inter", "FRANCEINTER_LA_MUSIQUE_INTER", StationGroup.FIP, standalone = true),

        Station("francemusique", "France Musique", "FRANCEMUSIQUE", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiqueeasyclassique", "Classique Easy", "FRANCEMUSIQUE_CLASSIQUE_EASY", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiqueclassiquelove", "Classique Love", "FRANCEMUSIQUE_CLASSIQUE_LOVE", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiquepianozen", "Piano Zen", "FRANCEMUSIQUE_PIANO_ZEN", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiquebaroque", "Baroque", "FRANCEMUSIQUE_LA_BAROQUE", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiqueclassiqueplus", "Classique Plus", "FRANCEMUSIQUE_CLASSIQUE_PLUS", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiqueconcertsradiofrance", "Concerts", "FRANCEMUSIQUE_CONCERT_RF", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiquelajazz", "Jazz", "FRANCEMUSIQUE_LA_JAZZ", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiquelacontemporaine", "Contemporaine", "FRANCEMUSIQUE_LA_CONTEMPORAINE", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiqueocoramonde", "Musiques du Monde", "FRANCEMUSIQUE_OCORA_MONDE", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiquelabo", "Films", "FRANCEMUSIQUE_LA_BO", StationGroup.FRANCE_MUSIQUE),
        Station("francemusiqueopera", "Opéra", "FRANCEMUSIQUE_OPERA", StationGroup.FRANCE_MUSIQUE),

        Station("franceinter", "France Inter", "FRANCEINTER", StationGroup.AUTRES),
        Station("franceinfo", "France Info", "FRANCEINFO", StationGroup.AUTRES),
        Station("franceculture", "France Culture", "FRANCECULTURE", StationGroup.AUTRES),
    )

    val default: Station get() = all.first()

    fun byId(id: String?): Station? = all.firstOrNull { it.id == id }

    fun indexOf(id: String?): Int = all.indexOfFirst { it.id == id }

    fun inGroup(group: StationGroup): List<Station> = all.filter { it.group == group }
}
