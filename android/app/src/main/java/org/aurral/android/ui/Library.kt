package org.aurral.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.api.Album
import org.aurral.android.api.Song
import org.aurral.android.api.SubsonicClient
import org.aurral.android.data.TrackEntity
import org.aurral.android.sync.SyncWorker
import java.io.IOException

data class ArtistItem(val id: String, val name: String, val albumCount: Int, val cover: Any?)

data class AlbumItem(
    val id: String,
    val name: String,
    val artist: String,
    val artistId: String?,
    val year: Int?,
    val cover: Any?,
    val songCount: Int,
)

data class PlaylistItem(val id: String, val name: String, val songCount: Int, val cover: Any?)

data class ArtistPage(val artist: ArtistItem, val albums: List<AlbumItem>, val trackCount: Int)

data class AlbumPage(val album: AlbumItem, val tracks: List<TrackUi>)

data class PlaylistPage(val playlist: PlaylistItem, val owner: String?, val tracks: List<TrackUi>)

data class FavoritesPage(val albums: List<AlbumItem>, val tracks: List<TrackUi>)

/** A page's content, and whether it came from the phone because Aurral couldn't be reached. */
data class Sourced<T>(val value: T, val offline: Boolean)

/**
 * One library over Aurral and the phone: pages load from Aurral and mark what's already downloaded;
 * when Aurral can't be reached, or "On this phone" is on, they're built from the downloaded songs.
 */
object Library {
    var phoneOnly by mutableStateOf(false)

    /** Aurral failed or took over [SLOW_MS] to answer: offer to switch to On phone. */
    var unreachable by mutableStateOf(false)
        private set

    /** Dismissed once, the prompt stays away until Aurral answers again. */
    var promptDismissed by mutableStateOf(false)

    val showOfflinePrompt get() = unreachable && !promptDismissed && !phoneOnly

    private const val SLOW_MS = 5_000L

    /** Runs a call to Aurral, flagging it unreachable when it fails or is slow. */
    suspend fun <T> watched(call: suspend () -> T): T = coroutineScope {
        val slow = launch {
            delay(SLOW_MS)
            unreachable = true
        }
        try {
            val result = try {
                call()
            } catch (e: IOException) {
                // Right after the phone wakes, the first request often fails while the network comes back.
                // One more try a moment later, before deciding Aurral can't be reached.
                if (answered(e)) throw e
                delay(RETRY_MS)
                call()
            }
            unreachable = false
            promptDismissed = false
            result
        } catch (e: IOException) {
            unreachable = !answered(e)
            throw e
        } finally {
            slow.cancel()
        }
    }

    /** Any answer from Aurral, even an error, means it can be reached. */
    private fun answered(e: IOException) = e is org.aurral.android.api.AppApiException ||
        (e is org.aurral.android.api.SubsonicException && e.code != null)

    private const val RETRY_MS = 1_500L

    /** Bumped when the phone gets a network back after Aurral couldn't be reached, so open pages reload. */
    var networkEpoch by mutableIntStateOf(0)
        private set

    /** Called by Android's network callback whenever the phone has a working network again. */
    fun networkBack() {
        if (!unreachable) return
        unreachable = false
        networkEpoch++
    }

    private val app get() = AurralApp.instance
    private val dao get() = app.db.library()

    private suspend fun <T> load(server: suspend (SubsonicClient) -> T, local: suspend (List<TrackEntity>) -> T): Sourced<T> {
        val api = app.api()
        if (!phoneOnly && api != null) {
            try {
                return Sourced(watched { server(api) }, offline = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Fall back to the phone below.
            }
        }
        return Sourced(local(dao.allTracks()), offline = !phoneOnly)
    }

    fun cover(coverArt: String?, size: Int = 300): Any? =
        coverArt?.let { localArtwork(it) ?: app.api()?.coverUrl(it, size) }

    private fun songs(list: List<Song>, synced: Map<String, TrackEntity>): List<TrackUi> {
        val api = app.api()
        return list.map { it.toUi(synced, api) }
    }

    private suspend fun synced() = dao.allTracks().associateBy { it.id }

    private val TrackEntity.artistKey get() = artistId ?: "local:$albumArtist"
    private val TrackEntity.albumKey get() = albumId ?: "local:$albumArtist|$album"

    private fun Album.toItem() = AlbumItem(id, name, artist, artistId, year, cover(coverArt), songCount)

    private fun List<TrackEntity>.localAlbums(): List<AlbumItem> =
        groupBy { it.albumKey }.map { (key, tracks) ->
            val first = tracks.first()
            AlbumItem(key, first.album, first.albumArtist, first.artistKey, first.year, localArtwork(first.coverArt), tracks.size)
        }.sortedBy { it.name.lowercase() }

    private fun List<TrackEntity>.ordered() = sortedWith(compareBy({ it.disc }, { it.track }))

    suspend fun artists() = load(
        { api -> api.artists().map { ArtistItem(it.id, it.name, it.albumCount, cover(it.coverArt)) } },
        { tracks ->
            tracks.groupBy { it.artistKey }.map { (key, list) ->
                ArtistItem(key, list.first().albumArtist, list.distinctBy { it.albumKey }.size, localArtwork(list.first().coverArt))
            }.sortedBy { it.name.lowercase() }
        },
    )

    suspend fun albums(count: Int) = load(
        { api -> api.albums(0, count).map { it.toItem() } },
        { tracks -> tracks.localAlbums() },
    )

    suspend fun playlists() = load(
        { api -> api.playlists().map { PlaylistItem(it.id, it.name, it.songCount, cover(it.coverArt)) } },
        {
            dao.allPlaylists().filter { it.id != SyncWorker.KIND_FAVORITES }.map {
                PlaylistItem(it.id, it.name, dao.playlistTrackList(it.id).size, localArtwork(it.coverArt))
            }
        },
    )

    suspend fun artist(id: String) = load(
        { api ->
            val artist = api.artist(id)
            ArtistPage(
                ArtistItem(artist.id, artist.name, artist.album.size, cover(artist.coverArt, 600)),
                artist.album.map { it.toItem() }.sortedByDescending { it.year ?: 0 },
                artist.album.sumOf { it.songCount },
            )
        },
        { tracks ->
            val mine = tracks.filter { it.artistKey == id }
            val albums = mine.localAlbums().sortedByDescending { it.year ?: 0 }
            ArtistPage(
                ArtistItem(id, mine.firstOrNull()?.albumArtist.orEmpty(), albums.size, albums.firstOrNull()?.cover),
                albums,
                mine.size,
            )
        },
    )

    /** Every song by an artist, for Play and Shuffle on the artist page. */
    suspend fun artistTracks(id: String): List<TrackUi> = load(
        { api ->
            val synced = synced()
            api.artist(id).album.flatMap { songs(api.album(it.id).song, synced) }
        },
        { tracks -> tracks.filter { it.artistKey == id }.sortedWith(compareBy({ it.album }, { it.disc }, { it.track })).map { it.toUi() } },
    ).value

    suspend fun album(id: String) = load(
        { api ->
            val album = api.album(id)
            AlbumPage(album.toItem().copy(cover = cover(album.coverArt, 600)), songs(album.song, synced()))
        },
        { tracks ->
            val mine = tracks.filter { it.albumKey == id }.ordered()
            val first = mine.firstOrNull()
            AlbumPage(
                AlbumItem(id, first?.album.orEmpty(), first?.albumArtist.orEmpty(), first?.artistKey, first?.year, localArtwork(first?.coverArt), mine.size),
                mine.map { it.toUi() },
            )
        },
    )

    suspend fun playlist(id: String) = load(
        { api ->
            val playlist = api.playlist(id)
            PlaylistPage(
                PlaylistItem(playlist.id, playlist.name, playlist.songCount, cover(playlist.coverArt, 600)),
                playlist.owner,
                songs(playlist.entry, synced()),
            )
        },
        {
            val entity = dao.allPlaylists().firstOrNull { it.id == id }
            val tracks = dao.playlistTrackList(id).map { it.toUi() }
            PlaylistPage(PlaylistItem(id, entity?.name.orEmpty(), tracks.size, localArtwork(entity?.coverArt)), null, tracks)
        },
    )

    suspend fun favorites() = load(
        { api ->
            val starred = api.starred()
            FavoritesPage(starred.album.map { it.toItem() }, songs(starred.song, synced()))
        },
        { FavoritesPage(emptyList(), dao.playlistTrackList(SyncWorker.KIND_FAVORITES).map { it.toUi() }) },
    )

    suspend fun shuffleAll(): List<TrackUi> = load(
        { api -> songs(api.randomSongs(), synced()) },
        { tracks -> tracks.shuffled().take(500).map { it.toUi() } },
    ).value

    data class SearchHits(val artists: List<ArtistItem>, val albums: List<AlbumItem>, val tracks: List<TrackUi>)

    suspend fun search(query: String) = load(
        { api ->
            val result = api.search(query)
            SearchHits(
                result.artist.map { ArtistItem(it.id, it.name, it.albumCount, cover(it.coverArt)) },
                result.album.map { it.toItem() },
                songs(result.song, synced()),
            )
        },
        { tracks ->
            val q = query.lowercase()
            val hits = tracks.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() }
            SearchHits(
                hits.filter { q in it.albumArtist.lowercase() }.groupBy { it.artistKey }.map { (key, list) ->
                    ArtistItem(key, list.first().albumArtist, list.distinctBy { it.albumKey }.size, localArtwork(list.first().coverArt))
                },
                hits.filter { q in it.album.lowercase() }.localAlbums(),
                hits.filter { q in it.title.lowercase() }.map { it.toUi() },
            )
        },
    )
}
