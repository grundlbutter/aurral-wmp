package org.aurral.android.api

import android.net.Uri
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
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
data class TopArtist(val name: String = "", val plays: Int = 0, val mbid: String? = null, val artworkUrl: String? = null)

@Serializable
data class TopAlbum(val title: String = "", val artist: String = "", val plays: Int = 0, val mbid: String? = null, val artworkUrl: String? = null)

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

/** A song Aurral can preview: a short clip, for songs not in the Library. */
@Serializable
data class PreviewTrack(
    val id: String = "",
    val title: String = "",
    @SerialName("duration_ms") val durationMs: Long? = null,
    val album: String? = null,
    val albumMbid: String? = null,
    val trackMbid: String? = null,
    val artworkUrl: String? = null,
    @SerialName("preview_url") val previewUrl: String? = null,
)

@Serializable
data class ReleaseGroup(
    val id: String = "",
    val title: String = "",
    @SerialName("primary-type") val primaryType: String? = null,
    @SerialName("secondary-types") val secondaryTypes: List<String> = emptyList(),
    @SerialName("first-release-date") val releaseDate: String? = null,
    val coverUrl: String? = null,
) {
    val cover get() = coverUrl ?: "/api/artists/release-group/$id/cover/image"
    val year get() = releaseDate?.take(4)?.takeIf { it.isNotBlank() }
}

@Serializable
data class SimilarArtist(val id: String? = null, val name: String = "", val image: String? = null)

@Serializable
data class ArtistDetails(
    val id: String = "",
    val name: String = "",
    val tags: List<JsonElement> = emptyList(),
    val genres: List<JsonElement> = emptyList(),
    val topTracks: List<PreviewTrack> = emptyList(),
    val similar: List<SimilarArtist> = emptyList(),
    @SerialName("release-groups") val releaseGroups: List<ReleaseGroup> = emptyList(),
) {
    /** Tags and genres come as names or as objects with a name. */
    val labels: List<String>
        get() = (genres + tags).mapNotNull { element ->
            ((element as? JsonPrimitive) ?: ((element as? JsonObject)?.get("name") as? JsonPrimitive))?.content
        }.distinct()
}

@Serializable
private data class PreviewList(val tracks: List<PreviewTrack> = emptyList())

@Serializable
data class CreditArtist(val id: String? = null, val name: String? = null)

@Serializable
data class Credit(val name: String? = null, val artist: CreditArtist? = null)

@Serializable
data class ReleaseGroupDetails(
    val id: String = "",
    val title: String = "",
    @SerialName("primary-type") val primaryType: String? = null,
    @SerialName("first-release-date") val releaseDate: String? = null,
    @SerialName("artist-credit") val credits: List<Credit> = emptyList(),
    val coverUrl: String? = null,
)

@Serializable
data class AlbumTrack(
    val id: String = "",
    val mbid: String? = null,
    val title: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val length: Long? = null,
    @SerialName("preview_url") val previewUrl: String? = null,
)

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

    /** Aurral's download queue, for background checks that shouldn't raise the offline prompt. */
    suspend fun queue(): List<ActivityItem> = load<ActivityPage>("requests/page", "view" to "queue", "limit" to "100").items

    suspend fun cancel(jobId: String) {
        api().post("playlists/jobs/${Uri.encode(jobId)}/cancel")
    }

    suspend fun retry(jobId: String) {
        api().post("playlists/jobs/${Uri.encode(jobId)}/retry")
    }

    suspend fun people(): LocalPeople = Library.watched { load<LocalPeople>("people") }

    suspend fun hubFriends(): HubFriends = load("hub-link/friends")

    suspend fun person(username: String): PersonDetail = load("people/${Uri.encode(username)}")

    private val releaseTypes = listOf("Album", "EP", "Single", "Live", "Remix", "Compilation", "Demo", "Broadcast", "Soundtrack", "Spokenword", "Other")

    /** An artist page, with top songs from Aurral's preview list when the details have none. */
    suspend fun artist(mbid: String, name: String?): ArtistDetails {
        val details = load<ArtistDetails>(
            "artists/${Uri.encode(mbid)}",
            "artistName" to name?.ifBlank { null },
            "releaseTypes" to releaseTypes.joinToString(","),
        )
        if (details.topTracks.isNotEmpty()) return details
        val previews = runCatching {
            load<PreviewList>("artists/${Uri.encode(mbid)}/preview", "artistName" to (name ?: details.name))
        }.getOrNull()?.tracks.orEmpty()
        return details.copy(topTracks = previews)
    }

    fun artistImage(mbid: String) = link("/api/artists/${Uri.encode(mbid)}/image?w=600")

    suspend fun releaseGroup(mbid: String): ReleaseGroupDetails = load("artists/release-group/${Uri.encode(mbid)}")

    suspend fun releaseGroupTracks(mbid: String): List<AlbumTrack> = load("artists/release-group/${Uri.encode(mbid)}/tracks")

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

    /** Adds an artist and monitors them, as the web's artist page does, so Aurral gets their music. */
    suspend fun addArtist(mbid: String, name: String) {
        api().put(
            "library/artists/${Uri.encode(mbid)}",
            buildJsonObject {
                put("monitoring", buildJsonObject { put("monitored", true) })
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
