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
import org.aurral.android.api.SubsonicClient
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
    val artistMbid: String? = null,
    /** What the last check found, shown in Activity. */
    val status: String? = null,
    val checkedAt: Long = 0,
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
        schedule(context, ExistingWorkPolicy.REPLACE, delayMinutes = 1)
    }

    fun forget(wanted: WantedSync) = save(_state.value.filterNot { it.kind == wanted.kind && it.mbid == wanted.mbid })

    /** Checks right away, for the Check now button. */
    fun checkNow(context: Context) = schedule(context, ExistingWorkPolicy.REPLACE, delayMinutes = 0)

    /** Keeps watching after the app restarts or the phone reboots; checks soon when the app opens. */
    fun resume(context: Context) {
        if (_state.value.isNotEmpty()) schedule(context, ExistingWorkPolicy.REPLACE, delayMinutes = 0)
    }

    private fun schedule(context: Context, policy: ExistingWorkPolicy, delayMinutes: Long) {
        val request = OneTimeWorkRequestBuilder<PendingSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 3, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
    }

    private fun update(wanted: WantedSync, change: (WantedSync) -> WantedSync) = synchronized(this) {
        save(_state.value.map { if (it.kind == wanted.kind && it.mbid == wanted.mbid) change(it) else it })
    }

    /** Returns true when nothing is left to watch. */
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
        var syncNeeded = false
        for (wanted in _state.value) {
            if (now - wanted.requestedAt > GIVE_UP_MS) {
                forget(wanted)
                continue
            }
            val found = try {
                find(api, wanted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update(wanted) { it.copy(status = "Couldn't check: ${e.message ?: "Aurral didn't answer"}", checkedAt = now) }
                continue
            }
            // Unknown queue state counts as busy, so the last sync isn't started on a half-downloaded album.
            val busy = queue?.any { it.mentions(wanted) } ?: true
            when {
                found == null -> update(wanted) {
                    it.copy(status = if (busy) "Downloading on Aurral" else "Not in your Library yet", checkedAt = now)
                }
                busy -> {
                    if (!wanted.selected) {
                        dao.upsertSelection(selection(wanted, found))
                        syncNeeded = true
                    }
                    update(wanted) {
                        it.copy(selected = true, status = "Syncing what's downloaded; the rest follows", checkedAt = now)
                    }
                }
                else -> {
                    dao.upsertSelection(selection(wanted, found))
                    syncNeeded = true
                    forget(wanted)
                }
            }
        }
        if (syncNeeded) SyncScheduler.syncAfterCurrent(app)
        return _state.value.isEmpty()
    }

    private fun selection(wanted: WantedSync, id: String) = if (wanted.kind == ALBUM) {
        SelectionEntity(SyncWorker.KIND_ALBUM, id, wanted.title)
    } else {
        SelectionEntity(SyncWorker.KIND_ARTIST, id, wanted.artist)
    }

    /** The Subsonic id of what was requested, once it's in the Library with songs. */
    private suspend fun find(api: SubsonicClient, wanted: WantedSync): String? {
        val artistId = findArtist(api, wanted.artistMbid ?: wanted.mbid.takeIf { wanted.kind == ARTIST }, wanted.artist)
        if (wanted.kind == ARTIST) return artistId
        val albums = artistId?.let { api.artist(it).album }.orEmpty()
        val inArtist = albums.firstOrNull { same(it.name, wanted.title) } ?: albums.firstOrNull { close(it.name, wanted.title) }
        val album = inArtist ?: api.search(wanted.title).album.let { found ->
            found.firstOrNull { same(it.name, wanted.title) && close(it.artist, wanted.artist) }
                ?: found.firstOrNull { close(it.name, wanted.title) && close(it.artist, wanted.artist) }
        }
        return album?.takeIf { it.songCount > 0 }?.id
    }

    private suspend fun findArtist(api: SubsonicClient, mbid: String?, name: String): String? {
        val byName = api.search(name).artist
        val match = mbid?.let { id -> byName.firstOrNull { it.musicBrainzId == id } }
            ?: byName.firstOrNull { same(it.name, name) }
            ?: mbid?.let { id -> api.artists().firstOrNull { it.musicBrainzId == id } }
        return match?.takeIf { it.albumCount > 0 }?.id
    }

    private fun ActivityItem.mentions(wanted: WantedSync): Boolean {
        if (!inQueue) return false
        if (wanted.kind == ALBUM) {
            return albumMbid == wanted.mbid || (same(albumName.orEmpty(), wanted.title) && close(artistName.orEmpty(), wanted.artist))
        }
        return same(artistName.orEmpty(), wanted.artist) || children.any { same(it.artistName.orEmpty(), wanted.artist) }
    }

    private fun norm(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    private fun same(a: String, b: String) = norm(a).isNotEmpty() && norm(a) == norm(b)

    /** Equal, or one inside the other, as with "Album" and "Album (Deluxe Edition)". */
    private fun close(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || (minOf(x.length, y.length) >= 4 && (x.contains(y) || y.contains(x)))
    }
}

class PendingSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        if (PendingSync.check()) Result.success() else Result.retry()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.retry()
    }
}
