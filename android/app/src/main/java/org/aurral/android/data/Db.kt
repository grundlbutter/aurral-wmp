package org.aurral.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** A track whose file is on this phone. [uri] is its MediaStore content URI. */
@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val albumId: String?,
    val track: Int,
    val disc: Int,
    val duration: Int,
    val year: Int?,
    val coverArt: String?,
    val uri: String,
    val size: Long,
    val syncedAt: Long,
    val artistId: String? = null,
)

/** Something the user chose to keep on the phone. kind: favorites, playlist, album, artist, song, library. */
@Entity(tableName = "selections", primaryKeys = ["kind", "id"])
data class SelectionEntity(val kind: String, val id: String, val name: String)

@Entity(tableName = "playlists")
data class PlaylistEntity(@PrimaryKey val id: String, val name: String, val coverArt: String?)

@Entity(tableName = "playlist_tracks", primaryKeys = ["playlistId", "position"])
data class PlaylistTrackEntity(val playlistId: String, val position: Int, val trackId: String)

@Entity(tableName = "scrobbles")
data class ScrobbleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val trackId: String,
    val playedAt: Long,
)

@Dao
abstract class LibraryDao {
    @Query("SELECT * FROM tracks ORDER BY albumArtist COLLATE NOCASE, album COLLATE NOCASE, disc, track")
    abstract fun tracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks")
    abstract suspend fun allTracks(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    abstract suspend fun track(id: String): TrackEntity?

    @Upsert
    abstract suspend fun upsertTrack(track: TrackEntity)

    @Query("DELETE FROM tracks WHERE id = :id")
    abstract suspend fun deleteTrack(id: String)

    @Query("SELECT * FROM selections ORDER BY kind, name COLLATE NOCASE")
    abstract fun selections(): Flow<List<SelectionEntity>>

    @Query("SELECT * FROM selections")
    abstract suspend fun allSelections(): List<SelectionEntity>

    @Upsert
    abstract suspend fun upsertSelection(selection: SelectionEntity)

    @Query("DELETE FROM selections WHERE kind = :kind AND id = :id")
    abstract suspend fun deleteSelection(kind: String, id: String)

    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    abstract fun playlists(): Flow<List<PlaylistEntity>>

    @Query(
        "SELECT t.* FROM playlist_tracks p JOIN tracks t ON t.id = p.trackId " +
            "WHERE p.playlistId = :id ORDER BY p.position",
    )
    abstract fun playlistTracks(id: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    abstract suspend fun allPlaylists(): List<PlaylistEntity>

    @Query(
        "SELECT t.* FROM playlist_tracks p JOIN tracks t ON t.id = p.trackId " +
            "WHERE p.playlistId = :id ORDER BY p.position",
    )
    abstract suspend fun playlistTrackList(id: String): List<TrackEntity>

    @Query("DELETE FROM playlists")
    abstract suspend fun clearPlaylists()

    @Query("DELETE FROM playlist_tracks")
    abstract suspend fun clearPlaylistTracks()

    @Insert
    abstract suspend fun insertPlaylists(playlists: List<PlaylistEntity>)

    @Insert
    abstract suspend fun insertPlaylistTracks(entries: List<PlaylistTrackEntity>)

    @Transaction
    open suspend fun replacePlaylists(playlists: List<PlaylistEntity>, entries: List<PlaylistTrackEntity>) {
        clearPlaylistTracks()
        clearPlaylists()
        insertPlaylists(playlists)
        insertPlaylistTracks(entries)
    }

    @Insert
    abstract suspend fun insertScrobble(scrobble: ScrobbleEntity)

    @Query("SELECT * FROM scrobbles ORDER BY playedAt LIMIT 200")
    abstract suspend fun pendingScrobbles(): List<ScrobbleEntity>

    @Query("DELETE FROM scrobbles WHERE rowId = :rowId")
    abstract suspend fun deleteScrobble(rowId: Long)
}

@Database(
    entities = [
        TrackEntity::class,
        SelectionEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        ScrobbleEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AurralDb : RoomDatabase() {
    abstract fun library(): LibraryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN artistId TEXT")
            }
        }
    }
}
