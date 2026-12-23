package app.randoread.api

import app.randoread.auth.Session
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** A rendered note: `{title, html, path}` from /api/daily, /api/rando, … */
@Serializable
data class Note(val title: String, val html: String, val path: String)

/** The server answered with an error status; [message] is its `{"error": …}` text when there is one. */
open class ApiException(val status: Int, message: String) : IOException(message)

/** The token is missing, wrong or expired: the app goes back to the login screen. */
class Unauthorized : ApiException(401, "not logged in")

/**
 * The randoread web API (design doc 05.09.04, D1). [baseUrl] is the app's root,
 * e.g. `https://howapped.zapto.org/randoread/`; every endpoint resolves relative
 * to it, as `<base href>` does for the web app.
 */
class RandoreadApi(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val token: () -> String?,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private class AuthReply(val valid: Boolean = false, val expiresAt: String? = null)
    @Serializable private class DropboxStatus(val connected: Boolean = false)
    @Serializable private class ErrorReply(val error: String? = null)
    @Serializable private class EmailRequest(val path: String, val title: String)

    /** Checks [candidate] with the server (`GET /api/auth`): a session, or null if it's not valid. */
    suspend fun validate(candidate: String): Session? {
        val url = url("api/auth").newBuilder().addQueryParameter("token", candidate).build()
        return call(Request.Builder().url(url).build(), authed = false) { response ->
            if (response.code == 401) return@call null
            val reply = json.decodeFromString<AuthReply>(ok(response))
            if (!reply.valid || reply.expiresAt == null) null
            else Session(candidate, Instant.parse(reply.expiresAt))
        }
    }

    suspend fun note(section: Section): Note = get(section.endpoint) { json.decodeFromString(it) }

    suspend fun dropboxConnected(): Boolean = get("api/dropbox/status") { json.decodeFromString<DropboxStatus>(it).connected }

    suspend fun dropboxDisconnect() = post("api/dropbox/disconnect", "".toRequestBody(null))

    /** Opened in the browser: Dropbox's OAuth pages can't run inside the app (a browser navigation can't send headers, hence `?token=`). */
    fun dropboxAuthUrl(): HttpUrl = url("api/dropbox/auth").newBuilder().addQueryParameter("token", token()).build()

    /** Emails the note on screen; the server re-fetches it by [path] rather than trusting client HTML. */
    suspend fun email(path: String, title: String) =
        post("api/email", json.encodeToString(EmailRequest.serializer(), EmailRequest(path, title)).toRequestBody(JSON))

    fun url(relative: String): HttpUrl = baseUrl.resolve(relative) ?: error("bad path $relative")

    private suspend fun <T> get(path: String, decode: (String) -> T): T =
        call(Request.Builder().url(url(path)).build()) { decode(ok(it)) }

    private suspend fun post(path: String, body: RequestBody) {
        call(Request.Builder().url(url(path)).post(body).build()) { ok(it) }
    }

    private suspend fun <T> call(request: Request, authed: Boolean = true, handle: (Response) -> T): T =
        withContext(Dispatchers.IO) {
            val withToken = if (authed) request.newBuilder().header(TOKEN_HEADER, token().orEmpty()).build() else request
            client.newCall(withToken).execute().use(handle)
        }

    /** The body of a 2xx response; otherwise the matching exception. */
    private fun ok(response: Response): String {
        val body = response.body.string()
        if (response.isSuccessful) return body
        if (response.code == 401) throw Unauthorized()
        val message = runCatching { json.decodeFromString<ErrorReply>(body).error }.getOrNull()
        throw ApiException(response.code, message ?: "HTTP ${response.code}")
    }

    companion object {
        const val TOKEN_HEADER = "X-Auth-Token"
        private val JSON = "application/json".toMediaType()
    }
}
