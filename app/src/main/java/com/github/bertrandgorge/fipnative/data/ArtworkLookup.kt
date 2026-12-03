package com.github.bertrandgorge.fipnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * L'API Radio France ne fournit pas les pochettes : on les cherche via l'API publique
 * iTunes Search (sans clé), à partir de l'artiste et du titre.
 */
class ArtworkLookup {

    private val cache = object : LinkedHashMap<String, ByteArray?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray?>?) = size > 30
    }

    /** Renvoie l'image (JPEG) de la pochette, ou null si rien de convaincant n'est trouvé. */
    suspend fun find(artist: String?, title: String, album: String?): ByteArray? = withContext(Dispatchers.IO) {
        val firstArtist = artist?.substringBefore(",")?.trim().orEmpty()
        val key = "$firstArtist|$title|${album.orEmpty()}".lowercase()
        synchronized(cache) { if (cache.containsKey(key)) return@withContext cache[key] }

        val result = runCatching {
            val term = listOf(firstArtist, album ?: title).filter { it.isNotBlank() }.joinToString(" ")
            val entity = if (album != null) "album" else "song"
            val url = "https://itunes.apple.com/search?media=music&limit=1&entity=$entity&term=" +
                URLEncoder.encode(term, "UTF-8")
            val json = JSONObject(get(url).decodeToString())
            val hit = json.optJSONArray("results")?.optJSONObject(0) ?: return@runCatching null
            // Évite d'afficher la pochette d'un tout autre artiste.
            if (firstArtist.isNotBlank() && !looselyMatches(hit.optString("artistName"), firstArtist)) {
                return@runCatching null
            }
            val artUrl = hit.optString("artworkUrl100").takeIf { it.isNotBlank() } ?: return@runCatching null
            get(artUrl.replace("100x100bb", "600x600bb"))
        }.getOrNull()

        synchronized(cache) { cache[key] = result }
        result
    }

    private fun looselyMatches(a: String, b: String): Boolean {
        fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
        val x = norm(a)
        val y = norm(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    private fun get(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
        }
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
