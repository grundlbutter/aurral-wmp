package org.aurral.android.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.api.ActivityItem
import org.aurral.android.api.CatalogItem
import org.aurral.android.api.CatalogSearch
import org.aurral.android.api.DiscoverFeed
import org.aurral.android.api.DiscoveryArtist
import org.aurral.android.api.HubFriends
import org.aurral.android.api.Online
import org.aurral.android.api.Person
import org.aurral.android.api.Played
import org.aurral.android.api.RecentArtist
import org.aurral.android.api.RecentRelease
import org.aurral.android.api.TopPlays
import org.aurral.android.api.Trending

private fun toast(text: String) = Toast.makeText(AurralApp.instance, text, Toast.LENGTH_LONG).show()

/** Runs [action] against Aurral and says how it went. */
private suspend fun attempt(done: String, action: suspend () -> Unit) {
    try {
        action()
        toast(done)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        toast(e.message ?: "Something went wrong")
    }
}

private suspend fun <T> optional(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

fun NavHostController.searchFor(query: String) = navigate("search?q=${Uri.encode(query)}")

/** Shown instead of a page that needs Aurral while On phone is on. */
@Composable
private fun NeedsAurral(what: String) {
    Message("$what needs Aurral. You're using music on this phone.", "Turn off On phone") { Library.phoneOnly = false }
}

/** A failed load: offers On phone when Aurral can't be reached, otherwise another try. */
@Composable
private fun LoadFailed(nav: NavHostController, message: String, retry: () -> Unit) {
    if (Library.unreachable) {
        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.CloudOff, null, Modifier.size(36.dp), tint = Glass.Sky)
            Spacer(Modifier.height(12.dp))
            Text("Are you offline?", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
            Spacer(Modifier.height(4.dp))
            Text("Aurral isn't answering. Would you like to switch to On phone?", color = Glass.Muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Row {
                TextButton(onClick = retry) { Text("Try again", color = Glass.Muted) }
                TextButton(onClick = {
                    Library.phoneOnly = true
                    nav.navigate("library") {
                        popUpTo(nav.graph.startDestinationId)
                        launchSingleTop = true
                    }
                }) { Text("Switch to On phone", color = Glass.Sky) }
            }
        }
    } else {
        Message(message, "Try again", retry)
    }
}

@Composable
private fun <T> OnlineLoaded(nav: NavHostController, load: Load<T>, retry: () -> Unit, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> Spinner()
        is Load.Failed -> LoadFailed(nav, load.message, retry)
        is Load.Done -> content(load.value)
    }
}

@Composable
private fun Spinner() {
    Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Glass.Aqua) }
}

@Composable
fun RailHeading(text: String) {
    Text(
        text,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
        fontSize = 19.sp,
        fontWeight = FontWeight.Bold,
        color = Glass.Text,
    )
}

@Composable
private fun PageTitle(text: String) {
    Text(text, Modifier.padding(start = 16.dp, top = 16.dp), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
}

@Composable
private fun Tile(title: String, subtitle: String?, image: Any?, size: Dp, round: Boolean, onClick: () -> Unit) {
    Column(Modifier.width(size).clickable(onClick = onClick)) {
        Cover(image, size, shape = if (round) CircleShape else RoundedCornerShape(6.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = Glass.Text,
            textAlign = if (round) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Glass.Muted,
                textAlign = if (round) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun <T> Rail(title: String, items: List<T>, tile: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    RailHeading(title)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(items) { tile(it) }
    }
}

/** An artist or album picked from Discover or search, offered for the Library. */
data class ArtistPick(val name: String, val mbid: String?, val image: String?, val detail: String?)

data class AlbumPick(val title: String, val artist: String, val albumMbid: String?, val artistMbid: String?, val cover: String?, val detail: String?)

class Picks {
    var artist by mutableStateOf<ArtistPick?>(null)
    var album by mutableStateOf<AlbumPick?>(null)
}

@Composable
fun PickDialogs(picks: Picks, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    picks.artist?.let { artist ->
        AlertDialog(
            onDismissRequest = { picks.artist = null },
            containerColor = Glass.Panel,
            icon = { Cover(artist.image, 96.dp, shape = CircleShape) },
            title = { Text(artist.name, color = Glass.Text, textAlign = TextAlign.Center) },
            text = { if (!artist.detail.isNullOrBlank()) Text(artist.detail, color = Glass.Muted) },
            confirmButton = {
                if (artist.mbid != null) {
                    TextButton(onClick = {
                        picks.artist = null
                        scope.launch {
                            attempt("Added ${artist.name}. Follow the downloads in Activity.") { Online.addArtist(artist.mbid, artist.name) }
                        }
                    }) { Text("Add to Library", color = Glass.Sky) }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    picks.artist = null
                    nav.searchFor(artist.name)
                }) { Text("Search", color = Glass.Muted) }
            },
        )
    }
    picks.album?.let { album ->
        AlertDialog(
            onDismissRequest = { picks.album = null },
            containerColor = Glass.Panel,
            icon = { Cover(album.cover, 120.dp) },
            title = { Text(album.title, color = Glass.Text, textAlign = TextAlign.Center) },
            text = { Text(listOfNotNull(album.artist, album.detail).joinToString(" · "), color = Glass.Muted) },
            confirmButton = {
                if (album.albumMbid != null && album.artistMbid != null) {
                    TextButton(onClick = {
                        picks.album = null
                        scope.launch {
                            attempt("Requested ${album.title}. Follow it in Activity.") {
                                Online.requestAlbum(album.albumMbid, album.title, album.artistMbid, album.artist)
                            }
                        }
                    }) { Text("Request album", color = Glass.Sky) }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    picks.album = null
                    nav.searchFor(album.title)
                }) { Text("Search", color = Glass.Muted) }
            },
        )
    }
}

private fun DiscoveryArtist.pick() = ArtistPick(
    name,
    id,
    Online.link(image),
    listOfNotNull(sourceArtist?.let { "Because you listen to $it" }, tags.take(4).joinToString(", ").ifBlank { null })
        .joinToString("\n"),
)

private fun RecentRelease.pick() = AlbumPick(name, artistName, mbid, artistMbid, Online.link(coverUrl), releaseDate)

private data class DiscoverData(
    val feed: DiscoverFeed,
    val trending: Trending?,
    val recent: List<RecentArtist>,
    val releases: List<RecentRelease>,
)

@Composable
fun DiscoverScreen(nav: NavHostController) {
    val picks = remember { Picks() }
    Column(Modifier.fillMaxSize()) {
        TopBand(nav)
        if (Library.phoneOnly) {
            NeedsAurral("Discover")
            return@Column
        }
        val (load, retry) = rememberLoad("discover") {
            coroutineScope {
                val feed = async { Online.discover() }
                val trending = async { optional { Online.trending() } }
                val recent = async { optional { Online.recentlyAdded() } }
                val releases = async { optional { Online.recentReleases() } }
                DiscoverData(feed.await(), trending.await(), recent.await().orEmpty(), releases.await().orEmpty())
            }
        }
        OnlineLoaded(nav, load, retry) { data ->
            val recommended = data.feed.recommendations.ifEmpty { data.feed.globalTop }
            val first = recommended.take(12)
            val rest = recommended.drop(12)
            val genres = data.feed.topGenres.mapNotNull { genre ->
                val matches = rest.filter { artist -> artist.tags.any { it.equals(genre, ignoreCase = true) } }
                if (matches.size >= 4) genre to matches.take(12) else null
            }.take(12)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item { PageTitle("Discover") }
                if (data.feed.isEnriching) {
                    item { Text("Aurral is still building your recommendations.", Modifier.padding(horizontal = 16.dp), color = Glass.Muted, fontSize = 13.sp) }
                }
                item {
                    Rail("Recommended for you", first) { artist ->
                        Tile(artist.name, artist.tags.firstOrNull(), Online.link(artist.image), 120.dp, round = true) { picks.artist = artist.pick() }
                    }
                }
                item {
                    Rail("Recently added", data.recent) { artist ->
                        Tile(artist.artistName, null, Online.link(artist.coverUrl), 120.dp, round = true) { nav.searchFor(artist.artistName) }
                    }
                }
                item {
                    Rail("New releases", data.releases) { release ->
                        Tile(release.name, release.artistName, Online.link(release.coverUrl), 140.dp, round = false) { picks.album = release.pick() }
                    }
                }
                item {
                    Rail("Trending artists", data.trending?.artists.orEmpty()) { artist ->
                        Tile(artist.name, null, Online.link(artist.imageUrl), 120.dp, round = true) {
                            picks.artist = ArtistPick(artist.name, artist.mbid, Online.link(artist.imageUrl), null)
                        }
                    }
                }
                genres.forEach { (genre, artists) ->
                    item {
                        Rail("Because you like $genre", artists) { artist ->
                            Tile(artist.name, null, Online.link(artist.image), 120.dp, round = true) { picks.artist = artist.pick() }
                        }
                    }
                }
                if (recommended.isEmpty() && data.recent.isEmpty() && data.releases.isEmpty()) {
                    item { Message("Nothing to discover yet. Aurral recommends music from what you listen to.") }
                }
            }
        }
    }
    PickDialogs(picks, nav)
}

/** Catalogue results under the Library's in search: artists, albums and songs Aurral can get. */
fun LazyListScope.catalogResults(load: Load<CatalogSearch>, picks: Picks, onDownload: (CatalogItem) -> Unit) {
    when (load) {
        Load.Loading -> item { Spinner() }
        is Load.Failed -> item { Message(load.message) }
        is Load.Done -> {
            val found = load.value
            if (found.status == "unavailable") {
                item { Message("The catalogue isn't available right now.") }
                return
            }
            val artists = found.artists.filter { !it.inLibrary }
            val albums = found.albums.filter { !it.inLibrary }
            val tracks = found.tracks.filter { !it.inLibrary }
            if (artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()) return
            item { RailHeading("Get more music") }
            items(artists) { artist ->
                ListRow(artist.label, artist.disambiguation ?: "Artist", Online.link(artist.image), onClick = {
                    picks.artist = ArtistPick(artist.label, artist.id, Online.link(artist.image), artist.disambiguation)
                })
            }
            items(albums) { album ->
                val detail = listOfNotNull(album.primaryType, album.releaseDate?.take(4)).joinToString(" · ")
                ListRow(album.label, listOfNotNull(album.artistName, detail.ifBlank { null }).joinToString(" · "), Online.link(album.coverUrl), onClick = {
                    picks.album = AlbumPick(album.label, album.artistName.orEmpty(), album.id, album.artistMbid, Online.link(album.coverUrl), detail.ifBlank { null })
                })
            }
            items(tracks) { track ->
                ListRow(
                    track.label,
                    listOfNotNull(track.artistName, track.albumTitle).joinToString(" · "),
                    Online.link(track.coverUrl),
                    onClick = { onDownload(track) },
                    trailing = {
                        IconButton(onClick = { onDownload(track) }) { Icon(Icons.Filled.Download, "Download", tint = Glass.Sky) }
                    },
                )
            }
        }
    }
}

/** Asks Aurral to download one song from the catalogue. */
suspend fun downloadFromCatalog(track: CatalogItem) {
    try {
        val owned = Online.downloadTrack(track)
        toast(if (owned) "${track.label} is already in your Library." else "Downloading ${track.label}. Follow it in Activity.")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        toast(e.message ?: "Couldn't download that")
    }
}

@Composable
private fun Toggle(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            val active = option == selected
            Text(
                option,
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (active) Glass.Selected else Color.Transparent)
                    .border(1.dp, if (active) Glass.Aqua else Glass.Line, RoundedCornerShape(4.dp))
                    .clickable { onSelect(option) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                color = if (active) Glass.Text else Glass.Muted,
                fontSize = 14.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
fun ActivityScreen(nav: NavHostController) {
    var view by rememberSaveable { mutableStateOf("Queue") }
    val history = view == "History"
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        GlassTopBar("Activity")
        if (Library.phoneOnly) {
            NeedsAurral("Activity")
            return@Column
        }
        Toggle(listOf("Queue", "History"), view) { view = it }
        val (load, reload) = rememberLoad("activity", history) { Online.activity(history) }
        LaunchedEffect(history, load is Load.Done) {
            while (!history && load is Load.Done) {
                delay(5_000)
                reload()
            }
        }
        OnlineLoaded(nav, load, reload) { page ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (page.paused && !history) item { Text("The download queue is paused.", Modifier.padding(horizontal = 16.dp), color = Glass.Sky, fontSize = 13.sp) }
                if (page.items.isEmpty()) {
                    item { Message(if (history) "Nothing downloaded yet." else "Nothing in the queue. Request music from Search or Discover.") }
                }
                items(page.items) { entry ->
                    ActivityRow(
                        entry,
                        onCancel = { job -> scope.launch { attempt("Cancelled") { Online.cancel(job) }; reload() } },
                        onRetry = { job -> scope.launch { attempt("Trying again") { Online.retry(job) }; reload() } },
                    )
                }
            }
        }
    }
}

private fun statusColor(status: String) = when (status) {
    "failed", "cancelled", "blocked" -> Color(0xFFE59A9A)
    "completed", "available" -> Glass.Aqua
    else -> Glass.Sky
}

@Composable
private fun ActivityRow(entry: ActivityItem, onCancel: (String) -> Unit, onRetry: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cover(Online.link(entry.coverPath), 52.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(entry.title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Text)
                val detail = listOfNotNull(entry.subtitle ?: entry.artistName, entry.progressLabel, entry.requestedBy?.username?.let { "by $it" })
                if (detail.isNotEmpty()) {
                    Text(detail.joinToString(" · "), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Muted)
                }
                Text(entry.statusLabel ?: entry.status.replaceFirstChar { it.uppercase() }, fontSize = 12.sp, color = statusColor(entry.status))
            }
            val job = entry.jobId
            if (job != null && entry.status == "failed") {
                IconButton(onClick = { onRetry(job) }) { Icon(Icons.Filled.Refresh, "Retry", tint = Glass.Sky) }
            }
            if (job != null && entry.inQueue) {
                IconButton(onClick = { onCancel(job) }) { Icon(Icons.Filled.Close, "Cancel", tint = Glass.Muted) }
            }
        }
        entry.children.forEach { child ->
            Row(Modifier.fillMaxWidth().padding(start = 64.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(child.trackOrTitle(), Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Muted)
                Text(child.statusLabel ?: child.status, fontSize = 12.sp, color = statusColor(child.status))
            }
        }
    }
}

private fun ActivityItem.trackOrTitle() = title.ifBlank { albumName.orEmpty() }

/** Friends from aurral.org, kept from the list so their page can show what the list already sent. */
private val hubFriends = mutableMapOf<String, Person>()

private data class FriendsData(val local: List<Person>, val sharing: Boolean, val hub: HubFriends?)

@Composable
fun FriendsScreen(nav: NavHostController) {
    Column(Modifier.fillMaxSize()) {
        GlassTopBar("Friends")
        if (Library.phoneOnly) {
            NeedsAurral("Friends")
            return@Column
        }
        val (load, retry) = rememberLoad("friends") {
            coroutineScope {
                val hub = async { optional { Online.hubFriends() } }
                val local = Online.people()
                FriendsData(local.people, local.sharing, hub.await())
            }
        }
        OnlineLoaded(nav, load, retry) { data ->
            val linked = data.hub?.takeIf { it.state == "linked" }
            linked?.friends?.forEach { friend -> friend.handle?.let { hubFriends[it] = friend } }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (!data.sharing) {
                    item { Text("Sharing what you play is off, so others don't see you here.", Modifier.padding(16.dp), color = Glass.Muted, fontSize = 13.sp) }
                }
                if (data.local.isNotEmpty()) {
                    item { RailHeading("On this server") }
                    items(data.local) { person ->
                        PersonRow(person) { person.username?.let { nav.navigate("person/${Uri.encode(it)}") } }
                    }
                }
                if (linked != null) {
                    item { RailHeading("Friends") }
                    if (linked.incoming.isNotEmpty()) {
                        item { Text("${linked.incoming.size} friend request(s) waiting in the web app.", Modifier.padding(horizontal = 16.dp), color = Glass.Sky, fontSize = 13.sp) }
                    }
                    if (linked.friends.isEmpty()) item { Message("No friends yet. Add them from the web app.") }
                    items(linked.friends) { friend ->
                        PersonRow(friend) { friend.handle?.let { nav.navigate("friend/${Uri.encode(it)}") } }
                    }
                }
                if (data.local.isEmpty() && linked == null) {
                    item { Message("No one else is listening on this server yet.") }
                }
            }
        }
    }
}

private fun ago(at: Long?): String? {
    if (at == null || at <= 0) return null
    val millis = if (at < 100_000_000_000L) at * 1000 else at
    val minutes = (System.currentTimeMillis() - millis) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 60 * 24 -> "${minutes / 60}h ago"
        else -> "${minutes / (60 * 24)}d ago"
    }
}

private fun Played.line() = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun PersonRow(person: Person, onClick: () -> Unit) {
    val now = person.nowPlaying
    val last = person.lastPlayed
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(Online.link((now ?: last)?.artworkUrl), 52.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(person.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, color = Glass.Text)
            when {
                now != null -> Text("Listening to ${now.line()}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Glass.Sky)
                last != null && last.title.isNotBlank() -> Text(
                    listOfNotNull(last.line(), ago(last.at)).joinToString(" · "),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Glass.Muted,
                )
            }
        }
    }
}

@Composable
fun PersonScreen(nav: NavHostController, username: String) {
    val (load, retry) = rememberLoad("person", username) { Online.person(username).topPlays ?: TopPlays() }
    Column(Modifier.fillMaxSize()) {
        GlassTopBar(username, onBack = { nav.popBackStack() })
        OnlineLoaded(nav, load, retry) { plays -> TopPlaysList(nav, null, plays) }
    }
}

@Composable
fun FriendScreen(nav: NavHostController, handle: String) {
    val friend = hubFriends[handle]
    Column(Modifier.fillMaxSize()) {
        GlassTopBar("@$handle", onBack = { nav.popBackStack() })
        if (friend == null) {
            Message("Open this friend from the Friends list.")
            return@Column
        }
        TopPlaysList(nav, friend.nowPlaying, friend.topPlays ?: TopPlays())
    }
}

@Composable
private fun TopPlaysList(nav: NavHostController, now: Played?, plays: TopPlays) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (now != null) {
            item { RailHeading("Listening now") }
            item { ListRow(now.title, now.artist, Online.link(now.artworkUrl), onClick = { nav.searchFor("${now.title} ${now.artist}") }) }
        }
        plays.stats?.let { stats ->
            item {
                Text(
                    "${stats.plays} plays · ${stats.minutes.toInt()} minutes · ${stats.artists} artists",
                    Modifier.padding(start = 16.dp, top = 16.dp),
                    color = Glass.Muted,
                    fontSize = 14.sp,
                )
            }
        }
        item {
            Rail("Top artists", plays.artists) { artist ->
                Tile(artist.name, "${artist.plays} plays", Online.link(artist.artworkUrl), 110.dp, round = true) { nav.searchFor(artist.name) }
            }
        }
        item {
            Rail("Top albums", plays.albums) { album ->
                Tile(album.title, album.artist, Online.link(album.artworkUrl), 130.dp, round = false) { nav.searchFor(album.title) }
            }
        }
        if (plays.tracks.isNotEmpty()) item { RailHeading("Top songs") }
        items(plays.tracks) { track ->
            ListRow(track.title, "${track.artist} · ${track.plays} plays", null, onClick = { nav.searchFor("${track.title} ${track.artist}") })
        }
        if (plays.artists.isEmpty() && plays.albums.isEmpty() && plays.tracks.isEmpty() && now == null) {
            item { Message("Nothing played yet.") }
        }
    }
}
