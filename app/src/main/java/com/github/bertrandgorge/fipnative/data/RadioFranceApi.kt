package com.github.bertrandgorge.fipnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Ce qui passe à l'antenne : un morceau, ou à défaut l'émission en cours. */
data class LiveInfo(
    val title: String,
    val artist: String?,
    val album: String?,
    val year: Int?,
    /** Fin prévue (epoch, secondes), pour savoir quand redemander. */
    val endEpochSec: Long?,
    val isSong: Boolean,
)

/** Un morceau passé à l'antenne (historique). */
data class PlayedTrack(
    /** Début et fin de diffusion (epoch, secondes). */
    val startEpochSec: Long,
    val endEpochSec: Long?,
    val title: String,
    val artist: String?,
    val album: String?,
    val year: Int?,
)

/** Client minimal de l'API GraphQL Radio France (https://developers.radiofrance.fr/doc). */
class RadioFranceApi(private val token: String) {

    val isConfigured: Boolean get() = token.isNotBlank()

    suspend fun live(apiId: String): LiveInfo? = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext null
        val query = """
            {
              live(station: $apiId) {
                song {
                  end
                  track { title albumTitle mainArtists composers productionDate }
                }
                show {
                  end
                  ... on DiffusionStep { diffusion { title show { title } } }
                }
              }
            }
        """.trimIndent()

        runCatching { post(query) }.getOrNull()?.let(::parse)
    }

    /**
     * Morceaux diffusés entre [startEpochSec] et [endEpochSec], du plus récent au plus ancien.
     *
     * L'API limite chaque requête à 24 h et à [GRID_LIMIT] éléments (en partant des plus
     * anciens) : on interroge des tranches de [WINDOW_SEC] en parallèle, et on redécoupe
     * une tranche qui atteint la limite. Les émissions (radios parlées) sont ignorées.
     *
     * @throws IOException si l'API ne répond pas ou renvoie une erreur
     */
    suspend fun history(apiId: String, startEpochSec: Long, endEpochSec: Long): List<PlayedTrack> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) throw IOException("Token de l'API Radio France absent")
            coroutineScope {
                (startEpochSec until endEpochSec step WINDOW_SEC)
                    .map { s -> async { historyWindow(apiId, s, minOf(s + WINDOW_SEC, endEpochSec)) } }
                    .awaitAll()
                    .flatten()
                    .distinctBy { it.startEpochSec to it.title }
                    .sortedByDescending { it.startEpochSec }
            }
        }

    private fun historyWindow(apiId: String, start: Long, end: Long): List<PlayedTrack> {
        val query = """
            {
              grid(start: $start, end: $end, station: $apiId, includeTracks: true) {
                ... on TrackStep {
                  start
                  end
                  track { title albumTitle mainArtists composers productionDate }
                }
              }
            }
        """.trimIndent()
        val root = post(query)
        root.optJSONArray("errors")?.optJSONObject(0)?.optString("message")?.let { throw IOException(it) }
        val steps = root.optJSONObject("data")?.optJSONArray("grid") ?: return emptyList()
        if (steps.length() >= GRID_LIMIT && end - start > MIN_WINDOW_SEC) {
            // Tranche tronquée par l'API : on la coupe en deux pour ne rien perdre.
            val mid = (start + end) / 2
            return historyWindow(apiId, start, mid) + historyWindow(apiId, mid, end)
        }
        return (0 until steps.length()).mapNotNull { i ->
            val step = steps.optJSONObject(i) ?: return@mapNotNull null
            val track = step.optJSONObject("track") ?: return@mapNotNull null
            val title = track.optStringOrNull("title") ?: return@mapNotNull null
            PlayedTrack(
                startEpochSec = step.optLong("start"),
                endEpochSec = step.optLong("end").takeIf { it > 0 },
                title = title,
                artist = track.people(),
                album = track.optStringOrNull("albumTitle"),
                year = track.optInt("productionDate").takeIf { it > 0 },
            )
        }
    }

    /** Envoie une requête GraphQL ; lève une IOException si la réponse n'est pas un 200. */
    private fun post(query: String): JSONObject {
        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-token", token)
        }
        try {
            conn.outputStream.use { it.write(JSONObject().put("query", query).toString().toByteArray()) }
            if (conn.responseCode != 200) throw IOException("API Radio France : HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.people(): String? =
        (optJSONArray("mainArtists").strings() + optJSONArray("composers").strings())
            .distinct().joinToString(", ").ifBlank { null }

    private fun parse(root: JSONObject): LiveInfo? {
        val live = root.optJSONObject("data")?.optJSONObject("live") ?: return null

        live.optJSONObject("song")?.let { song ->
            val track = song.optJSONObject("track") ?: return@let
            val title = track.optStringOrNull("title") ?: return@let
            return LiveInfo(
                title = title,
                artist = track.people(),
                album = track.optStringOrNull("albumTitle"),
                year = track.optInt("productionDate").takeIf { it > 0 },
                endEpochSec = song.optLong("end").takeIf { it > 0 },
                isSong = true,
            )
        }

        live.optJSONObject("show")?.let { show ->
            val diffusion = show.optJSONObject("diffusion") ?: return@let
            val title = diffusion.optStringOrNull("title") ?: return@let
            return LiveInfo(
                title = title,
                artist = diffusion.optJSONObject("show")?.optStringOrNull("title"),
                album = null,
                year = null,
                endEpochSec = show.optLong("end").takeIf { it > 0 },
                isSong = false,
            )
        }
        return null
    }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList()
        else (0 until length()).mapNotNull { i -> optString(i).takeIf { it.isNotBlank() && it != "null" } }

    private companion object {
        const val ENDPOINT = "https://openapi.radiofrance.fr/v1/graphql"

        /** Nombre maximal d'éléments renvoyés par `grid` (constaté : 100). */
        const val GRID_LIMIT = 100

        /** Tranche interrogée par requête : ~50 à 75 morceaux sur une webradio musicale. */
        const val WINDOW_SEC = 4 * 3600L

        /** On ne redécoupe pas en dessous de 10 minutes. */
        const val MIN_WINDOW_SEC = 600L
    }
}
