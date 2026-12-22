package com.localautomator.music

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.localautomator.llm.LocalLlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File

/**
 * Tags audio files (.mp3, .m4a, .ogg, .opus) strictly inside a user-selected folder.
 * Leaves .flac files untouched and preserves existing metadata.
 */
class MusicTagger(
    private val context: Context,
    private val llmEngine: LocalLlmEngine
) {

    private val supportedExtensions = setOf("mp3", "m4a", "ogg", "opus")

    fun listAudioFiles(treeUri: Uri): List<DocumentFile> {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        return root.listFiles()
            .filter { file ->
                file.isFile && file.name?.substringAfterLast('.', "")?.lowercase() in supportedExtensions
            }
            .sortedBy { it.name?.lowercase() }
    }

    suspend fun tagFolder(
        treeUri: Uri,
        onProgress: (String) -> Unit
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val files = listAudioFiles(treeUri)
        if (files.isEmpty()) {
            onProgress("No supported audio files (.mp3, .m4a, .ogg, .opus) found in folder.")
            return@withContext 0 to 0
        }

        var updated = 0
        var failed = 0

        for ((index, doc) in files.withIndex()) {
            val name = doc.name ?: "unknown"
            onProgress("[${index + 1}/${files.size}] Checking $name...")

            val (result, didNetworkCall) = tagSingleFile(doc, name, onProgress)
            if (result) updated++ else failed++

            // Respect MusicBrainz public API rate limit (~1 req/sec) only when we queried it
            if (didNetworkCall && index < files.lastIndex) {
                delay(1100)
            }
        }

        updated to failed
    }

    private suspend fun tagSingleFile(
        doc: DocumentFile,
        fileName: String,
        onProgress: (String) -> Unit
    ): Pair<Boolean, Boolean> {
        val ext = fileName.substringAfterLast('.', "mp3").lowercase()
        val tempFile = File.createTempFile("tagger_", ".$ext", context.cacheDir)
        var coverTempFile: File? = null
        var didNetworkCall = false

        return try {
            context.contentResolver.openInputStream(doc.uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: run {
                onProgress("  Skipped $fileName (could not read)")
                return false to false
            }

            val audioFile = AudioFileIO.read(tempFile)
            val tag = audioFile.tagOrCreateAndSetDefault

            val existingTitle = tag.getFirst(FieldKey.TITLE).orEmpty().trim()
            val existingArtist = tag.getFirst(FieldKey.ARTIST).orEmpty().trim()
            val existingAlbum = tag.getFirst(FieldKey.ALBUM).orEmpty().trim()
            val existingYear = tag.getFirst(FieldKey.YEAR).orEmpty().trim()
            val existingTrack = tag.getFirst(FieldKey.TRACK).orEmpty().trim()
            val hasArtwork = tag.firstArtwork != null

            // Skip files that already have complete metadata
            if (existingTitle.isNotEmpty() && existingArtist.isNotEmpty() && existingAlbum.isNotEmpty() && hasArtwork) {
                onProgress("  Skipped (already tagged): $existingArtist - $existingTitle")
                return true to false
            }

            val (artistHint, titleHint) = if (existingTitle.isNotEmpty()) {
                existingArtist.ifEmpty { null } to existingTitle
            } else {
                val cleaned = MusicBrainzClient.cleanQueryFromFilename(fileName)
                if (cleaned.first == null && llmEngine.isModelLoaded) {
                    llmEngine.extractArtistAndTitle(fileName) ?: cleaned
                } else {
                    cleaned
                }
            }

            didNetworkCall = true
            val queryLabel = listOfNotNull(artistHint, titleHint).joinToString(" - ")
            onProgress("  Searching: '$queryLabel'")
            val meta = MusicBrainzClient.searchTrack(artistHint, titleHint)
            if (meta == null) {
                onProgress("  No match found for '$queryLabel'")
                return false to true
            }

            // Fill only missing fields so existing metadata is never overwritten
            if (existingTitle.isEmpty()) tag.setField(FieldKey.TITLE, meta.title)
            if (existingArtist.isEmpty()) tag.setField(FieldKey.ARTIST, meta.artist)
            if (existingAlbum.isEmpty()) meta.album?.let { tag.setField(FieldKey.ALBUM, it) }
            if (existingYear.isEmpty()) meta.year?.let { tag.setField(FieldKey.YEAR, it) }
            if (existingTrack.isEmpty()) meta.trackNumber?.let { tag.setField(FieldKey.TRACK, it) }

            if (!hasArtwork && meta.coverArtBytes != null) {
                coverTempFile = File.createTempFile("cover_", ".jpg", context.cacheDir).apply {
                    writeBytes(meta.coverArtBytes)
                }
                val artwork = ArtworkFactory.createArtworkFromFile(coverTempFile)
                tag.setField(artwork)
            }

            audioFile.commit()

            context.contentResolver.openOutputStream(doc.uri, "wt")?.use { output ->
                tempFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            } ?: run {
                onProgress("  Failed to write back $fileName")
                return false to true
            }

            val finalArtist = existingArtist.ifEmpty { meta.artist }
            val finalTitle = existingTitle.ifEmpty { meta.title }
            onProgress("  Updated [${meta.source}]: $finalArtist - $finalTitle")
            true to true
        } catch (e: Exception) {
            onProgress("  Error on $fileName: ${e.message}")
            false to didNetworkCall
        } finally {
            tempFile.delete()
            coverTempFile?.delete()
        }
    }
}
