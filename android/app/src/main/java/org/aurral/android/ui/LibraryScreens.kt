package org.aurral.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aurral.android.api.CatalogSearch
import org.aurral.android.api.Online
import org.aurral.android.sync.SyncWorker

private val tabNames = listOf("Artists", "Albums", "Playlists", "Favorites")

/** The light glass band with the search field, like the top of the web app. */
@Composable
fun TopBand(
    nav: NavHostController,
    onBack: (() -> Unit)? = null,
    search: (@Composable () -> Unit)? = null,
    below: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().background(Glass.bar).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Glass.GlassText) }
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Row(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip4()
                    .background(Glass.field)
                    .border(1.dp, Glass.GlassEdge.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .then(if (search == null) Modifier.clickable { nav.navigate("search") } else Modifier)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, tint = Glass.GlassMuted)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    search?.invoke() ?: Text("Search", color = Glass.GlassMuted, fontSize = 16.sp)
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        below()
        Box(Modifier.fillMaxWidth().height(1.dp).background(Glass.GlassEdge))
    }
}

private fun Modifier.clip4() = clip(RoundedCornerShape(4.dp))

@Composable
private fun TabStrip(selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tabNames.forEach { name ->
            val active = name == selected
            Text(
                name,
                Modifier
                    .clip4()
                    .then(
                        if (active) {
                            Modifier.background(Color(0xE6F4F8FC)).border(1.dp, Glass.GlassEdge.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelect(name) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                color = Glass.GlassText,
                fontSize = 15.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

/** "Can't reach Aurral" note shown above pages built from the phone. */
@Composable
private fun OfflineNote(offline: Boolean) {
    if (!offline) return
    Row(
        Modifier.fillMaxWidth().background(Glass.Selected).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CloudOff, null, Modifier.size(18.dp), tint = Glass.Sky)
        Spacer(Modifier.width(8.dp))
        Text("Can't reach Aurral. Showing music on this phone.", fontSize = 13.sp, color = Glass.Sky)
    }
}

@Composable
private fun <T> Loaded(load: Load<Sourced<T>>, retry: () -> Unit, content: @Composable (T, Boolean) -> Unit) {
    when (load) {
        Load.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Glass.Aqua)
        }
        is Load.Failed -> Message(load.message, "Try again", retry)
        is Load.Done -> content(load.value.value, load.value.offline)
    }
}

/** "Artists 7" with the shuffle-all button and the On this phone switch, like the web's collection header. */
@Composable
private fun CollectionHeader(title: String, count: Int?) {
    val player = LocalPlayer.current
    val scope = rememberCoroutineScope()
    var switchWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    Column {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayCircle(44.dp, enabled = player != null, light = true) {
            scope.launch { runCatching { Library.shuffleAll() }.getOrNull()?.let { player?.playTracks(it, shuffle = true) } }
        }
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Text(count.toString(), fontSize = 15.sp, color = Glass.Muted, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.weight(1f))
        val on = Library.phoneOnly
        Row(
            Modifier
                .clip4()
                .background(if (on) Glass.Selected else Color.Transparent)
                .border(1.dp, if (on) Glass.Aqua else Glass.Line, RoundedCornerShape(4.dp))
                .clickable { Library.phoneOnly = !on }
                .onSizeChanged { switchWidth = it.width }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.PhoneAndroid, null, Modifier.size(16.dp), tint = if (on) Glass.Aqua else Glass.Muted)
            Spacer(Modifier.width(4.dp))
            Text("On phone", fontSize = 13.sp, color = if (on) Glass.Aqua else Glass.Muted)
        }
    }
    OfflinePrompt(Library.showOfflinePrompt, 8.dp + with(density) { (switchWidth / 2).toDp() }, Modifier.padding(bottom = 8.dp))
    }
}

@Composable
fun LibraryHome(nav: NavHostController) {
    var tab by rememberSaveable { mutableStateOf(tabNames.first()) }
    Column(Modifier.fillMaxSize()) {
        TopBand(nav, below = { TabStrip(tab) { tab = it } })
        when (tab) {
            "Artists" -> ArtistsTab(nav)
            "Albums" -> AlbumsTab(nav)
            "Favorites" -> FavoritesScreen(nav, band = false)
            else -> PlaylistsTab(nav)
        }
    }
}

private fun LazyGridScope.fullWidth(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

private val gridPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)

@Composable
private fun ArtistsTab(nav: NavHostController) {
    val (load, retry) = rememberLoad("artists", Library.phoneOnly) { Library.artists() }
    LazyVerticalGrid(GridCells.Fixed(2), contentPadding = gridPadding, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        fullWidth { CollectionHeader("Artists", (load as? Load.Done)?.value?.value?.size) }
        when (load) {
            is Load.Done -> {
                fullWidth { OfflineNote(load.value.offline) }
                if (load.value.value.isEmpty()) fullWidth { EmptyNote(nav) }
                items(load.value.value, key = { it.id }) { ArtistCard(it) { nav.open("artist", it.id) } }
            }
            else -> fullWidth { Loaded(load, retry) { _, _ -> } }
        }
    }
}

@Composable
private fun AlbumsTab(nav: NavHostController) {
    var pages by rememberSaveable { mutableIntStateOf(1) }
    val (load, retry) = rememberLoad("albums", pages, Library.phoneOnly) { Library.albums(pages * PAGE) }
    LazyVerticalGrid(GridCells.Fixed(2), contentPadding = gridPadding, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        fullWidth { CollectionHeader("Albums", null) }
        when (load) {
            is Load.Done -> {
                val albums = load.value.value
                fullWidth { OfflineNote(load.value.offline) }
                if (albums.isEmpty()) fullWidth { EmptyNote(nav) }
                items(albums, key = { it.id }) { AlbumCard(it, showArtist = true) { nav.open("album", it.id) } }
                if (!load.value.offline && !Library.phoneOnly && albums.size == pages * PAGE) {
                    fullWidth {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            OutlinedButton(onClick = { pages++ }) { Text("Show more", color = Glass.Text) }
                        }
                    }
                }
            }
            else -> fullWidth { Loaded(load, retry) { _, _ -> } }
        }
    }
}

private const val PAGE = 120

@Composable
private fun PlaylistsTab(nav: NavHostController) {
    val (load, retry) = rememberLoad("playlists", Library.phoneOnly) { Library.playlists() }
    LazyColumn(Modifier.fillMaxSize()) {
        item { CollectionHeader("Playlists", (load as? Load.Done)?.value?.value?.size) }
        when (load) {
            is Load.Done -> {
                item { OfflineNote(load.value.offline) }
                if (load.value.value.isEmpty()) item { Message("No playlists yet.") }
                items(load.value.value, key = { it.id }) { playlist ->
                    ListRow(playlist.name, "${playlist.songCount} tracks", playlist.cover, onClick = { nav.open("playlist", playlist.id) })
                }
            }
            else -> item { Loaded(load, retry) { _, _ -> } }
        }
    }
}

@Composable
private fun EmptyNote(nav: NavHostController) {
    if (Library.phoneOnly) {
        Message("Nothing on this phone yet. Tap Sync on an artist, album or playlist, or just play something.", "Show everything") {
            Library.phoneOnly = false
        }
    } else {
        Message("Nothing here yet.")
    }
}

@Composable
private fun ArtistCard(artist: ArtistItem, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Artwork(artist.cover, Modifier.fillMaxWidth(), shape = CircleShape)
        Spacer(Modifier.height(8.dp))
        Text(artist.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Text)
        Text("${artist.albumCount} albums", fontSize = 13.sp, color = Glass.Muted)
    }
}

@Composable
private fun AlbumCard(album: AlbumItem, showArtist: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Artwork(album.cover, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text(album.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Text)
        val detail = if (showArtist) album.artist else album.year?.toString().orEmpty()
        Text(detail, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Muted)
    }
}

@Composable
fun ArtistScreen(nav: NavHostController, id: String) {
    val (load, retry) = rememberLoad(id, Library.phoneOnly) { Library.artist(id) }
    val player = LocalPlayer.current
    val scope = rememberCoroutineScope()
    fun play(shuffle: Boolean) = scope.launch {
        runCatching { Library.artistTracks(id) }.getOrNull()?.let { player?.playTracks(it, shuffle = shuffle) }
    }
    Column(Modifier.fillMaxSize()) {
        TopBand(nav, onBack = { nav.popBackStack() })
        if (load !is Load.Done) {
            Loaded(load, retry) { _, _ -> }
            return@Column
        }
        val page = load.value.value
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = gridPadding, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            fullWidth { OfflineNote(load.value.offline) }
            fullWidth {
                Column(Modifier.padding(top = 20.dp)) {
                    Cover(page.artist.cover, 120.dp, shape = CircleShape)
                    Spacer(Modifier.height(16.dp))
                    Text(page.artist.name, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Glass.Text, lineHeight = 36.sp)
                    Text("${page.albums.size} albums · ${page.trackCount} tracks", fontSize = 14.sp, color = Glass.Muted)
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { play(true) }, enabled = player != null) {
                            Icon(Icons.Filled.Shuffle, "Shuffle", tint = Glass.Text)
                        }
                        Spacer(Modifier.width(4.dp))
                        if (!page.artist.id.startsWith("local:")) {
                            SyncButton(SyncWorker.KIND_ARTIST, page.artist.id, page.artist.name, null)
                        }
                        Spacer(Modifier.weight(1f))
                        PlayCircle(56.dp, enabled = player != null) { play(false) }
                    }
                    Spacer(Modifier.height(20.dp))
                    Text("Albums", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
                }
            }
            items(page.albums, key = { it.id }) { AlbumCard(it, showArtist = false) { nav.open("album", it.id) } }
        }
    }
}

@Composable
fun AlbumScreen(nav: NavHostController, id: String) {
    val (load, retry) = rememberLoad(id, Library.phoneOnly) { Library.album(id) }
    val synced = rememberSynced()
    val player = LocalPlayer.current
    Column(Modifier.fillMaxSize()) {
        TopBand(nav, onBack = { nav.popBackStack() })
        if (load !is Load.Done) {
            Loaded(load, retry) { _, _ -> }
            return@Column
        }
        val page = load.value.value
        val tracks = remember(page, synced) { page.tracks.withSynced(synced) }
        val minutes = tracks.sumOf { it.durationSec } / 60
        LazyColumn(Modifier.fillMaxSize()) {
            item { OfflineNote(load.value.offline) }
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Artwork(page.album.cover, Modifier.fillMaxWidth(0.72f))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(page.album.name, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Glass.Text, lineHeight = 32.sp)
                    Text(
                        page.album.artist,
                        Modifier.clickable(enabled = page.album.artistId != null) { page.album.artistId?.let { nav.open("artist", it) } },
                        fontSize = 15.sp,
                        color = Glass.Muted,
                    )
                    Text(
                        listOfNotNull(page.album.year?.toString(), "${tracks.size} tracks", if (minutes > 0) "$minutes min" else null)
                            .joinToString(" · "),
                        fontSize = 14.sp,
                        color = Glass.Muted,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PlayPill(enabled = player != null && tracks.isNotEmpty()) { player?.playTracks(tracks) }
                        IconButton(onClick = { player?.playTracks(tracks, shuffle = true) }, enabled = player != null) {
                            Icon(Icons.Filled.Shuffle, "Shuffle", tint = Glass.Text)
                        }
                        if (!page.album.id.startsWith("local:")) {
                            SyncButton(SyncWorker.KIND_ALBUM, page.album.id, "${page.album.artist} - ${page.album.name}", tracks.map { it.id })
                        }
                    }
                }
            }
            itemsIndexed(tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
                TrackRow(track, showArtwork = false, showArtist = track.artist != page.album.artist) { player?.playTracks(tracks, index) }
            }
        }
    }
}

/** The white "Play" pill from the web's album page. */
@Composable
private fun PlayPill(enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) Glass.Text else Glass.Subtle)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp), tint = Glass.Night)
        Spacer(Modifier.width(6.dp))
        Text("Play", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Glass.Night)
    }
}

@Composable
fun PlaylistScreen(nav: NavHostController, id: String) {
    val (load, retry) = rememberLoad(id, Library.phoneOnly) { Library.playlist(id) }
    val synced = rememberSynced()
    val player = LocalPlayer.current
    Column(Modifier.fillMaxSize()) {
        TopBand(nav, onBack = { nav.popBackStack() })
        if (load !is Load.Done) {
            Loaded(load, retry) { _, _ -> }
            return@Column
        }
        val page = load.value.value
        val tracks = remember(page, synced) { page.tracks.withSynced(synced) }
        LazyColumn(Modifier.fillMaxSize()) {
            item { OfflineNote(load.value.offline) }
            item {
                DetailHeader(page.playlist.name, page.owner, page.playlist.cover, tracks) {
                    SyncButton(SyncWorker.KIND_PLAYLIST, page.playlist.id, page.playlist.name, tracks.map { it.id })
                }
            }
            itemsIndexed(tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
                TrackRow(track, showArtwork = true, showArtist = true) { player?.playTracks(tracks, index) }
            }
        }
    }
}

@Composable
fun FavoritesScreen(nav: NavHostController, band: Boolean = true) {
    val (load, retry) = rememberLoad("favorites", Library.phoneOnly) { Library.favorites() }
    val synced = rememberSynced()
    val player = LocalPlayer.current
    Column(Modifier.fillMaxSize()) {
        if (band) TopBand(nav)
        if (load !is Load.Done) {
            Loaded(load, retry) { _, _ -> }
            return@Column
        }
        val page = load.value.value
        val tracks = remember(page, synced) { page.tracks.withSynced(synced) }
        LazyColumn(Modifier.fillMaxSize()) {
            item { OfflineNote(load.value.offline) }
            item {
                DetailHeader("Favorites", "Your favorite tracks, plus your favorite albums when synced", null, tracks) {
                    SyncButton(SyncWorker.KIND_FAVORITES, SyncWorker.KIND_FAVORITES, "Favorites", tracks.map { it.id })
                }
            }
            if (page.albums.isNotEmpty()) {
                item { SectionTitle("Albums") }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(page.albums, key = { it.id }) { album ->
                            Box(Modifier.width(150.dp)) { AlbumCard(album, showArtist = true) { nav.open("album", album.id) } }
                        }
                    }
                }
                item { SectionTitle("Tracks") }
            }
            if (tracks.isEmpty()) item { Message("No favorite tracks yet.") }
            itemsIndexed(tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
                TrackRow(track, showArtwork = true, showArtist = true) { player?.playTracks(tracks, index) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
}

/** Artwork, title and the play, shuffle and sync buttons at the top of a playlist or Favorites. */
@Composable
private fun DetailHeader(title: String, subtitle: String?, artwork: Any?, tracks: List<TrackUi>, sync: @Composable () -> Unit) {
    val player = LocalPlayer.current
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cover(artwork, 116.dp, shape = RoundedCornerShape(6.dp))
            Column(Modifier.padding(start = 16.dp)) {
                Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Glass.Text, maxLines = 3, lineHeight = 30.sp)
                if (!subtitle.isNullOrBlank()) Text(subtitle, fontSize = 14.sp, color = Glass.Muted)
                Text("${tracks.size} tracks", fontSize = 14.sp, color = Glass.Muted)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlayPill(enabled = player != null && tracks.isNotEmpty()) { player?.playTracks(tracks) }
            IconButton(onClick = { player?.playTracks(tracks, shuffle = true) }, enabled = player != null && tracks.isNotEmpty()) {
                Icon(Icons.Filled.Shuffle, "Shuffle", tint = Glass.Text)
            }
            sync()
        }
    }
}

@Composable
fun SearchScreen(nav: NavHostController, initial: String = "") {
    var query by rememberSaveable { mutableStateOf(initial) }
    val picks = remember { Picks() }
    val scope = rememberCoroutineScope()
    var debounced by remember { mutableStateOf(query.trim()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (initial.isEmpty()) runCatching { focus.requestFocus() } }
    LaunchedEffect(query) {
        delay(350)
        debounced = query.trim()
    }
    val synced = rememberSynced()
    val player = LocalPlayer.current
    Column(Modifier.fillMaxSize()) {
        TopBand(nav, onBack = { nav.popBackStack() }, search = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    query,
                    { query = it },
                    Modifier.weight(1f).focusRequester(focus),
                    singleLine = true,
                    textStyle = TextStyle(color = Glass.GlassText, fontSize = 16.sp),
                    cursorBrush = SolidColor(Glass.GlassText),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("Search", color = Glass.GlassMuted, fontSize = 16.sp)
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    Icon(Icons.Filled.Close, "Clear", Modifier.size(20.dp).clickable { query = "" }, tint = Glass.GlassMuted)
                }
            }
        })
        if (debounced.isEmpty()) {
            Text(
                "Search artists, albums and songs.",
                Modifier.fillMaxWidth().padding(32.dp),
                color = Glass.Muted,
                textAlign = TextAlign.Center,
            )
            return@Column
        }
        val (load, retry) = rememberLoad(debounced, Library.phoneOnly) { Library.search(debounced) }
        if (load !is Load.Done) {
            Loaded(load, retry) { _, _ -> }
            return@Column
        }
        val hits = load.value.value
        val tracks = remember(hits, synced) { hits.tracks.withSynced(synced) }
        val online = !load.value.offline && !Library.phoneOnly
        val (catalog, _) = rememberLoad("catalog", debounced, online) {
            if (online) Online.search(debounced) else CatalogSearch()
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item { OfflineNote(load.value.offline) }
            if (hits.artists.isEmpty() && hits.albums.isEmpty() && tracks.isEmpty()) item { Message("Nothing in your Library matches.") }
            if (hits.artists.isNotEmpty()) item { SectionTitle("Artists") }
            items(hits.artists, key = { "artist:" + it.id }) { artist ->
                Row(
                    Modifier.fillMaxWidth().clickable { nav.open("artist", artist.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(artist.cover, 52.dp, shape = CircleShape)
                    Spacer(Modifier.width(12.dp))
                    Text(artist.name, fontSize = 16.sp, color = Glass.Text)
                }
            }
            if (hits.albums.isNotEmpty()) item { SectionTitle("Albums") }
            items(hits.albums, key = { "album:" + it.id }) { album ->
                ListRow(album.name, listOfNotNull(album.artist, album.year?.toString()).joinToString(" · "), album.cover, onClick = {
                    nav.open("album", album.id)
                })
            }
            if (tracks.isNotEmpty()) item { SectionTitle("Songs") }
            itemsIndexed(tracks, key = { _, track -> "song:" + track.id }) { index, track ->
                TrackRow(track, showArtwork = true, showArtist = true) { player?.playTracks(tracks, index) }
            }
            if (online) catalogResults(catalog, picks) { scope.launch { downloadFromCatalog(it) } }
        }
    }
    PickDialogs(picks, nav)
}
