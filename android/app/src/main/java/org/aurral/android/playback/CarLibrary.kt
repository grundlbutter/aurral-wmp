package org.aurral.android.playback

import android.content.ContentResolver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.aurral.android.AurralApp
import org.aurral.android.R
import org.aurral.android.api.Album
import org.aurral.android.api.Song
import org.aurral.android.api.SubsonicClient
import org.aurral.android.api.SubsonicException
import org.aurral.android.data.TrackEntity
import org.aurral.android.sync.SyncWorker
import org.aurral.android.ui.TrackUi
import org.aurral.android.ui.toUi
import java.io.IOException

/**
 * What Android Auto shows: a Library tab (Artists, Albums, Favorites, Playlists from Aurral) and a Settings tab,
 * plus Shuffle and Repeat on the car's player. When Aurral can't be reached, the Library offers Retry and the
 * on-device library, and goes back to Aurral by itself once the network has been steady and Aurral answers.
 */
@OptIn(UnstableApi::class)
class CarLibrary : MediaLibrarySession.Callback {
    private val app get() = AurralApp.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var session: MediaLibrarySession

    /** A listed song: what plays, plus its cover id for the car's list artwork. */
    private class Listed(val track: TrackUi, val coverArt: String?)

    /** The songs of each list the driver opened, so tapping one plays it and queues the rest. */
    private val songLists = HashMap<String, List<Listed>>()

    /** On-device library, chosen by the driver while Aurral was unreachable. */
    private var local = false

    // ---- Browsing ----

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val extras = Bundle().apply {
            putInt(BROWSABLE_HINT, STYLE_GRID)
            putInt(PLAYABLE_HINT, STYLE_LIST)
        }
        val root = folder(ROOT, "Aurral", null)
        // Answered on the spot: Android Auto asks for the root on the main thread and waits there for it, so a
        // future that needs the main thread to finish would never finish, and the whole app would freeze with it.
        return Futures.immediateFuture(LibraryResult.ofItem(root, LibraryParams.Builder().setExtras(extras).build()))
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
        val items = try {
            // The car spins until it gets an answer, so a slow server counts as unreachable rather than hanging.
            withTimeout(LIST_TIMEOUT_MS) { children(parentId) }
        } catch (e: TimeoutCancellationException) {
            offline(parentId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (unreachable(e)) offline(parentId) else listOf(info("Aurral couldn't list this", e.message))
        }
        val paged = if (pageSize in 1 until Int.MAX_VALUE) items.drop(page * pageSize).take(pageSize) else items
        LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
    }

    private suspend fun children(parentId: String): List<MediaItem> = when {
        parentId == ROOT -> listOf(
            folder(LIBRARY, "Library", icon("ic_car_albums")),
            folder(SETTINGS, "Settings", icon("ic_car_settings"), childrenAsList = true),
        )
        parentId == LIBRARY -> if (local) localHome() else serverHome()
        parentId == SETTINGS -> settings()
        parentId.startsWith(SET) -> options(parentId.removePrefix(SET))
        parentId.startsWith(CHOOSE) -> choose(parentId.removePrefix(CHOOSE))
        parentId.startsWith(RETRY) -> children(parentId.removePrefix(RETRY))
        parentId == USE_PHONE -> {
            enterLocal()
            localHome()
        }
        parentId == TRY_SERVER -> {
            api().ping()
            leaveLocal()
            serverHome()
        }
        parentId.startsWith(LOCAL) -> localChildren(parentId.removePrefix(LOCAL))
        else -> serverChildren(parentId)
    }

    private fun api(): SubsonicClient = app.api() ?: throw SubsonicException("Sign in to Aurral on the phone first", 0)

    /** The Library tiles show real covers: the newest albums, and the first playlist. */
    private suspend fun serverHome(): List<MediaItem> {
        val api = api()
        val newest = answered { api.albumList("newest", 0, 2) }.orEmpty()
        val playlist = answered { api.playlists() }?.firstOrNull { it.coverArt != null }
        return listOf(
            folder("artists", "Artists", ArtProvider.cover(newest.getOrNull(1)?.coverArt ?: newest.firstOrNull()?.coverArt) ?: icon("ic_car_artists")),
            folder("albums", "Albums", ArtProvider.cover(newest.firstOrNull()?.coverArt) ?: icon("ic_car_albums")),
            folder("favorites", "Favorites", icon("ic_car_favorites")),
            folder("playlists", "Playlists", ArtProvider.cover(playlist?.coverArt) ?: icon("ic_car_playlists")),
        )
    }

    /** Null when Aurral answered with an error; a failed connection still goes to Can't reach server. */
    private suspend fun <T> answered(call: suspend () -> T): T? = try {
        call()
    } catch (e: SubsonicException) {
        if (e.code == null) throw e
        null
    }

    private var albumsCache: List<Album>? = null
    private var albumsCachedAt = 0L

    /** Every album, fetched once and reused for ten minutes: the artists grid needs each artist's latest cover. */
    private suspend fun allAlbums(api: SubsonicClient): List<Album> {
        val cached = albumsCache
        if (cached != null && System.currentTimeMillis() - albumsCachedAt < CACHE_MS) return cached
        val all = mutableListOf<Album>()
        val seen = HashSet<String>()
        while (all.size < MAX_ALBUMS) {
            val page = api.albums(all.size, 500)
            // Stop on a short page, or on one that repeats albums already listed, so a server that ignores the
            // offset can't keep this going forever.
            val fresh = page.filter { seen.add(it.id) }
            all += fresh
            if (page.size < 500 || fresh.isEmpty()) break
        }
        albumsCache = all
        albumsCachedAt = System.currentTimeMillis()
        return all
    }

    /** Each artist's most recent album cover, by artist id. */
    private suspend fun latestCovers(api: SubsonicClient): Map<String, String> =
        allAlbums(api).filter { it.artistId != null && it.coverArt != null }
            .groupBy { it.artistId!! }
            .mapValues { (_, albums) -> albums.maxBy { it.year ?: 0 }.coverArt!! }

    private suspend fun serverChildren(parentId: String): List<MediaItem> {
        val api = api()
        return when {
            parentId == "artists" -> {
                // Artists still list quickly with their own covers if the full album list is slow to come.
                val latest = withTimeoutOrNull(COVERS_TIMEOUT_MS) { latestCovers(api) }.orEmpty()
                api.artists().map {
                    folder("artist|${it.id}", it.name, ArtProvider.cover(latest[it.id] ?: it.coverArt), subtitle = albumsLabel(it.albumCount))
                }
            }
            parentId.startsWith("artist|") -> api.artist(parentId.removePrefix("artist|")).album
                .sortedByDescending { it.year ?: 0 }
                .map { albumFolder(it, showArtist = false) }
            parentId == "albums" -> allAlbums(api).map { albumFolder(it, showArtist = true) }
            parentId.startsWith("album|") -> songs(parentId, api.album(parentId.removePrefix("album|")).song, api)
            parentId == "favorites" -> {
                val starred = api.starred()
                starred.album.map { albumFolder(it, showArtist = true) } + songs(parentId, starred.song, api)
            }
            parentId == "playlists" -> api.playlists().map {
                folder("playlist|${it.id}", it.name, ArtProvider.cover(it.coverArt), subtitle = "${it.songCount} songs")
            }
            parentId.startsWith("playlist|") -> songs(parentId, api.playlist(parentId.removePrefix("playlist|")).entry, api)
            else -> emptyList()
        }
    }

    private fun albumFolder(album: Album, showArtist: Boolean) = folder(
        "album|${album.id}",
        album.name,
        ArtProvider.cover(album.coverArt),
        subtitle = if (showArtist) album.artist else album.year?.toString(),
    )

    private suspend fun songs(parentId: String, list: List<Song>, api: SubsonicClient): List<MediaItem> {
        val synced = app.db.library().allTracks().associateBy { it.id }
        return listed(parentId, list.map { Listed(it.toUi(synced, api), it.coverArt) })
    }

    /** Remembers a list for playing, and shows it with Shuffle first. */
    private fun listed(parentId: String, songs: List<Listed>): List<MediaItem> {
        songLists[parentId] = songs
        if (songs.isEmpty()) return listOf(info("Nothing here yet", null))
        val shuffle = playable("$SHUFFLE$parentId", "Shuffle", null, icon("ic_car_shuffle"), onPhone = false)
        return listOf(shuffle) + songs.mapIndexed { index, song ->
            playable("$PLAY$index|$parentId", song.track.title, song.track.artist, ArtProvider.cover(song.coverArt), song.track.onPhone)
        }
    }

    // ---- When Aurral can't be reached ----

    private fun unreachable(e: Exception) = e is IOException && !(e is SubsonicException && e.code != null)

    private fun offline(parentId: String) = listOf(
        info("Can't reach server", "Music already playing keeps going", icon("ic_car_cloud_off")),
        folder("$RETRY$parentId", "Retry", icon("ic_car_retry"), childrenAsList = true),
        folder(USE_PHONE, "Switch to on-device library", icon("ic_car_phone")),
    )

    private fun localHome() = listOf(
        folder(TRY_SERVER, "On-device library", icon("ic_car_phone"), subtitle = "Tap to try the server again", childrenAsList = true),
        folder("${LOCAL}artists", "Artists", icon("ic_car_artists")),
        folder("${LOCAL}albums", "Albums", icon("ic_car_albums")),
        folder("${LOCAL}favorites", "Favorites", icon("ic_car_favorites")),
        folder("${LOCAL}playlists", "Playlists", icon("ic_car_playlists")),
    )

    private val TrackEntity.artistKey get() = artistId ?: "local:$albumArtist"
    private val TrackEntity.albumKey get() = albumId ?: "local:$albumArtist|$album"

    private suspend fun localChildren(node: String): List<MediaItem> {
        val dao = app.db.library()
        val tracks = dao.allTracks()
        fun albums(of: List<TrackEntity>) = of.groupBy { it.albumKey }.map { (key, list) ->
            val first = list.first()
            folder("${LOCAL}album|$key", first.album, ArtProvider.cover(first.coverArt), subtitle = first.albumArtist)
        }.sortedBy { it.mediaMetadata.title.toString().lowercase() }
        fun ordered(list: List<TrackEntity>) = list.sortedWith(compareBy({ it.disc }, { it.track }))
        fun local(parent: String, list: List<TrackEntity>) =
            listed("$LOCAL$parent", list.map { Listed(it.toUi(), it.coverArt) })
        return when {
            node == "artists" -> tracks.groupBy { it.artistKey }.map { (key, list) ->
                folder("${LOCAL}artist|$key", list.first().albumArtist, ArtProvider.cover(list.first().coverArt))
            }.sortedBy { it.mediaMetadata.title.toString().lowercase() }
            node.startsWith("artist|") -> albums(tracks.filter { it.artistKey == node.removePrefix("artist|") })
            node == "albums" -> albums(tracks)
            node.startsWith("album|") -> local(node, ordered(tracks.filter { it.albumKey == node.removePrefix("album|") }))
            node == "favorites" -> local(node, dao.playlistTrackList(SyncWorker.KIND_FAVORITES))
            node == "playlists" -> dao.allPlaylists().filter { it.id != SyncWorker.KIND_FAVORITES }.map {
                folder("${LOCAL}playlist|${it.id}", it.name, ArtProvider.cover(it.coverArt))
            }
            node.startsWith("playlist|") -> local(node, dao.playlistTrackList(node.removePrefix("playlist|")))
            else -> emptyList()
        }
    }

    private var watching: ConnectivityManager.NetworkCallback? = null
    private var steady: Job? = null
    private var steadyOn: Network? = null

    private fun enterLocal() {
        local = true
        session.notifyChildrenChanged(LIBRARY, Int.MAX_VALUE, null)
        watchForServer()
    }

    private fun leaveLocal() {
        if (!local) return
        local = false
        stopWatching()
        session.notifyChildrenChanged(LIBRARY, Int.MAX_VALUE, null)
    }

    /**
     * Only while the on-device library stands in for Aurral: Android says when a network comes up (no polling),
     * and once it has stayed up for a moment, one ping decides whether to go back to Aurral.
     */
    private fun watchForServer() {
        if (watching != null) return
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    scope.launch { settle(network) }
                }
            }

            override fun onLost(network: Network) {
                scope.launch {
                    if (steadyOn == network) {
                        steady?.cancel()
                        steadyOn = null
                    }
                }
            }
        }
        watching = callback
        connectivity.registerDefaultNetworkCallback(callback)
    }

    private fun settle(network: Network) {
        if (!local || steadyOn == network) return
        steady?.cancel()
        steadyOn = network
        steady = scope.launch {
            delay(STEADY_MS)
            val back = try {
                api().ping()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            // Not back yet: wait for the next network change instead of trying again on a timer.
            if (back) leaveLocal()
        }
    }

    private fun stopWatching() {
        steady?.cancel()
        steady = null
        steadyOn = null
        watching?.let { callback ->
            runCatching { app.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
        }
        watching = null
    }

    // ---- Settings ----

    private fun settings(): List<MediaItem> {
        val options = app.syncOptions.state.value
        return listOf(
            folder("${SET}quality", "Quality", null, subtitle = qualityName(options.maxBitRate), childrenAsList = true),
            folder("${SET}keep", "Keep songs I play", null, subtitle = onOff(options.keepPlayed), childrenAsList = true),
            folder("${SET}mobile", "Save played songs on mobile data", null, subtitle = onOff(options.saveOnMobile), childrenAsList = true),
        )
    }

    private fun options(setting: String): List<MediaItem> {
        val options = app.syncOptions.state.value
        fun choice(value: String, label: String, current: Boolean) =
            folder("$CHOOSE$setting|$value", if (current) "✓  $label" else label, null, childrenAsList = true)
        return when (setting) {
            "quality" -> QUALITIES.map { (kbps, label) -> choice(kbps.toString(), label, options.maxBitRate == kbps) }
            "keep" -> listOf(choice("on", "On", options.keepPlayed), choice("off", "Off", !options.keepPlayed))
            "mobile" -> listOf(choice("on", "On", options.saveOnMobile), choice("off", "Off", !options.saveOnMobile))
            else -> emptyList()
        }
    }

    /** Opening a choice sets it. Setting a value is safe to repeat if the car asks for the list twice. */
    private fun choose(choice: String): List<MediaItem> {
        val setting = choice.substringBefore('|')
        val value = choice.substringAfter('|')
        val on = value == "on"
        app.syncOptions.update {
            when (setting) {
                "quality" -> it.copy(maxBitRate = value.toIntOrNull() ?: it.maxBitRate)
                "keep" -> it.copy(keepPlayed = on)
                "mobile" -> it.copy(saveOnMobile = on)
                else -> it
            }
        }
        session.notifyChildrenChanged(SETTINGS, Int.MAX_VALUE, null)
        session.notifyChildrenChanged("$SET$setting", Int.MAX_VALUE, null)
        val label = when (setting) {
            "quality" -> "Quality: ${qualityName(value.toIntOrNull() ?: 0)}"
            "keep" -> "Keep songs I play: ${onOff(on)}"
            else -> "Save played songs on mobile data: ${onOff(on)}"
        }
        return listOf(info(label, "Saved"))
    }

    private fun qualityName(kbps: Int) = QUALITIES.firstOrNull { it.first == kbps }?.second ?: "$kbps kbps"

    private fun onOff(on: Boolean) = if (on) "On" else "Off"

    // ---- Playing ----

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val id = mediaItems.singleOrNull()?.mediaId.orEmpty()
        if (!id.startsWith(PLAY) && !id.startsWith(SHUFFLE)) {
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
        return scope.future {
            val shuffle = id.startsWith(SHUFFLE)
            val parentId = if (shuffle) id.removePrefix(SHUFFLE) else id.removePrefix(PLAY).substringAfter('|')
            val index = if (shuffle) 0 else id.removePrefix(PLAY).substringBefore('|').toIntOrNull() ?: 0
            val songs = songLists[parentId] ?: run {
                runCatching { children(parentId) }
                songLists[parentId].orEmpty()
            }
            val playable = songs.filter { it.track.playUri != null }
            val wanted = songs.getOrNull(index)
            val start = if (shuffle) playable.indices.randomOrNull() ?: 0 else playable.indexOf(wanted).coerceAtLeast(0)
            mediaSession.player.shuffleModeEnabled = shuffle
            MediaSession.MediaItemsWithStartPosition(playable.map { it.queued() }, start, C.TIME_UNSET)
        }
    }

    /** Items from the phone's own screens carry their address in requestMetadata. */
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
        mediaItems.map { item ->
            item.requestMetadata.mediaUri?.let { item.buildUpon().setUri(it).build() } ?: item
        }.toMutableList(),
    )

    /** A song for the queue, with its cover from [ArtProvider] so the car's player can show it full size. */
    private fun Listed.queued(): MediaItem {
        val item = track.toMediaItem()
        val art = ArtProvider.cover(coverArt) ?: item.mediaMetadata.artworkUri
        return item.buildUpon()
            .setUri(track.playUri)
            .setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(art).setSubtitle(track.artist).build())
            .build()
    }

    // ---- Shuffle and Repeat buttons ----

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
            .add(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
            .add(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
            .build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands)
            .setCustomLayout(buttons(session.player))
            .build()
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val player = session.player
        when (customCommand.customAction) {
            CMD_SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
            CMD_REPEAT -> player.repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    /** Keeps the buttons showing the player's state, however it was changed. */
    val buttonUpdater = object : Player.Listener {
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = refreshButtons()

        override fun onRepeatModeChanged(repeatMode: Int) = refreshButtons()
    }

    private fun refreshButtons() {
        if (::session.isInitialized) session.setCustomLayout(buttons(session.player))
    }

    private fun buttons(player: Player): List<CommandButton> = listOf(
        CommandButton.Builder()
            .setDisplayName(if (player.shuffleModeEnabled) "Shuffle on" else "Shuffle off")
            .setIconResId(if (player.shuffleModeEnabled) R.drawable.ic_car_shuffle_on else R.drawable.ic_car_shuffle)
            .setSessionCommand(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
            .build(),
        CommandButton.Builder()
            .setDisplayName(
                when (player.repeatMode) {
                    Player.REPEAT_MODE_ALL -> "Repeat all"
                    Player.REPEAT_MODE_ONE -> "Repeat one"
                    else -> "Repeat off"
                },
            )
            .setIconResId(
                when (player.repeatMode) {
                    Player.REPEAT_MODE_ALL -> R.drawable.ic_car_repeat_on
                    Player.REPEAT_MODE_ONE -> R.drawable.ic_car_repeat_one
                    else -> R.drawable.ic_car_repeat
                },
            )
            .setSessionCommand(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
            .build(),
    )

    fun release() {
        stopWatching()
    }

    // ---- Items ----

    private fun icon(name: String): Uri = Uri.Builder()
        .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
        .authority(app.packageName)
        .appendPath("drawable")
        .appendPath(name)
        .build()

    /** A folder whose folders show as large art tiles, or as a list with [childrenAsList]; songs are always a list. */
    private fun folder(id: String, title: String, art: Uri?, subtitle: String? = null, childrenAsList: Boolean = false): MediaItem {
        val extras = Bundle().apply {
            putInt(BROWSABLE_HINT, if (childrenAsList) STYLE_LIST else STYLE_GRID)
            putInt(PLAYABLE_HINT, STYLE_LIST)
        }
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setArtworkUri(art)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    private fun playable(id: String, title: String, subtitle: String?, art: Uri?, onPhone: Boolean): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(subtitle)
                    .setSubtitle(subtitle)
                    .setArtworkUri(art)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setExtras(Bundle().apply { if (onPhone) putLong(DOWNLOAD_STATUS, STATUS_DOWNLOADED) })
                    .build(),
            )
            .build()

    private fun info(title: String, subtitle: String?, art: Uri? = null): MediaItem = MediaItem.Builder()
        .setMediaId("info|$title")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtworkUri(art)
                .setIsBrowsable(false)
                .setIsPlayable(false)
                .build(),
        )
        .build()

    private fun albumsLabel(count: Int) = if (count == 1) "1 album" else "$count albums"

    companion object {
        private const val ROOT = "root"
        private const val LIBRARY = "library"
        private const val SETTINGS = "settings"
        private const val SET = "set|"
        private const val CHOOSE = "choose|"
        private const val RETRY = "retry|"
        private const val USE_PHONE = "use-phone"
        private const val TRY_SERVER = "try-server"
        private const val LOCAL = "local|"
        private const val PLAY = "play|"
        private const val SHUFFLE = "shuffle|"
        private const val CMD_SHUFFLE = "org.aurral.android.SHUFFLE"
        private const val CMD_REPEAT = "org.aurral.android.REPEAT"
        private const val STEADY_MS = 10_000L
        private const val CACHE_MS = 10 * 60_000L
        private const val LIST_TIMEOUT_MS = 25_000L
        private const val COVERS_TIMEOUT_MS = 8_000L
        private const val MAX_ALBUMS = 50_000

        // Android Auto's content style and download status keys.
        private const val BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val STYLE_LIST = 1
        private const val STYLE_GRID = 2
        private const val DOWNLOAD_STATUS = "android.media.extra.DOWNLOAD_STATUS"
        private const val STATUS_DOWNLOADED = 2L

        private val QUALITIES = listOf(0 to "Original quality", 320 to "320 kbps", 256 to "256 kbps", 160 to "160 kbps")
    }
}
