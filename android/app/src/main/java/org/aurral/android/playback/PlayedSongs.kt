package org.aurral.android.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.aurral.android.AurralApp
import org.aurral.android.data.SelectionEntity
import org.aurral.android.sync.MusicFiles
import org.aurral.android.sync.SyncWorker
import org.aurral.android.sync.coverFile

/**
 * Keeps every song played from Aurral on the phone. The player streams the original file through the
 * audio cache; once a song is done, the cached bytes are written to Music/Aurral and only the parts that
 * were never played (a skipped ending, say) are fetched.
 */
@OptIn(UnstableApi::class)
object PlayedSongs {
    private val app get() = AurralApp.instance
    private val saving = mutableSetOf<String>()

    private val keys = CacheKeyFactory { spec -> songId(spec.uri)?.let { "song:$it" } ?: spec.uri.toString() }

    private fun songId(uri: Uri): String? =
        if (uri.scheme?.startsWith("http") == true && uri.path?.endsWith("/rest/download") == true) {
            uri.getQueryParameter("id")
        } else {
            null
        }

    fun cachedSource(): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(app.audioCache)
        .setCacheKeyFactory(keys)
        .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(app.http))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    fun save(item: MediaItem?) {
        val uri = item?.localConfiguration?.uri ?: return
        val id = songId(uri) ?: return
        if (!app.syncOptions.state.value.keepPlayed) return
        synchronized(saving) { if (!saving.add(id)) return }
        app.scope.launch(Dispatchers.IO) {
            try {
                SyncWorker.lock.withLock { saveLocked(id, uri) }
            } finally {
                synchronized(saving) { saving.remove(id) }
            }
        }
    }

    private suspend fun saveLocked(id: String, uri: Uri) {
        val dao = app.db.library()
        val key = "song:$id"
        if (dao.track(id) != null) {
            app.audioCache.removeResource(key)
            return
        }
        val api = app.api() ?: return
        runCatching {
            val song = api.song(id)
            val track = MusicFiles.save(app, song, song.artist) { out ->
                val source = cachedSource().createDataSource()
                source.open(DataSpec.Builder().setUri(uri).setKey(key).build())
                try {
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                } finally {
                    source.close()
                }
            }
            dao.upsertTrack(track)
            dao.upsertSelection(SelectionEntity(SyncWorker.KIND_SONG, id, "${song.artist} - ${song.name}"))
            song.coverArt?.let { cover ->
                val file = coverFile(app, cover)
                if (!file.exists()) runCatching { api.downloadCover(cover, file) }
            }
            app.audioCache.removeResource(key)
        }
    }

    /** Saves a song when the player moves past it, reaches its end, or has loaded all of it. */
    class Listener(private val player: Player) : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            previous?.let(::save)
            previous = mediaItem
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) save(player.currentMediaItem)
        }

        override fun onIsLoadingChanged(isLoading: Boolean) {
            val duration = player.duration
            if (!isLoading && duration > 0 && player.bufferedPosition >= duration - 1000) save(player.currentMediaItem)
        }

        private var previous: MediaItem? = null
    }
}
