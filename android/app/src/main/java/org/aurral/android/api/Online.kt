package org.aurral.android.api

import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import org.aurral.android.AurralApp
import org.aurral.android.ui.Library

@Serializable
data class DiscoveryArtist(
    val id: String? = null,
    val name: String = "",
    val image: String? = null,
    val tags: List<String> = emptyList(),
    val sourceArtist: String? = null,
)

@Serializable
data class DiscoverFeed(
    val recommendations: List<DiscoveryArtist> = emptyList(),
    val globalTop: List<DiscoveryArtist> = emptyList(),
    val topGenres: List<String> = emptyList(),
    val isEnriching: Boolean = false,
)

@Serializable
data class TrendingArtist(val key: String = "", val name: String = "", val imageUrl: String? = null, val mbid: String? = null)

@Serializable
data class Trending(val artists: List<TrendingArtist> = emptyList())

@Serializable
data class RecentArtist(val id: String = "", val mbid: String? = null, val artistName: String = "", val coverUrl: String? = null)

@Serializable
data class RecentRelease(
    val id: String? = null,
    val releaseGroupMbid: String? = null,
    val title: String? = null,
    val albumName: String? = null,
    val artistName: String = "",
    val artistMbid: String? = null,
    val releaseDate: String? = null,
    val coverUrl: String? = null,
) {
    val name get() = title ?: albumName ?: "Untitled"
    val mbid get() = releaseGroupMbid ?: id
}

/** An artist, album or track from Aurral's catalogue search. */
@Serializable
data class CatalogItem(
    val type: String = "",
    val id: String? = null,
    val key: String = "",
    val name: String? = null,
    val title: String? = null,
    val artistName: String? = null,
    val artistMbid: String? = null,
    val albumTitle: String? = null,
    val albumMbid: String? = null,
    val trackMbid: String? = null,
    val image: String? = null,
    val coverUrl: String? = null,
    val disambiguation: String? = null,
    val primaryType: String? = null,
    val releaseDate: String? = null,
    val durationMs: Long? = null,
    val inLibrary: Boolean = false,
) {
    val label get() = name ?: title ?: ""
}

@Serializable
data class CatalogSearch(
    val status: String = "ok",
    val artists: List<CatalogItem> = emptyList(),
    val albums: List<CatalogItem> = emptyList(),
    val tracks: List<CatalogItem> = emptyList(),
)

@Serializable
data class Requester(val username: String? = null)

@Serializable
data class ActivityItem(
    val id: String = "",
    val kind: String? = null,
    val title: String = "",
    val subtitle: String? = null,
    val status: String = "",
    val statusLabel: String? = null,
    val progressLabel: String? = null,
    val inQueue: Boolean = false,
    val artistName: String? = null,
    val albumName: String? = null,
    val albumMbid: String? = null,
    val libraryAlbumId: String? = null,
    val jobId: String? = null,
    val requestedBy: Requester? = null,
    val children: List<ActivityItem> = emptyList(),
) {
    /** The album's cover, from the Library when it's there, otherwise from its release group. */
    val coverPath
        get() = libraryAlbumId?.let { "/api/library/albums/$it/cover" }
            ?: albumMbid?.let { "/api/artists/release-group/$it/cover/image" }
}

@Serializable
data class ActivityPage(
    val items: List<ActivityItem> = emptyList(),
    val total: Int = 0,
    val cancelable: Int = 0,
    val paused: Boolean = false,
)

@Serializable
data class Played(
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val artworkUrl: String? = null,
    val at: Long? = null,
)

@Serializable
data class TopArtist(val name: String = "", val plays: Int = 0, val artworkUrl: String? = null)

@Serializable
data class TopAlbum(val title: String = "", val artist: String = "", val plays: Int = 0, val artworkUrl: String? = null)

@Serializable
data class TopTrack(val title: String = "", val artist: String = "", val plays: Int = 0)

@Serializable
data class PlayStats(val plays: Int = 0, val minutes: Double = 0.0, val artists: Int = 0)

@Serializable
data class TopPlays(
    val artists: List<TopArtist> = emptyList(),
    val albums: List<TopAlbum> = emptyList(),
    val tracks: List<TopTrack> = emptyList(),
    val stats: PlayStats? = null,
)

@Serializable
data class Person(
    val username: String? = null,
    val handle: String? = null,
    val nowPlaying: Played? = null,
    val lastPlayed: Played? = null,
    val topPlays: TopPlays? = null,
) {
    val label get() = username ?: handle?.let { "@$it" } ?: ""
}

@Serializable
data class LocalPeople(val sharing: Boolean = false, val people: List<Person> = emptyList())

@Serializable
data class Handle(val handle: String = "")

@Serializable
data class HubFriends(
    val state: String = "off",
    val sharing: Boolean = false,
    val friends: List<Person> = emptyList(),
    val incoming: List<Handle> = emptyList(),
)

@Serializable
data class PersonDetail(val username: String = "", val topPlays: TopPlays? = null)

/** Discover, catalogue search, Activity and Friends: what the web app shows, through /app-api. */
object Online {
    private fun api() = AurralApp.instance.appApi() ?: throw AppApiException("Sign in to Aurral first.", 401)

    /** A path Aurral returned, as a URL the app can load. */
    fun link(path: String?): String? = AurralApp.instance.appApi()?.link(path)

    private suspend inline fun <reified T> load(path: String, vararg query: Pair<String, String?>): T =
        json.decodeFromJsonElement(api().get(path, *query))

    suspend fun discover(): DiscoverFeed = Library.watched { load<DiscoverFeed>("discover") }

    suspend fun trending(): Trending = load("discover/trending")

    suspend fun recentlyAdded(): List<RecentArtist> = load("library/recent")

    suspend fun recentReleases(): List<RecentRelease> = load("library/recent-releases")

    suspend fun search(query: String): CatalogSearch = load("search/unified", "q" to query, "limit" to "20")

    suspend fun activity(history: Boolean): ActivityPage = Library.watched {
        load<ActivityPage>("requests/page", "view" to if (history) "history" else "queue", "limit" to "50")
    }

    suspend fun cancel(jobId: String) {
        api().post("playlists/jobs/${Uri.encode(jobId)}/cancel")
    }

    suspend fun retry(jobId: String) {
        api().post("playlists/jobs/${Uri.encode(jobId)}/retry")
    }

    suspend fun people(): LocalPeople = Library.watched { load<LocalPeople>("people") }

    suspend fun hubFriends(): HubFriends = load("hub-link/friends")

    suspend fun person(username: String): PersonDetail = load("people/${Uri.encode(username)}")

    suspend fun requestAlbum(albumMbid: String, albumName: String, artistMbid: String, artistName: String) {
        api().post(
            "library/albums/request",
            buildJsonObject {
                put("albumMbid", albumMbid)
                put("albumName", albumName)
                put("artistMbid", artistMbid)
                put("artistName", artistName)
            },
        )
    }

    suspend fun addArtist(mbid: String, name: String) {
        api().post(
            "library/artists",
            buildJsonObject {
                put("foreignArtistId", mbid)
                put("artistName", name)
            },
        )
    }

    /** Downloads one song. True when it's already in the Library. */
    suspend fun downloadTrack(track: CatalogItem): Boolean {
        val body: JsonObject = buildJsonObject {
            put("artistName", track.artistName.orEmpty())
            put("trackName", track.label)
            track.albumTitle?.let { put("albumName", it) }
            track.artistMbid?.let { put("artistMbid", it) }
            track.albumMbid?.let { put("albumMbid", it) }
            (track.trackMbid ?: track.id)?.let { put("trackMbid", it) }
            track.durationMs?.let { put("durationMs", it) }
        }
        val result = api().post("library/downloads/track", body) as? JsonObject
        return (result?.get("alreadyOwned") as? JsonPrimitive)?.content == "true"
    }
}
