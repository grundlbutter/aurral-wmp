package org.aurral.android.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.SyncOptions
import org.aurral.android.data.SelectionEntity
import org.aurral.android.sync.SyncScheduler
import org.aurral.android.sync.SyncWorker

private val groups = listOf(
    SyncWorker.KIND_FAVORITES to "Favorites",
    SyncWorker.KIND_ARTIST to "Artists",
    SyncWorker.KIND_ALBUM to "Albums",
    SyncWorker.KIND_PLAYLIST to "Playlists",
)

@Composable
fun SettingsScreen(nav: NavHostController) {
    val app = AurralApp.instance
    val context = LocalContext.current
    val selections = rememberSelections()
    val tracks = rememberSynced()
    val options by app.syncOptions.state.collectAsStateWithLifecycle()
    val account by app.accounts.state.collectAsStateWithLifecycle()
    val workFlow = remember { WorkManager.getInstance(context).getWorkInfosByTagFlow(SyncScheduler.TAG) }
    val work by workFlow.collectAsStateWithLifecycle(emptyList())
    val running = work.firstOrNull { it.state == WorkInfo.State.RUNNING }
    val waiting = running == null && work.any { it.state == WorkInfo.State.ENQUEUED && SyncScheduler.NOW in it.tags }
    val wholeLibrary = selections.any { it.kind == SyncWorker.KIND_LIBRARY }
    val songs = selections.filter { it.kind == SyncWorker.KIND_SONG }
    var showSongs by rememberSaveable { mutableStateOf(false) }
    var confirmClearSongs by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }

    fun setOption(change: (SyncOptions) -> SyncOptions) {
        app.syncOptions.update(change)
        SyncScheduler.applySchedule(app)
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().background(Glass.bar).statusBarsPadding()) {
            Text(
                "Settings",
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Glass.GlassText,
            )
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(Glass.GlassEdge))
        }
        LazyColumn(Modifier.weight(1f)) {
            item { Heading("Sync") }
            item {
                Card {
                    when {
                        running != null -> {
                            val done = running.progress.getInt("done", 0)
                            val total = running.progress.getInt("total", 0)
                            Text(if (total > 0) "Downloading $done of $total" else "Checking what to sync", color = Glass.Text)
                            Spacer(Modifier.height(8.dp))
                            if (total > 0) {
                                LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth(), color = Glass.Aqua)
                            } else {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Glass.Aqua)
                            }
                            running.progress.getString("current")?.let { Text(it, fontSize = 13.sp, color = Glass.Muted, maxLines = 1) }
                        }
                        else -> {
                            Text(
                                if (options.lastSyncAt > 0) {
                                    "Last synced " + DateUtils.getRelativeTimeSpanString(options.lastSyncAt)
                                } else {
                                    "Not synced yet"
                                },
                                color = Glass.Text,
                            )
                            options.lastResult?.let { Text(it, fontSize = 13.sp, color = Glass.Muted) }
                            if (waiting && options.wifiOnly) Text("Waiting for Wi-Fi", fontSize = 13.sp, color = Glass.Sky)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { SyncScheduler.syncNow(app) },
                            enabled = running == null,
                            colors = ButtonDefaults.buttonColors(containerColor = Glass.Aqua, contentColor = androidx.compose.ui.graphics.Color.White),
                        ) {
                            Icon(Icons.Filled.Sync, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Sync now")
                        }
                        Text(
                            "${tracks.size} songs · ${Formatter.formatShortFileSize(context, tracks.values.sumOf { it.size })}",
                            Modifier.padding(start = 16.dp),
                            fontSize = 13.sp,
                            color = Glass.Muted,
                        )
                    }
                }
            }

            item { Heading("On this phone") }
            item {
                Card {
                    Toggle("My whole Library", "Everything in Aurral. Needs room on the phone.", wholeLibrary) {
                        selectionChange(SyncWorker.KIND_LIBRARY, SyncWorker.KIND_LIBRARY, "Whole Library", it)
                    }
                    val picked = selections.filter { it.kind != SyncWorker.KIND_LIBRARY && it.kind != SyncWorker.KIND_SONG }
                    if (picked.isEmpty() && songs.isEmpty()) {
                        Text(
                            "Nothing synced yet. Tap Sync on an artist, album, playlist or song. Songs you play are kept too.",
                            Modifier.padding(vertical = 8.dp),
                            fontSize = 14.sp,
                            color = Glass.Muted,
                        )
                    }
                    groups.forEach { (kind, label) ->
                        val inGroup = picked.filter { it.kind == kind }
                        if (inGroup.isNotEmpty()) {
                            Divider()
                            Text(label, Modifier.padding(top = 8.dp), fontSize = 13.sp, color = Glass.Sky, fontWeight = FontWeight.SemiBold)
                            inGroup.forEach { SelectionRow(it) }
                        }
                    }
                    if (songs.isNotEmpty()) {
                        Divider()
                        Row(
                            Modifier.fillMaxWidth().clickable { showSongs = !showSongs }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Single songs", color = Glass.Text)
                                Text("${songs.size} songs you played or synced on their own", fontSize = 13.sp, color = Glass.Muted)
                            }
                            Icon(if (showSongs) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Glass.Muted)
                        }
                        if (showSongs) {
                            songs.sortedBy { it.name.lowercase() }.forEach { SelectionRow(it) }
                            TextButton(onClick = { confirmClearSongs = true }) { Text("Stop syncing all single songs", color = Glass.Aqua) }
                        }
                    }
                }
            }

            item { Heading("Options") }
            item {
                Card {
                    Toggle(
                        "Keep songs I play",
                        "Saves each song you stream, so it plays offline later without downloading it again",
                        options.keepPlayed,
                    ) { on -> setOption { it.copy(keepPlayed = on) } }
                    Divider()
                    Toggle("Sync only on Wi-Fi", "Synced artists, albums and playlists wait for Wi-Fi", options.wifiOnly) { on ->
                        setOption { it.copy(wifiOnly = on) }
                    }
                    Divider()
                    Toggle("Sync every day", "Picks up new Favorites, playlist changes and flows", options.daily) { on ->
                        setOption { it.copy(daily = on) }
                    }
                    Divider()
                    Toggle(
                        "Remove music I stop syncing",
                        "Deletes files this app downloaded once nothing synced includes them",
                        options.removeUnselected,
                    ) { on -> setOption { it.copy(removeUnselected = on) } }
                }
            }

            item { Heading("Account") }
            item {
                Card {
                    Text(account?.serverUrl.orEmpty(), color = Glass.Text)
                    Text(
                        account?.username?.takeIf { it.isNotBlank() }?.let { "Signed in as $it" } ?: "Signed in with your browser",
                        fontSize = 13.sp,
                        color = Glass.Muted,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row {
                        OutlinedButton(onClick = { nav.navigate("settings/account") }) { Text("Change server", color = Glass.Text) }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { confirmSignOut = true }) { Text("Sign out", color = Glass.Aqua) }
                    }
                }
            }
            item {
                val version = remember {
                    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
                }
                Text(
                    "Aurral for Android ${version.orEmpty()}\nFiles are saved in Music/Aurral, so other music apps can play them too.",
                    Modifier.padding(20.dp),
                    fontSize = 13.sp,
                    color = Glass.Subtle,
                )
            }
        }
    }

    if (confirmClearSongs) {
        AlertDialog(
            onDismissRequest = { confirmClearSongs = false },
            containerColor = Glass.Panel,
            titleContentColor = Glass.Text,
            textContentColor = Glass.Muted,
            title = { Text("Stop syncing ${songs.size} single songs?") },
            text = { Text("Songs that a synced artist, album or playlist includes stay on the phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearSongs = false
                    app.scope.launch {
                        val dao = app.db.library()
                        songs.forEach { dao.deleteSelection(it.kind, it.id) }
                        SyncScheduler.syncNow(app)
                    }
                }) { Text("Stop syncing") }
            },
            dismissButton = { TextButton(onClick = { confirmClearSongs = false }) { Text("Cancel") } },
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = Glass.Panel,
            titleContentColor = Glass.Text,
            textContentColor = Glass.Muted,
            title = { Text("Sign out?") },
            text = { Text("Music already on this phone stays and keeps playing.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    app.accounts.signOut()
                    SyncScheduler.applySchedule(app)
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Glass.Panel)
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(vertical = 6.dp), color = Glass.Line)

@Composable
private fun SelectionRow(selection: SelectionEntity) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(selection.name, Modifier.weight(1f), color = Glass.Text, fontSize = 15.sp)
        IconButton(onClick = { selectionChange(selection.kind, selection.id, selection.name, false) }) {
            Icon(Icons.Filled.Close, "Stop syncing ${selection.name}", Modifier.size(20.dp), tint = Glass.Muted)
        }
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Glass.Text)
            Text(detail, fontSize = 13.sp, color = Glass.Muted)
        }
        Switch(
            checked,
            onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Glass.Aqua, checkedThumbColor = androidx.compose.ui.graphics.Color.White),
        )
    }
}
