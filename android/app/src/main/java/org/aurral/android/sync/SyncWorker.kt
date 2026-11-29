package org.aurral.android.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.aurral.android.AurralApp
import org.aurral.android.R
import org.aurral.android.api.Song
import org.aurral.android.api.SubsonicClient
import org.aurral.android.api.SubsonicException
import org.aurral.android.api.md5
import org.aurral.android.data.PlaylistEntity
import org.aurral.android.data.PlaylistTrackEntity
import org.aurral.android.data.SelectionEntity
import org.aurral.android.data.TrackEntity
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object SyncScheduler {
    const val TAG = "sync"
    const val NOW = "sync-now"
    private const val DAILY = "sync-daily"

    private fun constraints(context: Context) = constraintsBuilder(context).build()

    private fun constraintsBuilder(context: Context) = Constraints.Builder()
        .setRequiredNetworkType(
            if ((context.applicationContext as AurralApp).syncOptions.state.value.wifiOnly) {
                NetworkType.UNMETERED
            } else {
                NetworkType.CONNECTED
            },
        )
        .setRequiresStorageNotLow(true)

    /**
     * A sync asked for now. Expedited, so Android runs it promptly and lets it start while the app is in the
     * background; when the expedited allowance is used up it runs as ordinary background work instead.
     */
    private fun now(context: Context) = OneTimeWorkRequestBuilder<SyncWorker>()
        .setConstraints(constraints(context))
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
        .addTag(TAG)
        .addTag(NOW)
        .build()

    fun syncNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, now(context))
    }

    /** Syncs once the sync running now, if any, is done, so new picks are included without cutting it short. */
    fun syncAfterCurrent(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, now(context))
    }

    fun applySchedule(context: Context) {
        val app = context.applicationContext as AurralApp
        val work = WorkManager.getInstance(context)
        if (app.syncOptions.state.value.daily && app.accounts.state.value != null) {
            // The daily sync can wait for a better moment, so it also waits until the battery isn't low.
            val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraintsBuilder(context).setRequiresBatteryNotLow(true).build())
                .addTag(TAG)
                .build()
            work.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            work.cancelUniqueWork(DAILY)
        }
    }
}

internal data class Planned(val song: Song, val folderArtist: String)

internal class Plan {
    val tracks = LinkedHashMap<String, Planned>()
    val playlists = mutableListOf<Pair<PlaylistEntity, List<String>>>()

    fun add(song: Song, folderArtist: String? = null) {
        if (song.id !in tracks) tracks[song.id] = Planned(song, folderArtist?.takeIf { it.isNotBlank() } ?: song.artist)
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as AurralApp
    private val dao = app.db.library()
    private val resolver = context.contentResolver

    /** Needed for expedited work on Android 11 and older, which runs it as a foreground service. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("Checking what to sync", 0, 0)

    override suspend fun doWork(): Result = lock.withLock {
        val api = app.api() ?: return Result.failure()
        runCatching { setForeground(foreground("Checking what to sync", 0, 0)) }
        try {
            app.scrobbles.flush(api)
            val summary = sync(api)
            app.syncOptions.update { it.copy(lastSyncAt = System.currentTimeMillis(), lastResult = summary) }
            Result.success()
        } catch (e: IOException) {
            app.syncOptions.update { it.copy(lastResult = "Sync stopped: ${e.message}") }
            if (runAttemptCount < 5 && e !is SubsonicException) Result.retry() else Result.failure()
        }
    }

    private suspend fun sync(api: SubsonicClient): String {
        val existing = dao.allTracks().associateBy { it.id }
        val plan = plan(api, dao.allSelections(), existing)
        // Tracks saved before the app stored artist ids get them now, so artist pages work offline.
        plan.tracks.values.forEach { planned ->
            val have = existing[planned.song.id]
            if (have != null && have.artistId == null && planned.song.artistId != null) {
                dao.upsertTrack(have.copy(artistId = planned.song.artistId))
            }
        }
        val missing = plan.tracks.values.filter { planned ->
            val have = existing[planned.song.id]
            have == null || !exists(Uri.parse(have.uri))
        }

        // Music no longer picked goes first, so the storage limit counts only what stays.
        var removed = 0
        if (app.syncOptions.state.value.removeUnselected) {
            existing.values.filter { it.id !in plan.tracks }.forEach { track ->
                runCatching { resolver.delete(Uri.parse(track.uri), null, null) }
                dao.deleteTrack(track.id)
                removed++
            }
        }

        var downloaded = 0
        var failed = 0
        var full = 0
        val maxKbps = app.syncOptions.state.value.maxBitRate
        for ((index, planned) in missing.withIndex()) {
            // Room for the song first: a capped stream is about its bitrate times its length.
            val size = planned.song.size.takeIf { it > 0 } ?: (10L * 1024 * 1024)
            val estimate = if (maxKbps > 0 && planned.song.duration > 0) minOf(size, maxKbps * 125L * planned.song.duration) else size
            if (!StorageLimit.makeRoom(estimate)) {
                full = missing.size - index
                break
            }
            val label = "${planned.song.artist} - ${planned.song.name}"
            setProgress(workDataOf("done" to index, "total" to missing.size, "current" to label))
            runCatching { setForeground(foreground(label, index, missing.size)) }
            try {
                existing[planned.song.id]?.let { dao.deleteTrack(it.id) }
                dao.upsertTrack(save(api, planned))
                downloaded++
            } catch (e: SubsonicException) {
                failed++
            }
        }

        plan.tracks.values.mapNotNull { it.song.coverArt }.distinct().forEach { id ->
            val file = coverFile(applicationContext, id)
            if (!file.exists()) runCatching { api.downloadCover(id, file) }
        }

        val onPhone = dao.allTracks().mapTo(HashSet()) { it.id }
        val entries = plan.playlists.flatMap { (playlist, ids) ->
            ids.filter { it in onPhone }.mapIndexed { position, id -> PlaylistTrackEntity(playlist.id, position, id) }
        }
        dao.replacePlaylists(plan.playlists.map { it.first }, entries)

        if (full > 0) {
            StorageLimit.block(
                "$full songs weren't downloaded because Aurral is at its ${app.syncOptions.state.value.storageLimitGb.gb()} storage " +
                    "limit. Raise the limit in Settings, or stop syncing something.",
            )
        } else {
            StorageLimit.clear()
        }
        return buildList {
            add("${plan.tracks.size} tracks selected")
            if (downloaded > 0) add("$downloaded downloaded")
            if (removed > 0) add("$removed removed")
            if (failed > 0) add("$failed couldn't be downloaded")
            if (full > 0) add("storage limit reached, $full not downloaded")
        }.joinToString(", ")
    }

    internal suspend fun plan(
        api: SubsonicClient,
        selections: List<SelectionEntity>,
        existing: Map<String, TrackEntity> = emptyMap(),
    ): Plan {
        val plan = Plan()
        suspend fun addAlbum(id: String) {
            val album = api.album(id)
            album.song.forEach { plan.add(it, album.artist) }
        }
        for (selection in selections) {
            when (selection.kind) {
                KIND_FAVORITES -> {
                    val starred = api.starred()
                    starred.song.forEach { plan.add(it) }
                    starred.album.forEach { addAlbum(it.id) }
                    plan.playlists += PlaylistEntity(KIND_FAVORITES, "Favorites", null) to starred.song.map { it.id }
                }
                KIND_PLAYLIST -> {
                    val playlist = try {
                        api.playlist(selection.id)
                    } catch (e: SubsonicException) {
                        if (e.code == 70) continue else throw e
                    }
                    playlist.entry.forEach { plan.add(it) }
                    plan.playlists += PlaylistEntity(playlist.id, playlist.name, playlist.coverArt) to
                        playlist.entry.map { it.id }
                }
                KIND_ALBUM -> try {
                    addAlbum(selection.id)
                } catch (e: SubsonicException) {
                    if (e.code != 70) throw e
                }
                KIND_ARTIST -> try {
                    api.artist(selection.id).album.forEach { addAlbum(it.id) }
                } catch (e: SubsonicException) {
                    if (e.code != 70) throw e
                }
                KIND_SONG, KIND_PLAYED -> {
                    val have = existing[selection.id]
                    if (have != null) {
                        plan.add(have.toSong(), have.albumArtist)
                    } else {
                        try {
                            plan.add(api.song(selection.id))
                        } catch (e: SubsonicException) {
                            if (e.code != 70) throw e
                        }
                    }
                }
                KIND_LIBRARY -> {
                    var offset = 0
                    while (true) {
                        val page = api.albums(offset, 500)
                        page.forEach { addAlbum(it.id) }
                        if (page.size < 500) break
                        offset += page.size
                    }
                }
            }
        }
        return plan
    }

    internal suspend fun save(api: SubsonicClient, planned: Planned): TrackEntity =
        MusicFiles.save(applicationContext, planned.song, planned.folderArtist) { out -> api.download(planned.song.id, out) }

    private fun exists(uri: Uri): Boolean = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 } ?: false
    }.getOrDefault(false)

    private fun foreground(text: String, done: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("sync", "Music sync", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(applicationContext, "sync")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (total > 0) "Syncing music ($done of $total)" else "Syncing music")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KIND_FAVORITES = "favorites"
        const val KIND_PLAYLIST = "playlist"
        const val KIND_ALBUM = "album"
        const val KIND_ARTIST = "artist"
        const val KIND_SONG = "song"
        /** A song kept only because it was played; the first to go when the storage limit needs room. */
        const val KIND_PLAYED = "played"
        const val KIND_LIBRARY = "library"
        private const val NOTIFICATION_ID = 41
        /** Held while files are written or removed, by the sync and by saving played songs. */
        val lock = Mutex()
    }
}

/** "2.5 GB", without a trailing ".0". */
fun Float.gb(): String = (if (this % 1f == 0f) toInt().toString() else toString()) + " GB"

fun coverFile(context: Context, coverArt: String): File =
    File(context.filesDir, "covers").apply { mkdirs() }.resolve(md5(coverArt) + ".jpg")

