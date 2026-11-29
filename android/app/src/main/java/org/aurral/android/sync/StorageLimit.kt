package org.aurral.android.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aurral.android.AurralApp
import org.aurral.android.R
import org.aurral.android.data.LibraryDao
import org.aurral.android.data.TrackEntity

/**
 * The songs to remove first to make room: only [candidates] that nothing the user synced on purpose covers,
 * least recently played first (a song never played since it was kept counts from when it was kept).
 */
fun evictionOrder(candidates: List<TrackEntity>, protectedIds: Set<String>, lastPlayed: Map<String, Long>): List<TrackEntity> =
    candidates.filter { it.id !in protectedIds }.sortedBy { lastPlayed[it.id] ?: it.syncedAt }

/**
 * The storage limit in Settings. Only Aurral's own files count. To make room, songs that were kept only because
 * they were played go first; music synced on purpose (Sync, Request & sync) is never removed for space.
 */
object StorageLimit {
    private const val NOTICE_ID = 44
    private val app get() = AurralApp.instance
    private val prefs by lazy { app.getSharedPreferences("storage", Context.MODE_PRIVATE) }
    private val played by lazy { app.getSharedPreferences("last-played", Context.MODE_PRIVATE) }
    private val _blocked by lazy { MutableStateFlow(prefs.getString("blocked", null)) }

    /** Why downloads are paused for space, shown in Activity; null when they aren't. */
    val blocked: StateFlow<String?> get() = _blocked.asStateFlow()

    fun limitBytes(): Long? {
        val gb = app.syncOptions.state.value.storageLimitGb
        return if (gb <= 0f) null else (gb * 1_000_000_000L).toLong()
    }

    fun format(bytes: Long): String = Formatter.formatShortFileSize(app, bytes)

    /** Called when a song starts playing, so eviction keeps what was heard most recently. */
    fun markPlayed(id: String) {
        played.edit().putLong(id, System.currentTimeMillis()).apply()
    }

    private fun lastPlayed(): Map<String, Long> = played.all.mapNotNull { (id, value) -> (value as? Long)?.let { id to it } }.toMap()

    /** Tracks covered by something the user picked: a song, album, artist, playlist, Favorites or the whole Library. */
    private suspend fun protectedIds(dao: LibraryDao, tracks: List<TrackEntity>): Set<String> {
        val selections = dao.allSelections()
        if (selections.any { it.kind == SyncWorker.KIND_LIBRARY }) return tracks.mapTo(HashSet()) { it.id }
        val songs = selections.filter { it.kind == SyncWorker.KIND_SONG }.mapTo(HashSet()) { it.id }
        val albums = selections.filter { it.kind == SyncWorker.KIND_ALBUM }.mapTo(HashSet()) { it.id }
        val artists = selections.filter { it.kind == SyncWorker.KIND_ARTIST }.mapTo(HashSet()) { it.id }
        val inPlaylists = dao.allPlaylists().flatMap { dao.playlistTrackList(it.id) }.mapTo(HashSet()) { it.id }
        return tracks.filter {
            it.id in songs || it.albumId in albums || it.artistId in artists || it.id in inPlaylists
        }.mapTo(HashSet()) { it.id }
    }

    private suspend fun removable(dao: LibraryDao, tracks: List<TrackEntity>): List<TrackEntity> {
        val kept = dao.allSelections().filter { it.kind == SyncWorker.KIND_PLAYED }.mapTo(HashSet()) { it.id }
        return evictionOrder(tracks.filter { it.id in kept }, protectedIds(dao, tracks), lastPlayed())
    }

    data class Trim(val songs: Int, val bytes: Long, val stillOver: Long)

    /** What getting under [limit] would remove, without removing anything. */
    suspend fun preview(limit: Long): Trim {
        val dao = app.db.library()
        val tracks = dao.allTracks()
        var used = tracks.sumOf { it.size }
        var songs = 0
        var bytes = 0L
        for (track in removable(dao, tracks)) {
            if (used <= limit) break
            used -= track.size
            bytes += track.size
            songs++
        }
        return Trim(songs, bytes, (used - limit).coerceAtLeast(0))
    }

    /**
     * Makes room for [extra] more bytes, removing auto-kept songs if needed. False when it still won't fit.
     * Callers hold [SyncWorker.lock].
     */
    suspend fun makeRoom(extra: Long): Boolean {
        val limit = limitBytes() ?: return true
        val dao = app.db.library()
        val tracks = dao.allTracks()
        var used = tracks.sumOf { it.size }
        if (used + extra <= limit) return true
        for (track in removable(dao, tracks)) {
            remove(dao, track)
            used -= track.size
            if (used + extra <= limit) return true
        }
        return false
    }

    private suspend fun remove(dao: LibraryDao, track: TrackEntity) {
        runCatching { app.contentResolver.delete(Uri.parse(track.uri), null, null) }
        dao.deleteTrack(track.id)
        dao.deleteSelection(SyncWorker.KIND_PLAYED, track.id)
        played.edit().remove(track.id).apply()
    }

    fun block(message: String) {
        prefs.edit().putString("blocked", message).apply()
        _blocked.value = message
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel("sync", "Music sync", NotificationManager.IMPORTANCE_LOW))
        manager.notify(
            NOTICE_ID,
            NotificationCompat.Builder(app, "sync")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Storage limit reached")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clear() {
        if (_blocked.value == null) return
        prefs.edit().remove("blocked").apply()
        _blocked.value = null
        app.getSystemService(NotificationManager::class.java)?.cancel(NOTICE_ID)
    }
}
