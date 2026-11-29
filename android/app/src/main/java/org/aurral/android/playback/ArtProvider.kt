package org.aurral.android.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.runBlocking
import org.aurral.android.AurralApp
import org.aurral.android.api.md5
import org.aurral.android.sync.coverFile
import java.io.File
import java.io.FileNotFoundException

/**
 * Album covers for Android Auto, which can only show list artwork from a content:// address.
 * It serves covers by cover id and nothing else: a synced cover from the phone, or one fetched once
 * from Aurral and kept in the cache.
 */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != "cover") throw FileNotFoundException(uri.toString())
        val id = segments[1]
        val app = AurralApp.instance
        val synced = coverFile(app, id)
        val file = if (synced.exists()) {
            synced
        } else {
            val cached = File(app.cacheDir, "art").apply { mkdirs() }.resolve(md5(id) + ".jpg")
            if (!cached.exists()) {
                val api = app.api() ?: throw FileNotFoundException("Not signed in")
                runCatching { runBlocking { api.downloadCover(id, cached) } }
            }
            cached
        }
        if (!file.exists()) throw FileNotFoundException(id)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        fun cover(coverArt: String?): Uri? = coverArt?.let {
            Uri.Builder().scheme("content").authority("org.aurral.android.art").appendPath("cover").appendPath(it).build()
        }
    }
}
