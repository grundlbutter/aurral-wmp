package org.aurral.android.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.launch
import org.aurral.android.AurralApp
import org.aurral.android.data.SelectionEntity
import org.aurral.android.playback.PlaybackService
import org.aurral.android.sync.SyncScheduler

class MainActivity : ComponentActivity() {
    private val controller = mutableStateOf<MediaController?>(null)
    private var pending: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) intent?.data?.let(BrowserLink::handle)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            AurralTheme {
                CompositionLocalProvider(LocalPlayer provides controller.value, LocalSyncState provides watchSyncState()) {
                    val account by AurralApp.instance.accounts.state.collectAsStateWithLifecycle()
                    if (account == null) {
                        SignInScreen(onDone = {})
                    } else {
                        AppShell()
                        // One prompt at a time: the background recommendation first, for new users.
                        if (!BackgroundOnboarding()) ResumeCompressPrompt()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let(BrowserLink::handle)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        pending = future
        future.addListener({ controller.value = runCatching { future.get() }.getOrNull() }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        controller.value = null
        pending?.let { MediaController.releaseFuture(it) }
        pending = null
        super.onStop()
    }
}

fun selectionChange(kind: String, id: String, name: String, selected: Boolean) {
    val app = AurralApp.instance
    app.scope.launch {
        val dao = app.db.library()
        if (selected) dao.upsertSelection(SelectionEntity(kind, id, name)) else dao.deleteSelection(kind, id)
        SyncScheduler.syncNow(app)
    }
}

fun NavHostController.open(route: String, id: String) = navigate("$route/${Uri.encode(id)}")

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("library", "Library", Icons.Filled.LibraryMusic),
    Tab("discover", "Discover", Icons.Filled.Explore),
    Tab("activity", "Activity", Icons.Filled.Download),
    Tab("friends", "Friends", Icons.Filled.People),
    Tab("settings", "Settings", Icons.Filled.Settings),
)

/** Pages opened from a tab, so the tab stays lit while they're open. */
private val tabOf = mapOf(
    "artist" to "library",
    "album" to "library",
    "playlist" to "library",
    "search" to "library",
    "favorites" to "library",
    "catalog-artist" to "discover",
    "catalog-album" to "discover",
    "person" to "friends",
    "friend" to "friends",
)

@Composable
private fun AppShell() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    Column(Modifier.fillMaxSize().background(Glass.Night)) {
        Box(Modifier.weight(1f)) {
            NavHost(nav, startDestination = "library") {
                composable("library") { LibraryHome(nav) }
                composable("artist/{id}") { ArtistScreen(nav, it.arguments?.getString("id").orEmpty()) }
                composable("album/{id}") { AlbumScreen(nav, it.arguments?.getString("id").orEmpty()) }
                composable("playlist/{id}") { PlaylistScreen(nav, it.arguments?.getString("id").orEmpty()) }
                composable("favorites") { FavoritesScreen(nav) }
                composable(
                    "search?q={q}",
                    arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" }),
                ) { SearchScreen(nav, it.arguments?.getString("q").orEmpty()) }
                composable("discover") { DiscoverScreen(nav) }
                composable(
                    "catalog-artist/{mbid}?name={name}",
                    arguments = listOf(navArgument("name") { type = NavType.StringType; defaultValue = "" }),
                ) { CatalogArtistScreen(nav, it.arguments?.getString("mbid").orEmpty(), it.arguments?.getString("name").orEmpty()) }
                composable(
                    "catalog-album/{mbid}?artist={artist}&artistName={artistName}",
                    arguments = listOf(
                        navArgument("artist") { type = NavType.StringType; defaultValue = "" },
                        navArgument("artistName") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) {
                    CatalogAlbumScreen(
                        nav,
                        it.arguments?.getString("mbid").orEmpty(),
                        it.arguments?.getString("artist").orEmpty(),
                        it.arguments?.getString("artistName").orEmpty(),
                    )
                }
                composable("activity") { ActivityScreen(nav) }
                composable("friends") { FriendsScreen(nav) }
                composable("person/{name}") { PersonScreen(nav, it.arguments?.getString("name").orEmpty()) }
                composable("friend/{handle}") { FriendScreen(nav, it.arguments?.getString("handle").orEmpty()) }
                composable("settings") { SettingsScreen(nav) }
                composable("settings/account") {
                    SignInScreen(onDone = { nav.popBackStack() }, onBack = { nav.popBackStack() })
                }
                composable("playing") { NowPlayingScreen(onBack = { nav.popBackStack() }) }
            }
        }
        if (route != "playing") {
            MiniPlayer(onOpen = { nav.navigate("playing") })
            NavigationBar(containerColor = Glass.NavBar, tonalElevation = 0.dp) {
                tabs.forEach { tab ->
                    val base = route?.substringBefore('/')?.substringBefore('?')
                    val selected = base == tab.route || tabOf[base] == tab.route
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Glass.Sky,
                            selectedTextColor = Glass.Text,
                            unselectedIconColor = Glass.Muted,
                            unselectedTextColor = Glass.Muted,
                            indicatorColor = Glass.Selected,
                        ),
                    )
                }
            }
        }
    }
}

/** The light glass band across the top of a screen, with dark text like the web's title bar. */
@Composable
fun GlassTopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().background(Glass.bar).statusBarsPadding()) {
        CompositionLocalProvider(LocalContentColor provides Glass.GlassText) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                }
                Text(
                    title,
                    Modifier.weight(1f).padding(horizontal = if (onBack == null) 16.dp else 4.dp),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                actions()
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Glass.GlassEdge))
    }
}
