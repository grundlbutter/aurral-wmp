package org.aurral.android.ui

import android.text.format.DateUtils

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.aurral.android.AurralApp
import org.aurral.android.sync.Compression
import org.aurral.android.sync.PendingSync
import org.aurral.android.sync.StorageLimit
import org.aurral.android.sync.SyncScheduler

/** Work running or waiting on this phone: the music sync and compressing. Shows nothing when both are idle. */
@Composable
fun PhoneJobs() {
    val app = AurralApp.instance
    val work = remember { WorkManager.getInstance(app) }
    val syncFlow = remember { work.getWorkInfosByTagFlow(SyncScheduler.TAG) }
    val compressFlow = remember { work.getWorkInfosForUniqueWorkFlow(Compression.WORK) }
    val syncs by syncFlow.collectAsStateWithLifecycle(emptyList())
    val compressing by compressFlow.collectAsStateWithLifecycle(emptyList())
    val compress by Compression.state.collectAsStateWithLifecycle()
    val options by app.syncOptions.state.collectAsStateWithLifecycle()

    val syncRunning = syncs.firstOrNull { it.state == WorkInfo.State.RUNNING }
    // The daily sync is always scheduled; only a sync asked for now counts as queued.
    val syncQueued = syncRunning == null &&
        syncs.any { (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED) && SyncScheduler.NOW in it.tags }
    val compressRunning = compressing.firstOrNull { it.state == WorkInfo.State.RUNNING }
    val compressQueued = compressRunning == null && compressing.any { it.state == WorkInfo.State.ENQUEUED }
    val compressHeld = compressRunning == null && !compressQueued && compress.pending
    val waiting by PendingSync.state.collectAsStateWithLifecycle()
    val full by StorageLimit.blocked.collectAsStateWithLifecycle()
    if (syncRunning == null && !syncQueued && compressRunning == null && !compressQueued && !compressHeld && waiting.isEmpty() && full == null) return

    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        RailHeading("On this phone")
        if (syncRunning != null) {
            val done = syncRunning.progress.getInt("done", 0)
            val total = syncRunning.progress.getInt("total", 0)
            JobCard(
                Icons.Filled.Sync,
                if (total > 0) "Syncing music: $done of $total" else "Syncing music: checking what to sync",
                syncRunning.progress.getString("current"),
                if (total > 0) done.toFloat() / total else null,
            )
        } else if (syncQueued) {
            JobCard(Icons.Filled.Sync, "Sync queued", if (options.wifiOnly) "Waiting for Wi-Fi" else "Starts when Android allows", null, running = false)
        }
        full?.let { message ->
            JobCard(Icons.Filled.Storage, "Storage limit reached", message, null, running = false) {
                TextButton(onClick = { StorageLimit.clear() }) { Text("Dismiss", color = Glass.Muted) }
            }
        }
        waiting.forEach { wanted ->
            val name = if (wanted.kind == PendingSync.ALBUM) "${wanted.title} by ${wanted.artist}" else wanted.artist
            JobCard(
                Icons.Filled.Sync,
                "Waiting to sync: $name",
                listOfNotNull(
                    wanted.status ?: "Syncs once Aurral has downloaded it",
                    wanted.checkedAt.takeIf { it > 0 }?.let { "checked " + DateUtils.getRelativeTimeSpanString(it) },
                ).joinToString(" · "),
                null,
                running = false,
            ) {
                TextButton(onClick = { PendingSync.checkNow(app) }) { Text("Check now", color = Glass.Sky) }
                TextButton(onClick = { PendingSync.forget(wanted) }) { Text("Don't sync", color = Glass.Muted) }
            }
        }
        when {
            compressRunning != null -> {
                val done = compressRunning.progress.getInt("done", compress.done)
                val total = compressRunning.progress.getInt("total", compress.total)
                JobCard(
                    Icons.Filled.Compress,
                    if (total > 0) "Compressing: $done of $total" else "Compressing: finding songs",
                    "To ${compress.bitrate} kbps AAC",
                    if (total > 0) done.toFloat() / total else null,
                ) {
                    TextButton(onClick = { Compression.pause(app) }) { Text("Pause", color = Glass.Sky) }
                    TextButton(onClick = { Compression.stop(app) }) { Text("Stop", color = Glass.Muted) }
                }
            }
            compressQueued -> JobCard(Icons.Filled.Compress, "Compressing queued", "Starts in a moment", null, running = false)
            compressHeld -> JobCard(
                Icons.Filled.Compress,
                "Compressing ${if (compress.paused) "paused" else "stopped"}: ${compress.done} of ${compress.total}",
                "To ${compress.bitrate} kbps AAC",
                if (compress.total > 0) compress.done.toFloat() / compress.total else null,
                running = false,
            ) {
                TextButton(onClick = { Compression.resume(app) }) { Text("Resume", color = Glass.Sky) }
                TextButton(onClick = { Compression.forget() }) { Text("Forget it", color = Glass.Muted) }
            }
        }
    }
}

@Composable
private fun JobCard(
    icon: ImageVector,
    title: String,
    detail: String?,
    progress: Float?,
    running: Boolean = true,
    actions: @Composable () -> Unit = {},
) {
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Glass.Panel)
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (running) Glass.Aqua else Glass.Muted)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, color = Glass.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                if (!detail.isNullOrBlank()) {
                    Text(detail, color = Glass.Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.padding(end = 8.dp)) {
            when {
                progress != null -> LinearProgressIndicator(
                    { progress },
                    Modifier.fillMaxWidth(),
                    color = if (running) Glass.Aqua else Glass.Muted,
                )
                running -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Glass.Aqua)
            }
        }
        Row { actions() }
    }
}
