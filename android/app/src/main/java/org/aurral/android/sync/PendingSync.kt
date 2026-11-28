package org.aurral.android.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.aurral.android.AurralApp
import org.aurral.android.api.ActivityItem
import org.aurral.android.api.Online
import org.aurral.android.api.json
import org.aurral.android.data.SelectionEntity
import java.util.concurrent.TimeUnit

/** An album or artist requested with "& sync": synced to the phone once Aurral has downloaded it. */
@Serializable
data class WantedSync(
    val kind: String,
    val mbid: String,
    val title: String,
    val artist: String,
    val requestedAt: Long,
    /** Set once it's in the Library and picked for sync; it stays until Aurral's queue is done with it. */
    val selected: Boolean = false,
)

object PendingSync {
    const val ALBUM = "album"
    const val ARTIST = "artist"
    private const val WORK = "pending-sync"
    /** Requests that never arrive stop being watched after this long. */
    private val GIVE_UP_MS = TimeUnit.DAYS.toMillis(3)

    private val app get() = AurralApp.instance
    private val prefs by lazy { app.getSharedPreferences("pending-sync", Context.MODE_PRIVATE) }
    private val serializer = ListSerializer(WantedSync.serializer())
    private val _state by lazy { MutableStateFlow(read()) }
    val state: StateFlow<List<WantedSync>> get() = _state.asStateFlow()

    private fun read(): List<WantedSync> =
        runCatching { json.decodeFromString(serializer, prefs.getString("wanted", "[]") ?: "[]") }.getOrDefault(emptyList())

    private fun save(list: List<WantedSync>) = synchronized(this) {
        prefs.edit().putString("wanted", json.encodeToString(serializer, list)).apply()
        _state.value = list
    }

    fun add(context: Context, wanted: WantedSync) {
        save(_state.value.filterNot { it.kind == wanted.kind && it.mbid == wanted.mbid } + wanted)
        schedule(context, ExistingWorkPolicy.REPLACE)
    }

    fun forget(wanted: WantedSync) = save(_state.value.filterNot { it.kind == wanted.kind && it.mbid == wanted.mbid })

    /** Keeps watching after the app restarts or the phone reboots. */
    fun resume(context: Context) {
        if (_state.value.isNotEmpty()) schedule(context, ExistingWorkPolicy.KEEP)
    }

    private fun schedule(context: Context, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<PendingSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(1, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 3, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
    }

    internal suspend fun check(): Boolean {
        val api = app.api() ?: return true
        val queue: List<ActivityItem>? = try {
            Online.queue()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val dao = app.db.library()
        val now = System.currentTimeMillis()
        var newlySelected = false
        var finished = false
        val remaining = mutableListOf<WantedSync>()
        for (wanted in _state.value) {
            if (now - wanted.requestedAt > GIVE_UP_MS) continue
            var current = wanted
            val found = try {
                find(api, wanted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (found != null && !wanted.selected) {
                val kind = if (wanted.kind == ALBUM) SyncWorker.KIND_ALBUM else SyncWorker.KIND_ARTIST
                dao.upsertSelection(SelectionEntity(kind, found, if (wanted.kind == ALBUM) wanted.title else wanted.artist))
                current = wanted.copy(selected = true)
                newlySelected = true
            }
            // Unknown queue state counts as busy, so a sync isn't started on a half-downloaded album.
            val busy = queue?.any { it.mentions(wanted) } ?: true
            if (current.selected && !busy) finished = true else remaining += current
        }
        save(remaining)
        if (newlySelected || finished) SyncScheduler.syncAfterCurrent(app)
        return remaining.isEmpty()
    }

    private suspend fun find(api: org.aurral.android.api.SubsonicClient, wanted: WantedSync): String? {
        val result = api.search(if (wanted.kind == ALBUM) "${wanted.title} ${wanted.artist}" else wanted.artist)
        return if (wanted.kind == ALBUM) {
            (result.album.firstOrNull { same(it.name, wanted.title) && same(it.artist, wanted.artist) }
                ?: api.search(wanted.title).album.firstOrNull { same(it.name, wanted.title) && same(it.artist, wanted.artist) })
                ?.takeIf { it.songCount > 0 }?.id
        } else {
            result.artist.firstOrNull { same(it.name, wanted.artist) }?.takeIf { it.albumCount > 0 }?.id
        }
    }

    private fun ActivityItem.mentions(wanted: WantedSync): Boolean {
        if (!inQueue) return false
        if (wanted.kind == ALBUM) return albumMbid == wanted.mbid || (same(albumName.orEmpty(), wanted.title) && same(artistName.orEmpty(), wanted.artist))
        return same(artistName.orEmpty(), wanted.artist) || children.any { same(it.artistName.orEmpty(), wanted.artist) }
    }

    private fun norm(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    private fun same(a: String, b: String) = norm(a).isNotEmpty() && norm(a) == norm(b)
}

class PendingSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (PendingSync.check()) Result.success() else Result.retry()
}
