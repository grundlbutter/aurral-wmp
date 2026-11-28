package org.aurral.android.sync

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.aurral.android.api.Song
import org.aurral.android.data.TrackEntity
import java.io.IOException
import java.io.OutputStream

/** Writes songs into Music/Aurral through MediaStore, so other music apps can play them too. */
object MusicFiles {
    suspend fun save(
        context: Context,
        song: Song,
        folderArtist: String,
        write: suspend (OutputStream) -> Unit,
    ): TrackEntity = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(song))
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(song.suffix))
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_MUSIC}/Aurral/${safe(folderArtist)}/${safe(song.album)}/",
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Android refused to create the file")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Couldn't open the file for writing")
            out.use { write(it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        TrackEntity(
            id = song.id,
            title = song.name,
            artist = song.artist,
            albumArtist = folderArtist,
            album = song.album,
            albumId = song.albumId,
            track = song.track,
            disc = song.discNumber,
            duration = song.duration,
            year = song.year,
            coverArt = song.coverArt,
            uri = uri.toString(),
            size = song.size,
            syncedAt = System.currentTimeMillis(),
            artistId = song.artistId,
        )
    }
}

fun TrackEntity.toSong() = Song(
    id = id,
    title = title,
    album = album,
    artist = artist,
    albumId = albumId,
    artistId = artistId,
    track = track,
    discNumber = disc,
    coverArt = coverArt,
    duration = duration,
    size = size,
    year = year,
)

private fun safe(name: String) =
    name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(100).ifBlank { "Unknown" }

private fun fileName(song: Song): String {
    val number = when {
        song.track <= 0 -> ""
        song.discNumber > 1 -> "%d-%02d - ".format(song.discNumber, song.track)
        else -> "%02d - ".format(song.track)
    }
    return safe(number + song.name) + "." + song.suffix.lowercase()
}

private fun mimeType(suffix: String) =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(suffix.lowercase())?.takeIf { it.startsWith("audio/") }
        ?: when (suffix.lowercase()) {
            "flac" -> "audio/flac"
            "opus", "ogg" -> "audio/ogg"
            "m4a", "aac", "alac" -> "audio/mp4"
            else -> "audio/mpeg"
        }
