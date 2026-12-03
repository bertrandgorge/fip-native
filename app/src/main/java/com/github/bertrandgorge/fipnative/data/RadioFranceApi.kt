package com.github.bertrandgorge.fipnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-token", token)
        }
        try {
            conn.outputStream.use { it.write(JSONObject().put("query", query).toString().toByteArray()) }
            if (conn.responseCode != 200) return@withContext null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parse(JSONObject(body))
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(root: JSONObject): LiveInfo? {
        val live = root.optJSONObject("data")?.optJSONObject("live") ?: return null

        live.optJSONObject("song")?.let { song ->
            val track = song.optJSONObject("track") ?: return@let
            val title = track.optStringOrNull("title") ?: return@let
            val people = (track.optJSONArray("mainArtists").strings() +
                track.optJSONArray("composers").strings()).distinct()
            return LiveInfo(
                title = title,
                artist = people.joinToString(", ").ifBlank { null },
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
    }
}
