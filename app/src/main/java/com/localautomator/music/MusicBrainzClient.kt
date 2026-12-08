package com.localautomator.music

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class TrackMetadata(
    val title: String,
    val artist: String,
    val album: String? = null,
    val year: String? = null,
    val trackNumber: String? = null,
    val coverArtBytes: ByteArray? = null
)

/**
 * Queries MusicBrainz and Cover Art Archive for track metadata without requiring an API key.
 */
object MusicBrainzClient {

    private const val USER_AGENT = "LocalAutomator/1.0 (https://github.com/Saurus00/Automaton)"

    /**
     * Cleans common noise from music filenames before searching.
     */
    fun cleanQueryFromFilename(filename: String): Pair<String?, String> {
        val base = filename.substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("""\[[^\]]*]"""), "")
            .replace(Regex("""\((official|lyric|audio|video|hd|hq|320kbps|128kbps)[^)]*\)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^\d{1,3}[\s.\-]+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val parts = base.split(Regex("""\s+-\s+"""), limit = 2)
        return if (parts.size == 2) {
            parts[0].trim() to parts[1].trim()
        } else {
            null to base
        }
    }

    suspend fun searchTrack(artistHint: String?, titleHint: String): TrackMetadata? = withContext(Dispatchers.IO) {
        val queryStr = buildString {
            append("recording:\"")
            append(titleHint.replace("\"", ""))
            append("\"")
            if (!artistHint.isNullOrBlank()) {
                append(" AND artist:\"")
                append(artistHint.replace("\"", ""))
                append("\"")
            }
        }
        val encoded = URLEncoder.encode(queryStr, "UTF-8")
        val url = "https://musicbrainz.org/ws/2/recording/?query=$encoded&fmt=json&limit=1"

        val jsonText = httpGetText(url) ?: return@withContext null
        val root = JSONObject(jsonText)
        val recordings = root.optJSONArray("recordings") ?: return@withContext null
        if (recordings.length() == 0) return@withContext null

        val rec = recordings.getJSONObject(0)
        val title = rec.optString("title").ifBlank { titleHint }

        val artistCredits = rec.optJSONArray("artist-credit")
        val artist = if (artistCredits != null && artistCredits.length() > 0) {
            artistCredits.getJSONObject(0).optString("name", artistHint ?: "Unknown Artist")
        } else {
            artistHint ?: "Unknown Artist"
        }

        val releases = rec.optJSONArray("releases")
        var album: String? = null
        var year: String? = null
        var trackNum: String? = null
        var releaseId: String? = null

        if (releases != null && releases.length() > 0) {
            val rel = releases.getJSONObject(0)
            releaseId = rel.optString("id").takeIf { it.isNotBlank() }
            album = rel.optString("title").takeIf { it.isNotBlank() }
            year = rel.optString("date").take(4).takeIf { it.length == 4 }

            val media = rel.optJSONArray("media")
            if (media != null && media.length() > 0) {
                val tracks = media.getJSONObject(0).optJSONArray("track")
                if (tracks != null && tracks.length() > 0) {
                    trackNum = tracks.getJSONObject(0).optString("number").takeIf { it.isNotBlank() }
                }
            }
        }

        val coverBytes = releaseId?.let { fetchCoverArt(it) }
        TrackMetadata(
            title = title,
            artist = artist,
            album = album,
            year = year,
            trackNumber = trackNum,
            coverArtBytes = coverBytes
        )
    }

    private fun fetchCoverArt(releaseId: String): ByteArray? {
        val url = "https://coverartarchive.org/release/$releaseId/front-500"
        return httpGetBytes(url)
    }

    private fun httpGetText(urlString: String): String? {
        return httpGetBytes(urlString)?.toString(Charsets.UTF_8)
    }

    private fun httpGetBytes(urlString: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
