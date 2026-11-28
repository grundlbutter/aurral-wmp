package org.aurral.android.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import java.util.concurrent.Executors
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.api.SubsonicClient
import org.aurral.android.api.SubsonicException
import org.aurral.android.data.ScrobbleEntity
import org.aurral.android.ui.MainActivity
import java.io.IOException

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // Streams and artwork go through the app's OkHttp client, which adds the app key. Songs from Aurral
        // pass through the audio cache, so a played song is saved from there instead of downloaded twice.
        val dataSources = DefaultDataSource.Factory(this, PlayedSongs.cachedSource())
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(
                // A dropped connection, say when the phone moves from Wi-Fi to mobile, is retried for about a
                // minute instead of failing the song.
                DefaultMediaSourceFactory(dataSources).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(15)),
            )
            .setLoadControl(
                // Loads up to ten minutes ahead, into the next song, in one go: the radio wakes once per song
                // instead of every few seconds, and a network change mid-song doesn't interrupt it.
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(120_000, 600_000, 2_500, 5_000)
                    .setTargetBufferBytes(64 * 1024 * 1024)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .build()
        player.addListener(ScrobbleListener(player))
        player.addListener(PlayedSongs.Listener(player))
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setBitmapLoader(
                DataSourceBitmapLoader(MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor()), dataSources),
            )
            .setCallback(object : MediaSession.Callback {
                // Controllers only pass requestMetadata across, so the playable URI travels there.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { item ->
                        item.requestMetadata.mediaUri?.let { item.buildUpon().setUri(it).build() } ?: item
                    }.toMutableList(),
                )
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

/** Counts a play once half the track (or four minutes) has been heard. */
private class ScrobbleListener(private val player: Player) : Player.Listener {
    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex ||
            reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
        ) {
            consider(oldPosition.mediaItem, oldPosition.positionMs)
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) consider(player.currentMediaItem, Long.MAX_VALUE)
    }

    private fun consider(item: MediaItem?, positionMs: Long) {
        // Previews of songs not in the Library are not scrobbled.
        val id = item?.mediaId?.takeIf { it.isNotEmpty() && !it.startsWith("preview:") } ?: return
        val duration = item.mediaMetadata.durationMs ?: return
        if (duration <= 0 || positionMs >= minOf(duration / 2, 240_000)) AurralApp.instance.scrobbles.record(id)
    }
}

/** Plays are queued in the database and sent whenever Aurral can be reached. */
class Scrobbles(private val app: AurralApp) {
    private val dao get() = app.db.library()

    fun record(trackId: String) {
        app.scope.launch {
            dao.insertScrobble(ScrobbleEntity(trackId = trackId, playedAt = System.currentTimeMillis()))
            app.api()?.let { runCatching { flush(it) } }
        }
    }

    suspend fun flush(api: SubsonicClient) {
        for (scrobble in dao.pendingScrobbles()) {
            try {
                api.scrobble(scrobble.trackId, scrobble.playedAt)
            } catch (e: SubsonicException) {
                if (e.code == null) return
            } catch (e: IOException) {
                return
            }
            dao.deleteScrobble(scrobble.rowId)
        }
    }
}
