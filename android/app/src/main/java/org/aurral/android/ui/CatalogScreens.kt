package org.aurral.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.api.AlbumTrack
import org.aurral.android.api.CatalogItem
import org.aurral.android.api.Online
import org.aurral.android.api.ReleaseGroup
import org.aurral.android.api.ReleaseGroupDetails
import org.aurral.android.sync.PendingSync
import org.aurral.android.sync.WantedSync

private val shelfNames = linkedMapOf(
    "Album" to "Albums",
    "EP" to "EPs",
    "Single" to "Singles",
    "Live" to "Live",
    "Compilation" to "Compilations",
    "Soundtrack" to "Soundtracks",
    "Remix" to "Remixes",
    "Demo" to "Demos",
)

/** Albums, EPs and Singles first, like the web's artist page, then everything else. */
private fun shelves(groups: List<ReleaseGroup>): List<Pair<String, List<ReleaseGroup>>> {
    val byShelf = groups.groupBy { group ->
        val type = group.secondaryTypes.firstOrNull() ?: group.primaryType ?: "Other"
        shelfNames[type] ?: "More"
    }
    val order = shelfNames.values.distinct() + "More"
    return order.mapNotNull { shelf ->
        byShelf[shelf]?.sortedByDescending { it.releaseDate.orEmpty() }?.let { shelf to it }
    }
}

/** A song row that plays its preview, with a button that has Aurral download it. */
@Composable
private fun PreviewRow(track: TrackUi, numbered: Boolean, onPlay: () -> Unit, onDownload: () -> Unit) {
    val playable = track.streamUrl != null
    Row(
        Modifier.fillMaxWidth().clickable(enabled = playable, onClick = onPlay).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (numbered) {
            Text(if (track.number > 0) track.number.toString() else "", Modifier.width(30.dp), fontSize = 14.sp, color = Glass.Subtle)
        } else {
            Cover(track.artwork, 44.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(track.title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playable) Glass.Text else Glass.Muted)
            val detail = if (numbered) track.artist else track.album
            if (detail.isNotBlank()) Text(detail, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Muted)
        }
        Text(formatTime(track.durationSec * 1000L), fontSize = 13.sp, color = Glass.Muted)
        IconButton(onClick = onDownload) { Icon(Icons.Filled.Download, "Download to Aurral", tint = Glass.Sky) }
    }
}

@Composable
private fun ActionButtons(
    primary: String,
    andSync: String,
    enabled: Boolean,
    onPrimary: (sync: Boolean) -> Unit,
    canPreview: Boolean,
    onPreview: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onPrimary(false) },
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(containerColor = Glass.Aqua, contentColor = Glass.Text),
            ) {
                Icon(Icons.Filled.LibraryAdd, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(primary)
            }
            Button(
                onClick = { onPrimary(true) },
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(containerColor = Glass.Selected, contentColor = Glass.Text),
            ) {
                Icon(Icons.Filled.DownloadForOffline, null, Modifier.size(18.dp), tint = Glass.Sky)
                Spacer(Modifier.width(6.dp))
                Text(andSync)
            }
        }
        OutlinedButton(onClick = onPreview, enabled = canPreview) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp), tint = Glass.Text)
            Spacer(Modifier.width(6.dp))
            Text("Preview", color = Glass.Text)
        }
    }
}

/** An artist from the catalogue: popular songs to preview or download, their releases, and similar artists. */
@Composable
fun CatalogArtistScreen(nav: NavHostController, mbid: String, name: String) {
    val player = LocalPlayer.current
    val scope = rememberCoroutineScope()
    val (load, retry) = rememberLoad("catalog-artist", mbid) { Online.artist(mbid, name) }
    Column(Modifier.fillMaxSize()) {
        val title = (load as? Load.Done)?.value?.name?.ifBlank { null } ?: name
        GlassTopBar(title, onBack = { nav.popBackStack() })
        if (Library.phoneOnly) {
            NeedsAurral("This artist")
            return@Column
        }
        OnlineLoaded(nav, load, retry) { artist ->
            val artistName = artist.name.ifBlank { name }
            val previews = remember(artist) {
                artist.topTracks.mapIndexed { index, track ->
                    TrackUi(
                        id = "preview:${track.id.ifBlank { "$mbid:$index" }}",
                        title = track.title,
                        artist = artistName,
                        album = track.album.orEmpty(),
                        number = index + 1,
                        durationSec = ((track.durationMs ?: 0) / 1000).toInt(),
                        artwork = Online.link(track.artworkUrl),
                        localUri = null,
                        streamUrl = Online.link(track.previewUrl),
                    )
                }
            }
            val shelves = remember(artist) { shelves(artist.releaseGroups) }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(Online.artistImage(mbid), 112.dp, shape = CircleShape)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(artistName, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Glass.Text, lineHeight = 32.sp)
                            val labels = artist.labels.take(4).joinToString(", ")
                            if (labels.isNotBlank()) Text(labels, fontSize = 14.sp, color = Glass.Muted)
                        }
                    }
                }
                item {
                    ActionButtons(
                        "Add",
                        "Add & sync",
                        enabled = true,
                        onPrimary = { sync ->
                            scope.launch {
                                val done = if (sync) {
                                    "Added $artistName. Their music syncs to this phone as it downloads."
                                } else {
                                    "Added $artistName and monitoring them. Follow the downloads in Activity."
                                }
                                attempt(done) {
                                    Online.addArtist(mbid, artistName)
                                    if (sync) {
                                        PendingSync.add(
                                            AurralApp.instance,
                                            WantedSync(PendingSync.ARTIST, mbid, artistName, artistName, System.currentTimeMillis(), artistMbid = mbid),
                                        )
                                    }
                                }
                            }
                        },
                        canPreview = player != null && previews.any { it.streamUrl != null },
                        onPreview = { player?.playTracks(previews) },
                    )
                }
                shelves.forEach { (shelf, groups) ->
                    item {
                        Rail(shelf, groups) { group ->
                            Tile(group.title, group.year, Online.link(group.cover), 140.dp, round = false) {
                                nav.openAlbum(group.id, group.title, mbid, artistName)
                            }
                        }
                    }
                }
                if (previews.isNotEmpty()) item { RailHeading("Popular songs") }
                itemsIndexed(previews) { index, track ->
                    val source = artist.topTracks[index]
                    PreviewRow(
                        track,
                        numbered = false,
                        onPlay = { player?.playTracks(previews, index) },
                        onDownload = {
                            scope.launch {
                                downloadFromCatalog(
                                    CatalogItem(
                                        type = "track",
                                        title = track.title,
                                        artistName = artistName,
                                        albumTitle = source.album,
                                        artistMbid = mbid,
                                        albumMbid = source.albumMbid,
                                        trackMbid = source.trackMbid,
                                        durationMs = source.durationMs,
                                    ),
                                )
                            }
                        },
                    )
                }
                item {
                    Rail("Similar artists", artist.similar.filter { !it.id.isNullOrBlank() }) { similar ->
                        Tile(similar.name, null, Online.link(similar.image), 110.dp, round = true) { nav.openArtist(similar.id, similar.name) }
                    }
                }
                if (previews.isEmpty() && shelves.isEmpty()) item { Message("Aurral found nothing more about this artist.") }
            }
        }
    }
}

private data class AlbumData(val info: ReleaseGroupDetails?, val tracks: List<AlbumTrack>)

/** An album from the catalogue: its songs to preview or download, and Request album. */
@Composable
fun CatalogAlbumScreen(nav: NavHostController, mbid: String, artistMbid: String, artistName: String) {
    val player = LocalPlayer.current
    val scope = rememberCoroutineScope()
    val (load, retry) = rememberLoad("catalog-album", mbid) {
        coroutineScope {
            val info = async { optional { Online.releaseGroup(mbid) } }
            val tracks = Online.releaseGroupTracks(mbid)
            AlbumData(info.await(), tracks)
        }
    }
    Column(Modifier.fillMaxSize()) {
        val title = (load as? Load.Done)?.value?.info?.title?.ifBlank { null } ?: "Album"
        GlassTopBar(title, onBack = { nav.popBackStack() })
        if (Library.phoneOnly) {
            NeedsAurral("This album")
            return@Column
        }
        OnlineLoaded(nav, load, retry) { data ->
            val credit = data.info?.credits?.firstOrNull()
            val byMbid = artistMbid.ifBlank { credit?.artist?.id.orEmpty() }
            val byName = artistName.ifBlank { credit?.name ?: credit?.artist?.name.orEmpty() }
            val albumTitle = data.info?.title.orEmpty()
            val cover = Online.link(data.info?.coverUrl ?: "/api/artists/release-group/$mbid/cover/image")
            val previews = remember(data) {
                data.tracks.mapIndexed { index, track ->
                    TrackUi(
                        id = "preview:${track.mbid ?: track.id.ifBlank { "$mbid:$index" }}",
                        title = track.title,
                        artist = byName,
                        album = albumTitle,
                        number = track.trackNumber.takeIf { it > 0 } ?: (index + 1),
                        durationSec = ((track.length ?: 0) / 1000).toInt(),
                        artwork = cover,
                        localUri = null,
                        streamUrl = Online.link(track.previewUrl),
                    )
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp)) {
                        Cover(cover, 180.dp)
                        Spacer(Modifier.height(14.dp))
                        Text(albumTitle, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Glass.Text, lineHeight = 30.sp)
                        if (byName.isNotBlank()) {
                            Text(
                                byName,
                                Modifier.clickable(enabled = byMbid.isNotBlank()) { nav.openArtist(byMbid, byName) },
                                fontSize = 16.sp,
                                color = Glass.Sky,
                            )
                        }
                        val detail = listOfNotNull(data.info?.primaryType, data.info?.releaseDate?.take(4), "${data.tracks.size} songs")
                        Text(detail.joinToString(" · "), fontSize = 14.sp, color = Glass.Muted)
                    }
                }
                item {
                    ActionButtons(
                        "Request",
                        "Request & sync",
                        enabled = byMbid.isNotBlank() && albumTitle.isNotBlank(),
                        onPrimary = { sync ->
                            scope.launch {
                                val done = if (sync) {
                                    "Requested $albumTitle. It syncs to this phone once it's downloaded."
                                } else {
                                    "Requested $albumTitle. Follow it in Activity."
                                }
                                attempt(done) {
                                    Online.requestAlbum(mbid, albumTitle, byMbid, byName)
                                    if (sync) {
                                        PendingSync.add(
                                            AurralApp.instance,
                                            WantedSync(PendingSync.ALBUM, mbid, albumTitle, byName, System.currentTimeMillis(), artistMbid = byMbid),
                                        )
                                    }
                                }
                            }
                        },
                        canPreview = player != null && previews.any { it.streamUrl != null },
                        onPreview = { player?.playTracks(previews) },
                    )
                }
                if (previews.isEmpty()) item { Message("Aurral couldn't list this album's songs.") }
                itemsIndexed(previews) { index, track ->
                    val source = data.tracks[index]
                    PreviewRow(
                        track,
                        numbered = true,
                        onPlay = { player?.playTracks(previews, index) },
                        onDownload = {
                            scope.launch {
                                downloadFromCatalog(
                                    CatalogItem(
                                        type = "track",
                                        title = track.title,
                                        artistName = byName,
                                        albumTitle = albumTitle,
                                        artistMbid = byMbid.ifBlank { null },
                                        albumMbid = mbid,
                                        trackMbid = source.mbid,
                                        durationMs = source.length,
                                    ),
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}
