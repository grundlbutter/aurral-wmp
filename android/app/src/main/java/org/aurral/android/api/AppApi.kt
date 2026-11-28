package org.aurral.android.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.aurral.android.Account
import java.io.IOException

/** Aurral answered with an error; [status] is its HTTP status. */
class AppApiException(message: String, val status: Int) : IOException(message)

/**
 * Aurral's JSON API, the one the web app uses, through /app-api: the same routes as /api, admitted
 * only with the user's own API key, so a sign-in proxy can let it through.
 */
class AppApi(account: Account, private val http: OkHttpClient) {
    private val origin = account.serverUrl.trimEnd('/')
    private val base = "$origin/app-api"
    val hasKey = account.apiKey.isNotBlank()

    /** Image and stream paths Aurral returns under /api go through /app-api; other URLs are kept. */
    fun link(path: String?): String? = when {
        path.isNullOrBlank() -> null
        path.startsWith("/api/") -> "$base/${path.removePrefix("/api/")}"
        path.startsWith("/") -> "$origin$path"
        else -> path
    }

    suspend fun get(path: String, vararg query: Pair<String, String?>): JsonElement =
        send(Request.Builder().url(url(path, query)).get())

    suspend fun post(path: String, body: JsonObject = JsonObject(emptyMap())): JsonElement =
        send(Request.Builder().url(url(path, emptyArray())).post(body.toString().toRequestBody(JSON)))

    suspend fun put(path: String, body: JsonObject = JsonObject(emptyMap())): JsonElement =
        send(Request.Builder().url(url(path, emptyArray())).put(body.toString().toRequestBody(JSON)))

    suspend fun delete(path: String): JsonElement = send(Request.Builder().url(url(path, emptyArray())).delete())

    private fun url(path: String, query: Array<out Pair<String, String?>>) =
        "$base/${path.trimStart('/')}".toHttpUrl().newBuilder().apply {
            query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) }
        }.build()

    private suspend fun send(builder: Request.Builder): JsonElement = withContext(Dispatchers.IO) {
        if (!hasKey) throw AppApiException("Sign in through the browser in Settings to use this.", 401)
        http.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (body.trimStart().startsWith("<")) {
                throw AppApiException(
                    "Got a web page instead of Aurral. If a sign-in proxy sits in front of Aurral, " +
                        "let /app-api/* through without its login.",
                    response.code,
                )
            }
            val parsed = runCatching { json.parseToJsonElement(body.ifBlank { "{}" }) }.getOrNull()
            if (!response.isSuccessful) {
                val obj = parsed as? JsonObject
                val message = obj?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: obj?.get("error")?.jsonPrimitive?.contentOrNull
                throw AppApiException(
                    when (response.code) {
                        401 -> "Aurral didn't accept this phone's key. Sign in again in Settings."
                        else -> message ?: "Aurral answered HTTP ${response.code}"
                    },
                    response.code,
                )
            }
            parsed ?: throw AppApiException("Aurral sent something unexpected", response.code)
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
    }
}

fun JsonElement.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
