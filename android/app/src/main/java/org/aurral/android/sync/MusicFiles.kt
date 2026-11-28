package org.aurral.android.sync

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.aurral.android.api.Song
import org.aurral.android.data.TrackEntity
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Writes songs into Music/Aurral through MediaStore, so other music apps can play them too. */
object MusicFiles {
    /**
     * Saves a song. It is written to a temporary file first, because a song capped at a bitrate may come
     * back as MP3 or as the original, and the file is named after what it turned out to be.
     */
    suspend fun save(
        context: Context,
        song: Song,
        folderArtist: String,
        write: suspend (OutputStream) -> Unit,
    ): TrackEntity = withContext(Dispatchers.IO) {
        val temp = File(context.cacheDir, "incoming").apply { mkdirs() }.resolve("${System.nanoTime()}.part")
        try {
            temp.outputStream().use { write(it) }
            if (temp.length() == 0L) throw IOException("Aurral sent an empty file")
            val sniffed = sniffSuffix(temp)
            val declared = song.suffix.lowercase()
            val suffix = if (sniffed == null || (sniffed == "ogg" && declared == "opus")) declared else sniffed
            val uri = insert(
                context,
                fileName(song, suffix),
                "${Environment.DIRECTORY_MUSIC}/Aurral/${safe(folderArtist)}/${safe(song.album)}/",
                suffix,
                temp,
            )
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
                size = temp.length(),
                syncedAt = System.currentTimeMillis(),
                artistId = song.artistId,
            )
        } finally {
            temp.delete()
        }
    }

    /** Puts [file] next to the song at [old] under the same name with [suffix], then removes [old]. */
    suspend fun replace(context: Context, old: Uri, file: File, suffix: String): Uri = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val (name, folder) = resolver.query(
            old,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getString(0) to cursor.getString(1)
        } ?: throw IOException("The original file is gone")
        val base = name.substringBeforeLast('.')
        val uri = insert(context, "$base.$suffix", folder, suffix, file)
        // The new file is complete before the old one goes, so a failure never loses the song. A file this
        // app didn't create (from before a reinstall) can't be removed without asking, so it's left alone.
        val removed = runCatching { resolver.delete(old, null, null) }.getOrDefault(0)
        if (removed == 0) {
            runCatching { resolver.delete(uri, null, null) }
            throw IOException("Couldn't replace the original file")
        }
        uri
    }

    private fun insert(context: Context, displayName: String, folder: String, suffix: String, file: File): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(suffix))
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Android refused to create the file")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Couldn't open the file for writing")
            out.use { file.inputStream().use { input -> input.copyTo(it, 64 * 1024) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** The audio format from a file's first bytes, or null when it isn't recognised. */
    fun sniffSuffix(file: File): String? {
        val head = ByteArray(12)
        val read = file.inputStream().use { it.read(head) }
        if (read < 4) return null
        fun at(offset: Int, text: String) = read >= offset + text.length &&
            text.indices.all { head[offset + it] == text[it].code.toByte() }
        return when {
            at(0, "fLaC") -> "flac"
            at(0, "OggS") -> "ogg"
            at(4, "ftyp") -> "m4a"
            at(0, "RIFF") -> "wav"
            at(0, "ID3") -> "mp3"
            head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0 -> "mp3"
            else -> null
        }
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

private fun fileName(song: Song, suffix: String): String {
    val number = when {
        song.track <= 0 -> ""
        song.discNumber > 1 -> "%d-%02d - ".format(song.discNumber, song.track)
        else -> "%02d - ".format(song.track)
    }
    return safe(number + song.name) + "." + suffix
}

private fun mimeType(suffix: String) =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(suffix.lowercase())?.takeIf { it.startsWith("audio/") }
        ?: when (suffix.lowercase()) {
            "flac" -> "audio/flac"
            "opus", "ogg" -> "audio/ogg"
            "m4a", "aac", "alac" -> "audio/mp4"
            "wav" -> "audio/wav"
            else -> "audio/mpeg"
        }
