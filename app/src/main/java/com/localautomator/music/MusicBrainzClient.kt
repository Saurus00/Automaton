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
    val coverArtBytes: ByteArray? = null,
    val source: String = "Online"
)

/**
 * Searches multiple free, no-API-key music databases (iTunes, Deezer, MusicBrainz)
 * with fuzzy query cleanup for reliable metadata & cover art matching.
 */
object MusicBrainzClient {

    private const val USER_AGENT = "Automaton/1.0 (https://github.com/Saurus00/Automaton)"

    /**
     * Cleans common noise from music filenames before searching.
     */
    fun cleanQueryFromFilename(filename: String): Pair<String?, String> {
        val base = filename.substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("""\[[^\]]*]"""), " ")
            .replace(
                Regex(
                    """\((official|lyric|lyrics|audio|video|hd|hq|4k|320kbps|128kbps|slowed|reverb|sped\s*up|nightcore|visualizer|cover|instrumental|feat\.?|ft\.?|prod\.?)[^)]*\)""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(
                Regex(
                    """\b(official\s*(music\s*)?(video|audio)|lyrics?|hd|hq|320\s*kbps|128\s*kbps|slowed(\s*\+\s*reverb)?|sped\s*up|nightcore|bass\s*boosted|visualizer)\b""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(Regex("""^\d{1,3}[\s.\-]+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val parts = base.split(Regex("""\s+[-–—]\s+"""), limit = 2)
        return if (parts.size == 2) {
            parts[0].trim() to parts[1].trim()
        } else {
            null to base
        }
    }

    suspend fun searchTrack(artistHint: String?, titleHint: String): TrackMetadata? = withContext(Dispatchers.IO) {
        val cleanTitle = titleHint.trim()
        val cleanArtist = artistHint?.trim()?.takeIf { it.isNotEmpty() }
        val combinedQuery = listOfNotNull(cleanArtist, cleanTitle).joinToString(" ")

        if (combinedQuery.isBlank()) return@withContext null

        searchItunes(combinedQuery)
            ?: searchDeezer(combinedQuery)
            ?: searchMusicBrainzFuzzy(cleanArtist, cleanTitle)
            ?: searchAudius(combinedQuery)
            ?: if (cleanArtist != null && cleanTitle.isNotEmpty()) {
                // Retry with title only in case the filename's prefix was a channel/uploader name
                searchItunes(cleanTitle)
                    ?: searchDeezer(cleanTitle)
                    ?: searchAudius(cleanTitle)
            } else {
                null
            }
    }

    private fun searchItunes(query: String): TrackMetadata? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://itunes.apple.com/search?term=$encoded&media=music&entity=song&limit=1"
        val jsonText = httpGetText(url) ?: return null

        return try {
            val root = JSONObject(jsonText)
            val results = root.optJSONArray("results") ?: return null
            if (results.length() == 0) return null

            val item = results.getJSONObject(0)
            val title = item.optString("trackName").takeIf { it.isNotBlank() } ?: return null
            val artist = item.optString("artistName").takeIf { it.isNotBlank() } ?: "Unknown Artist"
            val album = item.optString("collectionName").takeIf { it.isNotBlank() }
            val year = item.optString("releaseDate").take(4).takeIf { it.length == 4 }
            val trackNum = item.optInt("trackNumber", 0).takeIf { it > 0 }?.toString()
            val artUrl = item.optString("artworkUrl100")
                .takeIf { it.isNotBlank() }
                ?.replace("100x100bb", "600x600bb")

            val coverBytes = artUrl?.let { httpGetBytes(it) }
            TrackMetadata(
                title = title,
                artist = artist,
                album = album,
                year = year,
                trackNumber = trackNum,
                coverArtBytes = coverBytes,
                source = "iTunes"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun searchDeezer(query: String): TrackMetadata? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.deezer.com/search?q=$encoded&limit=1"
        val jsonText = httpGetText(url) ?: return null

        return try {
            val root = JSONObject(jsonText)
            val data = root.optJSONArray("data") ?: return null
            if (data.length() == 0) return null

            val item = data.getJSONObject(0)
            val title = item.optString("title").takeIf { it.isNotBlank() } ?: return null
            val artist = item.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() }
                ?: "Unknown Artist"
            val albumObj = item.optJSONObject("album")
            val album = albumObj?.optString("title")?.takeIf { it.isNotBlank() }
            val artUrl = albumObj?.optString("cover_big")?.takeIf { it.isNotBlank() }
                ?: albumObj?.optString("cover_medium")?.takeIf { it.isNotBlank() }

            val coverBytes = artUrl?.let { httpGetBytes(it) }
            TrackMetadata(
                title = title,
                artist = artist,
                album = album,
                coverArtBytes = coverBytes,
                source = "Deezer"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun searchMusicBrainzFuzzy(artistHint: String?, titleHint: String): TrackMetadata? {
        val queryStr = listOfNotNull(artistHint, titleHint).joinToString(" ")
        val encoded = URLEncoder.encode(queryStr, "UTF-8")
        val url = "https://musicbrainz.org/ws/2/recording/?query=$encoded&fmt=json&limit=1"

        val jsonText = httpGetText(url) ?: return null
        return try {
            val root = JSONObject(jsonText)
            val recordings = root.optJSONArray("recordings") ?: return null
            if (recordings.length() == 0) return null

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

            val coverBytes = releaseId?.let { httpGetBytes("https://coverartarchive.org/release/$it/front-500") }
            TrackMetadata(
                title = title,
                artist = artist,
                album = album,
                year = year,
                trackNumber = trackNum,
                coverArtBytes = coverBytes,
                source = "MusicBrainz"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun searchAudius(query: String): TrackMetadata? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://discoveryprovider.audius.co/v1/tracks/search?query=$encoded&app_name=Automaton"
        val jsonText = httpGetText(url) ?: return null

        return try {
            val root = JSONObject(jsonText)
            val data = root.optJSONArray("data") ?: return null
            if (data.length() == 0) return null

            val item = data.getJSONObject(0)
            val title = item.optString("title").takeIf { it.isNotBlank() } ?: return null
            val artist = item.optJSONObject("user")?.optString("name")?.takeIf { it.isNotBlank() }
                ?: "Unknown Artist"
            val artworkObj = item.optJSONObject("artwork")
            val artUrl = artworkObj?.optString("480x480")?.takeIf { it.isNotBlank() }
                ?: artworkObj?.optString("150x150")?.takeIf { it.isNotBlank() }

            val coverBytes = artUrl?.let { httpGetBytes(it) }
            TrackMetadata(
                title = title,
                artist = artist,
                coverArtBytes = coverBytes,
                source = "Audius"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGetText(urlString: String): String? {
        return httpGetBytes(urlString, acceptJson = true)?.toString(Charsets.UTF_8)
    }

    private fun httpGetBytes(urlString: String, acceptJson: Boolean = false): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                if (acceptJson) {
                    setRequestProperty("Accept", "application/json")
                }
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
