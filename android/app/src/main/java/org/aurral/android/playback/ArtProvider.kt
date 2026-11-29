package org.aurral.android.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.api.SubsonicClient
import org.aurral.android.api.md5
import org.aurral.android.sync.coverFile
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/**
 * Album covers for Android Auto, which can only show list artwork from a content:// address.
 * It serves covers by cover id and nothing else: a synced cover from the phone, or one fetched once
 * from Aurral and kept in the cache.
 *
 * A cover that isn't on the phone yet is answered at once with a pipe and fetched in the background, a few at a
 * time. Fetching it on the caller's thread let a grid of covers tie up every binder thread in the app, which froze
 * Android Auto's browsing and the app's own launch until the downloads finished.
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
        if (synced.exists()) return open(synced)
        val cached = File(app.cacheDir, "art").apply { mkdirs() }.resolve(md5(id) + ".jpg")
        if (cached.exists()) return open(cached)
        val api = app.api() ?: throw FileNotFoundException("Not signed in")
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        app.scope.launch(Dispatchers.IO) {
            val fetched = runCatching { fetchOnce(app, api, id, cached) }.isSuccess && cached.exists()
            if (fetched) {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { out -> cached.inputStream().use { it.copyTo(out) } }
                }
            } else {
                runCatching { write.closeWithError("No cover for $id") }
            }
        }
        return read
    }

    private fun open(file: File) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(uri: Uri) = "image/jpeg"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        private val fetching = Dispatchers.IO.limitedParallelism(4)
        private val inFlight = ConcurrentHashMap<String, Deferred<Unit>>()

        /** One download per cover however many times the car asks for it at once. */
        private suspend fun fetchOnce(app: AurralApp, api: SubsonicClient, id: String, target: File) {
            val job = inFlight.computeIfAbsent(id) { app.scope.async(fetching) { api.downloadCover(id, target) } }
            try {
                job.await()
            } finally {
                inFlight.remove(id, job)
            }
        }

        fun cover(coverArt: String?): Uri? = coverArt?.let {
            Uri.Builder().scheme("content").authority("org.aurral.android.art").appendPath("cover").appendPath(it).build()
        }
    }
}
