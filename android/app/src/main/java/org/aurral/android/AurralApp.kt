package org.aurral.android

import android.app.Application
import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.aurral.android.api.SubsonicClient
import org.aurral.android.data.AurralDb
import org.aurral.android.playback.Scrobbles
import org.aurral.android.sync.SyncScheduler
import java.io.File
import java.util.concurrent.TimeUnit
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache

class AurralApp : Application(), ImageLoaderFactory {
    lateinit var accounts: AccountStore
        private set
    lateinit var syncOptions: SyncOptionsStore
        private set
    lateinit var db: AurralDb
        private set
    lateinit var scrobbles: Scrobbles
        private set
    val scope = CoroutineScope(SupervisorJob())

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // Covers, streams and downloads all carry the app key, but only to the signed-in server. As a network
            // interceptor it sees each redirect hop, so the key never follows a redirect to another site.
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                // A sign-in check names its account on the request; everything else uses the signed-in one.
                val account = request.tag(Account::class.java) ?: accounts.state.value
                val server = account?.serverUrl?.toHttpUrlOrNull()
                if (account == null || account.apiKey.isBlank() || server == null ||
                    server.host != request.url.host || server.port != request.url.port
                ) {
                    chain.proceed(request)
                } else {
                    chain.proceed(request.newBuilder().header("X-Api-Key", account.apiKey).build())
                }
            }
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        accounts = AccountStore(this)
        syncOptions = SyncOptionsStore(this)
        db = Room.databaseBuilder(this, AurralDb::class.java, "aurral.db").addMigrations(AurralDb.MIGRATION_1_2).build()
        scrobbles = Scrobbles(this)
        SyncScheduler.applySchedule(this)
        org.aurral.android.sync.PendingSync.resume(this)
        watchNetwork()
    }

    /** When the phone has a working network again, pages that couldn't reach Aurral reload by themselves. */
    private fun watchNetwork() {
        val connectivity = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        connectivity.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { org.aurral.android.ui.Library.networkBack() }
            }
        })
    }

    /** Songs streamed from Aurral, so a played song can be saved to the phone without downloading it again. */
    @get:OptIn(UnstableApi::class)
    val audioCache: SimpleCache by lazy {
        SimpleCache(
            File(cacheDir, "audio"),
            LeastRecentlyUsedCacheEvictor(1024L * 1024 * 1024),
            StandaloneDatabaseProvider(this),
        )
    }

    override fun newImageLoader() = ImageLoader.Builder(this).okHttpClient(http).build()

    fun api(): SubsonicClient? = accounts.state.value?.let { SubsonicClient(it, http, syncOptions.state.value.maxBitRate) }

    fun appApi(): org.aurral.android.api.AppApi? = accounts.state.value?.let { org.aurral.android.api.AppApi(it, http) }

    companion object {
        lateinit var instance: AurralApp
            private set
    }
}

data class Account(
    val serverUrl: String,
    val username: String,
    val password: String,
    val salt: String,
    val passwordAuth: Boolean,
    val apiKey: String,
)

class AccountStore(context: Context) {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Account?> = _state.asStateFlow()

    private fun read(): Account? {
        val url = prefs.getString("serverUrl", null) ?: return null
        return Account(
            serverUrl = url,
            username = prefs.getString("username", "").orEmpty(),
            password = prefs.getString("password", "").orEmpty(),
            salt = prefs.getString("salt", "").orEmpty(),
            passwordAuth = prefs.getBoolean("passwordAuth", false),
            apiKey = prefs.getString("apiKey", "").orEmpty(),
        )
    }

    fun save(account: Account) {
        prefs.edit()
            .putString("serverUrl", account.serverUrl)
            .putString("username", account.username)
            .putString("password", account.password)
            .putString("salt", account.salt)
            .putBoolean("passwordAuth", account.passwordAuth)
            .putString("apiKey", account.apiKey)
            .apply()
        _state.value = account
    }

    fun signOut() {
        prefs.edit().clear().apply()
        _state.value = null
    }
}

data class SyncOptions(
    val wifiOnly: Boolean = true,
    val daily: Boolean = true,
    val removeUnselected: Boolean = true,
    val keepPlayed: Boolean = true,
    val lastSyncAt: Long = 0,
    val lastResult: String? = null,
    /** Highest bitrate in kbps for streaming, syncing and kept songs; 0 for the original files. */
    val maxBitRate: Int = 0,
    /** Off: on mobile data, a played song is kept only if it streamed whole, so keeping it costs no extra data. */
    val saveOnMobile: Boolean = true,
    /** Most Aurral may store on the phone, in GB; 0 means no limit. */
    val storageLimitGb: Float = 0f,
)

class SyncOptionsStore(context: Context) {
    private val prefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<SyncOptions> = _state.asStateFlow()

    private fun read() = SyncOptions(
        wifiOnly = prefs.getBoolean("wifiOnly", true),
        daily = prefs.getBoolean("daily", true),
        removeUnselected = prefs.getBoolean("removeUnselected", true),
        keepPlayed = prefs.getBoolean("keepPlayed", true),
        lastSyncAt = prefs.getLong("lastSyncAt", 0),
        lastResult = prefs.getString("lastResult", null),
        maxBitRate = prefs.getInt("maxBitRate", 0),
        saveOnMobile = prefs.getBoolean("saveOnMobile", true),
        storageLimitGb = prefs.getFloat("storageLimitGb", 0f),
    )

    fun update(change: (SyncOptions) -> SyncOptions) {
        val next = change(_state.value)
        prefs.edit()
            .putBoolean("wifiOnly", next.wifiOnly)
            .putBoolean("daily", next.daily)
            .putBoolean("removeUnselected", next.removeUnselected)
            .putBoolean("keepPlayed", next.keepPlayed)
            .putLong("lastSyncAt", next.lastSyncAt)
            .putString("lastResult", next.lastResult)
            .putInt("maxBitRate", next.maxBitRate)
            .putBoolean("saveOnMobile", next.saveOnMobile)
            .putFloat("storageLimitGb", next.storageLimitGb)
            .apply()
        _state.value = next
    }
}
