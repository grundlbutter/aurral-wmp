package org.aurral.android.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.aurral.android.AurralApp
import org.aurral.android.R
import org.aurral.android.data.TrackEntity
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Where a compression run stands. [pending] stays set until a run finishes, so a paused or stopped run can resume. */
data class CompressState(
    val pending: Boolean = false,
    val paused: Boolean = false,
    val bitrate: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
    val savedBytes: Long = 0,
)

/** Compresses the songs on this phone to AAC, in the background, one file at a time. */
object Compression {
    const val WORK = "compress"
    private const val CHANNEL = "compress"
    internal const val NOTIFICATION_ID = 42
    /** Paused and finished notices, apart from the running one that WorkManager removes when the work ends. */
    internal const val NOTICE_ID = 43
    private const val ACTION_PAUSE = "org.aurral.android.compress.PAUSE"
    private const val ACTION_STOP = "org.aurral.android.compress.STOP"
    private const val ACTION_RESUME = "org.aurral.android.compress.RESUME"

    private val app get() = AurralApp.instance
    private val prefs by lazy { app.getSharedPreferences("compress", Context.MODE_PRIVATE) }
    private val _state by lazy { MutableStateFlow(read()) }
    val state: StateFlow<CompressState> get() = _state.asStateFlow()

    /** The launch prompt asks once per run of the app. */
    var askedThisRun = false

    private fun read() = CompressState(
        pending = prefs.getBoolean("pending", false),
        paused = prefs.getBoolean("paused", false),
        bitrate = prefs.getInt("bitrate", 0),
        done = prefs.getInt("done", 0),
        total = prefs.getInt("total", 0),
        savedBytes = prefs.getLong("savedBytes", 0),
    )

    internal fun update(change: (CompressState) -> CompressState) = synchronized(this) {
        val next = change(_state.value)
        prefs.edit()
            .putBoolean("pending", next.pending)
            .putBoolean("paused", next.paused)
            .putInt("bitrate", next.bitrate)
            .putInt("done", next.done)
            .putInt("total", next.total)
            .putLong("savedBytes", next.savedBytes)
            .apply()
        _state.value = next
    }

    fun start(context: Context, bitrate: Int) {
        val fresh = !_state.value.pending || _state.value.bitrate != bitrate
        update {
            if (fresh) CompressState(pending = true, bitrate = bitrate) else it.copy(paused = false)
        }
        notifications(context).cancel(NOTICE_ID)
        val request = OneTimeWorkRequestBuilder<CompressWorker>().addTag(WORK).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun resume(context: Context) = start(context, _state.value.bitrate)

    fun pause(context: Context) {
        update { it.copy(paused = true) }
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        val state = _state.value
        notifications(context).notify(
            NOTICE_ID,
            builder(context)
                .setContentTitle("Compressing paused")
                .setContentText("${state.done} of ${state.total} songs done")
                .addAction(0, "Resume", action(context, ACTION_RESUME))
                .addAction(0, "Stop", action(context, ACTION_STOP))
                .build(),
        )
    }

    /** Stops for now. The run stays resumable from Settings or the prompt when the app opens. */
    fun stop(context: Context) {
        update { it.copy(paused = false) }
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        notifications(context).cancel(NOTICE_ID)
    }

    /** Gives up on an unfinished run. */
    fun forget() = update { CompressState() }

    internal fun notifications(context: Context): NotificationManager =
        context.getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel(CHANNEL, "Compressing music", NotificationManager.IMPORTANCE_LOW))
        }

    internal fun builder(context: Context): NotificationCompat.Builder =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setSilent(true)

    internal fun running(context: Context, text: String, done: Int, total: Int): ForegroundInfo {
        notifications(context)
        val notification = builder(context)
            .setContentTitle(if (total > 0) "Compressing music ($done of $total)" else "Compressing music")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .addAction(0, "Pause", action(context, ACTION_PAUSE))
            .addAction(0, "Stop", action(context, ACTION_STOP))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        return ForegroundInfo(NOTIFICATION_ID, notification, type)
    }

    private fun action(context: Context, name: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        name.hashCode(),
        Intent(context, CompressActions::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    class CompressActions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PAUSE -> pause(context)
                ACTION_STOP -> stop(context)
                ACTION_RESUME -> resume(context)
            }
        }
    }
}

@OptIn(UnstableApi::class)
class CompressWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as AurralApp
    private val dao = app.db.library()
    private val work = File(context.cacheDir, "compress")

    override suspend fun doWork(): Result {
        val bitrate = Compression.state.value.bitrate
        if (bitrate <= 0) return Result.success()
        runCatching { setForeground(Compression.running(applicationContext, "Finding songs to compress", 0, 0)) }
        val todo = dao.allTracks().filter { needsCompressing(it, bitrate) }
        // Songs finished earlier no longer need compressing, so they count as done.
        val alreadyDone = Compression.state.value.done
        val total = alreadyDone + todo.size
        Compression.update { it.copy(total = total) }
        work.deleteRecursively()
        work.mkdirs()
        todo.forEachIndexed { index, track ->
            val done = alreadyDone + index
            setProgress(workDataOf("done" to done, "total" to total))
            runCatching {
                setForeground(Compression.running(applicationContext, "${track.artist} - ${track.title}", done, total))
            }
            try {
                val saved = compress(track, bitrate)
                Compression.update { it.copy(done = done + 1, savedBytes = it.savedBytes + saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A file that can't be compressed is left as it is.
                Compression.update { it.copy(done = done + 1) }
            }
        }
        work.deleteRecursively()
        val saved = Compression.state.value.savedBytes
        Compression.update { CompressState() }
        Compression.notifications(applicationContext).notify(
            Compression.NOTICE_ID,
            Compression.builder(applicationContext)
                .setContentTitle("Music compressed")
                .setContentText("Saved ${android.text.format.Formatter.formatShortFileSize(applicationContext, saved)}")
                .setAutoCancel(true)
                .build(),
        )
        return Result.success()
    }

    /** Above the chosen bitrate by more than a little, so songs already near it are left alone. */
    private fun needsCompressing(track: TrackEntity, bitrate: Int): Boolean {
        if (track.duration <= 0 || track.size <= 0) return false
        val kbps = track.size * 8 / 1000 / track.duration
        return kbps > bitrate * 1.1
    }

    /** Compresses one song and swaps it in. Returns the bytes saved. */
    private suspend fun compress(track: TrackEntity, bitrate: Int): Long {
        val output = File(work, "${track.id.hashCode()}.m4a")
        output.delete()
        try {
            transform(Uri.parse(track.uri), output, bitrate * 1000)
            val size = output.length()
            if (size <= 0 || size >= track.size) return 0
            return SyncWorker.lock.withLock {
                // The sync may have replaced or removed the song meanwhile.
                val current = dao.track(track.id) ?: return@withLock 0L
                if (current.uri != track.uri) return@withLock 0L
                val uri = MusicFiles.replace(applicationContext, Uri.parse(current.uri), output, "m4a")
                dao.upsertTrack(current.copy(uri = uri.toString(), size = size))
                current.size - size
            }
        } finally {
            output.delete()
        }
    }

    private suspend fun transform(input: Uri, output: File, bitsPerSecond: Int) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { done ->
            val transformer = Transformer.Builder(applicationContext)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(applicationContext)
                        .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(bitsPerSecond).build())
                        .build(),
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (done.isActive) done.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (done.isActive) done.resumeWithException(IOException(exportException.message, exportException))
                    }
                })
                .build()
            // An audio processor makes Transformer re-encode AAC input too, instead of copying it as it is.
            val item = EditedMediaItem.Builder(MediaItem.fromUri(input))
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(SonicAudioProcessor()), emptyList()))
                .build()
            transformer.start(item, output.absolutePath)
            done.invokeOnCancellation { Handler(Looper.getMainLooper()).post { transformer.cancel() } }
        }
    }
}
