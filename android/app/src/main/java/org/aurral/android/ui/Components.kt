package org.aurral.android.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.work.WorkInfo
import androidx.work.WorkManager
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.aurral.android.AurralApp
import org.aurral.android.api.Song
import org.aurral.android.api.SubsonicClient
import org.aurral.android.data.SelectionEntity
import org.aurral.android.data.TrackEntity
import org.aurral.android.sync.SyncScheduler
import org.aurral.android.sync.SyncWorker
import org.aurral.android.sync.coverFile

/** One playable track, from the phone or from Aurral. */
data class TrackUi(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val number: Int,
    val durationSec: Int,
    val artwork: String?,
    val localUri: String?,
    val streamUrl: String?,
) {
    val playUri get() = localUri ?: streamUrl
    val onPhone get() = localUri != null

    @OptIn(UnstableApi::class)
    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(playUri?.let(Uri::parse)).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artwork?.let(Uri::parse))
                .setDurationMs(durationSec * 1000L)
                .build(),
        )
        .build()
}

fun localArtwork(coverArt: String?): String? {
    val app = AurralApp.instance
    val file = coverArt?.let { coverFile(app, it) } ?: return null
    return if (file.exists()) Uri.fromFile(file).toString() else null
}

fun TrackEntity.toUi() = TrackUi(id, title, artist, album, track, duration, localArtwork(coverArt), uri, null)

fun Song.toUi(synced: Map<String, TrackEntity>, api: SubsonicClient?): TrackUi {
    val local = synced[id]
    return TrackUi(
        id = id,
        title = name,
        artist = artist,
        album = album,
        number = track,
        durationSec = duration,
        artwork = localArtwork(coverArt) ?: coverArt?.let { api?.coverUrl(it, 600) },
        localUri = local?.uri,
        // The same file a sync would save, so the played copy can be kept without a second download.
        streamUrl = api?.audioUrl(id),
    )
}

/** Swaps in the phone's copy for any track that has been downloaded since the page loaded. */
fun List<TrackUi>.withSynced(synced: Map<String, TrackEntity>) =
    map { track -> synced[track.id]?.let { track.copy(localUri = it.uri) } ?: track }

val LocalPlayer = compositionLocalOf<MediaController?> { null }

fun MediaController.playTracks(tracks: List<TrackUi>, start: Int = 0, shuffle: Boolean = false) {
    val playable = tracks.filter { it.playUri != null }
    if (playable.isEmpty()) return
    val first = tracks.getOrNull(start)?.let { playable.indexOf(it) }?.coerceAtLeast(0) ?: 0
    shuffleModeEnabled = shuffle
    setMediaItems(playable.map { it.toMediaItem() }, if (shuffle) playable.indices.random() else first, 0)
    prepare()
    play()
}

data class PlayerUi(
    val hasItem: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val artwork: Uri? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
)

@Composable
fun rememberPlayerUi(controller: MediaController?): PlayerUi {
    var revision by remember { mutableLongStateOf(0) }
    var position by remember { mutableLongStateOf(0) }
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                revision++
                position = player.currentPosition
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }
    LaunchedEffect(controller, revision) {
        while (controller?.isPlaying == true) {
            position = controller.currentPosition
            delay(500)
        }
    }
    val player = controller ?: return PlayerUi()
    return remember(player, revision, position) { player.toUi(position) }
}

private fun Player.toUi(position: Long): PlayerUi {
    val metadata = mediaMetadata
    return PlayerUi(
        hasItem = currentMediaItem != null,
        title = metadata.title?.toString().orEmpty(),
        artist = metadata.artist?.toString().orEmpty(),
        artwork = metadata.artworkUri,
        isPlaying = isPlaying,
        positionMs = position,
        durationMs = duration.coerceAtLeast(0),
        shuffle = shuffleModeEnabled,
        repeat = repeatMode,
    )
}

@Composable
fun Cover(model: Any?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(4.dp)) {
    Box(modifier.size(size).clip(shape).background(Glass.Panel), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.MusicNote, null, tint = Glass.Subtle, modifier = Modifier.size(size / 2))
        if (model != null) AsyncImage(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Square artwork that fills its width, for grids and the album page. */
@Composable
fun Artwork(model: Any?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp)) {
    Box(
        modifier.aspectRatio(1f).clip(shape).background(Glass.Panel).border(1.dp, Glass.Line, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.MusicNote, null, Modifier.size(48.dp), tint = Glass.Subtle)
        if (model != null) AsyncImage(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun ListRow(title: String, subtitle: String?, artwork: Any?, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(artwork, 52.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Text)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Muted)
            }
        }
        trailing()
    }
}

/** One song in a list: number or artwork, title, its phone status, and length. */
@Composable
fun TrackRow(track: TrackUi, showArtwork: Boolean, showArtist: Boolean, onClick: () -> Unit) {
    val playable = track.playUri != null
    Row(
        Modifier.fillMaxWidth().clickable(enabled = playable, onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArtwork) {
            Cover(track.artwork, 44.dp)
            Spacer(Modifier.width(12.dp))
        } else {
            Text(if (track.number > 0) track.number.toString() else "", Modifier.width(30.dp), fontSize = 14.sp, color = Glass.Subtle)
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (playable) Glass.Text else Glass.Subtle,
            )
            if (showArtist) Text(track.artist, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Muted)
        }
        Text(formatTime(track.durationSec * 1000L), fontSize = 13.sp, color = Glass.Muted)
        SongSyncButton(track)
    }
}

/** What's on the phone, what's picked for sync, and whether a sync is running: watched once for the whole app. */
data class SyncState(
    val synced: Map<String, TrackEntity> = emptyMap(),
    val selections: List<SelectionEntity> = emptyList(),
    val busy: Boolean = false,
)

val LocalSyncState = compositionLocalOf { SyncState() }

@Composable
fun watchSyncState(): SyncState {
    val app = AurralApp.instance
    val dao = app.db.library()
    val tracksFlow = remember { dao.tracks() }
    val selectionsFlow = remember { dao.selections() }
    val workFlow = remember { WorkManager.getInstance(app).getWorkInfosByTagFlow(SyncScheduler.TAG) }
    val tracks by tracksFlow.collectAsStateWithLifecycle(emptyList())
    val selections by selectionsFlow.collectAsStateWithLifecycle(emptyList())
    val work by workFlow.collectAsStateWithLifecycle(emptyList())
    val busy = work.any { it.state == WorkInfo.State.RUNNING || (it.state == WorkInfo.State.ENQUEUED && SyncScheduler.NOW in it.tags) }
    val synced = remember(tracks) { tracks.associateBy { it.id } }
    return remember(synced, selections, busy) { SyncState(synced, selections, busy) }
}

@Composable
fun rememberSynced(): Map<String, TrackEntity> = LocalSyncState.current.synced

@Composable
fun rememberSelections(): List<SelectionEntity> = LocalSyncState.current.selections

@Composable
fun rememberSyncBusy(): Boolean = LocalSyncState.current.busy

/**
 * The big sync control on an artist, album, playlist or Favorites. [trackIds] are its songs when known,
 * so the button can say whether they're all on the phone yet.
 */
@Composable
fun SyncButton(kind: String, id: String, name: String, trackIds: List<String>?) {
    val selected = rememberSelections().any { it.kind == kind && it.id == id }
    val synced = rememberSynced()
    val busy = rememberSyncBusy()
    val onPhone = trackIds?.count { it in synced } ?: 0
    val complete = trackIds != null && trackIds.isNotEmpty() && onPhone == trackIds.size
    var confirm by remember { mutableStateOf(false) }

    val (label, filled) = when {
        selected && (complete || (trackIds == null && !busy)) -> "Synced" to true
        selected -> (if (trackIds != null) "Syncing $onPhone/${trackIds.size}" else "Syncing") to true
        complete -> "On phone" to false
        else -> "Sync" to false
    }
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .clip(shape)
            .then(if (filled) Modifier.background(Glass.Aqua) else Modifier.border(1.5.dp, Glass.Aqua, shape))
            .clickable { if (selected) confirm = true else selectionChange(kind, id, name, true) }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when {
            selected && !complete && busy -> CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            filled || complete -> Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp), tint = if (filled) Color.White else Glass.Aqua)
            else -> Icon(Icons.Outlined.DownloadForOffline, null, Modifier.size(18.dp), tint = Glass.Aqua)
        }
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (filled) Color.White else Glass.Aqua)
    }
    if (confirm) {
        StopSyncDialog(name, onDismiss = { confirm = false }) {
            confirm = false
            selectionChange(kind, id, name, false)
        }
    }
}

/** The small per-song control: download it, show it's coming, or show it's on the phone. */
@Composable
fun SongSyncButton(track: TrackUi) {
    val picked = rememberSelections().any { it.kind == SyncWorker.KIND_SONG && it.id == track.id }
    val busy = rememberSyncBusy()
    var confirm by remember { mutableStateOf(false) }
    val name = "${track.artist} - ${track.title}"
    IconButton(onClick = {
        when {
            track.onPhone -> confirm = true
            !picked -> selectionChange(SyncWorker.KIND_SONG, track.id, name, true)
        }
    }) {
        when {
            track.onPhone -> Icon(Icons.Filled.CheckCircle, "On this phone", Modifier.size(22.dp), tint = Glass.Aqua)
            picked && busy -> CircularProgressIndicator(Modifier.size(18.dp), color = Glass.Aqua, strokeWidth = 2.dp)
            else -> Icon(Icons.Outlined.DownloadForOffline, "Sync this song", Modifier.size(22.dp), tint = Glass.Muted)
        }
    }
    if (confirm) {
        StopSyncDialog(track.title, onDismiss = { confirm = false }) {
            confirm = false
            selectionChange(SyncWorker.KIND_PLAYED, track.id, name, false)
            selectionChange(SyncWorker.KIND_SONG, track.id, name, false)
        }
    }
}

@Composable
private fun StopSyncDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val options by AurralApp.instance.syncOptions.state.collectAsStateWithLifecycle()
    val removes = options.removeUnselected
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Glass.Panel,
        titleContentColor = Glass.Text,
        textContentColor = Glass.Muted,
        title = { Text("Stop syncing $name?") },
        text = {
            Text(
                if (removes) {
                    "Its songs are removed from this phone at the next sync, unless another synced artist, album or playlist includes them."
                } else {
                    "Songs already on this phone stay. Turn on \"Remove music I stop syncing\" in Settings to delete them."
                },
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Stop syncing") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A big round play button like the one on the web's artist page. */
@Composable
fun PlayCircle(size: Dp, enabled: Boolean = true, light: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (light) Glass.Text else Glass.Aqua)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(size * 0.55f), tint = if (light) Glass.Night else Color.White)
    }
}

@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val controller = LocalPlayer.current
    val ui = rememberPlayerUi(controller)
    if (!ui.hasItem) return
    Column(Modifier.fillMaxWidth().background(Glass.player).clickable(onClick = onOpen)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0x33FFFFFF))) {
            if (ui.durationMs > 0) {
                Box(
                    Modifier
                        .fillMaxWidth((ui.positionMs.toFloat() / ui.durationMs).coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(Glass.Aqua),
                )
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(ui.artwork, 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(ui.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFFE6EDF6))
                Text(ui.artist, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFF8D99A9))
            }
            GlassOrb(42.dp, Modifier.clickable { if (ui.isPlaying) controller?.pause() else controller?.play() }) {
                Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", tint = Color.White)
            }
            IconButton(onClick = { controller?.seekToNext() }) {
                Icon(Icons.Filled.SkipNext, "Next", tint = Color(0xFFE6EDF6))
            }
        }
    }
}

@Composable
fun Message(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = Glass.Muted, style = MaterialTheme.typography.bodyLarge)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onAction) { Text(action, color = Glass.Text) }
        }
    }
}

/** Result of loading something from Aurral. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Done<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

@Composable
fun <T> rememberLoad(vararg keys: Any?, load: suspend () -> T): Pair<Load<T>, () -> Unit> {
    var attempt by remember { mutableLongStateOf(0) }
    var state by remember(*keys) { mutableStateOf<Load<T>>(Load.Loading) }
    LaunchedEffect(*keys, attempt, Library.networkEpoch) {
        if (state !is Load.Done) state = Load.Loading
        state = try {
            Load.Done(load())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed(e.message ?: "Something went wrong")
        }
    }
    return state to { attempt++ }
}

fun formatTime(ms: Long): String {
    if (ms <= 0) return ""
    val seconds = ms / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
